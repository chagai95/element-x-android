/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus

/**
 * Fork (Matrix Chat, chagai.32): the transcript of a voice message in its notification — every
 * decision, no Android in here (tested in `VoiceTranscriptRulesTest`).
 *
 * The notification appears at once, as before ("Voice message"). His server transcribes the note by
 * itself, usually within 20–90 s, so the app asks the server's *lookup-only* endpoint a few times
 * and, when the text is there, quietly rewrites that one line of the existing notification to
 * "🎤 the text". It never asks the server to transcribe, and it never brings back a notification
 * that is gone (dismissed, read, chat opened).
 */
object VoiceTranscriptRules {
    /** What kind of message it is; the marker stays in front of the text so it still reads as a voice message. */
    enum class Kind(val wire: String, val marker: String) {
        Voice("voice", "🎤"),
        Audio("audio", "🎤"),
        Video("video", "🎥");

        companion object {
            fun from(wire: String?): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    /** The first look, this long after the notification. */
    const val FIRST_TRY_SECONDS = 15L

    /** WorkManager's linear backoff: try n+1 comes n × this after try n. */
    const val BACKOFF_SECONDS = 15L

    /** After this many looks the notification is left as it is. */
    const val MAX_TRIES = 6

    /** Longer transcripts end in "…" (the chat has the whole text). */
    const val MAX_CHARS = 1000

    /** Seconds after the notification at which each look happens: 15, 30, 60, 105, 165, 240. */
    fun trySchedule(): List<Long> = (1..MAX_TRIES).runningFold(0L) { at, n ->
        if (n == 1) FIRST_TRY_SECONDS else at + (n - 1) * BACKOFF_SECONDS
    }.drop(1)

    /**
     * Why this message gets no transcript in its notification, or null when it does.
     * Only an account on his own server: no other server must ever see this account's token.
     */
    fun skipReason(kind: Kind?, userId: String, outgoing: Boolean, enabled: () -> Boolean): String? = when {
        kind == null -> "not a voice, audio or video message"
        outgoing -> "own message"
        !userId.endsWith(":" + TtHook.HOME_SERVER_NAME) -> "account is not on " + TtHook.HOME_SERVER_NAME
        // Asked last: the Settings file is only read for a message that could qualify.
        !enabled() -> "switched off in Settings"
        else -> null
    }

    sealed interface Next {
        /** Look again later (WorkManager's backoff decides when). */
        data object Retry : Next

        /** Finished, for the reason given (it goes into the log). */
        data class Stop(val reason: String) : Next
    }

    /** What one look decided: whether to put the text into the notification, and what comes next. */
    data class Decision(val show: Boolean, val next: Next)

    /**
     * The notification for this message is not on the phone. On the very first look it may simply not
     * be up yet; after that it is gone for good (dismissed, read, chat opened, app locked) — stop,
     * and never post it again.
     */
    fun whenNotificationMissing(tryNumber: Int): Next =
        if (tryNumber <= 1) Next.Retry else Next.Stop("notification gone")

    fun afterLookup(tryNumber: Int, status: TranscriptStatus, hasText: Boolean): Decision = when (status) {
        TranscriptStatus.Done ->
            if (hasText) Decision(true, Next.Stop("final transcript")) else Decision(false, Next.Stop("empty transcript"))
        // A draft: show it now, and look again for the better version.
        TranscriptStatus.Improving ->
            if (hasText) Decision(true, retryOrStop(tryNumber, "draft transcript, no better one in time")) else notYet(tryNumber)
        TranscriptStatus.Pending,
        TranscriptStatus.None -> notYet(tryNumber)
        TranscriptStatus.Skipped -> Decision(false, Next.Stop("the server does not transcribe this chat"))
    }

    /** [httpCode] is null when the server could not be reached at all. */
    fun afterError(tryNumber: Int, httpCode: Int?): Next = when (httpCode) {
        // Wrong login, not allowed to see the event, bad request: asking again changes nothing.
        400, 401, 403, 404 -> Next.Stop("server refused ($httpCode)")
        else -> retryOrStop(tryNumber, if (httpCode == null) "server not reachable" else "server error ($httpCode)")
    }

    private fun notYet(tryNumber: Int) = Decision(false, retryOrStop(tryNumber, "no transcript in time"))

    private fun retryOrStop(tryNumber: Int, reasonWhenLast: String): Next =
        if (tryNumber >= MAX_TRIES) Next.Stop(reasonWhenLast) else Next.Retry

    /**
     * The line the notification shows: "🎤 the text". [original] is what the notification said before
     * ("Voice message", a file name, or a caption); a caption is kept on its own line above
     * ([keepOriginal]), a label or file name is replaced.
     */
    fun text(kind: Kind, transcript: String, original: String?, keepOriginal: Boolean): String {
        val clean = transcript.trim().replace(WHITESPACE, " ")
        val shown = if (clean.length > MAX_CHARS) {
            clean.take(MAX_CHARS).dropLastWhile { it.isHighSurrogate() }.trimEnd() + "…"
        } else {
            clean
        }
        val line = kind.marker + " " + shown
        return if (keepOriginal && !original.isNullOrBlank()) original.trimEnd() + "\n" + line else line
    }

    private val WHITESPACE = Regex("\\s+")
}
