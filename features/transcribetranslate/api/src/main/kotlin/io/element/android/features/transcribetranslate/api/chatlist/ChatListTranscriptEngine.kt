/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.chatlist

import androidx.compose.runtime.Immutable
import io.element.android.features.transcribetranslate.api.TtApi
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.Next
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, chagai.33): a chat-list row whose latest message is a voice / audio / video
 * message. The room list has no event id, so the row is known by chat + time + sender.
 */
@Immutable
data class ChatListVoice(
    val roomId: String,
    /** The message's server time (ms). */
    val timestamp: Long,
    val senderId: String,
    val kind: ChatListTranscriptRules.Kind,
    /** What the sender wrote with it, if anything (never the file name). */
    val caption: String?,
    /** What the row shows in front of the message in a group ("Name: ", bold as upstream makes it); empty in a 1:1 chat. */
    val prefix: CharSequence,
) {
    val key: String = ChatListTranscriptRules.key(roomId, timestamp, senderId)
}

/**
 * Fork (Matrix Chat, chagai.33): fetches the transcripts the chat list shows — lazily, for rows that
 * are on screen, and as rarely as possible. `ChatListTranscriptRules` holds the decisions; this
 * class holds the bookkeeping (tested in `ChatListTranscriptEngineTest` with a virtual clock):
 *
 * - a row calls [watch] while it is composed (on screen or about to be) and still shows that
 *   message; the coroutine is cancelled when the row scrolls away or a newer message replaces it,
 *   so nothing is asked for rows nobody looks at and the retries stop by themselves;
 * - a transcript already on the phone (fetched by the timeline, a notification or this list) is
 *   shown without a request; a final one is fetched once, ever;
 * - one look per message at a time ([inFlight]), at most [ChatListTranscriptRules.MAX_PARALLEL]
 *   on the wire, nothing while the server is unreachable, and "nothing there" is remembered
 *   (memory + disk) so scrolling, recomposition and app restarts do not ask again.
 */
class ChatListTranscriptEngine(
    private val scope: CoroutineScope,
    private val source: Source,
    private val now: () -> Long = System::currentTimeMillis,
    private val trace: (level: Level, line: String) -> Unit = { _, _ -> },
) {
    enum class Level { Info, Warning }

    /** Everything the engine needs from outside (the server, the shared cache, the settings). */
    interface Source {
        /** A session on his own server is signed in. */
        fun available(): Boolean

        /** The switch in Settings. */
        fun enabled(): Boolean

        /** The chat's newest message events from the homeserver, newest first (ids, senders, times). */
        suspend fun recentEvents(roomId: String): List<ChatListTranscriptRules.ServerEvent>

        /** Lookup only — must never make the server transcribe. Stores what it gets in the shared cache. */
        suspend fun lookup(roomId: String, eventId: String): Transcript

        /** The shared transcript cache (memory + disk), whoever filled it. */
        suspend fun cached(eventId: String): Transcript?

        suspend fun readSaved(key: String): Saved?

        suspend fun writeSaved(key: String, saved: Saved)
    }

    /** What is kept on disk per row: the event id once found, and "do not ask again before". */
    data class Saved(val eventId: String?, val negativeUntil: Long = 0, val reason: String? = null)

    /** The transcript a row shows. [draft]: a better version is still being made. */
    data class Shown(val text: String, val draft: Boolean)

    private class Entry(
        @Volatile var eventId: String? = null,
        @Volatile var negativeUntil: Long = 0,
        @Volatile var reason: String? = null,
        @Volatile var looks: Int = 0,
        @Volatile var negativeTraced: Boolean = false,
    )

    private val _shown = MutableStateFlow<Map<String, Shown>>(emptyMap())
    val shown: StateFlow<Map<String, Shown>> = _shown.asStateFlow()

    /** The transcript of one row; emits only when that row's text changes. */
    fun shownFor(key: String): Flow<Shown?> = _shown.map { it[key] }.distinctUntilChanged()

    private val entries = ConcurrentHashMap<String, Entry>()
    private val entriesMutex = Mutex()
    private val inFlight = HashMap<String, Deferred<Next>>()
    private val inFlightMutex = Mutex()
    private val wire = Semaphore(ChatListTranscriptRules.MAX_PARALLEL)

    @Volatile private var pausedUntil = 0L

    /**
     * Runs while the row is on screen and still shows this message. Returns when there is nothing
     * more to do for now; cancelling it (row gone, newer message) stops the retries.
     */
    suspend fun watch(row: ChatListVoice) {
        val key = row.key
        if (_shown.value[key]?.draft == false) return
        val enabled = source.enabled()
        // (Not waited for when the switch is off.)
        if (ChatListTranscriptRules.skipReason(available = !enabled || awaitAvailable(), enabled = enabled) != null) return

        val entry = entry(key)
        entry.eventId?.let { eventId ->
            source.cached(eventId)?.takeIf { it.hasText }?.let { cached ->
                publish(key, cached)
                if (cached.status == TranscriptStatus.Done) {
                    line(Level.Info, "cached", row, entry, "chars" to cached.text.length.toString())
                    return
                }
            }
        }

        // A row that only flies by asks nothing.
        delay(ChatListTranscriptRules.SETTLE_MS)
        while (true) {
            val t = now()
            if (entry.negativeUntil > t) {
                if (!entry.negativeTraced) {
                    entry.negativeTraced = true
                    line(Level.Info, "remembered", row, entry, "reason" to entry.reason, "askAgainIn" to "${(entry.negativeUntil - t) / 1000}s")
                }
                return
            }
            val pause = pausedUntil - t
            if (pause > 0) {
                delay(pause)
                continue
            }
            if (!source.enabled()) return
            when (val next = look(row, entry)) {
                is Next.Retry -> delay(next.delayMs)
                is Next.Stop -> return
            }
        }
    }

    /** Forget everything (Settings → "Clear saved transcripts"). */
    fun clear() {
        entries.clear()
        _shown.value = emptyMap()
        pausedUntil = 0
    }

    /** At app start the list can be composed a moment before the session is installed. */
    private suspend fun awaitAvailable(): Boolean {
        repeat(AVAILABLE_WAIT_STEPS) {
            if (source.available()) return true
            delay(AVAILABLE_WAIT_STEP_MS)
        }
        return source.available()
    }

    private suspend fun entry(key: String): Entry {
        entries[key]?.let { return it }
        return entriesMutex.withLock {
            entries[key] ?: run {
                val saved = runCatching { source.readSaved(key) }.getOrNull()
                if (entries.size >= MAX_ENTRIES) trim()
                Entry(eventId = saved?.eventId, negativeUntil = saved?.negativeUntil ?: 0, reason = saved?.reason).also { entries[key] = it }
            }
        }
    }

    /** Only the rows of the chat list ever live here; old ones (replaced by newer messages) go first. */
    private fun trim() {
        val keep = _shown.value.keys
        entries.keys.filter { it !in keep }.take(MAX_ENTRIES / 2).forEach { entries.remove(it) }
        if (entries.size >= MAX_ENTRIES) {
            entries.clear()
            _shown.value = emptyMap()
        }
    }

    /** One look per message at a time: a second caller waits for the first one's answer. */
    private suspend fun look(row: ChatListVoice, entry: Entry): Next {
        val running = inFlightMutex.withLock {
            inFlight[row.key] ?: scope.async {
                try {
                    wire.withPermit { doLook(row, entry) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Never let a look take the chat list down with it.
                    finish(row, entry, entry.looks, "error:" + e.javaClass.simpleName, Next.Stop("internal error", ChatListTranscriptRules.NEGATIVE_MIN_MS), trouble = true)
                } finally {
                    inFlightMutex.withLock { inFlight.remove(row.key) }
                }
            }.also { inFlight[row.key] = it }
        }
        return running.await()
    }

    private suspend fun doLook(row: ChatListVoice, entry: Entry): Next {
        // The server went away while this one waited for its turn: do not pile on.
        (pausedUntil - now()).takeIf { it > 0 }?.let { return Next.Retry(it) }

        val n = ++entry.looks
        val age = now() - row.timestamp

        val eventId = entry.eventId ?: run {
            val events = try {
                source.recentEvents(row.roomId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return failed(row, entry, n, e, age)
            }
            ChatListTranscriptRules.pickEvent(events, row.timestamp, row.senderId)
                ?.also {
                    entry.eventId = it
                    save(row.key, entry)
                }
                ?: return finish(row, entry, n, "message not found", ChatListTranscriptRules.afterUnresolved(age, n))
        }

        // The timeline or a notification may have fetched it: then there is nothing to ask.
        source.cached(eventId)?.takeIf { it.status == TranscriptStatus.Done && it.hasText }?.let { cached ->
            publish(row.key, cached)
            line(Level.Info, "shown", row, entry, "n" to n.toString(), "chars" to cached.text.length.toString(), "status" to cached.status.wire, "from" to "phone")
            return Next.Stop("final transcript")
        }

        val transcript = try {
            source.lookup(row.roomId, eventId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failed(row, entry, n, e, age)
        }
        val decision = ChatListTranscriptRules.afterLookup(transcript.status, transcript.hasText, age, n)
        if (decision.show) {
            publish(row.key, transcript)
            line(Level.Info, "shown", row, entry, "n" to n.toString(), "chars" to transcript.text.length.toString(), "status" to transcript.status.wire, "from" to "server")
        }
        return finish(row, entry, n, transcript.status.wire, decision.next)
    }

    private suspend fun failed(row: ChatListVoice, entry: Entry, n: Int, e: Exception, age: Long): Next {
        val code = (e as? TtApi.HttpError)?.code
        when (code) {
            null -> pausedUntil = now() + ChatListTranscriptRules.UNREACHABLE_PAUSE_MS
            401 -> pausedUntil = now() + ChatListTranscriptRules.NEGATIVE_MIN_MS
        }
        val answer = if (code != null) "http-$code" else "error:" + e.javaClass.simpleName
        return finish(row, entry, n, answer, ChatListTranscriptRules.afterError(code, age, n), trouble = true)
    }

    private suspend fun finish(row: ChatListVoice, entry: Entry, n: Int, answer: String, next: Next, trouble: Boolean = false): Next {
        when (next) {
            is Next.Retry -> line(Level.Info, "look", row, entry, "n" to n.toString(), "answer" to answer, "next" to "retry in ${next.delayMs / 1000}s")
            is Next.Stop -> {
                if (next.negativeForMs > 0) {
                    entry.negativeUntil = now() + next.negativeForMs
                    entry.reason = next.reason
                    entry.negativeTraced = true
                    if (next.persist) save(row.key, entry)
                }
                line(
                    if (trouble) Level.Warning else Level.Info,
                    "stopped", row, entry,
                    "n" to n.toString(), "answer" to answer, "reason" to next.reason,
                    "askAgainIn" to "${next.negativeForMs / 1000}s", "transcriptShown" to (_shown.value[row.key] != null).toString(),
                )
            }
        }
        return next
    }

    private fun publish(key: String, transcript: Transcript) {
        val value = Shown(transcript.text, draft = transcript.status != TranscriptStatus.Done)
        _shown.update { current ->
            when {
                current[key] == value -> current
                // Bounded: the list shows one message per chat.
                current.size >= MAX_ENTRIES && key !in current -> mapOf(key to value)
                else -> current + (key to value)
            }
        }
    }

    private suspend fun save(key: String, entry: Entry) {
        runCatching { source.writeSaved(key, Saved(entry.eventId, entry.negativeUntil, entry.reason)) }
    }

    /** `LISTTRACE kind=transcript step=… room=… event=… key=value` — never the text, only its length. */
    private fun line(level: Level, step: String, row: ChatListVoice, entry: Entry, vararg fields: Pair<String, String?>) {
        trace(level, traceLine(step, row.roomId, entry.eventId, row.kind.wire, *fields))
    }

    companion object {
        private const val MAX_ENTRIES = 500
        private const val AVAILABLE_WAIT_STEPS = 10
        private const val AVAILABLE_WAIT_STEP_MS = 1_000L

        fun traceLine(step: String, roomId: String, eventId: String?, type: String, vararg fields: Pair<String, String?>): String =
            buildString {
                append("LISTTRACE kind=transcript step=").append(step)
                append(" room=").append(roomId)
                append(" event=").append(eventId ?: "?")
                append(" type=").append(type)
                fields.forEach { (k, v) ->
                    if (v != null) append(' ').append(k).append('=').append(if (v.any { it == ' ' }) "\"$v\"" else v)
                }
            }
    }
}
