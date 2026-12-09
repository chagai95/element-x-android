/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import io.element.android.features.cbmod.api.model.CbGroup

/** Does this account may use the Connect Bern moderation server? Unknown until the server answered once. */
enum class CbAccess { UNKNOWN, ALLOWED, FORBIDDEN }

/**
 * Fork (Matrix Chat): every decision of the Connect Bern moderation UI, with no Android and no
 * network, so it is unit-tested.
 */
object CbModRules {
    const val GROUPS_MAX_AGE_MS = 30 * 60_000L
    const val FORBIDDEN_RECHECK_MS = 6 * 3_600_000L
    const val ERROR_RETRY_MS = 60_000L

    /** The answer of any `/cbmod/` call → what the app now believes. A network error changes nothing. */
    fun accessAfter(previous: CbAccess, httpCode: Int?): CbAccess = when {
        httpCode == null -> previous
        httpCode in 200..299 -> CbAccess.ALLOWED
        httpCode == 401 || httpCode == 403 -> CbAccess.FORBIDDEN
        else -> previous
    }

    /** Only his account on his server, and only after the server said yes. 403 (or not asked yet) = hidden. */
    fun isVisible(accountOnHisServer: Boolean, access: CbAccess): Boolean = accountOnHisServer && access == CbAccess.ALLOWED

    fun isCbGroup(roomId: String?, groups: List<CbGroup>): Boolean = roomId != null && groups.any { it.roomId == roomId }

    fun needsRefresh(access: CbAccess, lastCheckMs: Long, lastErrorMs: Long, nowMs: Long): Boolean = when {
        nowMs - lastErrorMs < ERROR_RETRY_MS -> false
        access == CbAccess.FORBIDDEN -> nowMs - lastCheckMs > FORBIDDEN_RECHECK_MS
        else -> nowMs - lastCheckMs > GROUPS_MAX_AGE_MS
    }

    /**
     * Is a notification from this room worth looking at for a spam alert? The room id the server
     * named, else the room's name ("🚨 Connect Bern spam alerts"). Only then is the event fetched.
     */
    fun mayBeAlertRoom(roomId: String, roomName: String?, alertRoomId: String?): Boolean {
        if (alertRoomId != null) return roomId == alertRoomId
        val n = roomName?.lowercase() ?: return false
        return "spam alert" in n && "connect bern" in n
    }

    /** The long-press "Remove from all CB groups + delete": someone else's sent message in a CB group. */
    fun offerMessageAction(
        visible: Boolean,
        roomId: String?,
        groups: List<CbGroup>,
        isMine: Boolean,
        isRemote: Boolean,
        eventId: String?,
        senderId: String?,
        ownUserId: String?,
    ): Boolean = visible && !isMine && isRemote && eventId != null && senderId != null && senderId != ownUserId && isCbGroup(roomId, groups)

    /** The member sheet's section: a CB group, and not his own entry. */
    fun offerMemberSection(visible: Boolean, roomId: String?, groups: List<CbGroup>, memberId: String, ownUserId: String?): Boolean =
        visible && memberId != ownUserId && isCbGroup(roomId, groups)
}
