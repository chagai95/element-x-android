/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

import android.content.Intent

/**
 * Something that should **ring like a phone call** right now: a website visitor, a message in a
 * chat set to "Ring like a call", or a call on a bridged network (WhatsApp, Signal, …) that can
 * only be answered in that network's own app.
 *
 * Plain strings and longs only, so it travels in Intent extras — including the PendingIntent of
 * the exact-alarm trampoline, where custom Parcelables are best avoided.
 */
data class IncomingRing(
    /** The Matrix event id; also the dedupe key across push and re-delivery. */
    val id: String,
    val kind: Kind,
    val sessionId: String,
    val roomId: String,
    val roomName: String?,
    val senderName: String?,
    /** The message itself, for [Kind.ChatMessage]; unused for the other kinds. */
    val body: String?,
    /** Opened by "Open call" / "Open link" / swipe. Null for a bridged call. */
    val linkUrl: String?,
    /** Which app answers a [Kind.BridgedCall]. */
    val bridge: Bridge?,
    /**
     * For a [Kind.BridgedCall]: a deep link into *that chat* in the bridge's app when the puppet id
     * carries one (wa.me/<number>, tg://openmessage?user_id=…, fb-messenger://user-thread/…), see
     * [Bridge.chatLink]. Null = just launch the app.
     */
    val appLink: String? = null,
    val receivedAtMillis: Long,
    /**
     * Started from the push alone, before the message was fetched (see
     * [IncomingRingDecider.decideEarly]): the names and the link are still placeholders, and the
     * fetched message either fills them in or, if it turns out not to ring, stops it.
     */
    val early: Boolean = false,
    /**
     * Who is ringing, for a ring the website asked for (chagai.34): the lines the server put into
     * its ring request — time and place, visit count, IP address, where they came from, the
     * browser. Shown under the subtitle on the call screen and in the expanded notification.
     */
    val detail: String? = null,
    /** chagai.52, "Vibrate only" for calls: the call screen and vibration, no ringtone. */
    val vibrateOnly: Boolean = false,
) {
    enum class Kind {
        /** The website's callbot: "someone is on chagai.website and wants to talk". */
        WebsiteVisitor,

        /** Any other message in a chat set to "Ring like a call". */
        ChatMessage,

        /** "Incoming call. Use the WhatsApp app to answer." and its siblings. */
        BridgedCall,
    }

    /** The action the big button and the swipe perform; null means there is only Dismiss. */
    val hasPrimaryAction: Boolean get() = linkUrl != null || bridge != null

    fun writeTo(intent: Intent): Intent = intent.apply {
        putExtra(X_ID, id)
        putExtra(X_KIND, kind.name)
        putExtra(X_SESSION, sessionId)
        putExtra(X_ROOM, roomId)
        putExtra(X_ROOM_NAME, roomName)
        putExtra(X_SENDER_NAME, senderName)
        putExtra(X_BODY, body)
        putExtra(X_LINK, linkUrl)
        putExtra(X_BRIDGE, bridge?.name)
        putExtra(X_APP_LINK, appLink)
        putExtra(X_AT, receivedAtMillis)
        putExtra(X_EARLY, early)
        putExtra(X_DETAIL, detail)
        putExtra(X_VIBRATE_ONLY, vibrateOnly)
    }

    companion object {
        private const val X_ID = "incoming_ring_id"
        private const val X_KIND = "incoming_ring_kind"
        private const val X_SESSION = "incoming_ring_session"
        private const val X_ROOM = "incoming_ring_room"
        private const val X_ROOM_NAME = "incoming_ring_room_name"
        private const val X_SENDER_NAME = "incoming_ring_sender_name"
        private const val X_BODY = "incoming_ring_body"
        private const val X_LINK = "incoming_ring_link"
        private const val X_BRIDGE = "incoming_ring_bridge"
        private const val X_APP_LINK = "incoming_ring_app_link"
        private const val X_AT = "incoming_ring_at"
        private const val X_EARLY = "incoming_ring_early"
        private const val X_DETAIL = "incoming_ring_detail"
        private const val X_VIBRATE_ONLY = "incoming_ring_vibrate_only"

        fun readFrom(intent: Intent?): IncomingRing? {
            intent ?: return null
            val id = intent.getStringExtra(X_ID) ?: return null
            val kind = intent.getStringExtra(X_KIND)?.let { k -> Kind.entries.firstOrNull { it.name == k } } ?: return null
            return IncomingRing(
                id = id,
                kind = kind,
                sessionId = intent.getStringExtra(X_SESSION).orEmpty(),
                roomId = intent.getStringExtra(X_ROOM).orEmpty(),
                roomName = intent.getStringExtra(X_ROOM_NAME),
                senderName = intent.getStringExtra(X_SENDER_NAME),
                body = intent.getStringExtra(X_BODY),
                linkUrl = intent.getStringExtra(X_LINK),
                bridge = intent.getStringExtra(X_BRIDGE)?.let { b -> Bridge.entries.firstOrNull { it.name == b } },
                appLink = intent.getStringExtra(X_APP_LINK),
                receivedAtMillis = intent.getLongExtra(X_AT, 0L),
                early = intent.getBooleanExtra(X_EARLY, false),
                detail = intent.getStringExtra(X_DETAIL),
                vibrateOnly = intent.getBooleanExtra(X_VIBRATE_ONLY, false),
            )
        }
    }
}

private const val WHATSAPP = "com.whatsapp"
private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"

/**
 * A bridged network whose calls cannot be answered in Matrix, and the app that can answer them.
 *
 * Identified from the bridge's own notice ("… Use the WhatsApp app to answer.") first and from the
 * puppet's user-id prefix second. The prefixes are the real ghosts on his server (2026-11-23):
 * `@whatsapp_…`, `@signal_…`, `@telegram_…`, `@messenger_…` / `@facebook_…` (mautrix-meta
 * Messenger, and the old mautrix-facebook), `@instagram_…`, `@linkedin_…`, `@msteams_…`.
 * Keep [packages] in step with the `<queries>` in this module's manifest.
 */
enum class Bridge(
    val displayName: String,
    /** Tried in order; the first one installed is launched. */
    val packages: List<String>,
    val senderPrefixes: List<String>,
) {
    WhatsApp("WhatsApp", listOf(WHATSAPP_BUSINESS, WHATSAPP), listOf("whatsapp_", "whatsapp-")),
    Signal("Signal", listOf("org.thoughtcrime.securesms", "im.molly.app"), listOf("signal_", "signal-")),
    Telegram(
        "Telegram",
        listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.messenger.beta", "org.telegram.plus", "org.thunderdog.challegram"),
        listOf("telegram_", "telegram-"),
    ),
    Messenger("Messenger", listOf("com.facebook.orca", "com.facebook.mlite"), listOf("messenger_", "facebook_", "facebook-", "meta_")),
    Instagram("Instagram", listOf("com.instagram.android", "com.instagram.lite"), listOf("instagram_", "instagram-")),
    LinkedIn("LinkedIn", listOf("com.linkedin.android"), listOf("linkedin_", "linkedin-")),
    Teams("Teams", listOf("com.microsoft.teams"), listOf("msteams_", "teams_", "teams-")),
    ;

    /**
     * [packages] in the order to try. For WhatsApp the user picks Business (default) or the regular
     * app; the other one stays as the fallback when the chosen one is not installed.
     */
    fun packagesInOrder(whatsAppBusiness: Boolean): List<String> = when {
        this != WhatsApp -> packages
        whatsAppBusiness -> listOf(WHATSAPP_BUSINESS, WHATSAPP)
        else -> listOf(WHATSAPP, WHATSAPP_BUSINESS)
    }

    /**
     * A deep link straight into the caller's chat, when the puppet id carries something the app
     * understands; null otherwise (the app is just launched). Not for group calls: the caller's
     * 1:1 chat is the wrong place for those.
     *
     * * WhatsApp `@whatsapp_41791234567` → `https://wa.me/41791234567` (opened in the chosen WhatsApp).
     *   A LID puppet (`@whatsapp_lid-…`) has no number → none.
     * * Telegram `@telegram_605222889` → `tg://openmessage?user_id=605222889` (Telegram's own
     *   contact-integration link; the chat must be known to the app, which it is).
     * * Messenger `@messenger_1000…` / `@facebook_1000…` → `fb-messenger://user-thread/1000…`.
     * * Signal (UUID only), Instagram (numeric id, no username), LinkedIn, Teams → none.
     */
    fun chatLink(senderId: String, groupCall: Boolean): String? {
        if (groupCall) return null
        val local = senderId.removePrefix("@").substringBefore(':').lowercase()
        val id = senderPrefixes.firstOrNull(local::startsWith)?.let { local.removePrefix(it) } ?: return null
        if (id.isEmpty() || !id.all(Char::isDigit)) return null
        return when (this) {
            WhatsApp -> "https://wa.me/$id"
            Telegram -> "tg://openmessage?user_id=$id"
            Messenger -> "fb-messenger://user-thread/$id"
            else -> null
        }
    }

    companion object {
        /** wa.me, api.whatsapp.com and whatsapp:// links: opened in the chosen WhatsApp, not a chooser. */
        fun isWhatsAppLink(url: String): Boolean {
            val u = url.trim().lowercase()
            return u.startsWith("whatsapp:") ||
                Regex("""^https?://(www\.)?(wa\.me|api\.whatsapp\.com|chat\.whatsapp\.com)(/|$)""").containsMatchIn(u)
        }

        fun fromSender(senderId: String): Bridge? {
            val localpart = senderId.removePrefix("@").substringBefore(':').lowercase()
            return entries.firstOrNull { b -> b.senderPrefixes.any(localpart::startsWith) }
        }

        fun fromName(name: String): Bridge? {
            val n = name.trim().lowercase()
            return entries.firstOrNull { it.displayName.lowercase() == n || n.startsWith(it.displayName.lowercase()) }
                ?: when {
                    n.contains("facebook") || n.contains("messenger") -> Messenger
                    n.contains("teams") -> Teams
                    else -> null
                }
        }
    }
}
