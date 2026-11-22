/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

import android.app.Activity
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import io.element.android.appconfig.ChagaiConfig
import io.element.android.features.callreminders.api.ringmode.RoomRingModes
import io.element.android.features.callreminders.impl.R
import io.element.android.features.callreminders.impl.notifications.CallReminderNotifications
import io.element.android.features.callreminders.impl.remote.RemoteRingLedger
import io.element.android.features.callreminders.impl.ring.AlarmRingService
import io.element.android.features.callreminders.impl.ui.IncomingRingActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import io.element.android.libraries.designsystem.R as DesignR

/**
 * Runs one "ring like a call": starts the sound, puts the call screen up, and takes both down
 * again — on Open link, on Dismiss, or after [io.element.android.features.callreminders.api.ringmode.RoomRingModes.RING_SECONDS].
 *
 * ### Getting the ring started from a push
 *
 * The sound lives in [AlarmRingService], the same foreground service the call reminders ring
 * through. Android 12+ refuses to start a foreground service from the background unless an
 * exemption applies, and a UnifiedPush message (unlike a high-priority FCM one) is not an
 * exemption. An **exact alarm is**. So: try the service directly (works whenever an exemption
 * applies — battery optimisation off, a high-priority FCM push, the app visible); if the system
 * refuses, arm an alarm-clock alarm for "now" and start it from there; and if even that fails,
 * post the ring notification on the loud channel so it still rings, just less loudly.
 *
 * The *screen* is the notification's full-screen intent (the only way an app in the background
 * may show an activity), backed by a direct start that works when the app is in front.
 */
object IncomingRinger {
    const val RING_NOTIFICATION_ID = 921_001
    private const val MISSED_NOTIFICATION_ID_BASE = 921_100
    const val CHANNEL_MISSED = "incoming_ring_missed"
    private const val LEDGER_PREFIX = "msg-"
    private const val TRAMPOLINE_DELAY_MILLIS = 150L

    sealed interface State {
        data object Idle : State
        data class Ringing(val ring: IncomingRing) : State
        data class Ended(val ringId: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    // -------------------------------------------------------------------------------------------
    // start / stop
    // -------------------------------------------------------------------------------------------

    /** Ring for [ring], once per event id however many times it is delivered. */
    fun start(context: Context, ring: IncomingRing, dedupe: Boolean = true) {
        if (dedupe && !RemoteRingLedger.get(context).claim(LEDGER_PREFIX + ring.id)) {
            Timber.tag(TAG).d("Already rang for %s", ring.id)
            return
        }
        _state.value = State.Ringing(ring)
        if (!AlarmRingService.ringIncoming(context, ring)) {
            Timber.tag(TAG).i("Ring service refused from the background; going through an exact alarm")
            if (!armTrampoline(context, ring)) showFallback(context, ring)
        }
        // Works when the app is in front; from the background the full-screen intent does it.
        runCatching { context.startActivity(IncomingRingActivity.intent(context, ring)) }
            .onFailure { Timber.tag(TAG).d(it, "Could not start the call screen directly") }
    }

    /** Called from the exact-alarm trampoline, where a foreground-service start is allowed. */
    fun startFromAlarm(context: Context, ring: IncomingRing) {
        if ((state.value as? State.Ringing)?.ring?.id != ring.id) {
            // Dismissed in the 150 ms between arming and firing, or a stale alarm: do nothing.
            if (state.value is State.Ended) return
            _state.value = State.Ringing(ring)
        }
        if (!AlarmRingService.ringIncoming(context, ring)) showFallback(context, ring)
    }

    /** Stop ringing and take the call screen and its notification down. */
    fun stop(context: Context) {
        val ringing = (state.value as? State.Ringing)?.ring
        AlarmRingService.stopIncoming(context)
        NotificationManagerCompat.from(context).cancel(RING_NOTIFICATION_ID)
        _state.value = ringing?.let { State.Ended(it.id) } ?: State.Idle
    }

    /** Nobody answered: stop, and leave a quiet notification behind that still offers the link. */
    fun onTimedOut(context: Context, ring: IncomingRing) {
        NotificationManagerCompat.from(context).cancel(RING_NOTIFICATION_ID)
        showMissed(context, ring)
        _state.value = State.Ended(ring.id)
    }

    private fun armTrampoline(context: Context, ring: IncomingRing): Boolean {
        val manager = context.getSystemService<AlarmManager>() ?: return false
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
        if (!canExact) return false
        val fire = PendingIntent.getBroadcast(
            context,
            ring.id.hashCode(),
            ring.writeTo(Intent(context, IncomingRingReceiver::class.java).setAction(IncomingRingReceiver.ACTION_RING_NOW)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val show = PendingIntent.getActivity(
            context,
            ring.id.hashCode(),
            IncomingRingActivity.intent(context, ring),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return runCatching {
            // setAlarmClock, not setExact: it is never deferred by Doze and is the strongest of
            // the exemptions from the background foreground-service-start rule.
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(System.currentTimeMillis() + TRAMPOLINE_DELAY_MILLIS, show), fire)
            true
        }.getOrElse {
            Timber.tag(TAG).w(it, "Could not arm the ring trampoline")
            false
        }
    }

    // -------------------------------------------------------------------------------------------
    // what the user can do
    // -------------------------------------------------------------------------------------------

    /**
     * Opens the link (or the bridged app) and stops ringing. Over the lock screen the keyguard is
     * asked to go away first, so the browser does not open behind it, invisible.
     */
    fun performPrimary(activity: Activity, ring: IncomingRing, onDone: () -> Unit) {
        stop(activity)
        val launch = primaryIntent(activity, ring)
        if (launch == null) {
            if (ring.bridge != null) {
                android.widget.Toast.makeText(
                    activity,
                    activity.getString(R.string.incoming_ring_app_missing, ring.bridge.displayName),
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
            onDone()
            return
        }
        val go = {
            runCatching { activity.startActivity(launch) }.onFailure { Timber.tag(TAG).w(it, "Nothing could open %s", launch) }
            onDone()
        }
        val keyguard = activity.getSystemService<KeyguardManager>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && keyguard?.isKeyguardLocked == true) {
            keyguard.requestDismissKeyguard(
                activity,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = go()
                    override fun onDismissCancelled() = onDone()
                    override fun onDismissError() = go()
                },
            )
        } else {
            go()
        }
    }

    fun primaryIntent(context: Context, ring: IncomingRing): Intent? {
        val business = RoomRingModes.get(context).whatsAppBusiness
        val installed = { pkg: String -> context.packageManager.getLaunchIntentForPackage(pkg) }
        ring.linkUrl?.let { url ->
            return Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply {
                    // A WhatsApp link goes to the chosen WhatsApp, not to whichever one Android picks.
                    if (Bridge.isWhatsAppLink(url)) {
                        Bridge.WhatsApp.packagesInOrder(business).firstOrNull { installed(it) != null }?.let(::setPackage)
                    }
                }
        }
        val bridge = ring.bridge ?: return null
        return bridge.packagesInOrder(business).firstNotNullOfOrNull(installed)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    // -------------------------------------------------------------------------------------------
    // wording
    // -------------------------------------------------------------------------------------------

    fun title(context: Context, ring: IncomingRing): String = when (ring.kind) {
        IncomingRing.Kind.WebsiteVisitor -> context.getString(R.string.incoming_ring_website_title, ChagaiConfig.WEBSITE_HOST)
        IncomingRing.Kind.ChatMessage -> ring.senderName ?: ring.roomName ?: context.getString(R.string.incoming_ring_someone)
        IncomingRing.Kind.BridgedCall -> ring.senderName ?: ring.roomName ?: context.getString(R.string.incoming_ring_someone)
    }

    fun subtitle(context: Context, ring: IncomingRing): String = when (ring.kind) {
        IncomingRing.Kind.WebsiteVisitor -> context.getString(R.string.incoming_ring_website_subtitle)
        IncomingRing.Kind.ChatMessage -> ring.body?.take(MAX_BODY_CHARS).orEmpty()
        IncomingRing.Kind.BridgedCall -> context.getString(
            R.string.incoming_ring_bridged_subtitle,
            ring.bridge?.displayName ?: context.getString(R.string.incoming_ring_other_app),
        )
    }

    fun primaryLabel(context: Context, ring: IncomingRing): String? = when {
        ring.linkUrl != null -> context.getString(R.string.incoming_ring_action_open_link)
        ring.bridge != null -> context.getString(R.string.incoming_ring_action_open_app, ring.bridge.displayName)
        else -> null
    }

    // -------------------------------------------------------------------------------------------
    // notifications
    // -------------------------------------------------------------------------------------------

    /**
     * The ringing notification: the full-screen intent that raises the call screen over the lock
     * screen, plus the same two choices as buttons. Posted on the call reminders' silent ring
     * channel because [AlarmRingService] plays the sound ([silent] = true); on the fallback path
     * it goes on the loud channel and rings by itself, insistently.
     */
    fun buildRingNotification(context: Context, ring: IncomingRing, silent: Boolean = true): Notification {
        CallReminderNotifications.ensureChannels(context)
        val screen = PendingIntent.getActivity(
            context,
            ring.id.hashCode(),
            IncomingRingActivity.intent(context, ring),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(
            context,
            if (silent) CallReminderNotifications.CHANNEL_RING else CallReminderNotifications.CHANNEL_LOUD,
        )
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentTitle(title(context, ring))
            .setContentText(subtitle(context, ring))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setColor(BRAND_GREEN)
            .setColorized(true)
            .setTimeoutAfter(RING_TIMEOUT_GRACE_MILLIS)
        // NOT setSilent(): see CallReminderNotifications — it suppresses the full-screen intent.
        if (silent) builder.setSound(null).setVibrate(null).setDefaults(0)

        primaryLabel(context, ring)?.let { label ->
            builder.addAction(
                0,
                label,
                PendingIntent.getActivity(
                    context,
                    ring.id.hashCode() + 1,
                    IncomingRingActivity.intent(context, ring, performPrimary = true),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        builder.addAction(0, context.getString(R.string.incoming_ring_action_dismiss), IncomingRingReceiver.dismissIntent(context, ring))
        val notification = builder.build()
        if (!silent) notification.flags = notification.flags or Notification.FLAG_INSISTENT
        return notification
    }

    private fun showFallback(context: Context, ring: IncomingRing) {
        runCatching {
            NotificationManagerCompat.from(context).notify(RING_NOTIFICATION_ID, buildRingNotification(context, ring, silent = false))
        }.onFailure { Timber.tag(TAG).e(it, "Could not post the ring notification") }
    }

    /** What is left after an unanswered ring: quiet, tappable, and still carrying the link. */
    fun showMissed(context: Context, ring: IncomingRing) {
        ensureMissedChannel(context)
        val primary = primaryIntent(context, ring)
        val builder = NotificationCompat.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentTitle(context.getString(R.string.incoming_ring_missed_title, title(context, ring)))
            .setContentText(subtitle(context, ring))
            .setWhen(ring.receivedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setColor(BRAND_GREEN)
        if (primary != null) {
            val open = PendingIntent.getActivity(
                context,
                ring.id.hashCode() + 2,
                primary,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(open)
            primaryLabel(context, ring)?.let { builder.addAction(0, it, open) }
        } else {
            builder.setContentIntent(openChatIntent(context, ring))
        }
        runCatching {
            NotificationManagerCompat.from(context).notify(MISSED_NOTIFICATION_ID_BASE + (ring.id.hashCode() and 0xFF), builder.build())
        }.onFailure { Timber.tag(TAG).d(it, "Could not post the missed-ring notification") }
    }

    fun openChatIntent(context: Context, ring: IncomingRing): PendingIntent = PendingIntent.getActivity(
        context,
        ring.id.hashCode() + 3,
        Intent(Intent.ACTION_VIEW, Uri.parse("matrixchat://open/${Uri.encode(ring.sessionId)}/${Uri.encode(ring.roomId)}"))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureMissedChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_MISSED) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MISSED, context.getString(R.string.incoming_ring_channel_missed), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.incoming_ring_channel_missed_description)
                // The ring has just been going for 40 seconds; the leftover needs no sound of its own.
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    private const val TAG = "IncomingRing"
    private const val MAX_BODY_CHARS = 280
    private const val BRAND_GREEN = 0xFF0DBD8B.toInt()

    /** The ring notification removes itself even if every other path failed. */
    private const val RING_TIMEOUT_GRACE_MILLIS = 120_000L
}
