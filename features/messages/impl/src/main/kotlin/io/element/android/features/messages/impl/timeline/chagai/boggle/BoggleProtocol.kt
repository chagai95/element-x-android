/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Locale
import java.util.Random

/**
 * Fork (Matrix Chat, "Boggle in the chat"): the Boggle app's Matrix protocol v1, as far as a chat
 * client needs it to show and play a rudimentary game. Event types and field names are exactly the
 * Boggle app's (`BoggleProto.java` in ~/android-build/boggle), so a game started here is a normal
 * game for the app and the other way round.
 *
 *  - `.new`    (host)   {game_id, dictionary?, rules?}
 *  - `.ready`  (anyone) {game_id, ready}        latest per user wins, counts until the start
 *  - `.start`  (host)   {game_id, letters[16], players, start_ts, dictionary, rules}  the board travels IN the event
 *  - `.words`  (player) {game_id, words[]}      the first one per player before start + duration + grace counts
 *  - `.result` (host)   {game_id, points{user:n}, counted{user:[words]}}
 *  - `.end` / `.again`  lobby closed / "another round?" (shown as one line)
 *
 * No word checking and no scoring here: the host's Boggle app does that and sends `.result`.
 */
object BoggleProtocol {
    const val NS = "website.chagai.boggle"
    const val EV_NEW = "$NS.new"
    const val EV_READY = "$NS.ready"
    const val EV_START = "$NS.start"
    const val EV_WORDS = "$NS.words"
    const val EV_RESULT = "$NS.result"
    const val EV_END = "$NS.end"
    const val EV_AGAIN = "$NS.again"

    const val DEFAULT_DURATION_S = 180
    const val DEFAULT_GRACE_S = 10

    /** The app's FairStart: the board shows 10 s after the start is sent, words get 40 s after the buzzer. */
    const val START_LEAD_MS = 10_000L
    const val HOST_GRACE_S = 40

    /** An unstarted game older than this has timed out (the app's LOBBY_TTL_MS). */
    const val LOBBY_TTL_MS = 5 * 60_000L

    /** The app's revised dice (DICE_NEW); a face "Q" is the cell "QU". */
    val DICE_NEW = listOf(
        "AAEEGN", "ABBJOO", "ACHOPS", "AFFKPS", "AOOTTW", "CIMOTU", "DEILRX", "DELRVY",
        "DISTTY", "EEGHNW", "EEINSU", "EHRTVW", "EIOSST", "ELRTTY", "HIMNUQ", "HLNNRZ",
    )

    /** The app's default word list for new games (UK / international), with url + fingerprint so any app version can fetch it. */
    val DEFAULT_DICTIONARY: JsonObject = buildJsonObject {
        put("id", "en-INT-sowpods")
        put("url", "https://chagai.website/boggle/dict/en-INT-sowpods.txt")
        put("sha256", "5a855b21aa2bef5b98be71c719668337b3ceeaa6cb1cc08efab2a8ff0759a38f")
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun isBoggleType(type: String?): Boolean = type != null && type.startsWith("$NS.")

    /** Official ("classic") rules written out in full - the app uses a rules OBJECT as it is, so nothing may be missing. */
    fun classicRules(durationS: Int, graceS: Int = DEFAULT_GRACE_S): JsonObject = buildJsonObject {
        put("id", "classic")
        put("min_len", 3)
        putJsonObject("points") {
            put("3", 1); put("4", 1); put("5", 2); put("6", 3); put("7", 5); put("8+", 11)
        }
        put("shared_words_score_zero", true)
        put("invalid_word_penalty", 0)
        put("duration_s", durationS)
        put("grace_s", graceS)
    }

    // ------------------------------------------------------------------ events

    /** One Boggle event from the timeline. */
    data class Event(
        val type: String,
        val sender: String,
        val ts: Long,
        val eventId: String?,
        val content: JsonObject,
    ) {
        val gameId: String? get() = content.str("game_id")?.takeIf { it.isNotEmpty() }
    }

    /** Parse an event's full JSON (as the SDK's debug info gives it). Null when it is not a Boggle event. */
    fun parseEvent(originalJson: String?): Event? {
        if (originalJson.isNullOrBlank()) return null
        val o = runCatching { json.parseToJsonElement(originalJson) as? JsonObject }.getOrNull() ?: return null
        val type = o.str("type") ?: return null
        if (!isBoggleType(type)) return null
        if (o["state_key"] != null) return null // the room-settings state event is not a game event
        return Event(
            type = type,
            sender = o.str("sender") ?: return null,
            ts = (o["origin_server_ts"] as? JsonPrimitive)?.longOrNull ?: 0L,
            eventId = o.str("event_id"),
            content = o["content"] as? JsonObject ?: JsonObject(emptyMap()),
        )
    }

    // ------------------------------------------------------------------ games

    data class Start(
        val letters: List<String>,
        val players: List<String>,
        val startTs: Long,
        val durationS: Int,
        val graceS: Int,
    ) {
        val endTs: Long get() = startTs + durationS * 1000L
        val deadlineTs: Long get() = endTs + graceS * 1000L
    }

    data class Words(val words: List<String>, val ts: Long, val counts: Boolean)

    data class Game(
        val id: String,
        val host: String,
        val newTs: Long,
        /** Duration announced by the .new (or the default), for the lobby line. */
        val plannedDurationS: Int,
        /** False when the .new says nothing (the app then uses the group's own options). */
        val durationKnown: Boolean,
        /** Ready players: as of the start once started, else right now. */
        val ready: List<String>,
        val start: Start?,
        /** First .words per sender. */
        val words: Map<String, Words>,
        val points: Map<String, Int>?,
        val ended: Boolean,
        val newEvent: Event,
    ) {
        val isStarted: Boolean get() = start != null
        fun isOpen(now: Long): Boolean = start == null && !ended && points == null && now - newTs < LOBBY_TTL_MS
    }

    /** The games of a room, rebuilt from its Boggle events (any order). `.start` / `.result` count only from the `.new` sender. */
    fun buildGames(events: List<Event>): List<Game> {
        val sorted = events.sortedBy { it.ts }
        val byGame = LinkedHashMap<String, MutableList<Event>>()
        val newEv = HashMap<String, Event>()
        for (e in sorted) {
            val gid = e.gameId ?: continue
            if (e.type == EV_NEW && gid !in newEv) {
                newEv[gid] = e
                byGame[gid] = mutableListOf()
            }
            byGame[gid]?.add(e)
        }
        return byGame.map { (gid, evs) ->
            val neu = newEv.getValue(gid)
            val host = neu.sender
            val startEv = evs.firstOrNull { it.type == EV_START && it.sender == host }
            val resultEv = evs.firstOrNull { it.type == EV_RESULT && it.sender == host }
            val start = startEv?.let { parseStart(it.content) }
            val readyUntil = startEv?.ts ?: Long.MAX_VALUE
            val ready = readyPlayers(evs, readyUntil)
            val words = LinkedHashMap<String, Words>()
            for (e in evs) {
                if (e.type != EV_WORDS || e.sender in words) continue
                val counts = start != null && e.sender in start.players && e.ts <= start.deadlineTs
                words[e.sender] = Words(e.content.strings("words"), e.ts, counts)
            }
            Game(
                id = gid,
                host = host,
                newTs = neu.ts,
                plannedDurationS = durationOf(neu.content["rules"]) ?: DEFAULT_DURATION_S,
                durationKnown = durationOf(neu.content["rules"]) != null,
                ready = ready,
                start = start,
                words = words,
                points = resultEv?.let { r ->
                    (r.content["points"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.doubleOrNull?.let { k to it.toInt() } }?.toMap()
                },
                ended = evs.any { it.type == EV_END },
                newEvent = neu,
            )
        }
    }

    /** Latest `.ready` per user wins (only `"ready": false` withdraws); sorted like the app does. */
    fun readyPlayers(events: List<Event>, untilTs: Long): List<String> {
        val latest = LinkedHashMap<String, Boolean>()
        for (e in events.sortedBy { it.ts }) {
            if (e.type != EV_READY || e.ts > untilTs) continue
            latest[e.sender] = (e.content["ready"] as? JsonPrimitive)?.booleanOrNull != false
        }
        return latest.filterValues { it }.keys.sorted()
    }

    fun parseStart(c: JsonObject): Start? {
        val letters = c.strings("letters")
        if (letters.size != 16) return null
        val rules = c["rules"]
        return Start(
            letters = letters,
            players = c.strings("players"),
            startTs = (c["start_ts"] as? JsonPrimitive)?.longOrNull ?: return null,
            durationS = durationOf(rules) ?: DEFAULT_DURATION_S,
            graceS = ((rules as? JsonObject)?.get("grace_s") as? JsonPrimitive)?.doubleOrNull?.toInt() ?: DEFAULT_GRACE_S,
        )
    }

    /** duration_s of a rules object; a preset name ("classic" / "peter-v1") means the default 3 minutes. */
    private fun durationOf(rules: JsonElement?): Int? =
        ((rules as? JsonObject)?.get("duration_s") as? JsonPrimitive)?.doubleOrNull?.toInt()?.takeIf { it > 0 }

    // ------------------------------------------------------------------ the board

    /** A very simple board: shuffle the 16 dice, one random face each (exactly how the app rolls, without "balanced"). */
    fun rollLetters(random: Random = SecureRandom()): List<String> {
        val dice = DICE_NEW.toMutableList()
        dice.shuffle(random)
        return dice.map { die ->
            val c = die[random.nextInt(6)]
            if (c == 'Q') "QU" else c.toString()
        }
    }

    /** Four monospace rows: "Q" cells as "Qu", every cell 3 characters wide. */
    fun boardRows(letters: List<String>): List<String> =
        letters.chunked(4).map { row ->
            row.joinToString("") { cell ->
                val t = cell.uppercase(Locale.ROOT)
                val shown = if (t == "QU") "Qu" else t
                shown.padEnd(3)
            }.trimEnd()
        }

    // ------------------------------------------------------------------ words

    /** The app's canonical words: trimmed, NFC, lower-case, no duplicates, sorted. Commas and other separators split words. */
    fun canonWords(raw: String): List<String> =
        raw.split(Regex("[\\s,;]+"))
            .map { w -> Normalizer.normalize(w.trim().trim('.', '!', '?', '"', '\''), Normalizer.Form.NFC).lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSortedSet()
            .toList()

    // ------------------------------------------------------------------ contents to send

    fun newGameId(random: Random = SecureRandom()): String {
        val b = ByteArray(4)
        random.nextBytes(b)
        return b.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xff) }
    }

    fun newContent(gameId: String, durationS: Int): JsonObject = buildJsonObject {
        put("game_id", gameId)
        put("dictionary", DEFAULT_DICTIONARY)
        put("rules", classicRules(durationS))
    }

    fun readyContent(gameId: String, ready: Boolean = true): JsonObject = buildJsonObject {
        put("game_id", gameId)
        put("ready", ready)
    }

    /** The host copies the game's options into the start, so the game is self-contained (as the app does). */
    fun startContent(game: Game, letters: List<String>, players: List<String>, startTs: Long): JsonObject {
        val neu = game.newEvent.content
        val rules = (neu["rules"] as? JsonObject)?.let { r ->
            // FairStart.hostRules: at least 40 s for the words to come in
            val g = (r["grace_s"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: DEFAULT_GRACE_S
            JsonObject(r + ("grace_s" to JsonPrimitive(maxOf(g, HOST_GRACE_S))))
        } ?: classicRules(game.plannedDurationS, HOST_GRACE_S)
        return buildJsonObject {
            put("game_id", game.id)
            putJsonArray("letters") { letters.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("players") { players.forEach { add(JsonPrimitive(it)) } }
            put("start_ts", startTs)
            put("dictionary", neu["dictionary"]?.takeIf { it is JsonObject } ?: DEFAULT_DICTIONARY)
            put("rules", rules)
        }
    }

    fun wordsContent(gameId: String, words: List<String>): JsonObject = buildJsonObject {
        put("game_id", gameId)
        putJsonArray("words") { words.forEach { add(JsonPrimitive(it)) } }
    }

    // ------------------------------------------------------------------ helpers

    internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    internal fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }.orEmpty()
}
