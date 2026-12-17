/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemBoggleContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, "Boggle in the chat"): turns the "Unsupported event" rows of Boggle events
 * into Boggle rows. The SDK hands custom events over without their content, so the content is read
 * once per event from the event's JSON (debug info), like the hide-room-events filter does.
 *
 * Applied in the presentation layer (TimelinePresenter), after the room-events filter. The games it
 * finds are also kept in [BoggleRegistry] for the composer's /bogglestart and /words.
 */
class BoggleTimeline(
    private val originalJson: (TimelineItem.Event) -> String? = { runCatching { it.debugInfo.originalJson }.getOrNull() },
) {
    // event id -> parsed Boggle event, or NOT_BOGGLE. An event's content never changes.
    private val cache = ConcurrentHashMap<String, Any>()

    fun apply(items: List<TimelineItem>, roomId: String, me: String): List<TimelineItem> {
        val boggle = HashMap<Int, BoggleProtocol.Event>()
        items.forEachIndexed { i, item ->
            if (item is TimelineItem.Event && item.content is TimelineItemUnknownContent) {
                parse(item)?.let { boggle[i] = it }
            }
        }
        if (boggle.isEmpty()) {
            BoggleRegistry.update(roomId, emptyList(), emptyMap())
            return items
        }
        val names = HashMap<String, String>()
        for (item in items) {
            if (item is TimelineItem.Event) names.putIfAbsent(item.senderId.value, item.safeSenderName)
        }
        val games = BoggleProtocol.buildGames(boggle.values.toList()).associateBy { it.id }
        BoggleRegistry.update(roomId, games.values.toList(), names)
        return items.mapIndexed { i, item ->
            val ev = boggle[i] ?: return@mapIndexed item
            (item as TimelineItem.Event).copy(
                content = TimelineItemBoggleContent(event = ev, game = ev.gameId?.let { games[it] }, me = me, names = names),
            )
        }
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
