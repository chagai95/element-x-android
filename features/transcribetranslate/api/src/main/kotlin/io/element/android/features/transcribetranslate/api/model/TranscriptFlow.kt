/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import kotlinx.coroutines.delay

/**
 * Fork (chagai.22): the lookup → poll machine behind a voice message's transcript, ported from
 * Cinny's `transcriptFlow.ts` so both apps behave alike.
 *
 * 1. [run] asks once (POST /transcribe, or the lookup-only GET when just peeking).
 * 2. While the answer is a draft (`improving`) or the server is still working on it (`pending`),
 *    it polls the cheap lookup every [pollIntervalMs] for at most [maxPollMs] and hands every
 *    better version to `onUpdate`. Poll failures are ignored: the screen keeps what it has.
 *
 * Time is injected so the tests drive it without real clocks.
 */
class TranscriptFlow(
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val now: () -> Long = System::currentTimeMillis,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
    private val maxPollMs: Long = MAX_POLL_MS,
) {
    suspend fun run(
        request: suspend () -> Transcript,
        poll: suspend () -> Transcript?,
        onUpdate: (Transcript) -> Unit,
    ): Transcript {
        val first = request()
        onUpdate(first)
        return pollForBetter(first, poll, onUpdate)
    }

    suspend fun pollForBetter(
        start: Transcript,
        poll: suspend () -> Transcript?,
        onUpdate: (Transcript) -> Unit,
    ): Transcript {
        var current = start
        val began = now()
        while (current.isUnfinished() && now() - began < maxPollMs) {
            sleep(pollIntervalMs)
            val next = runCatching { poll() }.getOrNull() ?: continue
            // A stored transcript never goes away, so an empty answer is a glitch, not news —
            // except that a pending note can legitimately turn into "skipped".
            val acceptable = (next.hasText && (next.status == TranscriptStatus.Done || next.status == TranscriptStatus.Improving)) ||
                (!current.hasText && next.status == TranscriptStatus.Skipped)
            if (acceptable && changed(current, next)) {
                current = next
                onUpdate(current)
            }
        }
        return current
    }

    private fun Transcript.isUnfinished() = status == TranscriptStatus.Improving || (status == TranscriptStatus.Pending && !hasText)

    private fun changed(a: Transcript, b: Transcript) =
        a.text != b.text || a.model != b.model || a.status != b.status || a.polished != b.polished || a.source != b.source

    companion object {
        const val POLL_INTERVAL_MS = 5_000L
        const val MAX_POLL_MS = 120_000L
    }
}

/** The small grey line under a transcript — `describeTranscript` in Cinny. */
data class TranscriptOrigin(val kind: Kind, val model: String?, val polished: Boolean, val ts: Long?) {
    enum class Kind { Automatic, EarlierInApp, JustNow }

    companion object {
        fun of(t: Transcript) = TranscriptOrigin(
            kind = when (t.source) {
                TranscriptSource.Daemon -> Kind.Automatic
                TranscriptSource.App -> Kind.EarlierInApp
                TranscriptSource.Live, null -> Kind.JustNow
            },
            model = t.model,
            polished = t.polished,
            ts = t.ts.takeIf { t.source != TranscriptSource.Live },
        )
    }
}
