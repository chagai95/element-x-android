/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import org.junit.Test

class QuickReplyEventsTest {
    private val fakeReplyId = EventId("\$3f1c2d9e-local-quick-reply")
    private val incoming = aNotifiableMessageEvent(eventId = AN_EVENT_ID)
    private val incoming2 = aNotifiableMessageEvent(eventId = AN_EVENT_ID_2)
    private val quickReply = aNotifiableMessageEvent(eventId = fakeReplyId).copy(outGoingMessage = true)

    @Test
    fun `a notification re-posted after a quick reply opens the room without a made-up focus event`() {
        assertThat(QuickReplyEvents.eventToOpen(listOf(quickReply))).isNull()
    }

    @Test
    fun `the first real event is opened`() {
        assertThat(QuickReplyEvents.eventToOpen(listOf(incoming, quickReply))).isEqualTo(AN_EVENT_ID)
        assertThat(QuickReplyEvents.eventToOpen(listOf(quickReply, incoming2))).isEqualTo(AN_EVENT_ID_2)
    }

    @Test
    fun `a quick reply answers the latest real event, never the made-up one`() {
        assertThat(QuickReplyEvents.eventToReplyTo(listOf(incoming, incoming2, quickReply), null)).isEqualTo(AN_EVENT_ID_2)
        assertThat(QuickReplyEvents.eventToReplyTo(listOf(quickReply), null)).isNull()
    }

    @Test
    fun `in a thread with only the quick reply left, the thread root is answered`() {
        assertThat(QuickReplyEvents.eventToReplyTo(listOf(quickReply), A_THREAD_ID)).isEqualTo(EventId(A_THREAD_ID.value))
    }
}
