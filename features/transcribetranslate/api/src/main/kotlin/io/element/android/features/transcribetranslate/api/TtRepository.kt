/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api

import android.content.Context
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscripts
import io.element.android.features.transcribetranslate.api.model.CinnyTranslationConfig
import io.element.android.features.transcribetranslate.api.model.EncryptedFileJson
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import io.element.android.features.transcribetranslate.api.model.TranslationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 */
object TtRepository {
    val api = TtApi(token = { TtHook.session?.accessToken() })

    private val transcripts = ConcurrentHashMap<String, Transcript>()
    private val translations = ConcurrentHashMap<String, TranslationResult>()

    @Volatile private var dir: File? = null

    fun init(context: Context) {
        if (dir != null) return
        dir = File(context.applicationContext.cacheDir, "chagai_tt").apply { mkdirs() }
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
