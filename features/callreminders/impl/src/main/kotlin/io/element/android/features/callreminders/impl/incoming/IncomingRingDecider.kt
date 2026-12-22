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
 * 2. A bridge's call notice (see [isCallNotice] for every bridge's wording) **never** rings in a
 *    chat set to "Never ring for calls here", nor — while "Muted chats don't ring for calls" is on —
 *    in a chat muted or set to mentions only (chagai.52). Otherwise it rings — in any chat — when
 *    the bridged-calls switch is on, unless Android's Do Not Disturb would block a call
 *    ([Settings.dndAllowsCalls]); with "Vibrate only" it shows the call screen but only vibrates.
 *    All of these only skip the ring: the ordinary notification stays, except in a muted chat
 *    ([hidesNotification]).
 * 3. Any other message rings only in a chat the user set to "Ring like a call". In such a chat the
 *    callbot's messages read as a website visitor; anyone else's as a message.
 */
object IncomingRingDecider {
    /** How old a message may be and still ring. Generous for a slow push, short of "stale". */
    const val MAX_AGE_MILLIS = 120_000L

    /**
     * "Incoming call", "Incoming video call", "Incoming group call", "📲 Incoming call from Anna"
     * at the start of the notice — not "Missed call" / "Call missed", which must not ring.
     *
     * Real wording per bridge on his server (Synapse, read-only, 2026-11-23):
     * * WhatsApp: "Incoming call. Use the WhatsApp app to answer." / "Incoming group call. …" (m.text)
     * * Signal: "Incoming call" (m.notice)
     * * Teams (his v31.4 build): "📲 Incoming call from <name>" (m.notice)
     */
    private val CALL_NOTICE = Regex("""^\s*(?:📞|📹|📲|☎️?)?\s*incoming\s+(?:(?:group|video|voice|audio)\s+)*call\b""", RegexOption.IGNORE_CASE)

    /**
     * "Started a call" / "Started a video call" (Telegram, m.notice), "* Rachel started a call"
     * (the old Telegram bridge's emote), "wawrys77 started an audio call" (Instagram),
     * "**Started a call.** Open Facebook Messenger to answer." (the old Facebook bridge).
     * Ordinary words, so it only counts when the sender is a bridge puppet ([Bridge.fromSender]).
     */
    private val STARTED_CALL = Regex("""^\s*\**\s*(?:\S+\s+){0,4}?started\s+an?\s+(?:(?:group|video|voice|audio)\s+)*call\b""", RegexOption.IGNORE_CASE)
    private val GROUP_CALL = Regex("""\bgroup\s+(?:video\s+|voice\s+)?call\b""", RegexOption.IGNORE_CASE)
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
        /** The chat's own notification setting on this account; null = the default (not chosen for this chat). */
        val chatMode: ChatMode? = null,
    )

    /** A chat's user-chosen notification setting, as far as ringing cares. */
    enum class ChatMode { AllMessages, MentionsOnly, Muted }

    data class Settings(
        val ringingRooms: Set<String>,
        val bridgedCallsRing: Boolean,
        val callbotUserId: String,
        /** Chats set to "Never ring for calls here". */
        val neverRingCallRooms: Set<String> = emptySet(),
        /** "Muted chats don't ring for calls" (default on). */
        val mutedChatsDontRing: Boolean = true,
        /** "Vibrate only" for bridged calls: call screen + vibration, no ringtone. */
        val callsVibrateOnly: Boolean = false,
        /** False while Android's Do Not Disturb would silence a phone call from this app. */
        val dndAllowsCalls: Boolean = true,
    )

    fun isBridgedCallNotice(body: String?): Boolean = body != null && CALL_NOTICE.containsMatchIn(body)

    /** Any bridge's "someone is calling you" notice, see [CALL_NOTICE] and [STARTED_CALL]. */
    fun isCallNotice(senderId: String, body: String?): Boolean =
        isBridgedCallNotice(body) || (body != null && Bridge.fromSender(senderId) != null && STARTED_CALL.containsMatchIn(body))

    fun isGroupCall(body: String?): Boolean = body != null && GROUP_CALL.containsMatchIn(body)

    fun bridgeOf(senderId: String, body: String?): Bridge? =
        body?.let { USE_THE_APP.find(it)?.groupValues?.get(1)?.let(Bridge::fromName) } ?: Bridge.fromSender(senderId)

    fun decide(message: Message, settings: Settings, nowMillis: Long): IncomingRing? {
        if (message.senderId == message.sessionUserId) return null
        if (RemoteRing.looksLikeRing(message.body)) return null
        // A timestamp of 0 means "unknown"; better to ring than to drop a real visitor.
        if (message.timestampMillis > 0 && nowMillis - message.timestampMillis > MAX_AGE_MILLIS) return null

        if (isCallNotice(message.senderId, message.body)) {
            // chagai.52: a call this chat should not ring for stays a plain notification —
            // whatever else the chat is set to ("Ring like a call" included).
            if (message.roomId in settings.neverRingCallRooms) return null
            if (isQuietChat(message, settings)) return null
            if (settings.bridgedCallsRing) {
                if (!settings.dndAllowsCalls) return null
                val bridge = bridgeOf(message.senderId, message.body)
                return message.toRing(IncomingRing.Kind.BridgedCall, bridge = bridge, link = null)
                    .copy(
                        appLink = bridge?.chatLink(message.senderId, groupCall = isGroupCall(message.body)),
                        vibrateOnly = settings.callsVibrateOnly,
                    )
            }
        }
        if (message.roomId !in settings.ringingRooms) return null
        val kind = if (message.senderId == settings.callbotUserId) IncomingRing.Kind.WebsiteVisitor else IncomingRing.Kind.ChatMessage
        return message.toRing(kind, bridge = null, link = message.linkUrl)
    }

    private fun isQuietChat(message: Message, settings: Settings) =
        settings.mutedChatsDontRing && (message.chatMode == ChatMode.Muted || message.chatMode == ChatMode.MentionsOnly)

    /**
     * Should the ordinary notification for [message] be left out too (chagai.52)? Only for a
     * bridge's call notice in a **muted** chat while "Muted chats don't ring for calls" is on: the
     * server pushes call notices even from muted chats (so they could ring), and once the app
     * decides not to ring, the chat behaves like any muted chat — nothing on screen. A chat set to
     * mentions only keeps its ordinary notification.
     */
    fun hidesNotification(message: Message, settings: Settings): Boolean =
        message.senderId != message.sessionUserId &&
            settings.mutedChatsDontRing &&
            message.chatMode == ChatMode.Muted &&
            isCallNotice(message.senderId, message.body)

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

    /**
     * A second ringing message **in the same chat while it is still ringing** (the callbot sends
     * two within 2-4 s: "the visitor … turned on their mic" then "someone is … in the call room
     * with you now"). It does not start a new ring — that replaced the ringing notification and
     * the call screen with a placeholder that had no link, so "Open link" vanished after a few
     * seconds, leaving only Dismiss (chagai.23 and older). Instead it is folded into the ring
     * that is going: same id (so the call screen, the timeout and the buttons stay), newer text,
     * and a link / app only ever *added*, never lost. A bare push (early) adds nothing but its id.
     */
    fun absorb(current: IncomingRing, next: IncomingRing): IncomingRing = current.copy(
        kind = if (next.early) current.kind else next.kind,
        roomName = next.roomName ?: current.roomName,
        senderName = next.senderName ?: current.senderName,
        body = next.body ?: current.body,
        linkUrl = next.linkUrl ?: current.linkUrl,
        bridge = next.bridge ?: current.bridge,
        appLink = next.appLink ?: current.appLink,
        detail = next.detail ?: current.detail,
        vibrateOnly = if (next.early) current.vibrateOnly else next.vibrateOnly,
    )

    /**
     * Which rings are **one caller**. A chat is one caller. And *the website* is one caller however
     * many chats it writes into: one tap on "Ring my phone" posts into the visitors chat and sends
     * the ring request into the ring chat, and that must be one ring, not two (chagai.34).
     */
    fun callerKey(ring: IncomingRing): String =
        if (ring.kind == IncomingRing.Kind.WebsiteVisitor) ring.sessionId + "|website" else ring.sessionId + "|" + ring.roomId

    /** [next] arrives while [going] rings: the same caller is folded in ([absorb]), anyone else replaces it. */
    fun sameCaller(going: IncomingRing, next: IncomingRing): Boolean =
        going.sessionId == next.sessionId && (going.roomId == next.roomId || callerKey(going) == callerKey(next))

    /**
     * Rings like a **phone call**: the phone's own ringtone on the ring stream, at the ring volume,
     * silent when the phone is on silent. True for a bridged call (always was) and, since chagai.34,
     * for a website visitor — "someone wants to talk" is a call, not an alarm. A message in a chat
     * set to "Ring like a call" keeps the loud alarm tone the user asked that chat to wake them with.
     */
    fun ringsLikePhoneCall(kind: IncomingRing.Kind): Boolean =
        kind == IncomingRing.Kind.BridgedCall || kind == IncomingRing.Kind.WebsiteVisitor

    /**
     * After he *answered* (Open …) or dismissed a ring, the same chat does not ring again for
     * [QUIET_AFTER_HANDLED_MILLIS]: the callbot's follow-up "… in the call room with you now"
     * arrives 2-4 s later and must not ring a second time for the call he is already joining.
     * The follow-up is marked read too, so a handled call leaves no unread behind.
     */
    fun isQuietAfterHandled(handledAtMillis: Long?, nowMillis: Long): Boolean =
        handledAtMillis != null && nowMillis - handledAtMillis in 0..QUIET_AFTER_HANDLED_MILLIS

    const val QUIET_AFTER_HANDLED_MILLIS = 30_000L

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
