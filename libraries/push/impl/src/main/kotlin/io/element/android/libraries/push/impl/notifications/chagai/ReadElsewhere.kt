/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import dev.zacsweers.metro.Inject
import io.element.android.libraries.core.data.tryOrNull
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.api.notifications.NotificationCleaner
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.impl.notifications.ActiveNotificationsProvider
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Fork (Matrix Chat): what to do with Synapse's count-only "badge" push (see [CountOnlyPush]),
 * which arrives when he reads a chat somewhere else (Cinny, Element, the WhatsApp phone).
 *
 * - 0 unread: nothing can still need a notification, all message notifications go.
 * - Otherwise (the usual case: the count is over *all* his rooms, and the bridged groups keep it far
 *   above 0) the rooms that still show a notification are synced briefly, the same way upstream's
 *   "sync on push" does, so their unread counts come from the server and not from the app's stale
 *   cache; then the ones that are now read are dismissed. Without the sync, with the app in the
 *   background, the cache still said "unread" and the notification stayed (seen 2026-11-21: read in
 *   Cinny at 16:14, the notification still there at 16:18).
 */
@Inject
class ReadElsewhere(
    private val matrixClientProvider: MatrixClientProvider,
    private val appForegroundStateService: AppForegroundStateService,
    private val activeNotificationsProvider: ActiveNotificationsProvider,
    private val notificationCleaner: NotificationCleaner,
) {
    suspend fun onBadgePush(sessionId: SessionId, unread: Int) {
        if (unread == 0) {
            notificationCleaner.clearAllMessagesEvents(sessionId)
            return
        }
        val roomIds = notifiedRoomIds(sessionId)
        if (roomIds.isEmpty()) return
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return
        try {
            // Keeps (or starts) the sync while we wait, like DefaultSyncOnNotifiableEvent.
            appForegroundStateService.updateIsSyncingNotificationEvent(true)
            client.roomListService.subscribeToVisibleRooms(roomIds)
            // Stop waiting as soon as one of them reads as read, else give the sync up to SYNC_WAIT.
            withTimeoutOrNull(SYNC_WAIT) {
                while (roomIds.none { client.isRead(it) }) delay(POLL)
            }
        } finally {
            appForegroundStateService.updateIsSyncingNotificationEvent(false)
        }
        Timber.d("Badge push: %d unread; checking %d notified rooms", unread, roomIds.size)
        notificationCleaner.clearReadRoomsNotifications(sessionId)
    }

    private fun notifiedRoomIds(sessionId: SessionId): List<RoomId> {
        val messagesId = NotificationIdProvider.getRoomMessagesNotificationId(sessionId)
        return activeNotificationsProvider.getNotificationsForSession(sessionId)
            .filter { it.id == messagesId }
            .mapNotNull { tryOrNull { RoomId(it.tag.substringBefore('|')) } }
            .distinct()
    }

    private suspend fun MatrixClient.isRead(roomId: RoomId): Boolean {
        val info = getRoomInfo(roomId).getOrNull() ?: return false
        return info.numUnreadNotifications == 0L && info.numUnreadMessages == 0L && info.numUnreadMentions == 0L
    }

    companion object {
        val SYNC_WAIT: Duration = 10.seconds
        val POLL: Duration = 500.milliseconds
    }
}
