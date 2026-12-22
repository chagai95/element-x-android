/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.call.impl.ui.LinkCallActivity
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import io.element.android.features.call.impl.utils.ActiveCallManager
import io.element.android.features.call.impl.utils.IntentProvider
import io.element.android.features.callnative.api.NativeCallEntryPoint
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

@ContributesBinding(AppScope::class)
class DefaultElementCallEntryPoint(
    @ApplicationContext private val context: Context,
    private val activeCallManager: ActiveCallManager,
    private val nativeCallEntryPoint: NativeCallEntryPoint,
    private val featureFlagService: FeatureFlagService,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : ElementCallEntryPoint {
    companion object {
        const val EXTRA_CALL_TYPE = "EXTRA_CALL_TYPE"
        const val REQUEST_CODE = 2255
    }

    override fun startCall(callData: CallData) {
        // Fork (call link, chagai.47): in a chat with a call link the call button rings the other side with a
        // classic call and, once they answer, both meet on the link (LinkCallActivity / OutgoingLinkCall).
        if (LinkCall.isAvailable && CallLinkAnswer.cachedLink(context, callData.roomId.value) != null) {
            context.startActivity(LinkCallActivity.intent(context, callData))
            return
        }
        // The flag is backed by storage, so it has to be read asynchronously. Caching it in an
        // eagerly started StateFlow would race: a call placed just after app start could be routed
        // on the default value before the real one arrived.
        appCoroutineScope.launch {
            val useNativeCall = featureFlagService.isFeatureEnabled(FeatureFlags.NativeCall)
            Timber.i("startCall: roomId=${callData.roomId}, nativeCall=$useNativeCall")
            if (useNativeCall) {
                nativeCallEntryPoint.startCall(callData)
            } else {
                context.startActivity(IntentProvider.createIntent(context, callData))
            }
        }
    }

    override suspend fun handleIncomingCall(
        callData: CallData,
        eventId: EventId,
        senderId: UserId,
        roomName: String?,
        senderName: String?,
        avatarUrl: String?,
        timestamp: Long,
        expirationTimestamp: Long,
        notificationChannelId: String,
        textContent: String?,
    ) = ring(callData, eventId, senderId, roomName, senderName, avatarUrl, timestamp, expirationTimestamp, notificationChannelId, textContent, isLegacy = false)

    // Fork (room call link): classic m.call.invite calls ring through the same path.
    override suspend fun handleIncomingLegacyCall(
        callData: CallData,
        eventId: EventId,
        senderId: UserId,
        roomName: String?,
        senderName: String?,
        avatarUrl: String?,
        timestamp: Long,
        expirationTimestamp: Long,
        notificationChannelId: String,
        textContent: String?,
    ) = ring(callData, eventId, senderId, roomName, senderName, avatarUrl, timestamp, expirationTimestamp, notificationChannelId, textContent, isLegacy = true)

    private suspend fun ring(
        callData: CallData,
        eventId: EventId,
        senderId: UserId,
        roomName: String?,
        senderName: String?,
        avatarUrl: String?,
        timestamp: Long,
        expirationTimestamp: Long,
        notificationChannelId: String,
        textContent: String?,
        isLegacy: Boolean,
    ) {
        // Fork (call link, chagai.47): a classic call from another Matrix Chat carries the caller's link — both meet there.
        val invite = if (isLegacy) LinkCall.fetchInvite(callData.roomId.value, eventId.value) else null
        // chagai.50: remember the caller's link for this chat (when it has none of its own), so a call FROM this phone
        // also rings as a link call and the caller side follows into the link — before, Molly's call button made a
        // plain Element Call (his link is private to his account), he answered into the link and she was left behind.
        invite?.link?.let { runCatching { CallLinkRepository.learnFromInvite(callData.roomId.value, it) } }
        // Fork (room call link): else the chat's call link, fresh from the server when it answers quickly, else the last known one.
        val callLink = invite?.link ?: CallLinkAnswer.linkFor(context, callData.roomId.value)
        val incomingCallNotificationData = CallNotificationData(
            sessionId = callData.sessionId,
            roomId = callData.roomId,
            eventId = eventId,
            senderId = senderId,
            roomName = roomName,
            senderName = senderName,
            avatarUrl = avatarUrl,
            timestamp = timestamp,
            expirationTimestamp = expirationTimestamp,
            notificationChannelId = notificationChannelId,
            textContent = CallLinkAnswer.ringText(textContent, callLink, isLegacy && invite?.link == null),
            audioOnly = if (invite != null) !invite.video else callData.isAudioCall,
            callLink = callLink,
            isLegacy = isLegacy,
            legacyCallId = invite?.callId,
            legacyPartyId = invite?.let { LinkCall.newPartyId() },
        )
        activeCallManager.registerIncomingCall(notificationData = incomingCallNotificationData)
    }
}
