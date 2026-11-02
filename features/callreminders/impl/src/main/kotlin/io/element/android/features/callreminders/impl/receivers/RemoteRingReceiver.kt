/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.element.android.features.callreminders.impl.remote.RemoteRing
import timber.log.Timber

/**
 * The push pipeline's way into [RemoteRing].
 *
 * The push code lives in `libraries/push/impl`, which must not depend on a feature module, so it
 * hands ring-shaped events over as an explicit broadcast instead of a call. The class name and
 * extras below are therefore written out as string literals on the sending side
 * (`DefaultOnNotifiableEventReceived`) — **change one and you must change the other.**
 *
 * Not exported: only this app's own push pipeline sends it. The sync path
 * ([io.element.android.features.callreminders.impl.session.DefaultCallReminderSessionObserver])
 * calls [RemoteRing.handle] directly and never comes through here.
 */
class RemoteRingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val body = intent.getStringExtra(EXTRA_BODY) ?: return
        val roomId = intent.getStringExtra(EXTRA_ROOM_ID) ?: return
        val senderId = intent.getStringExtra(EXTRA_SENDER_ID) ?: return
        val sessionUserId = intent.getStringExtra(EXTRA_SESSION_USER_ID) ?: return
        val outcome = RemoteRing.handle(
            context = context,
            body = body,
            roomId = roomId,
            senderId = senderId,
            sessionUserId = sessionUserId,
        )
        Timber.tag("RemoteRing").d("Ring over push: %s", outcome)
    }

    companion object {
        const val ACTION = "website.chagai.matrixchat.REMOTE_RING"
        const val EXTRA_BODY = "body"
        const val EXTRA_ROOM_ID = "room_id"
        const val EXTRA_SENDER_ID = "sender_id"
        const val EXTRA_SESSION_USER_ID = "session_user_id"
    }
}
