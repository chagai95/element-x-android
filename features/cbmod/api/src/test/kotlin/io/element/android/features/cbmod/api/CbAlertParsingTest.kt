/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import io.element.android.features.cbmod.api.model.CbAlert
import org.junit.Test

/** The structured part of a message in the "🚨 Connect Bern spam alerts" room. */
class CbAlertParsingTest {
    private val event = """
        {"type":"m.room.message","event_id":"${'$'}alert1","sender":"@cbmodbot:chagai.website",
         "content":{"msgtype":"m.notice","body":"🚨 Possible spam by Spammer in CB Events",
           "website.chagai.cbmod.alert":{"room_id":"!g1:chagai.website","event_id":"${'$'}spam1",
             "sender":"@whatsapp_4179:chagai.website","sender_name":"Spammer","group_name":"CB Events",
             "score":0.93,"reason":"crypto link","extra":"ignored"}}}
    """.trimIndent()

    @Test
    fun `a whole alert event is parsed`() {
        val a = CbAlert.fromEventJson(event)!!
        assertThat(a.roomId).isEqualTo("!g1:chagai.website")
        assertThat(a.eventId).isEqualTo("\$spam1")
        assertThat(a.sender).isEqualTo("@whatsapp_4179:chagai.website")
        assertThat(a.senderName).isEqualTo("Spammer")
        assertThat(a.groupName).isEqualTo("CB Events")
        assertThat(a.score).isWithin(1e-9).of(93.0)
        assertThat(a.reason).isEqualTo("crypto link")
        assertThat(a.displayName).isEqualTo("Spammer")
    }

    @Test
    fun `the content alone is parsed too`() {
        val content = """{"body":"x","website.chagai.cbmod.alert":{"room_id":"!g","sender":"@u:s"}}"""
        val a = CbAlert.fromEventJson(content)!!
        assertThat(a.roomId).isEqualTo("!g")
        assertThat(a.eventId).isNull()
        assertThat(a.score).isNull()
        assertThat(a.displayName).isEqualTo("@u:s")
    }

    @Test
    fun `score - whole percent as in the contract, a 0-1 fraction read as percent, 1 means 1 percent`() {
        fun s(v: String) = CbAlert.fromEventJson("""{"website.chagai.cbmod.alert":{"room_id":"!g","sender":"@u:s","score":$v}}""")!!.score
        assertThat(s("97")).isEqualTo(97.0)
        assertThat(s("1")).isEqualTo(1.0)
        assertThat(s("0.97")).isWithin(1e-9).of(97.0)
        assertThat(s("null")).isNull()
    }

    @Test
    fun `an ordinary message, broken JSON or an alert without room or sender is not an alert`() {
        assertThat(CbAlert.fromEventJson(null)).isNull()
        assertThat(CbAlert.fromEventJson("")).isNull()
        assertThat(CbAlert.fromEventJson("""{"content":{"body":"hello"}}""")).isNull()
        assertThat(CbAlert.fromEventJson("""{"content":{"website.chagai.cbmod.alert":"#{broken""")).isNull()
        assertThat(CbAlert.fromEventJson("""{"content":{"website.chagai.cbmod.alert":{"sender":"@u:s"}}}""")).isNull()
        assertThat(CbAlert.fromEventJson("""{"content":{"website.chagai.cbmod.alert":{"room_id":"!g"}}}""")).isNull()
        assertThat(CbAlert.fromEventJson("""{"content":{"website.chagai.cbmod.alert":"text"}}""")).isNull()
    }

    @Test
    fun `an encrypted event (as the homeserver returns it for an encrypted room) is not an alert`() {
        assertThat(CbAlert.fromEventJson("""{"type":"m.room.encrypted","content":{"algorithm":"m.megolm.v1.aes-sha2","ciphertext":"AwgA"}}""")).isNull()
    }

    @Test
    fun `alert text`() {
        assertThat(CbTexts.alertTitle("Spammer", "CB Events")).isEqualTo("Possible spam by Spammer in CB Events")
        assertThat(CbTexts.alertTitle("Spammer", null)).isEqualTo("Possible spam by Spammer")
        assertThat(CbTexts.alertDetail(93.0, "crypto link")).isEqualTo("crypto link · score 93%")
        assertThat(CbTexts.alertDetail(97.0, null)).isEqualTo("score 97%")
        assertThat(CbTexts.alertDetail(100.0, null)).isEqualTo("score 100%")
        assertThat(CbTexts.alertDetail(null, " ")).isNull()
    }
}
