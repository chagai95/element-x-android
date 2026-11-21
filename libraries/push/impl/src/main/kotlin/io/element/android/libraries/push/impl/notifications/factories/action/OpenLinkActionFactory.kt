/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.factories.action

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import io.element.android.appconfig.ChagaiConfig
import io.element.android.libraries.push.impl.R
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent

/**
 * Fork (Matrix Chat): an **Open link** button on notifications from [ChagaiConfig.LINK_ACTION_SENDERS]
 * — the website's callbot — that opens the call link of the newest such message in the browser.
 *
 * A direct activity PendingIntent (ACTION_VIEW), not a broadcast: Android 12+ drops activity
 * starts routed through a receiver from a notification tap ("trampolines").
 */
object OpenLinkActionFactory {
    fun create(context: Context, events: List<NotifiableMessageEvent>): NotificationCompat.Action? {
        val event = events.lastOrNull { it.senderId.value in ChagaiConfig.LINK_ACTION_SENDERS && it.linkUrl != null } ?: return null
        val url = event.linkUrl ?: return null
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
