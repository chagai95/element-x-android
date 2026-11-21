/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.element.android.appconfig.ChagaiConfig
import io.element.android.features.callreminders.api.ringmode.RoomRingModes
import timber.log.Timber

/**
 * The three ways into a "ring like a call":
 *
 * * [ACTION_INCOMING_MESSAGE] — the push pipeline offers every incoming message here
 *   (`DefaultOnNotifiableEventReceived` in libraries/push/impl, which cannot depend on this module,
 *   hence a broadcast with **literal extras that mirror the sender — change one, change the other**).
 * * [ACTION_RING_NOW] — the exact-alarm trampoline from [IncomingRinger.start].
 * * [ACTION_DISMISS] — the notification's Dismiss button.
 *
 * Not exported: only this app sends to it.
 */
class IncomingRingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_INCOMING_MESSAGE -> onMessage(context, intent)
            ACTION_RING_NOW -> IncomingRing.readFrom(intent)?.let { IncomingRinger.startFromAlarm(context, it) }
            ACTION_DISMISS -> IncomingRinger.stop(context)
        }
    }

    private fun onMessage(context: Context, intent: Intent) {
        val modes = RoomRingModes.get(context)
        val message = IncomingRingDecider.Message(
            eventId = intent.getStringExtra("event_id") ?: return,
            sessionUserId = intent.getStringExtra("session_user_id") ?: return,
            roomId = intent.getStringExtra("room_id") ?: return,
            roomName = intent.getStringExtra("room_name"),
            senderId = intent.getStringExtra("sender_id") ?: return,
            senderName = intent.getStringExtra("sender_name"),
            body = intent.getStringExtra("body"),
            linkUrl = intent.getStringExtra("link_url"),
            timestampMillis = intent.getLongExtra("timestamp", 0L),
        )
        val ring = IncomingRingDecider.decide(
            message = message,
            settings = IncomingRingDecider.Settings(
                ringingRooms = modes.ringingRooms.value,
                bridgedCallsRing = modes.bridgedCallsRing,
                callbotUserId = ChagaiConfig.CALLBOT_USER_ID,
            ),
            nowMillis = System.currentTimeMillis(),
        ) ?: return
        Timber.tag("IncomingRing").d("Ringing like a call: %s in %s", ring.kind, ring.roomId)
        IncomingRinger.start(context, ring)
    }

    companion object {
        const val ACTION_INCOMING_MESSAGE = "website.chagai.matrixchat.INCOMING_MESSAGE"
        const val ACTION_RING_NOW = "website.chagai.matrixchat.INCOMING_RING_NOW"
        const val ACTION_DISMISS = "website.chagai.matrixchat.INCOMING_RING_DISMISS"

        fun dismissIntent(context: Context, ring: IncomingRing): PendingIntent = PendingIntent.getBroadcast(
            context,
            ring.id.hashCode() + 4,
            Intent(context, IncomingRingReceiver::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
