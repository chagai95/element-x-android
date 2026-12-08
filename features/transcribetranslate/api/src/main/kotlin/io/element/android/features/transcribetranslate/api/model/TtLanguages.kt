/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Fork (chagai.22): the language lists, the same as Cinny's two `languages.ts`. */
object TtLanguages {
    data class Language(val code: String, val name: String, val flag: String)

    /** Targets his offline translation server has packs for (argos: x↔en, pivot via English). */
    val translation = listOf(
        Language("en", "English", "🇬🇧"),
        Language("de", "German", "🇩🇪"),
        Language("he", "Hebrew", "🇮🇱"),
        Language("it", "Italian", "🇮🇹"),
        Language("fr", "French", "🇫🇷"),
        Language("es", "Spanish", "🇪🇸"),
        Language("ar", "Arabic", "🇸🇦"),
    )

    /** Whisper languages for an on-the-spot transcription; "" = auto-detect. */
    val transcription = listOf(
        Language("", "Auto detect", "🌐"),
        Language("de", "German", "🇩🇪"),
        Language("en", "English", "🇬🇧"),
        Language("he", "Hebrew", "🇮🇱"),
        Language("fr", "French", "🇫🇷"),
        Language("es", "Spanish", "🇪🇸"),
        Language("it", "Italian", "🇮🇹"),
        Language("nl", "Dutch", "🇳🇱"),
        Language("pt", "Portuguese", "🇵🇹"),
        Language("ar", "Arabic", "🇸🇦"),
        Language("ru", "Russian", "🇷🇺"),
    )

    /**
     * chagai.36: the languages offered under "Languages I read" — everything the on-phone
     * language check can tell apart (`detect/LanguageDetector`).
     */
    val reading = listOf(
        Language("en", "English", "🇬🇧"),
        Language("de", "German", "🇩🇪"),
        Language("he", "Hebrew", "🇮🇱"),
        Language("fr", "French", "🇫🇷"),
        Language("it", "Italian", "🇮🇹"),
        Language("es", "Spanish", "🇪🇸"),
        Language("pt", "Portuguese", "🇵🇹"),
        Language("nl", "Dutch", "🇳🇱"),
        Language("ar", "Arabic", "🇸🇦"),
        Language("ru", "Russian", "🇷🇺"),
        Language("uk", "Ukrainian", "🇺🇦"),
        Language("tr", "Turkish", "🇹🇷"),
        Language("pl", "Polish", "🇵🇱"),
        Language("sv", "Swedish", "🇸🇪"),
        Language("da", "Danish", "🇩🇰"),
        Language("ro", "Romanian", "🇷🇴"),
        Language("el", "Greek", "🇬🇷"),
        Language("fa", "Persian", "🇮🇷"),
        Language("zh", "Chinese", "🇨🇳"),
        Language("ja", "Japanese", "🇯🇵"),
        Language("ko", "Korean", "🇰🇷"),
    )

    private val byCode = (reading + translation + transcription.drop(1)).associateBy { it.code }

    fun name(code: String?): String = code?.lowercase()?.let { byCode[it]?.name } ?: code.orEmpty().uppercase()

    fun flag(code: String?): String = code?.lowercase()?.let { byCode[it]?.flag } ?: "🌐"

    /** "🇬🇧 English". */
    fun label(code: String?): String = "${flag(code)} ${name(code)}"
}

/**
 * Fork (chagai.22): the key material of an end-to-end encrypted voice note, which the transcription
 * server needs when it has to transcribe on the spot (Synapse only holds the ciphertext). Element X
 * carries it as the media source's JSON (`EncryptedFile`: `{url, key:{k,…}, iv, hashes, v}`); a
 * plaintext note has none. Only the fields the server reads are kept — Cinny sends the same.
 */
object EncryptedFileJson {
    fun toRequestFile(mediaJson: String?): JsonObject? {
        if (mediaJson.isNullOrBlank()) return null
        val obj = parseObject(mediaJson)
        val url = obj.string("url") ?: return null
        val k = (obj["key"] as? JsonObject)?.string("k") ?: return null
        val iv = obj.string("iv") ?: return null
        val sha = (obj["hashes"] as? JsonObject)?.string("sha256")
        return JsonObject(
            buildMap<String, JsonElement> {
                put("url", JsonPrimitive(url))
                put("key", JsonObject(mapOf("k" to JsonPrimitive(k))))
                put("iv", JsonPrimitive(iv))
                sha?.let { put("hashes", JsonObject(mapOf("sha256" to JsonPrimitive(it)))) }
            }
        )
    }
}
