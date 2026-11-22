/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

import io.element.android.features.callreminders.api.ringmode.RoomRingModes
import io.element.android.features.callreminders.impl.remote.RemoteRing

/**
 * Decides whether an incoming message rings like a call. Pure: no Android, no I/O, so every rule
 * is pinned by `IncomingRingDeciderTest`.
 *
 * The rules, in order:
 * 1. Never our own messages, never a server "📞 RING:" request (that has its own, stricter path in
 *    [RemoteRing]), never anything older than [MAX_AGE_MILLIS] — a push that sat in Doze for an
 *    hour must not ring for a visitor who left long ago. A late message still gets its ordinary
 *    notification; only the ring is skipped.
 * 2. A bridge's "Incoming call. Use the WhatsApp app to answer." rings — in any chat — when the
 *    bridged-calls switch is on.
 * 3. Any other message rings only in a chat the user set to "Ring like a call". In such a chat the
 *    callbot's messages read as a website visitor; anyone else's as a message.
 */
object IncomingRingDecider {
    /** How old a message may be and still ring. Generous for a slow push, short of "stale". */
    const val MAX_AGE_MILLIS = 120_000L

    /**
     * "Incoming call", "Incoming video call", "Incoming voice call" at the start of the notice —
     * not "Missed call", which must not ring.
     */
    private val CALL_NOTICE = Regex("""^\s*(?:📞|📹)?\s*incoming\s+(?:video\s+|voice\s+|audio\s+)?call\b""", RegexOption.IGNORE_CASE)
    private val USE_THE_APP = Regex("""use the (.+?) app to answer""", RegexOption.IGNORE_CASE)

    data class Message(
        val eventId: String,
        val sessionUserId: String,
        val roomId: String,
        val roomName: String?,
        val senderId: String,
        val senderName: String?,
        val body: String?,
        val linkUrl: String?,
        val timestampMillis: Long,
    )

    data class Settings(
        val ringingRooms: Set<String>,
        val bridgedCallsRing: Boolean,
        val callbotUserId: String,
    )

    fun isBridgedCallNotice(body: String?): Boolean = body != null && CALL_NOTICE.containsMatchIn(body)

    fun bridgeOf(senderId: String, body: String?): Bridge? =
        body?.let { USE_THE_APP.find(it)?.groupValues?.get(1)?.let(Bridge::fromName) } ?: Bridge.fromSender(senderId)

    fun decide(message: Message, settings: Settings, nowMillis: Long): IncomingRing? {
        if (message.senderId == message.sessionUserId) return null
        if (RemoteRing.looksLikeRing(message.body)) return null
        // A timestamp of 0 means "unknown"; better to ring than to drop a real visitor.
        if (message.timestampMillis > 0 && nowMillis - message.timestampMillis > MAX_AGE_MILLIS) return null

        if (settings.bridgedCallsRing && isBridgedCallNotice(message.body)) {
            return message.toRing(IncomingRing.Kind.BridgedCall, bridge = bridgeOf(message.senderId, message.body), link = null)
        }
        if (message.roomId !in settings.ringingRooms) return null
        val kind = if (message.senderId == settings.callbotUserId) IncomingRing.Kind.WebsiteVisitor else IncomingRing.Kind.ChatMessage
        return message.toRing(kind, bridge = null, link = message.linkUrl)
    }

    /** What the push itself says: no text, no sender — only where and which event. */
    data class Push(
        val eventId: String,
        val sessionUserId: String,
        val roomId: String,
        val receivedAtMillis: Long,
    )

    /**
     * **Early ring**: may a bare push ring at once, before its message is fetched?
     *
     * Only in a chat set to "Ring like a call" — there *every* incoming message rings, so the
     * fetch cannot change the answer except in the rare cases that [decide] rejects (our own
     * message, a "📞 RING:" request, a stale message, a non-message such as a reaction in an
     * encrypted chat); those stop the early ring as soon as the fetch lands. A bridged
     * "Incoming call" in an ordinary chat cannot be told apart from any other message until it is
     * fetched, so it never rings early.
     *
     * [recentPushes] is how many pushes arrived in the last [BURST_WINDOW_MILLIS] *before* this
     * one: a burst is a backlog being replayed after the phone was offline (ntfy keeps them), and
     * those messages are usually old, so they wait for the fetch and its age check.
     */
    fun decideEarly(push: Push, settings: Settings, earlyRing: Boolean, recentPushes: Int, label: RoomRingModes.RoomLabel?): IncomingRing? {
        if (!earlyRing) return null
        if (push.roomId !in settings.ringingRooms) return null
        if (recentPushes >= BURST_THRESHOLD) return null
        return IncomingRing(
            id = push.eventId,
            kind = if (label?.isWebsite == true) IncomingRing.Kind.WebsiteVisitor else IncomingRing.Kind.ChatMessage,
            sessionId = push.sessionUserId,
            roomId = push.roomId,
            roomName = label?.name,
            senderName = null,
            body = null,
            linkUrl = null,
            bridge = null,
            receivedAtMillis = push.receivedAtMillis,
            early = true,
        )
    }

    /** The label to remember after a real (fetched) ring. */
    fun labelFor(ring: IncomingRing) = RoomRingModes.RoomLabel(name = ring.roomName, isWebsite = ring.kind == IncomingRing.Kind.WebsiteVisitor)

    /**
     * The fetched message for an event that is ringing early: replace the placeholder with the real
     * ring (same id), or stop it when [decide] says it does not ring after all.
     */
    sealed interface Refinement {
        data class Update(val ring: IncomingRing) : Refinement
        data object Stop : Refinement
    }

    fun refine(early: IncomingRing, decided: IncomingRing?): Refinement =
        if (decided == null) Refinement.Stop else Refinement.Update(decided.copy(early = false, receivedAtMillis = decided.receivedAtMillis.takeIf { it > 0 } ?: early.receivedAtMillis))

    const val BURST_WINDOW_MILLIS = 3_000L
    const val BURST_THRESHOLD = 2

    private fun Message.toRing(kind: IncomingRing.Kind, bridge: Bridge?, link: String?) = IncomingRing(
        id = eventId,
        kind = kind,
        sessionId = sessionUserId,
        roomId = roomId,
        roomName = roomName,
        senderName = senderName,
        body = body,
        linkUrl = link,
        bridge = bridge,
        receivedAtMillis = timestampMillis,
    )
}
