/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import io.element.android.features.cbmod.api.model.CbJson
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/**
 * The real HTTP client against a local mock of the server (never the live one: nothing here may
 * remove a real person). Checks what goes out (token, body) and how every answer is read.
 */
class CbModApiTest {
    private lateinit var server: HttpServer
    private var status = 200
    private var answer = "{}"
    private var lastAuth: String? = null
    private var lastBody: String? = null
    private var lastPath: String? = null
    private var lastMethod: String? = null

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            lastAuth = ex.requestHeaders.getFirst("Authorization")
            lastPath = ex.requestURI.toString()
            lastMethod = ex.requestMethod
            lastBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val bytes = answer.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun tearDown() = server.stop(0)

    private fun api(token: String? = "tok") = CbModApi(token = { token }, base = "http://127.0.0.1:${server.address.port}/cbmod", homeserverBase = "http://127.0.0.1:${server.address.port}")

    private val target = CbRemoveTarget("@spam:chagai.website", "Spam", "\$ev1", "!g1:chagai.website")

    @Test
    fun `remove sends the token and the contract body`() = runTest {
        answer = """{"results":[{"room_id":"!g1:chagai.website","name":"G","removed":true,"status":"removed","error":null}],"redacted":true,"redaction_error":null}"""
        val r = api().remove(target)
        assertThat(lastMethod).isEqualTo("POST")
        assertThat(lastPath).isEqualTo("/cbmod/remove")
        assertThat(lastAuth).isEqualTo("Bearer tok")
        val body = CbJson.obj(lastBody)!!
        assertThat(body["user_id"]).isEqualTo(JsonPrimitive("@spam:chagai.website"))
        assertThat(body["event_id"]).isEqualTo(JsonPrimitive("\$ev1"))
        assertThat(body["room_id"]).isEqualTo(JsonPrimitive("!g1:chagai.website"))
        assertThat(body["reason"]).isEqualTo(JsonPrimitive("spam"))
        assertThat(body.containsKey("force")).isFalse()
        assertThat(CbTexts.result(r, target.name)).isEqualTo("Removed Spam from the only group, message deleted")
    }

    @Test
    fun `without a message neither event nor room is sent, and nothing is said about a message`() = runTest {
        answer = """{"results":[{"room_id":"!g1","name":"G","removed":true,"status":"removed"}],"redacted":false,"redaction_error":null}"""
        val r = api().remove(target.copy(eventId = null))
        val body = CbJson.obj(lastBody)!!
        assertThat(body["event_id"]).isEqualTo(JsonNull)
        assertThat(body["room_id"]).isEqualTo(JsonNull)
        assertThat(CbTexts.result(r)).isEqualTo("Removed from the only group")
    }

    @Test
    fun `409 protected is a refusal, not an error`() = runTest {
        status = 409
        answer = """{"error":"protected","reason":"has admin rights in Matrix (Staying in Bern - big group)","force_allowed":true}"""
        val r = api().remove(target)
        assertThat(CbTexts.result(r)).isEqualTo("Not removed: protected — has admin rights in Matrix (Staying in Bern - big group)")
    }

    @Test
    fun `429 rate limit is a refusal with a plain reason`() = runTest {
        status = 429
        answer = """{"error":"rate limited"}"""
        assertThat(CbTexts.result(api().remove(target))).isEqualTo("Not removed: too many removals this hour — try again later")
    }

    @Test
    fun `403 is a forbidden HttpError (the feature hides)`() = runTest {
        status = 403
        answer = """{"error":"forbidden"}"""
        try {
            api().groups()
            fail("expected an error")
        } catch (e: CbModApi.HttpError) {
            assertThat(e.isForbidden).isTrue()
            assertThat(e.message).isEqualTo("forbidden")
            assertThat(CbModRules.accessAfter(CbAccess.ALLOWED, e.code)).isEqualTo(CbAccess.FORBIDDEN)
        }
    }

    @Test
    fun `member asks with url-encoded ids`() = runTest {
        answer = """{"user_id":"@a:s","groups":[],"history":[]}"""
        api().member("@whatsapp_lid-1:chagai.website", "!g1:chagai.website")
        assertThat(lastPath).isEqualTo("/cbmod/member?user_id=%40whatsapp_lid-1%3Achagai.website&room_id=%21g1%3Achagai.website")
        assertThat(lastMethod).isEqualTo("GET")
    }

    @Test
    fun `the raw event is read from the homeserver`() = runTest {
        answer = """{"content":{"website.chagai.cbmod.alert":{"room_id":"!g","sender":"@u:s"}}}"""
        val json = api().rawEvent("!alerts:chagai.website", "\$e 1")
        assertThat(lastPath).isEqualTo("/_matrix/client/v3/rooms/%21alerts%3Achagai.website/event/%24e%201")
        assertThat(io.element.android.features.cbmod.api.model.CbAlert.fromEventJson(json)!!.sender).isEqualTo("@u:s")
    }

    @Test
    fun `no session - nothing is sent`() = runTest {
        try {
            api(token = null).groups()
            fail("expected an error")
        } catch (e: java.io.IOException) {
            assertThat(e.message).isEqualTo("Not signed in")
        }
        assertThat(lastPath).isNull()
    }
}
