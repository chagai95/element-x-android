/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork (Matrix Chat, chagai.21): hands an intent to one of the app's own receivers **in-process,
 * at once**, instead of `sendBroadcast`.
 *
 * The push module cannot depend on the call-reminders module, so until chagai.20 it reached the
 * "ring like a call" code with an explicit broadcast. A broadcast goes through the system's
 * broadcast queue, and on Android 14+ a queue for a backgrounded process may be held back (normal
 * broadcasts are delayed, those to a cached process for much longer) — time added between the
 * message notification and the ring. Calling the receiver's `onReceive` directly removes the queue;
 * the receivers used here do their work synchronously (no `goAsync`), so that is all a broadcast
 * would have done.
 *
 * If the receiver class cannot be loaded (renamed without updating the literal), it falls back to
 * an explicit broadcast marked [Intent.FLAG_RECEIVER_FOREGROUND], the system's fast lane.
 */
object InProcessHandOff {
    private val receivers = ConcurrentHashMap<String, BroadcastReceiver>()

    fun deliver(context: Context, receiverClassName: String, intent: Intent) {
        intent.setClassName(context, receiverClassName)
        val receiver = runCatching {
            receivers.getOrPut(receiverClassName) {
                Class.forName(receiverClassName).getDeclaredConstructor().newInstance() as BroadcastReceiver
            }
        }.getOrNull()
        if (receiver != null) {
            val delivered = runCatching { receiver.onReceive(context.applicationContext, intent) }
                .onFailure { Timber.w(it, "In-process hand-off to %s failed", receiverClassName) }
                .isSuccess
            if (delivered) return
        }
        runCatching { context.sendBroadcast(intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)) }
            .onFailure { Timber.w(it, "Could not hand %s to %s", intent.action, receiverClassName) }
    }
}
