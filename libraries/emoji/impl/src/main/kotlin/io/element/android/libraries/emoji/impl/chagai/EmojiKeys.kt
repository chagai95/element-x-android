/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

/**
 * How a reaction key is counted: skin tones and the emoji/text variation selectors are folded
 * together ("👍🏽", "👍" and "👍️" are one emoji), and anything that is not an emoji (a text
 * reaction such as "thx", an mxc:// sticker) is not counted at all.
 *
 * Same rule as the server-side seeding script (`matrix-os/bin/emoji-stats-seed.py`).
 */
object EmojiKeys {
    private const val ZWJ = 0x200D
    private const val VS15 = 0xFE0E
    private const val VS16 = 0xFE0F
    private const val KEYCAP = 0x20E3
    private val SKIN_TONES = 0x1F3FB..0x1F3FF

    /** The counting key: [emoji] without skin tones and variation selectors. */
    fun normalise(emoji: String): String = buildString {
        emoji.codePoints().forEach { cp ->
            if (cp != VS15 && cp != VS16 && cp !in SKIN_TONES) appendCodePoint(cp)
        }
    }

    fun hasSkinTone(emoji: String): Boolean = emoji.codePoints().anyMatch { it in SKIN_TONES }

    fun isEmoji(text: String): Boolean {
        if (text.isEmpty() || text.length > 16) return false
        val cps = text.codePoints().toArray()
        val keycap = KEYCAP in cps
        var hasPictograph = false
        for (cp in cps) {
            when {
                isEmojiCodePoint(cp) -> if (cp != ZWJ && cp != VS16 && cp != KEYCAP) hasPictograph = true
                keycap && (cp == '#'.code || cp == '*'.code || cp in '0'.code..'9'.code) -> Unit
                else -> return false
            }
        }
        return hasPictograph || keycap
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF || cp in 0x2190..0x21FF || cp in 0x25A0..0x25FF ||
            cp in 0xE0020..0xE007F ||
            cp == ZWJ || cp == VS16 || cp == KEYCAP || cp == 0x00A9 || cp == 0x00AE || cp == 0x203C ||
            cp == 0x2049 || cp == 0x2122 || cp == 0x2139 || cp == 0x24C2 || cp == 0x3030 ||
            cp == 0x303D || cp == 0x3297 || cp == 0x3299
}
