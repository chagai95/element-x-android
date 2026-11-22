/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.api.ringmode

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which chats **ring like a phone call** instead of notifying, plus the one global switch for
 * bridged calls (WhatsApp, Signal, …).
 *
 * Lives in the *api* module on purpose: the room's notification settings screen (roomdetails)
 * writes it, the ringing code (callreminders/impl) reads it, and an api module is the one place
 * both may depend on. Device-local by design — whether a chat rings is a property of *this*
 * phone, like a ringtone, not of the account; it is not synced to other devices.
 *
 * Backed by one small SharedPreferences file. Reads are cheap enough for the push path, which
 * asks once per incoming message.
 */
class RoomRingModes private constructor(private val prefs: SharedPreferences) {
    private val _ringingRooms = MutableStateFlow(read())

    /** Room ids currently set to "Ring like a call". */
    val ringingRooms: StateFlow<Set<String>> = _ringingRooms.asStateFlow()

    fun isRingLikeACall(roomId: String): Boolean = roomId in _ringingRooms.value

    fun setRingLikeACall(roomId: String, ring: Boolean) {
        val next = if (ring) _ringingRooms.value + roomId else _ringingRooms.value - roomId
        prefs.edit { putStringSet(KEY_ROOMS, next) }
        _ringingRooms.value = next
    }

    /**
     * Show the call screen for "Incoming call. Use the WhatsApp app to answer." and its siblings
     * from the other bridges. On by default: the bridge's notice is only useful in the moment, and
     * a call is exactly what a full-screen ring is for.
     */
    var bridgedCallsRing: Boolean
        get() = prefs.getBoolean(KEY_BRIDGED_CALLS, true)
        set(value) = prefs.edit { putBoolean(KEY_BRIDGED_CALLS, value) }

    /** WhatsApp calls (and wa.me links) open in WhatsApp Business (default) or in the regular WhatsApp. */
    var whatsAppBusiness: Boolean
        get() = prefs.getBoolean(KEY_WHATSAPP_BUSINESS, true)
        set(value) = prefs.edit { putBoolean(KEY_WHATSAPP_BUSINESS, value) }

    private fun read(): Set<String> = prefs.getStringSet(KEY_ROOMS, null)?.toSet().orEmpty()

    companion object {
        private const val PREFS_NAME = "chagai_room_ring_modes"
        private const val KEY_ROOMS = "ring_like_a_call_rooms"
        private const val KEY_BRIDGED_CALLS = "bridged_calls_ring"
        private const val KEY_WHATSAPP_BUSINESS = "whatsapp_business"

        /** How long a "ring like a call" rings before it gives up and leaves a notification. */
        const val RING_SECONDS = 40

        @Volatile
        private var instance: RoomRingModes? = null

        fun get(context: Context): RoomRingModes =
            instance ?: synchronized(this) {
                instance ?: RoomRingModes(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
    }
}
