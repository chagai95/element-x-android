/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.roomevents

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The mautrix-whatsapp bridge marks its pure system notices with
 * `content["com.beeper.action_message"] = {"type": …}` (msgtype `m.notice`). Hidden kinds:
 *
 * - `message_history_notice` — "X sent message history to Y (85 messages), starting …"
 * - `disappearing_timer` — "Set the disappearing message timer to 1 day" / "Automatically enabled …"
 *
 * Kept: `call` ("Incoming call", missed calls) and anything without the marker. The decision never
 * looks at the text, so a person writing "sent message history" is never hidden.
 */
object BridgeSystemNotice {
    const val MARKER = "com.beeper.action_message"
    val HIDDEN_TYPES = setOf("message_history_notice", "disappearing_timer")

    fun isHiddenKind(originalJson: String?): Boolean {
        if (originalJson.isNullOrBlank()) return false
        val event = runCatching { Json.parseToJsonElement(originalJson) as? JsonObject }.getOrNull() ?: return false
        val content = event["content"] as? JsonObject ?: return false
        if ((content["msgtype"] as? JsonPrimitive)?.content != "m.notice") return false
        val marker = content[MARKER] as? JsonObject ?: return false
        val type = (marker["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
        return type in HIDDEN_TYPES
    }
}
