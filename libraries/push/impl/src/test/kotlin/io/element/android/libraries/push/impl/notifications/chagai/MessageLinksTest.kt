/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MessageLinksTest {
    @Test
    fun `the callping message's link comes from the href, which the plain text loses`() {
        val html = "📞 <b>someone opened the website</b> is on chagai.website and wants to talk — " +
            "<a href=\"https://meet.ffmuc.net/chagaitalkNow#config.prejoinConfig.enabled=false&amp;config.p2p.enabled=false\">join the call</a>"
        assertThat(MessageLinks.firstLink(html, "… join the call"))
            .isEqualTo("https://meet.ffmuc.net/chagaitalkNow#config.prejoinConfig.enabled=false&config.p2p.enabled=false")
    }

    @Test
    fun `a plain body's bare link is used, without trailing punctuation`() {
        assertThat(MessageLinks.firstLink(null, "join: https://meet.chagai.website/talk.")).isEqualTo("https://meet.chagai.website/talk")
    }

    @Test
    fun `mentions are not the link, and no link means null`() {
        val html = "<a href=\"https://matrix.to/#/@me:chagai.website\">Me</a> look at <a href='https://example.org/x'>this</a>"
        assertThat(MessageLinks.firstLink(html, null)).isEqualTo("https://example.org/x")
        assertThat(MessageLinks.firstLink("<b>hi</b>", "hi there")).isNull()
    }
}
