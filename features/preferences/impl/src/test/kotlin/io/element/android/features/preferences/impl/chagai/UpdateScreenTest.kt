/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.chagai.UpdateScreen.Action
import io.element.android.features.preferences.impl.chagai.UpdateScreen.Bar
import io.element.android.features.preferences.impl.chagai.UpdateScreen.Step
import org.junit.Test

/** chagai.35: what "Update now" shows at each step — never nothing. */
class UpdateScreenTest {
    private val release = AppRelease(
        version = "26.09.4-chagai.34",
        versionCode = 20260938,
        notes = "",
        apkUrl = "https://chagai.website/matrix-chat/matrix-chat-26.09.4-chagai.34-arm64.apk",
        sha256 = "03288959a628fdd2dda4388a50fa511d85c93601cfe5916a3359551ce4b02d5d",
        size = 119_855_167,
    )

    @Test
    fun `an available update offers update now`() {
        val screen = UpdateScreen.of(UpdateStatus.Available(release))
        assertThat(screen.step).isEqualTo(Step.Available)
        assertThat(screen.version).isEqualTo("chagai.34")
        assertThat(screen.action).isEqualTo(Action.UpdateNow)
        assertThat(screen.bar).isEqualTo(Bar.None)
        assertThat(screen.working).isFalse()
    }

    @Test
    fun `the very first moment after the tap already shows a bar at zero`() {
        val screen = UpdateScreen.of(UpdateStatus.Downloading(release, 0, release.size))
        assertThat(screen.step).isEqualTo(Step.Downloading)
        assertThat(screen.bar).isEqualTo(Bar.Percent(0))
        assertThat(screen.action).isNull()
        assertThat(screen.working).isTrue()
    }

    @Test
    fun `downloading shows bytes and percent`() {
        val screen = UpdateScreen.of(UpdateStatus.Downloading(release, 36_175_872, release.size))
        assertThat(screen.bar).isEqualTo(Bar.Percent(30))
        assertThat(screen.doneBytes).isEqualTo(36_175_872)
        assertThat(screen.totalBytes).isEqualTo(119_855_167)
        assertThat(UpdateRules.megabytes(screen.doneBytes)).isEqualTo("34.5")
        assertThat(UpdateRules.megabytes(screen.totalBytes)).isEqualTo("114.3")
    }

    @Test
    fun `the last byte is 100 percent and still downloading until verification starts`() {
        val screen = UpdateScreen.of(UpdateStatus.Downloading(release, release.size, release.size))
        assertThat(screen.bar).isEqualTo(Bar.Percent(100))
        assertThat(screen.step).isEqualTo(Step.Downloading)
    }

    @Test
    fun `verifying and installing are busy without a button`() {
        for (status in listOf(UpdateStatus.Verifying(release), UpdateStatus.Installing(release))) {
            val screen = UpdateScreen.of(status)
            assertThat(screen.bar).isEqualTo(Bar.Busy)
            assertThat(screen.action).isNull()
            assertThat(screen.working).isTrue()
            assertThat(screen.version).isEqualTo("chagai.34")
        }
        assertThat(UpdateScreen.of(UpdateStatus.Verifying(release)).step).isEqualTo(Step.Verifying)
        assertThat(UpdateScreen.of(UpdateStatus.Installing(release)).step).isEqualTo(Step.Installing)
    }

    @Test
    fun `ready has an install button and says why it waits`() {
        val screen = UpdateScreen.of(UpdateStatus.Ready(release, "Android refused to install it without asking you."))
        assertThat(screen.step).isEqualTo(Step.Ready)
        assertThat(screen.action).isEqualTo(Action.Install)
        assertThat(screen.message).isEqualTo("Android refused to install it without asking you.")
        assertThat(screen.working).isFalse()
        assertThat(UpdateScreen.of(UpdateStatus.Ready(release)).message).isNull()
    }

    @Test
    fun `while android asks, install stays within reach in case its window is not visible`() {
        val screen = UpdateScreen.of(UpdateStatus.Confirming(release))
        assertThat(screen.step).isEqualTo(Step.Confirming)
        assertThat(screen.action).isEqualTo(Action.Install)
        assertThat(screen.working).isFalse()
    }

    @Test
    fun `a failure keeps its reason and offers retry`() {
        val screen = UpdateScreen.of(UpdateStatus.InstallFailed(release, "The downloaded file has the wrong size. Nothing was installed."))
        assertThat(screen.step).isEqualTo(Step.Failed)
        assertThat(screen.message).isEqualTo("The downloaded file has the wrong size. Nothing was installed.")
        assertThat(screen.action).isEqualTo(Action.Retry)
        assertThat(screen.bar).isEqualTo(Bar.None)
    }

    @Test
    fun `nothing newer and a failed check can be checked again`() {
        assertThat(UpdateScreen.of(UpdateStatus.UpToDate).action).isEqualTo(Action.CheckNow)
        assertThat(UpdateScreen.of(UpdateStatus.Unknown).action).isEqualTo(Action.CheckNow)
        assertThat(UpdateScreen.of(UpdateStatus.Failed)).isEqualTo(UpdateScreen(Step.CheckFailed, action = Action.CheckNow))
        assertThat(UpdateScreen.of(UpdateStatus.Checking).working).isTrue()
    }

    @Test
    fun `every state with a version has either something running or a button - never a dead end`() {
        val states = listOf(
            UpdateStatus.Available(release),
            UpdateStatus.Downloading(release, 1, release.size),
            UpdateStatus.Verifying(release),
            UpdateStatus.Ready(release),
            UpdateStatus.Installing(release),
            UpdateStatus.Confirming(release),
            UpdateStatus.InstallFailed(release, "x"),
        )
        for (status in states) {
            val screen = UpdateScreen.of(status)
            assertThat(screen.working || screen.action != null).isTrue()
            assertThat(status.release).isEqualTo(release)
        }
    }

    @Test
    fun `busy states refuse a second tap, waiting states survive a fresh check`() {
        assertThat(UpdateStatus.Downloading(release, 0, 1).busy).isTrue()
        assertThat(UpdateStatus.Verifying(release).busy).isTrue()
        assertThat(UpdateStatus.Installing(release).busy).isTrue()
        assertThat(UpdateStatus.Ready(release).busy).isFalse()
        assertThat(UpdateStatus.Confirming(release).busy).isFalse()
        assertThat(UpdateStatus.Available(release).busy).isFalse()

        assertThat(UpdateStatus.Ready(release).sticky).isTrue()
        assertThat(UpdateStatus.Confirming(release).sticky).isTrue()
        assertThat(UpdateStatus.InstallFailed(release, "x").sticky).isTrue()
        assertThat(UpdateStatus.Available(release).sticky).isFalse()
        assertThat(UpdateStatus.UpToDate.sticky).isFalse()
    }
}
