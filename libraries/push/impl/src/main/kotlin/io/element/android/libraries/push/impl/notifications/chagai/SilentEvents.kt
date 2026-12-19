/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import io.element.android.libraries.matrix.api.exception.NotificationResolverException

/**
 * Fork (Matrix Chat): events that must never produce a notification, although the homeserver pushes them.
 *
 * A poll *answer* (`org.matrix.msc3381.poll.response`, one per vote, bridged from WhatsApp groups)
 * is pushed whenever the room is set to "all messages" (a room push rule matches every event type).
 * The Rust SDK cannot turn it into a notification ("Unsupported Event Type: '…poll.response'"), so
 * upstream showed the generic "You have 1 new message." fallback: no chat, no text, no buttons.
 * Those failures are turned into [NotificationResolverException.EventFilteredOut], i.e. nothing is
 * shown. Same for a poll being closed. A *new* poll (`poll.start`) is untouched and notifies with
 * its question.
 */
object SilentEvents {
    // The SDK quoted the type with ' up to chagai.4x and with " since its 2026-12 update: accept both.
    private val UNSUPPORTED = Regex("""Unsupported Event Type: ['"]([^'"]+)['"]""")
    private val SILENT_TYPES = setOf(
        "org.matrix.msc3381.poll.response",
        "m.poll.response",
        "org.matrix.msc3381.poll.end",
        "m.poll.end",
    )

    fun isSilent(errorMessage: String?): Boolean {
        val type = errorMessage?.let { UNSUPPORTED.find(it) }?.groupValues?.get(1) ?: return false
        return type in SILENT_TYPES
    }

    fun <T> filter(result: Result<T>): Result<T> {
        val error = result.exceptionOrNull() ?: return result
        return if (isSilent(error.message)) Result.failure(NotificationResolverException.EventFilteredOut) else result
    }
}
