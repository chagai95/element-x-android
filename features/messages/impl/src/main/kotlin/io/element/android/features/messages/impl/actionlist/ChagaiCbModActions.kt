/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.actionlist

import io.element.android.features.cbmod.api.CbRemoval
import io.element.android.features.cbmod.api.CbRemoveTarget
import io.element.android.features.cbmod.api.ui.cbOfferMessageAction
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.timeline.model.TimelineItem

/**
 * Fork (Matrix Chat): the long-press "Remove from all CB groups + delete" on someone else's
 * message in a Connect Bern group. It starts the removal at once (no wait since 2026-12-13; progress and result in the bar at the bottom
 * of the chat, `CbUndoBar`); the server then removes the sender from every Connect Bern group and
 * deletes this message. The feature itself is `features/cbmod`.
 */
internal object ChagaiCbModActions {
    fun forItem(item: TimelineItem.Event, roomId: String): List<TimelineItemAction> =
        if (cbOfferMessageAction(roomId, item.isMine, item.isRemote, item.eventId?.value, item.senderId.value)) {
            listOf(TimelineItemAction.CbModRemoveFromAll)
        } else {
            emptyList()
        }

    fun handle(item: TimelineItem.Event, roomId: String) {
        CbRemoval.engine.start(
            CbRemoveTarget(
                userId = item.senderId.value,
                displayName = item.safeSenderName,
                eventId = item.eventId?.value,
                roomId = roomId,
            )
        )
    }
}
