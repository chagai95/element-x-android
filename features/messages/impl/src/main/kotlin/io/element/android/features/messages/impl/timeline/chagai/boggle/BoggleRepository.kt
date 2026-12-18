/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, "Boggle in the chat"): the Boggle events of the open chat, read from the
 * homeserver. The Rust SDK's timeline drops custom event types before the app ever sees them, so
 * the rows are fetched here (`/messages` filtered to website.chagai.boggle.*) and placed into the
 * timeline by [BoggleTimeline].
 *
 * While a chat is open it is re-read every [FAST_MS] when a game is waiting or running there, else
 * every [SLOW_MS]; right after this phone sends a Boggle event it is re-read at once. Only on his
 * homeserver (same rule as the other server features).
 */
object BoggleRepository {
    const val FAST_MS = 2_500L
    const val SLOW_MS = 30_000L
    private const val LIMIT = 100

    private val events = MutableStateFlow<Map<String, List<BoggleProtocol.Event>>>(emptyMap())
    private val wake = ConcurrentHashMap<String, Channel<Unit>>()
    private val json = Json { ignoreUnknownKeys = true }

    fun events(roomId: String): Flow<List<BoggleProtocol.Event>> =
        events.map { it[roomId].orEmpty() }.distinctUntilChanged()

    /** Ask for an immediate re-read (after sending). */
    fun refreshSoon(roomId: String) {
        wake[roomId]?.trySend(Unit)
    }

    /** Runs while the chat is open (cancelled with it). */
    suspend fun keepFresh(roomId: String) {
        if (!TtHook.isAvailable) return
        val ch = Channel<Unit>(Channel.CONFLATED)
        wake[roomId] = ch
        try {
            while (true) {
                val list = fetch(roomId)
                if (list != null) events.update { it + (roomId to list) }
                val now = System.currentTimeMillis()
                val active = BoggleProtocol.buildGames(list ?: events.value[roomId].orEmpty()).any { g ->
                    g.isOpen(now) || (g.start != null && g.points == null && now < g.start.deadlineTs + 60_000)
                }
                withTimeoutOrNull(if (active) FAST_MS else SLOW_MS) { ch.receive() }
            }
        } finally {
            wake.remove(roomId, ch)
        }
    }

    private suspend fun fetch(roomId: String): List<BoggleProtocol.Event>? = try {
        parse(TtRepository.api.roomEventsOfTypes(roomId, listOf(BoggleProtocol.NS + ".*"), LIMIT))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, "Boggle: could not read the chat's Boggle events")
        null
    }

    /** The `chunk` of a `/messages` answer → Boggle events, oldest first. */
    fun parse(body: String): List<BoggleProtocol.Event> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val chunk = root["chunk"] as? JsonArray ?: return emptyList()
        return chunk.mapNotNull { BoggleProtocol.parseEvent(it.toString()) }.sortedBy { it.ts }
    }
}
