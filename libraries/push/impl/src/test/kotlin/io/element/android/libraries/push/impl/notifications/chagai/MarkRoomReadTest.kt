/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.push.impl.notifications.NotificationActionIds
import io.element.android.libraries.push.impl.notifications.NotificationBroadcastReceiver
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * "Open link" / "Dismiss" mark the chat read by sending upstream's MARK_ROOM_READ broadcast —
 * from [OpenLinkActivity] here and, with literals, from `MarkChatRead` in features/callreminders.
 * These pin the upstream names those literals mirror.
 */
class MarkRoomReadTest : RobolectricTest() {
    private val pkg = "website.chagai.matrixchat"

    @Test
    fun `the Open link activity sends exactly upstream's Mark as read`() {
        val intent = OpenLinkActivity.markRoomReadIntent(pkg, "@me:chagai.website", "!room:chagai.website")!!
        assertThat(intent.action).isEqualTo(NotificationActionIds(aBuildMeta(applicationId = pkg)).markRoomRead)
        assertThat(intent.component?.className).isEqualTo(NotificationBroadcastReceiver::class.java.name)
        assertThat(intent.getStringExtra(NotificationBroadcastReceiver.KEY_SESSION_ID)).isEqualTo("@me:chagai.website")
        assertThat(intent.getStringExtra(NotificationBroadcastReceiver.KEY_ROOM_ID)).isEqualTo("!room:chagai.website")
        assertThat(OpenLinkActivity.markRoomReadIntent(pkg, null, "!room:chagai.website")).isNull()
    }

    @Test
    fun `the call screen's literals (MarkChatRead in callreminders) still match upstream`() {
        assertThat(NotificationBroadcastReceiver::class.java.name)
            .isEqualTo("io.element.android.libraries.push.impl.notifications.NotificationBroadcastReceiver")
        assertThat(NotificationBroadcastReceiver.KEY_SESSION_ID).isEqualTo("sessionID")
        assertThat(NotificationBroadcastReceiver.KEY_ROOM_ID).isEqualTo("roomID")
        assertThat(NotificationActionIds(aBuildMeta(applicationId = pkg)).markRoomRead)
            .isEqualTo("$pkg.NotificationActions.MARK_ROOM_READ_ACTION")
    }

    @Test
    fun `the link opens in the browser from a new task`() {
        val view = OpenLinkActivity.viewIntent("https://meet.example/x")
        assertThat(view.action).isEqualTo(android.content.Intent.ACTION_VIEW)
        assertThat(view.dataString).isEqualTo("https://meet.example/x")
        assertThat(view.flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
    }
}
