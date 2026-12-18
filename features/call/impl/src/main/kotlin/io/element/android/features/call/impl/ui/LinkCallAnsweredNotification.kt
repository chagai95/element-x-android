/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call.impl.ui

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.element.android.appconfig.ChagaiCallLinks
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules
import io.element.android.libraries.designsystem.utils.CommonDrawables
import timber.log.Timber

/**
 * Fork (Matrix Chat, "call link", chagai.48): **"They answered — tap to join"**, for the caller.
 *
 * When the other side answers while the caller's "Ringing…" screen is not in front (he switched apps,
 * the screen went off, he closed it), Android (10+) does not let an app open another app from the
 * background — the link would silently not open. This notification is the way in: tapping it opens the
 * call link (Jitsi app / Meet / browser). It is a full-screen-intent call notification, so on a locked
 * phone it opens the link straight away. It disappears by itself after 2 minutes.
 */
object LinkCallAnsweredNotification {
    private const val CHANNEL_ID = "chagai_call_link_answered"
    private const val NOTIFICATION_ID = 0x4C4B41 // "LKA"

    @SuppressLint("MissingPermission")
    fun show(context: Context, roomId: String, link: String) {
        runCatching {
            val nm = NotificationManagerCompat.from(context)
            nm.createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("Call answered (call link)")
                    .setDescription("The other side answered your call — tap to join the call link")
                    .build()
            )
            val open = PendingIntent.getActivity(
                context,
                roomId.hashCode(),
                ChagaiCallLinks.openIntent(context, link),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(CommonDrawables.ic_notification)
                .setContentTitle("They answered — tap to join")
                .setContentText(CallLinkRules.display(link))
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setContentIntent(open)
                .setFullScreenIntent(open, true)
                .setAutoCancel(true)
                .setTimeoutAfter(120_000)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
            Timber.tag("LinkCall").i("LINKCALL step=answered-notification-shown")
        }.onFailure { Timber.tag("LinkCall").w("LINKCALL step=answered-notification-failed err=%s", it.javaClass.simpleName) }
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
