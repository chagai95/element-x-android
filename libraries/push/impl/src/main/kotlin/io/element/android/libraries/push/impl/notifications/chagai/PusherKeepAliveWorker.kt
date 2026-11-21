/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.api.PushService
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import timber.log.Timber

/**
 * Fork (Matrix Chat): re-registers the session's pusher with its current push provider and distributor,
 * exactly what the app does when it is opened. Synapse deletes a pusher whose pushkey the gateway
 * rejects (ntfy.sh refusing a message is enough), and nothing but this brings it back with the app
 * closed. Re-registering an existing pusher is a harmless update on the server.
 *
 * Deliberately not `ensurePusherIsRegistered`: that waits for a known verification state, which a
 * client freshly restored in the background may not have yet.
 */
@AssistedInject
class PusherKeepAliveWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val matrixClientProvider: MatrixClientProvider,
    private val pushService: PushService,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(SESSION_ID)?.let(::SessionId) ?: return Result.failure()
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return Result.success()
        val provider = pushService.getCurrentPushProvider(sessionId) ?: return Result.success()
        val distributor = provider.getCurrentDistributor(sessionId) ?: return Result.success()
        pushService.registerWith(client, provider, distributor)
            .onSuccess { Timber.d("Pusher keep-alive: re-registered with %s/%s", provider.name, distributor.name) }
            .onFailure { Timber.w(it, "Pusher keep-alive: could not re-register") }
        // Never retry early: the next period comes soon enough.
        return Result.success()
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(PusherKeepAliveWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<PusherKeepAliveWorker>

    companion object {
        const val SESSION_ID = "session_id"
    }
}
