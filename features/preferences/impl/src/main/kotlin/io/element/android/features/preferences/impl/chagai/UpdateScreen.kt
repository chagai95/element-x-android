/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

/**
 * Fork (Matrix Chat, chagai.35): what the user sees of an update, as plain data with no Android in
 * it (unit-tested in `UpdateScreenTest`). The block at the bottom of Settings ([UpdateLine]), the
 * progress dialog ([UpdateProgressDialog]) and the notification all draw the same [UpdateScreen],
 * so they can never disagree about where an update stands.
 *
 * Checking → Downloading (bar, MB, percent) → Verifying → Installing → Confirming (Android asks)
 * → the app is replaced; or Ready (an Install button) / Failed (the reason and a Retry button).
 */
data class UpdateScreen(
    val step: Step,
    /** "chagai.35", when a version is involved. */
    val version: String? = null,
    val bar: Bar = Bar.None,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    /** The reason of a failure, or why "Ready" did not install by itself. */
    val message: String? = null,
    val action: Action? = null,
) {
    enum class Step { Unknown, Checking, UpToDate, CheckFailed, Available, Downloading, Verifying, Ready, Installing, Confirming, Failed }

    sealed interface Bar {
        data object None : Bar

        /** Busy, no number to show (verifying, handing the file to Android). */
        data object Busy : Bar

        /** 0..100. */
        data class Percent(val percent: Int) : Bar
    }

    enum class Action { CheckNow, UpdateNow, Install, Retry }

    /** Something is running right now: no button, nothing to tap twice. */
    val working: Boolean get() = step == Step.Checking || step == Step.Downloading || step == Step.Verifying || step == Step.Installing

    companion object {
        fun of(status: UpdateStatus): UpdateScreen = when (status) {
            UpdateStatus.Unknown -> UpdateScreen(Step.Unknown, action = Action.CheckNow)
            UpdateStatus.Checking -> UpdateScreen(Step.Checking, bar = Bar.Busy)
            UpdateStatus.UpToDate -> UpdateScreen(Step.UpToDate, action = Action.CheckNow)
            UpdateStatus.Failed -> UpdateScreen(Step.CheckFailed, action = Action.CheckNow)
            is UpdateStatus.Available -> UpdateScreen(Step.Available, status.release.shortName, action = Action.UpdateNow)
            is UpdateStatus.Downloading -> UpdateScreen(
                step = Step.Downloading,
                version = status.release.shortName,
                bar = Bar.Percent(UpdateRules.percent(status.doneBytes, status.totalBytes)),
                doneBytes = status.doneBytes,
                totalBytes = status.totalBytes,
            )
            is UpdateStatus.Verifying -> UpdateScreen(Step.Verifying, status.release.shortName, bar = Bar.Busy)
            is UpdateStatus.Ready -> UpdateScreen(Step.Ready, status.release.shortName, message = status.note, action = Action.Install)
            is UpdateStatus.Installing -> UpdateScreen(Step.Installing, status.release.shortName, bar = Bar.Busy)
            is UpdateStatus.Confirming -> UpdateScreen(Step.Confirming, status.release.shortName, action = Action.Install)
            is UpdateStatus.InstallFailed -> UpdateScreen(Step.Failed, status.release.shortName, message = status.message, action = Action.Retry)
        }
    }
}

/** The last time an update was tried and how it ended, for "Last update attempt: … — …". */
data class LastAttempt(val atMillis: Long, val version: String, val result: String)
