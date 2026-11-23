/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.MarkChatRead
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class MarkChatReadTest : RobolectricTest() {
    private val pkg = "website.chagai.matrixchat"
    private val ring = IncomingRing(
        id = "\$event",
        kind = IncomingRing.Kind.WebsiteVisitor,
        sessionId = "@me:chagai.website",
        roomId = "!callbot:chagai.website",
        roomName = null,
        senderName = null,
        body = null,
        linkUrl = "https://meet.example/x",
        bridge = null,
        receivedAtMillis = 0L,
    )

    @Test
    fun `Open link and Dismiss send the notification's own Mark as read to the push receiver`() {
        val intent = MarkChatRead.intent(pkg, ring)!!
        // Must equal NotificationActionIds.markRoomRead and NotificationBroadcastReceiver's keys
        // in libraries/push/impl (checked from that side by MarkRoomReadTest).
        assertThat(intent.action).isEqualTo("website.chagai.matrixchat.NotificationActions.MARK_ROOM_READ_ACTION")
        assertThat(intent.component?.packageName).isEqualTo(pkg)
        assertThat(intent.component?.className)
            .isEqualTo("io.element.android.libraries.push.impl.notifications.NotificationBroadcastReceiver")
        assertThat(intent.getStringExtra("sessionID")).isEqualTo("@me:chagai.website")
        assertThat(intent.getStringExtra("roomID")).isEqualTo("!callbot:chagai.website")
        assertThat(intent.hasExtra("threadID")).isFalse()
    }

    @Test
    fun `a ring without a chat marks nothing`() {
        assertThat(MarkChatRead.intent(pkg, ring.copy(roomId = ""))).isNull()
        assertThat(MarkChatRead.intent(pkg, ring.copy(sessionId = ""))).isNull()
    }

    @Test
    fun `the Dismiss notification button carries the ring, so its chat is known`() {
        val intent = ring.writeTo(android.content.Intent())
        assertThat(IncomingRing.readFrom(intent)?.roomId).isEqualTo(ring.roomId)
    }
}
