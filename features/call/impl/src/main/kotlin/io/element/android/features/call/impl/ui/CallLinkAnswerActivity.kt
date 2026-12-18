/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call.impl.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import dev.zacsweers.metro.Inject
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.features.call.impl.CallLinkAnswer
import io.element.android.features.call.impl.di.CallBindings
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.call.impl.utils.ActiveCallManager
import io.element.android.features.call.impl.utils.CallState
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import io.element.android.features.transcribetranslate.api.ui.openCallLink
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.deeplink.api.DeepLinkCreator
import io.element.android.libraries.di.annotations.AppCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Fork (Matrix Chat, "room call link"): the invisible screen behind **Answer** — on the ringing
 * notification and on the full-screen call screen — when the chat has a call link or the call is a
 * classic `m.call.invite` one. What it does: [CallLinkAnswer]. Finishes at once.
 */
class CallLinkAnswerActivity : Activity() {
    companion object {
        const val EXTRA_NOTIFICATION_DATA = "EXTRA_NOTIFICATION_DATA"

        fun intent(context: Context, data: CallNotificationData): Intent =
            Intent(context, CallLinkAnswerActivity::class.java)
                .putExtra(EXTRA_NOTIFICATION_DATA, data)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

        /**
         * Does the answer, from any activity (also used by [IncomingCallActivity]); calls [onDone] when the
         * activity may finish (at once, or after a short re-read of the invite).
         *
         * chagai.48: the caller only learns of the answer through `m.call.answer`, which needs the classic
         * call's `call_id`. It is taken from (1) the tapped notification / screen, (2) the call that is
         * ringing right now (the authoritative copy), (3) the invite itself, re-read from the server for a
         * few seconds — when the ring-time read failed (phone just woken, no network yet). Never skipped
         * silently: a missing call id is logged.
         */
        fun answer(
            activity: Activity,
            data: CallNotificationData,
            activeCallManager: ActiveCallManager,
            elementCallEntryPoint: ElementCallEntryPoint,
            deepLinkCreator: DeepLinkCreator,
            appCoroutineScope: CoroutineScope,
            onDone: () -> Unit = {},
        ) {
            val merged = CallLinkAnswer.mergeLegacy(data, (activeCallManager.activeCall.value?.callState as? CallState.Ringing)?.notificationData)
            if (merged.isLegacy && (merged.legacyCallId == null || merged.callLink == null)) {
                Timber.tag("CallLink").i(
                    "CALLLINK step=answer-reread-invite haveCallId=%s haveLink=%s",
                    merged.legacyCallId != null,
                    merged.callLink != null,
                )
                appCoroutineScope.launch {
                    val invite = LinkCall.fetchInviteRetrying(merged.roomId.value, merged.eventId.value)
                    val full = CallLinkAnswer.withInvite(merged, invite?.callId, invite?.link)
                    withContext(Dispatchers.Main) {
                        doAnswer(activity, full, activeCallManager, elementCallEntryPoint, deepLinkCreator, appCoroutineScope)
                        onDone()
                    }
                }
                return
            }
            doAnswer(activity, merged, activeCallManager, elementCallEntryPoint, deepLinkCreator, appCoroutineScope)
            onDone()
        }

        private fun doAnswer(
            activity: Activity,
            data: CallNotificationData,
            activeCallManager: ActiveCallManager,
            elementCallEntryPoint: ElementCallEntryPoint,
            deepLinkCreator: DeepLinkCreator,
            appCoroutineScope: CoroutineScope,
        ) {
            val context: Context = if (activity.isDestroyed) activity.applicationContext else activity
            val callData = CallData(sessionId = data.sessionId, roomId = data.roomId, isAudioCall = data.audioOnly)
            val action = CallLinkAnswer.decide(data.callLink, CallLinkAnswer.cachedLink(context, data.roomId.value), data.isLegacy)
            Timber.tag("CallLink").i(
                "CALLLINK step=answer action=%s legacy=%s haveCallId=%s",
                action.javaClass.simpleName,
                data.isLegacy,
                data.legacyCallId != null,
            )
            // Fork (call link, chagai.47/48): tell the caller we answered — their phone then stops ringing and
            // opens the same link. Sent FIRST (before Jitsi takes the screen), retried with the same txn id.
            val callId = data.legacyCallId
            if (data.isLegacy && callId != null && action is CallLinkAnswer.Action.OpenLink) {
                appCoroutineScope.launch {
                    LinkCall.send(
                        data.roomId.value,
                        LinkCall.TYPE_ANSWER,
                        LinkCall.answerJson(callId, data.legacyPartyId ?: LinkCall.newPartyId()),
                        attempts = LinkCall.REPLY_ATTEMPTS,
                    )
                }
            } else if (data.isLegacy) {
                Timber.tag("CallLink").w("CALLLINK step=answer-not-sent reason=%s", if (callId == null) "no-call-id" else "no-link")
            }
            when (action) {
                is CallLinkAnswer.Action.OpenLink -> {
                    appCoroutineScope.launch { activeCallManager.stopRingingAnsweredOutside(callData) }
                    if (!openCallLink(context, action.url)) openRoom(context, data, deepLinkCreator)
                }
                CallLinkAnswer.Action.OpenRoomAndAsk -> {
                    appCoroutineScope.launch { activeCallManager.stopRingingAnsweredOutside(callData) }
                    CallLinkRepository.requestAskToSet(data.roomId.value)
                    openRoom(context, data, deepLinkCreator)
                    Toast.makeText(
                        context,
                        "Classic call: Matrix Chat can't answer it. Set a call link for this chat and Answer opens it next time.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                CallLinkAnswer.Action.ElementCall -> elementCallEntryPoint.startCall(callData)
            }
        }

        private fun openRoom(context: Context, data: CallNotificationData, deepLinkCreator: DeepLinkCreator) {
            runCatching {
                val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
                launch.action = Intent.ACTION_VIEW
                launch.data = deepLinkCreator.create(data.sessionId, data.roomId, null, null).toUri()
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            }.onFailure { Timber.tag("CallLink").w("CALLLINK step=open-room-failed err=%s", it.javaClass.simpleName) }
        }
    }

    @Inject lateinit var activeCallManager: ActiveCallManager

    @Inject lateinit var elementCallEntryPoint: ElementCallEntryPoint

    @Inject lateinit var deepLinkCreator: DeepLinkCreator

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_NOTIFICATION_DATA, CallNotificationData::class.java) }
        if (data != null) {
            bindings<CallBindings>().inject(this)
            answer(this, data, activeCallManager, elementCallEntryPoint, deepLinkCreator, appCoroutineScope) { finishQuietly() }
        } else {
            finishQuietly()
        }
    }

    private fun finishQuietly() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
