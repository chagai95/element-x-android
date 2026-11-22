/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.api.chagai

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Fork (Matrix Chat, chagai.18): device-local settings and status of the live log shipper (the app's
 * logs go to his own server every 15 minutes, see `features/rageshake/impl/.../chagai/LiveLogs`).
 * Default **on**: this build is only ever installed on his own phones and it reports to his own server.
 */
class LiveLogsSettings(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_ENABLED, value) }

    /** Epoch millis of the last successful upload, 0 if none yet. */
    val lastSuccessAt: Long get() = prefs.getLong(KEY_LAST_OK, 0L)

    /** Short text of the last failure, null after a success. */
    val lastError: String? get() = prefs.getString(KEY_LAST_ERROR, null)

    fun recordSuccess(at: Long) = prefs.edit {
        putLong(KEY_LAST_OK, at)
        remove(KEY_LAST_ERROR)
    }

    fun recordError(text: String) = prefs.edit { putString(KEY_LAST_ERROR, text.take(200)) }

    companion object {
        const val PREFS = "chagai_live_logs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LAST_OK = "last_ok_ms"
        private const val KEY_LAST_ERROR = "last_error"
    }
}
