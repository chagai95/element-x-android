/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import io.element.android.features.preferences.impl.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

/** What `https://chagai.website/matrix-chat/latest.json` (written by release.sh) says. */
data class AppRelease(
    val version: String,
    /** Base code, without the per-ABI digit the APK adds (APK code = this x 10 + abi). */
    val versionCode: Long,
    val notes: String,
    val apkUrl: String,
    val sha256: String?,
    val size: Long,
) {
    /** "chagai.19" out of "26.09.4-chagai.19". */
    val shortName: String get() = version.substringAfterLast('-')

    companion object {
        fun parse(json: String): AppRelease? = runCatching {
            val root = Json.parseToJsonElement(json).jsonObject
            val arm64 = root["artifacts"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it["abi"]?.jsonPrimitive?.contentOrNull == "arm64-v8a" }
            AppRelease(
                version = root.getValue("version").jsonPrimitive.content,
                versionCode = root.getValue("versionCode").jsonPrimitive.longOrNull ?: return null,
                notes = root["notes"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                apkUrl = arm64?.get("url")?.jsonPrimitive?.contentOrNull ?: return null,
                sha256 = arm64["sha256"]?.jsonPrimitive?.contentOrNull,
                size = arm64["size"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }.getOrNull()

        /** The installed APK's code is (base x 10 + abi digit); compare bases. */
        fun isNewer(release: AppRelease, installedVersionCode: Long): Boolean = release.versionCode > installedVersionCode / 10
    }
}

sealed interface UpdateStatus {
    /** The newer version this state is about, if any. */
    val release: AppRelease? get() = null

    data object Unknown : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(override val release: AppRelease) : UpdateStatus
    data class Downloading(override val release: AppRelease, val doneBytes: Long, val totalBytes: Long) : UpdateStatus {
        val percent: Int get() = UpdateRules.percent(doneBytes, totalBytes)
    }

    /** Downloaded; size, sha256 and signing certificate are being checked. */
    data class Verifying(override val release: AppRelease) : UpdateStatus

    /**
     * Downloaded and verified, waiting for him: "Install". [note] says why it did not install by
     * itself (he left the app, he closed Android's prompt, Android refused or did not answer).
     */
    data class Ready(override val release: AppRelease, val note: String? = null) : UpdateStatus

    /** Verified and handed to Android; the app is replaced (and closed) any moment, or Android asks. */
    data class Installing(override val release: AppRelease) : UpdateStatus

    /** Android's own "install this update?" prompt was opened and waits for his answer. */
    data class Confirming(override val release: AppRelease) : UpdateStatus

    /** The check itself failed (no network, bad latest.json). */
    data object Failed : UpdateStatus

    /** A newer version exists but could not be downloaded, verified or installed. */
    data class InstallFailed(override val release: AppRelease, val message: String) : UpdateStatus

    /** Download / verification / hand-over is running: a second tap must not start another. */
    val busy: Boolean get() = this is Downloading || this is Verifying || this is Installing

    /** A state that a fresh look at latest.json must not wipe from the screen. */
    val sticky: Boolean get() = this is Ready || this is Confirming || this is InstallFailed
}

/** Who installed the app and who owns its updates, as package names (null = unknown / nobody). */
data class InstallSource(val installer: String?, val updateOwner: String?)

/**
 * Fork (Matrix Chat): the self-updater. chagai.19 brought the "a newer version exists" pop-up and
 * the line in Settings; **chagai.31** made it a real updater:
 *
 * - **"Update now" always downloads from his own server and installs directly** — never through a
 *   store app (F-Droid's index was often stale and showed nothing new). HTTPS only, and the file is
 *   checked before Android sees it: size and sha256 from latest.json, same package, same signing
 *   certificate as the installed app, the announced and a newer build ([UpdateRules]).
 * - **A background check every [AUTO_EVERY_HOURS] h** ([AppUpdateWorker]: any network, battery not
 *   low) does the same by itself when "Update automatically" is on (default). With the
 *   `UPDATE_PACKAGES_WITHOUT_USER_ACTION` permission Android installs without asking where it
 *   allows that; where it insists (or the install fails) there is one notification per version,
 *   "Update to X ready - tap to install", which opens [UpdateInstallActivity] → Android's prompt.
 *   Never while a call / ring screen is up or the app is on screen.
 * - The manual check (Settings line, pop-up when the main screen comes to the front, at most every
 *   [CHECK_EVERY_MS]) is unchanged.
 *
 * Every step logs an `UPDATETRACE step=…` line ([UpdateTrace]).
 */
object AppUpdates {
    const val LATEST_URL = "https://chagai.website/matrix-chat/latest.json"
    const val AUTO_WORK = "chagai-app-update"
    const val AUTO_EVERY_HOURS = 4L
    private const val CHECK_EVERY_MS = 3 * 60 * 60 * 1000L
    private const val SNOOZE_MS = 12 * 60 * 60 * 1000L
    private const val PREFS = "chagai_app_updates"
    private const val KEY_AUTO = "auto_update"
    private const val KEY_ATTEMPTS = "auto_attempts_"
    private const val KEY_HANDED_TO_USER = "handed_to_user_code"
    private const val KEY_NOTIFIED = "notified_code"
    private const val MAIN_ACTIVITY = "io.element.android.x.MainActivity"
    private const val ACTION_INSTALL_STATUS = "website.chagai.matrixchat.UPDATE_INSTALL_STATUS"
    private const val EXTRA_INTERACTIVE = "chagai.interactive"
    private const val EXTRA_VERSION = "chagai.version"
    private const val EXTRA_VERSION_CODE = "chagai.versionCode"
    private const val CACHE_DIR = "chagai-update"
    private const val CHANNEL_ID = "chagai_app_updates"
    private const val CHANNEL_PROGRESS_ID = "chagai_app_update_progress"
    private const val NOTIFICATION_ID = 0x5550
    private const val KEY_LAST_AT = "last_attempt_at"
    private const val KEY_LAST_VERSION = "last_attempt_version"
    private const val KEY_LAST_RESULT = "last_attempt_result"
    private const val KEY_PENDING_CODE = "pending_install_code"
    private const val KEY_PENDING_VERSION = "pending_install_version"
    private const val KEY_SILENT_REFUSED = "silent_install_refused"
    private const val EXTRA_SILENT = "chagai.silent"
    private const val NEW_SESSION_PENDING = -1

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Unknown)
    val status: StateFlow<UpdateStatus> = _status.asStateFlow()
    private val installed = AtomicBoolean(false)
    private val installLock = Mutex()
    private val _lastAttempt = MutableStateFlow<LastAttempt?>(null)

    /** "Last update attempt: … — …" (kept across restarts). */
    val lastAttempt: StateFlow<LastAttempt?> = _lastAttempt.asStateFlow()

    /** The activity showing the "Update available" pop-up, if one is up. */
    @Volatile private var popUpOwner: WeakReference<Activity>? = null

    private fun popUpShowing() = popUpOwner?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

    /** The session handed to Android last; answers about older (abandoned) ones are ignored. */
    @Volatile private var currentSession = 0

    /** The session Android answered "the user has to confirm" for: a later "aborted" is then his own Cancel. */
    @Volatile private var askedSession = 0

    /** The activity on top, to open Android's install prompt from (a visible activity always may). */
    @Volatile private var resumedActivity: WeakReference<Activity>? = null

    /** Class names of the app's activities that are started (visible), one entry per instance. */
    private val startedActivities = CopyOnWriteArrayList<String>()

    /** One line in ElementXApplication.onCreate. */
    fun onProcessStart(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedActivity = WeakReference(activity)
                if (activity.javaClass.name == MAIN_ACTIVITY) checkAndMaybePrompt(activity, force = false)
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedActivity?.get() === activity) resumedActivity = null
            }

            override fun onActivityStarted(activity: Activity) {
                startedActivities.add(activity.javaClass.name)
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities.remove(activity.javaClass.name)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        runCatching { schedule(application) }.onFailure { UpdateTrace.warn("scheduled", "ok" to false, error = it) }
        scope.launch {
            runCatching { afterRestart(application) }.onFailure { UpdateTrace.warn("restore", "ok" to false, error = it) }
            runCatching { cleanUp(application) }
        }
    }

    /**
     * The process started: read back "last update attempt", notice that the version handed to
     * Android has meanwhile been installed (this is the new version's first start), and put a
     * waiting download back on screen as "Ready to install".
     */
    private fun afterRestart(context: Context) {
        val prefs = prefs(context)
        val at = prefs.getLong(KEY_LAST_AT, 0)
        if (at != 0L) _lastAttempt.value = LastAttempt(at, prefs.getString(KEY_LAST_VERSION, "").orEmpty(), prefs.getString(KEY_LAST_RESULT, "").orEmpty())
        val installedCode = installedVersionCode(context)
        val pendingCode = prefs.getLong(KEY_PENDING_CODE, 0)
        if (pendingCode != 0L) {
            if (installedCode / 10 >= pendingCode) {
                val version = prefs.getString(KEY_PENDING_VERSION, "").orEmpty()
                UpdateTrace.info("installed", "version" to version, "installedCode" to installedCode)
                recordAttempt(context, version, context.getString(R.string.chagai_update_result_installed))
                prefs.edit { remove(KEY_PENDING_CODE).remove(KEY_PENDING_VERSION) }
                UpdateTrace.ship("update-installed")
            }
        }
        if (_status.value != UpdateStatus.Unknown) return
        val newer = knownNewerRelease(context)
        val cached = newer?.let { File(cacheDir(context), "matrix-chat-${it.versionCode}.apk") }?.takeIf { it.isFile }?.length()
        val restored = UpdateRules.restoredStatus<UpdateStatus>(newer, cached, ready = { UpdateStatus.Ready(it) }, available = { UpdateStatus.Available(it) })
        if (restored != null && _status.compareAndSet(UpdateStatus.Unknown, restored)) {
            UpdateTrace.info("restore", "version" to newer?.version, "state" to restored.javaClass.simpleName)
        }
    }

    private fun recordAttempt(context: Context, version: String, result: String) {
        val now = System.currentTimeMillis()
        val short = result.replace('\n', ' ').take(200)
        runCatching {
            prefs(context).edit {
                putLong(KEY_LAST_AT, now)
                putString(KEY_LAST_VERSION, version)
                putString(KEY_LAST_RESULT, short)
            }
        }
        _lastAttempt.value = LastAttempt(now, version, short)
    }

    // ------------------------------------------------------------------ settings

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Settings switch "Update automatically" (default on). */
    fun isAutoEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_AUTO, enabled) }
        runCatching { schedule(context.applicationContext) }.onFailure { UpdateTrace.warn("scheduled", "ok" to false, error = it) }
    }

    /** (Re)arm or cancel the periodic background check, following the switch. */
    fun schedule(context: Context) {
        val workManager = WorkManager.getInstance(context)
        if (!isAutoEnabled(context)) {
            workManager.cancelUniqueWork(AUTO_WORK)
            UpdateTrace.info("scheduled", "auto" to false)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(AUTO_EVERY_HOURS, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(AUTO_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        UpdateTrace.info("scheduled", "auto" to true, "everyHours" to AUTO_EVERY_HOURS)
    }

    /** Who installed the app; on Android 14+ also who owns its updates. */
    fun installSource(context: Context): InstallSource = runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val info = pm.getInstallSourceInfo(context.packageName)
            InstallSource(
                installer = info.installingPackageName,
                updateOwner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) info.updateOwnerPackageName else null,
            )
        } else {
            @Suppress("DEPRECATION")
            InstallSource(installer = pm.getInstallerPackageName(context.packageName), updateOwner = null)
        }
    }.getOrDefault(InstallSource(null, null))

    /** This phone refused an install without its prompt before (HyperOS): every update is confirmed by him. */
    fun silentInstallRefused(context: Context): Boolean = prefs(context).getBoolean(KEY_SILENT_REFUSED, false)

    /** Android's "install unknown apps" switch for this app; without it every install asks first. */
    fun mayInstallPackages(context: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
    }.getOrDefault(true)

    // ------------------------------------------------------------------ checking

    /** Settings line: "check now" when nothing is known to be newer. */
    fun checkNow(context: Context) = scope.launch {
        runCatching { check(context.applicationContext, force = true) }.onFailure { UpdateTrace.warn("check", "ok" to false, error = it) }
    }

    private fun checkAndMaybePrompt(activity: Activity, force: Boolean) {
        scope.launch {
            val release = runCatching { check(activity.applicationContext, force) }
                .onFailure { UpdateTrace.warn("check", "ok" to false, error = it) }
                .getOrNull() ?: return@launch
            val prefs = prefs(activity)
            val snoozedUntil = prefs.getLong("snooze_${release.versionCode}", 0)
            if (System.currentTimeMillis() < snoozedUntil) return@launch
            withContext(Dispatchers.Main) {
                // Never a second dialog on top of one that is already there (coming back from Android's prompt).
                if (!activity.isFinishing && !activity.isDestroyed && !popUpShowing() && !UpdateProgressDialog.showing && !_status.value.busy) {
                    showDialog(activity, release)
                }
            }
        }
    }

    /** @return the newer release, if there is one. */
    private suspend fun check(context: Context, force: Boolean): AppRelease? = withContext(Dispatchers.IO) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val current = _status.value
        // An update is running: its progress stays on screen, nothing new is asked or offered.
        if (current.busy) return@withContext null
        if (!force && now - prefs.getLong("last_check", 0) < CHECK_EVERY_MS) {
            // Recent enough; still answer from the last result so the dialog/settings agree.
            return@withContext (current as? UpdateStatus.Available)?.release
                ?: knownNewerRelease(context)?.also { if (!current.sticky) _status.value = UpdateStatus.Available(it) }
                ?: run {
                    if (current == UpdateStatus.Unknown) _status.value = UpdateStatus.UpToDate
                    null
                }
        }
        _status.value = UpdateStatus.Checking
        val release = runCatching { fetch(LATEST_URL) }
            .onFailure { UpdateTrace.warn("check", "ok" to false, error = it) }
            .getOrNull()?.let { json ->
                prefs.edit {
                    putLong("last_check", now)
                    putString("last_json", json)
                }
                AppRelease.parse(json)
            }
        val installedCode = if (release != null) installedVersionCode(context) else 0
        UpdateTrace.info("check", "ok" to (release != null), "latest" to release?.version, "latestCode" to release?.versionCode, "installedCode" to installedCode)
        when {
            release == null -> {
                _status.compareAndSet(UpdateStatus.Checking, if (current.sticky) current else UpdateStatus.Failed)
                null
            }
            AppRelease.isNewer(release, installedCode) -> {
                // "Ready to install" / "Update failed: …" for this same version stays what it was.
                val keep = current.sticky && current.release?.versionCode == release.versionCode
                _status.compareAndSet(UpdateStatus.Checking, if (keep) current else UpdateStatus.Available(release))
                release
            }
            else -> {
                _status.compareAndSet(UpdateStatus.Checking, UpdateStatus.UpToDate)
                null
            }
        }
    }

    /** The newer release the last check found, without asking the server. */
    fun knownNewerRelease(context: Context): AppRelease? =
        (_status.value.release ?: prefs(context).getString("last_json", null)?.let(AppRelease::parse))?.takeIf { isNewer(context, it) }

    private fun isNewer(context: Context, release: AppRelease) = AppRelease.isNewer(release, installedVersionCode(context))

    @Suppress("DEPRECATION")
    private fun installedVersionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }

    /** HTTPS or nothing: a plain-HTTP URL (or a redirect to one) is an error, never followed. */
    private fun openHttps(url: String): HttpsURLConnection {
        val conn = URL(url).openConnection() as? HttpsURLConnection ?: error("not an HTTPS address: $url")
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        return conn
    }

    private fun fetch(url: String): String {
        val conn = openHttps(url)
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        return try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun showDialog(activity: Activity, release: AppRelease) {
        val notes = release.notes.let { if (it.length > 400) it.take(400).trimEnd() + "…" else it }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.chagai_update_dialog_title, release.shortName))
            .setMessage(if (notes.isBlank()) activity.getString(R.string.chagai_update_dialog_no_notes) else notes)
            .setPositiveButton(R.string.chagai_update_now) { _, _ ->
                update(activity, release, from = "pop-up")
                // chagai.35: not a toast - a dialog that shows the download and every step after it.
                runCatching { UpdateProgressDialog.show(activity, release) }
                    .onFailure { UpdateTrace.warn("dialog", "ok" to false, error = it) }
            }
            .setNegativeButton(R.string.chagai_update_later) { _, _ ->
                prefs(activity).edit { putLong("snooze_${release.versionCode}", System.currentTimeMillis() + SNOOZE_MS) }
            }
            .setOnDismissListener { popUpOwner = null }
            .show()
        popUpOwner = WeakReference(activity)
    }

    // ------------------------------------------------------------------ installing

    /**
     * "Update now" / "Install" / "Retry", from the pop-up, the Settings block or the notification:
     * download from his server (or take the verified file from the cache), verify, hand to Android.
     * Runs at once in the app's own process - no WorkManager, no network or battery condition, also
     * on mobile data: he asked for it. Never opens a store app.
     *
     * The state changes **before** this returns, so whatever he tapped shows "Downloading…" at once.
     */
    fun update(context: Context, release: AppRelease, from: String = "settings") {
        val app = context.applicationContext
        val before = _status.value
        UpdateTrace.info("tap", "from" to from, "version" to release.version, "state" to before.javaClass.simpleName, "onScreen" to startedActivities.isNotEmpty())
        if (before.busy) return
        // Install / Retry after a first try did not get through: ask for Android's prompt outright.
        val secondTry = before.sticky
        _status.value = UpdateStatus.Downloading(release, 0, release.size)
        scope.launch {
            downloadVerifyInstall(app, release, interactive = true, secondTry = secondTry)
        }
    }

    /**
     * One run of the background check ([AppUpdateWorker]).
     * @return true when it should be tried again soon (a call was on).
     */
    suspend fun runAuto(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = prefs(app)
        val enabled = isAutoEnabled(app)
        // Ask the server only when it may lead somewhere; the manual check has its own rhythm.
        val release = if (enabled) check(app, force = true) else null
        val attempts = release?.let { prefs.getInt(KEY_ATTEMPTS + it.versionCode, 0) } ?: 0
        val decision = UpdateRules.decideAuto(
            enabled = enabled,
            release = release,
            installedVersionCode = installedVersionCode(app),
            attemptsForVersion = attempts,
            handedToUserVersionCode = prefs.getLong(KEY_HANDED_TO_USER, 0),
            appOnScreen = startedActivities.isNotEmpty(),
            busyWithCall = isBusyWithCall(app),
        )
        when (decision) {
            is UpdateRules.AutoDecision.Skip -> {
                UpdateTrace.info("auto", "then" to "skip", "why" to decision.why, "version" to release?.version)
                return decision.retrySoon
            }
            UpdateRules.AutoDecision.Install -> {
                release ?: return false
                prefs.edit { putInt(KEY_ATTEMPTS + release.versionCode, attempts + 1) }
                UpdateTrace.info("auto", "then" to "install", "version" to release.version, "attempt" to attempts + 1)
                try {
                    downloadVerifyInstall(app, release, interactive = false)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // realme, 7 Dec: five runs stopped by the system within 25 s used up all five attempts.
                    prefs.edit { putInt(KEY_ATTEMPTS + release.versionCode, UpdateRules.attemptsAfterSystemStop(attempts + 1)) }
                    throw e
                }
                return false
            }
        }
    }

    private fun isBusyWithCall(context: Context): Boolean {
        val audioMode = runCatching { (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode }
            .getOrDefault(AudioManager.MODE_NORMAL)
        // Deprecated for other apps' services, still answers for the caller's own — all that is needed.
        @Suppress("DEPRECATION")
        val services = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningServices(100)
                .filter { it.service.packageName == context.packageName }
                .map { it.service.className }
        }.getOrDefault(emptyList())
        return UpdateRules.isBusyWithCall(audioMode, startedActivities.toList(), services)
    }

    private class Rejected(val verdict: UpdateRules.Verdict.Rejected) : Exception("${verdict.reason}: ${verdict.detail}")

    private fun UpdateRules.Verdict.orThrow() {
        if (this is UpdateRules.Verdict.Rejected) throw Rejected(this)
    }

    /** @return null when the APK was handed to Android (or waits for him), else the message for the user. */
    private suspend fun downloadVerifyInstall(
        context: Context,
        release: AppRelease,
        interactive: Boolean,
        secondTry: Boolean = false,
    ): String? = withContext(Dispatchers.IO) {
        if (!installLock.tryLock()) {
            UpdateTrace.info("download-start", "skipped" to "another-update-is-running", "version" to release.version)
            return@withContext null
        }
        try {
            _status.value = UpdateStatus.Downloading(release, 0, release.size)
            if (interactive) {
                recordAttempt(context, release.shortName, context.getString(R.string.chagai_update_result_started))
                notifyProgress(context, UpdateScreen.of(_status.value))
            }
            UpdateRules.checkRelease(release).orThrow()
            val file = download(context, release, interactive)
            _status.value = UpdateStatus.Verifying(release)
            if (interactive) notifyProgress(context, UpdateScreen.of(_status.value))
            UpdateTrace.info("verifying", "version" to release.version, "size" to file.length())
            val sha = sha256(file)
            UpdateTrace.info("download-done", "version" to release.version, "size" to file.length(), "sha256" to sha)
            UpdateRules.checkDownload(release, file.length(), sha).orThrow()
            UpdateRules.checkApk(
                release = release,
                installedPackage = context.packageName,
                installedVersionCode = installedVersionCode(context),
                installedCertificates = certificatesOf(installedPackageInfo(context)),
                apk = apkFacts(context, file),
            ).orThrow()
            UpdateTrace.info("verified", "version" to release.version, "size" to "ok", "sha256" to "ok", "certificate" to "same-as-installed")
            val onScreen = startedActivities.isNotEmpty()
            val silentRefused = silentInstallRefused(context)
            when (UpdateRules.afterVerified(interactive, onScreen, silentRefused)) {
                UpdateRules.AfterVerified.WaitForUser -> {
                    // He left the app meanwhile (Android may only ask over a visible app), or this is
                    // the background check on a phone that refuses silent installs: keep the file, say so.
                    UpdateTrace.info(
                        "ready",
                        "version" to release.version,
                        "why" to if (interactive) "app-not-on-screen" else "phone-refuses-silent-installs",
                        "interactive" to interactive,
                    )
                    cancelProgress(context)
                    val prefs = prefs(context)
                    if (interactive) {
                        _status.value = UpdateStatus.Ready(release, context.getString(R.string.chagai_update_ready_left_app))
                        recordAttempt(context, release.shortName, context.getString(R.string.chagai_update_result_ready))
                        notifyReady(context, release.shortName, release.versionCode)
                    } else {
                        _status.value = UpdateStatus.Ready(release, context.getString(R.string.chagai_update_ready_needs_you))
                        // From here this version is his; one notification per version.
                        val notify = UpdateRules.shouldNotify(release.versionCode, prefs.getLong(KEY_NOTIFIED, 0))
                        prefs.edit { putLong(KEY_HANDED_TO_USER, release.versionCode) }
                        if (notify) notifyReady(context, release.shortName, release.versionCode)
                    }
                    UpdateTrace.ship("update-ready")
                }
                UpdateRules.AfterVerified.Commit -> {
                    _status.value = UpdateStatus.Installing(release)
                    if (interactive) notifyProgress(context, UpdateScreen.of(_status.value))
                    val silent = UpdateRules.askSilently(silentRefused, secondTry)
                    val session = commit(context, release, file, interactive, silent)
                    cancelProgress(context)
                    if (interactive) recordAttempt(context, release.shortName, context.getString(R.string.chagai_update_result_handed_over))
                    watchForAnswer(context, release, session, interactive)
                }
            }
            null
        } catch (e: Rejected) {
            // Not what latest.json promised, or not ours: throw the file away, install nothing.
            runCatching { cacheDir(context).deleteRecursively() }
            UpdateTrace.warn("rejected", "version" to release.version, "reason" to e.verdict.reason, "detail" to e.verdict.detail, "interactive" to interactive)
            fail(context, release, context.getString(messageFor(e.verdict.reason)), interactive)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // The system stopped the background run; the partial download stays for the next one.
            UpdateTrace.info("failed", "version" to release.version, "why" to "stopped-by-system")
            cancelProgress(context)
            _status.value = UpdateStatus.Available(release)
            throw e
        } catch (e: Exception) {
            UpdateTrace.warn("failed", "version" to release.version, "interactive" to interactive, "why" to (e.message ?: e.javaClass.simpleName), error = e)
            val detail = (e.message ?: e.javaClass.simpleName).replace('\n', ' ').take(120)
            fail(context, release, context.getString(R.string.chagai_update_failed_download) + " ($detail)", interactive)
        } finally {
            installLock.unlock()
        }
    }

    /** The reason stays in the update block (with Retry); off screen it is also a notification. */
    private fun fail(context: Context, release: AppRelease, message: String, interactive: Boolean): String {
        cancelProgress(context)
        _status.value = UpdateStatus.InstallFailed(release, message)
        if (interactive) {
            recordAttempt(context, release.shortName, context.getString(R.string.chagai_update_result_failed, message))
            if (startedActivities.isEmpty()) notifyFailed(context, release.shortName, message)
        }
        return context.getString(R.string.chagai_update_failed) + "\n" + message
    }

    /**
     * Android normally answers a commit within a second or two (installed / "the user has to
     * confirm" / failed). If nothing at all comes back and the app is still alive, do not sit on
     * "Installing…" forever: offer Install again and say so.
     */
    private fun watchForAnswer(context: Context, release: AppRelease, session: Int, interactive: Boolean) {
        scope.launch {
            delay(UpdateRules.INSTALL_ANSWER_TIMEOUT_MS)
            val now = _status.value
            if (currentSession != session || now !is UpdateStatus.Installing || now.release.versionCode != release.versionCode) return@launch
            UpdateTrace.warn("timeout", "version" to release.version, "session" to session, "afterMs" to UpdateRules.INSTALL_ANSWER_TIMEOUT_MS, "interactive" to interactive)
            val note = context.getString(R.string.chagai_update_ready_no_answer)
            _status.value = UpdateStatus.Ready(release, note)
            if (interactive) {
                recordAttempt(context, release.shortName, note)
                if (startedActivities.isEmpty()) notifyReady(context, release.shortName, release.versionCode)
            }
        }
    }

    @StringRes
    private fun messageFor(reason: UpdateRules.Reason): Int = when (reason) {
        UpdateRules.Reason.NotHttps -> R.string.chagai_update_rejected_address
        UpdateRules.Reason.NoChecksum -> R.string.chagai_update_rejected_no_checksum
        UpdateRules.Reason.WrongSize -> R.string.chagai_update_rejected_size
        UpdateRules.Reason.WrongChecksum -> R.string.chagai_update_rejected_checksum
        UpdateRules.Reason.NotAnApk -> R.string.chagai_update_rejected_not_apk
        UpdateRules.Reason.WrongPackage -> R.string.chagai_update_rejected_package
        UpdateRules.Reason.WrongSignature -> R.string.chagai_update_rejected_signature
        UpdateRules.Reason.WrongVersion, UpdateRules.Reason.NotNewer -> R.string.chagai_update_rejected_version
    }

    private fun cacheDir(context: Context) = File(context.cacheDir, CACHE_DIR)

    /**
     * The APK as a file in the app's cache. A complete, matching file from an earlier run is reused;
     * an interrupted download continues where it stopped (the checksum is taken over the whole file
     * afterwards, so a bad resume cannot slip through).
     */
    private suspend fun download(context: Context, release: AppRelease, interactive: Boolean): File {
        val dir = cacheDir(context).apply { mkdirs() }
        val file = File(dir, "matrix-chat-${release.versionCode}.apk")
        val part = File(dir, "matrix-chat-${release.versionCode}.apk.part")
        // Other versions' leftovers go first: one APK is 120 MB.
        dir.listFiles()?.filter { it != file && it != part }?.forEach { it.delete() }
        if (file.isFile && file.length() == release.size && sha256(file).equals(release.sha256, ignoreCase = true)) {
            UpdateTrace.info("download-start", "version" to release.version, "cached" to true)
            return file
        }
        file.delete()
        if (part.length() >= release.size) part.delete()
        var from = part.length().coerceAtLeast(0)
        UpdateTrace.info("download-start", "version" to release.version, "url" to release.apkUrl, "expected" to release.size, "resumeFrom" to from)
        val conn = openHttps(release.apkUrl)
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
        try {
            when (conn.responseCode) {
                206 -> Unit
                200 -> from = 0 // the server sent the whole file: start over
                else -> error("HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                RandomAccessFile(part, "rw").use { out ->
                    out.setLength(from)
                    out.seek(from)
                    val buf = ByteArray(256 * 1024)
                    var done = from
                    var lastPercent = -1
                    var lastShown = 0L
                    _status.value = UpdateStatus.Downloading(release, done, release.size)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        // More than announced can only be wrong; stop instead of filling the storage.
                        if (done > release.size) throw Rejected(UpdateRules.Verdict.Rejected(UpdateRules.Reason.WrongSize, "more than ${release.size} bytes"))
                        out.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastShown >= 200 || done == release.size) {
                            lastShown = now
                            val state = UpdateStatus.Downloading(release, done, release.size)
                            _status.value = state
                            // The notification once per percent: Android drops faster updates anyway.
                            if (interactive && state.percent != lastPercent) {
                                lastPercent = state.percent
                                notifyProgress(context, UpdateScreen.of(state))
                            }
                        }
                    }
                    out.fd.sync()
                }
            }
        } finally {
            conn.disconnect()
        }
        check(part.renameTo(file)) { "could not move the download into place" }
        UpdateTrace.info("download-end", "version" to release.version, "bytes" to file.length())
        return file
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    @Suppress("DEPRECATION")
    private val signatureFlags: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    private fun installedPackageInfo(context: Context): PackageInfo? =
        runCatching { context.packageManager.getPackageInfo(context.packageName, signatureFlags) }.getOrNull()

    /** SHA-256 of the certificates that sign this package right now. */
    @Suppress("DEPRECATION")
    private fun certificatesOf(info: PackageInfo?): Set<String> {
        info ?: return emptySet()
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: info.signatures
        } else {
            info.signatures
        }
        return signatures.orEmpty().filterNotNull()
            .map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }
            .toSet()
    }

    @Suppress("DEPRECATION")
    private fun apkFacts(context: Context, file: File): ApkFacts? {
        val pm = context.packageManager
        var info = runCatching { pm.getPackageArchiveInfo(file.absolutePath, signatureFlags) }.getOrNull() ?: return null
        var certificates = certificatesOf(info)
        if (certificates.isEmpty()) {
            // Some Android versions do not fill signingInfo for a file; the old flag does.
            info = runCatching { pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES) }.getOrNull() ?: return null
            certificates = info.signatures.orEmpty().filterNotNull()
                .map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }
                .toSet()
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        return ApkFacts(packageName = info.packageName, versionCode = code, certificates = certificates)
    }

    /** Copy the verified file into a PackageInstaller session and commit it. */
    private fun commit(context: Context, release: AppRelease, file: File, interactive: Boolean, silent: Boolean): Int {
        val installer = context.packageManager.packageInstaller
        // An earlier session still waiting for an answer would only confuse; this one replaces it.
        // Each abandoned one answers "aborted" within milliseconds: mark first that a new session is
        // on its way, so those answers are recognised as stale and leave the screen alone.
        currentSession = NEW_SESSION_PENDING
        runCatching { installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            // NOT_REQUIRED is honoured only with UPDATE_PACKAGES_WITHOUT_USER_ACTION (manifest) and when
            // Android's other conditions hold (no other app owns the updates, "install unknown apps"
            // allowed). HyperOS refuses such a session outright ("Permission denied"): there, and for
            // every second try, Android's prompt is asked for explicitly (chagai.35).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(
                    if (silent) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                )
            }
        }
        val sessionId = installer.createSession(params)
        // From here an "aborted" answer of an older session (abandoned above) is not about this install.
        currentSession = sessionId
        val session = installer.openSession(sessionId)
        try {
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    input.copyTo(out, 256 * 1024)
                    session.fsync(out)
                }
            }
            val intent = Intent(ACTION_INSTALL_STATUS).setPackage(context.packageName)
                .putExtra(EXTRA_INTERACTIVE, interactive)
                .putExtra(EXTRA_SILENT, silent)
                .putExtra(EXTRA_VERSION, release.shortName)
                .putExtra(EXTRA_VERSION_CODE, release.versionCode)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            val source = installSource(context)
            UpdateTrace.info(
                "commit",
                "version" to release.version,
                "session" to sessionId,
                "interactive" to interactive,
                "silent" to silent,
                "installer" to source.installer,
                "updateOwner" to source.updateOwner,
                "mayInstall" to mayInstallPackages(context),
                "sdk" to Build.VERSION.SDK_INT,
                "onScreen" to startedActivities.isNotEmpty(),
            )
            prefs(context).edit {
                putLong(KEY_PENDING_CODE, release.versionCode)
                putString(KEY_PENDING_VERSION, release.shortName)
            }
            session.commit(pending.intentSender)
            // The app may be replaced within seconds: ask for the log upload now (it is stored, and
            // runs as soon as the app - old or new - is alive and online).
            UpdateTrace.ship("update-commit")
            return sessionId
        } catch (e: Throwable) {
            session.abandon()
            throw e
        } finally {
            session.close()
        }
    }

    /** Android's answer to a committed session. Declared in the manifest. */
    class InstallStatusReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0)
            val interactive = intent.getBooleanExtra(EXTRA_INTERACTIVE, true)
            val wasSilent = intent.getBooleanExtra(EXTRA_SILENT, false)
            val versionCode = intent.getLongExtra(EXTRA_VERSION_CODE, 0)
            val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
            val prefs = prefs(context)
            val result = when (status) {
                PackageInstaller.STATUS_SUCCESS -> UpdateRules.InstallResult.Success
                PackageInstaller.STATUS_PENDING_USER_ACTION -> UpdateRules.InstallResult.NeedsUser
                PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateRules.InstallResult.Cancelled
                else -> UpdateRules.InstallResult.Failed
            }
            val onScreen = startedActivities.isNotEmpty()
            if (!UpdateRules.isCurrentSession(session, currentSession)) {
                // An older session that the new install abandoned: not about what is on screen.
                UpdateTrace.info("result", "stale" to true, "session" to session, "current" to currentSession, "status" to status, "message" to message)
                return
            }
            val then = UpdateRules.afterInstall(result, interactive, onScreen, versionCode, prefs.getLong(KEY_NOTIFIED, 0))
            val pairs = arrayOf<Pair<String, Any?>>(
                "version" to version,
                "session" to session,
                "status" to status,
                "meaning" to result,
                "message" to message,
                "interactive" to interactive,
                "silent" to wasSilent,
                "onScreen" to onScreen,
                "then" to then,
            )
            if (result == UpdateRules.InstallResult.Failed) UpdateTrace.warn("result", *pairs) else UpdateTrace.info("result", *pairs)

            val release = knownNewerRelease(context)
            if (result == UpdateRules.InstallResult.NeedsUser) askedSession = session
            if (result == UpdateRules.InstallResult.Cancelled &&
                UpdateRules.silentRefused(wasSilent, askedUser = askedSession == session && session != 0, reason = UpdateRules.cancelReason(message))
            ) {
                // The phone itself refuses installs without its prompt (HyperOS). Remember it, and when
                // he is looking, go straight on with a session that asks for the prompt.
                prefs.edit { putBoolean(KEY_SILENT_REFUSED, true) }
                val next = UpdateRules.afterSilentRefusal(interactive, onScreen)
                UpdateTrace.warn("silent-refused", "version" to version, "session" to session, "then" to next)
                if (next == UpdateRules.AfterRefusal.RetryWithPrompt && release != null) {
                    _status.value = UpdateStatus.Installing(release)
                    val app = context.applicationContext
                    scope.launch { downloadVerifyInstall(app, release, interactive = true, secondTry = true) }
                    return
                }
            }
            if (UpdateRules.handsToUser(result, interactive)) {
                // From here this version is the user's: the background check leaves it alone.
                if (versionCode != 0L) prefs.edit { putLong(KEY_HANDED_TO_USER, versionCode) }
            }
            cancelProgress(context)
            var failure: String? = null
            when (result) {
                UpdateRules.InstallResult.Failed -> {
                    val text = message ?: context.getString(R.string.chagai_update_failed)
                    failure = text
                    if (release != null) _status.value = UpdateStatus.InstallFailed(release, text)
                    recordAttempt(context, version, context.getString(R.string.chagai_update_result_failed, text))
                }
                UpdateRules.InstallResult.Cancelled -> {
                    val note = context.getString(
                        when (UpdateRules.cancelReason(message)) {
                            UpdateRules.CancelReason.ByUser -> R.string.chagai_update_ready_cancelled
                            UpdateRules.CancelReason.RefusedBySystem -> R.string.chagai_update_ready_refused
                            UpdateRules.CancelReason.Other -> R.string.chagai_update_ready_not_installed
                        }
                    ) + (message?.let { " ($it)" } ?: "")
                    if (release != null) _status.value = UpdateStatus.Ready(release, note)
                    recordAttempt(context, version, note)
                }
                UpdateRules.InstallResult.NeedsUser -> Unit // decided below: prompt opened, or notification
                UpdateRules.InstallResult.Success -> {
                    // Normally never seen: the process is replaced before the answer arrives.
                    recordAttempt(context, version, context.getString(R.string.chagai_update_result_installed))
                    prefs.edit { remove(KEY_PENDING_CODE).remove(KEY_PENDING_VERSION) }
                }
            }
            when (then) {
                UpdateRules.AfterInstall.ShowSystemPrompt -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    // From the activity on top when there is one: a visible activity may always open
                    // another screen; a broadcast receiver is at the mercy of the vendor's rules.
                    val top = resumedActivity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                    val started = confirm != null && runCatching {
                        if (top != null) top.startActivity(confirm) else context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                        .onFailure { UpdateTrace.warn("prompt", "ok" to false, error = it) }
                        .isSuccess
                    if (started) {
                        UpdateTrace.info("prompt", "ok" to true, "version" to version, "via" to if (top != null) top.javaClass.simpleName else "receiver")
                        if (release != null) _status.value = UpdateStatus.Confirming(release)
                        recordAttempt(context, version, context.getString(R.string.chagai_update_result_asked))
                    } else {
                        if (release != null) _status.value = UpdateStatus.Ready(release, context.getString(R.string.chagai_update_ready_prompt_blocked))
                        recordAttempt(context, version, context.getString(R.string.chagai_update_ready_prompt_blocked))
                        notifyReady(context, version, versionCode)
                    }
                }
                UpdateRules.AfterInstall.Notify -> {
                    if (failure != null) {
                        notifyFailed(context, version, failure)
                        if (versionCode != 0L) prefs.edit { putLong(KEY_NOTIFIED, versionCode) }
                    } else {
                        if (result == UpdateRules.InstallResult.NeedsUser) {
                            if (release != null) _status.value = UpdateStatus.Ready(release, context.getString(R.string.chagai_update_ready_needs_you))
                            if (interactive) recordAttempt(context, version, context.getString(R.string.chagai_update_result_ready))
                        }
                        notifyReady(context, version, versionCode)
                    }
                }
                // The reason is in the update block and the progress dialog, with Retry; no toast.
                UpdateRules.AfterInstall.ShowError -> Unit
                UpdateRules.AfterInstall.Nothing -> if (result == UpdateRules.InstallResult.NeedsUser && release != null) {
                    // A background install Android wants confirmed, already notified for this version.
                    _status.value = UpdateStatus.Ready(release, context.getString(R.string.chagai_update_ready_needs_you))
                }
            }
            if (result != UpdateRules.InstallResult.Success) UpdateTrace.ship("update-result")
        }
    }

    /** Fork (chagai.35): the app was replaced by a newer build - start the process so the result is logged and shipped. */
    class ReplacedReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            // Application.onCreate → onProcessStart → afterRestart did the work; this line is the witness.
            UpdateTrace.info("replaced", "installedCode" to runCatching { installedVersionCode(context) }.getOrNull())
        }
    }

    private fun openUpdateScreen(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, UpdateInstallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannels(manager: NotificationManagerCompat, context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.chagai_update_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        // Progress: silent, no pop-up.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS_ID, context.getString(R.string.chagai_update_channel_progress), NotificationManager.IMPORTANCE_LOW)
        )
    }

    /** While "Update now" runs: an ongoing notification with the same bar and text as the block. */
    @SuppressLint("MissingPermission") // POST_NOTIFICATIONS: checked with areNotificationsEnabled()
    private fun notifyProgress(context: Context, screen: UpdateScreen) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            ensureChannels(manager, context)
            val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(UpdateTexts.headline(context, screen))
                .setContentText(UpdateTexts.detail(context, screen))
                .setContentIntent(openUpdateScreen(context))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
            when (val bar = screen.bar) {
                is UpdateScreen.Bar.Percent -> builder.setProgress(100, bar.percent, false)
                UpdateScreen.Bar.Busy -> builder.setProgress(0, 0, true)
                UpdateScreen.Bar.None -> Unit
            }
            manager.notify(NOTIFICATION_ID, builder.build())
        }
    }

    /** Only the ongoing progress notification; "ready" / "failed" stay until tapped. */
    private fun cancelProgress(context: Context) {
        runCatching {
            val system = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ours = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                system.activeNotifications.any { it.id == NOTIFICATION_ID && it.notification.channelId == CHANNEL_PROGRESS_ID }
            if (ours) system.cancel(NOTIFICATION_ID)
        }
    }

    /** "Update to X ready - tap to install" → [UpdateInstallActivity] → Android's install prompt. */
    @SuppressLint("MissingPermission") // POST_NOTIFICATIONS: checked with areNotificationsEnabled()
    private fun notifyReady(context: Context, version: String, versionCode: Long) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            ensureChannels(manager, context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(context.getString(R.string.chagai_update_notification_title))
                .setContentText(context.getString(R.string.chagai_update_notification_text, version))
                .setContentIntent(openUpdateScreen(context))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            val enabled = manager.areNotificationsEnabled()
            if (enabled) manager.notify(NOTIFICATION_ID, notification)
            if (versionCode != 0L) prefs(context).edit { putLong(KEY_NOTIFIED, versionCode) }
            UpdateTrace.info("notify", "kind" to "ready", "version" to version, "notificationsEnabled" to enabled)
        }.onFailure { UpdateTrace.warn("notify", "ok" to false, "version" to version, error = it) }
    }

    /** "Update to X failed: reason - tap to retry" → [UpdateInstallActivity] (shows the reason, Retry). */
    @SuppressLint("MissingPermission") // POST_NOTIFICATIONS: checked with areNotificationsEnabled()
    private fun notifyFailed(context: Context, version: String, reason: String) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            ensureChannels(manager, context)
            val text = context.getString(R.string.chagai_update_notification_failed, version, reason)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(context.getString(R.string.chagai_update_notification_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openUpdateScreen(context))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            val enabled = manager.areNotificationsEnabled()
            if (enabled) manager.notify(NOTIFICATION_ID, notification)
            UpdateTrace.info("notify", "kind" to "failed", "version" to version, "notificationsEnabled" to enabled)
        }.onFailure { UpdateTrace.warn("notify", "ok" to false, "version" to version, error = it) }
    }

    /** After an update (or when nothing newer is known): drop the cached APK, the notification, old counters. */
    private fun cleanUp(context: Context) {
        if (knownNewerRelease(context) != null) return
        val hadFiles = cacheDir(context).let { it.exists() && it.deleteRecursively() }
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
        val prefs = prefs(context)
        val stale = prefs.all.keys.filter { it.startsWith(KEY_ATTEMPTS) || it.startsWith("snooze_") }
        if (stale.isNotEmpty()) prefs.edit { stale.forEach(::remove) }
        if (hadFiles || stale.isNotEmpty()) UpdateTrace.info("cleanup", "installedCode" to installedVersionCode(context), "removedDownload" to hadFiles)
    }
}
