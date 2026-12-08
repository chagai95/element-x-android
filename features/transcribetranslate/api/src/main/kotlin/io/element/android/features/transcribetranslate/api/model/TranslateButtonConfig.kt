/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import io.element.android.features.transcribetranslate.api.detect.Detection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Fork (Matrix Chat, chagai.36): the two settings behind the "smart" Translate button, stored on
 * his Matrix account so the phone and his Cinny web app share them:
 *
 * - **Per chat** — room account data [ROOM_TYPE]: `{"inline": true}` = show the Translate button
 *   in this chat. Absent or anything else = off.
 * - **Languages he reads** — global account data [SETTINGS_TYPE]:
 *   `{"read_languages": ["en", "de", "he"]}` (ISO 639-1). Absent = [DEFAULT_READ_LANGUAGES].
 *
 * Writing keeps every other field of the document (the other app may add some later).
 */
object TranslateButtonConfig {
    const val ROOM_TYPE = "website.chagai.translate"
    const val SETTINGS_TYPE = "website.chagai.translate.settings"
    private const val KEY_INLINE = "inline"
    private const val KEY_READ = "read_languages"

    /** English, German, Hebrew — what he reads (the same default as his Cinny). */
    val DEFAULT_READ_LANGUAGES = listOf("en", "de", "he")

    fun parseRoomInline(json: String?): Boolean =
        (obj(json)[KEY_INLINE] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false

    fun roomInlineJson(previous: String?, inline: Boolean): String = write(previous) { put(KEY_INLINE, JsonPrimitive(inline)) }

    /** A missing or malformed list is the default; an empty list is his choice ("I read none"). */
    fun parseReadLanguages(json: String?): List<String> {
        val array = obj(json)[KEY_READ] as? JsonArray ?: return DEFAULT_READ_LANGUAGES
        return array.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .map { Detection.normalize(it) }
            .filter { it.isNotBlank() }
            .distinct()
    }

    fun readLanguagesJson(previous: String?, languages: List<String>): String =
        write(previous) { put(KEY_READ, JsonArray(languages.map { Detection.normalize(it) }.filter { it.isNotBlank() }.distinct().map(::JsonPrimitive))) }

    private fun obj(json: String?): JsonObject =
        if (json.isNullOrBlank()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    private fun write(previous: String?, change: MutableMap<String, JsonElement>.() -> Unit): String =
        Json.encodeToString(JsonObject.serializer(), JsonObject(obj(previous).toMutableMap().apply(change)))
}
