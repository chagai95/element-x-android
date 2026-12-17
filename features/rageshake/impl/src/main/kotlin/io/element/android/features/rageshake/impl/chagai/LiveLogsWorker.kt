/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.impl.chagai

import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import io.element.android.features.rageshake.api.chagai.LiveLogsSettings
import io.element.android.features.rageshake.api.reporter.BugReporter
import io.element.android.features.rageshake.impl.crash.CrashDataStore
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Fork (Matrix Chat, chagai.18): one upload run of [LiveLogs]. Sends, per log file, what is new
 * since the last run (gzip, one POST each), then one status line describing the phone's
 * notification state; after a crash or a notable push problem also the crash text and the app's
 * logcat. Never retries early: the next run is at most 15 minutes away.
 */
@AssistedInject
class LiveLogsWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext private val context: Context,
    private val bugReporter: BugReporter,
    private val crashDataStore: CrashDataStore,
    private val sessionStore: SessionStore,
    private val buildMeta: BuildMeta,
    private val okHttpClient: () -> OkHttpClient,
) : CoroutineWorker(context, params) {
    private val settings = LiveLogsSettings(context)
    private val offsets = context.getSharedPreferences("chagai_live_logs_offsets", Context.MODE_PRIVATE)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!settings.enabled) return@withContext Result.success()
        val url = LiveLogs.endpoint() ?: return@withContext Result.success()
        val reason = inputData.getString(LiveLogs.KEY_REASON) ?: "periodic"
        val session = sessionStore.getLatestSession()
        val headers = mapOf(
            "X-Device-Id" to (session?.deviceId ?: "no-session"),
            "X-User-Id" to (session?.userId ?: "-"),
            "X-App-Version" to buildMeta.versionName,
            "X-App-Id" to buildMeta.applicationId,
            "X-Device-Model" to "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            "X-Android" to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            "X-Reason" to reason,
        )
        var sent = 0
        try {
            sent += sendLogFiles(url, headers)
            if (reason != "periodic") {
                sent += sendCrash(url, headers)
                sent += sendLogcat(url, headers)
            }
            sendText(url, headers, "status.jsonl", statusLine(reason).toString() + "\n")
            settings.recordSuccess(System.currentTimeMillis())
            Timber.i("LiveLogs: shipped %d part(s), reason=%s", sent, reason)
        } catch (e: Exception) {
            settings.recordError(e.message ?: e.javaClass.simpleName)
            Timber.w(e, "LiveLogs: upload failed, reason=%s", reason)
        }
        Result.success()
    }

    private fun sendLogFiles(url: String, headers: Map<String, String>): Int {
        val files = bugReporter.logDirectory().listFiles()
            ?.filter { it.isFile && it.name != "logcat.log" && !it.name.endsWith(".gz") && !it.name.endsWith(".marker") }
            ?.sortedBy { it.lastModified() }
            .orEmpty()
        val firstRun = !offsets.getBoolean(KEY_INITIALISED, false)
        val now = System.currentTimeMillis()
        var sent = 0
        for (file in files) {
            var offset = offsets.getLong(file.name, -1L)
            if (offset < 0) {
                // A file never seen: from the start, except the old backlog on a first run.
                offset = if (firstRun && now - file.lastModified() > LiveLogChunks.FIRST_RUN_BACKLOG_MS) file.length() else 0L
            }
            val chunk = LiveLogChunks.next(file, offset)
            if (chunk == null) {
                offsets.edit().putLong(file.name, offset).apply()
                continue
            }
            post(url, headers + mapOf("X-Log-Name" to file.name, "X-Log-Offset" to chunk.from.toString()), LiveLogChunks.gzip(chunk.bytes))
            offsets.edit().putLong(file.name, chunk.to).apply()
            sent++
        }
        // Forget files that rotated away.
        val names = files.map { it.name }.toSet()
        offsets.edit().apply {
            offsets.all.keys.filter { it != KEY_INITIALISED && it != KEY_LAST_CRASH && it !in names }.forEach { remove(it) }
            putBoolean(KEY_INITIALISED, true)
        }.apply()
        return sent
    }

    private suspend fun sendCrash(url: String, headers: Map<String, String>): Int {
        val marker = LiveLogs.crashMarker(context)
        val crash = crashDataStore.crashInfo().first()
        val hash = crash.hashCode()
        var sent = 0
        if (crash.isNotEmpty() && offsets.getInt(KEY_LAST_CRASH, 0) != hash) {
            sendText(url, headers, "crash-${stamp()}.txt", crash)
            offsets.edit().putInt(KEY_LAST_CRASH, hash).apply()
            sent++
        }
        if (marker.exists()) {
            sendText(url, headers, "crash-marker-${stamp()}.txt", marker.readText())
            marker.delete()
            sent++
        }
        return sent
    }

    private fun sendLogcat(url: String, headers: Map<String, String>): Int {
        val file = bugReporter.saveLogCat() ?: return 0
        return try {
            post(url, headers + mapOf("X-Log-Name" to "logcat-${stamp()}.log", "X-Log-Offset" to "0"), LiveLogChunks.gzip(file.readBytes()))
            1
        } finally {
            file.delete()
        }
    }

    private fun sendText(url: String, headers: Map<String, String>, name: String, text: String) =
        post(url, headers + mapOf("X-Log-Name" to name, "X-Log-Offset" to "0"), LiveLogChunks.gzip(text.toByteArray()))

    private fun post(url: String, headers: Map<String, String>, gz: ByteArray) {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (k, v) -> header(k, v.filter { it.code in 0x20..0x7e }) } }
            .post(gz.toRequestBody("application/gzip".toMediaType()))
            .build()
        // chagai.42: if the phone cannot resolve our name, still get the logs out via the fixed IP.
        okHttpClient().newBuilder().dns(NetDiag.FallbackDns).build().newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("server answered ${response.code}")
        }
    }

    /** What decides whether a notification can appear at all, once per run. */
    private fun statusLine(reason: String): JSONObject = JSONObject().apply {
        put("t", Instant.now().toString())
        put("reason", reason)
        put("version", buildMeta.versionName)
        val nm = NotificationManagerCompat.from(context)
        put("notificationsEnabled", nm.areNotificationsEnabled())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            put("channels", JSONArray().apply {
                nm.notificationChannels.forEach { ch ->
                    put(JSONObject().put("id", ch.id).put("importance", ch.importance).put("vibrate", ch.shouldVibrate()).put("sound", ch.sound?.toString()))
                }
            })
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            put("fullScreenIntent", context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent())
        }
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.let { pm ->
            put("ignoringBatteryOptimizations", pm.isIgnoringBatteryOptimizations(context.packageName))
            put("powerSave", pm.isPowerSaveMode)
            put("deviceIdle", pm.isDeviceIdleMode)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager)?.let { put("standbyBucket", it.appStandbyBucket) }
        }
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.let { cm ->
            put("restrictBackgroundData", cm.restrictBackgroundStatus)
            put("metered", cm.isActiveNetworkMetered)
        }
        put("uploadViaFallbackIp", NetDiag.FallbackDns.lastUsedFallback)
        if (reason != "periodic") put("net", runCatching { NetDiag.snapshot(context, reason) }.getOrElse { JSONObject().put("error", it.toString()) })
    }

    private fun stamp(): String = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now())

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(LiveLogsWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<LiveLogsWorker>

    private companion object {
        const val KEY_INITIALISED = "_initialised"
        const val KEY_LAST_CRASH = "_last_crash"
    }
}
