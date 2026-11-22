/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api

import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CoroutineScope

/**
 * Fork (chagai.22): started with each logged-in session (next to the notes / push observers in
 * `MatrixSessionCache`). Installs [TtHook.session] and pulls the shared translation settings
 * (`in.cinny.translation`) once, so the first chat opened already knows its auto-translate state.
 */
fun interface TranscribeTranslateSessionObserver {
    fun start()

    fun interface Factory {
        fun create(matrixClient: MatrixClient, sessionCoroutineScope: CoroutineScope): TranscribeTranslateSessionObserver
    }
}
