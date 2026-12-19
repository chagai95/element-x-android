/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.calllink

import android.content.Context
import android.content.SharedPreferences
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules.CallLink
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, "room call link"): each chat's **Call link** — read, cached, saved. Where it
 * is stored and which one wins: [CallLinkRules].
 *
 * The last known link of every chat is also kept on the phone, so a call that rings while the
 * server is slow or unreachable still opens the right link. At ring time the server is asked once
 * more with a short timeout ([linkFor]).
 *
 * Only for his own homeserver's accounts (like every other fork feature that talks to the server
 * directly): another server never sees his token. Log lines `CALLLINK step=…` (no links, no ids).
 */
object CallLinkRepository {
    /** The server calls, replaceable in tests. */
    interface Http {
        /** GET → body, or null for 404 (not set). */
        suspend fun get(path: String): String?

        /** PUT; throws [HttpError] on anything but 2xx. */
        suspend fun put(path: String, body: String)
    }

    class HttpError(val code: Int, val errcode: String?, message: String) : IOException(message)

    sealed interface SaveResult {
        /** Saved as room state: everyone in the chat, all his devices. */
        data object SavedForChat : SaveResult

        /** He may not change the chat's settings: saved on his account only (all his devices). */
        data object SavedForMe : SaveResult

        data object Cleared : SaveResult

        /** The chat's shared link was set by someone else and he may not remove it. */
        data object CannotClearShared : SaveResult

        data object Invalid : SaveResult

        data class Failed(val reason: String) : SaveResult
    }

    @Volatile var http: Http = DefaultHttp

    /** Who is signed in on his server, or null (then the feature is hidden). Replaceable in tests. */
    @Volatile var userIdProvider: () -> String? = { TtHook.session?.userId?.takeIf { TtHook.isAvailable } }

    private val _links = MutableStateFlow<Map<String, CallLink>>(emptyMap())

    /** roomId → the link this phone uses. A chat that is not in the map has none. */
    val links: StateFlow<Map<String, CallLink>> = _links.asStateFlow()

    private val _askToSet = MutableStateFlow<String?>(null)

    /**
     * A room whose chat screen should open the "Call link" dialog at once — set when he answered a
     * classic call in a chat that has no link (the shortcut to set one).
     */
    val askToSet: StateFlow<String?> = _askToSet.asStateFlow()

    fun requestAskToSet(roomId: String) {
        _askToSet.value = roomId
    }

    fun clearAskToSet() {
        _askToSet.value = null
    }

    private val readAt = ConcurrentHashMap<String, Long>()
    private val accountDataRaw = ConcurrentHashMap<String, String>()
    private val stateRaw = ConcurrentHashMap<String, String>()

    /** chagai.50: roomId → the link the other person's newest call invite carried ([Source.THEIRS]). */
    private val theirsUrl = ConcurrentHashMap<String, String>()

    @Volatile private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        runCatching {
            val restored = p.all.mapNotNull { (roomId, v) -> decode(v as? String)?.let { roomId to it } }.toMap()
            restored.forEach { (roomId, link) -> if (link.source == Source.THEIRS) theirsUrl.putIfAbsent(roomId, link.url) }
            if (restored.isNotEmpty()) _links.update { known -> restored + known }
        }
    }

    val isAvailable: Boolean get() = userIdProvider() != null

    /** The link last seen for this chat, without asking the server. */
    fun cached(roomId: String): CallLink? = _links.value[roomId]

    /** Asks the server (both places) when what we know is older than [maxAgeMs]. Returns the link. */
    suspend fun refresh(roomId: String, maxAgeMs: Long = POLL_MS): CallLink? {
        val me = userIdProvider() ?: return cached(roomId)
        if (System.currentTimeMillis() - (readAt[roomId] ?: 0L) < maxAgeMs) return cached(roomId)
        readAt[roomId] = System.currentTimeMillis()
        return try {
            val state = http.get(statePath(roomId))
            val mine = http.get(accountDataPath(me, roomId))
            if (state != null) stateRaw[roomId] = state else stateRaw.remove(roomId)
            if (mine != null) accountDataRaw[roomId] = mine else accountDataRaw.remove(roomId)
            // chagai.50: no link of our own → the one the other person's calls carry (else a call from this phone
            // would be a plain Element Call that the other phone answers into the link — the caller never follows).
            if (CallLinkRules.effective(state, mine) == null) readTheirs(me, roomId)
            val link = CallLinkRules.effective(state, mine, theirsUrl[roomId])
            remember(roomId, link)
            Timber.tag(TAG).d("CALLLINK step=read set=%s source=%s", link != null, link?.source)
            link
        } catch (e: CancellationException) {
            readAt.remove(roomId)
            throw e
        } catch (e: Exception) {
            readAt.remove(roomId)
            Timber.tag(TAG).w("CALLLINK step=read-failed err=%s", e.javaClass.simpleName)
            cached(roomId)
        }
    }

    /**
     * The other person's newest call invite in this chat → [theirsUrl]. A failed read keeps what was known
     * (also the copy restored from the phone), so a flaky network never drops a learned link.
     */
    private suspend fun readTheirs(me: String, roomId: String) {
        try {
            val url = LinkCall.latestLinkFromOthers(http.get(LinkCall.invitesFromOthersPath(roomId, me)), me)
            if (url != null) theirsUrl[roomId] = url
            Timber.tag(TAG).d("CALLLINK step=read-theirs found=%s", url != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w("CALLLINK step=read-theirs-failed err=%s", e.javaClass.simpleName)
        }
    }

    /**
     * chagai.50: a call invite from the other person carried [url] (seen when it rang here). Remembered as this
     * chat's link when the chat has none of its own, so calls from this phone go to the same meeting.
     */
    fun learnFromInvite(roomId: String, url: String?) {
        val u = CallLinkRules.normalize(url) ?: return
        theirsUrl[roomId] = u
        val current = cached(roomId)
        if (current == null || current.source == Source.THEIRS) {
            if (current?.url != u) Timber.tag(TAG).i("CALLLINK step=learned-from-invite")
            remember(roomId, CallLink(u, Source.THEIRS))
        }
    }

    /** For a ringing call: a fresh read when the server answers within [timeoutMs], else the cache. */
    suspend fun linkFor(roomId: String, timeoutMs: Long = 2_500): CallLink? =
        withTimeoutOrNull(timeoutMs) { refresh(roomId, maxAgeMs = 0) } ?: cached(roomId)

    /**
     * Saves what he typed (blank = remove). Room state first; when the server refuses it for lack of
     * rights (403), his room account data instead.
     */
    suspend fun set(roomId: String, input: String?): SaveResult {
        val me = userIdProvider() ?: return SaveResult.Failed("Not signed in to chagai.website")
        val clear = input.isNullOrBlank()
        val url = if (clear) null else CallLinkRules.normalize(input) ?: return SaveResult.Invalid
        return try {
            if (clear) clearLink(me, roomId) else saveLink(me, roomId, url!!)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w("CALLLINK step=save-failed err=%s", e.javaClass.simpleName)
            SaveResult.Failed((e as? HttpError)?.message ?: "The server could not be reached")
        }
    }

    private suspend fun saveLink(me: String, roomId: String, url: String): SaveResult {
        val body = CallLinkRules.contentJson(url)
        val savedForChat = try {
            http.put(statePath(roomId), body)
            true
        } catch (e: HttpError) {
            if (e.code != 403) throw e
            false
        }
        if (savedForChat) {
            stateRaw[roomId] = body
            // An older private link would otherwise keep winning over the one just shared.
            if (CallLinkRules.parseUrl(accountDataRaw[roomId]) != null) {
                runCatching { http.put(accountDataPath(me, roomId), CallLinkRules.contentJson(null)) }
                    .onSuccess { accountDataRaw.remove(roomId) }
            }
        } else {
            http.put(accountDataPath(me, roomId), body)
            accountDataRaw[roomId] = body
        }
        val link = CallLinkRules.effective(stateRaw[roomId], accountDataRaw[roomId], theirsUrl[roomId])
        remember(roomId, link)
        readAt[roomId] = System.currentTimeMillis()
        Timber.tag(TAG).i("CALLLINK step=saved where=%s", if (savedForChat) "room-state" else "account-data")
        return if (savedForChat) SaveResult.SavedForChat else SaveResult.SavedForMe
    }

    private suspend fun clearLink(me: String, roomId: String): SaveResult {
        // Read first, so only what is really set gets touched.
        refresh(roomId, maxAgeMs = 0)
        if (CallLinkRules.parseUrl(accountDataRaw[roomId]) != null) {
            http.put(accountDataPath(me, roomId), CallLinkRules.contentJson(null))
            accountDataRaw.remove(roomId)
        }
        var result: SaveResult = SaveResult.Cleared
        if (CallLinkRules.parseUrl(stateRaw[roomId]) != null) {
            try {
                http.put(statePath(roomId), CallLinkRules.contentJson(null))
                stateRaw.remove(roomId)
            } catch (e: HttpError) {
                if (e.code != 403) throw e
                result = SaveResult.CannotClearShared
            }
        }
        remember(roomId, CallLinkRules.effective(stateRaw[roomId], accountDataRaw[roomId], theirsUrl[roomId]))
        readAt[roomId] = System.currentTimeMillis()
        Timber.tag(TAG).i("CALLLINK step=cleared shared-left=%s", result == SaveResult.CannotClearShared)
        return result
    }

    private fun remember(roomId: String, link: CallLink?) {
        _links.update { if (link == null) it - roomId else it + (roomId to link) }
        prefs?.edit()?.apply { if (link == null) remove(roomId) else putString(roomId, encode(link)) }?.apply()
    }

    /** Tests only. */
    fun resetForTests() {
        _links.value = emptyMap()
        _askToSet.value = null
        readAt.clear()
        accountDataRaw.clear()
        stateRaw.clear()
        theirsUrl.clear()
    }

    private fun encode(link: CallLink) = when (link.source) {
        Source.MINE -> "M|"
        Source.ROOM -> "R|"
        Source.THEIRS -> "T|"
    } + link.url

    private fun decode(v: String?): CallLink? {
        v ?: return null
        val source = when {
            v.startsWith("M|") -> Source.MINE
            v.startsWith("R|") -> Source.ROOM
            v.startsWith("T|") -> Source.THEIRS
            else -> return null
        }
        return CallLinkRules.normalize(v.substring(2))?.let { CallLink(it, source) }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun statePath(roomId: String) = "/rooms/${enc(roomId)}/state/${CallLinkRules.TYPE}/"

    fun accountDataPath(userId: String, roomId: String) = "/user/${enc(userId)}/rooms/${enc(roomId)}/account_data/${CallLinkRules.TYPE}"

    private object DefaultHttp : Http {
        override suspend fun get(path: String): String? = try {
            request("GET", path, null)
        } catch (e: HttpError) {
            if (e.code == 404) null else throw e
        }

        override suspend fun put(path: String, body: String) {
            request("PUT", path, body)
        }

        private suspend fun request(method: String, path: String, body: String?): String = withContext(Dispatchers.IO) {
            val tok = TtHook.session?.accessToken() ?: throw IOException("Not signed in")
            val conn = URL("${TtHook.HOMESERVER_API}/_matrix/client/v3$path").openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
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
                    val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                    val errcode = (obj?.get("errcode") as? JsonPrimitive)?.content
                    val error = (obj?.get("error") as? JsonPrimitive)?.content
                    throw HttpError(code, errcode, error ?: "The server said $code")
                }
                text
            } finally {
                conn.disconnect()
            }
        }
    }

    const val POLL_MS = 60_000L
    private const val PREFS = "chagai_call_links"
    private const val TAG = "CallLink"
}
