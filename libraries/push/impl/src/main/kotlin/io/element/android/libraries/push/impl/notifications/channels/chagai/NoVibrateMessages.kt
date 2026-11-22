/*
 * Copyright 2026 Chagai (Matrix Chat fork of Element X).
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications.channels.chagai

import android.app.NotificationChannel
import android.media.AudioAttributes
import android.net.Uri
import androidx.core.app.NotificationManagerCompat

/**
 * Fork (Matrix Chat, chagai.18): message notifications come with sound and heads-up but
 * **without vibration**. Calls (the call channels, the call-reminder ring service and the
 * incoming-call screen) are untouched and keep ringing and vibrating.
 *
 * Android channels are immutable once created (an app can never switch vibration off on an
 * existing channel, and re-creating a deleted id brings its old settings back), so the noisy
 * message channel moves to a **new id** ([NOISY_BASE]); the upstream `…_V2` family is deleted on
 * first start. What the user had chosen on the old channel in Android's settings (importance,
 * i.e. "pop on screen", and the tone) is carried over to the new one, so nothing else changes.
 * If he wants vibration back, Android's channel settings for "Noisy notifications" can switch
 * it on again and that choice then sticks (it is on the new channel).
 */
object NoVibrateMessages {
    /** New base id of the noisy message channel (versioned with `_v<n>` like upstream's). */
    const val NOISY_BASE = "CHAGAI_NOISY_NOTIFICATION_CHANNEL_ID_NOVIBRATE"

    /** Upstream's base id, used by every Matrix Chat up to chagai.17. */
    const val LEGACY_NOISY_BASE = "DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2"

    fun isLegacyNoisy(id: String): Boolean =
        id == LEGACY_NOISY_BASE || id.startsWith("${LEGACY_NOISY_BASE}_v")

    /** What the user had set on the old channel and that the new one keeps. */
    data class Carried(
        val importance: Int?,
        val sound: Uri?,
        val audioAttributes: AudioAttributes?,
    )

    /**
     * The importance worth keeping: anything the user can pick that still shows the
     * notification (LOW … MAX). NONE (blocked) and UNSPECIFIED are ignored, the default applies.
     */
    fun importanceToKeep(importance: Int): Int? =
        importance.takeIf { it in NotificationManagerCompat.IMPORTANCE_LOW..NotificationManagerCompat.IMPORTANCE_MAX }

    /** Picks the newest-looking legacy channel among [channels] and reads what to keep. */
    fun carriedFrom(channels: List<NotificationChannel>): Carried? {
        val legacy = channels.filter { isLegacyNoisy(it.id) }.maxByOrNull { versionOf(it.id) } ?: return null
        return Carried(
            importance = importanceToKeep(legacy.importance),
            sound = legacy.sound,
            audioAttributes = legacy.audioAttributes,
        )
    }

    /** Deletes every legacy (vibrating) noisy channel; returns the ids deleted. */
    fun deleteLegacy(notificationManager: NotificationManagerCompat, channels: List<NotificationChannel>): List<String> {
        val ids = channels.map { it.id }.filter(::isLegacyNoisy)
        ids.forEach { notificationManager.deleteNotificationChannel(it) }
        return ids
    }

    internal fun versionOf(id: String): Int =
        id.substringAfterLast("_v", missingDelimiterValue = "").toIntOrNull() ?: 0
}
