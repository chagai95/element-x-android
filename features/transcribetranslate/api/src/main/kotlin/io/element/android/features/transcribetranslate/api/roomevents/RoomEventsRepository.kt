/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.roomevents

import android.content.Context
import android.content.SharedPreferences
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, "hide room events"): which chats show room events (see [RoomEventsConfig]).
 *
 * The value lives on his Matrix account (room account data, shared with Cinny). The last known
 * value is also kept on the phone so a chat opens in the right state at once and offline. While a
 * chat is open it is re-read every [POLL_MS], so a change made in Cinny arrives by itself.
 */
object RoomEventsRepository {
    private val _showRooms = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** roomId → "Show room events in this chat". A chat that is not in the map is off. */
    val showRooms: StateFlow<Map<String, Boolean>> = _showRooms.asStateFlow()

    /**
     * Whether the chat shows room events. Accounts that are not on his homeserver cannot reach the
     * switch, so they keep the stock behaviour (shown).
     */
    fun showEvents(roomId: String): Flow<Boolean> =
        showRooms.map { !TtHook.isAvailable || it[roomId] == true }.distinctUntilChanged()

    private val readAt = ConcurrentHashMap<String, Long>()
    private val raw = ConcurrentHashMap<String, String>()
    private val mutex = Mutex()

    @Volatile private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        runCatching {
            val on = p.getStringSet(K_ROOMS, emptySet()).orEmpty()
            if (on.isNotEmpty()) _showRooms.update { known -> on.associateWith { true } + known }
        }
    }

    private fun remember(roomId: String, show: Boolean) {
        _showRooms.update { it + (roomId to show) }
        prefs?.edit()?.putStringSet(K_ROOMS, _showRooms.value.filterValues { it }.keys.toSet())?.apply()
    }

    /** Asks the homeserver for this chat's switch when what we know is older than [maxAgeMs]. */
    suspend fun refresh(roomId: String, maxAgeMs: Long = POLL_MS) {
        val session = TtHook.session ?: return
        if (!TtHook.isAvailable) return
        mutex.withLock {
            if (System.currentTimeMillis() - (readAt[roomId] ?: 0L) < maxAgeMs) return
            // Stamped before asking, so an unreachable server is asked again at the next round, not at once.
            readAt[roomId] = System.currentTimeMillis()
            try {
                val json = TtRepository.api.roomAccountData(session.userId, roomId, RoomEventsConfig.ROOM_TYPE)
                if (json != null) raw[roomId] = json else raw.remove(roomId)
                remember(roomId, RoomEventsConfig.parseShowEvents(json))
            } catch (e: CancellationException) {
                readAt.remove(roomId)
                throw e
            } catch (e: Exception) {
                Timber.w("room-events: reading the chat's switch failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** While a chat is on screen: keeps its switch up to date. */
    suspend fun keepFresh(roomId: String) {
        // Other accounts cannot reach the switch (see [showEvents]): nothing to keep fresh.
        if (!TtHook.isAvailable) return
        while (true) {
            refresh(roomId)
            delay(POLL_MS)
        }
    }

    /** Shows the change at once, saves it on the homeserver, and takes it back when saving failed. */
    suspend fun set(roomId: String, show: Boolean): Boolean {
        val session = TtHook.session ?: return false
        if (!TtHook.isAvailable) return false
        val before = _showRooms.value[roomId] ?: false
        remember(roomId, show)
        return mutex.withLock {
            try {
                // Read, change, write — keeps whatever else the document holds.
                val current = runCatching {
                    TtRepository.api.roomAccountData(session.userId, roomId, RoomEventsConfig.ROOM_TYPE)
                }.getOrElse { raw[roomId] }
                val next = RoomEventsConfig.showEventsJson(current, show)
                TtRepository.api.setRoomAccountData(session.userId, roomId, RoomEventsConfig.ROOM_TYPE, next)
                raw[roomId] = next
                readAt[roomId] = System.currentTimeMillis()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("room-events: saving the chat's switch failed: ${e.javaClass.simpleName}")
                remember(roomId, before)
                false
            }
        }
    }

    const val POLL_MS = 30_000L
    private const val PREFS = "chagai_room_events"
    private const val K_ROOMS = "show_rooms"
}
