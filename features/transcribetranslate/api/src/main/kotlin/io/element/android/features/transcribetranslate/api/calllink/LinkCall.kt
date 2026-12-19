/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.calllink

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.net.URLEncoder
import kotlin.random.Random

/**
 * Fork (Matrix Chat, "call link", chagai.47): a **ringing call that meets on the chat's call link**.
 *
 * Why classic call signalling (`m.call.invite` / `m.call.answer` / `m.call.reject` / `m.call.hangup`)
 * and not an Element Call ring: the caller must learn *that the other side answered*. With classic
 * signalling the answer is an explicit event ([TYPE_ANSWER]) the caller can read; with Element Call
 * the callee would have to join the MatrixRTC session (a room state event) to be seen, which also
 * makes every other client show "call in progress". The receiving phone already rings for classic
 * invites (chagai.44), also from push with the app closed (the server's default `.m.rule.call` push
 * rule sends it with the ring sound).
 *
 * Both sides use **the caller's link**: the invite carries it in [KEY_LINK] (`{"url": …}`), so the
 * callee does not need to be able to read the caller's private room account data. The callee falls
 * back to the link it knows for the chat when an invite has none.
 *
 * The events are sent **unencrypted** through the client API with the session token (like the call
 * link itself; only chagai.website accounts): that is what lets the other phone read the invite
 * (and the caller read the answer) with a plain HTTP call while the app is in the background, and
 * what lets the server's `.m.rule.call` push rule ring it. Nothing secret is in them — a link to a
 * meeting room and a placeholder SDP (there is no WebRTC media in this call).
 *
 * Pure parts are unit-tested in `LinkCallTest`. Log lines `LINKCALL step=…` (no links, no ids).
 */
object LinkCall {
    const val TYPE_INVITE = "m.call.invite"
    const val TYPE_ANSWER = "m.call.answer"
    const val TYPE_REJECT = "m.call.reject"
    const val TYPE_HANGUP = "m.call.hangup"
    const val TYPE_SELECT_ANSWER = "m.call.select_answer"

    /** In an invite: `{"url": "https://…"}` — where both sides meet. */
    const val KEY_LINK = CallLinkRules.TYPE

    /** In an answer: marks that it was answered by opening the link (no media). */
    const val KEY_ANSWERED_BY_LINK = "website.chagai.answered_by_link"

    /** How long the caller rings (and the invite's `lifetime`). Same as the receiver's classic-call ring. */
    const val LIFETIME_MS = CallLinkRules.LEGACY_LIFETIME_MS

    /** How often the caller (and a ringing callee) asks the server for the other side's reply. */
    const val POLL_MS = 1_500L

    private const val PLACEHOLDER_SDP = "v=0\r\no=- 0 0 IN IP4 127.0.0.1\r\ns=call link\r\nt=0 0\r\n" +
        "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\nc=IN IP4 0.0.0.0\r\na=inactive\r\n"

    data class Invite(val callId: String, val partyId: String?, val link: String?, val senderId: String?, val video: Boolean)

    /** What the other side did. */
    sealed interface Outcome {
        val by: String

        /** Answered: open the link. */
        data class Answered(override val by: String, val partyId: String? = null) : Outcome

        /** Declined (`m.call.reject`). */
        data class Declined(override val by: String) : Outcome

        /** Hung up (`m.call.hangup`): the caller cancelled, or a callee ended it. */
        data class HungUp(override val by: String, val reason: String?) : Outcome
    }

    fun newCallId(): String = "mclink" + System.currentTimeMillis().toString(36) + randomToken(8)

    fun newPartyId(): String = randomToken(10)

    private fun randomToken(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        return (1..n).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    }

    // --- event contents ---

    fun inviteJson(callId: String, partyId: String, link: String, video: Boolean): String = JsonObject(
        mapOf(
            "call_id" to JsonPrimitive(callId),
            "party_id" to JsonPrimitive(partyId),
            "version" to JsonPrimitive("1"),
            "lifetime" to JsonPrimitive(LIFETIME_MS),
            "offer" to JsonObject(
                mapOf(
                    "type" to JsonPrimitive("offer"),
                    "sdp" to JsonPrimitive(if (video) PLACEHOLDER_SDP + "m=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\na=inactive\r\n" else PLACEHOLDER_SDP),
                )
            ),
            KEY_LINK to JsonObject(mapOf(CallLinkRules.KEY_URL to JsonPrimitive(link))),
        )
    ).toString()

    fun answerJson(callId: String, partyId: String): String = JsonObject(
        mapOf(
            "call_id" to JsonPrimitive(callId),
            "party_id" to JsonPrimitive(partyId),
            "version" to JsonPrimitive("1"),
            "answer" to JsonObject(mapOf("type" to JsonPrimitive("answer"), "sdp" to JsonPrimitive(PLACEHOLDER_SDP))),
            KEY_ANSWERED_BY_LINK to JsonPrimitive(true),
        )
    ).toString()

    fun rejectJson(callId: String, partyId: String): String = JsonObject(
        mapOf("call_id" to JsonPrimitive(callId), "party_id" to JsonPrimitive(partyId), "version" to JsonPrimitive("1"))
    ).toString()

    fun hangupJson(callId: String, partyId: String, reason: String): String = JsonObject(
        mapOf(
            "call_id" to JsonPrimitive(callId),
            "party_id" to JsonPrimitive(partyId),
            "version" to JsonPrimitive("1"),
            "reason" to JsonPrimitive(reason),
        )
    ).toString()

    fun selectAnswerJson(callId: String, partyId: String, selectedPartyId: String): String = JsonObject(
        mapOf(
            "call_id" to JsonPrimitive(callId),
            "party_id" to JsonPrimitive(partyId),
            "version" to JsonPrimitive("1"),
            "selected_party_id" to JsonPrimitive(selectedPartyId),
        )
    ).toString()

    // --- parsing ---

    private fun obj(e: JsonElement?) = e as? JsonObject

    private fun str(o: JsonObject?, key: String) = (o?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** A full event (`GET /rooms/{id}/event/{eventId}`) → the invite, or null when it is not a usable one. */
    fun parseInvite(eventJson: String?): Invite? {
        val ev = eventJson?.let { runCatching { obj(Json.parseToJsonElement(it)) }.getOrNull() } ?: return null
        if (str(ev, "type") != TYPE_INVITE) return null
        val content = obj(ev["content"]) ?: return null
        val callId = str(content, "call_id")?.takeIf { it.isNotBlank() } ?: return null
        val link = CallLinkRules.normalize(str(obj(content[KEY_LINK]), CallLinkRules.KEY_URL))
        val sdp = str(obj(content["offer"]), "sdp").orEmpty()
        return Invite(callId, str(content, "party_id"), link, str(ev, "sender"), video = sdp.contains("m=video"))
    }

    /**
     * The newest reply to call [callId] in a `/messages` page (newest first), as seen by the **caller**:
     * only other people's answer / reject / hangup count.
     */
    fun outcomeForCaller(messagesJson: String?, callId: String, me: String): Outcome? =
        callEvents(messagesJson, callId).firstNotNullOfOrNull { (type, sender, content) ->
            if (sender == me) return@firstNotNullOfOrNull null
            when (type) {
                TYPE_ANSWER -> Outcome.Answered(sender, str(content, "party_id"))
                TYPE_REJECT -> Outcome.Declined(sender)
                TYPE_HANGUP -> Outcome.HungUp(sender, str(content, "reason"))
                else -> null
            }
        }

    /**
     * For a **ringing callee**: should it stop? The caller hung up ([Outcome.HungUp] by someone else), or
     * one of his own other devices already answered / declined (same user, another party).
     */
    fun outcomeForCallee(messagesJson: String?, callId: String, me: String, myPartyId: String?): Outcome? =
        callEvents(messagesJson, callId).firstNotNullOfOrNull { (type, sender, content) ->
            val mine = sender == me
            val otherDeviceOfMine = mine && str(content, "party_id") != myPartyId
            when {
                type == TYPE_HANGUP && !mine -> Outcome.HungUp(sender, str(content, "reason"))
                type == TYPE_ANSWER && otherDeviceOfMine -> Outcome.Answered(sender, str(content, "party_id"))
                type == TYPE_REJECT && otherDeviceOfMine -> Outcome.Declined(sender)
                else -> null
            }
        }

    /**
     * chagai.50: the link in the **newest call invite from someone else** in a `/messages` page (newest first),
     * or null. A phone whose chat has no link of its own uses it, so that calls in both directions go to the
     * same meeting (the Molly chat: his link is private to his account, but every call he makes carries it).
     */
    fun latestLinkFromOthers(messagesJson: String?, me: String): String? {
        val root = messagesJson?.let { runCatching { obj(Json.parseToJsonElement(it)) }.getOrNull() } ?: return null
        val chunk = root["chunk"] as? JsonArray ?: return null
        return chunk.firstNotNullOfOrNull { e ->
            val ev = obj(e) ?: return@firstNotNullOfOrNull null
            if (str(ev, "type") != TYPE_INVITE || str(ev, "sender") == me) return@firstNotNullOfOrNull null
            CallLinkRules.normalize(str(obj(obj(ev["content"])?.get(KEY_LINK)), CallLinkRules.KEY_URL))
        }
    }

    private fun callEvents(messagesJson: String?, callId: String): List<Triple<String, String, JsonObject>> {
        val root = messagesJson?.let { runCatching { obj(Json.parseToJsonElement(it)) }.getOrNull() } ?: return emptyList()
        val chunk = root["chunk"] as? JsonArray ?: return emptyList()
        return chunk.mapNotNull { e ->
            val ev = obj(e) ?: return@mapNotNull null
            val content = obj(ev["content"]) ?: return@mapNotNull null
            if (str(content, "call_id") != callId) return@mapNotNull null
            Triple(str(ev, "type") ?: return@mapNotNull null, str(ev, "sender") ?: return@mapNotNull null, content)
        }
    }

    // --- server calls (session token, chagai.website only) ---

    @Volatile var httpOverride: CallLinkRepository.Http? = null
    private val http get() = httpOverride ?: CallLinkRepository.http

    val isAvailable: Boolean get() = CallLinkRepository.isAvailable

    fun me(): String? = CallLinkRepository.userIdProvider()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun txn() = "mclc" + System.currentTimeMillis() + randomToken(6)

    fun sendPath(roomId: String, type: String) = "/rooms/${enc(roomId)}/send/${enc(type)}/${txn()}"

    fun messagesPath(roomId: String) = "/rooms/${enc(roomId)}/messages?dir=b&limit=40&filter=" +
        enc("""{"types":["$TYPE_ANSWER","$TYPE_REJECT","$TYPE_HANGUP"],"lazy_load_members":true}""")

    /** chagai.50: the newest call invites from other people in the chat (for [latestLinkFromOthers]). */
    fun invitesFromOthersPath(roomId: String, me: String) = "/rooms/${enc(roomId)}/messages?dir=b&limit=10&filter=" +
        enc(
            JsonObject(
                mapOf(
                    "types" to JsonArray(listOf(JsonPrimitive(TYPE_INVITE))),
                    "not_senders" to JsonArray(listOf(JsonPrimitive(me))),
                    "lazy_load_members" to JsonPrimitive(true),
                )
            ).toString()
        )

    /**
     * Sends one call event; true when the server took it. Never throws (except cancellation).
     * With [attempts] > 1 it retries (1 s, 2 s, 4 s …) with the **same transaction id**, so the server
     * stores it once even when an earlier try did arrive (chagai.48: a phone just woken by the ring
     * often has no network for a second or two — the answer must still reach the caller).
     */
    suspend fun send(roomId: String, type: String, content: String, attempts: Int = 1): Boolean {
        val path = sendPath(roomId, type)
        var wait = 1_000L
        repeat(attempts.coerceAtLeast(1)) { i ->
            try {
                http.put(path, content)
                Timber.tag(TAG).i("LINKCALL step=sent type=%s try=%d", type, i + 1)
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w("LINKCALL step=send-failed type=%s try=%d err=%s", type, i + 1, e.javaClass.simpleName)
            }
            if (i < attempts - 1) {
                delay(wait)
                wait *= 2
            }
        }
        return false
    }

    /** How many tries an answer / reject gets (≈ 15 s in all). */
    const val REPLY_ATTEMPTS = 5

    /** The invite behind a ringing classic call (≤ [timeoutMs]); null when unknown / not reachable. */
    suspend fun fetchInvite(roomId: String, eventId: String, timeoutMs: Long = 2_500): Invite? = try {
        withTimeoutOrNull(timeoutMs) { parseInvite(http.get("/rooms/${enc(roomId)}/event/${enc(eventId)}")) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.tag(TAG).w("LINKCALL step=invite-read-failed err=%s", e.javaClass.simpleName)
        null
    }

    /**
     * Like [fetchInvite] but keeps trying for up to [totalMs] (chagai.48): used when the ring-time read
     * failed (no network right after the phone woke up) and he taps Answer — the call id and the caller's
     * link are needed then, or the caller never learns about the answer.
     */
    suspend fun fetchInviteRetrying(roomId: String, eventId: String, totalMs: Long = 6_000): Invite? =
        withTimeoutOrNull(totalMs) {
            var wait = 500L
            var invite: Invite? = null
            while (invite == null) {
                invite = fetchInvite(roomId, eventId, timeoutMs = 3_000)
                if (invite == null) {
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(2_000)
                }
            }
            invite
        }

    /** The newest call replies in the chat (raw `/messages` page), or null when the server is not reachable. */
    suspend fun recentReplies(roomId: String): String? = try {
        http.get(messagesPath(roomId))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.tag(TAG).d("LINKCALL step=poll-failed err=%s", e.javaClass.simpleName)
        null
    }

    private const val TAG = "LinkCall"
}
