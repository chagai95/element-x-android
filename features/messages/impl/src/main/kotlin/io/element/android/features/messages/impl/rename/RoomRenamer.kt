/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.rename

import io.element.android.features.transcribetranslate.api.TtHook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fork (Matrix Chat): does the rename over his homeserver's client API with the session's own token
 * (the same session the transcribe/translate feature installs, [TtHook.session]). See [BridgeRenameRules].
 * Log lines: `RENAMETRACE step=…` (no names, no tokens).
 */
class RoomRenamer(
    private val base: String = TtHook.HOMESERVER_API,
    private val waitMs: Long = 20_000,
) {
    enum class Step { ASKING_BRIDGE, WAITING_BRIDGE, SAVING }

    class RenameError(message: String) : IOException(message)

    val isAvailable: Boolean get() = TtHook.isAvailable

    /** A bridged group (more than him + contact + bot): the new name may reach the other app. */
    suspend fun bridgedGroupNote(roomId: String): Boolean = runCatching {
        val me = TtHook.session?.userId ?: return false
        val j = joined(roomId) ?: return false
        j.size > 3 && BridgeRenameRules.hasBridgeBot(j, me)
    }.getOrDefault(false)

    suspend fun rename(roomId: String, newName: String, onStep: (Step) -> Unit) {
        val session = TtHook.session ?: throw RenameError("Not signed in")
        val me = session.userId
        val creators = BridgeRenameRules.creators(getOrNull("/rooms/${enc(roomId)}/state/m.room.create/?format=event"))
        var pl = BridgeRenameRules.PowerLevels.parse(getOrNull("/rooms/${enc(roomId)}/state/m.room.power_levels/"))
        if (!BridgeRenameRules.canSetName(pl, me, creators)) {
            val joined = joined(roomId).orEmpty()
            val bot = BridgeRenameRules.findBridgeBot(joined, me, pl, creators)
                ?: throw RenameError(BridgeRenameRules.ERR_NO_RIGHTS)
            onStep(Step.ASKING_BRIDGE)
            val level = BridgeRenameRules.targetLevel(bot.botLevel, BridgeRenameRules.nameLevel(pl))
            val direct = runCatching { session.getAccountData("m.direct") }.getOrNull()
            val candidates = runCatching {
                (Json.parseToJsonElement(direct ?: "{}").jsonObject[bot.botId] as? JsonArray)?.map { it.jsonPrimitive.content }
            }.getOrNull()
            val known = mutableMapOf<String, Collection<String>?>()
            for (rid in candidates.orEmpty().take(5)) known[rid] = joined(rid)
            val mgmt = BridgeRenameRules.pickManagementRoom(candidates, bot.botId, me) { known[it] }
            val body = BridgeRenameRules.setPlCommand(bot.prefix, roomId, me, level, mgmt != null)
            val msg = JsonObject(mapOf("msgtype" to JsonPrimitive("m.text"), "body" to JsonPrimitive(body)))
            request("PUT", "/rooms/${enc(mgmt ?: roomId)}/send/m.room.message/rename${System.currentTimeMillis()}", msg.toString())
            Timber.tag(TAG).i("RENAMETRACE step=asked bridge=%s via=%s level=%d", bot.prefix, if (mgmt != null) "botchat" else "portal", level)
            onStep(Step.WAITING_BRIDGE)
            val until = System.currentTimeMillis() + waitMs
            while (!BridgeRenameRules.canSetName(pl, me, creators)) {
                if (System.currentTimeMillis() > until) {
                    Timber.tag(TAG).w("RENAMETRACE step=bridge-timeout bridge=%s", bot.prefix)
                    throw RenameError(BridgeRenameRules.errBridgeRefused(bot.botId))
                }
                delay(700)
                pl = BridgeRenameRules.PowerLevels.parse(getOrNull("/rooms/${enc(roomId)}/state/m.room.power_levels/"))
            }
            Timber.tag(TAG).i("RENAMETRACE step=raised bridge=%s", bot.prefix)
        }
        onStep(Step.SAVING)
        request("PUT", "/rooms/${enc(roomId)}/state/m.room.name/", JsonObject(mapOf("name" to JsonPrimitive(newName))).toString())
        Timber.tag(TAG).i("RENAMETRACE step=done")
    }

    private suspend fun joined(roomId: String): Collection<String>? = runCatching {
        (Json.parseToJsonElement(getOrNull("/rooms/${enc(roomId)}/joined_members") ?: return null)
            .jsonObject["joined"] as? JsonObject)?.keys
    }.getOrNull()

    private suspend fun getOrNull(path: String): String? = try {
        request("GET", path, null)
    } catch (e: IOException) {
        null
    }

    private suspend fun request(method: String, path: String, body: String?): String = withContext(Dispatchers.IO) {
        val tok = TtHook.session?.accessToken() ?: throw RenameError("Not signed in")
        val conn = URL("$base/_matrix/client/v3$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer $tok")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code !in 200..299) {
                val err = runCatching { Json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
                throw RenameError(err ?: "The server said $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private companion object {
        const val TAG = "RoomRenamer"
    }
}
