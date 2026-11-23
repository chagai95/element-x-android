/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRingDecider
import org.junit.Test

/**
 * The vanishing "Open link" (chagai.23 and older): the callbot posts two messages 2-4 s apart
 * ("… turned on their mic" then "… in the call room with you now"); the second started a new
 * early ring that replaced the first one's notification with a link-less placeholder, leaving
 * only Dismiss. Now the second is folded into the ring that is going.
 */
class FollowUpRingTest {
    private val link = "https://meet.chagai.website/chagaitalkNow#config.prejoinConfig.enabled=false"

    private val going = IncomingRing(
        id = "\$first",
        kind = IncomingRing.Kind.WebsiteVisitor,
        sessionId = "@me:chagai.website",
        roomId = "!yxtimoKaUBDoOnQjts:chagai.website",
        roomName = "Chagai Website Ping",
        senderName = "callbot",
        body = "📞 the visitor in your call room turned on their mic 🎤",
        linkUrl = link,
        bridge = null,
        receivedAtMillis = 1_000L,
    )

    private val earlyFollowUp = going.copy(
        id = "\$second",
        kind = IncomingRing.Kind.ChatMessage,
        roomName = null,
        senderName = null,
        body = null,
        linkUrl = null,
        early = true,
        receivedAtMillis = 3_000L,
    )

    @Test
    fun `a bare push for a second message keeps the ring, its id and its link`() {
        val merged = IncomingRingDecider.absorb(going, earlyFollowUp)
        assertThat(merged.id).isEqualTo("\$first")
        assertThat(merged.linkUrl).isEqualTo(link)
        assertThat(merged.kind).isEqualTo(IncomingRing.Kind.WebsiteVisitor)
        assertThat(merged.body).isEqualTo(going.body)
        assertThat(merged.hasPrimaryAction).isTrue()
    }

    @Test
    fun `the fetched second message brings its text and link, never removing one`() {
        val fetched = earlyFollowUp.copy(early = false, kind = IncomingRing.Kind.WebsiteVisitor, body = "📞 someone is … in the call room with you now 🤙", linkUrl = "$link&x=2")
        val merged = IncomingRingDecider.absorb(going, fetched)
        assertThat(merged.id).isEqualTo("\$first")
        assertThat(merged.body).contains("in the call room with you now")
        assertThat(merged.linkUrl).isEqualTo("$link&x=2")
        val withoutLink = IncomingRingDecider.absorb(going, fetched.copy(linkUrl = null))
        assertThat(withoutLink.linkUrl).isEqualTo(link)
    }

    @Test
    fun `an early ring keeps a link a follow-up already brought when its own fetch lands`() {
        val earlyFirst = going.copy(linkUrl = null, body = null, early = true)
        val withFollowUpLink = IncomingRingDecider.absorb(earlyFirst, going.copy(id = "\$second"))
        val refined = IncomingRingDecider.absorb(withFollowUpLink, going.copy(linkUrl = null)).copy(early = false)
        assertThat(refined.id).isEqualTo("\$first")
        assertThat(refined.linkUrl).isEqualTo(link)
        assertThat(refined.early).isFalse()
    }

    @Test
    fun `after he answered or dismissed, the same chat stays quiet for 30 seconds`() {
        assertThat(IncomingRingDecider.isQuietAfterHandled(null, 10_000)).isFalse()
        assertThat(IncomingRingDecider.isQuietAfterHandled(10_000, 12_000)).isTrue()
        assertThat(IncomingRingDecider.isQuietAfterHandled(10_000, 10_000 + IncomingRingDecider.QUIET_AFTER_HANDLED_MILLIS)).isTrue()
        assertThat(IncomingRingDecider.isQuietAfterHandled(10_000, 10_001 + IncomingRingDecider.QUIET_AFTER_HANDLED_MILLIS)).isFalse()
    }

    @Test
    fun `the app link travels with the ring`() {
        val r = going.copy(kind = IncomingRing.Kind.BridgedCall, linkUrl = null, appLink = "tg://openmessage?user_id=1")
        assertThat(IncomingRingDecider.absorb(r, earlyFollowUp).appLink).isEqualTo("tg://openmessage?user_id=1")
    }
}
