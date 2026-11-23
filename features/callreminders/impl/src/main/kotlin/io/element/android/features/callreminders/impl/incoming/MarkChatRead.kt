/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

import android.content.Context
import android.content.Intent
import timber.log.Timber

/**
 * Fork (Matrix Chat): "Open link" and "Dismiss" on a ring also **mark that chat as read** —
 * exactly what the message notification's own "Mark as read" button does: the upstream
 * `NotificationBroadcastReceiver` with `MARK_ROOM_READ_ACTION` (read receipt on the latest event,
 * public or private per Settings → "Share read receipts", and the chat's notification cleared).
 *
 * This module cannot depend on libraries/push/impl, so the receiver, its action and its extras are
 * **literals that mirror the push module** — `MarkRoomReadTest` there checks they still match.
 * The work runs in the app's coroutine scope inside that receiver (kept alive by `goAsync`), so
 * it carries on after the call screen or this receiver has finished. It is a plain broadcast:
 * nothing waits for it, so the link opens and the ring stops as quickly as before.
 */
object MarkChatRead {
    const val RECEIVER_CLASS = "io.element.android.libraries.push.impl.notifications.NotificationBroadcastReceiver"
    const val EXTRA_SESSION_ID = "sessionID"
    const val EXTRA_ROOM_ID = "roomID"

    fun action(packageName: String) = "$packageName.NotificationActions.MARK_ROOM_READ_ACTION"

    /** Null when the ring has no chat to mark (should not happen, but a ring must never crash). */
    fun intent(packageName: String, ring: IncomingRing): Intent? {
        if (ring.sessionId.isBlank() || ring.roomId.isBlank()) return null
        return Intent(action(packageName))
            .setClassName(packageName, RECEIVER_CLASS)
            .putExtra(EXTRA_SESSION_ID, ring.sessionId)
            .putExtra(EXTRA_ROOM_ID, ring.roomId)
    }

    fun send(context: Context, ring: IncomingRing?) {
        ring ?: return
        val intent = intent(context.packageName, ring) ?: return
        runCatching { context.sendBroadcast(intent) }
            .onSuccess { Timber.tag("IncomingRing").d("Marking %s as read", ring.roomId) }
            .onFailure { Timber.tag("IncomingRing").w(it, "Could not mark %s as read", ring.roomId) }
    }
}
