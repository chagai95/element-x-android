/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Fork (Matrix Chat, chagai.22): the two answers his server gives — a voice-message transcript
 * (`matrix-os/web/app_transcribe_api.py`) and a translation (`app_translate_api.py`). The JSON
 * shapes are exactly the ones his Cinny client reads (`transcribeApi.ts`, `translateApi.ts`).
 */

/** Where a transcript came from (the server's lookup order). */
enum class TranscriptSource(val wire: String) {
    /** The server's automatic transcription (the resident daemon). */
    Daemon("daemon"),

    /** Transcribed earlier on request, by an app. */
    App("app"),

    /** Transcribed just now, for this request. */
    Live("live");

    companion object {
        fun from(s: String?): TranscriptSource? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * done = final text · improving = a draft, a better one is being made (poll) · pending = the
 * automatic transcription has started, nothing stored yet · none = nothing stored ·
 * skipped = the automatic transcription will never do this note (excluded chat).
 */
enum class TranscriptStatus(val wire: String) {
    Done("done"),
    Improving("improving"),
    Pending("pending"),
    None("none"),
    Skipped("skipped");

    companion object {
        fun from(s: String?): TranscriptStatus? = entries.firstOrNull { it.wire == s }
    }
}

data class Transcript(
    val text: String,
    val status: TranscriptStatus,
    val detectedLanguage: String? = null,
    val source: TranscriptSource? = null,
    /** Whisper model of the text, e.g. "large-v3". */
    val model: String? = null,
    /** True when the text went through the server's clean-up pass. */
    val polished: Boolean = false,
    /** When the transcript was made (epoch ms). */
    val ts: Long? = null,
) {
    val hasText: Boolean get() = text.isNotBlank()

    fun toJson(): String = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            buildMap {
                put("text", JsonPrimitive(text))
                put("status", JsonPrimitive(status.wire))
                detectedLanguage?.let { put("detected_language", JsonPrimitive(it)) }
                source?.let { put("source", JsonPrimitive(it.wire)) }
                model?.let { put("model", JsonPrimitive(it)) }
                put("polished", JsonPrimitive(polished))
                ts?.let { put("ts", JsonPrimitive(it)) }
            }
        )
    )

    companion object {
        /**
         * Shape-check a server payload. Unknown or malformed fields are dropped; an older server that
         * only sends {text, detected_language} reads as a finished transcript (same rule as Cinny).
         */
        fun parse(json: String): Transcript = fromObject(parseObject(json))

        fun fromObject(obj: JsonObject): Transcript {
            val text = obj.string("text") ?: ""
            val status = TranscriptStatus.from(obj.string("status")) ?: if (text.isNotEmpty()) TranscriptStatus.Done else TranscriptStatus.None
            return Transcript(
                text = text,
                status = status,
                detectedLanguage = obj.string("detected_language")?.takeIf { it.isNotEmpty() },
                source = TranscriptSource.from(obj.string("source")),
                model = obj.string("model")?.takeIf { it.isNotEmpty() },
                polished = (obj["polished"] as? JsonPrimitive)?.booleanOrNull == true,
                ts = (obj["ts"] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() },
            )
        }
    }
}

data class TranslationResult(
    /** False when nothing was translated (same language, no language pack…): see [reason]. */
    val ok: Boolean,
    val translated: String,
    val detectedSource: String,
    val target: String,
    val reason: String,
    val engine: String,
) {
    val isSameLanguage: Boolean get() = !ok && reason == "same-language"

    fun toJson(): String = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "ok" to JsonPrimitive(ok),
                "translated" to JsonPrimitive(translated),
                "detected_source" to JsonPrimitive(detectedSource),
                "target" to JsonPrimitive(target),
                "reason" to JsonPrimitive(reason),
                "engine" to JsonPrimitive(engine),
            )
        )
    )

    companion object {
        /** [original] is what the server echoes back when it could not translate. */
        fun parse(json: String, original: String, requestedTarget: String): TranslationResult {
            val obj = parseObject(json)
            return TranslationResult(
                ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull == true,
                translated = obj.string("translated") ?: original,
                detectedSource = obj.string("detected_source") ?: "",
                target = obj.string("target") ?: requestedTarget,
                reason = obj.string("reason") ?: "",
                engine = obj.string("engine") ?: "",
            )
        }
    }
}

internal fun parseObject(json: String): JsonObject =
    runCatching { Json.parseToJsonElement(json).jsonObject }.getOrElse { JsonObject(emptyMap()) }

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject
