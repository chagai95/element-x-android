/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call.impl

import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Fork (Matrix Chat, "call link", chagai.47): the **caller's** side of a call in a chat that has a
 * call link. The normal call button lands here (see `DefaultElementCallEntryPoint.startCall`).
 *
 * 1. Sends a classic `m.call.invite` carrying the chat's link → the other phone rings.
 * 2. Stays "Calling…" and asks the server every [LinkCall.POLL_MS] for the other side's reply.
 * 3. **Answered** (`m.call.answer`) → [State.Answered]: the screen opens the link (same link the
 *    callee opens). **Declined** (`m.call.reject`) / **hung up** / **no answer** within
 *    [LinkCall.LIFETIME_MS] → no redirect; on timeout a `m.call.hangup` is sent so the other phone stops.
 * 4. He hangs up while ringing → `m.call.hangup`.
 *
 * One call at a time; the state survives the screen being closed or rotated.
 */
class OutgoingLinkCall(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> Long = System::currentTimeMillis,
    private val linkFor: suspend (String) -> String? = { CallLinkRepository.linkFor(it)?.url },
) {
    sealed interface State {
        val roomId: String?

        data object Idle : State {
            override val roomId: String? = null
        }

        /** Looking up the link / sending the invite. */
        data class Starting(override val roomId: String) : State

        data class Ringing(override val roomId: String, val link: String, val startedAt: Long) : State

        /** The other side answered: open [link]. */
        data class Answered(override val roomId: String, val link: String) : State

        data class Declined(override val roomId: String) : State

        data class NoAnswer(override val roomId: String) : State

        /** Ended before an answer: he hung up, or the other side hung up. */
        data class Ended(override val roomId: String, val byMe: Boolean) : State

        /** The chat has no call link (any more): do the stock Element Call instead. */
        data class NoLink(override val roomId: String) : State

        data class Failed(override val roomId: String, val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null
    private var callId: String? = null
    private var partyId: String? = null

    /**
     * chagai.48: is the call screen in front of him right now? When the answer comes in and it is not
     * (he switched apps, the screen went off, he closed it), Android may block opening the link from the
     * background — then [onAnsweredWithoutScreen] shows a "They answered — tap to join" notification.
     */
    @Volatile var screenVisible: Boolean = false

    /** chagai.48: set by the call screen (application context only); see [screenVisible]. */
    @Volatile var onAnsweredWithoutScreen: ((roomId: String, link: String) -> Unit)? = null

    val isRinging: Boolean get() = _state.value.let { it is State.Starting || it is State.Ringing }

    /** Starts calling [roomId]; ignored when a call is already ringing. */
    fun start(roomId: String, video: Boolean) {
        if (isRinging) return
        _state.value = State.Starting(roomId)
        job = scope.launch { run(roomId, video) }
    }

    private suspend fun run(roomId: String, video: Boolean) {
        val link = linkFor(roomId)
        if (link == null) {
            Timber.tag(TAG).i("LINKCALL step=no-link → element call")
            _state.value = State.NoLink(roomId)
            return
        }
        val id = LinkCall.newCallId().also { callId = it }
        val party = LinkCall.newPartyId().also { partyId = it }
        if (!LinkCall.send(roomId, LinkCall.TYPE_INVITE, LinkCall.inviteJson(id, party, link, video))) {
            _state.value = State.Failed(roomId, "Couldn't reach the server")
            return
        }
        val startedAt = now()
        _state.value = State.Ringing(roomId, link, startedAt)
        Timber.tag(TAG).i("LINKCALL step=ringing video=%s", video)
        val me = LinkCall.me().orEmpty()
        while (now() - startedAt < LinkCall.LIFETIME_MS) {
            delay(LinkCall.POLL_MS)
            when (val outcome = LinkCall.outcomeForCaller(LinkCall.recentReplies(roomId), id, me)) {
                null -> Unit
                is LinkCall.Outcome.Answered -> {
                    Timber.tag(TAG).i("LINKCALL step=answered → open link")
                    _state.value = State.Answered(roomId, link)
                    if (!screenVisible) {
                        Timber.tag(TAG).i("LINKCALL step=answered-in-background → notification")
                        runCatching { onAnsweredWithoutScreen?.invoke(roomId, link) }
                    }
                    // Tell the callee's other devices which one won (classic-call etiquette; harmless otherwise).
                    outcome.partyId?.let { LinkCall.send(roomId, LinkCall.TYPE_SELECT_ANSWER, LinkCall.selectAnswerJson(id, party, it)) }
                    return
                }
                is LinkCall.Outcome.Declined -> {
                    Timber.tag(TAG).i("LINKCALL step=declined")
                    _state.value = State.Declined(roomId)
                    return
                }
                is LinkCall.Outcome.HungUp -> {
                    Timber.tag(TAG).i("LINKCALL step=remote-hangup")
                    _state.value = State.Ended(roomId, byMe = false)
                    return
                }
            }
        }
        Timber.tag(TAG).i("LINKCALL step=no-answer")
        _state.value = State.NoAnswer(roomId)
        LinkCall.send(roomId, LinkCall.TYPE_HANGUP, LinkCall.hangupJson(id, party, "invite_timeout"))
    }

    /** He hung up (or closed the screen) while it was still ringing. */
    fun hangUp() {
        val s = _state.value
        if (s !is State.Starting && s !is State.Ringing) return
        job?.cancel()
        _state.value = State.Ended(s.roomId!!, byMe = true)
        val id = callId
        val party = partyId
        if (s is State.Ringing && id != null && party != null) {
            scope.launch {
                withContext(NonCancellable) { LinkCall.send(s.roomId, LinkCall.TYPE_HANGUP, LinkCall.hangupJson(id, party, "user_hangup")) }
            }
        }
        Timber.tag(TAG).i("LINKCALL step=hangup")
    }

    /** The screen showed the end state; forget it. */
    fun reset() {
        if (!isRinging) _state.value = State.Idle
    }

    companion object {
        private const val TAG = "LinkCall"

        /** The one used by the app. */
        val instance: OutgoingLinkCall by lazy { OutgoingLinkCall() }
    }
}
