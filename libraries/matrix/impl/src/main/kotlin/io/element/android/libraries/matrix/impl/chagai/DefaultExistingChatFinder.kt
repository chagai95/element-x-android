/*
 * Fork (Matrix Chat): find the one-to-one chat that ALREADY exists with a person.
 * See docs/chagai/OPEN-CHAT.md.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 */

package io.element.android.libraries.matrix.impl.chagai

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.chagai.ExistingChat
import io.element.android.libraries.matrix.api.chagai.ExistingChatFinder
import io.element.android.libraries.matrix.api.chagai.ExistingChatLogic
import io.element.android.libraries.matrix.api.chagai.ExistingChatSearch
import io.element.android.libraries.matrix.api.chagai.ExistingChatSource
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Read-only: a handful of GET requests to the account's own homeserver with the session's own
 * token (shared rooms, room summary, room state) plus the local direct-chat list. Never creates,
 * joins or changes anything. Results are remembered for a short while so reopening the member
 * sheet is instant.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultExistingChatFinder(
    private val matrixClient: MatrixClient,
    private val sessionStore: SessionStore,
) : ExistingChatFinder {
    private class Remembered(val result: ExistingChat, val at: Long)

    private val remembered = ConcurrentHashMap<String, Remembered>()

    override suspend fun find(userId: UserId): ExistingChat {
        val now = System.currentTimeMillis()
        remembered[userId.value]?.let { known ->
            val maxAge = if (known.result is ExistingChat.Found) FOUND_TTL_MS else NONE_TTL_MS
            if (now - known.at < maxAge) return known.result
        }
        val result = try {
            ExistingChatSearch(Source()).find(me = matrixClient.sessionId.value, target = userId.value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Looking for an existing chat failed")
            ExistingChat.Unknown
        }
        Timber.tag(TAG).d("Existing chat lookup: %s", result::class.simpleName)
        if (result !is ExistingChat.Unknown) remembered[userId.value] = Remembered(result, now)
        return result
    }

    private inner class Source : ExistingChatSource {
        private var summariesLeft = MAX_SUMMARY_REQUESTS

        override suspend fun sharedRooms(target: String): List<String>? {
            val rooms = ArrayList<String>()
            var from: String? = null
            // The server pages the list; stop as soon as there are more than a real contact can have.
            repeat(MAX_SHARED_PAGES) {
                val page = get("v1/mutual_rooms?user_id=" + enc(target) + from?.let { "&from=" + enc(it) }.orEmpty())
                    ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                    ?: return if (rooms.isEmpty()) null else rooms
                (page["joined"] as? JsonArray)?.forEach { room -> (room as? JsonPrimitive)?.content?.let(rooms::add) }
                from = (page["next_batch"] as? JsonPrimitive)?.content
                if (from == null || rooms.size > ExistingChatLogic.MAX_SHARED_ROOMS) return rooms
            }
            return rooms
        }

        override suspend fun joinedCount(roomId: String): Long? {
            runCatching { matrixClient.getRoomInfo(RoomId(roomId)).getOrNull() }.getOrNull()?.let { return it.joinedMembersCount }
            // A room this phone has not synced yet: ask the server, a few times at most.
            if (summariesLeft <= 0) return null
            summariesLeft--
            val summary = get("v1/room_summary/" + enc(roomId))
                ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            return (summary?.get("num_joined_members") as? JsonPrimitive)?.content?.toLongOrNull()
        }

        override suspend fun roomState(roomId: String): String? = get("v3/rooms/" + enc(roomId) + "/state")

        override suspend fun directChats(): String? = matrixClient.getAccountData("m.direct").getOrNull()
    }

    /** GET on the session's own homeserver; null on anything but a 2xx answer. */
    private suspend fun get(path: String): String? = withContext(Dispatchers.IO) {
        val session = sessionStore.getSession(matrixClient.sessionId.value) ?: return@withContext null
        val base = session.homeserverUrl.trimEnd('/')
        if (!base.startsWith("https://")) return@withContext null
        val connection = URL("$base/_matrix/client/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Authorization", "Bearer " + session.accessToken)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) {
                Timber.tag(TAG).d("GET %s → %d", path.substringBefore('?').substringBefore("%"), code)
                return@withContext null
            }
            connection.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    // A room with that much state is no private chat: stop reading.
                    if (out.size() > MAX_ANSWER_BYTES) return@withContext null
                }
                out.toString("UTF-8")
            }
        } catch (e: java.io.IOException) {
            Timber.tag(TAG).d("GET failed: %s", e.javaClass.simpleName)
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private companion object {
        const val TAG = "OpenChat"
        const val FOUND_TTL_MS = 5 * 60_000L
        const val NONE_TTL_MS = 30_000L
        const val TIMEOUT_MS = 12_000
        const val MAX_SHARED_PAGES = 4
        const val MAX_SUMMARY_REQUESTS = 25
        const val MAX_ANSWER_BYTES = 1_500_000
    }
}
