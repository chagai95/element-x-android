/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.app.Notification
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.transcribetranslate.api.TtApi
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.ui.media.test.FakeImageLoader
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.impl.notifications.RoomEventGroupInfo
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Kind
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Next
import io.element.android.libraries.push.impl.notifications.factories.DefaultNotificationCreator
import io.element.android.libraries.push.impl.notifications.factories.MARK_AS_READ_ACTION_TITLE
import io.element.android.libraries.push.impl.notifications.factories.NotificationCreator
import io.element.android.libraries.push.impl.notifications.factories.QUICK_REPLY_ACTION_TITLE
import io.element.android.libraries.push.impl.notifications.factories.aNotificationAccountParams
import io.element.android.libraries.push.impl.notifications.factories.createNotificationCreator
import io.element.android.libraries.push.impl.notifications.fake.FakeActiveNotificationsProvider
import io.element.android.libraries.push.impl.notifications.fake.FakeNotificationDisplayer
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.IOException

/**
 * Real notifications from the app's own notification builder (messaging style, "Mark as read",
 * "Quick reply"), rewritten and checked.
 */
class VoiceTranscriptNotificationTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()
    private val creator = createNotificationCreator(enterpriseService = FakeEnterpriseService(getNoisyNotificationChannelIdResult = { null }))
    private val voiceId = AN_EVENT_ID
    private val textBefore = aNotifiableMessageEvent(eventId = EventId("\$before"), body = "Are you there?")
    private val voice = aNotifiableMessageEvent(eventId = voiceId, body = "Voice message")
    private val textAfter = aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "Call me")
    private val job = VoiceTranscriptJob(A_SESSION_ID.value, A_ROOM_ID.value, voiceId.value, null, Kind.Voice, keepOriginal = false)

    // --- rewriting one line ---------------------------------------------------------------------

    @Test
    fun `only the voice message's line changes, in a chat with several messages`() = runTest {
        val posted = creator.roomNotification(listOf(textBefore, voice, textAfter))
        val result = VoiceTranscriptNotification.rewrite(context, posted, voiceId.value) { "🎤 See you at eight." }
        val updated = (result as VoiceTranscriptNotification.Result.Updated).notification
        assertThat(updated.texts()).containsExactly("Are you there?", "🎤 See you at eight.", "Call me").inOrder()
        assertThat(updated.eventIds()).containsExactly("\$before", voiceId.value, AN_EVENT_ID_2.value).inOrder()
    }

    @Test
    fun `the update is silent and everything else stays - actions, intents, group, channel, title`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val updated = (VoiceTranscriptNotification.rewrite(context, posted, voiceId.value) { "🎤 Hello" } as VoiceTranscriptNotification.Result.Updated)
            .notification
        assertThat(updated.flags and Notification.FLAG_ONLY_ALERT_ONCE).isNotEqualTo(0)
        assertThat(posted.flags and Notification.FLAG_ONLY_ALERT_ONCE).isEqualTo(0)
        assertThat(updated.actions.map { it.title.toString() })
            .containsExactly(MARK_AS_READ_ACTION_TITLE, QUICK_REPLY_ACTION_TITLE).inOrder()
        assertThat(updated.actions.map { it.actionIntent }).isEqualTo(posted.actions.map { it.actionIntent })
        assertThat(updated.actions[1].remoteInputs).hasLength(1)
        assertThat(updated.contentIntent).isEqualTo(posted.contentIntent)
        assertThat(updated.deleteIntent).isEqualTo(posted.deleteIntent)
        assertThat(updated.group).isEqualTo(posted.group)
        assertThat(updated.channelId).isEqualTo(posted.channelId)
        assertThat(updated.category).isEqualTo(posted.category)
        assertThat(updated.visibility).isEqualTo(posted.visibility)
        assertThat(updated.publicVersion).isEqualTo(posted.publicVersion)
        assertThat(updated.`when`).isEqualTo(posted.`when`)
        assertThat(updated.shortcutId).isEqualTo(posted.shortcutId)
        val before = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted))
        val after = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(updated))
        assertThat(after.conversationTitle).isEqualTo(before.conversationTitle)
        assertThat(after.isGroupConversation).isEqualTo(before.isGroupConversation)
        assertThat(after.messages.single().person?.key).isEqualTo(before.messages.single().person?.key)
        assertThat(after.messages.single().timestamp).isEqualTo(before.messages.single().timestamp)
    }

    @Test
    fun `a notification without that message is left alone`() = runTest {
        val posted = creator.roomNotification(listOf(textBefore, textAfter))
        assertThat(VoiceTranscriptNotification.rewrite(context, posted, voiceId.value) { "🎤 x" })
            .isEqualTo(VoiceTranscriptNotification.Result.Missing)
    }

    @Test
    fun `a notification that is not a chat notification is left alone`() {
        val other = NotificationCompat.Builder(context, "channel").setContentTitle("Matrix Chat").setContentText("You have 2 new messages.").build()
        assertThat(VoiceTranscriptNotification.rewrite(context, other, voiceId.value) { "🎤 x" })
            .isEqualTo(VoiceTranscriptNotification.Result.Missing)
    }

    @Test
    fun `the same text is not posted twice`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val updated = (VoiceTranscriptNotification.rewrite(context, posted, voiceId.value) { "🎤 Hello" } as VoiceTranscriptNotification.Result.Updated)
            .notification
        assertThat(VoiceTranscriptNotification.rewrite(context, updated, voiceId.value) { "🎤 Hello" })
            .isEqualTo(VoiceTranscriptNotification.Result.Unchanged)
    }

    @Test
    fun `a better transcript replaces the draft, and a caption is kept once, not stacked`() = runTest {
        val video = aNotifiableMessageEvent(eventId = voiceId, body = "From the beach")
        val posted = creator.roomNotification(listOf(video))
        val text = { transcript: String -> { original: String -> VoiceTranscriptRules.text(Kind.Video, transcript, original, keepOriginal = true) } }
        val draft = (VoiceTranscriptNotification.rewrite(context, posted, voiceId.value, text("look at ths")) as VoiceTranscriptNotification.Result.Updated)
            .notification
        assertThat(draft.texts()).containsExactly("From the beach\n🎥 look at ths")
        val final = (VoiceTranscriptNotification.rewrite(context, draft, voiceId.value, text("Look at this!")) as VoiceTranscriptNotification.Result.Updated)
            .notification
        assertThat(final.texts()).containsExactly("From the beach\n🎥 Look at this!")
    }

    @Test
    fun `a message arriving afterwards joins the notification and the transcript stays`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val updated = (VoiceTranscriptNotification.rewrite(context, posted, voiceId.value) { "🎤 Hello" } as VoiceTranscriptNotification.Result.Updated)
            .notification
        // What upstream does for the next message of the chat: build on the notification on the phone.
        val next = creator.roomNotification(listOf(voice, textAfter), existing = updated)
        assertThat(next.texts()).containsExactly("🎤 Hello", "Call me").inOrder()
        // And that one alerts again: the silent flag does not stick to real new messages.
        assertThat(next.flags and Notification.FLAG_ONLY_ALERT_ONCE).isEqualTo(0)
        assertThat(next.actions.map { it.title.toString() }).containsExactly(MARK_AS_READ_ACTION_TITLE, QUICK_REPLY_ACTION_TITLE).inOrder()
    }

    // --- one look: when is anything posted ---------------------------------------------------------

    @Test
    fun `transcript there - the notification is re-posted once, under the chat's own tag and id`() = runTest {
        val posted = creator.roomNotification(listOf(textBefore, voice))
        val setup = Setup(onPhone = { posted }, answer = { Transcript("See you at eight.", TranscriptStatus.Done) })
        assertThat(setup.updater.attempt(job, 1)).isEqualTo(Next.Stop("final transcript"))
        assertThat(setup.lookups).isEqualTo(1)
        val (tag, id, notification) = setup.posted.single()
        assertThat(tag).isEqualTo(A_ROOM_ID.value)
        assertThat(id).isEqualTo(NotificationIdProvider.getRoomMessagesNotificationId(A_SESSION_ID))
        assertThat(notification.texts()).containsExactly("Are you there?", "🎤 See you at eight.").inOrder()
    }

    @Test
    fun `in a thread the thread's notification is the one updated`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        var askedThread: ThreadId? = null
        val setup = Setup(onPhone = { posted }, answer = { Transcript("Hi", TranscriptStatus.Done) }, onThread = { askedThread = it })
        setup.updater.attempt(job.copy(threadId = A_THREAD_ID.value), 1)
        assertThat(askedThread).isEqualTo(A_THREAD_ID)
        assertThat(setup.posted.single().first).isEqualTo(NotificationCreator.messageTag(A_ROOM_ID, A_THREAD_ID))
    }

    @Test
    fun `not ready yet - nothing is posted and it looks again`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        listOf(TranscriptStatus.Pending, TranscriptStatus.None).forEach { status ->
            val setup = Setup(onPhone = { posted }, answer = { Transcript("", status) })
            assertThat(setup.updater.attempt(job, 1)).isEqualTo(Next.Retry)
            assertThat(setup.posted).isEmpty()
        }
    }

    @Test
    fun `never ready - after the last look the notification is as it was`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val setup = Setup(onPhone = { posted }, answer = { Transcript("", TranscriptStatus.None) })
        (1 until VoiceTranscriptRules.MAX_TRIES).forEach { assertThat(setup.updater.attempt(job, it)).isEqualTo(Next.Retry) }
        assertThat(setup.updater.attempt(job, VoiceTranscriptRules.MAX_TRIES)).isEqualTo(Next.Stop("no transcript in time"))
        assertThat(setup.lookups).isEqualTo(VoiceTranscriptRules.MAX_TRIES)
        assertThat(setup.posted).isEmpty()
    }

    @Test
    fun `dismissed, read or chat opened - the server is not asked and nothing is posted`() = runTest {
        val setup = Setup(onPhone = { null }, answer = { Transcript("Hello", TranscriptStatus.Done) })
        assertThat(setup.updater.attempt(job, 1)).isEqualTo(Next.Retry)
        assertThat(setup.updater.attempt(job, 2)).isEqualTo(Next.Stop("notification gone"))
        assertThat(setup.lookups).isEqualTo(0)
        assertThat(setup.posted).isEmpty()
    }

    @Test
    fun `dismissed, then a later message of the same chat notifies - the old voice message is not brought back`() = runTest {
        val newer = creator.roomNotification(listOf(textAfter))
        val setup = Setup(onPhone = { newer }, answer = { Transcript("Hello", TranscriptStatus.Done) })
        assertThat(setup.updater.attempt(job, 3)).isEqualTo(Next.Stop("notification gone"))
        assertThat(setup.lookups).isEqualTo(0)
        assertThat(setup.posted).isEmpty()
    }

    @Test
    fun `dismissed while the server was answering - nothing is posted`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        var reads = 0
        val setup = Setup(onPhone = { if (reads++ == 0) posted else null }, answer = { Transcript("Hello", TranscriptStatus.Done) })
        assertThat(setup.updater.attempt(job, 2)).isEqualTo(Next.Stop("notification gone"))
        assertThat(setup.lookups).isEqualTo(1)
        assertThat(setup.posted).isEmpty()
    }

    @Test
    fun `a message that arrived while the server was answering is kept`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val withNewer = creator.roomNotification(listOf(voice, textAfter), existing = posted)
        var reads = 0
        val setup = Setup(onPhone = { if (reads++ == 0) posted else withNewer }, answer = { Transcript("Hello", TranscriptStatus.Done) })
        setup.updater.attempt(job, 1)
        assertThat(setup.posted.single().third.texts()).containsExactly("🎤 Hello", "Call me").inOrder()
    }

    @Test
    fun `a draft is shown, then the better text, and an unchanged text is not posted again`() = runTest {
        var onPhone = creator.roomNotification(listOf(voice))
        var answer = Transcript("see you at 8", TranscriptStatus.Improving)
        val setup = Setup(onPhone = { onPhone }, answer = { answer })
        assertThat(setup.updater.attempt(job, 1)).isEqualTo(Next.Retry)
        assertThat(setup.posted).hasSize(1)
        onPhone = setup.posted.last().third
        assertThat(onPhone.texts()).containsExactly("🎤 see you at 8")

        assertThat(setup.updater.attempt(job, 2)).isEqualTo(Next.Retry)
        assertThat(setup.posted).hasSize(1)

        answer = Transcript("See you at eight.", TranscriptStatus.Done)
        assertThat(setup.updater.attempt(job, 3)).isEqualTo(Next.Stop("final transcript"))
        assertThat(setup.posted).hasSize(2)
        assertThat(setup.posted.last().third.texts()).containsExactly("🎤 See you at eight.")
    }

    @Test
    fun `switched off in Settings in the meantime - nothing is asked, nothing is posted`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val setup = Setup(onPhone = { posted }, answer = { Transcript("Hello", TranscriptStatus.Done) }, enabled = false)
        assertThat(setup.updater.attempt(job, 1)).isEqualTo(Next.Stop("switched off in Settings"))
        assertThat(setup.lookups).isEqualTo(0)
        assertThat(setup.posted).isEmpty()
    }

    @Test
    fun `the server refusing ends it, the server being away does not`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val refused = Setup(onPhone = { posted }, answer = { throw TtApi.HttpError(403, "not allowed to see this event") })
        assertThat(refused.updater.attempt(job, 1)).isEqualTo(Next.Stop("server refused (403)"))
        val away = Setup(onPhone = { posted }, answer = { throw IOException("timeout") })
        assertThat(away.updater.attempt(job, 1)).isEqualTo(Next.Retry)
        assertThat(away.updater.attempt(job, VoiceTranscriptRules.MAX_TRIES)).isEqualTo(Next.Stop("server not reachable"))
        assertThat(refused.posted + away.posted).isEmpty()
    }

    @Test
    fun `a chat the server does not transcribe is asked about once`() = runTest {
        val posted = creator.roomNotification(listOf(voice))
        val setup = Setup(onPhone = { posted }, answer = { Transcript("", TranscriptStatus.Skipped) })
        assertThat(setup.updater.attempt(job, 1)).isEqualTo(Next.Stop("the server does not transcribe this chat"))
        assertThat(setup.posted).isEmpty()
    }

    // --- helpers --------------------------------------------------------------------------------

    private inner class Setup(
        onPhone: () -> Notification?,
        answer: () -> Transcript,
        enabled: Boolean = true,
        onThread: (ThreadId?) -> Unit = {},
    ) {
        var lookups = 0
        val posted = mutableListOf<Triple<String?, Int, Notification>>()
        val updater = VoiceTranscriptUpdater(
            context = context,
            activeNotificationsProvider = FakeActiveNotificationsProvider(
                getMessageNotificationsForRoomResult = { _, _, threadId ->
                    onThread(threadId)
                    listOfNotNull(onPhone()?.let { n -> mockk<StatusBarNotification> { every { notification } returns n } })
                },
            ),
            notificationDisplayer = FakeNotificationDisplayer(
                showNotificationResult = lambdaRecorder { tag, id, notification ->
                    posted += Triple(tag, id, notification)
                    true
                },
            ),
            enabled = { enabled },
            lookup = {
                lookups++
                answer()
            },
        )
    }

    private suspend fun NotificationCreator.roomNotification(
        events: List<NotifiableMessageEvent>,
        existing: Notification? = null,
    ) = createMessagesListNotification(
        notificationAccountParams = aNotificationAccountParams(),
        roomInfo = RoomEventGroupInfo(
            sessionId = A_SESSION_ID,
            roomId = A_ROOM_ID,
            roomDisplayName = "Dana",
            hasSmartReplyError = false,
            shouldBing = true,
            customSound = null,
            isUpdated = false,
        ),
        threadId = null,
        largeIcon = null,
        lastMessageTimestamp = 123_456L,
        tickerText = "tickerText",
        existingNotification = existing,
        imageLoader = FakeImageLoader(),
        events = events,
    )

    private fun Notification.style() = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this))

    private fun Notification.texts(): List<String?> = style().messages.map { it.text?.toString() }

    private fun Notification.eventIds(): List<String?> = style().messages.map { it.extras.getString(DefaultNotificationCreator.MESSAGE_EVENT_ID) }
}
