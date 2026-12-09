/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai

import io.element.android.features.messages.impl.timeline.groups.isRedactedMessagesGroup
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemProfileChangeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRoomMembershipContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateEventContent
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemDaySeparatorModel
import io.element.android.features.transcribetranslate.api.roomevents.BridgeSystemNotice
import kotlinx.collections.immutable.toImmutableList
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, "hide room events"): unless a chat's "Show room events in this chat" switch is
 * on, its timeline hides
 *
 * - room changes: joins / leaves / invites / kicks / bans, name / picture changes, and every other
 *   state event (topic, power levels, …) — single rows and the collapsed "N room changes" groups;
 * - the WhatsApp bridge's pure system notices, recognised by the marker the bridge puts in the event
 *   (`com.beeper.action_message.type`), never by their text — see [BridgeSystemNotice].
 *
 * It keeps real messages (also notices without that marker), undecryptable messages, calls,
 * deleted-message groups, the room-creation event, and every virtual row except day separators
 * whose whole day ended up empty. It only filters what is shown: read receipts are untouched (the
 * presenter marks the whole room as read when the newest row is on screen).
 *
 * The list is newest-first, as [TimelineItemsFactory] emits it.
 */
class RoomEventsFilter(
    private val originalJson: (TimelineItem.Event) -> String? = { runCatching { it.debugInfo.originalJson }.getOrNull() },
) {
    // Event id → is a bridge system notice. A notice's content never changes kind, so it is read once.
    private val noticeCache = ConcurrentHashMap<String, Boolean>()

    fun apply(items: List<TimelineItem>, showEvents: Boolean): List<TimelineItem> {
        if (showEvents) return items
        val kept = ArrayList<TimelineItem>(items.size)
        for (item in items) {
            when (item) {
                is TimelineItem.Event -> if (!isHidden(item)) kept.add(item)
                is TimelineItem.GroupedEvents -> {
                    if (item.isRedactedMessagesGroup()) {
                        kept.add(item)
                    } else {
                        val visible = item.events.filterNot { isHidden(it) }
                        when (visible.size) {
                            0 -> Unit
                            1 -> kept.add(visible.first())
                            else -> kept.add(item.copy(events = visible.toImmutableList()))
                        }
                    }
                }
                is TimelineItem.Virtual -> kept.add(item)
            }
        }
        return dropEmptyDaySeparators(kept)
    }

    fun isHidden(event: TimelineItem.Event): Boolean = when (val content = event.content) {
        is TimelineItemRoomMembershipContent,
        is TimelineItemProfileChangeContent -> true
        is TimelineItemStateEventContent -> !content.isRoomCreate
        is TimelineItemNoticeContent -> isBridgeSystemNotice(event)
        else -> false
    }

    private fun isBridgeSystemNotice(event: TimelineItem.Event): Boolean {
        val key = event.eventId?.value ?: return false
        return noticeCache.getOrPut(key) { BridgeSystemNotice.isHiddenKind(originalJson(event)) }
    }

    companion object {
        /**
         * A day separator (newest-first list) covers the rows between it and the previous separator.
         * When none of them is an event, the day would show as an empty heading — drop it.
         */
        fun dropEmptyDaySeparators(items: List<TimelineItem>): List<TimelineItem> {
            val result = ArrayList<TimelineItem>(items.size)
            var dayHasContent = false
            for (item in items) {
                val isSeparator = item is TimelineItem.Virtual && item.model is TimelineItemDaySeparatorModel
                if (isSeparator) {
                    if (dayHasContent) result.add(item)
                    dayHasContent = false
                } else {
                    if (item is TimelineItem.Event || item is TimelineItem.GroupedEvents) dayHasContent = true
                    result.add(item)
                }
            }
            return result
        }
    }
}
