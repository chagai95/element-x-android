/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api

import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranslationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fork (chagai.22): the HTTP client for his two on-box services — the same endpoints his Cinny web
 * client calls, behind his own Traefik on mx.chagai.website:
 *
 * - `POST {TRANSCRIBE}/transcribe` {room_id, event_id, mxc, file?, language?} — lookup first (the
 *   server's automatic transcript comes back in milliseconds), local Whisper only when nothing is
 *   stored yet. `GET {TRANSCRIBE}/transcript?event_id&room_id` — lookup only, never transcribes.
 * - `POST {TRANSLATE}/translate` {text, target_lang, source_lang} — offline argos ("Libre") on his
 *   server; nothing goes to a cloud translator.
 *
 * Auth is the session's own Matrix access token (the server checks it with Synapse, and for a
 * transcript also that this account can see the event) — no shared secret ships in the app.
 * Message text and transcripts are never logged.
 */
class TtApi(
    private val token: suspend () -> String?,
    private val transcribeBase: String = TtHook.TRANSCRIBE_API,
    private val translateBase: String = TtHook.TRANSLATE_API,
) {
    class HttpError(val code: Int, message: String) : IOException(message)

    suspend fun transcribe(roomId: String, eventId: String, mxc: String?, file: JsonObject?, language: String?): Transcript {
        val body = JsonObject(
            buildMap<String, JsonElement> {
                put("room_id", JsonPrimitive(roomId))
                put("event_id", JsonPrimitive(eventId))
                if (!mxc.isNullOrBlank()) put("mxc", JsonPrimitive(mxc))
                if (file != null) put("file", file)
                if (!language.isNullOrBlank()) put("language", JsonPrimitive(language))
            }
        )
        return Transcript.parse(request("POST", "$transcribeBase/transcribe", body.toString(), timeoutMs = 240_000))
    }

    /** Lookup only. */
    suspend fun storedTranscript(roomId: String, eventId: String): Transcript {
        val q = "event_id=" + URLEncoder.encode(eventId, "UTF-8") + "&room_id=" + URLEncoder.encode(roomId, "UTF-8")
        return Transcript.parse(request("GET", "$transcribeBase/transcript?$q", null, timeoutMs = 20_000))
    }

    /**
     * chagai.33 (chat list): the newest message events of a chat, newest first, from the homeserver
     * itself (`GET /rooms/{id}/messages?dir=b`). Only ids, senders, times and the message type are
     * read — the room list knows its latest message's sender and time but not its event id.
     */
    suspend fun recentMessageEvents(roomId: String, limit: Int, homeserverBase: String = TtHook.HOMESERVER_API): List<ChatListTranscriptRules.ServerEvent> {
        val filter = URLEncoder.encode("{\"types\":[\"m.room.message\",\"m.room.encrypted\"]}", "UTF-8")
        val url = "$homeserverBase/_matrix/client/v3/rooms/" + URLEncoder.encode(roomId, "UTF-8").replace("+", "%20") +
            "/messages?dir=b&limit=$limit&filter=$filter"
        return parseRecentEvents(request("GET", url, null, timeoutMs = 20_000))
    }

    /**
     * Fork (Boggle in the chat): a chat's newest events of the given types (wildcards like
     * "website.chagai.boggle.*" allowed), newest first, as the raw `/messages` answer. The SDK's
     * timeline leaves custom event types out, so the Boggle rows are read from the homeserver.
     */
    suspend fun roomEventsOfTypes(roomId: String, types: List<String>, limit: Int, homeserverBase: String = TtHook.HOMESERVER_API): String {
        val typesJson = types.joinToString(",", "[", "]") { "\"" + it + "\"" }
        val filter = URLEncoder.encode("{\"types\":$typesJson}", "UTF-8")
        val url = "$homeserverBase/_matrix/client/v3/rooms/" + URLEncoder.encode(roomId, "UTF-8").replace("+", "%20") +
            "/messages?dir=b&limit=$limit&filter=$filter"
        return request("GET", url, null, timeoutMs = 20_000)
    }

    /**
     * chagai.36: one chat's own account data on his homeserver (`GET /user/{id}/rooms/{room}/account_data/{type}`)
     * — the SDK only hands out the global kind. Null when the chat has none of this type.
     */
    suspend fun roomAccountData(userId: String, roomId: String, type: String, homeserverBase: String = TtHook.HOMESERVER_API): String? =
        try {
            request("GET", roomAccountDataUrl(homeserverBase, userId, roomId, type), null, timeoutMs = 20_000)
        } catch (e: HttpError) {
            if (e.code == 404) null else throw e
        }

    suspend fun setRoomAccountData(userId: String, roomId: String, type: String, json: String, homeserverBase: String = TtHook.HOMESERVER_API) {
        request("PUT", roomAccountDataUrl(homeserverBase, userId, roomId, type), json, timeoutMs = 20_000)
    }

    suspend fun translate(text: String, targetLang: String, sourceLang: String = "auto"): TranslationResult {
        val body = JsonObject(
            mapOf(
                "text" to JsonPrimitive(text),
                "target_lang" to JsonPrimitive(targetLang),
                "source_lang" to JsonPrimitive(sourceLang),
            )
        )
        return TranslationResult.parse(request("POST", "$translateBase/translate", body.toString(), timeoutMs = 60_000), text, targetLang)
    }

    /** For Settings → "Check the connection": true when both services answer and accept this login. */
    suspend fun check(): Pair<Boolean, Boolean> {
        val translateOk = runCatching { translate("Hallo", "en").translated.isNotEmpty() }.getOrDefault(false)
        val transcribeOk = runCatching {
            // A made-up event: an accepted login gets 403/404-free "none" or a 403 for the event;
            // a refused login gets 401. Only 401 means "not working".
            storedTranscript("!check:chagai.website", "\$check")
            true
        }.getOrElse { (it as? HttpError)?.code?.let { code -> code != 401 && code < 500 } ?: false }
        return translateOk to transcribeOk
    }

    companion object {
        fun roomAccountDataUrl(homeserverBase: String, userId: String, roomId: String, type: String): String {
            fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
            return "$homeserverBase/_matrix/client/v3/user/${enc(userId)}/rooms/${enc(roomId)}/account_data/${enc(type)}"
        }

        /** The `chunk` of a `/messages` answer; anything malformed is skipped. */
        fun parseRecentEvents(json: String): List<ChatListTranscriptRules.ServerEvent> {
            val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return emptyList()
            val chunk = root["chunk"] as? JsonArray ?: return emptyList()
            return chunk.mapNotNull { element ->
                val event = element as? JsonObject ?: return@mapNotNull null
                fun text(obj: JsonObject, key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ChatListTranscriptRules.ServerEvent(
                    eventId = text(event, "event_id") ?: return@mapNotNull null,
                    sender = text(event, "sender") ?: return@mapNotNull null,
                    timestamp = (event["origin_server_ts"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null,
                    msgType = (event["content"] as? JsonObject)?.let { text(it, "msgtype") },
                )
            }
        }
    }

    private suspend fun request(method: String, url: String, body: String?, timeoutMs: Int): String = withContext(Dispatchers.IO) {
        val tok = token() ?: throw IOException("Not signed in")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Authorization", "Bearer $tok")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { (Json.parseToJsonElement(text) as? JsonObject)?.get("error")?.let { (it as? JsonPrimitive)?.content } }.getOrNull()
                throw HttpError(code, msg ?: "HTTP $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
