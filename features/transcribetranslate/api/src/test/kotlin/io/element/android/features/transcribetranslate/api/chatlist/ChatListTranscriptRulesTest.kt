/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.chatlist

import com.google.common.truth.Truth.assertThat
import io.element.android.features.transcribetranslate.api.TtApi
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.Kind
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.Next
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.ServerEvent
import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscripts.toJson
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import org.junit.Test

class ChatListTranscriptRulesTest {
    private val min = 60_000L
    private val hour = 60 * min

    // --- Who gets one ---------------------------------------------------------------------------

    @Test
    fun `only with the switch on and an account on his server`() {
        assertThat(ChatListTranscriptRules.skipReason(available = true, enabled = true)).isNull()
        assertThat(ChatListTranscriptRules.skipReason(available = true, enabled = false)).isEqualTo("switched off in Settings")
        assertThat(ChatListTranscriptRules.skipReason(available = false, enabled = true)).isEqualTo("account is not on his server")
    }

    @Test
    fun `markers are the notification's`() {
        assertThat(Kind.Voice.marker).isEqualTo("🎤")
        assertThat(Kind.Audio.marker).isEqualTo("🎤")
        assertThat(Kind.Video.marker).isEqualTo("🎥")
    }

    // --- The text -------------------------------------------------------------------------------

    @Test
    fun `the label is replaced by the marker and the text`() {
        assertThat(ChatListTranscriptRules.text(Kind.Voice, "Hello there", caption = null)).isEqualTo("🎤 Hello there")
        assertThat(ChatListTranscriptRules.text(Kind.Video, "Hello there", caption = "")).isEqualTo("🎥 Hello there")
    }

    @Test
    fun `line breaks and runs of spaces become one space`() {
        assertThat(ChatListTranscriptRules.text(Kind.Audio, "  one\n\ntwo \t three\n", null)).isEqualTo("🎤 one two three")
    }

    @Test
    fun `a caption stays in front of the transcript`() {
        assertThat(ChatListTranscriptRules.text(Kind.Video, "what is said", caption = "Look at\nthis")).isEqualTo("Look at this 🎥 what is said")
    }

    @Test
    fun `a long transcript is cut with an ellipsis and never splits an emoji`() {
        val long = "a".repeat(ChatListTranscriptRules.MAX_CHARS - 1) + "😀" + "b".repeat(50)
        val text = ChatListTranscriptRules.text(Kind.Voice, long, null)
        assertThat(text).isEqualTo("🎤 " + "a".repeat(ChatListTranscriptRules.MAX_CHARS - 1) + "…")
        val exact = "c".repeat(ChatListTranscriptRules.MAX_CHARS)
        assertThat(ChatListTranscriptRules.text(Kind.Voice, exact, null)).isEqualTo("🎤 $exact")
    }

    // --- Finding the event ----------------------------------------------------------------------

    private val events = listOf(
        ServerEvent("\$newest-text", "@a:x", 50_000, "m.text"),
        ServerEvent("\$voice", "@a:x", 4_000, "m.audio"),
        ServerEvent("\$other-sender", "@b:x", 4_000, "m.audio"),
        ServerEvent("\$encrypted", "@c:x", 3_000, null),
    )

    @Test
    fun `the event with the same sender and time is picked`() {
        assertThat(ChatListTranscriptRules.pickEvent(events, 4_000, "@a:x")).isEqualTo("\$voice")
        assertThat(ChatListTranscriptRules.pickEvent(events, 4_000, "@b:x")).isEqualTo("\$other-sender")
        assertThat(ChatListTranscriptRules.pickEvent(events, 3_000, "@c:x")).isEqualTo("\$encrypted")
    }

    @Test
    fun `a readable event that is no audio or video message is never picked`() {
        assertThat(ChatListTranscriptRules.pickEvent(events, 50_000, "@a:x")).isNull()
    }

    @Test
    fun `of two events in the same millisecond the newest wins`() {
        val twins = listOf(ServerEvent("\$second", "@a:x", 1_000), ServerEvent("\$first", "@a:x", 1_000))
        assertThat(ChatListTranscriptRules.pickEvent(twins, 1_000, "@a:x")).isEqualTo("\$second")
    }

    @Test
    fun `an own message with the phone's clock matches within two seconds, the closest one`() {
        val own = listOf(ServerEvent("\$b", "@me:x", 10_900), ServerEvent("\$a", "@me:x", 9_000))
        assertThat(ChatListTranscriptRules.pickEvent(own, 10_000, "@me:x")).isEqualTo("\$b")
        assertThat(ChatListTranscriptRules.pickEvent(own, 13_000, "@me:x")).isNull()
        assertThat(ChatListTranscriptRules.pickEvent(emptyList(), 10_000, "@me:x")).isNull()
    }

    @Test
    fun `the homeserver's answer is read and malformed entries are skipped`() {
        val json = """{"chunk":[
            {"event_id":"${'$'}e1","sender":"@a:x","origin_server_ts":123,"type":"m.room.message","content":{"msgtype":"m.audio","body":"secret"}},
            {"event_id":"${'$'}e2","sender":"@a:x","origin_server_ts":100,"type":"m.room.encrypted","content":{"ciphertext":"…"}},
            {"sender":"@a:x","origin_server_ts":99},
            {"event_id":"${'$'}e4","sender":"@a:x"},
            "nonsense"
        ],"end":"t1"}"""
        assertThat(TtApi.parseRecentEvents(json)).containsExactly(
            ServerEvent("\$e1", "@a:x", 123, "m.audio"),
            ServerEvent("\$e2", "@a:x", 100, null),
        ).inOrder()
        assertThat(TtApi.parseRecentEvents("not json")).isEmpty()
        assertThat(TtApi.parseRecentEvents("{}")).isEmpty()
    }

    // --- When to look ---------------------------------------------------------------------------

    @Test
    fun `a fresh message is looked at again at the notification's times`() {
        // Seen 2 s after it was sent: next looks at 15, 30, 60, 105, 165, 240 s of age.
        var age = 2_000L
        val ages = mutableListOf<Long>()
        var looks = 1
        while (true) {
            val delay = ChatListTranscriptRules.nextLookDelayMs(age, looks) ?: break
            age += delay
            looks++
            ages += age / 1000
        }
        assertThat(ages).containsExactly(15L, 30L, 60L, 105L, 165L, 240L).inOrder()
        assertThat(looks).isEqualTo(ChatListTranscriptRules.MAX_LOOKS)
    }

    @Test
    fun `an old message gets one look and no retry`() {
        assertThat(ChatListTranscriptRules.nextLookDelayMs(ageMs = 241_000, looksDone = 1)).isNull()
        assertThat(ChatListTranscriptRules.nextLookDelayMs(ageMs = 3 * hour, looksDone = 1)).isNull()
    }

    @Test
    fun `two looks are never closer than five seconds and never more than seven`() {
        // 13 s old: the 15 s slot is too close, the next one is 30 s.
        assertThat(ChatListTranscriptRules.nextLookDelayMs(ageMs = 13_000, looksDone = 1)).isEqualTo(17_000)
        assertThat(ChatListTranscriptRules.nextLookDelayMs(ageMs = 10_000, looksDone = 1)).isEqualTo(5_000)
        assertThat(ChatListTranscriptRules.nextLookDelayMs(ageMs = 1_000, looksDone = ChatListTranscriptRules.MAX_LOOKS)).isNull()
        // A phone clock behind the server's: treated as "just sent".
        assertThat(ChatListTranscriptRules.nextLookDelayMs(ageMs = -90_000, looksDone = 1)).isEqualTo(15_000)
    }

    @Test
    fun `nothing there is remembered as long as the message is old, ten minutes to a day`() {
        assertThat(ChatListTranscriptRules.negativeTtlMs(4 * min)).isEqualTo(10 * min)
        assertThat(ChatListTranscriptRules.negativeTtlMs(3 * hour)).isEqualTo(3 * hour)
        assertThat(ChatListTranscriptRules.negativeTtlMs(90 * 24 * hour)).isEqualTo(24 * hour)
        assertThat(ChatListTranscriptRules.negativeTtlMs(-5)).isEqualTo(10 * min)
    }

    // --- After a look ---------------------------------------------------------------------------

    @Test
    fun `a final transcript is shown and that is the end`() {
        val d = ChatListTranscriptRules.afterLookup(TranscriptStatus.Done, hasText = true, ageMs = 20_000, looksDone = 2)
        assertThat(d.show).isTrue()
        assertThat(d.next).isEqualTo(Next.Stop("final transcript"))
    }

    @Test
    fun `a draft is shown and looked at again while the schedule lasts`() {
        val early = ChatListTranscriptRules.afterLookup(TranscriptStatus.Improving, hasText = true, ageMs = 20_000, looksDone = 2)
        assertThat(early.show).isTrue()
        assertThat(early.next).isEqualTo(Next.Retry(10_000))
        val late = ChatListTranscriptRules.afterLookup(TranscriptStatus.Improving, hasText = true, ageMs = 240_000, looksDone = 7)
        assertThat(late.show).isTrue()
        assertThat(late.next).isEqualTo(Next.Stop("draft transcript, no better one in time", 10 * min, persist = true))
    }

    @Test
    fun `nothing yet on a fresh message means look again, on an old one remember it`() {
        for (status in listOf(TranscriptStatus.None, TranscriptStatus.Pending)) {
            val fresh = ChatListTranscriptRules.afterLookup(status, hasText = false, ageMs = 2_000, looksDone = 1)
            assertThat(fresh.show).isFalse()
            assertThat(fresh.next).isEqualTo(Next.Retry(13_000))
            val old = ChatListTranscriptRules.afterLookup(status, hasText = false, ageMs = 2 * hour, looksDone = 1)
            assertThat(old.show).isFalse()
            assertThat(old.next).isEqualTo(Next.Stop("no transcript yet", 2 * hour, persist = true))
        }
    }

    @Test
    fun `a chat the server never transcribes is remembered for a day`() {
        val d = ChatListTranscriptRules.afterLookup(TranscriptStatus.Skipped, hasText = false, ageMs = 2_000, looksDone = 1)
        assertThat(d.show).isFalse()
        assertThat(d.next).isEqualTo(Next.Stop("the server does not transcribe this chat", 24 * hour, persist = true))
        val empty = ChatListTranscriptRules.afterLookup(TranscriptStatus.Done, hasText = false, ageMs = 2_000, looksDone = 1)
        assertThat(empty.next).isEqualTo(Next.Stop("empty transcript", 24 * hour, persist = true))
    }

    @Test
    fun `a refusal is remembered, a server problem is tried again`() {
        for (code in listOf(400, 403, 404)) {
            assertThat(ChatListTranscriptRules.afterError(code, ageMs = 2_000, looksDone = 1))
                .isEqualTo(Next.Stop("server refused ($code)", 24 * hour, persist = true))
        }
        assertThat(ChatListTranscriptRules.afterError(401, ageMs = 2_000, looksDone = 1)).isEqualTo(Next.Stop("server refused (401)", 10 * min))
        assertThat(ChatListTranscriptRules.afterError(null, ageMs = 2_000, looksDone = 1)).isEqualTo(Next.Retry(13_000))
        assertThat(ChatListTranscriptRules.afterError(502, ageMs = 2_000, looksDone = 1)).isEqualTo(Next.Retry(13_000))
        // Old message: nothing is persisted for a server problem, and it is short.
        assertThat(ChatListTranscriptRules.afterError(null, ageMs = hour, looksDone = 1)).isEqualTo(Next.Stop("server not reachable", min, persist = false))
        assertThat(ChatListTranscriptRules.afterError(500, ageMs = hour, looksDone = 1)).isEqualTo(Next.Stop("server error (500)", 10 * min, persist = false))
    }

    @Test
    fun `a message that is not on the server yet is tried again, then remembered`() {
        assertThat(ChatListTranscriptRules.afterUnresolved(ageMs = 1_000, looksDone = 1)).isEqualTo(Next.Retry(14_000))
        assertThat(ChatListTranscriptRules.afterUnresolved(ageMs = hour, looksDone = 1))
            .isEqualTo(Next.Stop("message not found on the server", hour, persist = true))
    }

    // --- What is kept on disk and what is logged ------------------------------------------------

    @Test
    fun `the saved row state survives a round trip and tolerates junk`() {
        val saved = ChatListTranscriptEngine.Saved("\$e", 123_456, "no transcript yet")
        assertThat(ChatListTranscripts.parseSaved(saved.toJson())).isEqualTo(saved)
        val bare = ChatListTranscriptEngine.Saved(null)
        assertThat(ChatListTranscripts.parseSaved(bare.toJson())).isEqualTo(bare)
        assertThat(ChatListTranscripts.parseSaved("junk")).isNull()
        assertThat(ChatListTranscripts.parseSaved("{}")).isEqualTo(ChatListTranscriptEngine.Saved(null))
    }

    @Test
    fun `the trace line is greppable and quotes values with spaces`() {
        val line = ChatListTranscriptEngine.traceLine("stopped", "!r:x", "\$e", "voice", "n" to "3", "reason" to "no transcript yet", "skip" to null)
        assertThat(line).isEqualTo("LISTTRACE kind=transcript step=stopped room=!r:x event=\$e type=voice n=3 reason=\"no transcript yet\"")
        assertThat(ChatListTranscriptEngine.traceLine("look", "!r:x", null, "video")).isEqualTo("LISTTRACE kind=transcript step=look room=!r:x event=? type=video")
    }

    @Test
    fun `the row key is the chat, the time and the sender`() {
        assertThat(ChatListTranscriptRules.key("!r:x", 42, "@a:x")).isEqualTo("!r:x|42|@a:x")
    }
}
