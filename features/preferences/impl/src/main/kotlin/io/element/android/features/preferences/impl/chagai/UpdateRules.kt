/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import java.net.URI

/** What Android says about an APK file: who it is, which build, signed by whom. */
data class ApkFacts(
    val packageName: String,
    /** Full code, with the ABI digit (base x 10 + abi). */
    val versionCode: Long,
    /** SHA-256 of each signing certificate, lower-case hex. */
    val certificates: Set<String>,
)

/**
 * Fork (Matrix Chat, chagai.31): every decision of the self-updater, with no Android in it so it
 * can be unit-tested (`UpdateRulesTest`): is this release / download / APK safe to install, should
 * the background check install by itself right now, what to do with Android's answer, who owns
 * the app's updates.
 */
object UpdateRules {
    const val TRUSTED_HOST = "chagai.website"
    const val TRUSTED_PATH = "/matrix-chat/"

    /** Background download attempts for one version before it is left to the user. */
    const val MAX_AUTO_ATTEMPTS = 5

    enum class Reason {
        NotHttps,
        NoChecksum,
        WrongSize,
        WrongChecksum,
        NotAnApk,
        WrongPackage,
        WrongSignature,
        WrongVersion,
        NotNewer,
    }

    sealed interface Verdict {
        data object Ok : Verdict
        data class Rejected(val reason: Reason, val detail: String) : Verdict
    }

    /** Only his own server, only over HTTPS, only from the app's folder. */
    fun isTrustedUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" &&
            uri.host == TRUSTED_HOST &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null &&
            uri.path.orEmpty().startsWith(TRUSTED_PATH) &&
            !uri.path.contains("..")
    }.getOrDefault(false)

    private val sha256Hex = Regex("^[0-9a-fA-F]{64}$")

    /** Before anything is downloaded: latest.json must say where, how big and which checksum. */
    fun checkRelease(release: AppRelease): Verdict = when {
        !isTrustedUrl(release.apkUrl) -> Verdict.Rejected(Reason.NotHttps, "url=${release.apkUrl}")
        release.sha256 == null || !sha256Hex.matches(release.sha256) -> Verdict.Rejected(Reason.NoChecksum, "sha256=${release.sha256}")
        release.size <= 0 -> Verdict.Rejected(Reason.WrongSize, "no size in latest.json")
        else -> Verdict.Ok
    }

    /** After the download: exactly the announced bytes. */
    fun checkDownload(release: AppRelease, actualSize: Long, actualSha256: String): Verdict = when {
        actualSize != release.size -> Verdict.Rejected(Reason.WrongSize, "expected=${release.size} got=$actualSize")
        !actualSha256.equals(release.sha256, ignoreCase = true) -> Verdict.Rejected(Reason.WrongChecksum, "expected=${release.sha256} got=$actualSha256")
        else -> Verdict.Ok
    }

    /** Before it is handed to Android: same app, same signing key, the announced and a newer build. */
    fun checkApk(
        release: AppRelease,
        installedPackage: String,
        installedVersionCode: Long,
        installedCertificates: Set<String>,
        apk: ApkFacts?,
    ): Verdict = when {
        apk == null -> Verdict.Rejected(Reason.NotAnApk, "Android could not read the file as an APK")
        apk.packageName != installedPackage -> Verdict.Rejected(Reason.WrongPackage, "apk=${apk.packageName}")
        apk.certificates.isEmpty() || installedCertificates.isEmpty() ->
            Verdict.Rejected(Reason.WrongSignature, "no certificate read (apk=${apk.certificates.size} installed=${installedCertificates.size})")
        apk.certificates.map { it.lowercase() }.toSet() != installedCertificates.map { it.lowercase() }.toSet() ->
            Verdict.Rejected(Reason.WrongSignature, "apk=${apk.certificates} installed=$installedCertificates")
        apk.versionCode / 10 != release.versionCode -> Verdict.Rejected(Reason.WrongVersion, "apk=${apk.versionCode} announced=${release.versionCode}")
        apk.versionCode <= installedVersionCode -> Verdict.Rejected(Reason.NotNewer, "apk=${apk.versionCode} installed=$installedVersionCode")
        else -> Verdict.Ok
    }

    // ---------------------------------------------------------------- background check

    sealed interface AutoDecision {
        data object Install : AutoDecision

        /** [retrySoon]: worth another look within the hour (a call is on), not only next period. */
        data class Skip(val why: String, val retrySoon: Boolean = false) : AutoDecision
    }

    /**
     * Should the periodic background check download and install [release] by itself, now?
     *
     * @param handedToUserVersionCode the version for which Android already answered "the user has
     * to confirm" or "failed": that one is the user's from then on (notification, Settings, the
     * pop-up), the background never tries it again.
     */
    fun decideAuto(
        enabled: Boolean,
        release: AppRelease?,
        installedVersionCode: Long,
        attemptsForVersion: Int,
        handedToUserVersionCode: Long,
        appOnScreen: Boolean,
        busyWithCall: Boolean,
    ): AutoDecision = when {
        !enabled -> AutoDecision.Skip("switched-off")
        release == null -> AutoDecision.Skip("nothing-newer")
        !AppRelease.isNewer(release, installedVersionCode) -> AutoDecision.Skip("nothing-newer")
        handedToUserVersionCode == release.versionCode -> AutoDecision.Skip("waiting-for-user")
        attemptsForVersion >= MAX_AUTO_ATTEMPTS -> AutoDecision.Skip("gave-up-after-$attemptsForVersion-attempts")
        busyWithCall -> AutoDecision.Skip("call-or-ring-active", retrySoon = true)
        // Installing closes the app; never under his fingers. The pop-up offers it there instead.
        appOnScreen -> AutoDecision.Skip("app-on-screen")
        else -> AutoDecision.Install
    }

    private val callActivities = listOf("IncomingRingActivity", "CallReminderAlarmActivity", "ElementCallActivity", "IncomingCallActivity")
    private val callServices = listOf("AlarmRingService", "CallForegroundService")

    /** android.media.AudioManager.MODE_NORMAL: nothing is ringing and no call is up, in any app. */
    const val AUDIO_MODE_NORMAL = 0

    /** A ring / call screen of this app is up, one of its call services runs, or the phone is in a call. */
    fun isBusyWithCall(audioMode: Int, startedActivities: Collection<String>, runningServices: Collection<String>): Boolean =
        audioMode != AUDIO_MODE_NORMAL ||
            startedActivities.any { name -> callActivities.any { name.endsWith(".$it") } } ||
            runningServices.any { name -> callServices.any { name.endsWith(".$it") } }

    // ---------------------------------------------------------------- Android's answer

    enum class InstallResult { Success, NeedsUser, Cancelled, Failed }

    enum class AfterInstall {
        /** Nothing to do (installed, or nothing to say). */
        Nothing,

        /** Open Android's "install this update?" screen now. */
        ShowSystemPrompt,

        /** Post "Update to X ready - tap to install". */
        Notify,

        /** Tell the user on screen that it failed. */
        ShowError,
    }

    /**
     * @param interactive the user asked for this install (Update now / tapped the notification).
     * @param appOnScreen an activity of the app is visible, so a screen may be opened.
     * @param lastNotifiedVersionCode the version the "ready" notification was last posted for.
     */
    fun afterInstall(
        result: InstallResult,
        interactive: Boolean,
        appOnScreen: Boolean,
        versionCode: Long,
        lastNotifiedVersionCode: Long,
    ): AfterInstall = when (result) {
        InstallResult.Success, InstallResult.Cancelled -> AfterInstall.Nothing
        InstallResult.NeedsUser -> when {
            interactive && appOnScreen -> AfterInstall.ShowSystemPrompt
            // He asked for it and then left the app: say so once more, it is his own request.
            interactive -> AfterInstall.Notify
            shouldNotify(versionCode, lastNotifiedVersionCode) -> AfterInstall.Notify
            else -> AfterInstall.Nothing
        }
        InstallResult.Failed -> when {
            interactive && appOnScreen -> AfterInstall.ShowError
            shouldNotify(versionCode, lastNotifiedVersionCode) -> AfterInstall.Notify
            else -> AfterInstall.Nothing
        }
    }

    /** One notification per version, ever: never nag about the same one twice. */
    fun shouldNotify(versionCode: Long, lastNotifiedVersionCode: Long): Boolean = versionCode != lastNotifiedVersionCode

    // ---------------------------------------------------------------- who installs

    sealed interface InstallerName {
        /** The app updated itself last time. */
        data object Self : InstallerName

        /** A store app, by its usual name. */
        data class Store(val name: String) : InstallerName

        /** The phone's own installer: a downloaded APK file was opened. */
        data object DownloadedFile : InstallerName

        /** Some other app; shown by its label when known, else by its package name. */
        data class Other(val packageName: String) : InstallerName

        data object Unknown : InstallerName
    }

    private val stores = mapOf(
        "org.fdroid.fdroid" to "F-Droid",
        "org.fdroid.basic" to "F-Droid Basic",
        "com.looker.droidify" to "Droid-ify",
        "com.machiav3lli.fdroid" to "Neo Store",
        "dev.imranr.obtainium" to "Obtainium",
        "dev.imranr.obtainium.fdroid" to "Obtainium",
        "com.aurora.store" to "Aurora Store",
        "com.android.vending" to "Google Play",
    )
    private val fileInstallers = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.miui.global.packageinstaller",
        "com.oplus.appdetail",
        "com.coloros.packageinstaller",
    )

    fun installerName(packageName: String?, self: String): InstallerName = when {
        packageName.isNullOrBlank() -> InstallerName.Unknown
        packageName == self -> InstallerName.Self
        packageName in stores -> InstallerName.Store(stores.getValue(packageName))
        packageName in fileInstallers -> InstallerName.DownloadedFile
        else -> InstallerName.Other(packageName)
    }

    /**
     * The app whose ownership of updates (Android 14+) makes Android ask before Matrix Chat may
     * update itself, or null when nothing stands in the way of a silent self-update.
     */
    fun updateBlocker(updateOwner: String?, self: String): String? = updateOwner?.takeIf { it.isNotBlank() && it != self }
}
