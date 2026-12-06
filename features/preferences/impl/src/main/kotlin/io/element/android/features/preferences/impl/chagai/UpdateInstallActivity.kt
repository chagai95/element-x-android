/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import io.element.android.features.preferences.impl.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Fork (Matrix Chat, chagai.31): where the "Update to X ready - tap to install" notification
 * leads. A see-through screen with one small dialog: it starts the same verified install as
 * "Update now" (the downloaded file is normally still in the cache, so this takes seconds) and
 * stays visible until Android's own install prompt is on top — Android only lets a *visible* app
 * open that prompt. Closes itself once the prompt is up; on failure it says why.
 */
class UpdateInstallActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val release = AppUpdates.knownNewerRelease(this)
        if (release == null) {
            UpdateTrace.info("prompt", "from" to "notification", "then" to "nothing-newer")
            Toast.makeText(this, R.string.chagai_update_up_to_date_toast, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        UpdateTrace.info("prompt", "from" to "notification", "version" to release.version)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val theme = if (night) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        val shown = AlertDialog.Builder(this, theme)
            .setTitle(getString(R.string.chagai_update_dialog_title, release.shortName))
            .setMessage(getString(R.string.chagai_update_preparing))
            .setNegativeButton(R.string.chagai_update_close) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
        dialog = shown
        var started = false
        scope.launch {
            AppUpdates.status.collect { status ->
                when (status) {
                    is UpdateStatus.Downloading -> {
                        started = true
                        shown.setMessage(getString(R.string.chagai_update_downloading_line, status.percent))
                    }
                    is UpdateStatus.Installing -> {
                        started = true
                        shown.setMessage(getString(R.string.chagai_update_installing_line, status.release.shortName))
                    }
                    is UpdateStatus.InstallFailed -> if (started) {
                        shown.setMessage(getString(R.string.chagai_update_failed) + "\n" + status.message)
                    }
                    // Android's prompt has been opened (or he cancelled it there): nothing left to show.
                    is UpdateStatus.Available -> if (started) finish()
                    else -> Unit
                }
            }
        }
        AppUpdates.update(this, release)
    }

    override fun onDestroy() {
        scope.cancel()
        dialog?.dismiss()
        super.onDestroy()
    }
}
