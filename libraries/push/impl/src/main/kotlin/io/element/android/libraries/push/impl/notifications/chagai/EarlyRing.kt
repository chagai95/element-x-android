/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext

/**
 * Fork (Matrix Chat, chagai.21): the **early ring**. A push carries only a room id and an event id;
 * the message itself is fetched afterwards (a WorkManager job, the Rust SDK, the network), which is
 * seconds. For a chat set to "Ring like a call" every message rings anyway, so the call screen can
 * start from the push alone and fill in when the fetch lands — the call-reminders module decides
 * (`IncomingRingDecider.decideEarly`); this only hands it the push, in-process ([InProcessHandOff]).
 *
 * The other half: when a pushed event turns out *not* to be a ringing message (a reaction in an
 * encrypted chat, filtered by push rules, the fetch failed), [notARing] stops an early ring for it.
 */
fun interface EarlyRing {
    fun onPush(sessionUserId: String, roomId: String, eventId: String)

    /** The pushed event will not become an incoming message. */
    fun notARing(eventId: String) = Unit
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultEarlyRing(
    @ApplicationContext private val context: Context,
) : EarlyRing {
    init {
        // PushTrace sees every push outcome but is a plain object; give it the way back here.
        onNotARing = ::notARing
    }

    override fun onPush(sessionUserId: String, roomId: String, eventId: String) {
        InProcessHandOff.deliver(
            context,
            RECEIVER,
            Intent(ACTION_PUSH_RECEIVED)
                .putExtra("event_id", eventId)
                .putExtra("room_id", roomId)
                .putExtra("session_user_id", sessionUserId),
        )
    }

    override fun notARing(eventId: String) {
        InProcessHandOff.deliver(context, RECEIVER, Intent(ACTION_NOT_A_RING).putExtra("event_id", eventId))
    }

    companion object {
        /** Mirrors `IncomingRingReceiver` in features/callreminders/impl — change one, change the other. */
        const val RECEIVER = "io.element.android.features.callreminders.impl.incoming.IncomingRingReceiver"
        const val ACTION_PUSH_RECEIVED = "website.chagai.matrixchat.PUSH_RECEIVED"
        const val ACTION_NOT_A_RING = "website.chagai.matrixchat.NOT_A_RING"

        /** Set by [DefaultEarlyRing] when the push stack is created; used by [PushTrace.result]. */
        @Volatile
        internal var onNotARing: (String) -> Unit = {}
    }
}
