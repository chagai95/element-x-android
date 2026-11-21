/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.service.notification.StatusBarNotification
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.impl.notifications.fake.FakeActiveNotificationsProvider
import io.element.android.libraries.push.test.notifications.FakeNotificationCleaner
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadElsewhereTest {
    private val messagesId = NotificationIdProvider.getRoomMessagesNotificationId(A_SESSION_ID)

    @Test
    fun `0 unread clears every message notification`() = runTest {
        val clearAll = lambdaRecorder<SessionId, Unit> { }
        val sut = createReadElsewhere(cleaner = FakeNotificationCleaner(clearAllMessagesEventsLambda = clearAll))
        sut.onBadgePush(A_SESSION_ID, 0)
        clearAll.assertions().isCalledOnce().with(value(A_SESSION_ID))
    }

    @Test
    fun `unread left - the notified rooms are synced, then the read ones are dismissed`() = runTest {
        val subscribed = mutableListOf<List<RoomId>>()
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val syncingSeen = mutableListOf<Boolean>()
        var calls = 0
        // The app's cache still says "unread" until the sync has run (third check).
        val client = FakeMatrixClient(roomListService = FakeRoomListService(subscribeToVisibleRoomsLambda = { subscribed += it })).apply {
            getRoomInfoLambda = {
                syncingSeen += foreground.isSyncingNotificationEvent.value
                calls++
                Result.success(if (calls < 3) anUnreadRoom() else aRoomInfo(id = A_ROOM_ID))
            }
        }
        val clearRead = lambdaRecorder<SessionId, Unit> { }
        val sut = createReadElsewhere(
            client = client,
            foreground = foreground,
            notifications = listOf(aMessageNotification(A_ROOM_ID.value)),
            cleaner = FakeNotificationCleaner(clearReadRoomsNotificationsLambda = clearRead),
        )
        sut.onBadgePush(A_SESSION_ID, 794)
        assertThat(subscribed).containsExactly(listOf(A_ROOM_ID))
        assertThat(syncingSeen).doesNotContain(false)
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
        assertThat(currentTime).isLessThan(ReadElsewhere.SYNC_WAIT.inWholeMilliseconds)
        clearRead.assertions().isCalledOnce().with(value(A_SESSION_ID))
    }

    @Test
    fun `unread left - a room still unread after the wait is left to the cleaner, which keeps it`() = runTest {
        val client = FakeMatrixClient().apply { getRoomInfoLambda = { Result.success(anUnreadRoom()) } }
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val clearRead = lambdaRecorder<SessionId, Unit> { }
        val sut = createReadElsewhere(
            client = client,
            foreground = foreground,
            notifications = listOf(aMessageNotification("${A_ROOM_ID.value}|${A_THREAD_ID.value}")),
            cleaner = FakeNotificationCleaner(clearReadRoomsNotificationsLambda = clearRead),
        )
        sut.onBadgePush(A_SESSION_ID, 3)
        assertThat(currentTime).isAtLeast(ReadElsewhere.SYNC_WAIT.inWholeMilliseconds)
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
        clearRead.assertions().isCalledOnce()
    }

    @Test
    fun `unread left and no message notification shown - nothing to do, no sync`() = runTest {
        // FakeNotificationCleaner and FakeMatrixClientProvider would throw / not be needed.
        val sut = createReadElsewhere(
            notifications = listOf(aMessageNotification(A_ROOM_ID.value, id = messagesId + 1)),
            clientProvider = FakeMatrixClientProvider(getClient = { error("must not restore the client") }),
        )
        sut.onBadgePush(A_SESSION_ID, 3)
    }

    private fun anUnreadRoom(): RoomInfo = aRoomInfo(id = A_ROOM_ID, numUnreadMessages = 1)

    private fun aMessageNotification(tag: String, id: Int = messagesId): StatusBarNotification = mockk {
        every { this@mockk.id } returns id
        every { this@mockk.tag } returns tag
    }

    private fun createReadElsewhere(
        client: FakeMatrixClient = FakeMatrixClient(),
        clientProvider: FakeMatrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(client) }),
        foreground: FakeAppForegroundStateService = FakeAppForegroundStateService(initialForegroundValue = false),
        notifications: List<StatusBarNotification> = emptyList(),
        cleaner: FakeNotificationCleaner = FakeNotificationCleaner(),
    ) = ReadElsewhere(
        matrixClientProvider = clientProvider,
        appForegroundStateService = foreground,
        activeNotificationsProvider = FakeActiveNotificationsProvider(getNotificationsForSessionResult = { notifications }),
        notificationCleaner = cleaner,
    )
}
