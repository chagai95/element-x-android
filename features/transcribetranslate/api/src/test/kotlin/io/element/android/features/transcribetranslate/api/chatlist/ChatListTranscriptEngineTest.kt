/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.transcribetranslate.api.chatlist

import com.google.common.truth.Truth.assertThat
import io.element.android.features.transcribetranslate.api.TtApi
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptEngine.Saved
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptEngine.Shown
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.Kind
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.ServerEvent
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

/** The clock starts at [T0]; a message "sent n seconds ago" has timestamp T0 - n s. */
private const val T0 = 1_000_000_000L
private const val ROOM = "!room:chagai.website"
private const val SENDER = "@friend:chagai.website"
private const val MIN = 60_000L
private const val HOUR = 60 * MIN

class ChatListTranscriptEngineTest {
    private class FakeSource : ChatListTranscriptEngine.Source {
        var available = true
        var enabled = true
        val disk = mutableMapOf<String, Saved>()
        val cache = mutableMapOf<String, Transcript>()
        var events: suspend (String) -> List<ServerEvent> = { emptyList() }
        var answer: suspend (String) -> Transcript = { Transcript("", TranscriptStatus.None) }
        var resolveCalls = 0
        var lookupCalls = 0
        var parallel = 0
        var maxParallel = 0

        override fun available() = available
        override fun enabled() = enabled

        override suspend fun recentEvents(roomId: String): List<ServerEvent> = onWire {
            resolveCalls++
            events(roomId)
        }

        override suspend fun lookup(roomId: String, eventId: String): Transcript = onWire {
            lookupCalls++
            // As TtRepository does: a final text goes into the shared cache.
            answer(eventId).also { if (it.hasText && it.status == TranscriptStatus.Done) cache[eventId] = it }
        }

        private suspend fun <T> onWire(block: suspend () -> T): T {
            parallel++
            maxParallel = maxOf(maxParallel, parallel)
            try {
                return block()
            } finally {
                parallel--
            }
        }

        override suspend fun cached(eventId: String) = cache[eventId]
        override suspend fun readSaved(key: String) = disk[key]
        override suspend fun writeSaved(key: String, saved: Saved) {
            disk[key] = saved
        }

        val requests get() = resolveCalls + lookupCalls
    }

    private val source = FakeSource()
    private val traces = mutableListOf<String>()

    private fun TestScope.engine() = ChatListTranscriptEngine(
        // The engine's own scope on the test clock (not backgroundScope: advanceUntilIdle ignores that one).
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
        source = source,
        now = { T0 + currentTime },
        trace = { level, line -> traces += "$level $line" },
    )

    private fun row(secondsAgo: Long, room: String = ROOM, kind: Kind = Kind.Voice) =
        ChatListVoice(room, T0 - secondsAgo * 1000, SENDER, kind, caption = null, prefix = "")

    private fun FakeSource.serverHas(row: ChatListVoice, eventId: String = "\$ev") {
        val previous = events
        events = { room -> if (room == row.roomId) listOf(ServerEvent(eventId, row.senderId, row.timestamp)) else previous(room) }
    }

    private fun done(text: String = "hello world") = Transcript(text, TranscriptStatus.Done)

    // --- Cache hit / miss -----------------------------------------------------------------------

    @Test
    fun `an old message is resolved and looked up once and the transcript is shown`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.answer = { done() }

        engine.watch(row)

        assertThat(engine.shown.value[row.key]).isEqualTo(Shown("hello world", draft = false))
        assertThat(source.resolveCalls).isEqualTo(1)
        assertThat(source.lookupCalls).isEqualTo(1)
        assertThat(source.disk[row.key]?.eventId).isEqualTo("\$ev")
        assertThat(traces.single { "step=shown" in it }).contains("chars=11")
    }

    @Test
    fun `a transcript that is shown is never asked for again`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.answer = { done() }
        engine.watch(row)

        repeat(20) { engine.watch(row) }
        advanceUntilIdle()

        assertThat(source.requests).isEqualTo(2)
    }

    @Test
    fun `after a restart a saved transcript is shown without any request`() = runTest {
        val row = row(secondsAgo = 3600)
        // What a previous run left on the phone.
        source.disk[row.key] = Saved("\$ev")
        source.cache["\$ev"] = done("from the phone")
        val engine = engine()

        engine.watch(row)

        assertThat(engine.shown.value[row.key]).isEqualTo(Shown("from the phone", draft = false))
        assertThat(source.requests).isEqualTo(0)
        assertThat(traces.single()).contains("step=cached")
    }

    @Test
    fun `a transcript the timeline or a notification fetched is used after resolving, without a lookup`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.cache["\$ev"] = done("fetched by the notification")

        engine.watch(row)

        assertThat(engine.shown.value[row.key]?.text).isEqualTo("fetched by the notification")
        assertThat(source.resolveCalls).isEqualTo(1)
        assertThat(source.lookupCalls).isEqualTo(0)
    }

    @Test
    fun `the transcript text is never in the log`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.answer = { done("very private words") }
        engine.watch(row)
        assertThat(traces).isNotEmpty()
        assertThat(traces.none { "private" in it }).isTrue()
    }

    // --- Negative caching -----------------------------------------------------------------------

    @Test
    fun `nothing there for an old message is remembered, also after a restart`() = runTest {
        val row = row(secondsAgo = 3 * 3600)
        source.serverHas(row)
        val first = engine()
        first.watch(row)
        assertThat(first.shown.value).isEmpty()
        assertThat(source.requests).isEqualTo(2)

        // Scrolling away and back, recomposition: nothing.
        repeat(10) { first.watch(row) }
        // A restart: a new engine, the same disk.
        val second = engine()
        second.watch(row)
        advanceUntilIdle()
        assertThat(source.requests).isEqualTo(2)
        assertThat(source.disk[row.key]?.reason).isEqualTo("no transcript yet")

        // After as long as the message was old (3 h) it is asked once more — one lookup, the id is known.
        advanceTimeBy(3 * HOUR + 1000)
        second.watch(row)
        assertThat(source.resolveCalls).isEqualTo(1)
        assertThat(source.lookupCalls).isEqualTo(2)
    }

    @Test
    fun `a chat the server never transcribes is asked once a day at most`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 5)
        source.serverHas(row)
        source.answer = { Transcript("", TranscriptStatus.Skipped) }

        engine.watch(row)
        advanceTimeBy(23 * HOUR)
        engine.watch(row)

        assertThat(source.lookupCalls).isEqualTo(1)
        assertThat(traces.single { "step=stopped" in it }).contains("reason=\"the server does not transcribe this chat\"")
    }

    @Test
    fun `a refusal (403, 404) is remembered and is a warning`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 5)
        source.serverHas(row)
        source.answer = { throw TtApi.HttpError(404, "not found") }

        engine.watch(row)
        val askAgainAt = T0 + currentTime + 24 * HOUR
        engine.watch(row)

        assertThat(source.lookupCalls).isEqualTo(1)
        assertThat(source.disk[row.key]?.negativeUntil).isEqualTo(askAgainAt)
        assertThat(traces.single { "step=stopped" in it }).startsWith("Warning ")
    }

    // --- Retry and stop -------------------------------------------------------------------------

    @Test
    fun `a just-arrived message is looked at on the schedule until the transcript is there`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 2)
        source.serverHas(row)
        val lookedAtAge = mutableListOf<Long>()
        source.answer = {
            val age = (T0 + currentTime - row.timestamp) / 1000
            lookedAtAge += age
            if (age >= 60) done("ready") else Transcript("", TranscriptStatus.Pending)
        }

        val job = launch { engine.watch(row) }
        advanceUntilIdle()

        assertThat(job.isCompleted).isTrue()
        assertThat(lookedAtAge).containsExactly(2L, 15L, 30L, 60L).inOrder()
        assertThat(engine.shown.value[row.key]).isEqualTo(Shown("ready", draft = false))
        assertThat(source.resolveCalls).isEqualTo(1)
    }

    @Test
    fun `no transcript in four minutes - seven looks, then remembered for ten minutes`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 2)
        source.serverHas(row)

        val job = launch { engine.watch(row) }
        advanceUntilIdle()

        assertThat(job.isCompleted).isTrue()
        assertThat(source.lookupCalls).isEqualTo(7)
        assertThat(source.resolveCalls).isEqualTo(1)
        assertThat(engine.shown.value).isEmpty()
        assertThat(source.disk[row.key]?.negativeUntil).isEqualTo(T0 + currentTime + 10 * MIN)
        engine.watch(row)
        assertThat(source.lookupCalls).isEqualTo(7)
    }

    @Test
    fun `a draft is shown at once and replaced by the final text`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 2)
        source.serverHas(row)
        var n = 0
        source.answer = { if (++n < 3) Transcript("draft", TranscriptStatus.Improving) else done("final") }

        val job = launch { engine.watch(row) }
        runCurrent()
        advanceTimeBy(ChatListTranscriptRules.SETTLE_MS + 1)
        assertThat(engine.shown.value[row.key]).isEqualTo(Shown("draft", draft = true))
        advanceUntilIdle()

        assertThat(job.isCompleted).isTrue()
        assertThat(engine.shown.value[row.key]).isEqualTo(Shown("final", draft = false))
        assertThat(source.lookupCalls).isEqualTo(3)
    }

    @Test
    fun `retries stop when a newer message replaces the row`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 2)
        source.serverHas(row)

        val job = launch { engine.watch(row) }
        advanceTimeBy(20_000)
        assertThat(source.lookupCalls).isEqualTo(2)
        // The row now shows a newer message: its effect is cancelled.
        job.cancelAndJoin()
        advanceTimeBy(10 * MIN)

        assertThat(source.lookupCalls).isEqualTo(2)
    }

    @Test
    fun `a row that only flies by asks nothing`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)

        val job = launch { engine.watch(row) }
        advanceTimeBy(ChatListTranscriptRules.SETTLE_MS - 100)
        job.cancelAndJoin()
        advanceUntilIdle()

        assertThat(source.requests).isEqualTo(0)
    }

    @Test
    fun `scrolling away and back does not restart the schedule`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 2)
        source.serverHas(row)

        // On screen for 20 s (looks at 2 s and 15 s), away, back at 50 s of age.
        val first = launch { engine.watch(row) }
        advanceTimeBy(20_000)
        first.cancelAndJoin()
        advanceTimeBy(28_000)
        val second = launch { engine.watch(row) }
        advanceUntilIdle()

        assertThat(second.isCompleted).isTrue()
        // 2 before + one on return (50 s) + 60, 105, 165, 240 → the bound still holds.
        assertThat(source.lookupCalls).isEqualTo(7)
        assertThat(source.resolveCalls).isEqualTo(1)
    }

    @Test
    fun `an own message that is not on the server yet is found on a later look`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 1)
        source.answer = { done("my own note") }

        val job = launch { engine.watch(row) }
        advanceTimeBy(5_000)
        assertThat(source.resolveCalls).isEqualTo(1)
        assertThat(source.lookupCalls).isEqualTo(0)
        // The server's time differs from the phone's by 800 ms.
        source.events = { listOf(ServerEvent("\$mine", SENDER, row.timestamp + 800)) }
        advanceUntilIdle()

        assertThat(job.isCompleted).isTrue()
        assertThat(source.resolveCalls).isEqualTo(2)
        assertThat(engine.shown.value[row.key]?.text).isEqualTo("my own note")
    }

    // --- De-duplication and load ----------------------------------------------------------------

    @Test
    fun `two watchers of the same message share one request`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        val gate = CompletableDeferred<Unit>()
        source.answer = {
            gate.await()
            done()
        }

        val a = launch { engine.watch(row) }
        val b = launch { engine.watch(row.copy()) }
        advanceTimeBy(5_000)
        assertThat(source.lookupCalls).isEqualTo(1)
        gate.complete(Unit)
        advanceUntilIdle()

        assertThat(a.isCompleted && b.isCompleted).isTrue()
        assertThat(source.resolveCalls).isEqualTo(1)
        assertThat(source.lookupCalls).isEqualTo(1)
    }

    @Test
    fun `a cold start with many voice rows asks two requests per row, two at a time`() = runTest {
        val engine = engine()
        val rows = (1..12).map { row(secondsAgo = 3600L + it, room = "!r$it:chagai.website") }
        rows.forEach { source.serverHas(it, eventId = "\$ev-${it.roomId}") }
        source.answer = {
            delay(300)
            done("text of $it")
        }
        val slowEvents = source.events
        source.events = {
            delay(300)
            slowEvents(it)
        }

        rows.forEach { launch { engine.watch(it) } }
        advanceUntilIdle()

        assertThat(engine.shown.value).hasSize(12)
        assertThat(source.resolveCalls).isEqualTo(12)
        assertThat(source.lookupCalls).isEqualTo(12)
        assertThat(source.maxParallel).isEqualTo(ChatListTranscriptRules.MAX_PARALLEL)
        // A second pass (recomposition, scrolling, the next app start with the same disk): nothing.
        rows.forEach { launch { engine.watch(it) } }
        advanceUntilIdle()
        assertThat(source.requests).isEqualTo(24)
    }

    @Test
    fun `an unreachable server is asked by the first two rows only, then left alone for a minute`() = runTest {
        val engine = engine()
        val rows = (1..10).map { row(secondsAgo = 3600L + it, room = "!r$it:chagai.website") }
        source.events = { throw IOException("no network") }

        val jobs = rows.map { launch { engine.watch(it) } }
        advanceTimeBy(30_000)

        assertThat(source.requests).isAtMost(ChatListTranscriptRules.MAX_PARALLEL)
        assertThat(engine.shown.value).isEmpty()
        // Nothing is written to disk for a network problem.
        assertThat(source.disk).isEmpty()
        jobs.forEach { it.cancelAndJoin() }
    }

    @Test
    fun `when the server is back the transcripts come`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.events = { throw IOException("no network") }
        engine.watch(row)
        assertThat(source.requests).isEqualTo(1)

        source.serverHas(row)
        source.answer = { done("back") }
        advanceTimeBy(ChatListTranscriptRules.UNREACHABLE_PAUSE_MS + 1)
        engine.watch(row)

        assertThat(engine.shown.value[row.key]?.text).isEqualTo("back")
    }

    // --- Switch and account ---------------------------------------------------------------------

    @Test
    fun `switched off - nothing is asked`() = runTest {
        val engine = engine()
        source.enabled = false
        val row = row(secondsAgo = 3600)
        source.serverHas(row)

        engine.watch(row)

        assertThat(currentTime).isEqualTo(0)
        assertThat(source.requests).isEqualTo(0)
    }

    @Test
    fun `an account that is not on his server - nothing is asked, ever`() = runTest {
        val engine = engine()
        source.available = false
        val row = row(secondsAgo = 3600)
        source.serverHas(row)

        engine.watch(row)

        assertThat(source.requests).isEqualTo(0)
        assertThat(source.disk).isEmpty()
    }

    @Test
    fun `the session arriving a moment after the list is waited for`() = runTest {
        val engine = engine()
        source.available = false
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.answer = { done() }

        val job = launch { engine.watch(row) }
        advanceTimeBy(2_500)
        source.available = true
        advanceUntilIdle()

        assertThat(job.isCompleted).isTrue()
        assertThat(engine.shown.value[row.key]?.text).isEqualTo("hello world")
    }

    @Test
    fun `clearing forgets what is shown`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.answer = { done() }
        engine.watch(row)

        engine.clear()

        assertThat(engine.shown.value).isEmpty()
    }

    @Test
    fun `an unexpected failure inside a look never reaches the row`() = runTest {
        val engine = engine()
        val row = row(secondsAgo = 3600)
        source.serverHas(row)
        source.answer = { throw IllegalStateException("bug") }

        engine.watch(row)

        assertThat(engine.shown.value).isEmpty()
        assertThat(traces.last()).startsWith("Warning ")
    }
}
