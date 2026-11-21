/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.incoming.Bridge
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRingDecider
import io.element.android.features.callreminders.impl.ui.initialsOf
import org.junit.Test

class IncomingRingDeciderTest {
    private val now = 1_800_000_000_000L
    private val me = "@me:chagai.website"
    private val callbot = "@callbot:chagai.website"
    private val websiteRoom = "!yxtimoKaUBDoOnQjts:chagai.website"

    private fun message(
        body: String? = "📞 someone opened the website is on chagai.website and wants to talk — join the call",
        sender: String = callbot,
        room: String = websiteRoom,
        link: String? = "https://meet.ffmuc.net/chagaitalkNow#config.prejoinConfig.enabled=false",
        at: Long = now - 3_000,
    ) = IncomingRingDecider.Message(
        eventId = "\$e1",
        sessionUserId = me,
        roomId = room,
        roomName = "Chagai Website Ping",
        senderId = sender,
        senderName = "callbot",
        body = body,
        linkUrl = link,
        timestampMillis = at,
    )

    private fun settings(rooms: Set<String> = setOf(websiteRoom), bridged: Boolean = true) =
        IncomingRingDecider.Settings(ringingRooms = rooms, bridgedCallsRing = bridged, callbotUserId = callbot)

    @Test
    fun `a callbot message in a ringing chat rings as a website visitor, with its link`() {
        val ring = IncomingRingDecider.decide(message(), settings(), now)!!
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.WebsiteVisitor)
        assertThat(ring.linkUrl).startsWith("https://meet.ffmuc.net/chagaitalkNow")
        assertThat(ring.hasPrimaryAction).isTrue()
    }

    @Test
    fun `the same message in a chat left on Notify does not ring`() {
        assertThat(IncomingRingDecider.decide(message(), settings(rooms = emptySet()), now)).isNull()
    }

    @Test
    fun `someone else in a ringing chat rings as a chat message`() {
        val ring = IncomingRingDecider.decide(message(sender = "@bot:chagai.website", link = null), settings(), now)!!
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.ChatMessage)
        assertThat(ring.hasPrimaryAction).isFalse()
    }

    @Test
    fun `never my own messages, never a server ring request, never a stale message`() {
        assertThat(IncomingRingDecider.decide(message(sender = me), settings(), now)).isNull()
        assertThat(IncomingRingDecider.decide(message(body = "📞 RING: The website wants you\n🔔 r-1 · sent 1 · ttl 90"), settings(), now)).isNull()
        assertThat(IncomingRingDecider.decide(message(at = now - IncomingRingDecider.MAX_AGE_MILLIS - 1), settings(), now)).isNull()
        // An unknown timestamp is not a reason to drop a visitor.
        assertThat(IncomingRingDecider.decide(message(at = 0L), settings(), now)).isNotNull()
    }

    @Test
    fun `a WhatsApp incoming-call notice rings in any chat and opens WhatsApp`() {
        val ring = IncomingRingDecider.decide(
            message(body = "Incoming call. Use the WhatsApp app to answer.", sender = "@whatsapp_lid-161027484287022:chagai.website", room = "!dm:chagai.website", link = null),
            settings(rooms = emptySet()),
            now,
        )!!
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
        assertThat(ring.bridge).isEqualTo(Bridge.WhatsApp)
        assertThat(ring.linkUrl).isNull()
        assertThat(ring.hasPrimaryAction).isTrue()
    }

    @Test
    fun `bridged calls can be switched off, and a missed call never rings`() {
        val call = message(body = "Incoming call. Use the WhatsApp app to answer.", sender = "@whatsapp_123:chagai.website", room = "!dm:x", link = null)
        assertThat(IncomingRingDecider.decide(call, settings(rooms = emptySet(), bridged = false), now)).isNull()
        val missed = call.copy(body = "Missed call. Use the WhatsApp app to call back.")
        assertThat(IncomingRingDecider.decide(missed, settings(rooms = emptySet()), now)).isNull()
    }

    @Test
    fun `the bridge comes from the notice first and the puppet id second`() {
        assertThat(IncomingRingDecider.bridgeOf("@whatsapp_1:x", "Incoming video call. Use the Signal app to answer.")).isEqualTo(Bridge.Signal)
        assertThat(IncomingRingDecider.bridgeOf("@telegram_42:x", "Incoming call")).isEqualTo(Bridge.Telegram)
        assertThat(IncomingRingDecider.bridgeOf("@meta_42:x", "Incoming call")).isEqualTo(Bridge.Messenger)
        assertThat(IncomingRingDecider.bridgeOf("@someone:x", "Incoming call")).isNull()
        assertThat(IncomingRingDecider.isBridgedCallNotice("📹 Incoming video call")).isTrue()
        assertThat(IncomingRingDecider.isBridgedCallNotice("I had an incoming call earlier")).isFalse()
    }

    @Test
    fun `initials are letters from a name, or nothing`() {
        assertThat(initialsOf("Molly Smith")).isEqualTo("MS")
        assertThat(initialsOf("molly")).isEqualTo("M")
        assertThat(initialsOf("+41 79 123")).isNull()
        assertThat(initialsOf(null)).isNull()
    }
}
