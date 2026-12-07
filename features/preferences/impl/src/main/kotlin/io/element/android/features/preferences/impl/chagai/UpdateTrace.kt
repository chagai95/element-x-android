/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import io.element.android.libraries.core.log.chagai.LiveLogHooks
import timber.log.Timber

/**
 * Fork (Matrix Chat, chagai.31): one greppable line per step of a self-update, in the style of
 * `PushTrace`: `UPDATETRACE step=<step> key=value …`. INFO normally (release builds write INFO and
 * above to the log files, which are shipped to his server), WARN for anything that stopped an
 * update — those also ask for an early log upload.
 *
 * Steps: `scheduled`, `check`, `auto` (the background decision, `then=`), `download-start`,
 * `download-done`, `verified`, `rejected` (`reason=`), `commit`, `result` (`status=`, `then=`),
 * `notify`, `prompt`, `failed`, `cleanup`; chagai.35: `tap` (`from=`), `verifying`, `download-end`,
 * `ready` (verified, waiting for him), `timeout` (Android did not answer), `installed` / `replaced`
 * (first start of the new version), `restore`, `dialog`.
 */
object UpdateTrace {
    private const val TAG = "UpdateTrace"

    fun info(step: String, vararg pairs: Pair<String, Any?>) = Timber.tag(TAG).i(line(step, pairs))

    fun warn(step: String, vararg pairs: Pair<String, Any?>, error: Throwable? = null) {
        Timber.tag(TAG).w(error, line(step, pairs))
        runCatching { LiveLogHooks.notable("update-failed") }
    }

    /** chagai.35: an update attempt ended (or the app is about to be replaced): ship the logs now, not at the next quarter hour. */
    fun ship(reason: String) {
        runCatching { LiveLogHooks.notable(reason) }
    }

    internal fun line(step: String, pairs: Array<out Pair<String, Any?>>): String = buildString {
        append("UPDATETRACE step=").append(step)
        pairs.forEach { (key, value) ->
            if (value != null) append(' ').append(key).append('=').append(value.toString().replace('\n', ' ').take(300))
        }
    }
}
