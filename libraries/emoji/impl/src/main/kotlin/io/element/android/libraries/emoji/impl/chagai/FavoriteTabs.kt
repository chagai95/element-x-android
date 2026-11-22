/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import io.element.android.emojibasebindings.Emoji
import io.element.android.compound.R as CompoundR
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.emoji.impl.R
import io.element.android.libraries.emoji.impl.picker.EmojiCategory
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Fork (chagai.19): the reaction picker ("+" in the action sheet) opens on "My picks" and
 * "Most used" tabs, in front of upstream's Recent tab and the categories. A tab is left out
 * while it would be empty, so a fresh install looks like upstream.
 */
internal object FavoriteTabs {
    private const val MOST_USED_MAX = 48

    fun withFavoriteTabs(
        categories: List<EmojiCategory>,
        allEmojis: List<Emoji>,
        doc: EmojiFavoritesDoc?,
    ): ImmutableList<EmojiCategory> {
        if (doc == null) return categories.toImmutableList()
        val byKey = HashMap<String, Emoji>(allEmojis.size * 2)
        allEmojis.forEach { byKey.putIfAbsent(EmojiKeys.normalise(it.unicode), it) }
        val picks = toEmojis(doc.picks, byKey)
        val mostUsed = toEmojis(doc.mostUsed().take(MOST_USED_MAX).map { it.emoji }, byKey)
        val extra = buildList {
            if (picks.isNotEmpty()) add(EmojiCategory(R.string.chagai_reactions_tab_picks, IconSource.Resource(CompoundR.drawable.ic_compound_pin), picks))
            if (mostUsed.isNotEmpty()) {
                add(EmojiCategory(R.string.chagai_reactions_tab_most_used, IconSource.Resource(CompoundR.drawable.ic_compound_chart), mostUsed))
            }
        }
        return (extra + categories).toImmutableList()
    }

    /** His form of each emoji (skin tone kept), as an [Emoji] the grid can show; duplicates dropped. */
    fun toEmojis(emojis: List<String>, byKey: Map<String, Emoji>): ImmutableList<Emoji> {
        val seen = HashSet<String>()
        return emojis.mapNotNull { raw ->
            val key = EmojiKeys.normalise(raw)
            if (!seen.add(key)) return@mapNotNull null
            val base = byKey[key]
            when {
                base == null -> Emoji("", raw, persistentListOf(), persistentListOf(), raw, null)
                EmojiKeys.hasSkinTone(raw) -> base.copy(unicode = raw, skins = null)
                else -> base
            }
        }.toImmutableList()
    }
}
