/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.remote

import android.app.Notification
import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.element.android.features.callreminders.impl.R
import io.element.android.features.callreminders.impl.model.CallReminder
import io.element.android.features.callreminders.impl.notifications.CallReminderNotifications
import io.element.android.features.callreminders.impl.receivers.CallReminderAlarmReceiver
import io.element.android.features.callreminders.impl.scheduler.CallReminderScheduler
import io.element.android.features.callreminders.impl.session.CallReminderAcknowledger
import io.element.android.features.callreminders.impl.store.CallReminderStore
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A ring the **server** asks for, as opposed to an alarm the phone set for itself.
 *
 * The server's reminders ring through an alarm the phone armed in advance, which is the right
 * design for an alarm: known time, must fire even offline. But two things can't be armed in
 * advance — the website's "call me" button, and a reminder the phone never heard about — and for
 * those the only option is a message that MEANS "ring, now". Legacy clients get that from an
 * `m.call.invite`; Element X-descended apps ignore those and only ring MatrixRTC rooms with an
 * active call, which a wake-the-human ring never has. So the fork defines its own: an ordinary
 * message, in the house style of the reminder and note formats — readable by a person, parseable
 * by a script:
 *
 * ```
 * 📞 RING: The website wants you
 * 🔔 r-8f3a2c · sent 1793538785000 · ttl 90
 * ```
 *
 * `sent` is epoch milliseconds and `ttl` seconds, machine-dull on purpose: this message lives in
 * the callbot DM, not the WhatsApp mirror, and **the ttl is the point** — a ring that arrives
 * after `sent + ttl` must NOT ring (a push can sit in Doze for hours, and "the website wanted you
 * at lunch" must not ring at 3 a.m.). That is exactly the opposite of a reminder's "late is
 * better than never", which is why this is its own event shape and not a reminder due now.
 * An optional ` · reminder 42` ties a ring to a server reminder, so a phone that already rang
 * for #42 locally ignores the server's belt-and-braces copy.
 *
 * It reaches the phone twice by design — push (works with the screen off) and the room-list
 * observer (works when push doesn't) — and [RemoteRingLedger] makes sure the two never both ring.
 * The ring itself is the real alarm path: the reminder is stored and
 * [CallReminderAlarmReceiver.ACTION_RING] fired, so loudness, the full-screen activity,
 * Done/Snooze and the acknowledgement back into the room are all the ones already tested.
 *
 * Change the format here and you must change the sender — `matrix-os/bin/ring-phone.py` — and
 * the callping relay's inline copy.
 */
object RemoteRing {
    /** Line 1 is `📞 RING: ` + the reason. Its presence is what makes a message a ring request. */
    const val MARKER = "📞 RING: "
    private const val META_MARKER = "🔔 "
    private const val SEPARATOR = " · "
    private const val SENT = "sent "
    private const val TTL = "ttl "
    private const val REMINDER = "reminder "

    /** The server-side sender of website rings; the only non-self account allowed to ring. */
    const val CALLBOT = io.element.android.appconfig.ChagaiConfig.CALLBOT_USER_ID

    /** Store ids for rings, next to the acknowledger's `server-` ids. */
    const val RING_ID_PREFIX = "ring-"

    private const val DEFAULT_TTL_MILLIS = 90_000L
    private const val LATE_NOTICE_NOTIFICATION_ID = 19_538

    /** Ids are used in store keys and intents, so only shaped ones are accepted at all. */
    private val ID_SHAPE = Regex("[A-Za-z0-9._-]{1,64}")

    fun looksLikeRing(body: String?): Boolean = body != null && body.startsWith(MARKER)

    data class Request(
        val id: String,
        val reason: String,
        val sentAtMillis: Long,
        val ttlMillis: Long,
        /** The server reminder this ring backs up, when it backs one up. */
        val serverReminderId: String? = null,
    ) {
        fun isExpiredAt(nowMillis: Long): Boolean = nowMillis > sentAtMillis + ttlMillis
    }

    /** Reads a ring request out of a message body, or null if it is not a well-formed one. */
    fun parse(body: String?): Request? {
        if (body == null || !looksLikeRing(body)) return null
        val lines = body.lines()
        val reason = lines.first().removePrefix(MARKER).trim()
        if (reason.isEmpty()) return null
        val meta = lines.drop(1).lastOrNull { it.startsWith(META_MARKER) } ?: return null

        var id: String? = null
        var sentAt: Long? = null
        var ttl: Long = DEFAULT_TTL_MILLIS
        var reminderRef: String? = null
        meta.removePrefix(META_MARKER).split(SEPARATOR).forEachIndexed { index, rawPart ->
            val part = rawPart.trim()
            when {
                index == 0 && part.isNotEmpty() -> id = part
                part.startsWith(SENT) -> sentAt = part.removePrefix(SENT).trim().toLongOrNull()
                part.startsWith(TTL) -> part.removePrefix(TTL).trim().toLongOrNull()?.let { ttl = it * 1000 }
                part.startsWith(REMINDER) -> reminderRef = part.removePrefix(REMINDER).trim().ifEmpty { null }
                else -> Unit // an unknown token from a newer sender: ignore it, keep the ring
            }
        }

        val ringId = id?.takeIf { it.matches(ID_SHAPE) } ?: return null
        return Request(
            id = ringId,
            reason = reason,
            sentAtMillis = sentAt ?: return null,
            ttlMillis = ttl,
            serverReminderId = reminderRef,
        )
    }

    /**
     * Only the account's own user and the server's callbot may ring this phone. Anyone who can
     * get a message into any synced room can write a ring-shaped body — a WhatsApp contact
     * through the bridge, say — and a loud DND-piercing ring must not be theirs to trigger.
     */
    fun isTrustedSender(senderId: String, sessionUserId: String): Boolean =
        senderId == sessionUserId || senderId == CALLBOT

    /** What [handle] did with a message, mostly so tests and logs can say it precisely. */
    enum class Outcome { Rang, NotARing, UntrustedSender, AlreadyHandled, TooLate, ReminderAlreadyHandled }

    /**
     * The one entry point: both the push pipeline and the room-list observer land here.
     * Idempotent per ring id, whichever of the two arrives first.
     */
    fun handle(
        context: Context,
        body: String?,
        roomId: String,
        senderId: String,
        sessionUserId: String,
    ): Outcome {
        val request = parse(body) ?: return Outcome.NotARing
        if (!isTrustedSender(senderId, sessionUserId)) {
            Timber.tag(TAG).w("Ignoring a ring request from %s", senderId)
            return Outcome.UntrustedSender
        }
        // Claim the id before anything else: push and sync both deliver the same event, and
        // whichever gets here second must do nothing — not even the late notice.
        if (!RemoteRingLedger.get(context).claim(request.id)) return Outcome.AlreadyHandled

        val now = System.currentTimeMillis()
        if (request.isExpiredAt(now)) {
            Timber.tag(TAG).w("Ring %s arrived %ds too late; not ringing", request.id, (now - request.sentAtMillis) / 1000)
            postLateNotice(context, request)
            return Outcome.TooLate
        }

        val store = CallReminderStore.get(context)
        request.serverReminderId?.let { ref ->
            val backedUp = store.get(CallReminderAcknowledger.SERVER_ID_PREFIX + ref)
            if (backedUp != null && (!backedUp.isOpen || backedUp.state == CallReminder.State.Ringing)) {
                Timber.tag(TAG).d("Ring %s backs up reminder #%s, which this phone already handled", request.id, ref)
                return Outcome.ReminderAlreadyHandled
            }
        }

        val stored = store.upsert(
            CallReminder(
                id = RING_ID_PREFIX + request.id,
                roomId = roomId,
                sessionId = sessionUserId,
                title = request.reason,
                dueAtMillis = request.sentAtMillis,
            )
        )
        if (stored == null) {
            // The resurrection guard said no — a reinstall replayed a ring the user already dealt
            // with, say. The ledger entry keeps it from coming back again.
            return Outcome.AlreadyHandled
        }
        // Through the alarm clock, not a direct broadcast. A push (UnifiedPush in particular) is
        // not an exemption from Android 12+'s ban on starting a foreground service from the
        // background, so a direct start was routinely refused and the ring fell back to the
        // quieter notification sound. An exact alarm *is* an exemption; its trigger time is the
        // past `sent` time, which the system fires at once.
        CallReminderScheduler(context).schedule(stored)
        Timber.tag(TAG).d("Ringing %s on the server's request", request.id)
        return Outcome.Rang
    }

    /**
     * A ring that must not ring any more must still not vanish: say, quietly, that it happened.
     */
    private fun postLateNotice(context: Context, request: Request) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val sentAt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(request.sentAtMillis))
        val notification = NotificationCompat.Builder(context, CallReminderNotifications.CHANNEL_UPCOMING)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.call_reminders_ring_late_title))
            .setContentText(context.getString(R.string.call_reminders_ring_late_body, request.reason, sentAt))
            .setCategory(Notification.CATEGORY_EVENT)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(LATE_NOTICE_NOTIFICATION_ID, notification) }
            .onFailure { Timber.tag(TAG).w(it, "Could not post the late-ring notice") }
    }

    private const val TAG = "RemoteRing"
}

/**
 * The ring ids this phone has already acted on — the reason push and sync delivering the same
 * event rings once, not twice. Same shape as the stores next door: one small JSON-ish file,
 * atomic replace, held in memory.
 */
class RemoteRingLedger @VisibleForTesting internal constructor(private val file: File) {
    private val lock = Any()
    private var ids: MutableList<String> = load()

    /** True when [id] was not yet known — the caller now owns handling it. */
    fun claim(id: String): Boolean = synchronized(lock) {
        if (id in ids) return false
        ids.add(id)
        while (ids.size > MAX_IDS) ids.removeAt(0)
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(ids.joinToString("\n"))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }.onFailure { Timber.w(it, "Could not write the ring ledger") }
        true
    }

    private fun load(): MutableList<String> = runCatching {
        if (file.exists()) file.readLines().filter { it.isNotBlank() }.toMutableList() else mutableListOf()
    }.getOrDefault(mutableListOf())

    companion object {
        private const val FILE_NAME = "remote-rings.txt"
        private const val MAX_IDS = 50

        @Volatile
        private var instance: RemoteRingLedger? = null

        fun get(context: Context): RemoteRingLedger =
            instance ?: synchronized(this) {
                instance ?: RemoteRingLedger(File(context.applicationContext.filesDir, FILE_NAME)).also { instance = it }
            }
    }
}
