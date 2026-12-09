/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemDebugInfo
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemProfileChangeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRoomMembershipContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateEventContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.features.messages.impl.timeline.model.virtual.aTimelineItemDaySeparatorModel
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test

class RoomEventsFilterTest {
    private val sut = RoomEventsFilter()

    private fun ev(content: TimelineItemEventContent, json: String? = null, inReplyTo: InReplyToDetails? = null) =
        aTimelineItemEvent(content = content, debugInfo = aTimelineItemDebugInfo(originalJson = json), inReplyTo = inReplyTo)

    private fun day(name: String) = TimelineItem.Virtual(UniqueId("day_$name"), aTimelineItemDaySeparatorModel(name))
    private fun group(vararg events: TimelineItem.Event) =
        TimelineItem.GroupedEvents(UniqueId("g" + events.first().id.value), events.toList().toImmutableList(), persistentListOf())

    private val historyNotice = ev(
        aTimelineItemNoticeContent("Anastasia (WA) sent message history to Annalaura Zinno (WA) (85 messages), starting Nov 9, 2026 at 3:25 AM."),
        """{"content":{"msgtype":"m.notice","body":"…","com.beeper.action_message":{"type":"message_history_notice"}}}""",
    )
    private val timerNotice = ev(
        aTimelineItemNoticeContent("Set the disappearing message timer to 1 day"),
        """{"content":{"msgtype":"m.notice","body":"…","com.beeper.action_message":{"type":"disappearing_timer","timer":86400000}}}""",
    )
    private val callNotice = ev(aTimelineItemNoticeContent("Incoming call"), """{"content":{"msgtype":"m.notice","com.beeper.action_message":{"type":"call"}}}""")
    private val plainNotice = ev(aTimelineItemNoticeContent("⚠️ Your message was not bridged"), """{"content":{"msgtype":"m.notice","body":"x"}}""")
    private val text = ev(aTimelineItemTextContent("hello"))
    private val textSameWords = ev(aTimelineItemTextContent("Anastasia (WA) sent message history to Ben (WA) (85 messages)"))
    private val replyToHidden = ev(aTimelineItemTextContent("what is this?"), inReplyTo = InReplyToDetails.Loading(historyNotice.eventId!!))
    private val join = ev(TimelineItemRoomMembershipContent("Ben joined"))
    private val rename = ev(TimelineItemProfileChangeContent("Ben changed their name"))
    private val topic = ev(TimelineItemStateEventContent("Ben changed the topic"))
    private val create = ev(TimelineItemStateEventContent("Ben created the room", isRoomCreate = true))
    private val utd = ev(aTimelineItemEncryptedContent())
    private val call = ev(TimelineItemLegacyCallInviteContent)
    private val redacted = ev(TimelineItemRedactedContent)

    @Test
    fun `switch on - nothing changes`() {
        val items = listOf(join, historyNotice, day("Today"), group(join, rename), day("Yesterday"))
        assertThat(sut.apply(items, showEvents = true)).isSameInstanceAs(items)
    }

    @Test
    fun `room changes and bridge system notices are hidden, real things stay`() {
        val items = listOf(text, join, rename, topic, historyNotice, timerNotice, callNotice, plainNotice, textSameWords, replyToHidden, utd, call, create)
        assertThat(sut.apply(items, showEvents = false))
            .containsExactly(text, callNotice, plainNotice, textSameWords, replyToHidden, utd, call, create).inOrder()
    }

    @Test
    fun `collapsed room-change groups disappear, the creation event survives its group`() {
        assertThat(sut.apply(listOf(text, group(join, rename, topic)), showEvents = false)).containsExactly(text)
        assertThat(sut.apply(listOf(group(join, create, topic)), showEvents = false)).containsExactly(create)
    }

    @Test
    fun `deleted-message groups stay`() {
        val removed = group(redacted, ev(TimelineItemRedactedContent), ev(TimelineItemRedactedContent))
        assertThat(sut.apply(listOf(removed), showEvents = false)).containsExactly(removed)
    }

    @Test
    fun `day headings of days that became empty disappear`() {
        // Newest first: Today has a message, Yesterday only had room changes, Monday a history notice.
        val items = listOf(text, day("Today"), group(join, rename), day("Yesterday"), historyNotice, day("Monday"), callNotice, day("Sunday"))
        assertThat(sut.apply(items, showEvents = false))
            .containsExactly(text, day("Today"), callNotice, day("Sunday")).inOrder()
    }

    @Test
    fun `a day with only the read marker left loses its heading but keeps the marker`() {
        val marker = TimelineItem.Virtual(UniqueId("marker"), TimelineItemReadMarkerModel)
        val items = listOf(join, marker, day("Today"), text, day("Yesterday"))
        assertThat(sut.apply(items, showEvents = false)).containsExactly(marker, text, day("Yesterday")).inOrder()
    }

    @Test
    fun `the notice json is read once per event`() {
        var reads = 0
        val counting = RoomEventsFilter(originalJson = { reads++; it.debugInfo.originalJson })
        repeat(3) { counting.apply(listOf(historyNotice, callNotice, text), showEvents = false) }
        assertThat(reads).isEqualTo(2)
    }

    @Test
    fun `a notice without an event id (local echo) is never hidden`() {
        val echo = historyNotice.copy(eventId = null)
        assertThat(sut.apply(listOf(echo), showEvents = false)).containsExactly(echo)
    }
}
