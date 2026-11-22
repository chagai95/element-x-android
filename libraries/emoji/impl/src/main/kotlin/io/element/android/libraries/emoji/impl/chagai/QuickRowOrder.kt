/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

/**
 * The quick-reaction row (long-press a message). About seven fit on the screen, the rest scroll.
 *
 * - [ReactionsMode.SMART]: his picks first; if they leave room in the first [VISIBLE] slots, the
 *   most-used fill it up to [VISIBLE] - [RECENT_SLOTS], then the [RECENT_SLOTS] most recent that
 *   are not shown yet; then the rest of most used, recent, upstream's suggestions.
 * - [ReactionsMode.PICKS] / [ReactionsMode.MOST_USED] / [ReactionsMode.RECENT]: that list first,
 *   then the smart order behind it, so the row is never short.
 *
 * Every emoji appears once (skin tones / variation selectors folded, see [EmojiKeys]).
 */
object QuickRowOrder {
    const val VISIBLE = 7
    const val RECENT_SLOTS = 2
    const val MAX = 60

    /**
     * @param suggested upstream's fixed suggestions (👍️ 👎️ 🔥 ❤️ 👏).
     * @param upstreamRecent upstream's recent list (`io.element.recent_emoji`), a fallback only.
     * @param display how an emoji is shown/sent (canonical form unless it carries a skin tone).
     */
    fun order(
        doc: EmojiFavoritesDoc,
        suggested: List<String>,
        upstreamRecent: List<String>,
        display: (String) -> String = { it },
    ): List<String> {
        val picks = doc.picks
        val mostUsed = doc.mostUsed().map { it.emoji }
        val recent = doc.recent().map { it.emoji } + upstreamRecent
        val out = Row(display)
        when (doc.mode) {
            ReactionsMode.SMART -> smart(out, picks, mostUsed, recent)
            ReactionsMode.PICKS -> {
                out.addAll(picks)
                smart(out, emptyList(), mostUsed, recent)
            }
            ReactionsMode.MOST_USED -> {
                out.addAll(mostUsed)
                out.addAll(recent)
            }
            ReactionsMode.RECENT -> {
                out.addAll(recent)
                out.addAll(mostUsed)
            }
        }
        out.addAll(suggested)
        return out.list.take(MAX)
    }

    private fun smart(out: Row, picks: List<String>, mostUsed: List<String>, recent: List<String>) {
        out.addAll(picks)
        val mostUsedLeft = ArrayDeque(mostUsed)
        while (out.size < VISIBLE - RECENT_SLOTS && mostUsedLeft.isNotEmpty()) out.add(mostUsedLeft.removeFirst())
        var recentAdded = 0
        for (emoji in recent) {
            if (out.size >= VISIBLE || recentAdded >= RECENT_SLOTS) break
            if (out.add(emoji)) recentAdded++
        }
        out.addAll(mostUsedLeft)
        out.addAll(recent)
    }

    private class Row(private val display: (String) -> String) {
        val list = mutableListOf<String>()
        private val keys = mutableSetOf<String>()
        val size get() = list.size

        fun add(emoji: String): Boolean {
            if (!keys.add(EmojiKeys.normalise(emoji))) return false
            list += display(emoji)
            return true
        }

        fun addAll(emojis: List<String>) = emojis.forEach { add(it) }
    }
}
