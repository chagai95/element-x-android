/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import io.element.android.appconfig.ChagaiCallLinks
import androidx.core.net.toUri
import io.element.android.libraries.push.impl.notifications.NotificationBroadcastReceiver
import timber.log.Timber

/**
 * Fork (Matrix Chat): the callbot notification's **Open call** button (was "Open link" until
 * chagai.24). Invisible (translucent, no history): opens the call at once — in his Jitsi app
 * (`org.jitsi.meet.chagai`), else the stock Jitsi app, else the browser, see
 * [ChagaiCallLinks.openIntent] — then hands "mark this chat read" to the upstream
 * `NotificationBroadcastReceiver` (MARK_ROOM_READ — the notification's own "Mark as read":
 * read receipt per the public/private setting, notification cleared), and closes.
 *
 * An activity rather than a broadcast because Android 12+ drops activity starts from a receiver
 * reached from a notification ("trampolines"); an activity may start the browser itself.
 */
class OpenLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url != null) {
            // plain = an ordinary VIEW (Instagram app if installed, else browser); else the Jitsi-app route.
            val open = if (intent.getBooleanExtra(EXTRA_PLAIN, false)) viewIntent(url) else ChagaiCallLinks.openIntent(this, url)
            runCatching { startActivity(open) }
                .recoverCatching { if (open.`package` != null) startActivity(viewIntent(url)) else throw it }
                .onSuccess { Timber.tag("IncomingRing").i("Open link: %s", open.`package` ?: "default app") }
                .onFailure { Timber.w(it, "Nothing could open the link") }
        }
        markRoomReadIntent(packageName, intent?.getStringExtra(EXTRA_SESSION_ID), intent?.getStringExtra(EXTRA_ROOM_ID))
            ?.let { runCatching { sendBroadcast(it) }.onFailure { e -> Timber.w(e, "Could not mark the chat read") } }
        finish()
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_SESSION_ID = "session_id"
        private const val EXTRA_ROOM_ID = "room_id"
        private const val EXTRA_PLAIN = "plain_view"

        fun intent(context: Context, url: String, sessionId: String, roomId: String, eventId: String, plainView: Boolean = false): Intent =
            Intent(context, OpenLinkActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_PLAIN, plainView)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_ROOM_ID, roomId)
                // Distinct per message, so two notifications' PendingIntents never overwrite each other.
                .setData(Uri.parse("matrixchat://open-link/${Uri.encode(eventId)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        fun viewIntent(url: String): Intent = Intent(Intent.ACTION_VIEW, url.toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * Same action and extras as upstream `MarkAsReadActionFactory` (the action id is
         * `NotificationActionIds.markRoomRead`: application id = package name). The call screen
         * in features/callreminders sends the same broadcast with literals (`MarkChatRead`).
         */
        fun markRoomReadIntent(packageName: String, sessionId: String?, roomId: String?): Intent? {
            if (sessionId.isNullOrBlank() || roomId.isNullOrBlank()) return null
            return Intent("$packageName.NotificationActions.MARK_ROOM_READ_ACTION")
                .setClassName(packageName, NotificationBroadcastReceiver::class.java.name)
                .putExtra(NotificationBroadcastReceiver.KEY_SESSION_ID, sessionId)
                .putExtra(NotificationBroadcastReceiver.KEY_ROOM_ID, roomId)
        }
    }
}
