/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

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
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import kotlinx.coroutines.CancellationException

/**
 * Fork (Matrix Chat, chagai.31): the periodic background update check — every
 * [AppUpdates.AUTO_EVERY_HOURS] hours, on any network, battery not low (scheduled by
 * [AppUpdates.schedule]). All the work and every decision is in [AppUpdates.runAuto] /
 * [UpdateRules.decideAuto]; this only runs it. A call in progress asks for another look within the
 * hour (linear 15-minute back-off, a few times); everything else waits for the next period.
 */
@AssistedInject
class AppUpdateWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext private val context: Context,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val retrySoon = try {
            AppUpdates.runAuto(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UpdateTrace.warn("auto", "then" to "error", "why" to (e.message ?: e.javaClass.simpleName), error = e)
            false
        }
        return if (retrySoon && runAttemptCount < MAX_CALL_RETRIES) Result.retry() else Result.success()
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(AppUpdateWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<AppUpdateWorker>

    private companion object {
        const val MAX_CALL_RETRIES = 4
    }
}
