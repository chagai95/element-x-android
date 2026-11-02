/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.push

import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDrawerManager
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

interface OnNotifiableEventReceived {
    fun onNotifiableEventsReceived(notifiableEvents: List<NotifiableEvent>)
}

@ContributesBinding(AppScope::class)
class DefaultOnNotifiableEventReceived(
    private val defaultNotificationDrawerManager: DefaultNotificationDrawerManager,
    @ApplicationContext private val context: Context,
    @AppCoroutineScope
    private val coroutineScope: CoroutineScope,
) : OnNotifiableEventReceived {
    override fun onNotifiableEventsReceived(notifiableEvents: List<NotifiableEvent>) {
        coroutineScope.launch {
            // Fork: a message whose body says "ring, now" rings instead of notifying — this is
            // how a push reaches the call-reminders alarm with the screen off. See RemoteRing in
            // features/callreminders/impl for the format, the trust rules and the ttl guard.
            val (rings, rest) = notifiableEvents.partition { it.isRemoteRing() }
            rings.forEach(::dispatchRemoteRing)
            defaultNotificationDrawerManager.onNotifiableEventsReceived(rest.filter { it !is NotifiableRingingCallEvent })
        }
    }

    private fun NotifiableEvent.isRemoteRing(): Boolean =
        this is NotifiableMessageEvent && body?.startsWith(REMOTE_RING_MARKER) == true

    /**
     * Fork: handed over as an explicit broadcast because this module must not depend on a feature
     * module. The literals mirror `RemoteRingReceiver` in callreminders/impl — **change one and
     * you must change the other.**
     */
    private fun dispatchRemoteRing(event: NotifiableEvent) {
        val message = event as? NotifiableMessageEvent ?: return
        Timber.d("Handing a remote ring in ${message.roomId} to the call-reminders module")
        context.sendBroadcast(
            Intent(REMOTE_RING_ACTION).apply {
                setClassName(context, REMOTE_RING_RECEIVER)
                putExtra("body", message.body)
                putExtra("room_id", message.roomId.value)
                putExtra("sender_id", message.senderId.value)
                putExtra("session_user_id", message.sessionId.value)
            }
        )
    }

    private companion object {
        const val REMOTE_RING_MARKER = "📞 RING: "
        const val REMOTE_RING_ACTION = "website.chagai.matrixchat.REMOTE_RING"
        const val REMOTE_RING_RECEIVER = "io.element.android.features.callreminders.impl.receivers.RemoteRingReceiver"
    }
}
