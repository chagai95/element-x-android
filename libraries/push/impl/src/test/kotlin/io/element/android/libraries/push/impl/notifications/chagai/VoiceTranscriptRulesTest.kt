/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Kind
import io.element.android.libraries.push.impl.notifications.chagai.VoiceTranscriptRules.Next
import org.junit.Test

class VoiceTranscriptRulesTest {
    private val me = "@me:chagai.website"
    private val last = VoiceTranscriptRules.MAX_TRIES

    // --- which messages qualify ---------------------------------------------------------------

    @Test
    fun `voice, audio and video messages are the transcribable ones`() {
        val source = MediaSource("mxc://chagai.website/abc")
        assertThat(VoiceMessageType("voice.ogg", null, null, source, null, null).transcriptKind()).isEqualTo(Kind.Voice)
        assertThat(AudioMessageType("song.mp3", null, null, source, null).transcriptKind()).isEqualTo(Kind.Audio)
        assertThat(VideoMessageType("clip.mp4", null, null, source, null).transcriptKind()).isEqualTo(Kind.Video)
        assertThat(TextMessageType("hello", null).transcriptKind()).isNull()
        assertThat(ImageMessageType("a.jpg", null, null, source, null).transcriptKind()).isNull()
        assertThat(FileMessageType("a.pdf", null, null, source, null).transcriptKind()).isNull()
    }

    @Test
    fun `a voice, audio or video message of his own account qualifies`() {
        Kind.entries.forEach { kind ->
            assertThat(VoiceTranscriptRules.skipReason(kind, me, outgoing = false) { true }).isNull()
        }
    }

    @Test
    fun `any other message does not`() {
        assertThat(VoiceTranscriptRules.skipReason(null, me, outgoing = false) { true }).isEqualTo("not a voice, audio or video message")
    }

    @Test
    fun `his own quick reply does not`() {
        assertThat(VoiceTranscriptRules.skipReason(Kind.Voice, me, outgoing = true) { true }).isEqualTo("own message")
    }

    @Test
    fun `an account on another server never qualifies, and the setting is not even read`() {
        var asked = false
        val reason = VoiceTranscriptRules.skipReason(Kind.Voice, "@alice:matrix.org", outgoing = false) {
            asked = true
            true
        }
        assertThat(reason).isEqualTo("account is not on chagai.website")
        assertThat(asked).isFalse()
        // A look-alike server name is not his server.
        assertThat(VoiceTranscriptRules.skipReason(Kind.Voice, "@me:notchagai.website.evil.com", outgoing = false) { true }).isNotNull()
    }

    @Test
    fun `switched off in Settings means no transcript in notifications`() {
        assertThat(VoiceTranscriptRules.skipReason(Kind.Voice, me, outgoing = false) { false }).isEqualTo("switched off in Settings")
    }

    // --- when to look -------------------------------------------------------------------------

    @Test
    fun `six looks, at 15, 30, 60, 105, 165 and 240 seconds`() {
        assertThat(VoiceTranscriptRules.trySchedule()).containsExactly(15L, 30L, 60L, 105L, 165L, 240L).inOrder()
        assertThat(VoiceTranscriptRules.trySchedule()).hasSize(VoiceTranscriptRules.MAX_TRIES)
    }

    // --- the notification is not there ----------------------------------------------------------

    @Test
    fun `a notification missing at the first look may not be up yet`() {
        assertThat(VoiceTranscriptRules.whenNotificationMissing(1)).isEqualTo(Next.Retry)
    }

    @Test
    fun `missing after that means dismissed, read or chat opened - stop for good`() {
        (2..last).forEach {
            assertThat(VoiceTranscriptRules.whenNotificationMissing(it)).isEqualTo(Next.Stop("notification gone"))
        }
    }

    // --- what the server answered ---------------------------------------------------------------

    @Test
    fun `a final transcript is shown and that is the end`() {
        val decision = VoiceTranscriptRules.afterLookup(1, TranscriptStatus.Done, hasText = true)
        assertThat(decision.show).isTrue()
        assertThat(decision.next).isEqualTo(Next.Stop("final transcript"))
    }

    @Test
    fun `a final but empty transcript leaves the notification alone`() {
        val decision = VoiceTranscriptRules.afterLookup(1, TranscriptStatus.Done, hasText = false)
        assertThat(decision.show).isFalse()
        assertThat(decision.next).isEqualTo(Next.Stop("empty transcript"))
    }

    @Test
    fun `a draft is shown at once and the better version is looked for`() {
        val decision = VoiceTranscriptRules.afterLookup(2, TranscriptStatus.Improving, hasText = true)
        assertThat(decision.show).isTrue()
        assertThat(decision.next).isEqualTo(Next.Retry)
    }

    @Test
    fun `a draft at the last look stays`() {
        val decision = VoiceTranscriptRules.afterLookup(last, TranscriptStatus.Improving, hasText = true)
        assertThat(decision.show).isTrue()
        assertThat(decision.next).isInstanceOf(Next.Stop::class.java)
    }

    @Test
    fun `nothing stored yet means look again`() {
        listOf(TranscriptStatus.Pending, TranscriptStatus.None).forEach { status ->
            (1 until last).forEach { n ->
                val decision = VoiceTranscriptRules.afterLookup(n, status, hasText = false)
                assertThat(decision.show).isFalse()
                assertThat(decision.next).isEqualTo(Next.Retry)
            }
        }
        assertThat(VoiceTranscriptRules.afterLookup(3, TranscriptStatus.Improving, hasText = false).next).isEqualTo(Next.Retry)
    }

    @Test
    fun `nothing at the last look - the notification stays as it is`() {
        val decision = VoiceTranscriptRules.afterLookup(last, TranscriptStatus.None, hasText = false)
        assertThat(decision.show).isFalse()
        assertThat(decision.next).isEqualTo(Next.Stop("no transcript in time"))
    }

    @Test
    fun `a chat the server never transcribes is not asked about again`() {
        val decision = VoiceTranscriptRules.afterLookup(1, TranscriptStatus.Skipped, hasText = false)
        assertThat(decision.show).isFalse()
        assertThat(decision.next).isEqualTo(Next.Stop("the server does not transcribe this chat"))
    }

    @Test
    fun `a refused request is not repeated`() {
        listOf(400, 401, 403, 404).forEach { code ->
            assertThat(VoiceTranscriptRules.afterError(1, code)).isEqualTo(Next.Stop("server refused ($code)"))
        }
    }

    @Test
    fun `no connection or a server error is tried again, up to the last look`() {
        assertThat(VoiceTranscriptRules.afterError(1, null)).isEqualTo(Next.Retry)
        assertThat(VoiceTranscriptRules.afterError(4, 502)).isEqualTo(Next.Retry)
        assertThat(VoiceTranscriptRules.afterError(last, null)).isEqualTo(Next.Stop("server not reachable"))
        assertThat(VoiceTranscriptRules.afterError(last, 500)).isEqualTo(Next.Stop("server error (500)"))
    }

    // --- the text -------------------------------------------------------------------------------

    @Test
    fun `a voice message reads as microphone plus text`() {
        assertThat(VoiceTranscriptRules.text(Kind.Voice, "See you at eight.", "Voice message", keepOriginal = false))
            .isEqualTo("🎤 See you at eight.")
    }

    @Test
    fun `a video has its own marker and a file name is replaced`() {
        assertThat(VoiceTranscriptRules.text(Kind.Video, "Look at this", "VID-20261206.mp4", keepOriginal = false))
            .isEqualTo("🎥 Look at this")
    }

    @Test
    fun `a caption the sender wrote is kept above the transcript`() {
        assertThat(VoiceTranscriptRules.text(Kind.Video, "Look at this", "From the beach", keepOriginal = true))
            .isEqualTo("From the beach\n🎥 Look at this")
        assertThat(VoiceTranscriptRules.text(Kind.Audio, "Hello", "  ", keepOriginal = true)).isEqualTo("🎤 Hello")
        assertThat(VoiceTranscriptRules.text(Kind.Audio, "Hello", null, keepOriginal = true)).isEqualTo("🎤 Hello")
    }

    @Test
    fun `line breaks and runs of spaces become single spaces`() {
        assertThat(VoiceTranscriptRules.text(Kind.Voice, "  one\n\ntwo \t three  ", null, keepOriginal = false)).isEqualTo("🎤 one two three")
    }

    @Test
    fun `a long transcript is not cut to a line, only capped far out`() {
        val long = "word ".repeat(150).trim()
        assertThat(long.length).isLessThan(VoiceTranscriptRules.MAX_CHARS)
        assertThat(VoiceTranscriptRules.text(Kind.Voice, long, null, keepOriginal = false)).isEqualTo("🎤 $long")
    }

    @Test
    fun `beyond the cap it ends in an ellipsis`() {
        val text = VoiceTranscriptRules.text(Kind.Voice, "a".repeat(VoiceTranscriptRules.MAX_CHARS + 500), null, keepOriginal = false)
        assertThat(text).isEqualTo("🎤 " + "a".repeat(VoiceTranscriptRules.MAX_CHARS) + "…")
    }

    @Test
    fun `the cap never splits an emoji in two`() {
        val text = VoiceTranscriptRules.text(Kind.Voice, "a".repeat(VoiceTranscriptRules.MAX_CHARS - 1) + "😀😀", null, keepOriginal = false)
        assertThat(text).isEqualTo("🎤 " + "a".repeat(VoiceTranscriptRules.MAX_CHARS - 1) + "…")
    }

    // --- what the worker is handed ----------------------------------------------------------------

    @Test
    fun `the job survives WorkManager's data and carries no message text`() {
        val job = VoiceTranscriptJob(me, "!room:chagai.website", "\$event", "\$thread", Kind.Video, keepOriginal = true)
        val data = job.toData()
        assertThat(VoiceTranscriptJob.from(data)).isEqualTo(job)
        assertThat(data.keyValueMap.keys).containsExactly("session_id", "room_id", "event_id", "thread_id", "kind", "keep_original")
        val noThread = job.copy(threadId = null, kind = Kind.Voice, keepOriginal = false)
        assertThat(VoiceTranscriptJob.from(noThread.toData())).isEqualTo(noThread)
    }

    @Test
    fun `the trace line names the step and never holds the text`() {
        assertThat(VoiceTranscriptTrace.line("shown", "\$e", "!r:chagai.website", "n" to "2", "chars" to "42"))
            .isEqualTo("PUSHTRACE kind=transcript step=shown event=\$e room=!r:chagai.website n=2 chars=42")
    }
}
