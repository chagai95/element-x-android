/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.push

import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDrawerManager
import io.element.android.libraries.push.impl.notifications.chagai.ChatNotificationMode
import io.element.android.libraries.push.impl.notifications.chagai.EarlyRing
import io.element.android.libraries.push.impl.notifications.chagai.InProcessHandOff
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

interface OnNotifiableEventReceived {
    fun onNotifiableEventsReceived(notifiableEvents: List<NotifiableEvent>)
}

@ContributesBinding(AppScope::class)
class DefaultOnNotifiableEventReceived(
    private val defaultNotificationDrawerManager: DefaultNotificationDrawerManager,
    @ApplicationContext private val context: Context,
    @AppCoroutineScope
    private val coroutineScope: CoroutineScope,
    // Fork (Matrix Chat, chagai.21): see EarlyRing.
    private val earlyRing: EarlyRing,
    // Fork (Matrix Chat, chagai.52): a chat's own notification mode, for "muted chats don't ring for calls".
    private val chatNotificationMode: ChatNotificationMode,
) : OnNotifiableEventReceived {
    override fun onNotifiableEventsReceived(notifiableEvents: List<NotifiableEvent>) {
        coroutineScope.launch {
            // Fork: a message whose body says "ring, now" rings instead of notifying — this is
            // how a push reaches the call-reminders alarm with the screen off. See RemoteRing in
            // features/callreminders/impl for the format, the trust rules and the ttl guard.
            val (rings, rest) = notifiableEvents.partition { it.isRemoteRing() }
            rings.forEach(::dispatchRemoteRing)
            // Fork: every incoming message is also offered to the "ring like a call" screen, which
            // decides on its own (per-chat setting, bridged "Incoming call" notices). The normal
            // notification below is posted regardless — it is what remains after the ring.
            // chagai.52: it may also answer "leave this one's notification out" (a call notice in a
            // muted chat, which the server pushes so it *could* ring).
            val hidden = rest.filter { offerToIncomingRing(it) }.toSet()
            defaultNotificationDrawerManager.onNotifiableEventsReceived(rest.filter { it !is NotifiableRingingCallEvent && it !in hidden })
        }
    }

    private fun NotifiableEvent.isRemoteRing(): Boolean =
        this is NotifiableMessageEvent && body?.startsWith(REMOTE_RING_MARKER) == true

    /**
     * Fork: handed over as an explicit broadcast because this module must not depend on a feature
     * module. The literals mirror `RemoteRingReceiver` in callreminders/impl — **change one and
     * you must change the other.**
     */
    private fun dispatchRemoteRing(event: NotifiableEvent) {
        val message = event as? NotifiableMessageEvent ?: return
        Timber.d("Handing a remote ring in ${message.roomId} to the call-reminders module")
        // chagai.21: in-process, no broadcast queue between the push and the ring (see InProcessHandOff).
        InProcessHandOff.deliver(
            context,
            REMOTE_RING_RECEIVER,
            Intent(REMOTE_RING_ACTION).apply {
                putExtra("body", message.body)
                putExtra("room_id", message.roomId.value)
                putExtra("sender_id", message.senderId.value)
                putExtra("session_user_id", message.sessionId.value)
            }
        )
    }

    /**
     * Fork: same explicit-broadcast hand-over as [dispatchRemoteRing], to `IncomingRingReceiver`
     * in callreminders/impl. **The literals mirror that receiver — change one, change the other.**
     */
    private suspend fun offerToIncomingRing(event: NotifiableEvent): Boolean {
        val message = event as? NotifiableMessageEvent
        if (message == null || message.outGoingMessage || message.isUpdated || message.isRedacted ||
            message.senderId.value == message.sessionId.value) {
            // chagai.21: not an incoming message after all — stops an early ring for this event.
            earlyRing.notARing(event.eventId.value)
            return false
        }
        val intent = Intent(INCOMING_RING_ACTION).apply {
            putExtra("body", message.body)
            putExtra("room_id", message.roomId.value)
            putExtra("room_name", message.roomName)
            putExtra("event_id", message.eventId.value)
            putExtra("sender_id", message.senderId.value)
            putExtra("sender_name", message.senderDisambiguatedDisplayName)
            putExtra("session_user_id", message.sessionId.value)
            putExtra("timestamp", message.timestamp)
            putExtra("link_url", message.linkUrl)
        }
        // chagai.52: only looked up for a likely call notice — every other message rings (or not)
        // exactly as before, without waiting on the SDK.
        if (mayBeCallNotice(message.body)) {
            chatNotificationMode.chosenMode(message.sessionId, message.roomId)?.let { intent.putExtra("room_notification_mode", it) }
        }
        InProcessHandOff.deliver(context, INCOMING_RING_RECEIVER, intent)
        // Written by IncomingRingReceiver on this same intent (in-process, synchronous).
        return intent.getBooleanExtra("hide_notification", false)
    }

    /** Cheap pre-check, deliberately loose; the call-reminders module decides for real. */
    private fun mayBeCallNotice(body: String?): Boolean =
        body != null && CALL_WORD.containsMatchIn(body)

    private companion object {
        const val INCOMING_RING_ACTION = "website.chagai.matrixchat.INCOMING_MESSAGE"
        const val INCOMING_RING_RECEIVER = "io.element.android.features.callreminders.impl.incoming.IncomingRingReceiver"
        const val REMOTE_RING_MARKER = "📞 RING: "
        val CALL_WORD = Regex("""\bcall\b""", RegexOption.IGNORE_CASE)
        const val REMOTE_RING_ACTION = "website.chagai.matrixchat.REMOTE_RING"
        const val REMOTE_RING_RECEIVER = "io.element.android.features.callreminders.impl.receivers.RemoteRingReceiver"
    }
}
