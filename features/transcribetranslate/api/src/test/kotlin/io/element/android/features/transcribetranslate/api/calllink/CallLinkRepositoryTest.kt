/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.calllink

import com.google.common.truth.Truth.assertThat
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository.SaveResult
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules.Source
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

class CallLinkRepositoryTest {
    private val me = "@me:chagai.website"
    private val room = "!r:chagai.website"

    /** A tiny homeserver: a map of paths; state writes refused with 403 when [canSendState] is false. */
    private class FakeServer(var canSendState: Boolean) : CallLinkRepository.Http {
        val docs = mutableMapOf<String, String>()
        val puts = mutableListOf<String>()

        override suspend fun get(path: String): String? = docs[path]

        override suspend fun put(path: String, body: String) {
            if (path.contains("/state/") && !canSendState) throw CallLinkRepository.HttpError(403, "M_FORBIDDEN", "not allowed")
            puts += path
            docs[path] = body
        }
    }

    private lateinit var server: FakeServer

    @Before
    fun setUp() {
        CallLinkRepository.resetForTests()
        server = FakeServer(canSendState = true)
        CallLinkRepository.http = server
        CallLinkRepository.userIdProvider = { me }
    }

    @After
    fun tearDown() {
        CallLinkRepository.resetForTests()
    }

    private val statePath get() = CallLinkRepository.statePath(room)
    private val adPath get() = CallLinkRepository.accountDataPath(me, room)

    @Test
    fun `paths are the Matrix client API ones, url-encoded`() {
        assertThat(statePath).isEqualTo("/rooms/%21r%3Achagai.website/state/website.chagai.call_link/")
        assertThat(adPath).isEqualTo("/user/%40me%3Achagai.website/rooms/%21r%3Achagai.website/account_data/website.chagai.call_link")
    }

    @Test
    fun `with the rights the link goes into the room state`() = runTest {
        assertThat(CallLinkRepository.set(room, "meet.chagai.website/molly")).isEqualTo(SaveResult.SavedForChat)
        assertThat(server.puts).containsExactly(statePath)
        assertThat(server.docs[statePath]).isEqualTo("""{"url":"https://meet.chagai.website/molly"}""")
        assertThat(CallLinkRepository.cached(room)?.source).isEqualTo(Source.ROOM)
    }

    @Test
    fun `without the rights it falls back to his room account data`() = runTest {
        server.canSendState = false
        assertThat(CallLinkRepository.set(room, "https://meet.chagai.website/molly")).isEqualTo(SaveResult.SavedForMe)
        assertThat(server.puts).containsExactly(adPath)
        assertThat(CallLinkRepository.cached(room)?.url).isEqualTo("https://meet.chagai.website/molly")
        assertThat(CallLinkRepository.cached(room)?.source).isEqualTo(Source.MINE)
    }

    @Test
    fun `sharing a link clears his older private one so it does not keep winning`() = runTest {
        server.docs[adPath] = """{"url":"https://old.example.org/x"}"""
        CallLinkRepository.refresh(room, maxAgeMs = 0)
        assertThat(CallLinkRepository.set(room, "https://meet.chagai.website/molly")).isEqualTo(SaveResult.SavedForChat)
        assertThat(server.docs[adPath]).isEqualTo("{}")
        assertThat(CallLinkRepository.cached(room)?.url).isEqualTo("https://meet.chagai.website/molly")
    }

    @Test
    fun `refresh reads both places and the cache follows`() = runTest {
        server.docs[statePath] = """{"url":"https://meet.jit.si/shared"}"""
        assertThat(CallLinkRepository.refresh(room, maxAgeMs = 0)?.url).isEqualTo("https://meet.jit.si/shared")
        server.docs[adPath] = """{"url":"https://meet.chagai.website/mine"}"""
        assertThat(CallLinkRepository.refresh(room, maxAgeMs = 0)?.url).isEqualTo("https://meet.chagai.website/mine")
        server.docs.clear()
        assertThat(CallLinkRepository.refresh(room, maxAgeMs = 0)).isNull()
        assertThat(CallLinkRepository.cached(room)).isNull()
    }

    @Test
    fun `an unreachable server keeps the last known link (a ringing call still opens it)`() = runTest {
        server.docs[adPath] = """{"url":"https://meet.chagai.website/molly"}"""
        CallLinkRepository.refresh(room, maxAgeMs = 0)
        CallLinkRepository.http = object : CallLinkRepository.Http {
            override suspend fun get(path: String): String? = throw java.io.IOException("offline")
            override suspend fun put(path: String, body: String) = throw java.io.IOException("offline")
        }
        assertThat(CallLinkRepository.linkFor(room)?.url).isEqualTo("https://meet.chagai.website/molly")
    }

    @Test
    fun `blank removes, and a shared link set by someone else is reported when he may not remove it`() = runTest {
        server.docs[statePath] = """{"url":"https://meet.jit.si/shared"}"""
        server.docs[adPath] = """{"url":"https://meet.chagai.website/mine"}"""
        server.canSendState = false
        assertThat(CallLinkRepository.set(room, "  ")).isEqualTo(SaveResult.CannotClearShared)
        assertThat(server.docs[adPath]).isEqualTo("{}")
        assertThat(CallLinkRepository.cached(room)?.url).isEqualTo("https://meet.jit.si/shared")
        server.canSendState = true
        assertThat(CallLinkRepository.set(room, null)).isEqualTo(SaveResult.Cleared)
        assertThat(CallLinkRepository.cached(room)).isNull()
    }

    @Test
    fun `invalid input is refused without touching the server, and other servers' accounts are off`() = runTest {
        assertThat(CallLinkRepository.set(room, "javascript:alert(1)")).isEqualTo(SaveResult.Invalid)
        assertThat(server.puts).isEmpty()
        CallLinkRepository.userIdProvider = { null }
        assertThat(CallLinkRepository.isAvailable).isFalse()
        assertThat(CallLinkRepository.set(room, "https://meet.chagai.website/x")).isInstanceOf(SaveResult.Failed::class.java)
        assertThat(server.puts).isEmpty()
    }

    @Test
    fun `the ask-to-set shortcut is per room`() {
        CallLinkRepository.requestAskToSet(room)
        assertThat(CallLinkRepository.askToSet.value).isEqualTo(room)
        CallLinkRepository.clearAskToSet()
        assertThat(CallLinkRepository.askToSet.value).isNull()
    }

    // --- chagai.50: the other person's calls carry their link ---

    private val theirsPath get() = LinkCall.invitesFromOthersPath(room, me)

    private fun invitesPage(vararg senderAndUrl: Pair<String, String?>) = """{"chunk":[""" + senderAndUrl.joinToString(",") { (sender, url) ->
        val link = url?.let { ""","website.chagai.call_link":{"url":"$it"}""" }.orEmpty()
        """{"type":"m.call.invite","sender":"$sender","content":{"call_id":"c","version":"1"$link}}"""
    } + "]}"

    @Test
    fun `a chat with no link of its own uses the link the other person's calls carry`() = runTest {
        server.docs[theirsPath] = invitesPage("@chagai:chagai.website" to "https://meet.chagai.website/molly")
        val link = CallLinkRepository.refresh(room, maxAgeMs = 0)
        assertThat(link).isEqualTo(CallLinkRules.CallLink("https://meet.chagai.website/molly", Source.THEIRS))
        assertThat(CallLinkRepository.cached(room)?.source).isEqualTo(Source.THEIRS)
    }

    @Test
    fun `her own or the chat's link wins over the other person's, and the invites are not even read then`() = runTest {
        server.docs[theirsPath] = invitesPage("@chagai:chagai.website" to "https://meet.chagai.website/molly")
        server.docs[statePath] = """{"url":"https://meet.jit.si/room"}"""
        val reads = mutableListOf<String>()
        val inner = server
        CallLinkRepository.http = object : CallLinkRepository.Http {
            override suspend fun get(path: String): String? = inner.get(path).also { reads += path }
            override suspend fun put(path: String, body: String) = inner.put(path, body)
        }
        assertThat(CallLinkRepository.refresh(room, maxAgeMs = 0)?.source).isEqualTo(Source.ROOM)
        assertThat(reads).doesNotContain(theirsPath)
    }

    @Test
    fun `a link learned from a ringing invite is kept, but never replaces one of her own`() = runTest {
        CallLinkRepository.learnFromInvite(room, "meet.chagai.website/molly")
        assertThat(CallLinkRepository.cached(room)).isEqualTo(CallLinkRules.CallLink("https://meet.chagai.website/molly", Source.THEIRS))
        // The server has no invite page for her (e.g. it failed / nothing found): the learned link stays.
        assertThat(CallLinkRepository.refresh(room, maxAgeMs = 0)?.url).isEqualTo("https://meet.chagai.website/molly")
        // She sets her own → it wins; a later ring with another link does not replace it.
        assertThat(CallLinkRepository.set(room, "https://meet.jit.si/hers")).isEqualTo(SaveResult.SavedForChat)
        CallLinkRepository.learnFromInvite(room, "https://meet.chagai.website/other")
        assertThat(CallLinkRepository.cached(room)?.url).isEqualTo("https://meet.jit.si/hers")
        // She removes hers → back to the other person's link.
        assertThat(CallLinkRepository.set(room, "")).isEqualTo(SaveResult.Cleared)
        assertThat(CallLinkRepository.cached(room)?.url).isEqualTo("https://meet.chagai.website/other")
    }

    @Test
    fun `a non-web link in someone's invite is ignored`() = runTest {
        CallLinkRepository.learnFromInvite(room, "javascript:alert(1)")
        assertThat(CallLinkRepository.cached(room)).isNull()
        server.docs[theirsPath] = invitesPage("@chagai:chagai.website" to "intent://x")
        assertThat(CallLinkRepository.refresh(room, maxAgeMs = 0)).isNull()
    }
}
