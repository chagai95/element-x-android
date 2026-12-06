/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import io.element.android.features.transcribetranslate.api.TtApi
import io.element.android.features.transcribetranslate.api.TtRepository
import io.element.android.features.transcribetranslate.api.TtSettings
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.push.impl.notifications.ActiveNotificationsProvider
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Kind
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Next
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Fork (Matrix Chat, chagai.32): looks for the transcript of one voice / audio / video message and
 * puts it into that message's notification (see [VoiceTranscriptUpdater], [VoiceTranscriptRules]).
 *
 * One WorkManager job per message: first run 15 s after the notification, then WorkManager's own
 * linear backoff (`Result.retry()`), six looks in all — at about 15, 30, 60, 105, 165 and 240 s.
 * Each run is one small GET, any network. Android may run them later than that (Doze, a vendor's
 * battery manager); a late run still updates the notification if it is still there.
 */
@AssistedInject
class VoiceTranscriptWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext private val context: Context,
    private val activeNotificationsProvider: ActiveNotificationsProvider,
    private val notificationDisplayer: NotificationDisplayer,
    private val sessionStore: SessionStore,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val job = VoiceTranscriptJob.from(inputData) ?: return Result.failure()
        // The login's own token, read for each request (a refreshed token is picked up); never logged.
        val api = TtApi(token = { sessionStore.getSession(job.sessionId)?.accessToken })
        val updater = VoiceTranscriptUpdater(
            context = context,
            activeNotificationsProvider = activeNotificationsProvider,
            notificationDisplayer = notificationDisplayer,
            enabled = { TtSettings.get(context).state.value.notificationTranscripts },
            // Lookup only: the server transcribes by itself, a notification never makes it.
            // chagai.33: what it gets also goes into the shared transcript cache (chat list, timeline).
            lookup = { job -> api.storedTranscript(job.roomId, job.eventId).also { TtRepository.rememberTranscript(context, job.eventId, it) } },
        )
        return when (updater.attempt(job, tryNumber = runAttemptCount + 1)) {
            Next.Retry -> Result.retry()
            is Next.Stop -> Result.success()
        }
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(VoiceTranscriptWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<VoiceTranscriptWorker>
}

/** Voice, audio and video messages are the ones his server transcribes (as in the timeline since chagai.29). */
internal fun MessageType.transcriptKind(): Kind? = when (this) {
    is VoiceMessageType -> Kind.Voice
    is AudioMessageType -> Kind.Audio
    is VideoMessageType -> Kind.Video
    else -> null
}

/**
 * The one hook in upstream's `DefaultNotifiableEventResolver`: called for every message that becomes
 * a notification. Schedules the transcript look-ups when the message is a voice / audio / video
 * message; never throws, never changes the event.
 */
internal fun NotifiableMessageEvent.alsoFetchTranscript(
    context: Context,
    content: NotificationContent.MessageLike.RoomMessage,
): NotifiableMessageEvent = also { event ->
    runCatching {
        val type = content.messageType
        val kind = type.transcriptKind() ?: return@runCatching
        val reason = VoiceTranscriptRules.skipReason(kind, event.sessionId.value, outgoing = event.outGoingMessage) {
            TtSettings.get(context).state.value.notificationTranscripts
        }
        if (reason != null) {
            VoiceTranscriptTrace.skipped(event.eventId.value, event.roomId.value, reason)
            return@runCatching
        }
        val job = VoiceTranscriptJob(
            sessionId = event.sessionId.value,
            roomId = event.roomId.value,
            eventId = event.eventId.value,
            threadId = event.threadId?.value,
            kind = kind,
            // A voice message's line is the "Voice message" label; audio and video show the caption
            // when the sender wrote one (else the file name, which the transcript replaces).
            keepOriginal = kind != Kind.Voice && !(type as? MessageTypeWithAttachment)?.caption.isNullOrBlank(),
        )
        val request = OneTimeWorkRequestBuilder<VoiceTranscriptWorker>()
            .setInputData(job.toData())
            .setInitialDelay(VoiceTranscriptRules.FIRST_TRY_SECONDS, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, VoiceTranscriptRules.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        // KEEP: the same push resolved twice must not start a second series for the same message.
        WorkManager.getInstance(context).enqueueUniqueWork("chagai-voice-transcript-" + job.eventId, ExistingWorkPolicy.KEEP, request)
        VoiceTranscriptTrace.scheduled(job.eventId, job.roomId, kind.wire, VoiceTranscriptRules.FIRST_TRY_SECONDS)
    }.onFailure { Timber.w(it, "Voice transcript: could not schedule the look-up") }
}
