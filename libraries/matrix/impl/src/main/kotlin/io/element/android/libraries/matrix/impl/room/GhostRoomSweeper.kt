/*
 * Copyright (c) 2026 chagai95 (Matrix Chat fork of Element X).
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.room

import io.element.android.libraries.core.extensions.runCatchingExceptions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.Membership
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * Removes "ghost" rooms: rooms the local store still thinks we have joined, but which the
 * homeserver says we are no longer in.
 *
 * How they happen: a room we were removed from (e.g. a bridge deleting a portal, which kicks us)
 * while the app was not syncing, on a homeserver that forgets rooms on leave
 * (`forget_rooms_on_leave`, advertised as `m.forget_forced_upon_leave`). Simplified sliding sync
 * never returns forgotten rooms, and a fresh connection has no `pos` to report the leave as
 * "newly left", so the client is never told. The room then stays in the room list forever,
 * frozen with whatever unread state it had, and can't be cleared by reading it.
 *
 * The fix asks the server for `/joined_rooms` once per session start and, for each locally
 * joined room missing from it, confirms we really can't see the room any more, then calls the
 * SDK's `leave()`. The server answers `M_FORBIDDEN` (we are not in the room — no event is
 * created), which the SDK treats as "already left" and marks the room left locally, so it drops
 * out of the room list and unread counts. Nothing is sent to anyone.
 */
internal class GhostRoomSweeper(
    private val innerClient: Client,
    private val dispatcher: CoroutineDispatcher,
) {
    /** Returns the ids of the rooms that were cleared locally. */
    suspend fun sweep(): List<String> = withContext(dispatcher) {
        // Snapshot local state BEFORE asking the server: any room joined before the request is
        // guaranteed to be in the server's answer, so a fresh join can never look like a ghost.
        val localJoined = innerClient.rooms().mapNotNull { room ->
            room.use { if (it.membership() == Membership.JOINED) it.id() else null }
        }
        if (localJoined.isEmpty()) return@withContext emptyList()

        val session = innerClient.session()
        val base = session.homeserverUrl.trimEnd('/')
        val token = session.accessToken

        val serverJoined = runCatchingExceptions {
            val (code, body) = get("$base/_matrix/client/v3/joined_rooms", token)
            check(code == 200) { "joined_rooms returned HTTP $code" }
            val array = JSONObject(body).getJSONArray("joined_rooms")
            (0 until array.length()).map { array.getString(it) }.toSet()
        }.onFailure { Timber.w(it, "GhostRoomSweeper: could not fetch joined rooms") }
            .getOrNull() ?: return@withContext emptyList()
        // An empty answer while we have joined rooms locally is far more likely a server
        // hiccup than us having left everything: do nothing.
        if (serverJoined.isEmpty()) return@withContext emptyList()

        val userEnc = enc(session.userId)
        val candidates = localJoined.filterNot { it in serverJoined }.take(MAX_ROOMS_PER_RUN)
        candidates.mapNotNull { roomId ->
            runCatchingExceptions {
                // Second opinion per room: our own member event. A joined room answers 200 with
                // "join" (skip — e.g. a join that raced the list); a room we are no longer in
                // answers 403/404, or 200 with leave/ban for one we left but did not forget.
                val (code, body) = get("$base/_matrix/client/v3/rooms/${enc(roomId)}/state/m.room.member/$userEnc", token)
                val serverMembership = if (code == 200) JSONObject(body).optString("membership") else null
                val gone = code == 403 || code == 404 || serverMembership == "leave" || serverMembership == "ban"
                if (!gone) return@runCatchingExceptions null
                val room = innerClient.getRoom(roomId) ?: return@runCatchingExceptions null
                room.use {
                    // Still joined locally? (sync may have fixed it meanwhile.)
                    if (it.membership() != Membership.JOINED) return@runCatchingExceptions null
                    it.leave()
                }
                Timber.i("GhostRoomSweeper: $roomId is not joined on the server (HTTP $code), removed it locally")
                roomId
            }.onFailure { Timber.w(it, "GhostRoomSweeper: failed for $roomId") }.getOrNull()
        }
    }

    private fun get(url: String, token: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Authorization", "Bearer $token")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            code to (stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private companion object {
        const val TIMEOUT_MS = 30_000
        const val MAX_ROOMS_PER_RUN = 100
    }
}
