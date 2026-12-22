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
    private val _neverRingCallRooms = MutableStateFlow(prefs.getStringSet(KEY_NEVER_RING_CALL_ROOMS, null)?.toSet().orEmpty())

    /** Room ids currently set to "Ring like a call". */
    val ringingRooms: StateFlow<Set<String>> = _ringingRooms.asStateFlow()

    fun isRingLikeACall(roomId: String): Boolean = roomId in _ringingRooms.value

    fun setRingLikeACall(roomId: String, ring: Boolean) {
        val next = if (ring) _ringingRooms.value + roomId else _ringingRooms.value - roomId
        prefs.edit { putStringSet(KEY_ROOMS, next) }
        _ringingRooms.value = next
    }

    /**
     * Rooms set to **"Never ring for calls here"** (chagai.52): a bridge's "Incoming call" notice
     * in such a chat never brings up the call screen — it stays an ordinary notification. Only
     * call notices; ordinary messages are untouched (and "Ring like a call" still rings for them).
     */
    val neverRingCallRooms: StateFlow<Set<String>> = _neverRingCallRooms.asStateFlow()

    fun setNeverRingForCalls(roomId: String, never: Boolean) {
        val next = if (never) _neverRingCallRooms.value + roomId else _neverRingCallRooms.value - roomId
        prefs.edit { putStringSet(KEY_NEVER_RING_CALL_ROOMS, next) }
        _neverRingCallRooms.value = next
    }

    /**
     * Calls in a chat **muted** (or set to "Mentions and keywords only") on this account do not
     * ring (chagai.52). On by default. Muted: no notification either, as for any message there;
     * mentions only: an ordinary notification.
     */
    var mutedChatsDontRing: Boolean
        get() = prefs.getBoolean(KEY_MUTED_CHATS_DONT_RING, true)
        set(value) = prefs.edit { putBoolean(KEY_MUTED_CHATS_DONT_RING, value) }

    /**
     * A bridged call shows the call screen but **only vibrates**, no ringtone (chagai.52). Off
     * (= ring) by default.
     */
    var callsVibrateOnly: Boolean
        get() = prefs.getBoolean(KEY_CALLS_VIBRATE_ONLY, false)
        set(value) = prefs.edit { putBoolean(KEY_CALLS_VIBRATE_ONLY, value) }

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

    /**
     * What a ringing chat looked like the last time one of its messages was resolved: its name,
     * and whether it is the website's callbot chat. Used by the **early ring**, which starts the
     * call screen from the push alone (room id + event id, no text) before the message is fetched,
     * so the screen can say who it is instead of "Incoming call…" from the first second.
     */
    data class RoomLabel(val name: String?, val isWebsite: Boolean)

    fun labelOf(roomId: String): RoomLabel? {
        if (!prefs.contains(KEY_LABEL_PREFIX + roomId) && !prefs.contains(KEY_WEBSITE_PREFIX + roomId)) return null
        return RoomLabel(prefs.getString(KEY_LABEL_PREFIX + roomId, null), prefs.getBoolean(KEY_WEBSITE_PREFIX + roomId, false))
    }

    fun rememberLabel(roomId: String, label: RoomLabel) {
        if (labelOf(roomId) == label) return
        prefs.edit {
            if (label.name == null) remove(KEY_LABEL_PREFIX + roomId) else putString(KEY_LABEL_PREFIX + roomId, label.name)
            putBoolean(KEY_WEBSITE_PREFIX + roomId, label.isWebsite)
        }
    }

    /**
     * Start ringing for a chat set to "Ring like a call" the moment its push arrives, before the
     * message is fetched (seconds sooner; the screen fills in when the fetch lands). On by default.
     */
    var earlyRing: Boolean
        get() = prefs.getBoolean(KEY_EARLY_RING, true)
        set(value) = prefs.edit { putBoolean(KEY_EARLY_RING, value) }

    private fun read(): Set<String> = prefs.getStringSet(KEY_ROOMS, null)?.toSet().orEmpty()

    companion object {
        private const val PREFS_NAME = "chagai_room_ring_modes"
        private const val KEY_ROOMS = "ring_like_a_call_rooms"
        private const val KEY_BRIDGED_CALLS = "bridged_calls_ring"
        private const val KEY_WHATSAPP_BUSINESS = "whatsapp_business"
        private const val KEY_EARLY_RING = "early_ring"
        private const val KEY_NEVER_RING_CALL_ROOMS = "never_ring_call_rooms"
        private const val KEY_MUTED_CHATS_DONT_RING = "muted_chats_dont_ring"
        private const val KEY_CALLS_VIBRATE_ONLY = "calls_vibrate_only"
        private const val KEY_LABEL_PREFIX = "label:"
        private const val KEY_WEBSITE_PREFIX = "website:"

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
