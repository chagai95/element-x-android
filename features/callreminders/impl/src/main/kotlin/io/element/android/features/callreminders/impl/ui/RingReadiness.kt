/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.ui

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.element.android.features.callreminders.impl.R
import io.element.android.features.callreminders.impl.notifications.CallReminderNotifications
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Text
import timber.log.Timber

/**
 * Fork (Matrix Chat): "can a call actually wake this phone?" Every item here is something Android
 * (or Xiaomi's HyperOS) can quietly withhold, and each one, missing, turns the full-screen call
 * screen into a mere banner or keeps the ring from starting with the app closed:
 *
 * - **Full-screen call screen** (Android 14+): `USE_FULL_SCREEN_INTENT` is a special access the
 *   user grants; without it the call notification never turns the screen on.
 * - **Notifications** at all.
 * - **Battery: no restrictions**: lets the push start the ring service directly and sync in Doze.
 * - **Exact alarms**: the fallback route that starts the ring when the service start is refused.
 * - **The ring's notification category** (chagai.21): the call screen is the full-screen intent of
 *   a notification on [CallReminderNotifications.CHANNEL_RING]; switched off, nothing shows.
 * - **ntfy: battery no restrictions** (chagai.21): with UnifiedPush every notification passes
 *   through the ntfy app first; asleep, it delivers late. Shown only when ntfy is installed.
 * - **Xiaomi** only: "Show on lock screen", "Display pop-up windows while running in the
 *   background" and "Autostart". Android cannot tell an app whether these are on, so it is shown
 *   as a reminder with a button straight to that page, never as an error.
 */
object RingReadiness {
    enum class Item { FullScreen, Notifications, RingChannel, Battery, NtfyBattery, ExactAlarms, Xiaomi }

    /** The UnifiedPush distributor used here (see docs/chagai/PUSH.md). */
    const val NTFY_PACKAGE = "io.heckel.ntfy"

    /** The items that are known to be missing. Xiaomi is never "known", see [isXiaomi]. */
    fun missing(context: Context): List<Item> = buildList {
        if (!canUseFullScreenIntent(context)) add(Item.FullScreen)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) add(Item.Notifications)
        if (!isRingChannelOn(context)) add(Item.RingChannel)
        if (!isIgnoringBatteryOptimizations(context)) add(Item.Battery)
        if (isInstalled(context, NTFY_PACKAGE) && !isIgnoringBatteryOptimizations(context, NTFY_PACKAGE)) add(Item.NtfyBattery)
        if (!canScheduleExactAlarms(context)) add(Item.ExactAlarms)
    }

    fun isXiaomi(): Boolean = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
        Build.BRAND.lowercase() in setOf("xiaomi", "redmi", "poco")

    fun canUseFullScreenIntent(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService<NotificationManager>()?.canUseFullScreenIntent() != false

    private fun isIgnoringBatteryOptimizations(context: Context, pkg: String = context.packageName): Boolean =
        runCatching { context.getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(pkg) == true }.getOrDefault(true)

    private fun isInstalled(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    /** Both ring channels exist only after the first ring; a channel not yet created counts as on. */
    private fun isRingChannelOn(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.getSystemService<NotificationManager>() ?: return true
        return listOf(CallReminderNotifications.CHANNEL_RING, CallReminderNotifications.CHANNEL_LOUD).all { id ->
            manager.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    private fun canScheduleExactAlarms(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService<AlarmManager>()?.canScheduleExactAlarms() != false

    /** The settings page that fixes [item], with the app's own page as the fallback. */
    @SuppressLint("BatteryLife") // Asked for explicitly by the user: the app must ring like a phone.
    fun intentFor(context: Context, item: Item): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        return when (item) {
            Item.FullScreen -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)
            } else {
                appDetails(pkg)
            }
            Item.Notifications -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            Item.RingChannel -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, CallReminderNotifications.CHANNEL_RING)
            } else {
                appDetails(pkg)
            }
            Item.Battery -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            // Another app's battery setting can only be changed on its own page.
            Item.NtfyBattery -> appDetails(Uri.parse("package:$NTFY_PACKAGE"))
            Item.ExactAlarms -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)
            } else {
                appDetails(pkg)
            }
            Item.Xiaomi -> Intent("miui.intent.action.APP_PERM_EDITOR")
                .putExtra("extra_pkgname", context.packageName)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun open(context: Context, item: Item) {
        val intent = intentFor(context, item)
        runCatching { context.startActivity(intent) }.onFailure {
            Timber.w(it, "No settings page for %s, opening the app's page", item)
            runCatching { context.startActivity(appDetails(Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    private fun appDetails(pkg: Uri) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
}

/**
 * The checklist, re-read every time the screen comes back (the user has just been to Settings).
 * With [onlyWhenSomethingIsMissing] it shows nothing while everything detectable is in place.
 */
@Composable
internal fun RingReadinessSection(onlyWhenSomethingIsMissing: Boolean) {
    val context = LocalContext.current
    var missing by remember { mutableStateOf(RingReadiness.missing(context)) }
    LifecycleResumeEffect(Unit) {
        missing = RingReadiness.missing(context)
        onPauseOrDispose {}
    }
    if (onlyWhenSomethingIsMissing && missing.isEmpty()) return
    Column {
        ListSectionHeader(title = stringResource(R.string.ring_readiness_title), hasDivider = false)
        if (missing.isEmpty()) {
            ListItem(content = { Text(stringResource(R.string.ring_readiness_all_good)) })
        }
        missing.forEach { item -> ReadinessRow(item) { RingReadiness.open(context, item) } }
        if (RingReadiness.isXiaomi()) ReadinessRow(RingReadiness.Item.Xiaomi) { RingReadiness.open(context, RingReadiness.Item.Xiaomi) }
    }
}

@Composable
private fun ReadinessRow(item: RingReadiness.Item, onClick: () -> Unit) {
    val (title, subtitle) = when (item) {
        RingReadiness.Item.FullScreen -> R.string.ring_readiness_full_screen to R.string.ring_readiness_full_screen_subtitle
        RingReadiness.Item.Notifications -> R.string.ring_readiness_notifications to R.string.ring_readiness_notifications_subtitle
        RingReadiness.Item.RingChannel -> R.string.ring_readiness_ring_channel to R.string.ring_readiness_ring_channel_subtitle
        RingReadiness.Item.Battery -> R.string.ring_readiness_battery to R.string.ring_readiness_battery_subtitle
        RingReadiness.Item.NtfyBattery -> R.string.ring_readiness_ntfy_battery to R.string.ring_readiness_ntfy_battery_subtitle
        RingReadiness.Item.ExactAlarms -> R.string.ring_readiness_alarms to R.string.ring_readiness_alarms_subtitle
        RingReadiness.Item.Xiaomi -> R.string.ring_readiness_xiaomi to R.string.ring_readiness_xiaomi_subtitle
    }
    ListItem(
        supportingContent = { Text(stringResource(subtitle)) },
        onClick = onClick,
        content = { Text(stringResource(title)) },
    )
}
