/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.element.android.features.preferences.impl.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Fork (Matrix Chat, chagai.35): what "Update now" shows instead of a toast — a small dialog that
 * follows the update step by step: a real progress bar with MB and percent while downloading,
 * "Checking the download…", "Installing…", "Android is asking you to confirm", and for every way it
 * can stop the reason in plain words with an **Install** / **Retry** button. **Hide** only closes
 * the dialog: the update goes on, the notification and the block at the bottom of Settings show
 * the same state ([UpdateScreen]).
 *
 * Plain Android views on purpose: it is opened from the main screen's pop-up and from
 * [UpdateInstallActivity], neither of which is a Compose screen of this module.
 */
object UpdateProgressDialog {
    /** One is on screen right now: the "Update available" pop-up stays away meanwhile. */
    val showing: Boolean get() = owner?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

    /** The activity the open dialog belongs to (a destroyed activity takes its dialog with it). */
    @Volatile private var owner: WeakReference<Activity>? = null

    /**
     * @param themeResId a dialog theme for callers without one of their own (the see-through
     * [UpdateInstallActivity]); 0 = the activity's.
     * @param onDismiss the dialog went away (Hide, back, or the update left nothing to show).
     */
    fun show(activity: Activity, release: AppRelease, themeResId: Int = 0, onDismiss: () -> Unit = {}): AlertDialog {
        val builder = if (themeResId != 0) AlertDialog.Builder(activity, themeResId) else AlertDialog.Builder(activity)
        val themed = builder.context
        val density = themed.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val bar = ProgressBar(themed, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val detail = TextView(themed).apply { setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small) }
        val last = TextView(themed).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
            alpha = 0.7f
        }
        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(4))
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(detail, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            addView(last, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dialog = builder
            .setTitle(activity.getString(R.string.chagai_update_dialog_title, release.shortName))
            .setView(content)
            // Listeners are set after show(): a button of an AlertDialog otherwise always closes it.
            .setPositiveButton(R.string.chagai_update_action_install, null)
            .setNegativeButton(R.string.chagai_update_action_hide, null)
            .setOnDismissListener {
                owner = null
                scope.cancel()
                onDismiss()
            }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        owner = WeakReference(activity)
        val positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener { dialog.dismiss() }

        fun render(status: UpdateStatus, lastAttempt: LastAttempt?) {
            val screen = UpdateScreen.of(status)
            if (screen.version != null) dialog.setTitle(UpdateTexts.headline(activity, screen))
            when (val b = screen.bar) {
                UpdateScreen.Bar.None -> bar.visibility = View.GONE
                UpdateScreen.Bar.Busy -> {
                    bar.visibility = View.VISIBLE
                    bar.isIndeterminate = true
                }
                is UpdateScreen.Bar.Percent -> {
                    bar.visibility = View.VISIBLE
                    bar.isIndeterminate = false
                    bar.progress = b.percent
                }
            }
            val text = when (screen.step) {
                // Nothing newer any more: it was installed, or the server no longer offers it.
                UpdateScreen.Step.UpToDate, UpdateScreen.Step.Unknown -> activity.getString(R.string.chagai_update_up_to_date_toast)
                UpdateScreen.Step.Available -> activity.getString(R.string.chagai_update_detail_available)
                else -> UpdateTexts.detail(activity, screen)
            }
            detail.text = text.orEmpty()
            detail.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
            last.text = lastAttempt?.let { UpdateTexts.lastAttempt(activity, it) }.orEmpty()
            // While it runs the line above says it all; afterwards this is the record of what happened.
            last.visibility = if (lastAttempt == null || screen.working || screen.step == UpdateScreen.Step.Confirming) View.GONE else View.VISIBLE
            val action = screen.action?.takeIf { it != UpdateScreen.Action.CheckNow }
            val target = status.release
            if (action != null && target != null) {
                positive.visibility = View.VISIBLE
                positive.text = UpdateTexts.action(activity, action)
                positive.setOnClickListener { AppUpdates.update(activity, target, from = "dialog-${action.name.lowercase()}") }
            } else {
                positive.visibility = View.GONE
            }
        }

        scope.launch {
            var status = AppUpdates.status.value
            var lastAttempt = AppUpdates.lastAttempt.value
            render(status, lastAttempt)
            launch {
                AppUpdates.status.collect {
                    status = it
                    render(status, lastAttempt)
                }
            }
            launch {
                AppUpdates.lastAttempt.collect {
                    lastAttempt = it
                    render(status, lastAttempt)
                }
            }
        }
        return dialog
    }
}
