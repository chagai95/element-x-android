/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import io.element.android.features.cbmod.api.model.CbGroups
import io.element.android.features.cbmod.api.model.CbJson
import io.element.android.features.cbmod.api.model.CbMemberInfo
import io.element.android.features.cbmod.api.model.CbRemoveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Who to remove, and which message to delete with it (both optional but the person). */
data class CbRemoveTarget(
    val userId: String,
    val displayName: String?,
    val eventId: String?,
    val roomId: String?,
) {
    val name: String get() = displayName?.takeIf { it.isNotBlank() } ?: userId
}

/**
 * Fork (Matrix Chat): the HTTP client of the Connect Bern moderation server — the same endpoints
 * his Cinny web app calls (contract `matrix-os/docs/cbmod-contract.md`):
 *
 * - `GET  {base}/groups` — the Connect Bern groups.
 * - `GET  {base}/member?user_id=…[&room_id=…]` — who added the person / made them admin, per group.
 * - `POST {base}/remove` `{user_id, event_id|null, room_id|null, reason:"spam"}` — out of every
 *   group, the message deleted. 409 = protected (an admin, one of his own accounts …), 429 = rate limit.
 *
 * Auth = the session's own Matrix access token; the server only lets his main account in
 * (everyone else gets 401/403 and the whole feature hides itself).
 */
class CbModApi(
    private val token: suspend () -> String?,
    private val base: String = CbMod.API_BASE,
    private val homeserverBase: String = CbMod.HOMESERVER_API,
) {
    class HttpError(val code: Int, message: String, val body: String) : IOException(message) {
        val isForbidden: Boolean get() = code == 401 || code == 403
    }

    suspend fun groups(): CbGroups = CbJson.parseGroups(request("GET", "$base/groups", null, 20_000))

    suspend fun member(userId: String, roomId: String?): CbMemberInfo {
        val q = "user_id=" + enc(userId) + (roomId?.let { "&room_id=" + enc(it) } ?: "")
        return CbJson.parseMember(request("GET", "$base/member?$q", null, 20_000), userId)
    }

    /**
     * Removes the person everywhere and deletes the message. A refusal the server explains in its
     * body (his own account, a bot, an admin …) comes back as [CbRemoveResult.refused], not as an
     * exception; only "this account may not use it at all" is a [HttpError] with [HttpError.isForbidden].
     */
    suspend fun remove(target: CbRemoveTarget, reason: String = "spam"): CbRemoveResult {
        // The server takes event_id and room_id together or not at all (contract § 3).
        val withMessage = target.eventId != null && target.roomId != null
        val body = JsonObject(
            mapOf<String, JsonElement>(
                "user_id" to JsonPrimitive(target.userId),
                "event_id" to (if (withMessage) JsonPrimitive(target.eventId) else JsonNull),
                "room_id" to (if (withMessage) JsonPrimitive(target.roomId) else JsonNull),
                "reason" to JsonPrimitive(reason),
            )
        )
        return try {
            val r = CbJson.parseRemove(request("POST", "$base/remove", body.toString(), 120_000))
            if (withMessage) r else r.copy(redacted = null, redactError = null)
        } catch (e: HttpError) {
            val parsed = CbJson.obj(e.body)
            when {
                // 409 {"error":"protected","reason":"has admin rights in Matrix (…)","force_allowed":true}
                e.code == 409 -> CbRemoveResult(emptyList(), null, null, refused = CbJson.refusal(parsed) ?: e.message)
                e.code == 429 -> CbRemoveResult(emptyList(), null, null, refused = "too many removals this hour — try again later")
                parsed != null && parsed["results"] is JsonArray -> CbJson.parseRemove(e.body)
                else -> throw e
            }
        }
    }

    /**
     * One event as the homeserver stores it (`GET /rooms/{id}/event/{eventId}`) — the notification
     * only has the plain text of a message, not its own fields, so a spam alert's structured part is
     * read here. An encrypted event comes back encrypted (no alert found).
     */
    suspend fun rawEvent(roomId: String, eventId: String): String =
        request("GET", "$homeserverBase/_matrix/client/v3/rooms/${pathEnc(roomId)}/event/${pathEnc(eventId)}", null, 8_000, connectTimeoutMs = 5_000)

    private suspend fun request(method: String, url: String, body: String?, timeoutMs: Int, connectTimeoutMs: Int = 15_000): String = withContext(Dispatchers.IO) {
        val tok = token() ?: throw IOException("Not signed in")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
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
                val msg = CbJson.obj(text)?.let { o ->
                    listOf("error", "message", "detail").firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }
                }
                throw HttpError(code, msg ?: "HTTP $code", text)
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun pathEnc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
