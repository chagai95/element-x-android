/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import timber.log.Timber

/**
 * Fork (Matrix Chat, chagai.32): one greppable line per step of "transcript into the notification",
 * in the PUSHTRACE family so a notification's whole story is in one grep:
 *
 * `PUSHTRACE kind=transcript step=<scheduled|skipped|try|shown|stopped> event=… room=… key=value…`
 *
 * The transcript itself is never logged, only its length.
 */
object VoiceTranscriptTrace {
    private const val TAG = "PushTrace"

    fun scheduled(eventId: String, roomId: String, type: String, firstTrySeconds: Long) =
        info(line("scheduled", eventId, roomId, "type" to type, "firstTryIn" to "${firstTrySeconds}s"))

    fun skipped(eventId: String, roomId: String, reason: String) =
        info(line("skipped", eventId, roomId, "reason" to reason))

    /** One look at the server: [answer] is its status ("done", "pending", "none"…) or the error. */
    fun tried(eventId: String, roomId: String, tryNumber: Int, answer: String, next: String) =
        info(line("try", eventId, roomId, "n" to tryNumber.toString(), "answer" to answer, "next" to next))

    fun shown(eventId: String, roomId: String, tryNumber: Int, chars: Int, status: String, posted: Boolean) =
        info(line("shown", eventId, roomId, "n" to tryNumber.toString(), "chars" to chars.toString(), "status" to status, "posted" to posted.toString()))

    /**
     * The end of it. [transcriptShown] false = the notification still says "Voice message".
     * A warning only when that is not the expected outcome (no transcript in time, server trouble);
     * "notification gone" or "switched off" are normal.
     */
    fun stopped(eventId: String, roomId: String, tryNumber: Int, reason: String, transcriptShown: Boolean, expected: Boolean) {
        val text = line("stopped", eventId, roomId, "n" to tryNumber.toString(), "reason" to reason, "transcriptShown" to transcriptShown.toString())
        if (transcriptShown || expected) info(text) else Timber.tag(TAG).w(text)
    }

    internal fun line(step: String, eventId: String, roomId: String, vararg fields: Pair<String, String?>): String =
        PushTrace.line("transcript", "step" to step, "event" to eventId, "room" to roomId, *fields)

    private fun info(text: String) = Timber.tag(TAG).i(text)
}
