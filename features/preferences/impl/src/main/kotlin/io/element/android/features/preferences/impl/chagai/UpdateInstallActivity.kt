/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import io.element.android.features.preferences.impl.R

/**
 * Fork (Matrix Chat, chagai.31, .35): where the update notifications lead ("Downloading…",
 * "Update to X ready - tap to install", "Update to X failed"). A see-through screen with the
 * progress dialog ([UpdateProgressDialog]) on it.
 *
 * - Opened from "ready - tap to install": it starts the same verified install as "Update now" (the
 *   downloaded file is normally still in the cache, so this takes seconds). Being a visible
 *   activity is the point — Android only lets a *visible* app open its install prompt.
 * - Opened while an update runs, or after one failed: it only shows where things stand; a failure
 *   keeps its reason and a Retry button. Nothing is started twice.
 */
class UpdateInstallActivity : Activity() {
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (dialog?.isShowing != true) open()
    }

    private fun open() {
        val release = AppUpdates.knownNewerRelease(this)
        if (release == null) {
            UpdateTrace.info("prompt", "from" to "notification", "then" to "nothing-newer")
            Toast.makeText(this, R.string.chagai_update_up_to_date_toast, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val status = AppUpdates.status.value
        UpdateTrace.info("prompt", "from" to "notification", "version" to release.version, "state" to status.javaClass.simpleName)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val theme = if (night) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        dialog = UpdateProgressDialog.show(this, release, theme) { finish() }
        // A failure is shown with its reason and Retry; a running update is only watched.
        if (!status.busy && status !is UpdateStatus.InstallFailed) AppUpdates.update(this, release, from = "notification")
    }

    override fun onDestroy() {
        val shown = dialog
        dialog = null
        if (shown?.isShowing == true) runCatching { shown.dismiss() }
        super.onDestroy()
    }
}
