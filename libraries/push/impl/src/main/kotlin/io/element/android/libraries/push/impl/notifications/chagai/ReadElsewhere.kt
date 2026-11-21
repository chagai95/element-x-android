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
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.push.api.notifications.NotificationCleaner
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.impl.notifications.ActiveNotificationsProvider
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Fork (Matrix Chat): takes message notifications down once their chat has been read somewhere else
 * (Cinny, Element, the WhatsApp phone through the bridge).
 *
 * Two ways in:
 * - [onBadgePush]: Synapse's count-only "badge" push (see [CountOnlyPush]), sent when his total unread
 *   count changes because he read a chat elsewhere. 0 → everything goes. Otherwise the count says
 *   nothing about *which* chat, and the app's own room info is stale while it is in the background, so
 *   the chats that still show a notification are synced first (upstream's sync-on-push mechanism),
 *   then the read ones are dismissed.
 * - [clearReadNow]: called by [DefaultReadElsewhereSessionObserver] after every room-list update while
 *   the app syncs for any reason (opened, a push, a call), so a missed badge push is caught up on.
 *
 * Room and thread notifications are both handled. A notification posted after the check began (a new
 * message arriving meanwhile) is never touched: its room's info may not have caught up yet.
 */
@Inject
class ReadElsewhere(
    private val matrixClientProvider: MatrixClientProvider,
    private val appForegroundStateService: AppForegroundStateService,
    private val activeNotificationsProvider: ActiveNotificationsProvider,
    private val notificationCleaner: NotificationCleaner,
    private val systemClock: SystemClock,
) {
    data class Notified(val roomId: RoomId, val threadId: ThreadId?, val postTime: Long)

    suspend fun onBadgePush(sessionId: SessionId, unread: Int) {
        if (unread == 0) {
            notificationCleaner.clearAllMessagesEvents(sessionId)
            return
        }
        val startedAt = systemClock.epochMillis()
        if (notified(sessionId, postedBefore = startedAt).isEmpty()) return
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return
        // Whatever the app already knows is read goes at once.
        clearRead(client, postedBefore = startedAt)
        val pending = notified(sessionId, postedBefore = startedAt).map { it.roomId }.distinct()
        if (pending.isEmpty()) return
        try {
            // Keeps (or starts) the sync while we wait, like DefaultSyncOnNotifiableEvent.
            appForegroundStateService.updateIsSyncingNotificationEvent(true)
            client.roomListService.subscribeToVisibleRooms(pending)
            // Done as soon as one of them reads as read (the push was about one chat). A cold start
            // (process started by this push) needs a first sync of the whole account, hence 30 s.
            withTimeoutOrNull(SYNC_WAIT) {
                while (pending.none { client.isRead(it) }) delay(POLL)
            }
        } finally {
            appForegroundStateService.updateIsSyncingNotificationEvent(false)
        }
        val cleared = clearRead(client, postedBefore = startedAt)
        Timber.d("Badge push: %d unread; %d of %d notified chats now read", unread, cleared, pending.size)
    }

    /** Dismisses the notifications of chats now read, leaving the ones younger than [minAge] alone. */
    suspend fun clearReadNow(client: MatrixClient, minAge: Duration = MIN_AGE): Int =
        clearRead(client, postedBefore = systemClock.epochMillis() - minAge.inWholeMilliseconds)

    private suspend fun clearRead(client: MatrixClient, postedBefore: Long): Int {
        var cleared = 0
        notified(client.sessionId, postedBefore).forEach { n ->
            if (!client.isRead(n.roomId)) return@forEach
            if (n.threadId != null) {
                notificationCleaner.clearMessagesForThread(client.sessionId, n.roomId, n.threadId)
            } else {
                notificationCleaner.clearMessagesForRoom(client.sessionId, n.roomId)
            }
            cleared++
        }
        return cleared
    }

    private fun notified(sessionId: SessionId, postedBefore: Long): List<Notified> {
        val messagesId = NotificationIdProvider.getRoomMessagesNotificationId(sessionId)
        return activeNotificationsProvider.getNotificationsForSession(sessionId)
            .filter { it.id == messagesId && it.postTime <= postedBefore }
            .mapNotNull { sbn ->
                tryOrNull {
                    val tag: String = sbn.tag
                    Notified(
                        roomId = RoomId(tag.substringBefore('|')),
                        threadId = tag.substringAfter('|', missingDelimiterValue = "").takeIf { it.isNotEmpty() }?.let(::ThreadId),
                        postTime = sbn.postTime,
                    )
                }
            }
            .distinctBy { it.roomId to it.threadId }
    }

    private suspend fun MatrixClient.isRead(roomId: RoomId): Boolean {
        val info = getRoomInfo(roomId).getOrNull() ?: return false
        return info.numUnreadNotifications == 0L && info.numUnreadMessages == 0L && info.numUnreadMentions == 0L
    }

    companion object {
        val SYNC_WAIT: Duration = 30.seconds
        val POLL: Duration = 500.milliseconds
        val MIN_AGE: Duration = 15.seconds
    }
}
