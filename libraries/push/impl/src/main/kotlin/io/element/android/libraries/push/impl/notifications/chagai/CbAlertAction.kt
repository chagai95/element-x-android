/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.content.Context
import androidx.core.app.NotificationCompat
import io.element.android.features.cbmod.api.notification.CbAlerts
import io.element.android.features.cbmod.api.notification.CbModNotifications
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent

/**
 * Fork (Matrix Chat): a message in the "🚨 Connect Bern spam alerts" room carries a structured
 * alert; [withCbAlert] finds it while the notification is resolved (only for that room, see
 * [CbAlerts.find]) and [CbAlertAction] turns the newest one into the notification's
 * "Remove from all groups + delete" button. The feature itself is `features/cbmod`.
 */
internal suspend fun NotifiableMessageEvent.withCbAlert(context: Context): NotifiableMessageEvent {
    if (outGoingMessage) return this
    val alert = CbAlerts.find(context, roomId.value, eventId.value, roomName) ?: return this
    return copy(cbAlert = alert)
}

internal object CbAlertAction {
    fun create(context: Context, events: List<NotifiableMessageEvent>): NotificationCompat.Action? {
        val alert = events.lastOrNull { it.cbAlert != null && !it.isRedacted }?.cbAlert ?: return null
        return CbModNotifications.alertAction(context, alert)
    }
}
