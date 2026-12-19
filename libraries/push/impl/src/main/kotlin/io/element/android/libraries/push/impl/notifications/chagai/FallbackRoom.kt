/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import io.element.android.libraries.matrix.api.core.RoomId

/**
 * Fork (Matrix Chat): which chat the generic "You have N new messages." notification opens.
 *
 * Upstream always opens the chat list. When every message counted by the notification belongs to
 * one chat, a tap now opens that chat. The room is remembered in the notification's extras under
 * [EXTRA]; [MIXED] once messages of two chats are counted (then the chat list, as before).
 */
object FallbackRoom {
    const val EXTRA = "CHAGAI_FALLBACK_ROOM"
    const val MIXED = ""

    /**
     * Intent extra of the "Mark as read" action on that notification (only offered when it counts one chat): marks the
     * chat read AND clears the generic notification. Upstream gave it no action at all, so it could only be swiped away.
     */
    const val EXTRA_CLEAR_FALLBACK = "chagai_clear_fallback"

    /**
     * @param hasExisting a fallback notification is already shown and is being updated
     * @param existingRoom the value stored by that notification (null when it predates this feature)
     * @param newRooms the rooms of the messages being added
     * @return the single room id, or [MIXED]
     */
    fun merge(hasExisting: Boolean, existingRoom: String?, newRooms: List<RoomId>): String {
        val rooms = newRooms.map { it.value }.toMutableSet()
        if (hasExisting) rooms += existingRoom ?: MIXED
        return rooms.singleOrNull()?.takeIf { it.startsWith("!") } ?: MIXED
    }
}
