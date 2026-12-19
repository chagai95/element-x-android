/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.calllink

import com.google.common.truth.Truth.assertThat
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules.CallLink
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules.Source
import org.junit.Test

class CallLinkRulesTest {
    @Test
    fun `normalize accepts web links and adds https to a bare host`() {
        assertThat(CallLinkRules.normalize("https://meet.chagai.website/molly")).isEqualTo("https://meet.chagai.website/molly")
        assertThat(CallLinkRules.normalize("  meet.chagai.website/molly ")).isEqualTo("https://meet.chagai.website/molly")
        assertThat(CallLinkRules.normalize("HTTPS://Meet.Google.com/abc-defg-hij")).isEqualTo("https://meet.google.com/abc-defg-hij")
        assertThat(CallLinkRules.normalize("http://example.org:8080/x?y=1#z")).isEqualTo("http://example.org:8080/x?y=1#z")
        assertThat(CallLinkRules.normalize("https://meet.chagai.website/molly#config.startWithVideoMuted=true"))
            .isEqualTo("https://meet.chagai.website/molly#config.startWithVideoMuted=true")
    }

    @Test
    fun `normalize refuses what is not a web link`() {
        listOf(
            null, "", "   ", "molly", "javascript:alert(1)", "intent://x#Intent;end", "org.jitsi.meet://meet.chagai.website/x",
            "file:///sdcard/x", "https://", "https://nodot/x", "https://a b.com", "https://user@evil.com/x", "https://.com",
        ).forEach { assertThat(CallLinkRules.normalize(it)).isNull() }
    }

    @Test
    fun `parseUrl reads the stored document`() {
        assertThat(CallLinkRules.parseUrl("""{"url":"https://meet.chagai.website/molly"}""")).isEqualTo("https://meet.chagai.website/molly")
        assertThat(CallLinkRules.parseUrl("{}")).isNull()
        assertThat(CallLinkRules.parseUrl("""{"url":""}""")).isNull()
        assertThat(CallLinkRules.parseUrl("""{"url":42}""")).isNull()
        assertThat(CallLinkRules.parseUrl("""{"url":"javascript:alert(1)"}""")).isNull()
        assertThat(CallLinkRules.parseUrl("not json")).isNull()
        assertThat(CallLinkRules.parseUrl(null)).isNull()
    }

    @Test
    fun `his own account data wins over the room state`() {
        val room = """{"url":"https://meet.jit.si/room"}"""
        val mine = """{"url":"https://meet.chagai.website/molly"}"""
        assertThat(CallLinkRules.effective(room, mine)).isEqualTo(CallLink("https://meet.chagai.website/molly", Source.MINE))
        assertThat(CallLinkRules.effective(room, null)).isEqualTo(CallLink("https://meet.jit.si/room", Source.ROOM))
        assertThat(CallLinkRules.effective(room, "{}")).isEqualTo(CallLink("https://meet.jit.si/room", Source.ROOM))
        // chagai.50: the other person's link only when there is nothing of our own
        assertThat(CallLinkRules.effective(room, null, "https://meet.chagai.website/theirs")).isEqualTo(CallLink("https://meet.jit.si/room", Source.ROOM))
        assertThat(CallLinkRules.effective(null, "{}", "meet.chagai.website/theirs")).isEqualTo(CallLink("https://meet.chagai.website/theirs", Source.THEIRS))
        assertThat(CallLinkRules.effective(null, null, "javascript:x")).isNull()
        assertThat(CallLinkRules.effective(null, null)).isNull()
    }

    @Test
    fun `content json round-trips and blank clears`() {
        assertThat(CallLinkRules.parseUrl(CallLinkRules.contentJson("https://meet.chagai.website/molly"))).isEqualTo("https://meet.chagai.website/molly")
        assertThat(CallLinkRules.contentJson(null)).isEqualTo("{}")
        assertThat(CallLinkRules.display("https://meet.chagai.website/molly/")).isEqualTo("meet.chagai.website/molly")
    }

    @Test
    fun `a classic call rings for the rest of its 60 s, never for a late push`() {
        assertThat(CallLinkRules.legacyRingUntil(eventTs = 1_000, nowMs = 3_000)).isEqualTo(61_000)
        // Phone clock 4 s behind the server: still a full minute, not 64 s.
        assertThat(CallLinkRules.legacyRingUntil(eventTs = 10_000, nowMs = 6_000)).isEqualTo(66_000)
        assertThat(CallLinkRules.legacyRingUntil(eventTs = 0, nowMs = 56_000)).isNull()
        assertThat(CallLinkRules.legacyRingUntil(eventTs = 0, nowMs = 600_000)).isNull()
        assertThat(CallLinkRules.legacyRingUntil(eventTs = 0, nowMs = 50_000)).isEqualTo(60_000)
    }
}
