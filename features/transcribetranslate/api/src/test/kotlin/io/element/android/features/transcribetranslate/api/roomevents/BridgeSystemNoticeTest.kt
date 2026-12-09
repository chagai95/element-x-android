/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.roomevents

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The bridge-notice detector. Event shapes are copied from real events of his server
 * (mautrix-whatsapp v0.2610.0), names shortened.
 */
class BridgeSystemNoticeTest {
    private fun event(content: String) = """{"type":"m.room.message","sender":"@whatsapp_lid-1:chagai.website","content":$content}"""

    @Test
    fun `the message history notice from his screenshot is hidden`() {
        val json = event(
            """{"body":"Anastasia (WA) sent message history to Annalaura Zinno (WA) (85 messages), starting Nov 9, 2026 at 3:25 AM.",""" +
                """"com.beeper.action_message":{"type":"message_history_notice"},"com.beeper.disappearing_timer":{},"m.mentions":{},"msgtype":"m.notice"}"""
        )
        assertThat(BridgeSystemNotice.isHiddenKind(json)).isTrue()
    }

    @Test
    fun `his own double-puppeted history notice is hidden too`() {
        val json = event(
            """{"body":"@chagaifriedlander (WA) sent message history to Ben (WA) (100 messages), starting Nov 5, 2026 at 7:56 PM.",""" +
                """"com.beeper.action_message":{"type":"message_history_notice"},"fi.mau.double_puppet_source":"mautrix-whatsapp","msgtype":"m.notice"}"""
        )
        assertThat(BridgeSystemNotice.isHiddenKind(json)).isTrue()
    }

    @Test
    fun `disappearing timer notices are hidden`() {
        val json = event(
            """{"body":"Automatically enabled disappearing message timer (90 days) because incoming message is disappearing",""" +
                """"com.beeper.action_message":{"implicit":true,"timer":7776000000,"timer_type":"after_send","type":"disappearing_timer"},"msgtype":"m.notice"}"""
        )
        assertThat(BridgeSystemNotice.isHiddenKind(json)).isTrue()
    }

    @Test
    fun `call notices stay visible`() {
        assertThat(BridgeSystemNotice.isHiddenKind(event("""{"body":"Incoming call","com.beeper.action_message":{"type":"call"},"msgtype":"m.notice"}"""))).isFalse()
        assertThat(
            BridgeSystemNotice.isHiddenKind(event("""{"body":"Missed voice call","com.beeper.action_message":{"type":"call","call_type":"voice"},"msgtype":"m.notice"}"""))
        ).isFalse()
    }

    @Test
    fun `a person writing the same words is never hidden`() {
        assertThat(
            BridgeSystemNotice.isHiddenKind(
                event("""{"body":"Anastasia (WA) sent message history to Annalaura Zinno (WA) (85 messages), starting Nov 9, 2026 at 3:25 AM.","msgtype":"m.text"}""")
            )
        ).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind(event("""{"body":"I sent message history to Ben","msgtype":"m.notice"}"""))).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind(event("""{"body":"Set the disappearing message timer to 1 day","msgtype":"m.text"}"""))).isFalse()
    }

    @Test
    fun `the marker only counts on a notice`() {
        assertThat(
            BridgeSystemNotice.isHiddenKind(event("""{"body":"x","com.beeper.action_message":{"type":"message_history_notice"},"msgtype":"m.text"}"""))
        ).isFalse()
    }

    @Test
    fun `bridge error notices and malformed input stay visible`() {
        assertThat(
            BridgeSystemNotice.isHiddenKind(event("""{"body":"⚠️ Your message was not bridged: not admin","msgtype":"m.notice","m.relates_to":{"m.in_reply_to":{"event_id":"${'$'}x"}}}"""))
        ).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind(null)).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind("")).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind("{")).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind(event("""{"msgtype":"m.notice","com.beeper.action_message":"message_history_notice"}"""))).isFalse()
        assertThat(BridgeSystemNotice.isHiddenKind(event("""{"msgtype":"m.notice","com.beeper.action_message":{"type":1}}"""))).isFalse()
    }
}
