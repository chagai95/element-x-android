/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What the quick-reaction row is built from. [SMART] = picks, then most used, then recent. */
enum class ReactionsMode(val wire: String) {
    SMART("smart"),
    PICKS("picks"),
    MOST_USED("most_used"),
    RECENT("recent");

    companion object {
        fun fromWire(value: String?): ReactionsMode = entries.firstOrNull { it.wire == value } ?: SMART
    }
}

/**
 * One emoji's statistic.
 * @param count how often he reacted with it.
 * @param lastUsed when, last (epoch ms).
 * @param emoji the form he uses (his skin tone), shown and sent.
 */
data class EmojiStat(val count: Long, val lastUsed: Long, val emoji: String)

/**
 * Everything the reaction favourites know, as stored on the phone and in his account data
 * ([ACCOUNT_DATA_TYPE]) so it survives a reinstall and is shared with the server-side seeding.
 *
 * @param stats keyed by [EmojiKeys.normalise].
 * @param resetAt "Reset statistics" time; counts from before it are gone everywhere.
 * @param settingsAt when [picks] or [mode] last changed — the newer side wins a merge.
 */
data class EmojiFavoritesDoc(
    val stats: Map<String, EmojiStat> = emptyMap(),
    val resetAt: Long = 0,
    val picks: List<String> = emptyList(),
    val mode: ReactionsMode = ReactionsMode.SMART,
    val settingsAt: Long = 0,
) {
    /** One more reaction with [emoji] at [now]; text reactions are ignored. */
    fun record(emoji: String, now: Long): EmojiFavoritesDoc {
        if (!EmojiKeys.isEmoji(emoji)) return this
        val key = EmojiKeys.normalise(emoji)
        val old = stats[key]
        val stat = EmojiStat(count = (old?.count ?: 0) + 1, lastUsed = maxOf(now, old?.lastUsed ?: 0), emoji = emoji)
        return copy(stats = trim(stats + (key to stat)))
    }

    fun reset(now: Long): EmojiFavoritesDoc = copy(stats = emptyMap(), resetAt = now)

    fun withPicks(picks: List<String>, now: Long) = copy(picks = picks.distinctBy(EmojiKeys::normalise), settingsAt = now)

    fun withMode(mode: ReactionsMode, now: Long) = copy(mode = mode, settingsAt = now)

    /** By count, ties by recency. */
    fun mostUsed(): List<EmojiStat> = stats.values.sortedWith(compareByDescending<EmojiStat> { it.count }.thenByDescending { it.lastUsed })

    fun recent(): List<EmojiStat> = stats.values.sortedByDescending { it.lastUsed }

    /**
     * Combine with the other side (account data, or the phone). Never double counts: per emoji
     * the higher count and the later use win, so merging the same thing twice changes nothing.
     * A newer reset wins outright; the newer picks/mode win.
     */
    fun merge(other: EmojiFavoritesDoc): EmojiFavoritesDoc {
        val mergedStats = when {
            other.resetAt > resetAt -> other.stats
            resetAt > other.resetAt -> stats
            else -> (stats.keys + other.stats.keys).associateWith { key ->
                val a = stats[key]
                val b = other.stats[key]
                when {
                    a == null -> b!!
                    b == null -> a
                    else -> EmojiStat(
                        count = maxOf(a.count, b.count),
                        lastUsed = maxOf(a.lastUsed, b.lastUsed),
                        emoji = if (b.lastUsed > a.lastUsed) b.emoji else a.emoji,
                    )
                }
            }
        }
        val settings = if (other.settingsAt > settingsAt) other else this
        return EmojiFavoritesDoc(
            stats = trim(mergedStats),
            resetAt = maxOf(resetAt, other.resetAt),
            picks = settings.picks,
            mode = settings.mode,
            settingsAt = settings.settingsAt,
        )
    }

    fun toJson(): String {
        val statsJson = JsonObject(
            stats.mapValues { (_, s) ->
                JsonObject(mapOf("n" to JsonPrimitive(s.count), "t" to JsonPrimitive(s.lastUsed), "e" to JsonPrimitive(s.emoji)))
            }
        )
        return JsonObject(
            mapOf(
                "v" to JsonPrimitive(1),
                "stats" to statsJson,
                "reset_ts" to JsonPrimitive(resetAt),
                "picks" to JsonArray(picks.map(::JsonPrimitive)),
                "mode" to JsonPrimitive(mode.wire),
                "settings_ts" to JsonPrimitive(settingsAt),
            )
        ).toString()
    }

    companion object {
        const val ACCOUNT_DATA_TYPE = "website.chagai.emoji_stats"
        const val MAX_EMOJIS = 300

        private fun trim(stats: Map<String, EmojiStat>): Map<String, EmojiStat> =
            if (stats.size <= MAX_EMOJIS) {
                stats
            } else {
                stats.entries.sortedWith(compareByDescending<Map.Entry<String, EmojiStat>> { it.value.count }.thenByDescending { it.value.lastUsed })
                    .take(MAX_EMOJIS)
                    .associate { it.key to it.value }
            }

        /** Lenient: anything unreadable becomes empty rather than failing. */
        fun fromJson(json: String?): EmojiFavoritesDoc {
            if (json.isNullOrBlank()) return EmojiFavoritesDoc()
            return runCatching {
                val root = Json.parseToJsonElement(json).jsonObject
                val stats = root["stats"]?.jsonObject.orEmpty().mapNotNull { (key, value) ->
                    val o = value as? JsonObject ?: return@mapNotNull null
                    val emoji = o["e"]?.jsonPrimitive?.contentOrNull ?: key
                    val count = o["n"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    // Keys are re-normalised: a writer with a different rule cannot split an emoji.
                    EmojiKeys.normalise(key) to EmojiStat(count, o["t"]?.jsonPrimitive?.longOrNull ?: 0, emoji)
                }.toMap()
                EmojiFavoritesDoc(
                    stats = stats,
                    resetAt = root["reset_ts"]?.jsonPrimitive?.longOrNull ?: 0,
                    picks = (root["picks"] as? JsonArray)?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }.filter { it.isNotBlank() },
                    mode = ReactionsMode.fromWire(root["mode"]?.jsonPrimitive?.contentOrNull),
                    settingsAt = root["settings_ts"]?.jsonPrimitive?.longOrNull ?: 0,
                )
            }.getOrElse { EmojiFavoritesDoc() }
        }
    }
}
