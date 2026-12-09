/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.roomevents

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Fork (Matrix Chat, "hide room events"): the per-chat switch "Show room events in this chat",
 * shared with his Cinny.
 *
 * Room account data [ROOM_TYPE] = `{"show_events": true}` → this chat shows joins/leaves, name and
 * picture changes, the bridge's "sent message history" notices, … as before. Absent, malformed or
 * anything but a JSON `true` → hidden (the default). Writing keeps every other field.
 */
object RoomEventsConfig {
    const val ROOM_TYPE = "website.chagai.timeline"
    private const val KEY_SHOW = "show_events"

    fun parseShowEvents(json: String?): Boolean =
        (obj(json)[KEY_SHOW] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false

    fun showEventsJson(previous: String?, show: Boolean): String =
        Json.encodeToString(
            JsonObject.serializer(),
            JsonObject(obj(previous).toMutableMap<String, JsonElement>().apply { put(KEY_SHOW, JsonPrimitive(show)) }),
        )

    private fun obj(json: String?): JsonObject =
        if (json.isNullOrBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        }
}
