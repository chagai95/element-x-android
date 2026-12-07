/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.chagai.UpdateRules.AfterInstall
import io.element.android.features.preferences.impl.chagai.UpdateRules.AutoDecision
import io.element.android.features.preferences.impl.chagai.UpdateRules.InstallResult
import io.element.android.features.preferences.impl.chagai.UpdateRules.InstallerName
import io.element.android.features.preferences.impl.chagai.UpdateRules.Reason
import io.element.android.features.preferences.impl.chagai.UpdateRules.Verdict
import org.junit.Test

class UpdateRulesTest {
    private val sha = "de0502ef34540dda1235b3d9b97121fc7cfc1d63289a90302847c448b2db227e"
    private val cert = "bfaeecd279d620b949849ec800e77367405e3accb381cfa2ccf2df4acfee71b1"
    private val pkg = "website.chagai.matrixchat"

    /** chagai.31: base code 20260935, APK code 202609352. Installed: chagai.30 = 202609342. */
    private val release = AppRelease(
        version = "26.09.4-chagai.31",
        versionCode = 20260935,
        notes = "",
        apkUrl = "https://chagai.website/matrix-chat/matrix-chat-26.09.4-chagai.31-arm64.apk",
        sha256 = sha,
        size = 119_813_234,
    )
    private val installedCode = 202609342L
    private val goodApk = ApkFacts(pkg, 202609352, setOf(cert))

    private fun Verdict.reason() = (this as Verdict.Rejected).reason

    // ------------------------------------------------------------ where it may come from

    @Test
    fun `only https on his server in the app folder is trusted`() {
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website/matrix-chat/x.apk")).isTrue()
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website:443/matrix-chat/x.apk")).isTrue()
        assertThat(UpdateRules.isTrustedUrl("http://chagai.website/matrix-chat/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://evil.example/matrix-chat/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website.evil.example/matrix-chat/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website@evil.example/matrix-chat/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://user@chagai.website/matrix-chat/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website:8443/matrix-chat/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website/other/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("https://chagai.website/matrix-chat/../other/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("file:///sdcard/x.apk")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("not a url")).isFalse()
        assertThat(UpdateRules.isTrustedUrl("")).isFalse()
    }

    @Test
    fun `a complete release passes`() {
        assertThat(UpdateRules.checkRelease(release)).isEqualTo(Verdict.Ok)
    }

    @Test
    fun `a release over http is refused`() {
        assertThat(UpdateRules.checkRelease(release.copy(apkUrl = "http://chagai.website/matrix-chat/x.apk")).reason()).isEqualTo(Reason.NotHttps)
    }

    @Test
    fun `a release without a usable checksum is refused`() {
        assertThat(UpdateRules.checkRelease(release.copy(sha256 = null)).reason()).isEqualTo(Reason.NoChecksum)
        assertThat(UpdateRules.checkRelease(release.copy(sha256 = "ab")).reason()).isEqualTo(Reason.NoChecksum)
        assertThat(UpdateRules.checkRelease(release.copy(sha256 = "z".repeat(64))).reason()).isEqualTo(Reason.NoChecksum)
    }

    @Test
    fun `a release without a size is refused`() {
        assertThat(UpdateRules.checkRelease(release.copy(size = 0)).reason()).isEqualTo(Reason.WrongSize)
    }

    @Test
    fun `the live latest json of chagai 30 is a complete release`() {
        val json = """
            {"app":"Matrix Chat","applicationId":"website.chagai.matrixchat","version":"26.09.4-chagai.30","versionCode":20260934,
             "released":"2026-12-05","notes":"x","artifacts":[{"abi":"arm64-v8a",
             "url":"https://chagai.website/matrix-chat/matrix-chat-26.09.4-chagai.30-arm64.apk",
             "sha256":"$sha","size":119813234}]}
        """.trimIndent()
        assertThat(UpdateRules.checkRelease(AppRelease.parse(json)!!)).isEqualTo(Verdict.Ok)
    }

    // ------------------------------------------------------------ the downloaded bytes

    @Test
    fun `the announced size and checksum pass`() {
        assertThat(UpdateRules.checkDownload(release, release.size, sha)).isEqualTo(Verdict.Ok)
        assertThat(UpdateRules.checkDownload(release, release.size, sha.uppercase())).isEqualTo(Verdict.Ok)
    }

    @Test
    fun `a short or long download is refused`() {
        assertThat(UpdateRules.checkDownload(release, release.size - 1, sha).reason()).isEqualTo(Reason.WrongSize)
        assertThat(UpdateRules.checkDownload(release, release.size + 1, sha).reason()).isEqualTo(Reason.WrongSize)
    }

    @Test
    fun `a different checksum is refused`() {
        assertThat(UpdateRules.checkDownload(release, release.size, "0".repeat(64)).reason()).isEqualTo(Reason.WrongChecksum)
    }

    // ------------------------------------------------------------ the APK itself

    private fun checkApk(apk: ApkFacts?, installed: Long = installedCode, certs: Set<String> = setOf(cert)) =
        UpdateRules.checkApk(release, pkg, installed, certs, apk)

    @Test
    fun `same app same key newer build passes`() {
        assertThat(checkApk(goodApk)).isEqualTo(Verdict.Ok)
        assertThat(checkApk(goodApk.copy(certificates = setOf(cert.uppercase())))).isEqualTo(Verdict.Ok)
    }

    @Test
    fun `a file android cannot read is refused`() {
        assertThat(checkApk(null).reason()).isEqualTo(Reason.NotAnApk)
    }

    @Test
    fun `another app is refused`() {
        assertThat(checkApk(goodApk.copy(packageName = "io.element.android.x")).reason()).isEqualTo(Reason.WrongPackage)
    }

    @Test
    fun `another signing key is refused`() {
        assertThat(checkApk(goodApk.copy(certificates = setOf("0".repeat(64)))).reason()).isEqualTo(Reason.WrongSignature)
        // An extra signer is not "the same" either.
        assertThat(checkApk(goodApk.copy(certificates = setOf(cert, "0".repeat(64)))).reason()).isEqualTo(Reason.WrongSignature)
    }

    @Test
    fun `unreadable certificates are refused, never waved through`() {
        assertThat(checkApk(goodApk.copy(certificates = emptySet())).reason()).isEqualTo(Reason.WrongSignature)
        assertThat(checkApk(goodApk, certs = emptySet()).reason()).isEqualTo(Reason.WrongSignature)
    }

    @Test
    fun `an apk that is not the announced build is refused`() {
        assertThat(checkApk(goodApk.copy(versionCode = 202609362)).reason()).isEqualTo(Reason.WrongVersion)
    }

    @Test
    fun `the same or an older build is refused`() {
        assertThat(checkApk(goodApk, installed = 202609352).reason()).isEqualTo(Reason.NotNewer)
        assertThat(checkApk(goodApk, installed = 202609362).reason()).isEqualTo(Reason.NotNewer)
    }

    // ------------------------------------------------------------ the background decision

    private fun decide(
        enabled: Boolean = true,
        release: AppRelease? = this.release,
        installed: Long = installedCode,
        attempts: Int = 0,
        handedToUser: Long = 0,
        onScreen: Boolean = false,
        call: Boolean = false,
    ) = UpdateRules.decideAuto(enabled, release, installed, attempts, handedToUser, onScreen, call)

    @Test
    fun `a newer version installs by itself`() {
        assertThat(decide()).isEqualTo(AutoDecision.Install)
    }

    @Test
    fun `switched off means never`() {
        assertThat(decide(enabled = false)).isEqualTo(AutoDecision.Skip("switched-off"))
    }

    @Test
    fun `nothing newer means nothing to do`() {
        assertThat(decide(release = null)).isEqualTo(AutoDecision.Skip("nothing-newer"))
        assertThat(decide(installed = 202609352)).isEqualTo(AutoDecision.Skip("nothing-newer"))
        assertThat(decide(installed = 202609992)).isEqualTo(AutoDecision.Skip("nothing-newer"))
    }

    @Test
    fun `a version android handed to the user is not tried again in the background`() {
        assertThat(decide(handedToUser = release.versionCode)).isEqualTo(AutoDecision.Skip("waiting-for-user"))
        // …but the next version is.
        assertThat(decide(handedToUser = release.versionCode - 1)).isEqualTo(AutoDecision.Install)
    }

    @Test
    fun `gives up on a version after the allowed attempts`() {
        assertThat(decide(attempts = UpdateRules.MAX_AUTO_ATTEMPTS - 1)).isEqualTo(AutoDecision.Install)
        assertThat(decide(attempts = UpdateRules.MAX_AUTO_ATTEMPTS)).isInstanceOf(AutoDecision.Skip::class.java)
    }

    @Test
    fun `never during a call or ring, and looks again soon`() {
        assertThat(decide(call = true)).isEqualTo(AutoDecision.Skip("call-or-ring-active", retrySoon = true))
    }

    @Test
    fun `never while the app is on screen`() {
        assertThat(decide(onScreen = true)).isEqualTo(AutoDecision.Skip("app-on-screen"))
    }

    @Test
    fun `only a call asks for an early retry`() {
        listOf(decide(enabled = false), decide(release = null), decide(onScreen = true), decide(handedToUser = release.versionCode), decide(attempts = 99))
            .forEach { assertThat((it as AutoDecision.Skip).retrySoon).isFalse() }
    }

    @Test
    fun `call detection`() {
        val quiet = UpdateRules.AUDIO_MODE_NORMAL
        assertThat(UpdateRules.isBusyWithCall(quiet, emptyList(), emptyList())).isFalse()
        assertThat(UpdateRules.isBusyWithCall(quiet, listOf("io.element.android.x.MainActivity"), listOf("x.SomeSyncService"))).isFalse()
        // Phone ringing (1), in a call (2), in a VoIP call (3) — in any app.
        (1..3).forEach { assertThat(UpdateRules.isBusyWithCall(it, emptyList(), emptyList())).isTrue() }
        assertThat(UpdateRules.isBusyWithCall(quiet, listOf("io.element.android.features.callreminders.impl.ui.IncomingRingActivity"), emptyList())).isTrue()
        assertThat(UpdateRules.isBusyWithCall(quiet, listOf("io.element.android.features.callreminders.impl.ui.CallReminderAlarmActivity"), emptyList())).isTrue()
        assertThat(UpdateRules.isBusyWithCall(quiet, listOf("io.element.android.features.call.impl.ui.ElementCallActivity"), emptyList())).isTrue()
        assertThat(UpdateRules.isBusyWithCall(quiet, emptyList(), listOf("io.element.android.features.callreminders.impl.ring.AlarmRingService"))).isTrue()
        assertThat(UpdateRules.isBusyWithCall(quiet, emptyList(), listOf("io.element.android.features.call.impl.services.CallForegroundService"))).isTrue()
    }

    // ------------------------------------------------------------ Android's answer

    private fun after(result: InstallResult, interactive: Boolean, onScreen: Boolean, lastNotified: Long = 0) =
        UpdateRules.afterInstall(result, interactive, onScreen, release.versionCode, lastNotified)

    @Test
    fun `a silent success needs nothing`() {
        assertThat(after(InstallResult.Success, interactive = false, onScreen = false)).isEqualTo(AfterInstall.Nothing)
        assertThat(after(InstallResult.Success, interactive = true, onScreen = true)).isEqualTo(AfterInstall.Nothing)
    }

    @Test
    fun `update now with the app on screen opens the system prompt`() {
        assertThat(after(InstallResult.NeedsUser, interactive = true, onScreen = true)).isEqualTo(AfterInstall.ShowSystemPrompt)
    }

    @Test
    fun `background install that needs the user posts the notification`() {
        assertThat(after(InstallResult.NeedsUser, interactive = false, onScreen = false)).isEqualTo(AfterInstall.Notify)
        // Even with the app on screen: the background never throws a system screen at him.
        assertThat(after(InstallResult.NeedsUser, interactive = false, onScreen = true)).isEqualTo(AfterInstall.Notify)
    }

    @Test
    fun `background install that fails posts the notification`() {
        assertThat(after(InstallResult.Failed, interactive = false, onScreen = false)).isEqualTo(AfterInstall.Notify)
    }

    @Test
    fun `no nagging - one notification per version`() {
        val code = release.versionCode
        assertThat(after(InstallResult.NeedsUser, interactive = false, onScreen = false, lastNotified = code)).isEqualTo(AfterInstall.Nothing)
        assertThat(after(InstallResult.Failed, interactive = false, onScreen = false, lastNotified = code)).isEqualTo(AfterInstall.Nothing)
        assertThat(UpdateRules.shouldNotify(code, code)).isFalse()
        // A newer version than the one notified about is news again.
        assertThat(UpdateRules.shouldNotify(code + 1, code)).isTrue()
        assertThat(after(InstallResult.NeedsUser, interactive = false, onScreen = false, lastNotified = code - 1)).isEqualTo(AfterInstall.Notify)
    }

    @Test
    fun `update now, then he left the app - a notification instead of a blocked screen`() {
        assertThat(after(InstallResult.NeedsUser, interactive = true, onScreen = false)).isEqualTo(AfterInstall.Notify)
        assertThat(after(InstallResult.NeedsUser, interactive = true, onScreen = false, lastNotified = release.versionCode)).isEqualTo(AfterInstall.Notify)
    }

    @Test
    fun `a failed update now says so on screen`() {
        assertThat(after(InstallResult.Failed, interactive = true, onScreen = true)).isEqualTo(AfterInstall.ShowError)
    }

    @Test
    fun `cancelling the system prompt with the app open needs no notification - the block says ready`() {
        assertThat(after(InstallResult.Cancelled, interactive = true, onScreen = true)).isEqualTo(AfterInstall.Nothing)
    }

    @Test
    fun `an install refused while he was away is never silent`() {
        // Xiaomi, 7 Dec 2026 00:31 UTC: "INSTALL_FAILED_ABORTED: Permission denied", app not on screen.
        assertThat(after(InstallResult.Cancelled, interactive = true, onScreen = false)).isEqualTo(AfterInstall.Notify)
        assertThat(after(InstallResult.Cancelled, interactive = false, onScreen = false)).isEqualTo(AfterInstall.Notify)
        // ...but only once per version from the background
        assertThat(after(InstallResult.Cancelled, interactive = false, onScreen = false, lastNotified = release.versionCode))
            .isEqualTo(AfterInstall.Nothing)
    }

    @Test
    fun `a failed update now after he left the app is a notification`() {
        assertThat(after(InstallResult.Failed, interactive = true, onScreen = false)).isEqualTo(AfterInstall.Notify)
        assertThat(after(InstallResult.Failed, interactive = true, onScreen = false, lastNotified = release.versionCode))
            .isEqualTo(AfterInstall.Notify)
    }

    @Test
    fun `which answers hand a version over to the user`() {
        assertThat(UpdateRules.handsToUser(InstallResult.NeedsUser, interactive = false)).isTrue()
        assertThat(UpdateRules.handsToUser(InstallResult.Failed, interactive = true)).isTrue()
        // refused in the background without a prompt: the background must not try (and be refused) forever
        assertThat(UpdateRules.handsToUser(InstallResult.Cancelled, interactive = false)).isTrue()
        // he closed the prompt himself: the background may still try
        assertThat(UpdateRules.handsToUser(InstallResult.Cancelled, interactive = true)).isFalse()
        assertThat(UpdateRules.handsToUser(InstallResult.Success, interactive = false)).isFalse()
    }

    // ------------------------------------------------------------ update now, step by step (chagai.35)

    @Test
    fun `update now installs right away only while the app is on screen`() {
        assertThat(UpdateRules.afterVerified(interactive = true, appOnScreen = true)).isEqualTo(UpdateRules.AfterVerified.Commit)
        assertThat(UpdateRules.afterVerified(interactive = true, appOnScreen = false)).isEqualTo(UpdateRules.AfterVerified.WaitForUser)
    }

    @Test
    fun `the background check still hands the file to android by itself`() {
        assertThat(UpdateRules.afterVerified(interactive = false, appOnScreen = false)).isEqualTo(UpdateRules.AfterVerified.Commit)
        assertThat(UpdateRules.afterVerified(interactive = false, appOnScreen = true)).isEqualTo(UpdateRules.AfterVerified.Commit)
    }

    @Test
    fun `on a phone that refuses silent installs the background stops at ready`() {
        assertThat(UpdateRules.afterVerified(interactive = false, appOnScreen = false, silentRefused = true))
            .isEqualTo(UpdateRules.AfterVerified.WaitForUser)
        // his own tap is not held back by that
        assertThat(UpdateRules.afterVerified(interactive = true, appOnScreen = true, silentRefused = true))
            .isEqualTo(UpdateRules.AfterVerified.Commit)
    }

    @Test
    fun `the xiaomi answer of 7 dec - a silent install refused by the phone`() {
        // commit … silent, then: status=3 message=INSTALL_FAILED_ABORTED: Permission denied, no prompt in between
        val reason = UpdateRules.cancelReason("INSTALL_FAILED_ABORTED: Permission denied")
        assertThat(UpdateRules.silentRefused(wasSilent = true, askedUser = false, reason = reason)).isTrue()
        // he is looking at the app: go on at once, this time asking for Android's prompt
        assertThat(UpdateRules.afterSilentRefusal(interactive = true, appOnScreen = true)).isEqualTo(UpdateRules.AfterRefusal.RetryWithPrompt)
        assertThat(UpdateRules.afterSilentRefusal(interactive = true, appOnScreen = false)).isEqualTo(UpdateRules.AfterRefusal.WaitForUser)
        assertThat(UpdateRules.afterSilentRefusal(interactive = false, appOnScreen = false)).isEqualTo(UpdateRules.AfterRefusal.WaitForUser)
        assertThat(UpdateRules.afterSilentRefusal(interactive = false, appOnScreen = true)).isEqualTo(UpdateRules.AfterRefusal.WaitForUser)
    }

    @Test
    fun `his own cancel is not a refusal by the phone`() {
        val byUser = UpdateRules.cancelReason("INSTALL_FAILED_ABORTED: User rejected permissions")
        val denied = UpdateRules.cancelReason("INSTALL_FAILED_ABORTED: Permission denied")
        assertThat(UpdateRules.silentRefused(wasSilent = true, askedUser = false, reason = byUser)).isFalse()
        // Android had asked him for this session: whatever "aborted" follows is his answer
        assertThat(UpdateRules.silentRefused(wasSilent = true, askedUser = true, reason = denied)).isFalse()
        // a session that asked for the prompt cannot be a refused silent install - no retry loop
        assertThat(UpdateRules.silentRefused(wasSilent = false, askedUser = false, reason = denied)).isFalse()
        assertThat(UpdateRules.silentRefused(wasSilent = true, askedUser = false, reason = UpdateRules.CancelReason.Other)).isFalse()
    }

    @Test
    fun `when android's prompt is asked for explicitly`() {
        // first try on a phone nothing is known about: silent, as before
        assertThat(UpdateRules.askSilently(silentRefusedBefore = false, secondTry = false)).isTrue()
        // a phone that refused it before: never again
        assertThat(UpdateRules.askSilently(silentRefusedBefore = true, secondTry = false)).isFalse()
        // Install / Retry after a first try that did not get through: always the prompt
        assertThat(UpdateRules.askSilently(silentRefusedBefore = false, secondTry = true)).isFalse()
        assertThat(UpdateRules.askSilently(silentRefusedBefore = true, secondTry = true)).isFalse()
    }

    @Test
    fun `answers about abandoned sessions are not about this install`() {
        assertThat(UpdateRules.isCurrentSession(answerSession = 993020506, currentSession = 993020506)).isTrue()
        assertThat(UpdateRules.isCurrentSession(answerSession = 111, currentSession = 993020506)).isFalse()
        // after a restart the current session is not known: believe the answer
        assertThat(UpdateRules.isCurrentSession(answerSession = 111, currentSession = 0)).isTrue()
        // a new session is being prepared (-1): the old ones it abandons answer right now - all stale
        assertThat(UpdateRules.isCurrentSession(answerSession = 111, currentSession = -1)).isFalse()
    }

    @Test
    fun `why android says aborted`() {
        assertThat(UpdateRules.cancelReason("INSTALL_FAILED_ABORTED: Permission denied")).isEqualTo(UpdateRules.CancelReason.RefusedBySystem)
        assertThat(UpdateRules.cancelReason("INSTALL_FAILED_ABORTED: User rejected permissions")).isEqualTo(UpdateRules.CancelReason.ByUser)
        assertThat(UpdateRules.cancelReason("INSTALL_FAILED_ABORTED: Session was abandoned")).isEqualTo(UpdateRules.CancelReason.Other)
        assertThat(UpdateRules.cancelReason(null)).isEqualTo(UpdateRules.CancelReason.Other)
    }

    @Test
    fun `a background run the system stopped does not use up an attempt`() {
        assertThat(UpdateRules.attemptsAfterSystemStop(1)).isEqualTo(0)
        assertThat(UpdateRules.attemptsAfterSystemStop(5)).isEqualTo(4)
        assertThat(UpdateRules.attemptsAfterSystemStop(0)).isEqualTo(0)
    }

    @Test
    fun `megabytes and percent`() {
        assertThat(UpdateRules.megabytes(0)).isEqualTo("0.0")
        assertThat(UpdateRules.megabytes(119_855_167)).isEqualTo("114.3")
        assertThat(UpdateRules.megabytes(36_175_872)).isEqualTo("34.5")
        assertThat(UpdateRules.megabytes(-5)).isEqualTo("0.0")
        assertThat(UpdateRules.percent(0, 119_855_167)).isEqualTo(0)
        assertThat(UpdateRules.percent(59_927_584, 119_855_167)).isEqualTo(50)
        // never "100 %" before the last byte
        assertThat(UpdateRules.percent(119_855_166, 119_855_167)).isEqualTo(99)
        assertThat(UpdateRules.percent(119_855_167, 119_855_167)).isEqualTo(100)
        assertThat(UpdateRules.percent(10, 0)).isEqualTo(0)
    }

    @Test
    fun `what the block shows when the app starts`() {
        fun restored(newer: AppRelease?, cached: Long?) = UpdateRules.restoredStatus<UpdateStatus>(
            newer,
            cached,
            ready = { UpdateStatus.Ready(it) },
            available = { UpdateStatus.Available(it) },
        )
        assertThat(restored(null, null)).isNull()
        assertThat(restored(null, release.size)).isNull()
        assertThat(restored(release, null)).isEqualTo(UpdateStatus.Available(release))
        // a half download is not "ready"
        assertThat(restored(release, release.size - 1)).isEqualTo(UpdateStatus.Available(release))
        assertThat(restored(release, release.size)).isEqualTo(UpdateStatus.Ready(release))
        assertThat(restored(release.copy(size = 0), 0)).isEqualTo(UpdateStatus.Available(release.copy(size = 0)))
    }

    @Test
    fun `installer names in plain words`() {
        assertThat(UpdateRules.installerName(pkg, pkg)).isEqualTo(InstallerName.Self)
        assertThat(UpdateRules.installerName("org.fdroid.fdroid", pkg)).isEqualTo(InstallerName.Store("F-Droid"))
        assertThat(UpdateRules.installerName("com.looker.droidify", pkg)).isEqualTo(InstallerName.Store("Droid-ify"))
        assertThat(UpdateRules.installerName("com.miui.packageinstaller", pkg)).isEqualTo(InstallerName.DownloadedFile)
        assertThat(UpdateRules.installerName("com.google.android.packageinstaller", pkg)).isEqualTo(InstallerName.DownloadedFile)
        assertThat(UpdateRules.installerName("com.example.files", pkg)).isEqualTo(InstallerName.Other("com.example.files"))
        assertThat(UpdateRules.installerName(null, pkg)).isEqualTo(InstallerName.Unknown)
        assertThat(UpdateRules.installerName("", pkg)).isEqualTo(InstallerName.Unknown)
    }

    @Test
    fun `another app owning the updates blocks silent updates, nobody or the app itself does not`() {
        assertThat(UpdateRules.updateBlocker("org.fdroid.fdroid", pkg)).isEqualTo("org.fdroid.fdroid")
        assertThat(UpdateRules.updateBlocker(null, pkg)).isNull()
        assertThat(UpdateRules.updateBlocker("", pkg)).isNull()
        assertThat(UpdateRules.updateBlocker(pkg, pkg)).isNull()
    }

    @Test
    fun `trace lines are greppable key value pairs`() {
        assertThat(UpdateTrace.line("result", arrayOf("version" to "chagai.31", "status" to -1, "message" to null, "then" to AfterInstall.Notify)))
            .isEqualTo("UPDATETRACE step=result version=chagai.31 status=-1 then=Notify")
        assertThat(UpdateTrace.line("failed", arrayOf("why" to "a\nb"))).isEqualTo("UPDATETRACE step=failed why=a b")
    }
}
