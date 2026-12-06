/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.home.impl.chagai

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.datasource.aRoomListRoomSummaryFactory
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.Kind
import io.element.android.features.transcribetranslate.api.chatlist.previewWith
import io.element.android.libraries.eventformatter.api.RoomLatestEventFormatter
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.room.aRemoteLatestEvent
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import org.junit.Test

class ChatListVoicePreviewTest {
    private val source = MediaSource("mxc://chagai.website/abc")

    private fun voice(caption: String? = null) = VoiceMessageType("Voice message.ogg", caption, null, source, null, null)
    private fun audio(caption: String? = null) = AudioMessageType("song.mp3", caption, null, source, null)
    private fun video(caption: String? = null) = VideoMessageType("clip.mp4", caption, null, source, null)

    /** Upstream's shape: bold sender, ": ", the message; no sender in a 1:1 chat. */
    private class Formatter(private val body: String) : RoomLatestEventFormatter {
        var calls = 0

        override fun format(latestEvent: LatestEventValue.Local, isDmRoom: Boolean): CharSequence = body

        override fun format(latestEvent: LatestEventValue.Remote, isDmRoom: Boolean): CharSequence {
            calls++
            return if (isDmRoom) {
                body
            } else {
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Alice") }
                    append(": ")
                    append(body)
                }
            }
        }
    }

    private fun summary(type: MessageType, own: Boolean = false, members: Long = 3) = aRoomSummary(
        info = aRoomInfo(id = A_ROOM_ID, isDm = false, activeMembersCount = members),
        latestEventValue = aRemoteLatestEvent(content = aMessageContent(messageType = type), isOwn = own),
    )

    // --- Which latest messages qualify ----------------------------------------------------------

    @Test
    fun `voice, audio and video messages qualify, with the notification's kinds`() {
        val formatter = Formatter("Voice message")
        assertThat(summary(voice()).chatListVoice(formatter, isDmRoom = true)?.kind).isEqualTo(Kind.Voice)
        assertThat(summary(audio()).chatListVoice(formatter, isDmRoom = true)?.kind).isEqualTo(Kind.Audio)
        assertThat(summary(video()).chatListVoice(formatter, isDmRoom = true)?.kind).isEqualTo(Kind.Video)
    }

    @Test
    fun `text, images and files do not qualify and the formatter is not asked again for them`() {
        val formatter = Formatter("hello")
        assertThat(summary(TextMessageType("hello", null)).chatListVoice(formatter, isDmRoom = false)).isNull()
        assertThat(summary(ImageMessageType("a.jpg", null, null, source, null)).chatListVoice(formatter, isDmRoom = false)).isNull()
        assertThat(summary(FileMessageType("a.pdf", null, null, source, null)).chatListVoice(formatter, isDmRoom = false)).isNull()
        assertThat(formatter.calls).isEqualTo(0)
    }

    @Test
    fun `a message that is still being sent, an invite and an empty chat do not qualify`() {
        val formatter = Formatter("Voice message")
        val sending = LatestEventValue.Local(
            timestamp = 1,
            content = aMessageContent(messageType = voice()),
            senderId = A_USER_ID,
            senderProfile = aRemoteLatestEvent().senderProfile,
            isSending = true,
        )
        assertThat(aRoomSummary(latestEventValue = sending).chatListVoice(formatter, isDmRoom = true)).isNull()
        assertThat(aRoomSummary(latestEventValue = LatestEventValue.None).chatListVoice(formatter, isDmRoom = true)).isNull()
    }

    @Test
    fun `an own voice message qualifies like any other`() {
        val row = summary(voice(), own = true).chatListVoice(Formatter("Voice message"), isDmRoom = true)
        assertThat(row?.kind).isEqualTo(Kind.Voice)
    }

    @Test
    fun `the row carries the chat, the time and the sender of the message`() {
        val summary = summary(voice())
        val latest = summary.latestEvent as LatestEventValue.Remote
        val row = summary.chatListVoice(Formatter("Voice message"), isDmRoom = true)!!
        assertThat(row.roomId).isEqualTo(A_ROOM_ID.value)
        assertThat(row.timestamp).isEqualTo(latest.timestamp)
        assertThat(row.senderId).isEqualTo(latest.senderId.value)
        assertThat(row.key).isEqualTo("${A_ROOM_ID.value}|${latest.timestamp}|${latest.senderId.value}")
    }

    @Test
    fun `a caption is kept, a file name is not a caption`() {
        val formatter = Formatter("x")
        assertThat(summary(video(caption = "Look")).chatListVoice(formatter, true)?.caption).isEqualTo("Look")
        assertThat(summary(video()).chatListVoice(formatter, true)?.caption).isNull()
        assertThat(summary(audio(caption = "  ")).chatListVoice(formatter, true)?.caption).isNull()
    }

    // --- The sender in front ("Name: ") ---------------------------------------------------------

    @Test
    fun `in a group the sender prefix is upstream's own, bold included`() {
        val row = summary(voice()).chatListVoice(Formatter("Voice message"), isDmRoom = false)!!
        val prefix = row.prefix as AnnotatedString
        assertThat(prefix.text).isEqualTo("Alice: ")
        assertThat(prefix.spanStyles.single().item.fontWeight).isEqualTo(FontWeight.Bold)
        val preview = row.previewWith("see you at eight")
        assertThat(preview.text).isEqualTo("Alice: 🎤 see you at eight")
        assertThat(preview.spanStyles.single().end).isEqualTo("Alice".length)
    }

    @Test
    fun `in a chat of two there is no sender prefix`() {
        val formatter = Formatter("Voice message")
        val row = summary(voice()).chatListVoice(formatter, isDmRoom = true)!!
        assertThat(row.prefix.toString()).isEmpty()
        assertThat(row.previewWith("see you at eight").text).isEqualTo("🎤 see you at eight")
        assertThat(formatter.calls).isEqualTo(0)
    }

    @Test
    fun `a video with a caption keeps the caption in front of the transcript`() {
        val row = summary(video(caption = "Look at this")).chatListVoice(Formatter("Video: Look at this"), isDmRoom = false)!!
        assertThat(row.previewWith("what is said").text).isEqualTo("Alice: Look at this 🎥 what is said")
    }

    @Test
    fun `the prefix is found in a preview that was cut at the end, and is empty when nothing lines up`() {
        val body = "Video: " + "a".repeat(600)
        assertThat(senderPrefix(full = ("Bob: $body").take(500), bare = body.take(500)).toString()).isEqualTo("Bob: ")
        assertThat(senderPrefix(full = "Bob: Voice message", bare = "Voice message").toString()).isEqualTo("Bob: ")
        assertThat(senderPrefix(full = "Voice message", bare = "Voice message").toString()).isEmpty()
        assertThat(senderPrefix(full = "something else entirely", bare = "Voice message").toString()).isEmpty()
        assertThat(senderPrefix(full = null, bare = "Voice message").toString()).isEmpty()
        assertThat(senderPrefix(full = "Bob: x", bare = null).toString()).isEmpty()
    }

    // --- The factory hook -----------------------------------------------------------------------

    @Test
    fun `the factory marks a voice row and leaves every other row alone`() {
        val factory = aRoomListRoomSummaryFactory(roomLatestEventFormatter = Formatter("Voice message"))
        assertThat(factory.create(summary(voice())).chagaiVoice?.kind).isEqualTo(Kind.Voice)
        assertThat(factory.create(summary(voice(), members = 2)).chagaiVoice?.prefix.toString()).isEmpty()
        assertThat(factory.create(summary(TextMessageType("hi", null))).chagaiVoice).isNull()
    }
}
