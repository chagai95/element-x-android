/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat.MessagingStyle
import androidx.work.Data
import io.element.android.features.transcribetranslate.api.TtApi
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.impl.notifications.ActiveNotificationsProvider
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Next
import io.element.android.libraries.push.impl.notifications.factories.DefaultNotificationCreator
import io.element.android.libraries.push.impl.notifications.factories.NotificationCreator
import kotlinx.coroutines.CancellationException

/** Fork (Matrix Chat, chagai.32): one voice / audio / video message whose notification waits for its transcript. */
data class VoiceTranscriptJob(
    val sessionId: String,
    val roomId: String,
    val eventId: String,
    val threadId: String?,
    val kind: VoiceTranscriptRules.Kind,
    /** The notification line is a caption the sender wrote: keep it, put the transcript under it. */
    val keepOriginal: Boolean,
) {
    /** No message text in here: WorkManager keeps this in its database. */
    fun toData(): Data = Data.Builder()
        .putString(K_SESSION, sessionId)
        .putString(K_ROOM, roomId)
        .putString(K_EVENT, eventId)
        .putString(K_THREAD, threadId)
        .putString(K_KIND, kind.wire)
        .putBoolean(K_KEEP, keepOriginal)
        .build()

    companion object {
        private const val K_SESSION = "session_id"
        private const val K_ROOM = "room_id"
        private const val K_EVENT = "event_id"
        private const val K_THREAD = "thread_id"
        private const val K_KIND = "kind"
        private const val K_KEEP = "keep_original"

        fun from(data: Data): VoiceTranscriptJob? {
            return VoiceTranscriptJob(
                sessionId = data.getString(K_SESSION) ?: return null,
                roomId = data.getString(K_ROOM) ?: return null,
                eventId = data.getString(K_EVENT) ?: return null,
                threadId = data.getString(K_THREAD),
                kind = VoiceTranscriptRules.Kind.from(data.getString(K_KIND)) ?: return null,
                keepOriginal = data.getBoolean(K_KEEP, false),
            )
        }
    }
}

/**
 * Fork (Matrix Chat, chagai.32): ONE look for the transcript of one message — is its notification
 * still on the phone, what does the server have, put the text in, and what next. The worker calls
 * this once per try; `VoiceTranscriptRules` holds the decisions. Order matters:
 *
 * 1. switched off in Settings → stop;
 * 2. the notification (this chat's, still holding this message) is not there → never ask the
 *    server, never post anything;
 * 3. ask the server's lookup-only endpoint (it never transcribes on request);
 * 4. read the notification AGAIN just before changing it — it may have been dismissed or have got
 *    new messages while the server answered — and rewrite only this message's line, silently.
 */
class VoiceTranscriptUpdater(
    private val context: Context,
    private val activeNotificationsProvider: ActiveNotificationsProvider,
    private val notificationDisplayer: NotificationDisplayer,
    private val enabled: () -> Boolean,
    private val lookup: suspend (VoiceTranscriptJob) -> Transcript,
) {
    suspend fun attempt(job: VoiceTranscriptJob, tryNumber: Int): Next {
        if (!enabled()) return stop(job, tryNumber, "switched off in Settings", expected = true)

        if (find(job) == null) {
            return when (val next = VoiceTranscriptRules.whenNotificationMissing(tryNumber)) {
                Next.Retry -> next.also { VoiceTranscriptTrace.tried(job.eventId, job.roomId, tryNumber, "notification not there yet", "retry") }
                is Next.Stop -> stop(job, tryNumber, next.reason, expected = true)
            }
        }

        val transcript = try {
            lookup(job)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val code = (e as? TtApi.HttpError)?.code
            val answer = if (code != null) "http-$code" else "error:" + e.javaClass.simpleName
            return when (val next = VoiceTranscriptRules.afterError(tryNumber, code)) {
                Next.Retry -> next.also { VoiceTranscriptTrace.tried(job.eventId, job.roomId, tryNumber, answer, "retry") }
                is Next.Stop -> stop(job, tryNumber, next.reason, expected = false)
            }
        }

        val decision = VoiceTranscriptRules.afterLookup(tryNumber, transcript.status, transcript.hasText)
        if (decision.show) {
            // Read it again: only what is on the phone right now may be re-posted.
            val current = find(job) ?: return stop(job, tryNumber, "notification gone", expected = true)
            val result = VoiceTranscriptNotification.rewrite(context, current, job.eventId) { original ->
                VoiceTranscriptRules.text(job.kind, transcript.text, original, job.keepOriginal)
            }
            when (result) {
                VoiceTranscriptNotification.Result.Missing -> return stop(job, tryNumber, "notification gone", expected = true)
                VoiceTranscriptNotification.Result.Unchanged -> Unit
                is VoiceTranscriptNotification.Result.Updated -> {
                    val posted = notificationDisplayer.showNotification(
                        tag = NotificationCreator.messageTag(RoomId(job.roomId), job.threadId?.let(::ThreadId)),
                        id = NotificationIdProvider.getRoomMessagesNotificationId(SessionId(job.sessionId)),
                        notification = result.notification,
                    )
                    VoiceTranscriptTrace.shown(job.eventId, job.roomId, tryNumber, transcript.text.length, transcript.status.wire, posted)
                    if (!posted) return stop(job, tryNumber, "no notification permission", expected = false)
                }
            }
        }
        return when (val next = decision.next) {
            Next.Retry -> next.also { VoiceTranscriptTrace.tried(job.eventId, job.roomId, tryNumber, transcript.status.wire, "retry") }
            is Next.Stop -> stop(job, tryNumber, next.reason, expected = next.reason == "the server does not transcribe this chat")
        }
    }

    /** This chat's notification, only while it still holds this message. */
    private fun find(job: VoiceTranscriptJob): Notification? =
        activeNotificationsProvider
            .getMessageNotificationsForRoom(SessionId(job.sessionId), RoomId(job.roomId), job.threadId?.let(::ThreadId))
            .firstOrNull()
            ?.notification
            ?.takeIf { message(it, job.eventId) != null }

    private fun message(notification: Notification, eventId: String): MessagingStyle.Message? =
        MessagingStyle.extractMessagingStyleFromNotification(notification)
            ?.messages
            ?.firstOrNull { it.extras.getString(DefaultNotificationCreator.MESSAGE_EVENT_ID) == eventId }

    private fun stop(job: VoiceTranscriptJob, tryNumber: Int, reason: String, expected: Boolean): Next {
        val shown = runCatching {
            activeNotificationsProvider
                .getMessageNotificationsForRoom(SessionId(job.sessionId), RoomId(job.roomId), job.threadId?.let(::ThreadId))
                .firstOrNull()
                ?.notification
                ?.let { message(it, job.eventId) }
                ?.extras
                ?.containsKey(VoiceTranscriptNotification.EXTRA_ORIGINAL_TEXT) == true
        }.getOrDefault(false)
        VoiceTranscriptTrace.stopped(job.eventId, job.roomId, tryNumber, reason, transcriptShown = shown, expected = expected)
        return Next.Stop(reason)
    }
}
