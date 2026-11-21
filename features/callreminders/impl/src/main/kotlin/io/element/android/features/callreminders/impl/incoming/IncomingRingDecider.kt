/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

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
