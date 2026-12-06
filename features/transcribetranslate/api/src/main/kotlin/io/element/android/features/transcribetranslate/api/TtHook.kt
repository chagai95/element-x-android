/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Fork (Matrix Chat, chagai.22): transcripts and translation, the hooks.
 *
 * The session observer ([TranscribeTranslateSessionObserver], started with the session like the
 * notes and call-reminder observers) installs the [TtSession]; the timeline, the long-press sheet,
 * room details and Settings only read from here. No session, or a session on another homeserver →
 * [isAvailable] is false and every piece of UI hides itself (his server must never see a token of
 * another server).
 */
interface TtSession {
    val userId: String

    /** The session's Matrix access token — what his server checks (`/account/whoami`). */
    suspend fun accessToken(): String?

    suspend fun getAccountData(type: String): String?

    suspend fun setAccountData(type: String, json: String): Boolean
}

object TtHook {
    @Volatile
    var session: TtSession? = null

    val isAvailable: Boolean get() = session?.userId?.endsWith(":$HOME_SERVER_NAME") == true

    const val HOME_SERVER_NAME = "chagai.website"
    const val TRANSLATE_API = "https://mx.chagai.website/translate-api"
    const val TRANSCRIBE_API = "https://mx.chagai.website/apptranscribe"

    /** chagai.33: his homeserver's client API (the chat list asks it for a message's event id). */
    const val HOMESERVER_API = "https://mx.chagai.website"

    // --- What the long-press sheet asked for (kept per event, so it survives scrolling) ---

    private val _openTranslations = MutableStateFlow<Map<String, String?>>(emptyMap())

    /** eventId → language the user asked for from the sheet (null = his default). */
    val openTranslations: StateFlow<Map<String, String?>> = _openTranslations.asStateFlow()

    private val _openTranscripts = MutableStateFlow<Set<String>>(emptySet())
    val openTranscripts: StateFlow<Set<String>> = _openTranscripts.asStateFlow()

    fun requestTranslation(eventId: String, lang: String? = null) = _openTranslations.update { it + (eventId to lang) }

    fun closeTranslation(eventId: String) = _openTranslations.update { it - eventId }

    fun requestTranscript(eventId: String) = _openTranscripts.update { it + eventId }

    fun closeTranscript(eventId: String) = _openTranscripts.update { it - eventId }
}

/** The room the timeline shows — provided by the messages screens (one line each). */
val LocalTtRoomId = staticCompositionLocalOf<String?> { null }
