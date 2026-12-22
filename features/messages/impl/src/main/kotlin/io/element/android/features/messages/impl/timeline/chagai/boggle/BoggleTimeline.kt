/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemReactions
import io.element.android.features.messages.impl.timeline.model.TimelineItemReadReceipts
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemBoggleContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import kotlinx.collections.immutable.persistentListOf
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, "Boggle in the chat"): puts the chat's Boggle events into the timeline as
 * Boggle rows.
 *
 * The Rust SDK leaves custom event types out of the timeline, so the events come from the
 * homeserver ([BoggleRepository]) and are inserted by time among the loaded rows (newest-first
 * list); events older than everything loaded wait until the timeline is scrolled back. Should the
 * SDK ever hand them over itself (as "Unsupported event" rows), those rows are converted instead.
 *
 * Applied in the presentation layer (TimelinePresenter), after the room-events filter. The games it
 * finds are also kept in [BoggleRegistry] for the composer's commands.
 */
class BoggleTimeline(
    private val originalJson: (TimelineItem.Event) -> String? = { runCatching { it.debugInfo.originalJson }.getOrNull() },
) {
    // event id -> parsed Boggle event, or NOT_BOGGLE. An event's content never changes.
    private val cache = ConcurrentHashMap<String, Any>()

    fun apply(
        items: List<TimelineItem>,
        roomId: String,
        me: String,
        serverEvents: List<BoggleProtocol.Event> = emptyList(),
        memberNames: Map<String, String> = emptyMap(),
    ): List<TimelineItem> {
        val inTimeline = HashMap<Int, BoggleProtocol.Event>()
        items.forEachIndexed { i, item ->
            if (item is TimelineItem.Event && item.content is TimelineItemUnknownContent) {
                parse(item)?.let { inTimeline[i] = it }
            }
        }
        val known = inTimeline.values.mapNotNull { it.eventId }.toSet()
        val extra = serverEvents.filter { it.eventId != null && it.eventId !in known }.distinctBy { it.eventId }
        val all = inTimeline.values + extra
        if (all.isEmpty()) {
            BoggleRegistry.update(roomId, emptyList(), memberNames)
            return items
        }
        val names = HashMap(memberNames)
        val senders = HashMap<String, TimelineItem.Event>()
        for (item in items) {
            if (item is TimelineItem.Event) {
                names.putIfAbsent(item.senderId.value, item.safeSenderName)
                senders.putIfAbsent(item.senderId.value, item)
            }
        }
        val games = BoggleProtocol.buildGames(all).associateBy { it.id }
        BoggleRegistry.update(roomId, games.values.toList(), names)
        fun content(ev: BoggleProtocol.Event) = TimelineItemBoggleContent(event = ev, game = ev.gameId?.let { games[it] }, me = me, names = names)

        val out = items.mapIndexedTo(ArrayList(items.size + extra.size)) { i, item ->
            val ev = inTimeline[i] ?: return@mapIndexedTo item
            (item as TimelineItem.Event).copy(content = content(ev))
        }
        val oldestLoaded = items.lastOrNull { it.timeMillis() != null }?.timeMillis() ?: return out
        // newest first: each event goes before the first row that is not newer than it
        for (ev in extra.sortedByDescending { it.ts }) {
            if (ev.ts < oldestLoaded) continue
            val row = synthetic(ev, content(ev), me, names, senders[ev.sender])
            out.add(insertAt(out, ev.ts), row)
        }
        return out
    }

    /**
     * Where an event of time [ts] goes in the newest-first list: right below the next newer row when
     * that row is from the same day (so it stays under that day's heading), else just above the first
     * row that is not newer.
     */
    private fun insertAt(out: List<TimelineItem>, ts: Long): Int {
        val newer = out.indexOfLast { (it.timeMillis() ?: Long.MIN_VALUE) > ts }
        if (newer >= 0 && sameDay(out[newer].timeMillis()!!, ts)) return newer + 1
        val notNewer = out.indexOfFirst { (it.timeMillis() ?: Long.MAX_VALUE) <= ts }
        return if (notNewer < 0) out.size else notNewer
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val f = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT)
        return f.format(Date(a)) == f.format(Date(b))
    }

    private fun TimelineItem.timeMillis(): Long? = when (this) {
        is TimelineItem.Event -> sentTimeMillis.takeIf { it > 0 }
        is TimelineItem.GroupedEvents -> events.firstOrNull()?.sentTimeMillis?.takeIf { it > 0 }
        is TimelineItem.Virtual -> null
    }

    private fun synthetic(
        ev: BoggleProtocol.Event,
        content: TimelineItemBoggleContent,
        me: String,
        names: Map<String, String>,
        template: TimelineItem.Event?,
    ): TimelineItem.Event {
        val name = BoggleRender.displayName(ev.sender, names)
        val json = """{"type":"${ev.type}","sender":"${ev.sender}","origin_server_ts":${ev.ts},"event_id":"${ev.eventId}","content":${ev.content}}"""
        return TimelineItem.Event(
            id = UniqueId("boggle_" + ev.eventId),
            eventId = EventId(ev.eventId!!),
            senderId = UserId(ev.sender),
            senderProfile = template?.senderProfile ?: ProfileDetails.Ready(name, false, null, null),
            senderAvatar = template?.senderAvatar ?: AvatarData(ev.sender, name, size = AvatarSize.TimelineSender),
            content = content,
            sentTimeMillis = ev.ts,
            sentTime = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ev.ts)),
            isMine = ev.sender == me,
            isEditable = false,
            canBeRepliedTo = false,
            reactionsState = TimelineItemReactions(persistentListOf()),
            readReceiptState = TimelineItemReadReceipts(persistentListOf()),
            localSendState = null,
            editSendState = null,
            redactionSendState = null,
            inReplyTo = null,
            threadInfo = null,
            origin = null,
            timelineItemDebugInfoProvider = { TimelineItemDebugInfo("Boggle (read from the homeserver)", json, null) },
            messageShieldProvider = { null },
            sendHandleProvider = { null },
            forwarder = null,
            forwarderProfile = null,
        )
    }

    private fun parse(item: TimelineItem.Event): BoggleProtocol.Event? {
        val key = item.eventId?.value ?: return null
        val cached = cache[key]
        if (cached != null) return cached as? BoggleProtocol.Event
        val ev = BoggleProtocol.parseEvent(originalJson(item))
        cache[key] = ev ?: NOT_BOGGLE
        return ev
    }

    private companion object {
        val NOT_BOGGLE = Any()
    }
}

/** The Boggle games last seen in each open chat - what the composer's commands act on. */
object BoggleRegistry {
    data class Room(val games: List<BoggleProtocol.Game>, val names: Map<String, String>)

    private val rooms = ConcurrentHashMap<String, Room>()

    fun update(roomId: String, games: List<BoggleProtocol.Game>, names: Map<String, String>) {
        rooms[roomId] = Room(games, names)
    }

    fun get(roomId: String): Room = rooms[roomId] ?: Room(emptyList(), emptyMap())
}
