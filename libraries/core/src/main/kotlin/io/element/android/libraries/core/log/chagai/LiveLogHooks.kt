/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.core.log.chagai

/**
 * Fork (Matrix Chat): the one shared seam between modules that notice trouble (push, notifications)
 * and the live log shipper (`features/rageshake/impl/.../chagai/LiveLogs`), which uploads the app's
 * logs to his own server. Modules here cannot see each other, so the shipper installs itself at
 * process start and everyone else only calls [notable].
 */
object LiveLogHooks {
    /** Set by the shipper. Receives a short reason ("push-dropped: …", "crash", …). */
    @Volatile
    var onNotable: (reason: String) -> Unit = {}

    /** Something worth looking at happened: ship the logs soon (the shipper throttles). */
    fun notable(reason: String) {
        runCatching { onNotable(reason) }
    }
}
