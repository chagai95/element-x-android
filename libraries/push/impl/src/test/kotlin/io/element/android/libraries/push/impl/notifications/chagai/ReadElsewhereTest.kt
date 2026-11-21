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
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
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
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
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
    private val now = 1_000_000L

    @Test
    fun `0 unread clears every message notification`() = runTest {
        val clearAll = lambdaRecorder<SessionId, Unit> { }
        val sut = createReadElsewhere(cleaner = FakeNotificationCleaner(clearAllMessagesEventsLambda = clearAll))
        sut.onBadgePush(A_SESSION_ID, 0)
        clearAll.assertions().isCalledOnce().with(value(A_SESSION_ID))
    }

    @Test
    fun `unread left - the notified chats are synced, then the read one is dismissed`() = runTest {
        val subscribed = mutableListOf<List<RoomId>>()
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val syncingSeen = mutableListOf<Boolean>()
        var calls = 0
        // The app's cache still says "unread" until the sync has run (third check).
        val client = FakeMatrixClient(roomListService = FakeRoomListService(subscribeToVisibleRoomsLambda = { subscribed += it })).apply {
            getRoomInfoLambda = {
                calls++
                if (calls in 2..3) syncingSeen += foreground.isSyncingNotificationEvent.value
                Result.success(if (calls < 3) anUnreadRoom() else aRoomInfo(id = A_ROOM_ID))
            }
        }
        val clearRoom = lambdaRecorder<SessionId, RoomId, Unit> { _, _ -> }
        val sut = createReadElsewhere(
            client = client,
            foreground = foreground,
            notifications = listOf(aMessageNotification(A_ROOM_ID.value)),
            cleaner = FakeNotificationCleaner(clearMessagesForRoomLambda = clearRoom),
        )
        sut.onBadgePush(A_SESSION_ID, 5)
        assertThat(subscribed).containsExactly(listOf(A_ROOM_ID))
        assertThat(syncingSeen).doesNotContain(false)
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
        assertThat(currentTime).isLessThan(ReadElsewhere.SYNC_WAIT.inWholeMilliseconds)
        clearRoom.assertions().isCalledOnce().with(value(A_SESSION_ID), value(A_ROOM_ID))
    }

    @Test
    fun `unread left - a chat already known as read goes at once, without a sync`() = runTest {
        val client = FakeMatrixClient(roomListService = FakeRoomListService(subscribeToVisibleRoomsLambda = { error("no sync needed") }))
            .apply { getRoomInfoLambda = { Result.success(aRoomInfo(id = A_ROOM_ID)) } }
        val clearRoom = lambdaRecorder<SessionId, RoomId, Unit> { _, _ -> }
        // After the first pass the notification is gone.
        var shown = listOf(aMessageNotification(A_ROOM_ID.value))
        val sut = createReadElsewhere(
            client = client,
            notificationsProvider = { shown },
            cleaner = FakeNotificationCleaner(clearMessagesForRoomLambda = { s, r -> clearRoom(s, r); shown = emptyList() }),
        )
        sut.onBadgePush(A_SESSION_ID, 5)
        clearRoom.assertions().isCalledOnce()
        assertThat(currentTime).isEqualTo(0)
    }

    @Test
    fun `unread left - a thread notification of a read chat is dismissed as a thread`() = runTest {
        var calls = 0
        val client = FakeMatrixClient().apply {
            getRoomInfoLambda = { calls++; Result.success(if (calls < 3) anUnreadRoom() else aRoomInfo(id = A_ROOM_ID)) }
        }
        val clearThread = lambdaRecorder<SessionId, RoomId, ThreadId, Unit> { _, _, _ -> }
        val sut = createReadElsewhere(
            client = client,
            notifications = listOf(aMessageNotification("${A_ROOM_ID.value}|${A_THREAD_ID.value}")),
            cleaner = FakeNotificationCleaner(clearMessagesForThreadLambda = clearThread),
        )
        sut.onBadgePush(A_SESSION_ID, 3)
        clearThread.assertions().isCalledOnce().with(value(A_SESSION_ID), value(A_ROOM_ID), value(A_THREAD_ID))
    }

    @Test
    fun `unread left - a chat still unread after the wait keeps its notification`() = runTest {
        val client = FakeMatrixClient().apply { getRoomInfoLambda = { Result.success(anUnreadRoom()) } }
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val sut = createReadElsewhere(
            client = client,
            foreground = foreground,
            notifications = listOf(aMessageNotification(A_ROOM_ID.value)),
            // FakeNotificationCleaner throws if anything is cleared.
        )
        sut.onBadgePush(A_SESSION_ID, 3)
        assertThat(currentTime).isAtLeast(ReadElsewhere.SYNC_WAIT.inWholeMilliseconds)
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `no message notification shown - nothing to do, no client restored`() = runTest {
        val sut = createReadElsewhere(
            notifications = listOf(aMessageNotification(A_ROOM_ID.value, id = messagesId + 1)),
            clientProvider = FakeMatrixClientProvider(getClient = { error("must not restore the client") }),
        )
        sut.onBadgePush(A_SESSION_ID, 3)
    }

    @Test
    fun `clearReadNow leaves young notifications alone, so a new message is never dismissed early`() = runTest {
        val client = FakeMatrixClient().apply { getRoomInfoLambda = { Result.success(aRoomInfo(id = it)) } }
        val clearRoom = lambdaRecorder<SessionId, RoomId, Unit> { _, _ -> }
        val sut = createReadElsewhere(
            client = client,
            notifications = listOf(
                aMessageNotification(A_ROOM_ID.value, postTime = now - 60_000),
                aMessageNotification(A_ROOM_ID_2.value, postTime = now - 2_000),
            ),
            cleaner = FakeNotificationCleaner(clearMessagesForRoomLambda = clearRoom),
        )
        assertThat(sut.clearReadNow(client)).isEqualTo(1)
        clearRoom.assertions().isCalledOnce().with(value(A_SESSION_ID), value(A_ROOM_ID))
    }

    private fun anUnreadRoom(): RoomInfo = aRoomInfo(id = A_ROOM_ID, numUnreadMessages = 1)

    private fun aMessageNotification(tag: String, id: Int = messagesId, postTime: Long = now - 60_000): StatusBarNotification = mockk {
        every { this@mockk.id } returns id
        every { this@mockk.tag } returns tag
        every { this@mockk.postTime } returns postTime
    }

    private fun createReadElsewhere(
        client: FakeMatrixClient = FakeMatrixClient(),
        clientProvider: FakeMatrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(client) }),
        foreground: FakeAppForegroundStateService = FakeAppForegroundStateService(initialForegroundValue = false),
        notifications: List<StatusBarNotification> = emptyList(),
        notificationsProvider: () -> List<StatusBarNotification> = { notifications },
        cleaner: FakeNotificationCleaner = FakeNotificationCleaner(),
    ) = ReadElsewhere(
        matrixClientProvider = clientProvider,
        appForegroundStateService = foreground,
        activeNotificationsProvider = FakeActiveNotificationsProvider(getNotificationsForSessionResult = { notificationsProvider() }),
        notificationCleaner = cleaner,
        systemClock = FakeSystemClock(epochMillisResult = now),
    )
}
