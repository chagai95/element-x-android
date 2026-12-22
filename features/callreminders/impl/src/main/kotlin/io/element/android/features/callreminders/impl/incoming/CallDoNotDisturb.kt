/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.content.getSystemService
import io.element.android.features.callreminders.impl.notifications.CallReminderNotifications

/**
 * chagai.52: would Android's **Do Not Disturb** let a call from this app through right now?
 *
 * Before, a bridged call put up the call screen and vibrated under Do Not Disturb (the ringtone was
 * muted by the system, the screen and the vibration were not). Now the app asks first and, when
 * DND would block it, does not ring at all — the ordinary notification is left to DND as usual.
 *
 * * DND off → yes.
 * * "Total silence" / "Alarms only" → no.
 * * "Priority only" → yes when DND lets **calls from anyone** through, or when the user allowed
 *   this app's ringing channel to override DND (Settings → Notifications → that channel).
 *   Calls from starred contacts only cannot apply here: a bridged caller is not an Android contact.
 */
object CallDoNotDisturb {
    fun allowsCalls(context: Context): Boolean {
        val manager = context.getSystemService<NotificationManager>() ?: return true
        val filter = runCatching { manager.currentInterruptionFilter }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        val policy = runCatching { manager.notificationPolicy }.getOrNull()
        val channelBypasses = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && runCatching {
            listOf(CallReminderNotifications.CHANNEL_RING, IncomingRinger.CHANNEL_CALL_FALLBACK)
                .any { manager.getNotificationChannel(it)?.canBypassDnd() == true }
        }.getOrDefault(false)
        return decide(
            filter = filter,
            callsFromAnyone = policy != null &&
                (policy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_CALLS) != 0 &&
                policy.priorityCallSenders == NotificationManager.Policy.PRIORITY_SENDERS_ANY,
            channelBypassesDnd = channelBypasses,
        )
    }

    /** Pure, for the tests. [filter] is `NotificationManager.INTERRUPTION_FILTER_*`. */
    fun decide(filter: Int, callsFromAnyone: Boolean, channelBypassesDnd: Boolean): Boolean = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> callsFromAnyone || channelBypassesDnd
        NotificationManager.INTERRUPTION_FILTER_NONE, NotificationManager.INTERRUPTION_FILTER_ALARMS -> false
        else -> true // ALL, UNKNOWN: DND is off (or the phone will not say)
    }
}
