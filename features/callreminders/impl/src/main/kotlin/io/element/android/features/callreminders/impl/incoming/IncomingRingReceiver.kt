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
 * * [ACTION_PUSH_RECEIVED] — a bare push (room + event id, before the fetch), from
 *   `DefaultPushHandler` via `EarlyRing` in libraries/push/impl: the **early ring** for chats set
 *   to "Ring like a call", see [IncomingRingDecider.decideEarly].
 * * [ACTION_NOT_A_RING] — the pushed event resolved to something that is not an incoming message
 *   (a reaction, a call event, filtered by push rules, failed): stops an early ring for it.
 * * [ACTION_RING_NOW] — the exact-alarm trampoline from [IncomingRinger.start].
 * * [ACTION_DISMISS] — the notification's Dismiss button (stops the ring and marks the chat read).
 * * [ACTION_DISMISS_MISSED] — Dismiss on the "Missed" notification (marks the chat read).
 *
 * Not exported: only this app sends to it. The push module normally calls [onReceive] directly,
 * in-process (`InProcessHandOff`), so no broadcast queue sits between the push and the ring.
 */
class IncomingRingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_INCOMING_MESSAGE -> onMessage(context, intent)
            ACTION_PUSH_RECEIVED -> onPush(context, intent)
            ACTION_NOT_A_RING -> intent.getStringExtra("event_id")?.let { IncomingRinger.cancelEarly(context, it) }
            ACTION_RING_NOW -> IncomingRing.readFrom(intent)?.let { IncomingRinger.startFromAlarm(context, it) }
            ACTION_DISMISS -> IncomingRing.readFrom(intent)?.let { IncomingRinger.dismiss(context, it) } ?: IncomingRinger.dismiss(context)
            ACTION_DISMISS_MISSED -> IncomingRing.readFrom(intent)?.let { IncomingRinger.dismissMissed(context, it) }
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
            chatMode = chatModeOf(intent.getStringExtra(EXTRA_ROOM_NOTIFICATION_MODE)),
        )
        val settings = IncomingRingDecider.Settings(
            ringingRooms = modes.ringingRooms.value,
            bridgedCallsRing = modes.bridgedCallsRing,
            callbotUserId = ChagaiConfig.CALLBOT_USER_ID,
            neverRingCallRooms = modes.neverRingCallRooms.value,
            mutedChatsDontRing = modes.mutedChatsDontRing,
            callsVibrateOnly = modes.callsVibrateOnly,
            dndAllowsCalls = CallDoNotDisturb.allowsCalls(context),
        )
        // chagai.52: a call notice in a muted chat is left out of the notifications too. The push
        // module reads this back from the very intent it handed over (in-process, synchronous —
        // see InProcessHandOff); on the broadcast fallback nobody reads it and the notice shows.
        if (IncomingRingDecider.hidesNotification(message, settings)) {
            intent.putExtra(EXTRA_HIDE_NOTIFICATION, true)
            Timber.tag("IncomingRing").d("Call notice in a muted chat %s: no ring, no notification", message.roomId)
        }
        val ring = IncomingRingDecider.decide(
            message = message,
            settings = settings,
            nowMillis = System.currentTimeMillis(),
        )
        if (ring != null && ring.kind != IncomingRing.Kind.BridgedCall) {
            modes.rememberLabel(ring.roomId, IncomingRingDecider.labelFor(ring))
        }
        // A follow-up already folded into the ring that is going: add its text / link to it.
        if (IncomingRinger.isFollowUp(message.eventId)) {
            IncomingRinger.applyFollowUp(context, message.eventId, ring)
            return
        }
        // An early ring for this very event is going: fill it in (or stop it), never ring twice.
        val early = IncomingRinger.earlyRingFor(message.eventId)
        if (early != null) {
            IncomingRinger.applyRefinement(context, early, IncomingRingDecider.refine(early, ring))
            return
        }
        ring ?: return
        Timber.tag("IncomingRing").d("Ringing like a call: %s in %s", ring.kind, ring.roomId)
        IncomingRinger.start(context, ring)
    }

    private fun onPush(context: Context, intent: Intent) {
        val modes = RoomRingModes.get(context)
        val now = System.currentTimeMillis()
        val push = IncomingRingDecider.Push(
            eventId = intent.getStringExtra("event_id") ?: return,
            sessionUserId = intent.getStringExtra("session_user_id") ?: return,
            roomId = intent.getStringExtra("room_id") ?: return,
            receivedAtMillis = now,
        )
        val recent = IncomingRinger.notePush(push.eventId, now)
        val ring = IncomingRingDecider.decideEarly(
            push = push,
            settings = IncomingRingDecider.Settings(
                ringingRooms = modes.ringingRooms.value,
                bridgedCallsRing = modes.bridgedCallsRing,
                callbotUserId = ChagaiConfig.CALLBOT_USER_ID,
            ),
            earlyRing = modes.earlyRing,
            recentPushes = recent,
            label = modes.labelOf(push.roomId),
        ) ?: return
        Timber.tag("IncomingRing").i("Early ring from the push alone in %s", ring.roomId)
        IncomingRinger.start(context, ring)
    }

    companion object {
        /** The chat's own notification mode (upstream `RoomNotificationMode` name), only when chosen for that chat. */
        const val EXTRA_ROOM_NOTIFICATION_MODE = "room_notification_mode"

        /** Set by [onMessage] on the intent it was handed: leave this message's notification out. */
        const val EXTRA_HIDE_NOTIFICATION = "hide_notification"

        fun chatModeOf(mode: String?): IncomingRingDecider.ChatMode? = when (mode) {
            "ALL_MESSAGES" -> IncomingRingDecider.ChatMode.AllMessages
            "MENTIONS_AND_KEYWORDS_ONLY" -> IncomingRingDecider.ChatMode.MentionsOnly
            "MUTE" -> IncomingRingDecider.ChatMode.Muted
            else -> null
        }

        const val ACTION_INCOMING_MESSAGE = "website.chagai.matrixchat.INCOMING_MESSAGE"
        const val ACTION_PUSH_RECEIVED = "website.chagai.matrixchat.PUSH_RECEIVED"
        const val ACTION_NOT_A_RING = "website.chagai.matrixchat.NOT_A_RING"
        const val ACTION_RING_NOW = "website.chagai.matrixchat.INCOMING_RING_NOW"
        const val ACTION_DISMISS = "website.chagai.matrixchat.INCOMING_RING_DISMISS"
        const val ACTION_DISMISS_MISSED = "website.chagai.matrixchat.INCOMING_RING_DISMISS_MISSED"

        fun dismissMissedIntent(context: Context, ring: IncomingRing): PendingIntent = PendingIntent.getBroadcast(
            context,
            ring.id.hashCode() + 5,
            ring.writeTo(Intent(context, IncomingRingReceiver::class.java).setAction(ACTION_DISMISS_MISSED)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun dismissIntent(context: Context, ring: IncomingRing): PendingIntent = PendingIntent.getBroadcast(
            context,
            ring.id.hashCode() + 4,
            // The ring rides along so Dismiss can mark its chat read even if the state is gone.
            ring.writeTo(Intent(context, IncomingRingReceiver::class.java).setAction(ACTION_DISMISS)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
