/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.factories.action

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import io.element.android.appconfig.ChagaiConfig
import io.element.android.libraries.push.impl.R
import io.element.android.libraries.push.impl.notifications.chagai.OpenLinkActivity
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent

/**
 * Fork (Matrix Chat): an **Open link** button on notifications from [ChagaiConfig.LINK_ACTION_SENDERS]
 * — the website's callbot — that opens the call link of the newest such message in the browser.
 *
 * An activity PendingIntent ([OpenLinkActivity]: opens the link, then marks the chat read), not a
 * broadcast: Android 12+ drops activity starts routed through a receiver from a notification tap.
 */
object OpenLinkActionFactory {
    fun create(context: Context, events: List<NotifiableMessageEvent>): NotificationCompat.Action? {
        val event = events.lastOrNull { it.senderId.value in ChagaiConfig.LINK_ACTION_SENDERS && it.linkUrl != null } ?: return null
        val url = event.linkUrl ?: return null
        // Opens the link and marks the chat read (chagai.23), see OpenLinkActivity.
        val intent = OpenLinkActivity.intent(context, url, event.sessionId.value, event.roomId.value, event.eventId.value)
        val pendingIntent = PendingIntent.getActivity(
            context,
            event.eventId.value.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(0, context.getString(R.string.chagai_notification_action_open_link), pendingIntent)
            .setShowsUserInterface(true)
            .build()
    }
}
