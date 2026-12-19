/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.calllink

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test

class LinkCallTest {
    private val me = "@a:chagai.website"
    private val other = "@b:chagai.website"

    @After
    fun tearDown() {
        LinkCall.httpOverride = null
    }

    private fun event(type: String, sender: String, content: String) =
        """{"type":"$type","sender":"$sender","event_id":"${'$'}x","content":$content}"""

    private fun page(vararg events: String) = """{"chunk":[${events.joinToString(",")}]}"""

    @Test
    fun `the invite carries the link, call id, party id and a v1 offer`() {
        val json = Json.parseToJsonElement(LinkCall.inviteJson("c1", "p1", "https://meet.chagai.website/molly", video = false)).jsonObject
        assertThat(json["call_id"]!!.jsonPrimitive.content).isEqualTo("c1")
        assertThat(json["party_id"]!!.jsonPrimitive.content).isEqualTo("p1")
        assertThat(json["version"]!!.jsonPrimitive.content).isEqualTo("1")
        assertThat(json["lifetime"]!!.jsonPrimitive.content).isEqualTo("60000")
        assertThat(json["offer"]!!.jsonObject["type"]!!.jsonPrimitive.content).isEqualTo("offer")
        assertThat(json[LinkCall.KEY_LINK]!!.jsonObject["url"]!!.jsonPrimitive.content).isEqualTo("https://meet.chagai.website/molly")
    }

    @Test
    fun `an invite read back gives the callee the caller's link`() {
        val inv = LinkCall.parseInvite(event("m.call.invite", other, LinkCall.inviteJson("c1", "p1", "https://meet.chagai.website/molly", video = true)))!!
        assertThat(inv.callId).isEqualTo("c1")
        assertThat(inv.partyId).isEqualTo("p1")
        assertThat(inv.link).isEqualTo("https://meet.chagai.website/molly")
        assertThat(inv.senderId).isEqualTo(other)
        assertThat(inv.video).isTrue()
    }

    @Test
    fun `a classic invite from another app has no link, a bad link is dropped, other events are not invites`() {
        val plain = """{"call_id":"c2","version":"1","offer":{"type":"offer","sdp":"v=0"}}"""
        assertThat(LinkCall.parseInvite(event("m.call.invite", other, plain))!!.link).isNull()
        val evil = """{"call_id":"c3","website.chagai.call_link":{"url":"intent://x#Intent;end"}}"""
        assertThat(LinkCall.parseInvite(event("m.call.invite", other, evil))!!.link).isNull()
        assertThat(LinkCall.parseInvite(event("m.call.answer", other, plain))).isNull()
        assertThat(LinkCall.parseInvite("""{"type":"m.call.invite","content":{}}""")).isNull()
        assertThat(LinkCall.parseInvite("not json")).isNull()
    }

    @Test
    fun `the caller sees the other side's answer, decline or hang-up for its own call only`() {
        val answer = event("m.call.answer", other, LinkCall.answerJson("c1", "pb"))
        assertThat(LinkCall.outcomeForCaller(page(answer), "c1", me)).isEqualTo(LinkCall.Outcome.Answered(other, "pb"))
        assertThat(LinkCall.outcomeForCaller(page(answer), "c-other", me)).isNull()
        assertThat(LinkCall.outcomeForCaller(page(event("m.call.reject", other, LinkCall.rejectJson("c1", "pb"))), "c1", me))
            .isEqualTo(LinkCall.Outcome.Declined(other))
        assertThat(LinkCall.outcomeForCaller(page(event("m.call.hangup", other, LinkCall.hangupJson("c1", "pb", "user_hangup"))), "c1", me))
            .isEqualTo(LinkCall.Outcome.HungUp(other, "user_hangup"))
        // His own hang-up (e.g. from another device) is not "the other side".
        assertThat(LinkCall.outcomeForCaller(page(event("m.call.hangup", me, LinkCall.hangupJson("c1", "pa", "user_hangup"))), "c1", me)).isNull()
        assertThat(LinkCall.outcomeForCaller(null, "c1", me)).isNull()
        assertThat(LinkCall.outcomeForCaller("""{"chunk":"x"}""", "c1", me)).isNull()
    }

    @Test
    fun `newest event wins (page is newest first)`() {
        val p = page(
            event("m.call.hangup", other, LinkCall.hangupJson("c1", "pb", "user_hangup")),
            event("m.call.answer", other, LinkCall.answerJson("c1", "pb")),
        )
        assertThat(LinkCall.outcomeForCaller(p, "c1", me)).isInstanceOf(LinkCall.Outcome.HungUp::class.java)
    }

    @Test
    fun `a ringing callee stops when the caller hangs up or another of its own devices answered`() {
        // the callee is "me" here, the caller "other"
        val hang = event("m.call.hangup", other, LinkCall.hangupJson("c1", "pa", "user_hangup"))
        assertThat(LinkCall.outcomeForCallee(page(hang), "c1", me, "mine")).isEqualTo(LinkCall.Outcome.HungUp(other, "user_hangup"))
        val answeredElsewhere = event("m.call.answer", me, LinkCall.answerJson("c1", "phone2"))
        assertThat(LinkCall.outcomeForCallee(page(answeredElsewhere), "c1", me, "mine")).isEqualTo(LinkCall.Outcome.Answered(me, "phone2"))
        val answeredHere = event("m.call.answer", me, LinkCall.answerJson("c1", "mine"))
        assertThat(LinkCall.outcomeForCallee(page(answeredHere), "c1", me, "mine")).isNull()
        val declinedElsewhere = event("m.call.reject", me, LinkCall.rejectJson("c1", "phone2"))
        assertThat(LinkCall.outcomeForCallee(page(declinedElsewhere), "c1", me, "mine")).isEqualTo(LinkCall.Outcome.Declined(me))
        // The caller's own answer events never happen; another user's answer in a group does not stop my ring.
        assertThat(LinkCall.outcomeForCallee(page(event("m.call.answer", other, LinkCall.answerJson("c1", "x"))), "c1", me, "mine")).isNull()
    }

    @Test
    fun `answer is marked as answered by link and has a v1 answer`() {
        val json = Json.parseToJsonElement(LinkCall.answerJson("c1", "p")).jsonObject
        assertThat(json["answer"]!!.jsonObject["type"]!!.jsonPrimitive.content).isEqualTo("answer")
        assertThat((json[LinkCall.KEY_ANSWERED_BY_LINK] as JsonPrimitive).content).isEqualTo("true")
    }

    @Test
    fun `send puts to the room's send endpoint and reports failures without throwing`() = runTest {
        val puts = mutableListOf<Pair<String, String>>()
        var fail = false
        LinkCall.httpOverride = object : CallLinkRepository.Http {
            override suspend fun get(path: String): String? = null
            override suspend fun put(path: String, body: String) {
                if (fail) throw CallLinkRepository.HttpError(500, null, "boom")
                puts += path to body
            }
        }
        assertThat(LinkCall.send("!r:chagai.website", LinkCall.TYPE_INVITE, "{}")).isTrue()
        assertThat(puts.single().first).startsWith("/rooms/%21r%3Achagai.website/send/m.call.invite/mclc")
        fail = true
        assertThat(LinkCall.send("!r:chagai.website", LinkCall.TYPE_ANSWER, "{}")).isFalse()
        assertThat(LinkCall.messagesPath("!r:chagai.website")).contains("filter=%7B%22types%22%3A%5B%22m.call.answer%22")
        assertThat(JsonObject(emptyMap()).toString()).isEqualTo("{}")
    }

    @Test
    fun `chagai 50 - the newest invite from someone else gives the link, own invites and link-less ones are skipped`() {
        val withLink = { url: String -> """{"call_id":"c","version":"1","website.chagai.call_link":{"url":"$url"}}""" }
        val json = page(
            event("m.call.invite", me, withLink("https://meet.chagai.website/mine")),
            event("m.call.invite", other, """{"call_id":"c2","version":"1"}"""),
            event("m.call.invite", other, withLink("meet.chagai.website/molly")),
            event("m.call.invite", other, withLink("https://meet.chagai.website/older")),
        )
        assertThat(LinkCall.latestLinkFromOthers(json, me)).isEqualTo("https://meet.chagai.website/molly")
        assertThat(LinkCall.latestLinkFromOthers(page(event("m.call.invite", me, withLink("https://a.b/c"))), me)).isNull()
        assertThat(LinkCall.latestLinkFromOthers(null, me)).isNull()
        assertThat(LinkCall.latestLinkFromOthers("not json", me)).isNull()
    }

    @Test
    fun `chagai 50 - the invites query asks only for other people's invites`() {
        val path = LinkCall.invitesFromOthersPath("!r:chagai.website", me)
        val filter = java.net.URLDecoder.decode(path.substringAfter("filter="), "UTF-8")
        val obj = Json.parseToJsonElement(filter).jsonObject
        assertThat(obj["types"].toString()).isEqualTo("""["m.call.invite"]""")
        assertThat(obj["not_senders"].toString()).isEqualTo("""["$me"]""")
        assertThat(path).startsWith("/rooms/%21r%3Achagai.website/messages?dir=b&limit=10&filter=")
    }
}
