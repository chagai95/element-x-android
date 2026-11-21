/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Fork (Matrix Chat): recognises Synapse's **badge push**.
 *
 * When a room is read on another device (Cinny, Element, the WhatsApp phone through the bridge),
 * Synapse sends every HTTP pusher a push with only the new unread *count* and no event:
 * `{"notification":{"id":"","counts":{"unread":0},…}}`. Upstream Element X cannot parse that into a
 * `PushData` (no event id, no room id) and drops it as "invalid", so a notification for a chat
 * already read elsewhere stays in the shade until the app is next opened. This reads the count so
 * the push handler can clear what is now read. Upstream's own fix (dismiss read rooms on sync,
 * cherry-picked from v26.10.0) only runs while the app is open.
 */
object CountOnlyPush {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The unread count of a count-only push, or null when [data] is anything else. */
    fun unreadCount(data: String): Int? = runCatching {
        val root = json.parseToJsonElement(data).jsonObject
        // UnifiedPush gateways forward Synapse's body as is; FCM data messages are flat.
        val notification = (root["notification"] as? JsonObject) ?: root
        val eventId = (notification["event_id"])?.jsonPrimitive?.content
        if (!eventId.isNullOrEmpty()) return null
        val counts = notification["counts"] as? JsonObject
        (counts?.get("unread") ?: notification["unread"])?.jsonPrimitive?.intOrNull
    }.getOrNull()

    /** UnifiedPush reports itself as "UnifiedPush - <instance>", and the instance is the client secret. */
    fun clientSecretFrom(providerInfo: String): String? =
        providerInfo.substringAfter(" - ", missingDelimiterValue = "").trim().ifEmpty { null }
}
