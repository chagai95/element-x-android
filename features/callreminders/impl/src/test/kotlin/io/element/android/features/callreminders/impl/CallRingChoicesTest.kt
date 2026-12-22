/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import android.app.NotificationManager
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.callreminders.impl.incoming.CallDoNotDisturb
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRingDecider
import io.element.android.features.callreminders.impl.incoming.IncomingRingDecider.ChatMode
import io.element.android.features.callreminders.impl.incoming.IncomingRingReceiver
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * chagai.52 — the three call-ring choices and Do Not Disturb:
 * "Muted chats don't ring for calls", "Vibrate only", per-chat "Never ring for calls here".
 */
@RunWith(RobolectricTestRunner::class)
class CallRingChoicesTest {
    private val now = 1_800_000_000_000L
    private val me = "@me:chagai.website"
    private val callbot = "@callbot:chagai.website"
    private val room = "!wa-dm:chagai.website"
    private val whatsApp = "@whatsapp_41791234567:chagai.website"

    private fun call(mode: ChatMode? = null, body: String = "Incoming call. Use the WhatsApp app to answer.", sender: String = whatsApp) =
        IncomingRingDecider.Message(
            eventId = "\$call",
            sessionUserId = me,
            roomId = room,
            roomName = "Anna (WA)",
            senderId = sender,
            senderName = "Anna",
            body = body,
            linkUrl = null,
            timestampMillis = now - 2_000,
            chatMode = mode,
        )

    private fun settings(
        bridged: Boolean = true,
        ringingRoom: Boolean = false,
        neverRing: Boolean = false,
        mutedDontRing: Boolean = true,
        vibrateOnly: Boolean = false,
        dndAllows: Boolean = true,
    ) = IncomingRingDecider.Settings(
        ringingRooms = if (ringingRoom) setOf(room) else emptySet(),
        bridgedCallsRing = bridged,
        callbotUserId = callbot,
        neverRingCallRooms = if (neverRing) setOf(room) else emptySet(),
        mutedChatsDontRing = mutedDontRing,
        callsVibrateOnly = vibrateOnly,
        dndAllowsCalls = dndAllows,
    )

    // ---------------------------------------------------------------------------------------------
    // the defaults keep today's behaviour
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `defaults - a call in an ordinary chat still rings, with sound`() {
        val ring = IncomingRingDecider.decide(call(), settings(), now)!!
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
        assertThat(ring.vibrateOnly).isFalse()
        assertThat(IncomingRingDecider.hidesNotification(call(), settings())).isFalse()
    }

    @Test
    fun `defaults - the old three-argument Settings means the same as before`() {
        val old = IncomingRingDecider.Settings(ringingRooms = emptySet(), bridgedCallsRing = true, callbotUserId = callbot)
        assertThat(IncomingRingDecider.decide(call(), old, now)?.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
        assertThat(IncomingRingDecider.decide(call(), old.copy(bridgedCallsRing = false), now)).isNull()
    }

    // ---------------------------------------------------------------------------------------------
    // 1. muted chats
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `muted chat - no ring, and no notification either`() {
        assertThat(IncomingRingDecider.decide(call(ChatMode.Muted), settings(), now)).isNull()
        assertThat(IncomingRingDecider.hidesNotification(call(ChatMode.Muted), settings())).isTrue()
    }

    @Test
    fun `mentions-only chat - no ring, but the normal notification stays`() {
        assertThat(IncomingRingDecider.decide(call(ChatMode.MentionsOnly), settings(), now)).isNull()
        assertThat(IncomingRingDecider.hidesNotification(call(ChatMode.MentionsOnly), settings())).isFalse()
    }

    @Test
    fun `a chat explicitly on All messages, or on the default, rings`() {
        assertThat(IncomingRingDecider.decide(call(ChatMode.AllMessages), settings(), now)).isNotNull()
        assertThat(IncomingRingDecider.decide(call(null), settings(), now)).isNotNull()
    }

    @Test
    fun `switch off - muted chats ring again as before, and show their notification`() {
        val off = settings(mutedDontRing = false)
        assertThat(IncomingRingDecider.decide(call(ChatMode.Muted), off, now)?.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
        assertThat(IncomingRingDecider.decide(call(ChatMode.MentionsOnly), off, now)).isNotNull()
        assertThat(IncomingRingDecider.hidesNotification(call(ChatMode.Muted), off)).isFalse()
    }

    @Test
    fun `muted only touches call notices - an ordinary message in a muted Ring-like-a-call chat still rings and shows`() {
        val msg = call(ChatMode.Muted, body = "hello", sender = "@friend:chagai.website")
        assertThat(IncomingRingDecider.decide(msg, settings(ringingRoom = true), now)?.kind).isEqualTo(IncomingRing.Kind.ChatMessage)
        assertThat(IncomingRingDecider.hidesNotification(msg, settings())).isFalse()
    }

    @Test
    fun `every bridge's wording counts as a call in a muted chat`() {
        listOf(
            "Incoming call" to "@signal_abc:chagai.website",
            "Started a video call" to "@telegram_605222889:chagai.website",
            "wawrys77 started an audio call" to "@instagram_1100:chagai.website",
            "📲 Incoming call from Anna" to "@msteams_x:chagai.website",
            "Incoming group call. Use the WhatsApp app to answer." to whatsApp,
        ).forEach { (body, sender) ->
            val m = call(ChatMode.Muted, body = body, sender = sender)
            assertThat(IncomingRingDecider.decide(m, settings(), now)).isNull()
            assertThat(IncomingRingDecider.hidesNotification(m, settings())).isTrue()
        }
        // "Missed call" is not a call notice: its notification is left alone.
        assertThat(IncomingRingDecider.hidesNotification(call(ChatMode.Muted, body = "Missed call"), settings())).isFalse()
    }

    // ---------------------------------------------------------------------------------------------
    // 2. vibrate only
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `vibrate only - the call screen comes up, marked vibrate only`() {
        val ring = IncomingRingDecider.decide(call(), settings(vibrateOnly = true), now)!!
        assertThat(ring.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
        assertThat(ring.vibrateOnly).isTrue()
    }

    @Test
    fun `vibrate only is for bridged calls - a website visitor and a ringing chat still ring`() {
        val visitor = call(body = "📞 someone is on chagai.website and wants to talk", sender = callbot)
        assertThat(IncomingRingDecider.decide(visitor, settings(ringingRoom = true, vibrateOnly = true), now)!!.vibrateOnly).isFalse()
        val chat = call(body = "hi", sender = "@friend:chagai.website")
        assertThat(IncomingRingDecider.decide(chat, settings(ringingRoom = true, vibrateOnly = true), now)!!.vibrateOnly).isFalse()
    }

    @Test
    fun `vibrate only survives the trip through an intent and a follow-up`() {
        val ring = IncomingRingDecider.decide(call(), settings(vibrateOnly = true), now)!!
        assertThat(IncomingRing.readFrom(ring.writeTo(Intent()))!!.vibrateOnly).isTrue()
        assertThat(IncomingRing.readFrom(ring.copy(vibrateOnly = false).writeTo(Intent()))!!.vibrateOnly).isFalse()
        // A bare push folded in keeps it; a fetched message decides it.
        val early = ring.copy(id = "\$e2", early = true, vibrateOnly = false)
        assertThat(IncomingRingDecider.absorb(ring, early).vibrateOnly).isTrue()
        assertThat(IncomingRingDecider.absorb(ring.copy(vibrateOnly = false), ring.copy(id = "\$e3")).vibrateOnly).isTrue()
    }

    // ---------------------------------------------------------------------------------------------
    // 3. never ring for calls here
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `never ring here - no ring, normal notification`() {
        assertThat(IncomingRingDecider.decide(call(), settings(neverRing = true), now)).isNull()
        assertThat(IncomingRingDecider.hidesNotification(call(), settings(neverRing = true))).isFalse()
    }

    @Test
    fun `never ring here beats Ring like a call for calls, not for messages`() {
        val s = settings(ringingRoom = true, neverRing = true)
        assertThat(IncomingRingDecider.decide(call(), s, now)).isNull()
        assertThat(IncomingRingDecider.decide(call(), s.copy(bridgedCallsRing = false), now)).isNull()
        val chat = call(body = "are you there?", sender = "@friend:chagai.website")
        assertThat(IncomingRingDecider.decide(chat, s, now)?.kind).isEqualTo(IncomingRing.Kind.ChatMessage)
    }

    @Test
    fun `never ring here is per chat - another chat still rings`() {
        val other = call().copy(roomId = "!other:chagai.website")
        assertThat(IncomingRingDecider.decide(other, settings(neverRing = true), now)).isNotNull()
    }

    // ---------------------------------------------------------------------------------------------
    // Do Not Disturb
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `DND that blocks calls - no ring, normal notification (DND handles it)`() {
        assertThat(IncomingRingDecider.decide(call(), settings(dndAllows = false), now)).isNull()
        assertThat(IncomingRingDecider.hidesNotification(call(), settings(dndAllows = false))).isFalse()
    }

    @Test
    fun `DND only governs bridged calls - a chat set to Ring like a call keeps its alarm`() {
        val chat = call(body = "wake up", sender = "@friend:chagai.website")
        assertThat(IncomingRingDecider.decide(chat, settings(ringingRoom = true, dndAllows = false), now)).isNotNull()
    }

    @Test
    fun `DND rules - off rings, silence and alarms-only never, priority only if calls from anyone or the channel may break through`() {
        val all = NotificationManager.INTERRUPTION_FILTER_ALL
        val priority = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        assertThat(CallDoNotDisturb.decide(all, callsFromAnyone = false, channelBypassesDnd = false)).isTrue()
        assertThat(CallDoNotDisturb.decide(NotificationManager.INTERRUPTION_FILTER_UNKNOWN, false, false)).isTrue()
        for (blocked in listOf(NotificationManager.INTERRUPTION_FILTER_NONE, NotificationManager.INTERRUPTION_FILTER_ALARMS)) {
            for (anyone in listOf(false, true)) for (bypass in listOf(false, true)) {
                assertThat(CallDoNotDisturb.decide(blocked, anyone, bypass)).isFalse()
            }
        }
        assertThat(CallDoNotDisturb.decide(priority, callsFromAnyone = false, channelBypassesDnd = false)).isFalse()
        assertThat(CallDoNotDisturb.decide(priority, callsFromAnyone = true, channelBypassesDnd = false)).isTrue()
        assertThat(CallDoNotDisturb.decide(priority, callsFromAnyone = false, channelBypassesDnd = true)).isTrue()
    }

    // ---------------------------------------------------------------------------------------------
    // every combination, against a plain-words oracle
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `every combination of the switches, the chat mode and Ring like a call`() {
        val bools = listOf(false, true)
        val modes = listOf(null, ChatMode.AllMessages, ChatMode.MentionsOnly, ChatMode.Muted)
        var checked = 0
        for (bridged in bools) for (ringingRoom in bools) for (neverRing in bools) for (mutedDontRing in bools)
            for (vibrateOnly in bools) for (dnd in bools) for (mode in modes) {
                val s = settings(bridged, ringingRoom, neverRing, mutedDontRing, vibrateOnly, dnd)
                val ring = IncomingRingDecider.decide(call(mode), s, now)
                val quietChat = mutedDontRing && (mode == ChatMode.Muted || mode == ChatMode.MentionsOnly)
                val label = "bridged=$bridged ringingRoom=$ringingRoom never=$neverRing mutedDontRing=$mutedDontRing " +
                    "vibrate=$vibrateOnly dnd=$dnd mode=$mode"
                when {
                    // the chat says no
                    neverRing || quietChat -> assertWithMessage(label).that(ring).isNull()
                    // a bridged call, unless DND blocks it
                    bridged -> if (!dnd) {
                        assertWithMessage(label).that(ring).isNull()
                    } else {
                        assertWithMessage(label).that(ring?.kind).isEqualTo(IncomingRing.Kind.BridgedCall)
                        assertWithMessage(label).that(ring?.vibrateOnly).isEqualTo(vibrateOnly)
                    }
                    // the bridged switch off: only a chat set to Ring like a call rings (as before)
                    ringingRoom -> {
                        assertWithMessage(label).that(ring?.kind).isEqualTo(IncomingRing.Kind.ChatMessage)
                        assertWithMessage(label).that(ring?.vibrateOnly).isFalse()
                    }
                    else -> assertWithMessage(label).that(ring).isNull()
                }
                assertWithMessage(label).that(IncomingRingDecider.hidesNotification(call(mode), s))
                    .isEqualTo(mutedDontRing && mode == ChatMode.Muted)
                checked++
            }
        assertThat(checked).isEqualTo(256)
    }

    // ---------------------------------------------------------------------------------------------
    // the hand-over literals (mirrored in libraries/push/impl OnNotifiableEventReceived)
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `the push module's literals still match`() {
        assertThat(IncomingRingReceiver.EXTRA_ROOM_NOTIFICATION_MODE).isEqualTo("room_notification_mode")
        assertThat(IncomingRingReceiver.EXTRA_HIDE_NOTIFICATION).isEqualTo("hide_notification")
        // The upstream RoomNotificationMode names the push module sends.
        assertThat(IncomingRingReceiver.chatModeOf("MUTE")).isEqualTo(ChatMode.Muted)
        assertThat(IncomingRingReceiver.chatModeOf("MENTIONS_AND_KEYWORDS_ONLY")).isEqualTo(ChatMode.MentionsOnly)
        assertThat(IncomingRingReceiver.chatModeOf("ALL_MESSAGES")).isEqualTo(ChatMode.AllMessages)
        assertThat(IncomingRingReceiver.chatModeOf(null)).isNull()
        assertThat(IncomingRingReceiver.chatModeOf("SOMETHING_NEW")).isNull()
    }
}
