/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.chatlist

import io.element.android.features.transcribetranslate.api.model.TranscriptStatus

/**
 * Fork (Matrix Chat, chagai.33): the transcript of a voice message in the **chat list** — a row whose
 * latest message is a voice / audio / video message reads "🎤 the text" instead of "Voice message".
 *
 * Every decision is in here, no Android (tested in `ChatListTranscriptRulesTest`). The list never
 * asks the server to transcribe: it only looks up what the server already has (his server
 * transcribes by itself, usually within 20–90 s), a few times for a fresh message, once for an old
 * one, and remembers "nothing there" for a while.
 */
object ChatListTranscriptRules {
    /** Same three kinds and markers as the notification (chagai.32) and the timeline (chagai.29). */
    enum class Kind(val wire: String, val marker: String) {
        Voice("voice", "🎤"),
        Audio("audio", "🎤"),
        Video("video", "🎥"),
    }

    /** A row must stay on screen this long before anything is asked (a fling asks nothing). */
    const val SETTLE_MS = 400L

    /**
     * Seconds after the message was sent at which the list looks again — the notification's schedule.
     * A row seen for the first time is looked up at once; after that only at these times, so a fresh
     * message gets at most [MAX_LOOKS] looks and an old one exactly one.
     */
    val LOOK_AT_SECONDS = listOf(15L, 30L, 60L, 105L, 165L, 240L)

    /** One at-once look + the six scheduled ones. */
    const val MAX_LOOKS = 7

    /** Two looks are never closer than this. */
    const val MIN_GAP_MS = 5_000L

    /** The row shows two lines; a longer transcript ends in "…" (the chat has the whole text). */
    const val MAX_CHARS = 300

    /** How many list look-ups may be on the wire at once. */
    const val MAX_PARALLEL = 2

    /** After the server could not be reached, nothing is asked for this long (all rows). */
    const val UNREACHABLE_PAUSE_MS = 60_000L

    const val NEGATIVE_MIN_MS = 10 * 60_000L
    const val NEGATIVE_MAX_MS = 24 * 3_600_000L

    /** When the newest events of a chat are asked for, to find this message's id. */
    const val RESOLVE_LIMIT = 20

    /** An own message that was just sent carries the phone's clock, not the server's. */
    const val RESOLVE_TOLERANCE_MS = 2_000L

    /** The key of one row state: the chat and its latest message (the list has no event id). */
    fun key(roomId: String, timestamp: Long, senderId: String): String = "$roomId|$timestamp|$senderId"

    /**
     * Why this row gets no transcript, or null when it does. Only an account on his own server:
     * no other server must ever see this account's token.
     */
    fun skipReason(available: Boolean, enabled: Boolean): String? = when {
        !enabled -> "switched off in Settings"
        !available -> "account is not on his server"
        else -> null
    }

    // --- Finding the event id -----------------------------------------------------------------

    /** One of the newest events of a chat, as the homeserver lists them (newest first). */
    data class ServerEvent(
        val eventId: String,
        val sender: String,
        val timestamp: Long,
        /** `msgtype` when the event is not encrypted, else null. */
        val msgType: String? = null,
    )

    /**
     * The room list knows the latest message's sender and time but not its id. Pick it from the
     * chat's newest events: same sender and the very same server time, newest first; else (an own
     * message sent a moment ago still carries the phone's clock) the closest one of that sender
     * within [RESOLVE_TOLERANCE_MS]. A readable event that is no audio / video message is never it.
     */
    fun pickEvent(events: List<ServerEvent>, timestamp: Long, senderId: String): String? {
        val candidates = events.filter { it.sender == senderId && (it.msgType == null || it.msgType in MEDIA_MSGTYPES) }
        candidates.firstOrNull { it.timestamp == timestamp }?.let { return it.eventId }
        return candidates
            .filter { kotlin.math.abs(it.timestamp - timestamp) <= RESOLVE_TOLERANCE_MS }
            .minByOrNull { kotlin.math.abs(it.timestamp - timestamp) }
            ?.eventId
    }

    private val MEDIA_MSGTYPES = setOf("m.audio", "m.video")

    // --- When to look, when to stop -----------------------------------------------------------

    sealed interface Next {
        /** Look again in [delayMs] (while the row is still on screen and still the latest message). */
        data class Retry(val delayMs: Long) : Next

        /**
         * Finished for now. [negativeForMs] > 0: do not ask about this message again for that long
         * ([persist]: also after an app restart).
         */
        data class Stop(val reason: String, val negativeForMs: Long = 0, val persist: Boolean = false) : Next
    }

    /** What one look decided: whether to show the text, and what comes next. */
    data class Decision(val show: Boolean, val next: Next)

    /**
     * How long "nothing there" is remembered: as long as the message is old, between 10 minutes and a
     * day. A transcript that is not there 5 minutes after the message may still come (a long video);
     * one that is not there after a day will not.
     */
    fun negativeTtlMs(ageMs: Long): Long = ageMs.coerceIn(NEGATIVE_MIN_MS, NEGATIVE_MAX_MS)

    /** The delay to the next scheduled look for a message of this age, or null when there is none left. */
    fun nextLookDelayMs(ageMs: Long, looksDone: Int): Long? {
        if (looksDone >= MAX_LOOKS) return null
        val age = ageMs.coerceAtLeast(0)
        val nextAt = LOOK_AT_SECONDS.map { it * 1000 }.firstOrNull { it >= age + MIN_GAP_MS } ?: return null
        return nextAt - age
    }

    fun afterLookup(status: TranscriptStatus, hasText: Boolean, ageMs: Long, looksDone: Int): Decision = when (status) {
        TranscriptStatus.Done ->
            if (hasText) {
                Decision(true, Next.Stop("final transcript"))
            } else {
                Decision(false, Next.Stop("empty transcript", NEGATIVE_MAX_MS, persist = true))
            }
        // A draft: show it now, and look again for the better version.
        TranscriptStatus.Improving ->
            if (hasText) Decision(true, retryOrStop(ageMs, looksDone, "draft transcript, no better one in time")) else notYet(ageMs, looksDone)
        TranscriptStatus.Pending,
        TranscriptStatus.None -> notYet(ageMs, looksDone)
        TranscriptStatus.Skipped -> Decision(false, Next.Stop("the server does not transcribe this chat", NEGATIVE_MAX_MS, persist = true))
    }

    /** [httpCode] is null when the server could not be reached at all. */
    fun afterError(httpCode: Int?, ageMs: Long, looksDone: Int): Next = when (httpCode) {
        // Not allowed to see the event, bad request, unknown: asking again changes nothing.
        400, 403, 404 -> Next.Stop("server refused ($httpCode)", NEGATIVE_MAX_MS, persist = true)
        // The login was refused: nothing will work for a while, but it is not this message's fault.
        401 -> Next.Stop("server refused (401)", NEGATIVE_MIN_MS)
        null -> retryOrStop(ageMs, looksDone, "server not reachable", persist = false, negativeMs = UNREACHABLE_PAUSE_MS)
        else -> retryOrStop(ageMs, looksDone, "server error ($httpCode)", persist = false, negativeMs = NEGATIVE_MIN_MS)
    }

    /** The message was not among the chat's newest events (yet). */
    fun afterUnresolved(ageMs: Long, looksDone: Int): Next = retryOrStop(ageMs, looksDone, "message not found on the server")

    private fun notYet(ageMs: Long, looksDone: Int) = Decision(false, retryOrStop(ageMs, looksDone, "no transcript yet"))

    private fun retryOrStop(
        ageMs: Long,
        looksDone: Int,
        reasonWhenLast: String,
        persist: Boolean = true,
        negativeMs: Long = negativeTtlMs(ageMs),
    ): Next = nextLookDelayMs(ageMs, looksDone)?.let { Next.Retry(it) } ?: Next.Stop(reasonWhenLast, negativeMs, persist)

    // --- The text -----------------------------------------------------------------------------

    /**
     * What the row shows after the sender's name: "🎤 the text". A caption the sender wrote stays in
     * front ("caption 🎤 the text"); the "Voice message" label or a bare file name is replaced.
     * Line breaks become spaces (the row has two lines and ellipsises by itself).
     */
    fun text(kind: Kind, transcript: String, caption: String?): String {
        val clean = transcript.trim().replace(WHITESPACE, " ")
        val shown = if (clean.length > MAX_CHARS) {
            clean.take(MAX_CHARS).dropLastWhile { it.isHighSurrogate() }.trimEnd() + "…"
        } else {
            clean
        }
        val line = kind.marker + " " + shown
        val cleanCaption = caption?.trim()?.replace(WHITESPACE, " ").orEmpty()
        return if (cleanCaption.isEmpty()) line else cleanCaption.take(MAX_CAPTION_CHARS).dropLastWhile { it.isHighSurrogate() } + " " + line
    }

    private const val MAX_CAPTION_CHARS = 120
    private val WHITESPACE = Regex("\\s+")
}
