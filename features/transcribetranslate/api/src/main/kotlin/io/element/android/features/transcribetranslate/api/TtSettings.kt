/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fork (chagai.22): the phone-only settings of Settings → "Transcription & translation".
 * (The preferred translation language and auto-translate are shared with Cinny through account
 * data instead — see [TtRepository.config].)
 */
data class TtPrefs(
    /** Show the server's automatic transcript under every voice message without a tap. */
    val autoShowTranscripts: Boolean = true,
    /** Whisper language when the server has to transcribe on the spot; "" = auto-detect. */
    val transcribeLanguage: String = "",
    /**
     * Not used since chagai.36: the Translate button is now per chat (off by default) and follows
     * the language check — see `detect/InlineTranslateRule`. The stored value is left alone.
     */
    val inlineTranslate: Boolean = true,
    /** Hide an auto-translation when the message already is in the target language. */
    val hideSameLanguage: Boolean = true,
    /** chagai.32: put the server's transcript into the notification of a voice / audio / video message. */
    val notificationTranscripts: Boolean = true,
    /** chagai.33: show the transcript instead of "Voice message" in the chat list. */
    val chatListTranscripts: Boolean = true,
)

class TtSettings private constructor(private val prefs: SharedPreferences) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<TtPrefs> = _state.asStateFlow()

    fun update(transform: (TtPrefs) -> TtPrefs) {
        val next = transform(_state.value)
        prefs.edit()
            .putBoolean(K_AUTO_SHOW, next.autoShowTranscripts)
            .putString(K_LANG, next.transcribeLanguage)
            .putBoolean(K_INLINE, next.inlineTranslate)
            .putBoolean(K_HIDE_SAME, next.hideSameLanguage)
            .putBoolean(K_NOTIFICATIONS, next.notificationTranscripts)
            .putBoolean(K_CHAT_LIST, next.chatListTranscripts)
            .apply()
        _state.value = next
    }

    private fun read() = TtPrefs(
        autoShowTranscripts = prefs.getBoolean(K_AUTO_SHOW, true),
        transcribeLanguage = prefs.getString(K_LANG, "").orEmpty(),
        inlineTranslate = prefs.getBoolean(K_INLINE, true),
        hideSameLanguage = prefs.getBoolean(K_HIDE_SAME, true),
        notificationTranscripts = prefs.getBoolean(K_NOTIFICATIONS, true),
        chatListTranscripts = prefs.getBoolean(K_CHAT_LIST, true),
    )

    companion object {
        private const val FILE = "chagai_transcribe_translate"
        private const val K_AUTO_SHOW = "auto_show_transcripts"
        private const val K_LANG = "transcribe_language"
        private const val K_INLINE = "inline_translate"
        private const val K_HIDE_SAME = "hide_same_language"
        private const val K_NOTIFICATIONS = "notification_transcripts"
        private const val K_CHAT_LIST = "chat_list_transcripts"

        @Volatile private var instance: TtSettings? = null

        fun get(context: Context): TtSettings = instance ?: synchronized(this) {
            instance ?: TtSettings(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
