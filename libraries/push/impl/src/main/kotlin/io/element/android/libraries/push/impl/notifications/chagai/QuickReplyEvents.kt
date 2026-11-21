/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent

/**
 * Fork (Matrix Chat): after a quick reply the notification is re-posted with a local "Me: …" event
 * whose id is made up on the phone (`$<random uuid>`, see NotificationBroadcastReceiverHandler).
 * The server never knows that id. Upstream still used it as the event to open the room at (tapping
 * the notification then showed "Error — Sorry, an error occurred", the focus on it failing) and as
 * the event to reply to (a second quick reply in a thread failed). Only real events are used here.
 */
object QuickReplyEvents {
    /** The event to open the room at when the notification is tapped; null opens it at the bottom. */
    fun eventToOpen(events: List<NotifiableMessageEvent>): EventId? =
        events.firstOrNull { !it.outGoingMessage }?.eventId

    /** The event a quick reply answers: the latest real one, else the thread root (itself a real event). */
    fun eventToReplyTo(events: List<NotifiableMessageEvent>, threadId: ThreadId?): EventId? =
        events.lastOrNull { !it.outGoingMessage }?.eventId ?: threadId?.let { EventId(it.value) }
}
