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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import io.element.android.appconfig.ChagaiCallLinks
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

    /**
     * Set while "Open …" was tapped on a locked phone and the lock screen has not answered yet (see
     * [IncomingRingUnlock]). The ring itself stays [State.Ringing] all the while, so nothing that
     * reads [state] — the 40-second limit, follow-ups, the call screen closing on [State.Ended] —
     * behaves any differently; the call screen only shows "Unlock to open …" and the tone pauses.
     */
    private val _unlockWait = MutableStateFlow<IncomingRingUnlock.Wait?>(null)
    val unlockWait: StateFlow<IncomingRingUnlock.Wait?> = _unlockWait.asStateFlow()
    private var nextUnlockToken = 1L
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    // -------------------------------------------------------------------------------------------
    // start / stop
    // -------------------------------------------------------------------------------------------

    // -------------------------------------------------------------------------------------------
    // timing (PUSHTRACE kind=ring …, shipped with the live logs) and the early ring
    // -------------------------------------------------------------------------------------------

    /** When each recent push arrived, by event id: the clock every later ring step is measured on. */
    private val pushTimes = object : LinkedHashMap<String, Long>(16, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 64
    }

    /**
     * Records a push and returns how many *other* pushes arrived in the last
     * [IncomingRingDecider.BURST_WINDOW_MILLIS] (a burst = an offline backlog being replayed).
     */
    @Synchronized
    fun notePush(eventId: String, nowMillis: Long): Int {
        val recent = pushTimes.values.count { nowMillis - it in 0..IncomingRingDecider.BURST_WINDOW_MILLIS }
        pushTimes.putIfAbsent(eventId, nowMillis)
        return recent
    }

    @Synchronized
    private fun sincePush(eventId: String): Long? = pushTimes[eventId]?.let { System.currentTimeMillis() - it }

    /** One greppable line per ring step, `ms` = time since that event's push arrived on the phone. */
    fun trace(step: String, ring: IncomingRing, extra: String = "") {
        val since = sincePush(ring.id)?.toString() ?: "?"
        val age = ring.receivedAtMillis.takeIf { it > 0 }?.let { System.currentTimeMillis() - it }?.toString() ?: "?"
        Timber.tag(TAG).i("PUSHTRACE kind=ring step=%s event=%s room=%s ringKind=%s early=%b msSincePush=%s msSinceSent=%s%s",
            step, ring.id, ring.roomId, ring.kind.name, ring.early, since, age, if (extra.isEmpty()) "" else " $extra")
    }

    /** The ring now going for [eventId] (early or not), if any. */
    fun current(eventId: String): IncomingRing? = (state.value as? State.Ringing)?.ring?.takeIf { it.id == eventId }

    // -------------------------------------------------------------------------------------------
    // follow-ups: a second message in a chat that is already ringing (see IncomingRingDecider.absorb)
    // -------------------------------------------------------------------------------------------

    /** Event ids folded into the ring that is going (follow-up id → ring id). Cleared when it ends. */
    private val absorbed = mutableMapOf<String, String>()

    /** When he last answered or dismissed a ring, per chat (see IncomingRingDecider.isQuietAfterHandled). */
    private val handledAt = mutableMapOf<String, Long>()

    @Synchronized
    private fun absorbedInto(eventId: String): IncomingRing? {
        val ringId = absorbed[eventId] ?: return null
        return current(ringId)
    }

    /** Is [eventId] a follow-up folded into the ring that is going? */
    @Synchronized
    fun isFollowUp(eventId: String): Boolean = absorbedInto(eventId) != null

    /** The fetched message of a follow-up: add its text/link to the ring (never removes one). */
    fun applyFollowUp(context: Context, eventId: String, decided: IncomingRing?) {
        val ring = synchronized(this) { absorbedInto(eventId) } ?: return
        if (decided == null) return // not a ringing message after all: the ring carries on as it was
        update(context, IncomingRingDecider.absorb(ring, decided), "follow-up-refined")
    }

    @Synchronized
    private fun noteHandled(ring: IncomingRing) {
        handledAt[IncomingRingDecider.callerKey(ring)] = System.currentTimeMillis()
    }

    @Synchronized
    private fun handledAtFor(ring: IncomingRing): Long? = handledAt[IncomingRingDecider.callerKey(ring)]

    // -------------------------------------------------------------------------------------------
    // the hard time limit, and silencing (chagai.34)
    // -------------------------------------------------------------------------------------------

    /**
     * The ring is being rung by the insistent *notification* (the service could not be started),
     * not by [AlarmRingService]. Then there is no service to stop, pause or time out: this object
     * does all three itself by re-posting or cancelling the notification.
     */
    @Volatile
    private var ringsByNotification = false

    /** He silenced this ring (a volume key): a cancelled unlock must not bring the sound back. */
    @Volatile
    private var silencedByUser = false

    /**
     * **Every ring ends.** The service has its own 40-second timer, but that timer dies with the
     * service — and the service is stopped by a volume key, and never started at all on the
     * fallback path. So the limit is also kept here, on the main thread, for every ring: when it
     * runs out and that ring is still going, everything is taken down and "Missed" is posted.
     * A ring that ended any other way finds nothing to do.
     */
    private fun armDeadline(context: Context, ringId: String) {
        val appContext = context.applicationContext
        mainHandler.postDelayed(
            {
                val going = current(ringId) ?: return@postDelayed
                trace("deadline", going, "why=still-ringing-after-${RoomRingModes.RING_SECONDS}s")
                AlarmRingService.stopIncoming(appContext)
                onTimedOut(appContext, going)
            },
            RoomRingModes.RING_SECONDS * 1_000L + DEADLINE_GRACE_MILLIS,
        )
    }

    /** A volume key: the noise stops, the call screen, its buttons and the time limit stay. */
    fun silence(context: Context) {
        val ring = (state.value as? State.Ringing)?.ring ?: return
        silencedByUser = true
        pauseSound(context, ring)
        trace("silenced", ring, "by=volume-key")
    }

    /** Sound off, everything else kept — whichever of the service and the notification is ringing. */
    private fun pauseSound(context: Context, ring: IncomingRing) {
        if (ringsByNotification) {
            // Re-posted on the silent channel: the same notification, buttons and all, without noise.
            runCatching {
                NotificationManagerCompat.from(context).notify(RING_NOTIFICATION_ID, buildRingNotification(context, ring, silent = true))
            }
        } else {
            AlarmRingService.pauseIncoming(context)
        }
    }

    private fun resumeSound(context: Context, ring: IncomingRing) {
        if (silencedByUser) return
        if (ringsByNotification) showFallback(context, ring) else AlarmRingService.resumeIncoming(context)
    }

    /** Replace the ring that is going with [ring] (same id) and refresh its notification. */
    private fun update(context: Context, ring: IncomingRing, step: String) {
        if (current(ring.id) == null) return
        _state.value = State.Ringing(ring)
        trace(step, ring)
        runCatching {
            NotificationManagerCompat.from(context).notify(RING_NOTIFICATION_ID, buildRingNotification(context, ring))
        }.onFailure { Timber.tag(TAG).d(it, "Could not update the ring notification") }
    }

    /** The early ring now going for [eventId], if any. */
    fun earlyRingFor(eventId: String): IncomingRing? =
        (state.value as? State.Ringing)?.ring?.takeIf { it.id == eventId && it.early }

    /** The fetched message for an early ring: show the real names and link, or stop. */
    fun applyRefinement(context: Context, early: IncomingRing, refinement: IncomingRingDecider.Refinement) {
        when (refinement) {
            is IncomingRingDecider.Refinement.Update -> {
                val going = earlyRingFor(early.id) ?: return
                // A follow-up may already have added a link: keep it (absorb never removes one).
                update(context, IncomingRingDecider.absorb(going, refinement.ring).copy(early = false), "refined")
            }
            IncomingRingDecider.Refinement.Stop -> {
                trace("early-stopped", early, "why=not-a-ringing-message")
                stop(context)
            }
        }
    }

    /** The pushed event turned out not to be a message at all: an early ring for it stops. */
    fun cancelEarly(context: Context, eventId: String) {
        // A follow-up that turned out not to be a message: the ring it was folded into carries on.
        if (synchronized(this) { absorbed.remove(eventId) } != null) return
        val early = earlyRingFor(eventId) ?: return
        trace("early-stopped", early, "why=resolved-to-no-message")
        stop(context)
    }

    // -------------------------------------------------------------------------------------------
    // start / stop (continued)
    // -------------------------------------------------------------------------------------------

    /** Ring for [ring], once per event id however many times it is delivered. */
    fun start(context: Context, ring: IncomingRing, dedupe: Boolean = true) {
        if (dedupe && !RemoteRingLedger.get(context).claim(LEDGER_PREFIX + ring.id)) {
            Timber.tag(TAG).d("Already rang for %s", ring.id)
            return
        }
        // The same chat is already ringing: fold this message into that ring instead of starting a
        // second one (which replaced the notification with a link-less placeholder: the vanishing
        // "Open link", chagai.23 and older).
        // "The same caller" is the same chat — or the website, whichever chat it wrote into: one tap
        // on "Ring my phone" must be one ring (IncomingRingDecider.sameCaller).
        val going = (state.value as? State.Ringing)?.ring
        if (going != null && IncomingRingDecider.sameCaller(going, ring)) {
            synchronized(this) { absorbed[ring.id] = going.id }
            trace("absorbed", ring, "into=${going.id}")
            update(context, IncomingRingDecider.absorb(going, ring), "absorbed-updated")
            return
        }
        // He has just answered or dismissed a call in this chat: its follow-up does not ring again,
        // and is marked read with the rest (see IncomingRingDecider.isQuietAfterHandled).
        if (ring.kind != IncomingRing.Kind.BridgedCall &&
            IncomingRingDecider.isQuietAfterHandled(handledAtFor(ring), System.currentTimeMillis())) {
            trace("skipped", ring, "why=just-handled")
            MarkChatRead.send(context, ring)
            return
        }
        synchronized(this) { absorbed.clear() }
        // A new ring replaces whatever was ringing, and with it a wait for that ring's unlock.
        if (_unlockWait.value?.duringRing == true) _unlockWait.value = null
        ringsByNotification = false
        silencedByUser = false
        _state.value = State.Ringing(ring)
        trace("decided", ring, "sound=${if (IncomingRingDecider.ringsLikePhoneCall(ring.kind)) "ringtone" else "alarm-tone"}")
        armDeadline(context, ring.id)
        if (AlarmRingService.ringIncoming(context, ring)) {
            trace("service-started", ring)
        } else {
            Timber.tag(TAG).i("Ring service refused from the background; going through an exact alarm")
            val armed = armTrampoline(context, ring)
            trace(if (armed) "alarm-trampoline" else "fallback-notification", ring)
            if (!armed) showFallback(context, ring)
        }
        // Works when the app is in front; from the background the full-screen intent does it.
        runCatching { context.startActivity(IncomingRingActivity.intent(context, ring)) }
            .onFailure { Timber.tag(TAG).d(it, "Could not start the call screen directly") }
    }

    /** Called from the exact-alarm trampoline, where a foreground-service start is allowed. */
    fun startFromAlarm(context: Context, alarmRing: IncomingRing) {
        val going = (state.value as? State.Ringing)?.ring
        if (going != null && going.id != alarmRing.id && IncomingRingDecider.sameCaller(going, alarmRing)) {
            // The ring this alarm was armed for has had a follow-up folded into it, or was
            // replaced: ring with what is going now, never overwrite it with the older one.
            val started = AlarmRingService.ringIncoming(context, going)
            trace(if (started) "service-started-from-alarm" else "fallback-notification", going)
            if (!started) showFallback(context, going)
            return
        }
        if (going?.id != alarmRing.id) {
            // Dismissed in the 150 ms between arming and firing, or a stale alarm: do nothing.
            if (state.value is State.Ended) return
            _state.value = State.Ringing(alarmRing)
        }
        // An early ring may have been filled in since the alarm was armed: ring with the latest.
        val ring = current(alarmRing.id) ?: alarmRing
        val started = AlarmRingService.ringIncoming(context, ring)
        trace(if (started) "service-started-from-alarm" else "fallback-notification", ring)
        if (!started) showFallback(context, ring)
    }

    /** The user's Dismiss (call screen button or the notification's): stop, and mark the chat read. */
    fun dismiss(context: Context, ring: IncomingRing? = (state.value as? State.Ringing)?.ring) {
        stopIfCurrent(context, ring)
        ring?.let(::noteHandled)
        MarkChatRead.send(context, ring)
    }

    /**
     * "Dismiss" on the *Missed* notification: take that notification away and mark the chat read
     * — the same as Dismiss on the ring. (Swiping it away does neither: the chat stays unread, so
     * he still sees that someone called.)
     */
    fun dismissMissed(context: Context, ring: IncomingRing) {
        NotificationManagerCompat.from(context).cancel(missedNotificationId(ring))
        MarkChatRead.send(context, ring)
    }

    /**
     * Stop only when [ring] is the one going (or nothing else is): an action on an *old*
     * notification (a "Missed" one) must never take down a different call that is ringing now.
     */
    private fun stopIfCurrent(context: Context, ring: IncomingRing?) {
        val going = (state.value as? State.Ringing)?.ring
        if (ring == null || going == null || going.id == ring.id) stop(context)
    }

    /** Stop ringing and take the call screen and its notification down. */
    fun stop(context: Context) {
        val ringing = (state.value as? State.Ringing)?.ring
        AlarmRingService.stopIncoming(context)
        NotificationManagerCompat.from(context).cancel(RING_NOTIFICATION_ID)
        ringsByNotification = false
        synchronized(this) { absorbed.clear() }
        // Only a wait that belongs to a ring ends with it; one from the Missed notification has
        // no ring and is not this stop's business.
        if (_unlockWait.value?.duringRing == true) _unlockWait.value = null
        _state.value = ringing?.let { State.Ended(it.id) } ?: State.Idle
    }

    /** Nobody answered: stop, and leave a quiet notification behind that still offers the link. */
    fun onTimedOut(context: Context, ring: IncomingRing) {
        NotificationManagerCompat.from(context).cancel(RING_NOTIFICATION_ID)
        ringsByNotification = false
        showMissed(context, ring)
        synchronized(this) { absorbed.clear() }
        // Ran out while the lock screen was up: the wait is over, a late unlock opens nothing
        // (the Missed notification just posted has the same "Open …" button).
        if (_unlockWait.value?.duringRing == true) _unlockWait.value = null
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
     * "Open WhatsApp" / "Open link" / "Open call": the swipe, the green button, and the same
     * button on the ring and Missed notifications.
     *
     * Phone not locked: stop the ring, mark the chat read, open — at once, as always.
     * Phone locked: see [IncomingRingUnlock] — nothing is stopped until it is really unlocked.
     *
     * [onDone] is called when the call screen should close; while waiting for the unlock, and when
     * the unlock is cancelled during a ring, it is not called.
     */
    fun performPrimary(activity: Activity, ring: IncomingRing, onDone: () -> Unit) =
        perform(activity, ring, IncomingRingUnlock.Target.Primary, onDone)

    /** "Open the chat instead": the same, for the chat in this app. */
    fun openChat(activity: Activity, ring: IncomingRing, onDone: () -> Unit) =
        perform(activity, ring, IncomingRingUnlock.Target.Chat, onDone)

    private fun perform(activity: Activity, ring: IncomingRing, target: IncomingRingUnlock.Target, onDone: () -> Unit) {
        val keyguard = activity.getSystemService<KeyguardManager>()
        val tap = IncomingRingUnlock.onTap(
            locked = keyguard?.isKeyguardLocked == true,
            canAskToUnlock = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            hasTarget = target == IncomingRingUnlock.Target.Chat || primaryIntent(activity, ring) != null,
        )
        if (tap == IncomingRingUnlock.Tap.Proceed || keyguard == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            // Exactly what these buttons did before there was an unlock-first flow.
            when (target) {
                IncomingRingUnlock.Target.Primary -> {
                    endAsHandled(activity, ring)
                    launchPrimary(activity, ring)
                }
                IncomingRingUnlock.Target.Chat -> {
                    stop(activity)
                    launchChat(activity, ring)
                }
            }
            onDone()
            return
        }

        // Locked. Keep the ring, its notification and the unread chat; only the tone pauses.
        val wait = IncomingRingUnlock.Wait(
            ringId = ring.id,
            target = target,
            token = nextUnlockToken++,
            duringRing = current(ring.id) != null,
        )
        _unlockWait.value = wait
        if (wait.duringRing) pauseSound(activity, ring)
        trace("unlock-wait", ring, "target=${target.name} duringRing=${wait.duringRing}")
        val answer = { outcome: IncomingRingUnlock.Outcome -> resolveUnlock(activity, ring, wait.token, outcome, onDone) }
        runCatching {
            keyguard.requestDismissKeyguard(
                activity,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = answer(IncomingRingUnlock.Outcome.Succeeded)
                    override fun onDismissCancelled() = answer(IncomingRingUnlock.Outcome.Cancelled)
                    override fun onDismissError() = answer(IncomingRingUnlock.Outcome.Error)
                },
            )
        }.onFailure {
            Timber.tag(TAG).w(it, "The lock screen could not be asked to go away")
            answer(IncomingRingUnlock.Outcome.Error)
            return
        }
        watchUnlock(activity, keyguard, ring, wait, onDone)
    }

    /**
     * A second pair of eyes on the lock screen while a request is waiting. Some Android skins are
     * not reliable about calling the dismiss callback, so the lock state is also looked at
     * directly: unlocked → open; the call screen gone → as if cancelled; and a request with no ring
     * behind it gives up after [IncomingRingUnlock.NO_RING_WAIT_MILLIS]. Whichever of this and the
     * callback answers first wins; the other finds nothing waiting.
     */
    private fun watchUnlock(activity: Activity, keyguard: KeyguardManager, ring: IncomingRing, wait: IncomingRingUnlock.Wait, onDone: () -> Unit) {
        val startedAt = SystemClock.elapsedRealtime()
        val check = object : Runnable {
            override fun run() {
                if (_unlockWait.value?.token != wait.token) return
                val outcome = when {
                    !keyguard.isKeyguardLocked -> IncomingRingUnlock.Outcome.Succeeded
                    activity.isFinishing || activity.isDestroyed -> IncomingRingUnlock.Outcome.Cancelled
                    !wait.duringRing && SystemClock.elapsedRealtime() - startedAt > IncomingRingUnlock.NO_RING_WAIT_MILLIS ->
                        IncomingRingUnlock.Outcome.Cancelled
                    else -> null
                }
                if (outcome != null) {
                    resolveUnlock(activity, ring, wait.token, outcome, onDone)
                } else {
                    mainHandler.postDelayed(this, IncomingRingUnlock.POLL_MILLIS)
                }
            }
        }
        mainHandler.postDelayed(check, IncomingRingUnlock.POLL_MILLIS)
    }

    /** The lock screen's answer to request [token] (always on the main thread). */
    private fun resolveUnlock(activity: Activity, asked: IncomingRing, token: Long, outcome: IncomingRingUnlock.Outcome, onDone: () -> Unit) {
        val pending = _unlockWait.value
        // An early ring may have been filled in while the lock screen was up: act on the latest.
        val going = current(asked.id)
        val ring = going ?: asked
        val resolution = IncomingRingUnlock.resolve(
            pending = pending,
            token = token,
            outcome = outcome,
            lockedNow = activity.getSystemService<KeyguardManager>()?.isKeyguardLocked == true,
            ringGoing = going != null,
        )
        if (pending?.token == token) _unlockWait.value = null
        trace("unlock-${outcome.name.lowercase()}", ring, "then=${resolution::class.simpleName}")
        when (resolution) {
            is IncomingRingUnlock.Resolution.Open -> {
                // Open first, from the call screen that is still up; only then take the ring down.
                when (resolution.target) {
                    IncomingRingUnlock.Target.Primary -> {
                        launchPrimary(activity, ring)
                        endAsHandled(activity, ring)
                    }
                    IncomingRingUnlock.Target.Chat -> {
                        launchChat(activity, ring)
                        stopIfCurrent(activity, ring)
                    }
                }
                onDone()
            }
            IncomingRingUnlock.Resolution.ResumeRinging -> resumeSound(activity, ring)
            IncomingRingUnlock.Resolution.Close -> onDone()
            IncomingRingUnlock.Resolution.Nothing -> Unit
        }
    }

    /** He answered: stop the ring, take the notifications away, mark the chat read. */
    private fun endAsHandled(context: Context, ring: IncomingRing) {
        stopIfCurrent(context, ring)
        NotificationManagerCompat.from(context).cancel(missedNotificationId(ring))
        noteHandled(ring)
        // Fork: opening the link also marks the chat read (a fire-and-forget broadcast, so the
        // link opens just as fast).
        MarkChatRead.send(context, ring)
    }

    private fun launchPrimary(activity: Activity, ring: IncomingRing) {
        val launch = primaryIntent(activity, ring)
        if (launch == null) {
            if (ring.bridge != null) {
                android.widget.Toast.makeText(
                    activity,
                    activity.getString(R.string.incoming_ring_app_missing, ring.bridge.displayName),
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
            return
        }
        runCatching { activity.startActivity(launch) }
            .recoverCatching {
                // The deep link / Jitsi app refused after all: the app itself, or the browser.
                fallbackIntent(activity, ring)?.let(activity::startActivity) ?: throw it
            }
            .onSuccess { Timber.tag(TAG).i("Open: %s %s", launch.`package` ?: "browser", launch.data?.scheme ?: "launch") }
            .onFailure { Timber.tag(TAG).w(it, "Nothing could open %s", launch) }
    }

    private fun launchChat(activity: Activity, ring: IncomingRing) {
        runCatching { activity.startActivity(chatIntent(activity, ring)) }
            .onFailure { Timber.tag(TAG).w(it, "Could not open the chat") }
    }

    /** The chat of [ring] in this app. */
    fun chatIntent(context: Context, ring: IncomingRing): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("matrixchat://open/${Uri.encode(ring.sessionId)}/${Uri.encode(ring.roomId)}"))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** What the call screen shows instead of "Swipe to …" while waiting: "Unlock to open WhatsApp". */
    fun unlockLabel(context: Context, ring: IncomingRing, wait: IncomingRingUnlock.Wait): String {
        val action = when (wait.target) {
            IncomingRingUnlock.Target.Primary -> primaryLabel(context, ring)
            IncomingRingUnlock.Target.Chat -> null
        } ?: context.getString(R.string.incoming_ring_unlock_chat_action)
        return context.getString(R.string.incoming_ring_unlock_to, IncomingRingUnlock.inSentence(action))
    }

    /**
     * What "Open …" starts:
     * * a link: a Jitsi call in his Jitsi app → the stock Jitsi app → the browser
     *   ([ChagaiCallLinks.openIntent]); a WhatsApp link in the chosen WhatsApp; anything else in
     *   the browser;
     * * a bridged call: the caller's chat in the bridge's app when the puppet id gives one
     *   ([IncomingRing.appLink]), otherwise the app itself (first installed of
     *   [Bridge.packagesInOrder]).
     */
    fun primaryIntent(context: Context, ring: IncomingRing): Intent? {
        val business = RoomRingModes.get(context).whatsAppBusiness
        val installed = { pkg: String -> context.packageManager.getLaunchIntentForPackage(pkg) }
        ring.linkUrl?.let { url ->
            if (ChagaiCallLinks.isJitsiLink(url)) return ChagaiCallLinks.openIntent(context, url)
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
        val pkg = bridge.packagesInOrder(business).firstOrNull { installed(it) != null } ?: return null
        ring.appLink?.let { link ->
            val chat = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (chat.resolveActivity(context.packageManager) != null) return chat
        }
        return installed(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** When [primaryIntent] could not start: the bridged app plain, or the link in the browser. */
    private fun fallbackIntent(context: Context, ring: IncomingRing): Intent? {
        ring.linkUrl?.let { url ->
            return Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val bridge = ring.bridge ?: return null
        val business = RoomRingModes.get(context).whatsAppBusiness
        return bridge.packagesInOrder(business).firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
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
        IncomingRing.Kind.ChatMessage -> ring.body?.take(MAX_BODY_CHARS)
            ?: if (ring.early) context.getString(R.string.incoming_ring_early_subtitle) else ""
        IncomingRing.Kind.BridgedCall -> context.getString(
            R.string.incoming_ring_bridged_subtitle,
            ring.bridge?.displayName ?: context.getString(R.string.incoming_ring_other_app),
        )
    }

    fun primaryLabel(context: Context, ring: IncomingRing): String? = when {
        // The website's call link (and any Jitsi link) is a call: "Open call" (was "Open link").
        ring.linkUrl != null && (ring.kind == IncomingRing.Kind.WebsiteVisitor || ChagaiCallLinks.isJitsiLink(ring.linkUrl)) ->
            context.getString(R.string.incoming_ring_action_open_call)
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
        // The fallback (the notification itself rings): a call rings on the ringtone channel, at
        // the ring volume; a chat set to ring keeps the loud alarm channel.
        // chagai.52: a "Vibrate only" call vibrates on its own channel, no sound.
        val loudChannel = when {
            ring.vibrateOnly -> ensureCallVibrateChannel(context)
            IncomingRingDecider.ringsLikePhoneCall(ring.kind) -> ensureCallFallbackChannel(context)
            else -> CallReminderNotifications.CHANNEL_LOUD
        }
        val builder = NotificationCompat.Builder(
            context,
            if (silent) CallReminderNotifications.CHANNEL_RING else loudChannel,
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
        // Who is ringing (a website ring): readable by pulling the notification down.
        ring.detail?.let { builder.setStyle(NotificationCompat.BigTextStyle().bigText(subtitle(context, ring) + "\n" + it)) }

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
        ringsByNotification = true
        runCatching {
            NotificationManagerCompat.from(context).notify(RING_NOTIFICATION_ID, buildRingNotification(context, ring, silent = false))
        }.onFailure { Timber.tag(TAG).e(it, "Could not post the ring notification") }
    }

    /**
     * What is left after an unanswered ring: quiet, and with the same two choices as the ring —
     * "Open …" (opens the call / app **and marks the chat read**, through the call screen activity
     * without showing it) and "Dismiss" (marks the chat read). Tapping the body opens the chat
     * (read by being looked at); swiping it away leaves the chat unread on purpose.
     */
    fun showMissed(context: Context, ring: IncomingRing) {
        ensureMissedChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentTitle(context.getString(R.string.incoming_ring_missed_title, title(context, ring)))
            .setContentText(subtitle(context, ring))
            .apply { ring.detail?.let { setStyle(NotificationCompat.BigTextStyle().bigText(subtitle(context, ring) + "\n" + it)) } }
            .setWhen(ring.receivedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setColor(BRAND_GREEN)
            .setContentIntent(openChatIntent(context, ring))
        primaryLabel(context, ring)?.let { label ->
            val open = PendingIntent.getActivity(
                context,
                ring.id.hashCode() + 2,
                IncomingRingActivity.intent(context, ring, performPrimary = true, withoutScreen = true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, label, open)
        }
        builder.addAction(0, context.getString(R.string.incoming_ring_action_dismiss), IncomingRingReceiver.dismissMissedIntent(context, ring))
        runCatching {
            NotificationManagerCompat.from(context).notify(missedNotificationId(ring), builder.build())
        }.onFailure { Timber.tag(TAG).d(it, "Could not post the missed-ring notification") }
    }

    fun missedNotificationId(ring: IncomingRing) = MISSED_NOTIFICATION_ID_BASE + (ring.id.hashCode() and 0xFF)

    fun openChatIntent(context: Context, ring: IncomingRing): PendingIntent = PendingIntent.getActivity(
        context,
        ring.id.hashCode() + 3,
        chatIntent(context, ring),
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

    /**
     * The channel the *fallback* ring of a call uses (no service, the notification rings by
     * itself): the phone's ringtone with ringtone audio attributes, so it follows the ring volume
     * and the silent switch like any call. Created on first use.
     */
    private fun ensureCallFallbackChannel(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return CallReminderNotifications.CHANNEL_LOUD
        val manager = context.getSystemService<NotificationManager>() ?: return CallReminderNotifications.CHANNEL_LOUD
        if (manager.getNotificationChannel(CHANNEL_CALL_FALLBACK) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_CALL_FALLBACK, context.getString(R.string.incoming_ring_channel_call), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.incoming_ring_channel_call_description)
                    setSound(
                        android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE),
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
        return CHANNEL_CALL_FALLBACK
    }

    /** The fallback ring of a "Vibrate only" call (chagai.52): vibration, no sound. */
    private fun ensureCallVibrateChannel(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return CallReminderNotifications.CHANNEL_LOUD
        val manager = context.getSystemService<NotificationManager>() ?: return CallReminderNotifications.CHANNEL_LOUD
        if (manager.getNotificationChannel(CHANNEL_CALL_VIBRATE) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_CALL_VIBRATE, context.getString(R.string.incoming_ring_channel_call_vibrate), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.incoming_ring_channel_call_vibrate_description)
                    setSound(null, null)
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
        return CHANNEL_CALL_VIBRATE
    }

    const val CHANNEL_CALL_VIBRATE = "incoming_ring_call_vibrate"
    const val CHANNEL_CALL_FALLBACK = "incoming_ring_call"
    private const val DEADLINE_GRACE_MILLIS = 3_000L
    private const val TAG = "IncomingRing"
    private const val MAX_BODY_CHARS = 280
    private const val BRAND_GREEN = 0xFF0DBD8B.toInt()

    /** The ring notification removes itself even if every other path failed. */
    private const val RING_TIMEOUT_GRACE_MILLIS = RoomRingModes.RING_SECONDS * 1_000L + 20_000L
}
