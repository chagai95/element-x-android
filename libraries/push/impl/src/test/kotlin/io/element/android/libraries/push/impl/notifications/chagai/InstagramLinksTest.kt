/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InstagramLinksTest {
    private val reel = "https://www.instagram.com/reel/DgFwdNYNfYe/"

    @Test
    fun `plain bare link`() {
        assertThat(InstagramLinks.first(null, reel)).isEqualTo(reel)
        assertThat(InstagramLinks.first(null, "look $reel.")).isEqualTo(reel)
    }

    @Test
    fun `markdown link opens the target, query string kept`() {
        val target = "$reel?id=403684575&is_sponsored=false&is_ineligible_for_clips_chaining=false"
        assertThat(InstagramLinks.first(null, "[$reel]($target)")).isEqualTo(target)
    }

    @Test
    fun `reels, p, tv, stories and instagr_am`() {
        assertThat(InstagramLinks.first(null, "https://instagram.com/reels/abc/")).isEqualTo("https://instagram.com/reels/abc/")
        assertThat(InstagramLinks.first(null, "https://www.instagram.com/p/xyz/?img_index=2")).isEqualTo("https://www.instagram.com/p/xyz/?img_index=2")
        assertThat(InstagramLinks.first(null, "https://www.instagram.com/tv/q1")).isEqualTo("https://www.instagram.com/tv/q1")
        assertThat(InstagramLinks.first(null, "https://www.instagram.com/stories/someone/123/")).isEqualTo("https://www.instagram.com/stories/someone/123/")
        assertThat(InstagramLinks.first(null, "https://instagr.am/p/abc")).isEqualTo("https://instagr.am/p/abc")
    }

    @Test
    fun `scheme-less link gets https`() {
        assertThat(InstagramLinks.first(null, "see instagram.com/reel/abc/")).isEqualTo("https://instagram.com/reel/abc/")
    }

    @Test
    fun `no link, profile pages and other sites are not matched`() {
        assertThat(InstagramLinks.first(null, "hello there")).isNull()
        assertThat(InstagramLinks.first(null, "https://www.instagram.com/someuser/")).isNull()
        assertThat(InstagramLinks.first(null, "https://example.org/reel/abc")).isNull()
        assertThat(InstagramLinks.first(null, null)).isNull()
    }

    @Test
    fun `two links - the first Instagram one wins`() {
        val second = "https://www.instagram.com/p/second/"
        assertThat(InstagramLinks.first(null, "https://example.org/x $reel and $second")).isEqualTo(reel)
    }

    @Test
    fun `look-alike hosts never match`() {
        for (bad in listOf(
            "https://notinstagram.com/reel/abc/",
            "https://instagram.com.evil.com/reel/abc/",
            "https://www.instagram.com.evil.com/reel/abc/",
            "https://evil.com/instagram.com/reel/abc/",
            "https://instagram.com@evil.com/reel/abc/",
            "https://evil.com@instagram.com/reel/abc/",
            "https://fakeinstagr.am/p/abc",
            "https://instagr.am.evil.com/p/abc",
            "[https://www.instagram.com/reel/abc/](https://instagram.com.evil.com/reel/abc/)",
        )) {
            assertThat(InstagramLinks.first(null, bad)).isNull()
        }
    }

    @Test
    fun `falls back to the html href when the text has none`() {
        val html = "<a href=\"https://www.instagram.com/reel/abc/?a=1&amp;b=2\">watch</a>"
        assertThat(InstagramLinks.first(html, "watch")).isEqualTo("https://www.instagram.com/reel/abc/?a=1&b=2")
    }

    /** The real bridged Reel of 2026-11-26 (an m.video whose caption is this body). */
    @Test
    fun `the exact bridge body - markdown link whose target carries the query`() {
        val body = "[https://www.instagram.com/reel/DgIrYCBjGmQ/](https://www.instagram.com/reel/DgIrYCBjGmQ/?id=4037667833378531728_981925837&is_sponsored=false&is_ineligible_for_clips_chaining=false)"
        val target = "https://www.instagram.com/reel/DgIrYCBjGmQ/?id=4037667833378531728_981925837&is_sponsored=false&is_ineligible_for_clips_chaining=false"
        val html = "<p><a href=\"https://www.instagram.com/reel/DgIrYCBjGmQ/?id=4037667833378531728_981925837&amp;is_sponsored=false&amp;is_ineligible_for_clips_chaining=false\">https://www.instagram.com/reel/DgIrYCBjGmQ/</a></p>"
        assertThat(InstagramLinks.first(null, body)).isEqualTo(target)
        assertThat(InstagramLinks.first(html, body)).isEqualTo(target)
        assertThat(InstagramLinks.first(html, null)).isEqualTo(target)
        assertThat(InstagramLinks.first(null, "https://www.instagram.com/reel/DgIrYCBjGmQ/")).isEqualTo("https://www.instagram.com/reel/DgIrYCBjGmQ/")
    }
}
