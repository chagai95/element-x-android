/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.exception.NotificationResolverException
import org.junit.Test

class SilentEventsTest {
    /** The message the app logged on 2026-11-26 for a WhatsApp poll vote. */
    private val pollAnswer = "msg=Unsupported Event Type: 'org.matrix.msc3381.poll.response', " +
        "details=Unsupported Event Type: 'org.matrix.msc3381.poll.response'"

    /** The message the app logged on 2026-12-19 (newer SDK: double quotes) — this one slipped through. */
    private val pollAnswerDoubleQuoted = "msg=Unsupported Event Type: \"org.matrix.msc3381.poll.response\", " +
        "details=Unsupported Event Type: \"org.matrix.msc3381.poll.response\""

    @Test
    fun `poll answers are silent whichever quotes the SDK uses`() {
        assertThat(SilentEvents.isSilent(pollAnswerDoubleQuoted)).isTrue()
        assertThat(SilentEvents.isSilent("Unsupported Event Type: \"m.poll.end\"")).isTrue()
        assertThat(SilentEvents.isSilent("Unsupported Event Type: \"org.matrix.msc3381.poll.start\"")).isFalse()
        val silenced = SilentEvents.filter(Result.failure<String>(NotificationResolverException.UnknownError(pollAnswerDoubleQuoted)))
        assertThat(silenced.exceptionOrNull()).isEqualTo(NotificationResolverException.EventFilteredOut)
    }

    @Test
    fun `poll answers and poll ends are silent`() {
        assertThat(SilentEvents.isSilent(pollAnswer)).isTrue()
        assertThat(SilentEvents.isSilent("Unsupported Event Type: 'm.poll.response'")).isTrue()
        assertThat(SilentEvents.isSilent("Unsupported Event Type: 'org.matrix.msc3381.poll.end'")).isTrue()
        assertThat(SilentEvents.isSilent("Unsupported Event Type: 'm.poll.end'")).isTrue()
    }

    @Test
    fun `a new poll, other unsupported types and other errors are not silent`() {
        assertThat(SilentEvents.isSilent("Unsupported Event Type: 'org.matrix.msc3381.poll.start'")).isFalse()
        assertThat(SilentEvents.isSilent("Unsupported Event Type: 'm.something.else'")).isFalse()
        assertThat(SilentEvents.isSilent("poll.response timed out")).isFalse()
        assertThat(SilentEvents.isSilent("Event not found")).isFalse()
        assertThat(SilentEvents.isSilent(null)).isFalse()
    }

    @Test
    fun `filter turns a poll answer failure into filtered out and leaves the rest alone`() {
        val silenced = SilentEvents.filter(Result.failure<String>(NotificationResolverException.UnknownError(pollAnswer)))
        assertThat(silenced.exceptionOrNull()).isEqualTo(NotificationResolverException.EventFilteredOut)
        val other = Result.failure<String>(NotificationResolverException.UnknownError("boom"))
        assertThat(SilentEvents.filter(other)).isEqualTo(other)
        assertThat(SilentEvents.filter(Result.success("ok"))).isEqualTo(Result.success("ok"))
    }
}
