/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.OutgoingLinkCall
import io.element.android.features.call.impl.OutgoingLinkCall.State
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OutgoingLinkCallTest {
    private val me = "@a:chagai.website"
    private val other = "@b:chagai.website"
    private val room = "!r:chagai.website"
    private val link = "https://meet.chagai.website/molly"

    /** A tiny homeserver: remembers sent events; [replies] is what `/messages` returns. */
    private class FakeServer : CallLinkRepository.Http {
        val sent = mutableListOf<Pair<String, String>>()
        var replies: String? = """{"chunk":[]}"""
        var failSend = false

        override suspend fun get(path: String): String? = replies

        override suspend fun put(path: String, body: String) {
            if (failSend) throw CallLinkRepository.HttpError(500, null, "down")
            sent += path.substringAfter("/send/").substringBefore('/') to body
        }
    }

    private lateinit var server: FakeServer
    private var savedUser: () -> String? = { null }

    @Before
    fun setUp() {
        server = FakeServer()
        LinkCall.httpOverride = server
        savedUser = CallLinkRepository.userIdProvider
        CallLinkRepository.userIdProvider = { me }
    }

    @After
    fun tearDown() {
        LinkCall.httpOverride = null
        CallLinkRepository.userIdProvider = savedUser
    }

    private fun TestScope.call(linkFor: String? = link) =
        OutgoingLinkCall(scope = backgroundScope, now = { testScheduler.currentTime }, linkFor = { linkFor })

    private fun callId(): String = Regex("\"call_id\":\"([^\"]+)\"").find(server.sent.first().second)!!.groupValues[1]

    private fun reply(type: String, sender: String, callId: String, extra: String = "") =
        """{"chunk":[{"type":"$type","sender":"$sender","content":{"call_id":"$callId","party_id":"pb","version":"1"$extra}}]}"""

    @Test
    fun `rings with the link in the invite, and opens the link when the other side answers`() = runTest {
        val c = call()
        c.start(room, video = false)
        runCurrent()
        assertThat(c.state.value).isInstanceOf(State.Ringing::class.java)
        assertThat(server.sent.single().first).isEqualTo("m.call.invite")
        assertThat(server.sent.single().second).contains(link)
        advanceTimeBy(5_000)
        assertThat(c.state.value).isInstanceOf(State.Ringing::class.java)
        server.replies = reply("m.call.answer", other, callId())
        advanceTimeBy(LinkCall.POLL_MS + 1)
        assertThat(c.state.value).isEqualTo(State.Answered(room, link))
        assertThat(server.sent.map { it.first }).containsExactly("m.call.invite", "m.call.select_answer").inOrder()
    }

    @Test
    fun `declined - no redirect`() = runTest {
        val c = call()
        c.start(room, video = true)
        runCurrent()
        server.replies = reply("m.call.reject", other, callId())
        advanceTimeBy(LinkCall.POLL_MS + 1)
        assertThat(c.state.value).isEqualTo(State.Declined(room))
    }

    @Test
    fun `no answer within the lifetime - no redirect, and the other phone is told to stop`() = runTest {
        val c = call()
        c.start(room, video = false)
        runCurrent()
        advanceTimeBy(LinkCall.LIFETIME_MS + LinkCall.POLL_MS + 1)
        assertThat(c.state.value).isEqualTo(State.NoAnswer(room))
        assertThat(server.sent.last().first).isEqualTo("m.call.hangup")
        assertThat(server.sent.last().second).contains("invite_timeout")
    }

    @Test
    fun `an answer to another call or by himself does not count`() = runTest {
        val c = call()
        c.start(room, video = false)
        runCurrent()
        server.replies = reply("m.call.answer", other, "some-other-call")
        advanceTimeBy(3 * LinkCall.POLL_MS)
        assertThat(c.state.value).isInstanceOf(State.Ringing::class.java)
        server.replies = reply("m.call.answer", me, callId())
        advanceTimeBy(3 * LinkCall.POLL_MS)
        assertThat(c.state.value).isInstanceOf(State.Ringing::class.java)
    }

    @Test
    fun `he hangs up while ringing - hangup sent, nothing opened`() = runTest {
        val c = call()
        c.start(room, video = false)
        runCurrent()
        c.hangUp()
        runCurrent()
        assertThat(c.state.value).isEqualTo(State.Ended(room, byMe = true))
        assertThat(server.sent.last().first).isEqualTo("m.call.hangup")
        assertThat(server.sent.last().second).contains("user_hangup")
        // a late answer changes nothing
        server.replies = reply("m.call.answer", other, callId())
        advanceTimeBy(5 * LinkCall.POLL_MS)
        assertThat(c.state.value).isEqualTo(State.Ended(room, byMe = true))
    }

    @Test
    fun `no link - the stock call, and a server error - failed`() = runTest {
        val noLink = call(linkFor = null)
        noLink.start(room, video = false)
        runCurrent()
        assertThat(noLink.state.value).isEqualTo(State.NoLink(room))
        assertThat(server.sent).isEmpty()

        server.failSend = true
        val c = call()
        c.start(room, video = false)
        runCurrent()
        assertThat(c.state.value).isInstanceOf(State.Failed::class.java)
    }

    @Test
    fun `a second start while ringing is ignored`() = runTest {
        val c = call()
        c.start(room, video = false)
        runCurrent()
        c.start(room, video = false)
        runCurrent()
        assertThat(server.sent.count { it.first == "m.call.invite" }).isEqualTo(1)
    }
}
