/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api

import android.content.Context
import android.content.SharedPreferences
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscripts
import io.element.android.features.transcribetranslate.api.model.CinnyTranslationConfig
import io.element.android.features.transcribetranslate.api.model.EncryptedFileJson
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranslateButtonConfig
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import io.element.android.features.transcribetranslate.api.model.TranslationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (chagai.22): caches and shared settings for transcripts and translation.
 *
 * - **Transcripts** are cached in memory and, once final, on disk (the app's cache folder, so
 *   Android may clear it; it never leaves the phone). A voice message's transcript is fetched once.
 * - **Translations** likewise, per message and target language.
 * - **Translation settings** — preferred language, "auto-translate everywhere", per-chat
 *   overrides — are the account data his Cinny already uses (`in.cinny.translation`), so a toggle
 *   in either app is the same toggle.
 * - **The smart Translate button** (chagai.36) — the per-chat switch and the languages he reads,
 *   also on his account and shared with Cinny (see [TranslateButtonConfig]).
 */
object TtRepository {
    val api = TtApi(token = { TtHook.session?.accessToken() })

    private val transcripts = ConcurrentHashMap<String, Transcript>()
    private val translations = ConcurrentHashMap<String, TranslationResult>()

    @Volatile private var dir: File? = null

    fun init(context: Context) {
        if (dir != null) return
        dir = File(context.applicationContext.cacheDir, "chagai_tt").apply { mkdirs() }
        restoreTranslateButton(context)
    }

    // --- Transcripts ------------------------------------------------------------------------

    fun cachedTranscript(eventId: String): Transcript? =
        transcripts[eventId] ?: readDisk("tr", eventId)?.let { runCatching { Transcript.parse(it) }.getOrNull() }
            ?.takeIf { it.hasText }
            ?.also { transcripts[eventId] = it }

    /** Lookup only — never makes the server transcribe. */
    suspend fun lookupTranscript(roomId: String, eventId: String): Transcript =
        api.storedTranscript(roomId, eventId).also { remember(eventId, it) }

    /** Lookup first, then local Whisper on the server if nothing is stored yet. */
    suspend fun requestTranscript(roomId: String, eventId: String, mxc: String?, mediaJson: String?, language: String?): Transcript =
        api.transcribe(roomId, eventId, mxc, EncryptedFileJson.toRequestFile(mediaJson), language).also { remember(eventId, it) }

    /**
     * chagai.33: a transcript somebody else fetched (the notification, in the push path, with its own
     * client) goes into the same cache, so the chat list and the timeline do not ask again.
     */
    fun rememberTranscript(context: Context, eventId: String, t: Transcript) {
        init(context)
        remember(eventId, t)
    }

    // --- Chat list (chagai.33): per row, the event id once found and "do not ask again before" ---

    fun chatListSaved(key: String): String? = readDisk("cl", key)

    fun saveChatList(key: String, json: String) = writeDisk("cl", key, json)

    private fun remember(eventId: String, t: Transcript) {
        if (!t.hasText) return
        transcripts[eventId] = t
        if (t.status == TranscriptStatus.Done) writeDisk("tr", eventId, t.toJson())
    }

    // --- Translation ------------------------------------------------------------------------

    fun cachedTranslation(key: String, target: String): TranslationResult? {
        val k = "$key|$target"
        return translations[k] ?: readDisk("tl", k)?.let { runCatching { TranslationResult.parse(it, "", target) }.getOrNull() }
            ?.also { translations[k] = it }
    }

    /** [key] is the event id (or "transcript:<event id>" for a transcript's translation). */
    suspend fun translate(key: String, text: String, target: String): TranslationResult {
        cachedTranslation(key, target)?.let { return it }
        val result = api.translate(text, target)
        val k = "$key|$target"
        translations[k] = result
        writeDisk("tl", k, result.toJson())
        return result
    }

    // --- Shared translation settings (account data, with Cinny) -----------------------------

    private val _config = MutableStateFlow(CinnyTranslationConfig())
    val config: StateFlow<CinnyTranslationConfig> = _config.asStateFlow()
    private val configMutex = Mutex()

    @Volatile private var configReadAt = 0L

    /** Re-reads the account data when older than [maxAgeMs] (account data changes rarely). */
    suspend fun refreshConfig(maxAgeMs: Long = 60_000) {
        if (System.currentTimeMillis() - configReadAt < maxAgeMs) return
        val session = TtHook.session ?: return
        configMutex.withLock {
            runCatching { session.getAccountData(CinnyTranslationConfig.ACCOUNT_DATA_TYPE) }
                .onSuccess {
                    _config.value = CinnyTranslationConfig.parse(it)
                    configReadAt = System.currentTimeMillis()
                }
                .onFailure { Timber.w(it, "transcribe-translate: reading the translation settings failed") }
        }
    }

    /** Read, change, write — so a change made in Cinny a moment ago is not lost. */
    suspend fun editConfig(transform: (CinnyTranslationConfig) -> CinnyTranslationConfig): Boolean {
        val session = TtHook.session ?: return false
        return configMutex.withLock {
            val current = runCatching { session.getAccountData(CinnyTranslationConfig.ACCOUNT_DATA_TYPE) }
                .map { CinnyTranslationConfig.parse(it) }
                .getOrElse { _config.value }
            val next = transform(current)
            _config.value = next
            val ok = runCatching { session.setAccountData(CinnyTranslationConfig.ACCOUNT_DATA_TYPE, next.toJson()) }.getOrDefault(false)
            if (ok) configReadAt = System.currentTimeMillis() else Timber.w("transcribe-translate: saving the translation settings failed")
            ok
        }
    }

    // --- The smart Translate button (chagai.36): per-chat switch + the languages he reads ------
    //
    // Both live on his Matrix account (see TranslateButtonConfig), shared with Cinny. The last
    // known values are also kept on the phone, so a chat opens with the right state at once and
    // offline. They are re-read while a chat is open, so a change made in Cinny arrives by itself.

    private val _inlineRooms = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** roomId → "Show Translate button in this chat". A chat that is not in the map is off. */
    val inlineRooms: StateFlow<Map<String, Boolean>> = _inlineRooms.asStateFlow()

    private val _readLanguages = MutableStateFlow(TranslateButtonConfig.DEFAULT_READ_LANGUAGES)
    val readLanguages: StateFlow<List<String>> = _readLanguages.asStateFlow()

    private val inlineReadAt = ConcurrentHashMap<String, Long>()
    private val inlineRaw = ConcurrentHashMap<String, String>()
    private val inlineMutex = Mutex()
    private val readLanguagesMutex = Mutex()

    @Volatile private var readLanguagesReadAt = 0L

    @Volatile private var buttonPrefs: SharedPreferences? = null

    private fun restoreTranslateButton(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(BUTTON_PREFS, Context.MODE_PRIVATE)
        buttonPrefs = prefs
        runCatching {
            val on = prefs.getStringSet(K_INLINE_ROOMS, emptySet()).orEmpty()
            if (on.isNotEmpty()) _inlineRooms.update { known -> on.associateWith { true } + known }
            prefs.getString(K_READ_LANGUAGES, null)?.let { saved ->
                _readLanguages.value = saved.split(',').filter { it.isNotBlank() }
            }
        }
    }

    private fun rememberInline(roomId: String, on: Boolean) {
        _inlineRooms.update { it + (roomId to on) }
        buttonPrefs?.edit()?.putStringSet(K_INLINE_ROOMS, _inlineRooms.value.filterValues { it }.keys.toSet())?.apply()
    }

    private fun rememberReadLanguages(languages: List<String>) {
        _readLanguages.value = languages
        buttonPrefs?.edit()?.putString(K_READ_LANGUAGES, languages.joinToString(","))?.apply()
    }

    /** Asks the homeserver for this chat's switch when what we know is older than [maxAgeMs]. */
    suspend fun refreshRoomInline(roomId: String, maxAgeMs: Long = INLINE_POLL_MS) {
        val session = TtHook.session ?: return
        if (!TtHook.isAvailable) return
        inlineMutex.withLock {
            if (System.currentTimeMillis() - (inlineReadAt[roomId] ?: 0L) < maxAgeMs) return
            // Stamped before asking, so an unreachable server is asked again at the next round, not at once.
            inlineReadAt[roomId] = System.currentTimeMillis()
            try {
                val raw = api.roomAccountData(session.userId, roomId, TranslateButtonConfig.ROOM_TYPE)
                if (raw != null) inlineRaw[roomId] = raw else inlineRaw.remove(roomId)
                rememberInline(roomId, TranslateButtonConfig.parseRoomInline(raw))
            } catch (e: CancellationException) {
                inlineReadAt.remove(roomId)
                throw e
            } catch (e: Exception) {
                Timber.w("transcribe-translate: reading the chat's Translate-button switch failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** While a chat is on screen: keeps its switch up to date (a change made in Cinny shows within [INLINE_POLL_MS]). */
    suspend fun keepRoomInlineFresh(roomId: String) {
        while (true) {
            refreshRoomInline(roomId)
            delay(INLINE_POLL_MS)
        }
    }

    /** Shows the change at once, saves it on the homeserver, and takes it back when saving failed. */
    suspend fun setRoomInline(roomId: String, on: Boolean): Boolean {
        val session = TtHook.session ?: return false
        if (!TtHook.isAvailable) return false
        val before = _inlineRooms.value[roomId] ?: false
        rememberInline(roomId, on)
        return inlineMutex.withLock {
            try {
                // Read, change, write — keeps whatever else the document holds.
                val current = runCatching { api.roomAccountData(session.userId, roomId, TranslateButtonConfig.ROOM_TYPE) }.getOrElse { inlineRaw[roomId] }
                val next = TranslateButtonConfig.roomInlineJson(current, on)
                api.setRoomAccountData(session.userId, roomId, TranslateButtonConfig.ROOM_TYPE, next)
                inlineRaw[roomId] = next
                inlineReadAt[roomId] = System.currentTimeMillis()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("transcribe-translate: saving the chat's Translate-button switch failed: ${e.javaClass.simpleName}")
                rememberInline(roomId, before)
                false
            }
        }
    }

    suspend fun refreshReadLanguages(maxAgeMs: Long = 60_000) {
        if (System.currentTimeMillis() - readLanguagesReadAt < maxAgeMs) return
        val session = TtHook.session ?: return
        if (!TtHook.isAvailable) return
        readLanguagesMutex.withLock {
            runCatching { session.getAccountData(TranslateButtonConfig.SETTINGS_TYPE) }
                .onSuccess {
                    rememberReadLanguages(TranslateButtonConfig.parseReadLanguages(it))
                    readLanguagesReadAt = System.currentTimeMillis()
                }
                .onFailure { Timber.w("transcribe-translate: reading the languages he reads failed: ${it.javaClass.simpleName}") }
        }
    }

    suspend fun setReadLanguages(languages: List<String>): Boolean {
        val session = TtHook.session ?: return false
        if (!TtHook.isAvailable) return false
        val before = _readLanguages.value
        return readLanguagesMutex.withLock {
            val current = runCatching { session.getAccountData(TranslateButtonConfig.SETTINGS_TYPE) }.getOrNull()
            val next = TranslateButtonConfig.readLanguagesJson(current, languages)
            rememberReadLanguages(TranslateButtonConfig.parseReadLanguages(next))
            val ok = runCatching { session.setAccountData(TranslateButtonConfig.SETTINGS_TYPE, next) }.getOrDefault(false)
            if (ok) {
                readLanguagesReadAt = System.currentTimeMillis()
            } else {
                Timber.w("transcribe-translate: saving the languages he reads failed")
                rememberReadLanguages(before)
            }
            ok
        }
    }

    const val INLINE_POLL_MS = 30_000L
    private const val BUTTON_PREFS = "chagai_translate_button"
    private const val K_INLINE_ROOMS = "inline_rooms"
    private const val K_READ_LANGUAGES = "read_languages"

    // --- Disk cache -------------------------------------------------------------------------

    private fun file(kind: String, key: String): File? = dir?.let { File(it, kind + "_" + sha256(key) + ".json") }

    private fun readDisk(kind: String, key: String): String? = runCatching { file(kind, key)?.takeIf { it.exists() }?.readText() }.getOrNull()

    private fun writeDisk(kind: String, key: String, json: String) {
        val f = file(kind, key) ?: return
        runCatching {
            f.writeText(json)
            trimDisk()
        }
    }

    private fun trimDisk() {
        val files = dir?.listFiles() ?: return
        if (files.size <= MAX_DISK_ENTRIES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_DISK_ENTRIES * 3 / 4).forEach { it.delete() }
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        transcripts.clear()
        translations.clear()
        dir?.listFiles()?.forEach { it.delete() }
        ChatListTranscripts.clear()
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private const val MAX_DISK_ENTRIES = 2000
}
