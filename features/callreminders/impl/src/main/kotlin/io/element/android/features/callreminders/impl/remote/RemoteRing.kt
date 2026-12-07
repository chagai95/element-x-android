/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.remote

import android.app.Notification
import android.content.Context
import androidx.annotation.VisibleForTesting
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRinger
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
 * ### Two ways to ring (chagai.34)
 *
 * * A ring that **backs up a reminder** (`· reminder 42`) is an alarm and rings as one: stored as
 *   a reminder, [CallReminderAlarmReceiver.ACTION_RING], alarm stream, Done/Snooze, nagging until
 *   dealt with. Unchanged.
 * * Any other ring — the website's "Ring my phone" above all — is a **call**: the incoming-call
 *   screen ([IncomingRinger]) with the phone's ringtone at the ring volume, "Open call" / Dismiss,
 *   a hard 40-second limit and a quiet "Missed" notification. Up to chagai.33 these were alarms
 *   too, which is why one tap on the website rang at alarm volume, had Done/Snooze instead of
 *   Dismiss, and came back every few minutes until "Done" was pressed.
 *
 * The server may put lines **between** the first and the last: `🔗 <link>` is what "Open call"
 * opens, every other line says who is ringing (time, place, IP, came from, browser) and is shown
 * as is. Older apps ignore them; this one needs none of them.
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
    private const val LINK_MARKER = "🔗 "
    private const val MAX_DETAIL_LINES = 6
    private const val MAX_DETAIL_LINE_CHARS = 160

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
        /** What "Open call" opens, when the server sent a `🔗` line. */
        val linkUrl: String? = null,
        /** Who is ringing: the server's lines between the first and the last, as written. */
        val detail: String? = null,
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
        // Everything between the reason and the meta line: one optional link, the rest is "who".
        val metaIndex = lines.indexOfLast { it.startsWith(META_MARKER) }
        val middle = lines.subList(1, metaIndex).map { it.trim() }.filter { it.isNotEmpty() }
        val link = middle.firstOrNull { it.startsWith(LINK_MARKER) }
            ?.removePrefix(LINK_MARKER)?.trim()
            ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?.takeIf { url -> url.none { it.isWhitespace() } }
        val detail = middle.filterNot { it.startsWith(LINK_MARKER) || it.startsWith(MARKER) }
            .take(MAX_DETAIL_LINES)
            .joinToString("\n") { it.take(MAX_DETAIL_LINE_CHARS) }
            .ifEmpty { null }
        return Request(
            id = ringId,
            reason = reason,
            sentAtMillis = sentAt ?: return null,
            ttlMillis = ttl,
            serverReminderId = reminderRef,
            linkUrl = link,
            detail = detail,
        )
    }

    /** How a ring request rings, see the class comment. */
    enum class Style { Call, Alarm }

    fun styleOf(request: Request): Style = if (request.serverReminderId == null) Style.Call else Style.Alarm

    /**
     * The call-screen ring for a [Style.Call] request. From the callbot it is a website visitor
     * (ringtone, "Someone is on chagai.website"); from the account itself (a script of his own
     * saying "ring now") it shows the reason as the caller.
     */
    fun toIncomingRing(request: Request, roomId: String, senderId: String, sessionUserId: String): IncomingRing {
        val fromWebsite = senderId == CALLBOT
        return IncomingRing(
            id = RING_ID_PREFIX + request.id,
            kind = if (fromWebsite) IncomingRing.Kind.WebsiteVisitor else IncomingRing.Kind.ChatMessage,
            sessionId = sessionUserId,
            roomId = roomId,
            roomName = null,
            senderName = if (fromWebsite) null else request.reason,
            body = if (fromWebsite) request.reason else request.detail,
            linkUrl = request.linkUrl,
            bridge = null,
            receivedAtMillis = request.sentAtMillis,
            detail = if (fromWebsite) request.detail else null,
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

        if (styleOf(request) == Style.Call) {
            // A call, not an alarm (chagai.34). The ledger above already made it once-only, hence
            // dedupe = false; a ring that is already going for the website absorbs it.
            val ring = toIncomingRing(request, roomId, senderId, sessionUserId)
            IncomingRinger.trace("remote-ring", ring, "style=Call link=${request.linkUrl != null} detail=${request.detail != null}")
            IncomingRinger.start(context, ring, dedupe = false)
            return Outcome.Rang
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

    /**
     * Once, on the first start of chagai.34: close the website rings that older versions stored as
     * **reminder alarms**. Left open they sat in the reminders list as "snoozed" (after nagging
     * three times), and their "next reminder" line stayed in the shade — a ring nobody could get
     * rid of. They are marked done *and already acknowledged*, so nothing is posted to the chat.
     * Runs once: afterwards a `ring-` reminder can only be the backup of a real reminder.
     */
    fun retireLegacyWebsiteAlarms(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_LEGACY_RETIRED, false)) return
        runCatching {
            val store = CallReminderStore.get(context)
            val scheduler = CallReminderScheduler(context)
            val stale = store.open().filter { isLegacyWebsiteAlarm(it.id) }
            stale.forEach { reminder ->
                scheduler.cancel(reminder.id)
                CallReminderNotifications.cancelAlarm(context, reminder)
                store.update(reminder.id) {
                    it.copy(state = CallReminder.State.Done, resolvedAtMillis = System.currentTimeMillis(), acknowledged = true)
                }
            }
            if (stale.isNotEmpty()) {
                Timber.tag(TAG).i("PUSHTRACE kind=ring step=legacy-alarms-retired count=%d", stale.size)
            }
            prefs.edit().putBoolean(KEY_LEGACY_RETIRED, true).apply()
        }.onFailure { Timber.tag(TAG).w(it, "Could not retire old website ring alarms") }
    }

    fun isLegacyWebsiteAlarm(reminderId: String): Boolean = reminderId.startsWith(RING_ID_PREFIX)

    private const val PREFS = "remote_ring"
    private const val KEY_LEGACY_RETIRED = "legacy_website_alarms_retired"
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
