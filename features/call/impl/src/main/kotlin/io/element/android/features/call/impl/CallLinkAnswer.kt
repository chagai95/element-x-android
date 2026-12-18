/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call.impl

import android.content.Context
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import timber.log.Timber

/**
 * Fork (Matrix Chat, "room call link"): what **Answer** does on a ringing call.
 *
 * - The chat has a call link → stop ringing (without declining) and open the link (Jitsi app /
 *   Google Meet / browser).
 * - A classic `m.call.invite` call and no link → stop ringing, open the chat, and ask for a link
 *   right there (the dialog opens on the chat screen).
 * - Otherwise → the stock Element Call answer.
 *
 * The decision is pure ([decide]) and unit-tested (`CallLinkAnswerTest`).
 */
object CallLinkAnswer {
    sealed interface Action {
        data class OpenLink(val url: String) : Action

        /** Classic call, no link: open the chat and ask for one. */
        data object OpenRoomAndAsk : Action

        /** Element Call, no link: the stock behaviour. */
        data object ElementCall : Action
    }

    fun decide(ringTimeLink: String?, cachedLink: String?, isLegacy: Boolean): Action {
        val link = ringTimeLink ?: cachedLink
        return when {
            link != null -> Action.OpenLink(link)
            isLegacy -> Action.OpenRoomAndAsk
            else -> Action.ElementCall
        }
    }

    /** Whether Answer needs the fork's path at all (else the stock answer intent is kept untouched). */
    /**
     * chagai.48: the data behind a tapped Answer, completed from the call that is ringing right now
     * ([ringing], same chat and invite). Before chagai.48 the notification's copy lost the classic call's
     * id, so Answer never told the caller — this keeps that from coming back.
     */
    fun mergeLegacy(tapped: CallNotificationData, ringing: CallNotificationData?): CallNotificationData {
        if (ringing == null || ringing.roomId != tapped.roomId || ringing.eventId != tapped.eventId) return tapped
        return tapped.copy(
            isLegacy = tapped.isLegacy || ringing.isLegacy,
            legacyCallId = tapped.legacyCallId ?: ringing.legacyCallId,
            legacyPartyId = tapped.legacyPartyId ?: ringing.legacyPartyId,
            callLink = tapped.callLink ?: ringing.callLink,
        )
    }

    /** chagai.48: completes [data] with an invite re-read at answer time; the caller's link wins (both meet there). */
    fun withInvite(data: CallNotificationData, callId: String?, inviteLink: String?): CallNotificationData = data.copy(
        legacyCallId = data.legacyCallId ?: callId,
        legacyPartyId = data.legacyPartyId ?: callId?.let { LinkCall.newPartyId() },
        callLink = inviteLink ?: data.callLink,
    )

    fun needsForkAnswer(callLink: String?, isLegacy: Boolean): Boolean = callLink != null || isLegacy

    /** The line under the caller's name in the ringing notification. */
    fun ringText(original: String?, callLink: String?, isLegacy: Boolean): String? = when {
        callLink != null && isLegacy -> "Classic call · Answer opens ${CallLinkRules.display(callLink)}"
        callLink != null -> "Answer opens ${CallLinkRules.display(callLink)}"
        isLegacy -> "Classic call · no call link set for this chat"
        else -> original
    }

    suspend fun linkFor(context: Context, roomId: String): String? = runCatching {
        CallLinkRepository.init(context)
        if (!CallLinkRepository.isAvailable) return@runCatching CallLinkRepository.cached(roomId)?.url
        CallLinkRepository.linkFor(roomId)?.url
    }.onFailure {
        Timber.tag("CallLink").w("CALLLINK step=ring-lookup-failed err=%s", it.javaClass.simpleName)
    }.getOrNull()

    fun cachedLink(context: Context, roomId: String): String? = runCatching {
        CallLinkRepository.init(context)
        CallLinkRepository.cached(roomId)?.url
    }.getOrNull()
}
