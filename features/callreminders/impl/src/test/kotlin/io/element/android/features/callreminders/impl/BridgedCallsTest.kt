/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.ChagaiCallLinks
import io.element.android.features.callreminders.impl.incoming.Bridge
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRingDecider
import org.junit.Test

/**
 * chagai.24: every bridge's call notice rings like a WhatsApp call, with "Open <App>" opening the
 * caller's chat where the puppet id allows; "Open call" opens a Jitsi link in a Jitsi app.
 * The notice texts are the real ones from his server (Synapse, 2026-11-23).
 */
class BridgedCallsTest {
    private val now = 1_800_000_000_000L

    private fun call(sender: String, body: String) = IncomingRingDecider.Message(
        eventId = "\$c1",
        sessionUserId = "@me:chagai.website",
        roomId = "!dm:chagai.website",
        roomName = "Someone",
        senderId = sender,
        senderName = "Someone",
        body = body,
        linkUrl = null,
        timestampMillis = now - 1_000,
    )

    private val settings = IncomingRingDecider.Settings(ringingRooms = emptySet(), bridgedCallsRing = true, callbotUserId = "@callbot:chagai.website")

    private fun ring(sender: String, body: String) = IncomingRingDecider.decide(call(sender, body), settings, now)

    @Test
    fun `each bridge's incoming-call notice rings with that bridge's app`() {
        val cases = mapOf(
            ("@whatsapp_41791234567:chagai.website" to "Incoming call. Use the WhatsApp app to answer.") to Bridge.WhatsApp,
            ("@whatsapp_41791234567:chagai.website" to "Incoming group call. Use the WhatsApp app to answer.") to Bridge.WhatsApp,
            ("@signal_005ec7dd-f855-464d-abd5-dc532c4ba69e:chagai.website" to "Incoming call") to Bridge.Signal,
            ("@telegram_605222889:chagai.website" to "Started a call") to Bridge.Telegram,
            ("@telegram_605222889:chagai.website" to "Started a video call") to Bridge.Telegram,
            ("@telegram_658736473:chagai.website" to "* Rachel started a call") to Bridge.Telegram,
            ("@instagram_100185918051274:chagai.website" to "wawrys77 started an audio call") to Bridge.Instagram,
            ("@facebook_100000123:chagai.website" to "**Started a call.** Open Facebook Messenger to answer.") to Bridge.Messenger,
            ("@messenger_100000123:chagai.website" to "Started a video call") to Bridge.Messenger,
            ("@msteams_8__live__.cid.1ebfaec7fcff1b96:chagai.website" to "📲 Incoming call from Anna Muster") to Bridge.Teams,
            ("@linkedin_abc:chagai.website" to "Incoming call") to Bridge.LinkedIn,
        )
        cases.forEach { (msg, bridge) ->
            val r = ring(msg.first, msg.second)
            assertThat(r).isNotNull()
            assertThat(r!!.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
            assertThat(r.bridge).isEqualTo(bridge)
            assertThat(r.hasPrimaryAction).isTrue()
        }
    }

    @Test
    fun `missed, ended and declined calls never ring`() {
        listOf(
            "@telegram_1:x" to "Call missed",
            "@telegram_1:x" to "Video call missed",
            "@telegram_1:x" to "Call ended (14 seconds)",
            "@signal_u:x" to "Call ended",
            "@instagram_1:x" to "Audio call ended",
            "@messenger_1:x" to "Missed audio call",
            "@msteams_8__live__x:x" to "📵 Missed call from Anna",
            "@whatsapp_1:x" to "Missed call. Use the WhatsApp app to call back.",
        ).forEach { (sender, body) -> assertThat(ring(sender, body)).isNull() }
    }

    @Test
    fun `'started a call' is ordinary words when a person writes it, so only a bridge puppet counts`() {
        assertThat(ring("@naama:chagai.website", "I started a call with the landlord")).isNull()
        assertThat(ring("@naama:chagai.website", "Started a call")).isNull()
        assertThat(ring("@telegram_1:x", "yesterday we talked about how she started a call centre")).isNull()
    }

    @Test
    fun `Open App goes to the caller's chat when the puppet id carries a number`() {
        assertThat(ring("@whatsapp_41791234567:chagai.website", "Incoming call. Use the WhatsApp app to answer.")!!.appLink)
            .isEqualTo("https://wa.me/41791234567")
        assertThat(ring("@telegram_605222889:chagai.website", "Started a call")!!.appLink)
            .isEqualTo("tg://openmessage?user_id=605222889")
        assertThat(ring("@messenger_100003355:chagai.website", "Started a call")!!.appLink)
            .isEqualTo("fb-messenger://user-thread/100003355")
    }

    @Test
    fun `no chat link without a usable id, and none for a group call`() {
        assertThat(ring("@whatsapp_lid-161027484287022:chagai.website", "Incoming call. Use the WhatsApp app to answer.")!!.appLink).isNull()
        assertThat(ring("@whatsapp_41791234567:chagai.website", "Incoming group call. Use the WhatsApp app to answer.")!!.appLink).isNull()
        assertThat(ring("@signal_005ec7dd-f855:chagai.website", "Incoming call")!!.appLink).isNull()
        assertThat(ring("@instagram_100185918051274:chagai.website", "wawrys77 started an audio call")!!.appLink).isNull()
        assertThat(ring("@msteams_8__live__x:chagai.website", "📲 Incoming call from Anna")!!.appLink).isNull()
    }

    @Test
    fun `the app lists cover his bridges' apps`() {
        assertThat(Bridge.Telegram.packages).contains("org.telegram.messenger")
        assertThat(Bridge.Instagram.packages.first()).isEqualTo("com.instagram.android")
        assertThat(Bridge.Messenger.packages.first()).isEqualTo("com.facebook.orca")
        assertThat(Bridge.Signal.packages.first()).isEqualTo("org.thoughtcrime.securesms")
        assertThat(Bridge.LinkedIn.packages).containsExactly("com.linkedin.android")
        assertThat(Bridge.Teams.packages).containsExactly("com.microsoft.teams")
        assertThat(Bridge.fromSender("@msteams_8__live__chagai95:chagai.website")).isEqualTo(Bridge.Teams)
        assertThat(Bridge.fromSender("@messenger_1:chagai.website")).isEqualTo(Bridge.Messenger)
        assertThat(Bridge.fromSender("@linkedin__a_co:chagai.website")).isEqualTo(Bridge.LinkedIn)
    }

    @Test
    fun `a Jitsi link opens in a Jitsi app through the org-jitsi-meet scheme, his build first`() {
        val link = "https://meet.chagai.website/chagaitalkNow#config.prejoinConfig.enabled=false&config.startWithAudioMuted=true"
        assertThat(ChagaiCallLinks.isJitsiLink(link)).isTrue()
        assertThat(ChagaiCallLinks.jitsiAppUri(link))
            .isEqualTo("org.jitsi.meet://meet.chagai.website/chagaitalkNow#config.prejoinConfig.enabled=false&config.startWithAudioMuted=true")
        assertThat(ChagaiCallLinks.isJitsiLink("https://meet.ffmuc.net/chagaitalkNow#config.p2p.enabled=false")).isTrue()
        assertThat(ChagaiCallLinks.JITSI_APPS).containsExactly("org.jitsi.meet.chagai", "org.jitsi.meet").inOrder()
    }

    @Test
    fun `other links are not calls`() {
        assertThat(ChagaiCallLinks.isJitsiLink("https://chagai.website/visitors")).isFalse()
        assertThat(ChagaiCallLinks.isJitsiLink("https://evil.example/meet.chagai.website/x")).isFalse()
        assertThat(ChagaiCallLinks.isJitsiLink(null)).isFalse()
        assertThat(ChagaiCallLinks.jitsiAppUri("https://wa.me/4179")).isNull()
    }
}
