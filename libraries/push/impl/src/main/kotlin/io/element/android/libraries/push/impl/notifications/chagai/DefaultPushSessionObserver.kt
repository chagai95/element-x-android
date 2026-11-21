/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.coroutine.childScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.push.api.chagai.PushSessionObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/** Fork (Matrix Chat): see [PushSessionObserver]. */
@AssistedInject
class DefaultPushSessionObserver(
    @Assisted private val matrixClient: MatrixClient,
    @Assisted sessionCoroutineScope: CoroutineScope,
    @ApplicationContext private val context: Context,
    private val readElsewhere: ReadElsewhere,
    dispatchers: CoroutineDispatchers,
) : PushSessionObserver {
    @AssistedFactory
    @ContributesBinding(AppScope::class)
    interface Factory : PushSessionObserver.Factory {
        override fun create(matrixClient: MatrixClient, sessionCoroutineScope: CoroutineScope): DefaultPushSessionObserver
    }

    private val coroutineScope = sessionCoroutineScope.childScope(dispatchers.io, "PushSessionObserver")
    private val started = AtomicBoolean(false)

    @OptIn(FlowPreview::class)
    override fun start() {
        if (!started.compareAndSet(false, true)) return
        schedulePusherKeepAlive()
        coroutineScope.launch {
            // Every room-list update means fresh unread counts: a good moment to catch up on chats
            // read elsewhere whose badge push was missed. Debounced, so at most every few seconds.
            matrixClient.roomListService.allRooms.summaries
                .debounce(3.seconds)
                .collect {
                    runCatching { readElsewhere.clearReadNow(matrixClient) }
                        .onSuccess { if (it > 0) Timber.d("Cleared %d notifications of chats read elsewhere", it) }
                        .onFailure { Timber.w(it, "Read-elsewhere check failed") }
                }
        }
    }

    private fun schedulePusherKeepAlive() {
        val request = PeriodicWorkRequestBuilder<PusherKeepAliveWorker>(KEEP_ALIVE_MINUTES, TimeUnit.MINUTES)
            .setInputData(Data.Builder().putString(PusherKeepAliveWorker.SESSION_ID, matrixClient.sessionId.value).build())
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "chagai-pusher-keepalive-${matrixClient.sessionId.value}",
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }.onFailure { Timber.w(it, "Could not schedule the pusher keep-alive") }
    }

    companion object {
        /** WorkManager's minimum. Doze stretches it further, which is fine. */
        const val KEEP_ALIVE_MINUTES = 15L
    }
}
