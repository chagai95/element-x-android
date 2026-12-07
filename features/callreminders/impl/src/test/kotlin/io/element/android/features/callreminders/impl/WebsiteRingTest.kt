/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRingDecider
import io.element.android.features.callreminders.impl.incoming.IncomingRingScreenRules
import io.element.android.features.callreminders.impl.remote.RemoteRing
import org.junit.Test

/**
 * chagai.34 — "Ring my phone" on the website rings like a **call**, once, and can always be
 * dismissed. His report (7 Dec 2026, ring r-32218d): it rang at alarm volume, had no Dismiss, rang
 * again, and could not be got rid of. Cause: every server ring was stored as a *reminder alarm*
 * (alarm stream at maximum, Done/Snooze, re-rings every few minutes until "Done").
 *
 * The bodies below are byte-for-byte what the callping relay sends (v1.4 and v1.5, see
 * matrix-os/callping/relay.py `_build_app_ring` and its selftest) — change one, change the other.
 */
class WebsiteRingTest {
    private val me = "@me:chagai.website"
    private val callbot = "@callbot:chagai.website"
    private val ringRoom = "!gXUNwwrV5-My6GOcUPF6ducwqjeMBvcGaoO5xzOFxrk"
    private val pingRoom = "!yxtimoKaUBDoOnQjts:chagai.website"

    /** Relay v1.4: what rang on 7 Dec. */
    private val v14 = "📞 RING: someone on the website tapped \"Ring my phone\" and wants to talk 🤠\n" +
        "🔔 r-32218d · sent 1796638192230 · ttl 90"

    /** Relay v1.5: the call link and who rang, between the first and the last line. */
    private val v15 = "📞 RING: someone on the website tapped \"Ring my phone\" and wants to talk 🤠\n" +
        "🔗 https://meet.chagai.website/chagaitalkNow\n" +
        "🕚 Mon 7 Dec, 11:09 · 📍 Kuching, Sarawak, Malaysia (TM TECHNOLOGY SERVICES)\n" +
        "👤 same visit as the join ping (visit #1)\n" +
        "🌐 IP 203.106.1.2\n" +
        "↩️ came from linkedin.com\n" +
        "📱 Chrome on Android (phone)\n" +
        "🔔 r-9a7e77 · sent 1796639724931 · ttl 90"

    // --- the wire format -------------------------------------------------------------------

    @Test
    fun `a v1_5 ring carries the link and who rang, and still parses as before`() {
        val request = RemoteRing.parse(v15)!!
        assertThat(request.id).isEqualTo("r-9a7e77")
        assertThat(request.reason).isEqualTo("someone on the website tapped \"Ring my phone\" and wants to talk 🤠")
        assertThat(request.sentAtMillis).isEqualTo(1796639724931)
        assertThat(request.ttlMillis).isEqualTo(90_000)
        assertThat(request.linkUrl).isEqualTo("https://meet.chagai.website/chagaitalkNow")
        assertThat(request.detail!!.lines()).containsExactly(
            "🕚 Mon 7 Dec, 11:09 · 📍 Kuching, Sarawak, Malaysia (TM TECHNOLOGY SERVICES)",
            "👤 same visit as the join ping (visit #1)",
            "🌐 IP 203.106.1.2",
            "↩️ came from linkedin.com",
            "📱 Chrome on Android (phone)",
        ).inOrder()
    }

    @Test
    fun `a v1_4 ring has no link and no detail and is still a ring`() {
        val request = RemoteRing.parse(v14)!!
        assertThat(request.id).isEqualTo("r-32218d")
        assertThat(request.linkUrl).isNull()
        assertThat(request.detail).isNull()
    }

    @Test
    fun `only an http link is a link, and a forged marker line is never detail`() {
        val request = RemoteRing.parse(
            "📞 RING: hi\n🔗 javascript:alert(1)\n📞 RING: second\nwho line\n🔔 r-1 · sent 5 · ttl 90"
        )!!
        assertThat(request.linkUrl).isNull()
        assertThat(request.detail).isEqualTo("who line")
        assertThat(RemoteRing.parse("📞 RING: hi\n🔗 https://a.example/x y\n🔔 r-1 · sent 5")!!.linkUrl).isNull()
    }

    @Test
    fun `the detail is capped so a huge message cannot fill the call screen`() {
        val many = (1..30).joinToString("\n") { "line $it " + "x".repeat(400) }
        val request = RemoteRing.parse("📞 RING: hi\n$many\n🔔 r-1 · sent 5 · ttl 90")!!
        assertThat(request.detail!!.lines()).hasSize(6)
        assertThat(request.detail!!.lines().all { it.length <= 160 }).isTrue()
    }

    // --- call or alarm ---------------------------------------------------------------------

    @Test
    fun `the website's ring is a call, a ring that backs up a reminder stays an alarm`() {
        assertThat(RemoteRing.styleOf(RemoteRing.parse(v14)!!)).isEqualTo(RemoteRing.Style.Call)
        assertThat(RemoteRing.styleOf(RemoteRing.parse(v15)!!)).isEqualTo(RemoteRing.Style.Call)
        val backup = RemoteRing.parse("📞 RING: Call Elisheva\n🔔 r-1 · sent 1793538785000 · ttl 60 · reminder 42")!!
        assertThat(RemoteRing.styleOf(backup)).isEqualTo(RemoteRing.Style.Alarm)
    }

    @Test
    fun `the website's ring becomes a website-visitor call with the link and who rang`() {
        val ring = RemoteRing.toIncomingRing(RemoteRing.parse(v15)!!, ringRoom, callbot, me)
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.WebsiteVisitor)
        assertThat(ring.id).isEqualTo("ring-r-9a7e77")
        assertThat(ring.roomId).isEqualTo(ringRoom)
        assertThat(ring.sessionId).isEqualTo(me)
        assertThat(ring.linkUrl).isEqualTo("https://meet.chagai.website/chagaitalkNow")
        assertThat(ring.hasPrimaryAction).isTrue()
        assertThat(ring.detail).contains("IP 203.106.1.2")
        assertThat(ring.early).isFalse()
        assertThat(ring.receivedAtMillis).isEqualTo(1796639724931)
    }

    @Test
    fun `a ring from an old relay has no Open button but is still a dismissable call`() {
        val ring = RemoteRing.toIncomingRing(RemoteRing.parse(v14)!!, ringRoom, callbot, me)
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.WebsiteVisitor)
        assertThat(ring.hasPrimaryAction).isFalse()
    }

    @Test
    fun `his own ring-now script shows its reason as the caller`() {
        val ring = RemoteRing.toIncomingRing(RemoteRing.parse("📞 RING: Leave for the train\n🔔 r-7 · sent 5 · ttl 90")!!, ringRoom, me, me)
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.ChatMessage)
        assertThat(ring.senderName).isEqualTo("Leave for the train")
    }

    @Test
    fun `the ring survives the trip through intent extras with its detail`() {
        // readFrom / writeTo need an Intent; the fields they carry are pinned here instead.
        val ring = RemoteRing.toIncomingRing(RemoteRing.parse(v15)!!, ringRoom, callbot, me)
        assertThat(ring.copy()).isEqualTo(ring)
        assertThat(ring.detail!!.lines()).hasSize(5)
    }

    // --- the sound -------------------------------------------------------------------------

    @Test
    fun `a website visitor and a bridged call ring like a phone call, a ringing chat like an alarm`() {
        assertThat(IncomingRingDecider.ringsLikePhoneCall(IncomingRing.Kind.WebsiteVisitor)).isTrue()
        assertThat(IncomingRingDecider.ringsLikePhoneCall(IncomingRing.Kind.BridgedCall)).isTrue()
        assertThat(IncomingRingDecider.ringsLikePhoneCall(IncomingRing.Kind.ChatMessage)).isFalse()
    }

    // --- one tap, one ring -----------------------------------------------------------------

    private fun websiteRing(id: String, room: String) = IncomingRing(
        id = id, kind = IncomingRing.Kind.WebsiteVisitor, sessionId = me, roomId = room, roomName = null,
        senderName = null, body = null, linkUrl = null, bridge = null, receivedAtMillis = 1_000L,
    )

    @Test
    fun `the website is one caller whichever chat it writes into`() {
        val fromPingChat = websiteRing("\$ping", pingRoom)
        val fromRingRequest = RemoteRing.toIncomingRing(RemoteRing.parse(v15)!!, ringRoom, callbot, me)
        assertThat(IncomingRingDecider.sameCaller(fromPingChat, fromRingRequest)).isTrue()
        assertThat(IncomingRingDecider.sameCaller(fromRingRequest, fromPingChat)).isTrue()
        assertThat(IncomingRingDecider.callerKey(fromPingChat)).isEqualTo(IncomingRingDecider.callerKey(fromRingRequest))
    }

    @Test
    fun `folding the ring request into a ring that is going adds the link and who rang`() {
        val going = websiteRing("\$ping", pingRoom)
        val merged = IncomingRingDecider.absorb(going, RemoteRing.toIncomingRing(RemoteRing.parse(v15)!!, ringRoom, callbot, me))
        assertThat(merged.id).isEqualTo("\$ping")
        assertThat(merged.linkUrl).isEqualTo("https://meet.chagai.website/chagaitalkNow")
        assertThat(merged.detail).contains("Kuching")
        // and a later bare push never takes them away again
        val again = IncomingRingDecider.absorb(merged, websiteRing("\$later", pingRoom).copy(early = true))
        assertThat(again.linkUrl).isEqualTo(merged.linkUrl)
        assertThat(again.detail).isEqualTo(merged.detail)
    }

    @Test
    fun `two different chats are two callers, and another account's website ring is not his`() {
        val chatA = websiteRing("\$a", "!a:chagai.website").copy(kind = IncomingRing.Kind.ChatMessage)
        val chatB = websiteRing("\$b", "!b:chagai.website").copy(kind = IncomingRing.Kind.ChatMessage)
        assertThat(IncomingRingDecider.sameCaller(chatA, chatB)).isFalse()
        assertThat(IncomingRingDecider.sameCaller(chatA, chatA.copy(id = "\$a2"))).isTrue()
        val other = websiteRing("\$x", pingRoom).copy(sessionId = "@other:chagai.website")
        assertThat(IncomingRingDecider.sameCaller(websiteRing("\$y", pingRoom), other)).isFalse()
        // a bridged WhatsApp call is not "the website"
        val call = websiteRing("\$c", "!wa:chagai.website").copy(kind = IncomingRing.Kind.BridgedCall)
        assertThat(IncomingRingDecider.sameCaller(websiteRing("\$y", pingRoom), call)).isFalse()
    }

    @Test
    fun `after he dismissed a website ring the website stays quiet for 30 seconds in every chat`() {
        // The quiet period is kept per caller key, so the ping-chat message that follows the ring
        // request (or the other way round) finds it.
        val dismissed = RemoteRing.toIncomingRing(RemoteRing.parse(v15)!!, ringRoom, callbot, me)
        val followUp = websiteRing("\$ping", pingRoom)
        assertThat(IncomingRingDecider.callerKey(followUp)).isEqualTo(IncomingRingDecider.callerKey(dismissed))
        assertThat(IncomingRingDecider.isQuietAfterHandled(handledAtMillis = 10_000L, nowMillis = 12_000L)).isTrue()
        assertThat(IncomingRingDecider.isQuietAfterHandled(handledAtMillis = 10_000L, nowMillis = 41_000L)).isFalse()
    }

    // --- the screen can always be dismissed ---------------------------------------------------

    @Test
    fun `the call screen always shows and acts on the ring that is going now`() {
        val opened = websiteRing("\$old", pingRoom)
        val replacement = websiteRing("\$new", "!other:chagai.website").copy(kind = IncomingRing.Kind.ChatMessage)
        // chagai.33 kept showing `opened` here, so Dismiss hit a ring that was gone.
        assertThat(IncomingRingScreenRules.shown(going = replacement, opened = opened)).isEqualTo(replacement)
        assertThat(IncomingRingScreenRules.shown(going = null, opened = opened)).isEqualTo(opened)
    }

    @Test
    fun `who is ringing is shown under the subtitle`() {
        assertThat(IncomingRingScreenRules.subtitle("and wants to talk", "🕚 11:09 · 📍 Bern\n🌐 IP 1.2.3.4"))
            .isEqualTo("and wants to talk\n🕚 11:09 · 📍 Bern\n🌐 IP 1.2.3.4")
        assertThat(IncomingRingScreenRules.subtitle("and wants to talk", null)).isEqualTo("and wants to talk")
        assertThat(IncomingRingScreenRules.subtitle("", "x")).isEqualTo("x")
    }

    // --- old alarms -------------------------------------------------------------------------

    @Test
    fun `only ring-request reminders are retired, never a real reminder`() {
        assertThat(RemoteRing.isLegacyWebsiteAlarm("ring-r-32218d")).isTrue()
        assertThat(RemoteRing.isLegacyWebsiteAlarm("server-42")).isFalse()
        assertThat(RemoteRing.isLegacyWebsiteAlarm("derived-1a2b")).isFalse()
        assertThat(RemoteRing.isLegacyWebsiteAlarm("test-ring")).isFalse()
    }
}
