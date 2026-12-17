/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.impl.chagai

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import io.element.android.appconfig.RageshakeConfig
import io.element.android.features.rageshake.api.chagai.LiveLogsHook
import io.element.android.features.rageshake.api.chagai.LiveLogsSettings
import io.element.android.libraries.core.log.chagai.LiveLogHooks
import timber.log.Timber
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fork (Matrix Chat, chagai.18): **live log shipping**. The app's log files go to his own server
 * (the rageshake receiver, `…/rageshake/<secret>/api/applogs`, next to "Report a problem"), so
 * problems — a notification that never showed, a crash — can be read there without asking him
 * for a report.
 *
 * - every 15 minutes while online (WorkManager periodic work, network constraint);
 * - soon (30 s, batched) after something notable: a dropped or failed push, a notification posted
 *   into a blocked channel, any ERROR log line (at most every 10 minutes for those);
 * - at once after a crash (the crash handler queues it before the process dies).
 *
 * Only what is new since the last upload is sent, gzip-compressed. Switch: Settings → Notifications
 * → "Send app logs to my server" (default on). Started from `ElementXApplication.onCreate`.
 */
object LiveLogs {
    const val PERIODIC_WORK = "chagai-live-logs"
    const val SOON_WORK = "chagai-live-logs-soon"
    const val KEY_REASON = "reason"
    private const val PERIOD_MINUTES = 15L
    private const val SOON_DELAY_SECONDS = 30L
    private const val ERROR_MIN_INTERVAL_MS = 10 * 60 * 1000L
    private const val CRASH_MARKER = "live-logs-crash.marker"

    @Volatile private var lastErrorRequestAt = 0L
    @Volatile private var installed = false

    /** The server endpoint next to the bug-report one, or null when bug reports are not configured. */
    fun endpoint(bugReportUrl: String = RageshakeConfig.BUG_REPORT_URL): String? =
        bugReportUrl.takeIf { it.endsWith("/api/submit") }?.removeSuffix("/api/submit")?.plus("/api/applogs")

    fun onProcessStart(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        if (endpoint() == null) return
        LiveLogHooks.onNotable = { reason -> requestSoon(app, reason) }
        LiveLogsHook.onEnabled = { schedule(it.applicationContext) }
        installCrashHook(app)
        Timber.plant(ErrorTree { reason -> requestSoon(app, reason) })
        // chagai.42: "Server unreachable" -> one NETDIAG line (network, VPN, Private DNS, DNS answers).
        Timber.plant(NetDiagTree { reason -> NetDiag.trigger(app, reason) })
        NetDiag.trigger(app, "start")
        runCatching { schedule(app) }.onFailure { Timber.w(it, "LiveLogs: could not schedule") }
        if (crashMarker(app).exists()) requestSoon(app, "crash")
    }

    fun schedule(context: Context) {
        if (!LiveLogsSettings(context).enabled) return
        val request = PeriodicWorkRequestBuilder<LiveLogsWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(online())
            .setInputData(Data.Builder().putString(KEY_REASON, "periodic").build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Ship soon. Calls while one is already queued are merged into it. */
    fun requestSoon(context: Context, reason: String, delaySeconds: Long = SOON_DELAY_SECONDS) {
        if (!LiveLogsSettings(context).enabled) return
        if (reason.startsWith("error")) {
            val now = System.currentTimeMillis()
            if (now - lastErrorRequestAt < ERROR_MIN_INTERVAL_MS) return
            lastErrorRequestAt = now
        }
        runCatching {
            val request = OneTimeWorkRequestBuilder<LiveLogsWorker>()
                .setConstraints(online())
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setInputData(Data.Builder().putString(KEY_REASON, reason).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON_WORK, ExistingWorkPolicy.KEEP, request)
        }.onFailure { Timber.w(it, "LiveLogs: could not queue an upload") }
    }

    internal fun crashMarker(context: Context) = File(context.filesDir, CRASH_MARKER)

    private fun online() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private fun installCrashHook(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                crashMarker(context).writeText("${System.currentTimeMillis()} ${thread.name} $throwable")
                Timber.e(throwable, "LiveLogs: FATAL crash on thread %s", thread.name)
                val request = OneTimeWorkRequestBuilder<LiveLogsWorker>()
                    .setConstraints(online())
                    .setInputData(Data.Builder().putString(KEY_REASON, "crash").build())
                    .build()
                // Wait briefly so the request is stored before the process dies.
                WorkManager.getInstance(context)
                    .enqueueUniqueWork(SOON_WORK, ExistingWorkPolicy.REPLACE, request)
                    .result.get(1500, TimeUnit.MILLISECONDS)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** INFO+ lines that mean "could not reach the server" start a network diagnosis (rate-limited inside). */
    private class NetDiagTree(private val onFailure: (String) -> Unit) : Timber.Tree() {
        override fun isLoggable(tag: String?, priority: Int) = priority >= android.util.Log.INFO

        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (message.startsWith("NETDIAG") || message.startsWith("LiveLogs")) return
            if (NetDiag.isNetworkFailure(message, t)) onFailure(if (message.startsWith("Sync state=Offline")) "offline" else "error:${tag ?: "?"}")
        }
    }

    /** Any ERROR (or worse) log line asks for an upload; the shipper's own lines never do. */
    private class ErrorTree(private val onError: (String) -> Unit) : Timber.Tree() {
        override fun isLoggable(tag: String?, priority: Int) = priority >= android.util.Log.ERROR

        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (message.startsWith("LiveLogs")) return
            onError("error:${tag ?: "?"}")
        }
    }
}
