/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import android.content.Context
import android.content.SharedPreferences
import io.element.android.features.cbmod.api.model.CbGroup
import io.element.android.features.cbmod.api.model.CbGroups
import io.element.android.features.cbmod.api.model.CbJson
import io.element.android.features.transcribetranslate.api.TtHook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.io.IOException

/**
 * Fork (Matrix Chat): Connect Bern group moderation — the shared state.
 *
 * The session (user id + access token) is the one the transcribe/translate feature installs at
 * session start ([TtHook.session]); this module only talks to his server with it. Whether this
 * account may use the feature at all is the server's answer to `GET /cbmod/groups` (2xx = yes,
 * 401/403 = no, and every piece of UI hides itself). That answer and the list of groups are kept on
 * disk per account, so the long-press menu knows the groups at once, also offline.
 */
object CbMod {
    const val API_BASE = "https://mx.chagai.website/cbmod"
    const val HOMESERVER_API = TtHook.HOMESERVER_API
    const val SETTINGS_TYPE = "website.chagai.cbmod.settings"
    private const val TAG = "CbMod"
    private const val PREFS = "chagai_cbmod"

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _access = MutableStateFlow(CbAccess.UNKNOWN)
    val access: StateFlow<CbAccess> = _access.asStateFlow()

    private val _groups = MutableStateFlow<List<CbGroup>>(emptyList())
    val groups: StateFlow<List<CbGroup>> = _groups.asStateFlow()

    @Volatile
    var alertRoomId: String? = null
        private set

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var loadedFor: String? = null
    private var lastCheckMs = 0L
    private var lastErrorMs = 0L
    private val refreshLock = Mutex()

    /** The signed-in account on his server, or null (then everything is hidden). */
    val userId: String? get() = TtHook.session?.userId?.takeIf { TtHook.isAvailable }

    val isVisible: Boolean get() = CbModRules.isVisible(userId != null, _access.value)

    fun api(): CbModApi = CbModApi(token = { TtHook.session?.takeIf { TtHook.isAvailable }?.accessToken() })

    fun isCbGroup(roomId: String?): Boolean = CbModRules.isCbGroup(roomId, _groups.value)

    fun groupName(roomId: String?): String? = _groups.value.firstOrNull { it.roomId == roomId }?.name

    /** Loads what is known on disk for the current account. Cheap; safe to call from anywhere. */
    fun init(context: Context) {
        val p = prefs ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }
        val uid = userId ?: return
        if (loadedFor == uid) return
        synchronized(this) {
            if (loadedFor == uid) return
            loadedFor = uid
            if (p.getString("user", null) == uid) {
                _access.value = runCatching { CbAccess.valueOf(p.getString("access", null) ?: "UNKNOWN") }.getOrDefault(CbAccess.UNKNOWN)
                val cached = CbJson.parseGroups(p.getString("groups", null) ?: "[]")
                _groups.value = cached.groups
                alertRoomId = p.getString("alert_room", null)
                lastCheckMs = p.getLong("checked", 0L)
            } else {
                _access.value = CbAccess.UNKNOWN
                _groups.value = emptyList()
                alertRoomId = null
                lastCheckMs = 0L
            }
        }
    }

    /** Asks the server again when the last answer is old (30 min; 6 h after a "no"). Never blocks. */
    fun ensureFresh(context: Context) {
        init(context)
        if (userId == null) return
        if (!CbModRules.needsRefresh(_access.value, lastCheckMs, lastErrorMs, System.currentTimeMillis())) return
        scope.launch { refresh(force = false) }
    }

    suspend fun refresh(force: Boolean) {
        val uid = userId ?: return
        refreshLock.withLock {
            if (!force && !CbModRules.needsRefresh(_access.value, lastCheckMs, lastErrorMs, System.currentTimeMillis())) return
            try {
                val g = api().groups()
                onAnswer(uid, 200, g)
            } catch (e: CbModApi.HttpError) {
                Timber.tag(TAG).w("CBMOD step=groups code=%d", e.code)
                onAnswer(uid, e.code, null)
            } catch (e: IOException) {
                Timber.tag(TAG).w("CBMOD step=groups error=%s", e.javaClass.simpleName)
                lastErrorMs = System.currentTimeMillis()
            }
        }
    }

    /** Every `/cbmod/` answer passes here, so a 403 anywhere hides the feature at once. */
    fun onHttpCode(code: Int) {
        val uid = userId ?: return
        onAnswer(uid, code, null)
    }

    private fun onAnswer(uid: String, code: Int, groups: CbGroups?) {
        val before = _access.value
        val after = CbModRules.accessAfter(before, code)
        _access.value = after
        if (code !in 200..299 && after == before) {
            lastErrorMs = System.currentTimeMillis()
            return
        }
        lastCheckMs = System.currentTimeMillis()
        if (groups != null) {
            _groups.value = groups.groups
            alertRoomId = groups.alertRoomId
        }
        if (after == CbAccess.FORBIDDEN) _groups.value = emptyList()
        if (before != after) Timber.tag(TAG).i("CBMOD step=access %s→%s groups=%d", before, after, _groups.value.size)
        prefs?.edit()
            ?.putString("user", uid)
            ?.putString("access", after.name)
            ?.putString("groups", groupsJson(_groups.value, alertRoomId))
            ?.putString("alert_room", alertRoomId)
            ?.putLong("checked", lastCheckMs)
            ?.apply()
    }

    private fun groupsJson(groups: List<CbGroup>, alertRoom: String?): String = JsonObject(
        buildMap {
            put("groups", JsonArray(groups.map { g ->
                JsonObject(buildMap {
                    put("room_id", JsonPrimitive(g.roomId))
                    put("name", JsonPrimitive(g.name))
                    g.network?.let { put("network", JsonPrimitive(it)) }
                })
            }))
            alertRoom?.let { put("alert_room_id", JsonPrimitive(it)) }
        }
    ).toString()

    /** Tests only. */
    internal fun setStateForTest(access: CbAccess, groups: List<CbGroup>) {
        _access.value = access
        _groups.value = groups
    }
}
