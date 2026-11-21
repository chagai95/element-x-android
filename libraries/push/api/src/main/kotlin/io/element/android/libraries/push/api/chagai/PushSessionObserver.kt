/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.api.chagai

import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CoroutineScope

/**
 * Fork (Matrix Chat): keeps a session's push and notifications healthy while the app process lives.
 *
 * - Keeps the homeserver's pusher alive: Synapse *deletes* a pusher when the push gateway rejects its
 *   pushkey (seen 2026-11-21: ntfy.sh refused one message, and from then on the phone got no pushes at
 *   all until the app was opened). A periodic job re-registers it.
 * - Dismisses notifications of chats read elsewhere whenever the room list updates during a sync.
 *
 * Started next to the sync orchestrator in MatrixSessionCache, like the call-reminder observer.
 */
fun interface PushSessionObserver {
    /** Starts observing. Safe to call more than once; later calls are ignored. */
    fun start()

    fun interface Factory {
        fun create(matrixClient: MatrixClient, sessionCoroutineScope: CoroutineScope): PushSessionObserver
    }
}
