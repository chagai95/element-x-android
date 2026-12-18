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
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import io.element.android.features.transcribetranslate.api.ui.openCallLink
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.deeplink.api.DeepLinkCreator
import io.element.android.libraries.di.annotations.AppCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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

        /** Does the answer, from any activity (also used by [IncomingCallActivity]). */
        fun answer(
            activity: Activity,
            data: CallNotificationData,
            activeCallManager: ActiveCallManager,
            elementCallEntryPoint: ElementCallEntryPoint,
            deepLinkCreator: DeepLinkCreator,
            appCoroutineScope: CoroutineScope,
        ) {
            val callData = CallData(sessionId = data.sessionId, roomId = data.roomId, isAudioCall = data.audioOnly)
            val action = CallLinkAnswer.decide(data.callLink, CallLinkAnswer.cachedLink(activity, data.roomId.value), data.isLegacy)
            Timber.tag("CallLink").i("CALLLINK step=answer action=%s legacy=%s", action.javaClass.simpleName, data.isLegacy)
            when (action) {
                is CallLinkAnswer.Action.OpenLink -> {
                    appCoroutineScope.launch { activeCallManager.stopRingingAnsweredOutside(callData) }
                    // Fork (call link, chagai.47): tell the caller we answered — their phone then opens the same link.
                    val callId = data.legacyCallId
                    if (data.isLegacy && callId != null) {
                        appCoroutineScope.launch {
                            LinkCall.send(data.roomId.value, LinkCall.TYPE_ANSWER, LinkCall.answerJson(callId, data.legacyPartyId ?: LinkCall.newPartyId()))
                        }
                    }
                    if (!openCallLink(activity, action.url)) openRoom(activity, data, deepLinkCreator)
                }
                CallLinkAnswer.Action.OpenRoomAndAsk -> {
                    appCoroutineScope.launch { activeCallManager.stopRingingAnsweredOutside(callData) }
                    CallLinkRepository.requestAskToSet(data.roomId.value)
                    openRoom(activity, data, deepLinkCreator)
                    Toast.makeText(
                        activity,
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
            answer(this, data, activeCallManager, elementCallEntryPoint, deepLinkCreator, appCoroutineScope)
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
