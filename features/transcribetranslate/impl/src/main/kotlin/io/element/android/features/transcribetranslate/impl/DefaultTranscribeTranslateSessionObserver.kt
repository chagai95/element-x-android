/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.impl

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.transcribetranslate.api.TranscribeTranslateSessionObserver
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import io.element.android.features.transcribetranslate.api.TtSession
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fork (Matrix Chat, chagai.22): installs the session the transcript / translation UI uses, and
 * takes it away again when the session ends (logout). The access token is read from the session
 * store on every request, so a refreshed token is picked up without a restart.
 */
@AssistedInject
class DefaultTranscribeTranslateSessionObserver(
    @Assisted private val matrixClient: MatrixClient,
    @Assisted private val sessionCoroutineScope: CoroutineScope,
    @ApplicationContext private val context: Context,
    private val sessionStore: SessionStore,
) : TranscribeTranslateSessionObserver {
    @AssistedFactory
    @ContributesBinding(AppScope::class)
    interface Factory : TranscribeTranslateSessionObserver.Factory {
        override fun create(matrixClient: MatrixClient, sessionCoroutineScope: CoroutineScope): DefaultTranscribeTranslateSessionObserver
    }

    private val started = AtomicBoolean(false)

    private val session = object : TtSession {
        override val userId: String = matrixClient.sessionId.value

        override suspend fun accessToken(): String? = sessionStore.getSession(matrixClient.sessionId.value)?.accessToken

        override suspend fun getAccountData(type: String): String? = matrixClient.getAccountData(type).getOrThrow()

        override suspend fun setAccountData(type: String, json: String): Boolean = matrixClient.setAccountData(type, json).isSuccess
    }

    override fun start() {
        if (!started.compareAndSet(false, true)) return
        // With several accounts the one on his own server wins: only it can use his server.
        val current = TtHook.session
        if (current == null || !TtHook.isAvailable || session.userId.endsWith(":" + TtHook.HOME_SERVER_NAME)) {
            TtHook.session = session
        }
        TtRepository.init(context)
        // Fork (hide room events): restore which chats show room events, before a chat opens.
        io.element.android.features.transcribetranslate.api.roomevents.RoomEventsRepository.init(context)
        // Fork (room call link): each chat's last known call link, before a call can ring.
        io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository.init(context)
        sessionCoroutineScope.coroutineContext[Job]?.invokeOnCompletion {
            if (TtHook.session === session) TtHook.session = null
        }
        if (TtHook.session === session && TtHook.isAvailable) {
            sessionCoroutineScope.launch { TtRepository.refreshConfig(maxAgeMs = 0) }
        }
    }
}
