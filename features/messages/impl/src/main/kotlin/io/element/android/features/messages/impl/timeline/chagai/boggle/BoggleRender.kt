/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import io.element.android.features.messages.impl.timeline.chagai.boggle.BoggleProtocol.strings
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.Locale

/**
 * Fork (Matrix Chat, "Boggle in the chat"): what one Boggle event looks like in the timeline, as
 * plain text. Pure (no Android), so it is unit-tested; the view only lays it out.
 */
data class BoggleLook(
    val title: String,
    /** The 4x4 board as monospace rows, when this item shows it. */
    val board: List<String>? = null,
    val lines: List<String> = emptyList(),
    /** Game id for the Ready button, when it should be offered. */
    val readyGameId: String? = null,
    /** True while something on the item changes with the clock (countdown), so the view re-renders every second. */
    val ticking: Boolean = false,
)

object BoggleRender {
    fun look(
        event: BoggleProtocol.Event,
        game: BoggleProtocol.Game?,
        me: String,
        names: Map<String, String>,
        now: Long,
    ): BoggleLook {
        fun name(u: String) = displayName(u, names)
        val who = name(event.sender)
        return when (event.type) {
            BoggleProtocol.EV_NEW -> lookNew(event, game, me, ::name, now)
            BoggleProtocol.EV_READY -> {
                val r = (event.content["ready"] as? JsonPrimitive)?.booleanOrNull != false
                BoggleLook(if (r) "✋ $who is ready for Boggle" else "✋ $who is not ready any more")
            }
            BoggleProtocol.EV_START -> lookStart(event, game, ::name, now)
            BoggleProtocol.EV_WORDS -> lookWords(event, game, who, now)
            BoggleProtocol.EV_RESULT -> lookResult(event, ::name)
            BoggleProtocol.EV_END -> BoggleLook("🎲 $who closed the Boggle game")
            BoggleProtocol.EV_AGAIN -> {
                val r = (event.content["ready"] as? JsonPrimitive)?.booleanOrNull != false
                BoggleLook(if (r) "🔁 $who wants another round of Boggle" else "🔁 $who doesn't want another round")
            }
            else -> BoggleLook("🎲 Boggle: ${event.type.removePrefix(BoggleProtocol.NS + ".")} from $who")
        }
    }

    private fun lookNew(event: BoggleProtocol.Event, game: BoggleProtocol.Game?, me: String, name: (String) -> String, now: Long): BoggleLook {
        val host = name(event.sender)
        val title = "🎲 $host started Boggle" + if (game?.durationKnown == true) " (${durationLabel(game.plannedDurationS)})" else ""
        if (game == null) return BoggleLook(title)
        val lines = ArrayList<String>()
        when {
            game.start != null -> lines += "Started with ${game.start.players.size} " + plural(game.start.players.size, "player") +
                ": " + game.start.players.joinToString(", ") { name(it) }
            game.ended -> lines += "Closed before it started."
            game.points != null -> lines += "Finished."
            !game.isOpen(now) -> lines += "Timed out: it wasn't started within 5 minutes."
            else -> {
                lines += "${game.ready.size} ready" + (if (game.ready.isEmpty()) "" else ": " + game.ready.joinToString(", ") { name(it) })
                lines += if (game.host == me) "Start it with /bogglestart when everyone is ready." else "$host starts it when everyone is ready."
            }
        }
        val offerReady = game.isOpen(now) && me !in game.ready
        return BoggleLook(title, lines = lines, readyGameId = if (offerReady) game.id else null)
    }

    private fun lookStart(event: BoggleProtocol.Event, game: BoggleProtocol.Game?, name: (String) -> String, now: Long): BoggleLook {
        val start = BoggleProtocol.parseStart(event.content)
            ?: return BoggleLook("🎲 ${name(event.sender)} started a Boggle round (board unreadable)")
        val official = game != null && game.host == event.sender && game.start == start
        val title = "🎲 Boggle board" + if (official) "" else " (not counted: not from the game's host)"
        val lines = ArrayList<String>()
        lines += "Players: " + start.players.joinToString(", ") { name(it) }.ifEmpty { "nobody" }
        val ticking = now < start.deadlineTs
        val board: List<String>?
        if (now < start.startTs) {
            board = null
            lines += "The board appears in ${clock(start.startTs - now)}"
        } else {
            board = BoggleProtocol.boardRows(start.letters)
            lines += when {
                now < start.endTs -> "⏱ ${clock(start.endTs - now)} left. Send yours with /words word1 word2 …"
                now < start.deadlineTs -> "Time's up! Send your /words now (${clock(start.deadlineTs - now)} left to send)."
                else -> "Round over."
            }
        }
        return BoggleLook(title, board = board, lines = lines, ticking = ticking)
    }

    private fun lookWords(event: BoggleProtocol.Event, game: BoggleProtocol.Game?, who: String, now: Long): BoggleLook {
        val words = event.content.strings("words")
        val title = "📝 $who's words: ${words.size}"
        val lines = ArrayList<String>()
        val start = game?.start
        val mine = game?.words?.get(event.sender)
        when {
            game == null || start == null -> lines += "(no running game for these words)"
            mine == null || mine.ts != event.ts -> lines += "(a second list: only the first one counts)"
            !mine.counts && event.sender !in start.players -> lines += "(not counted: not a player in this round)"
            !mine.counts -> lines += "(not counted: too late)"
        }
        if (start != null && now >= start.endTs && words.isNotEmpty()) {
            lines += words.joinToString(" ") { it.uppercase(Locale.ROOT) }
        }
        return BoggleLook(title, lines = lines, ticking = start != null && now < start.endTs)
    }

    private fun lookResult(event: BoggleProtocol.Event, name: (String) -> String): BoggleLook {
        val pts = (event.content["points"] as? kotlinx.serialization.json.JsonObject)
            ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { k to it.toInt() } }
            ?.sortedByDescending { it.second }
            .orEmpty()
        if (pts.isEmpty()) return BoggleLook("🏆 Boggle result (no scores)")
        val lines = ArrayList<String>()
        lines += pts.joinToString(" · ") { (u, p) -> "${name(u)} $p" }
        val best = pts.first().second
        val winners = pts.filter { it.second == best }
        lines += if (winners.size == 1) "${name(winners.first().first)} wins!" else "Draw: " + winners.joinToString(" & ") { name(it.first) }
        val counted = event.content["counted"] as? kotlinx.serialization.json.JsonObject
        if (counted != null) {
            for ((u, _) in pts) {
                val ws = counted.strings(u)
                if (ws.isNotEmpty()) lines += "${name(u)}: " + ws.joinToString(" ") { it.uppercase(Locale.ROOT) }
            }
        }
        return BoggleLook("🏆 Boggle results", lines = lines)
    }

    fun displayName(userId: String, names: Map<String, String>): String =
        names[userId]?.takeIf { it.isNotBlank() } ?: userId.removePrefix("@").substringBefore(':')

    fun durationLabel(s: Int): String = if (s % 60 == 0) "${s / 60} min" else "$s s"

    /** m:ss, rounded up so "0:00" only shows when it is really over. */
    fun clock(ms: Long): String {
        val s = ((ms + 999) / 1000).coerceAtLeast(0)
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }

    private fun plural(n: Int, w: String) = if (n == 1) w else w + "s"
}
