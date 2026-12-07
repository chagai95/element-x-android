/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.content.Context
import android.text.format.DateUtils
import io.element.android.features.preferences.impl.R

/**
 * Fork (Matrix Chat, chagai.35): the words for an [UpdateScreen] — one place, so the Settings block,
 * the progress dialog and the notification say the same thing.
 */
object UpdateTexts {
    fun headline(context: Context, screen: UpdateScreen): String {
        val v = screen.version.orEmpty()
        return when (screen.step) {
            UpdateScreen.Step.Unknown, UpdateScreen.Step.UpToDate -> context.getString(R.string.chagai_update_up_to_date)
            UpdateScreen.Step.Checking -> context.getString(R.string.chagai_update_checking)
            UpdateScreen.Step.CheckFailed -> context.getString(R.string.chagai_update_check_failed)
            UpdateScreen.Step.Available -> context.getString(R.string.chagai_update_available_line, v)
            UpdateScreen.Step.Downloading -> context.getString(R.string.chagai_update_step_downloading, v)
            UpdateScreen.Step.Verifying -> context.getString(R.string.chagai_update_step_verifying, v)
            UpdateScreen.Step.Ready -> context.getString(R.string.chagai_update_step_ready, v)
            UpdateScreen.Step.Installing -> context.getString(R.string.chagai_update_step_installing, v)
            UpdateScreen.Step.Confirming -> context.getString(R.string.chagai_update_step_confirming, v)
            UpdateScreen.Step.Failed -> context.getString(R.string.chagai_update_step_failed, v)
        }
    }

    /** The second line: MB and percent, what is being done, or the reason. Null = nothing to add. */
    fun detail(context: Context, screen: UpdateScreen): String? = when (screen.step) {
        UpdateScreen.Step.Downloading -> context.getString(
            R.string.chagai_update_detail_downloading,
            UpdateRules.megabytes(screen.doneBytes),
            UpdateRules.megabytes(screen.totalBytes),
            (screen.bar as? UpdateScreen.Bar.Percent)?.percent ?: 0,
        )
        UpdateScreen.Step.Verifying -> context.getString(R.string.chagai_update_detail_verifying)
        UpdateScreen.Step.Installing -> context.getString(R.string.chagai_update_detail_installing)
        UpdateScreen.Step.Confirming -> context.getString(R.string.chagai_update_detail_confirming)
        UpdateScreen.Step.Ready -> screen.message ?: context.getString(R.string.chagai_update_detail_ready)
        UpdateScreen.Step.Failed -> screen.message
        else -> null
    }

    fun action(context: Context, action: UpdateScreen.Action): String = context.getString(
        when (action) {
            UpdateScreen.Action.CheckNow -> R.string.chagai_update_action_check
            UpdateScreen.Action.UpdateNow -> R.string.chagai_update_now
            UpdateScreen.Action.Install -> R.string.chagai_update_action_install
            UpdateScreen.Action.Retry -> R.string.chagai_update_action_retry
        }
    )

    /** "Last update attempt: today, 14:41 — chagai.34: Android asked you to confirm". */
    fun lastAttempt(context: Context, last: LastAttempt): String {
        val time = DateUtils.formatDateTime(
            context,
            last.atMillis,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR,
        )
        return context.getString(R.string.chagai_update_last_attempt, time, last.version, last.result)
    }
}
