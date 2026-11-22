/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.edit
import io.element.android.features.preferences.impl.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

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
    data object Unknown : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: AppRelease) : UpdateStatus
    data class Downloading(val release: AppRelease, val percent: Int) : UpdateStatus
    data object Failed : UpdateStatus
}

/**
 * Fork (Matrix Chat, chagai.19): "a newer version exists" pop-up + the line in Settings.
 *
 * Checks his own latest.json when the main screen comes to the front, at most every
 * [CHECK_EVERY_MS]. A newer one shows a dialog (Update now / Later; "Later" keeps quiet about that
 * version for [SNOOZE_MS]); Settings shows "Update available → chagai.N" until installed.
 *
 * "Update now": F-Droid when it is installed (its own update, same signature), otherwise the APK
 * is downloaded into a PackageInstaller session (sha256 checked) and Android asks to install.
 */
object AppUpdates {
    const val LATEST_URL = "https://chagai.website/matrix-chat/latest.json"
    private const val CHECK_EVERY_MS = 3 * 60 * 60 * 1000L
    private const val SNOOZE_MS = 12 * 60 * 60 * 1000L
    private const val PREFS = "chagai_app_updates"
    private const val MAIN_ACTIVITY = "io.element.android.x.MainActivity"
    private val FDROID_PACKAGES = listOf("org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "dev.imranr.obtainium")
    private const val ACTION_INSTALL_STATUS = "website.chagai.matrixchat.UPDATE_INSTALL_STATUS"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Unknown)
    val status: StateFlow<UpdateStatus> = _status.asStateFlow()
    private val installed = AtomicBoolean(false)

    /** One line in ElementXApplication.onCreate. */
    fun onProcessStart(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity.javaClass.name == MAIN_ACTIVITY) checkAndMaybePrompt(activity, force = false)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Settings line: "check now" when nothing is known to be newer. */
    fun checkNow(context: Context) = scope.launch { check(context.applicationContext, force = true) }

    private fun checkAndMaybePrompt(activity: Activity, force: Boolean) {
        scope.launch {
            val release = check(activity.applicationContext, force) ?: return@launch
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val snoozedUntil = prefs.getLong("snooze_${release.versionCode}", 0)
            if (System.currentTimeMillis() < snoozedUntil) return@launch
            withContext(Dispatchers.Main) {
                if (!activity.isFinishing && !activity.isDestroyed) showDialog(activity, release)
            }
        }
    }

    /** @return the newer release, if there is one. */
    private suspend fun check(context: Context, force: Boolean): AppRelease? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val current = _status.value
        if (current is UpdateStatus.Downloading) return@withContext null
        if (!force && now - prefs.getLong("last_check", 0) < CHECK_EVERY_MS) {
            // Recent enough; still answer from the last result so the dialog/settings agree.
            return@withContext (current as? UpdateStatus.Available)?.release
                ?: prefs.getString("last_json", null)?.let(AppRelease::parse)?.takeIf { isNewer(context, it) }
                    ?.also { _status.value = UpdateStatus.Available(it) }
                ?: run {
                    if (current == UpdateStatus.Unknown) _status.value = UpdateStatus.UpToDate
                    null
                }
        }
        _status.value = UpdateStatus.Checking
        val release = runCatching { fetch(LATEST_URL) }.onFailure { Timber.w(it, "update check failed") }.getOrNull()?.let { json ->
            prefs.edit {
                putLong("last_check", now)
                putString("last_json", json)
            }
            AppRelease.parse(json)
        }
        when {
            release == null -> {
                _status.value = UpdateStatus.Failed
                null
            }
            isNewer(context, release) -> {
                _status.value = UpdateStatus.Available(release)
                release
            }
            else -> {
                _status.value = UpdateStatus.UpToDate
                null
            }
        }
    }

    private fun isNewer(context: Context, release: AppRelease) = AppRelease.isNewer(release, installedVersionCode(context))

    @Suppress("DEPRECATION")
    private fun installedVersionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }

    private fun fetch(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.useCaches = false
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
            .setPositiveButton(R.string.chagai_update_now) { _, _ -> update(activity, release) }
            .setNegativeButton(R.string.chagai_update_later) { _, _ ->
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                    putLong("snooze_${release.versionCode}", System.currentTimeMillis() + SNOOZE_MS)
                }
            }
            .show()
    }

    /** The F-Droid-like app to use, if one is installed. */
    private fun storePackage(context: Context): String? = FDROID_PACKAGES.firstOrNull { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    /** "Update now", from the dialog or the Settings line. */
    fun update(context: Context, release: AppRelease) {
        val store = storePackage(context)
        if (store != null) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
                .setPackage(store)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                Toast.makeText(context, R.string.chagai_update_fdroid_hint, Toast.LENGTH_LONG).show()
                return
            }
        }
        downloadAndInstall(context, release)
    }

    /** Download the APK straight into a PackageInstaller session; Android then asks to install. */
    fun downloadAndInstall(context: Context, release: AppRelease) {
        val app = context.applicationContext
        if (_status.value is UpdateStatus.Downloading) return
        Toast.makeText(app, R.string.chagai_update_downloading, Toast.LENGTH_SHORT).show()
        scope.launch {
            _status.value = UpdateStatus.Downloading(release, 0)
            val ok = runCatching { installFromUrl(app, release) }
                .onFailure { Timber.e(it, "update download failed") }
                .isSuccess
            _status.value = if (ok) UpdateStatus.Available(release) else UpdateStatus.Failed
            if (!ok) {
                withContext(Dispatchers.Main) { Toast.makeText(app, R.string.chagai_update_failed, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun installFromUrl(context: Context, release: AppRelease) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (release.size > 0) setSize(release.size)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            try {
                check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                val total = release.size.takeIf { it > 0 } ?: conn.contentLengthLong
                conn.inputStream.use { input ->
                    session.openWrite("base.apk", 0, total.takeIf { it > 0 } ?: -1).use { out ->
                        val buf = ByteArray(256 * 1024)
                        var done = 0L
                        var lastPercent = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            done += n
                            val percent = if (total > 0) (done * 100 / total).toInt() else 0
                            if (percent != lastPercent) {
                                lastPercent = percent
                                _status.value = UpdateStatus.Downloading(release, percent)
                            }
                        }
                        session.fsync(out)
                    }
                }
            } finally {
                conn.disconnect()
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            check(release.sha256 == null || release.sha256.equals(sha, ignoreCase = true)) { "sha256 mismatch: $sha" }
            val intent = Intent(ACTION_INSTALL_STATUS).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        } catch (e: Throwable) {
            session.abandon()
            throw e
        } finally {
            session.close()
        }
    }

    /** Hands Android's "install this update?" screen to the user. Declared in the manifest. */
    class InstallStatusReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> Unit
                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    Timber.w("update install failed: $status $message")
                    _status.value = UpdateStatus.Failed
                    Toast.makeText(context, context.getString(R.string.chagai_update_failed) + (message?.let { "\n$it" } ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Needed by the settings line to know whether a store app handles the update. */
    fun hasStoreApp(context: Context): Boolean = storePackage(context) != null
}
