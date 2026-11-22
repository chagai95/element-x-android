/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.emojibasebindings.Emoji
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class EmojiKeysTest {
    @Test
    fun `skin tones and variation selectors fold into one key`() {
        assertThat(EmojiKeys.normalise("👍🏽")).isEqualTo(EmojiKeys.normalise("👍"))
        assertThat(EmojiKeys.normalise("👍️")).isEqualTo("👍")
        assertThat(EmojiKeys.normalise("❤️")).isEqualTo(EmojiKeys.normalise("❤"))
        // Gendered ZWJ sequences stay their own emoji.
        assertThat(EmojiKeys.normalise("🤷‍♂️")).isNotEqualTo(EmojiKeys.normalise("🤷"))
        assertThat(EmojiKeys.hasSkinTone("👍🏽")).isTrue()
        assertThat(EmojiKeys.hasSkinTone("👍️")).isFalse()
    }

    @Test
    fun `text reactions are not emojis`() {
        listOf("❤️", "👍🏽", "🤷‍♂️", "🇨🇭", "1️⃣", "©️", "🏳️‍🌈").forEach { assertThat(EmojiKeys.isEmoji(it)).isTrue() }
        listOf("thx", "", "+1", "ok 👍", "mxc://chagai.website/abc", "a").forEach { assertThat(EmojiKeys.isEmoji(it)).isFalse() }
    }
}

class EmojiFavoritesDocTest {
    @Test
    fun `record counts by key, keeps his latest form, skips text`() {
        val doc = EmojiFavoritesDoc()
            .record("👍", 1)
            .record("👍🏽", 2)
            .record("thx", 3)
        assertThat(doc.stats).hasSize(1)
        assertThat(doc.stats.getValue("👍")).isEqualTo(EmojiStat(count = 2, lastUsed = 2, emoji = "👍🏽"))
    }

    @Test
    fun `merge takes max per emoji and never double counts`() {
        val phone = EmojiFavoritesDoc(stats = mapOf("❤" to EmojiStat(10, 100, "❤️"), "😂" to EmojiStat(1, 300, "😂")))
        val server = EmojiFavoritesDoc(stats = mapOf("❤" to EmojiStat(19_000, 200, "❤"), "🎉" to EmojiStat(5, 50, "🎉")))
        val merged = phone.merge(server)
        assertThat(merged.stats.getValue("❤")).isEqualTo(EmojiStat(19_000, 200, "❤"))
        assertThat(merged.stats.keys).containsExactly("❤", "😂", "🎉")
        assertThat(merged.merge(server)).isEqualTo(merged)
        assertThat(merged.merge(phone)).isEqualTo(merged)
    }

    @Test
    fun `a newer reset wins over old counts from the other side`() {
        val old = EmojiFavoritesDoc(stats = mapOf("❤" to EmojiStat(10, 100, "❤️")))
        val reset = old.reset(now = 500).record("😂", 600)
        assertThat(reset.merge(old).stats.keys).containsExactly("😂")
        assertThat(old.merge(reset).stats.keys).containsExactly("😂")
        assertThat(old.merge(reset).resetAt).isEqualTo(500)
    }

    @Test
    fun `newer picks and mode win`() {
        val a = EmojiFavoritesDoc().withPicks(listOf("❤️", "😂"), now = 10)
        val b = EmojiFavoritesDoc().withMode(ReactionsMode.RECENT, now = 20)
        assertThat(a.merge(b).mode).isEqualTo(ReactionsMode.RECENT)
        assertThat(a.merge(b).picks).isEmpty()
        assertThat(b.merge(a).settingsAt).isEqualTo(20)
    }

    @Test
    fun `picks are unique per emoji`() {
        assertThat(EmojiFavoritesDoc().withPicks(listOf("👍", "👍🏽", "😂"), 1).picks).containsExactly("👍", "😂").inOrder()
    }

    @Test
    fun `json round trip, and the server seed format reads`() {
        val doc = EmojiFavoritesDoc(
            stats = mapOf("❤" to EmojiStat(3, 4, "❤️"), "👍" to EmojiStat(1, 2, "👍🏽")),
            resetAt = 7,
            picks = listOf("😂", "❤️"),
            mode = ReactionsMode.MOST_USED,
            settingsAt = 9,
        )
        assertThat(EmojiFavoritesDoc.fromJson(doc.toJson())).isEqualTo(doc)
        val seeded = """{"v":1,"stats":{"❤️":{"n":19823,"t":1795368402682,"e":"❤️"}},"reset_ts":0,"seeded_ts":1,"mode":"smart","picks":[],"settings_ts":0}"""
        val read = EmojiFavoritesDoc.fromJson(seeded)
        assertThat(read.stats.getValue("❤")).isEqualTo(EmojiStat(19823, 1795368402682, "❤️"))
        assertThat(EmojiFavoritesDoc.fromJson("not json")).isEqualTo(EmojiFavoritesDoc())
        assertThat(EmojiFavoritesDoc.fromJson(null)).isEqualTo(EmojiFavoritesDoc())
    }
}

class QuickRowOrderTest {
    private val suggested = listOf("👍️", "👎️", "🔥", "❤️", "👏")
    private val stats = mapOf(
        "❤" to EmojiStat(100, 10, "❤️"),
        "👍" to EmojiStat(50, 20, "👍️"),
        "🎉" to EmojiStat(40, 30, "🎉"),
        "😂" to EmojiStat(30, 40, "😂"),
        "😍" to EmojiStat(20, 50, "😍"),
        "😢" to EmojiStat(10, 60, "😢"),
        "🙏" to EmojiStat(2, 900, "🙏🏽"),
        "🚀" to EmojiStat(1, 800, "🚀"),
    )

    @Test
    fun `smart without picks - five most used, then the two latest, then the rest`() {
        val row = QuickRowOrder.order(EmojiFavoritesDoc(stats = stats), suggested, emptyList())
        assertThat(row.take(7)).containsExactly("❤️", "👍️", "🎉", "😂", "😍", "🙏🏽", "🚀").inOrder()
        assertThat(row[7]).isEqualTo("😢")
        // Suggestions only at the end, deduplicated.
        assertThat(row.drop(8)).containsExactly("👎️", "🔥", "👏").inOrder()
    }

    @Test
    fun `smart with picks - picks first, then most used, recent still visible`() {
        val doc = EmojiFavoritesDoc(stats = stats, picks = listOf("😂", "🔥"))
        val row = QuickRowOrder.order(doc, suggested, emptyList())
        assertThat(row.take(7)).containsExactly("😂", "🔥", "❤️", "👍️", "🎉", "🙏🏽", "🚀").inOrder()
    }

    @Test
    fun `smart with seven picks fills the visible row with picks`() {
        val picks = listOf("1️⃣", "2️⃣", "3️⃣", "4️⃣", "5️⃣", "6️⃣", "7️⃣")
        val row = QuickRowOrder.order(EmojiFavoritesDoc(stats = stats, picks = picks), suggested, emptyList())
        assertThat(row.take(7)).isEqualTo(picks)
    }

    @Test
    fun `other modes put their list first`() {
        val doc = EmojiFavoritesDoc(stats = stats, picks = listOf("🔥"))
        assertThat(QuickRowOrder.order(doc.copy(mode = ReactionsMode.MOST_USED), suggested, emptyList()).take(3))
            .containsExactly("❤️", "👍️", "🎉").inOrder()
        assertThat(QuickRowOrder.order(doc.copy(mode = ReactionsMode.RECENT), suggested, emptyList()).take(3))
            .containsExactly("🙏🏽", "🚀", "😢").inOrder()
        assertThat(QuickRowOrder.order(doc.copy(mode = ReactionsMode.PICKS), suggested, emptyList()).first()).isEqualTo("🔥")
    }

    @Test
    fun `empty statistics fall back to upstream`() {
        val row = QuickRowOrder.order(EmojiFavoritesDoc(), suggested, listOf("🥳"))
        assertThat(row).containsExactly("🥳", "👍️", "👎️", "🔥", "❤️", "👏").inOrder()
    }

    @Test
    fun `display maps to the canonical form and duplicates by key are dropped`() {
        val doc = EmojiFavoritesDoc(stats = mapOf("❤" to EmojiStat(5, 1, "❤")))
        val row = QuickRowOrder.order(doc, suggested, emptyList()) { if (it == "❤") "❤️" else it }
        assertThat(row.first()).isEqualTo("❤️")
        assertThat(row.count { EmojiKeys.normalise(it) == "❤" }).isEqualTo(1)
    }
}

class FavoriteTabsTest {
    private fun emoji(unicode: String) = Emoji("", unicode, persistentListOf(), persistentListOf(), unicode, null)

    @Test
    fun `his skin tone is kept, unknown emojis still show, duplicates dropped`() {
        val byKey = mapOf("👍" to emoji("👍️"), "❤" to emoji("❤️"))
        val out = FavoriteTabs.toEmojis(listOf("👍🏽", "❤", "❤️", "🫨"), byKey)
        assertThat(out.map { it.unicode }).containsExactly("👍🏽", "❤️", "🫨").inOrder()
    }

    @Test
    fun `no tabs without favourites`() {
        assertThat(FavoriteTabs.withFavoriteTabs(emptyList(), emptyList(), null)).isEmpty()
        assertThat(FavoriteTabs.withFavoriteTabs(emptyList(), emptyList(), EmojiFavoritesDoc())).isEmpty()
    }

    @Test
    fun `move reorders picks`() {
        assertThat(listOf("a", "b", "c").move(2, 0)).containsExactly("c", "a", "b").inOrder()
        assertThat(listOf("a", "b").move(0, 5)).containsExactly("a", "b").inOrder()
    }
}
