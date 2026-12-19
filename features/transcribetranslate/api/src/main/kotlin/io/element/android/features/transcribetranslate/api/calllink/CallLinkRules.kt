/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.calllink

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Fork (Matrix Chat, "room call link"): the pure rules, unit-tested in `CallLinkRulesTest`.
 *
 * A chat's call link is stored on the server in one of two places, both with the type [TYPE] and
 * the content `{"url": "https://…"}`:
 *
 * 1. **Room state** (`PUT /rooms/{id}/state/website.chagai.call_link/`) — preferred: it syncs to all
 *    his devices and every member (and their apps) can see it. Needs the power level for state
 *    events (`state_default`, normally 50), which in a chat somebody else created he often lacks.
 * 2. **Room account data** (`PUT /user/{me}/rooms/{id}/account_data/website.chagai.call_link`) —
 *    the fallback when the server refuses the state event: private to his account, still on every
 *    one of his devices.
 *
 * When both exist, **his own account data wins**: it is the choice he made himself, the room state
 * may have been set by someone else.
 */
object CallLinkRules {
    const val TYPE = "website.chagai.call_link"
    const val KEY_URL = "url"

    enum class Source {
        /** Room state: everyone in the chat sees it. */
        ROOM,

        /** His room account data: only his account sees it. */
        MINE,

        /**
         * chagai.50: neither is set here, but the **other person's** call invites in this chat carry their link
         * (`website.chagai.call_link` inside `m.call.invite`). Used so that calls from this phone go to the same
         * link — e.g. Molly's phone in the Molly chat, where his link is private to his account.
         */
        THEIRS,
    }

    data class CallLink(val url: String, val source: Source)

    /**
     * What he typed → the link to store, or null when it is not a usable web link.
     * A bare host ("meet.chagai.website/molly") gets `https://`; only http(s) is accepted, so a
     * stored link can never launch an arbitrary scheme on a phone that answers a call.
     */
    fun normalize(input: String?): String? {
        val t = input?.trim().orEmpty()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val withScheme = when {
            Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(t) -> t
            t.contains("://") -> return null
            else -> "https://$t"
        }
        val m = Regex("""^(https?)://([^/?#\s:@]+)(:\d{1,5})?([/?#].*)?$""", RegexOption.IGNORE_CASE).find(withScheme) ?: return null
        val host = m.groupValues[2]
        if (!host.contains('.') || host.startsWith('.') || host.endsWith('.')) return null
        return m.groupValues[1].lowercase() + "://" + host.lowercase() + m.groupValues[3] + m.groupValues[4]
    }

    /** The url in a stored `{"url": …}` document; null for none, empty, `{}` or anything not a web link. */
    fun parseUrl(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        val url = (obj[KEY_URL] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return normalize(url)
    }

    /**
     * The link this phone uses: his own (account data) first, else the chat's (state), else (chagai.50) the link
     * the other person's calls in this chat carry ([theirsUrl]).
     */
    fun effective(roomStateJson: String?, accountDataJson: String?, theirsUrl: String? = null): CallLink? {
        parseUrl(accountDataJson)?.let { return CallLink(it, Source.MINE) }
        parseUrl(roomStateJson)?.let { return CallLink(it, Source.ROOM) }
        normalize(theirsUrl)?.let { return CallLink(it, Source.THEIRS) }
        return null
    }

    /** The document to store; `{}` clears (Matrix has no delete for state or account data). */
    fun contentJson(url: String?): String =
        if (url == null) "{}" else JsonObject(mapOf(KEY_URL to JsonPrimitive(url))).toString()

    /** "https://meet.chagai.website/molly" → "meet.chagai.website/molly" (for a notification line). */
    fun display(url: String): String = url.replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "").trimEnd('/')

    // --- legacy (m.call.invite) calls ---

    /** A classic call invite rings for its `lifetime`; most clients send 60 s (Element Web) or 90 s. */
    const val LEGACY_LIFETIME_MS = 60_000L

    /** A ring shorter than this is not worth starting. */
    const val MIN_RING_MS = 5_000L

    /** A classic call that is already over when its push arrives. */
    const val LEGACY_MISSED_BODY = "📞 Missed call"

    /**
     * When a classic call invite sent at [eventTs] and seen at [nowMs] should stop ringing, or null
     * when it is already over (a late push) and should only be shown as a missed call. A phone clock
     * a little behind the server is tolerated (the age is never taken as negative).
     */
    fun legacyRingUntil(eventTs: Long, nowMs: Long, lifetimeMs: Long = LEGACY_LIFETIME_MS): Long? {
        val age = (nowMs - eventTs).coerceAtLeast(0)
        val left = lifetimeMs - age
        if (left < MIN_RING_MS) return null
        return nowMs + left
    }
}
