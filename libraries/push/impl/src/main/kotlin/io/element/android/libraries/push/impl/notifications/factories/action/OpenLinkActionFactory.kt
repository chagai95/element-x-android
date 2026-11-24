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
    /** Which message's link the button opens, and how. */
    data class Target(val event: NotifiableMessageEvent, val url: String, val isInstagram: Boolean)

    /**
     * The callbot's call link wins; otherwise the newest message carrying an Instagram post/reel
     * link (any room). Null = no button.
     */
    fun pick(events: List<NotifiableMessageEvent>): Target? {
        events.lastOrNull { it.senderId.value in ChagaiConfig.LINK_ACTION_SENDERS && it.linkUrl != null }
            ?.let { return Target(it, it.linkUrl!!, isInstagram = false) }
        return events.lastOrNull { it.instagramUrl != null }?.let { Target(it, it.instagramUrl!!, isInstagram = true) }
    }

    fun create(context: Context, events: List<NotifiableMessageEvent>): NotificationCompat.Action? {
        val (event, url, isInstagram) = pick(events) ?: return null
        // Opens the link and marks the chat read (chagai.23), see OpenLinkActivity.
        val intent = OpenLinkActivity.intent(context, url, event.sessionId.value, event.roomId.value, event.eventId.value, plainView = isInstagram)
        val pendingIntent = PendingIntent.getActivity(
            context,
            event.eventId.value.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val label = if (isInstagram) R.string.chagai_notification_action_open_reel_link else R.string.chagai_notification_action_open_link
        return NotificationCompat.Action.Builder(0, context.getString(label), pendingIntent)
            .setShowsUserInterface(true)
            .build()
    }
}
