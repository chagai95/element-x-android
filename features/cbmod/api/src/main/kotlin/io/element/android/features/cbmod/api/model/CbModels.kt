/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Fork (Matrix Chat): what the Connect Bern moderation server (`/cbmod/`) answers, parsed leniently
 * (missing fields = null / "unknown", unknown fields ignored), so a server that adds a field never
 * breaks the app. The shared contract: `matrix-os/docs/cbmod-contract.md`.
 */

/** One Connect Bern group (`GET /cbmod/groups`). */
data class CbGroup(val roomId: String, val name: String, val network: String?)

data class CbGroups(val groups: List<CbGroup>, val alertRoomId: String?)

/** One group the person is (or was) in (`GET /cbmod/member`). Null = the server does not know. */
data class CbMembership(
    val roomId: String,
    val groupName: String?,
    val membership: String?,
    val joinedAt: Long?,
    val addedBy: String?,
    val addedByName: String?,
    val addedHow: String?,
    val isAdmin: Boolean,
    val adminSince: Long?,
    val madeAdminBy: String?,
    val madeAdminByName: String?,
)

data class CbHistoryEntry(val ts: Long?, val roomId: String?, val text: String)

data class CbMemberInfo(
    val userId: String,
    val displayName: String?,
    val groups: List<CbMembership>,
    val history: List<CbHistoryEntry>,
    /** The server would refuse to remove this person (an admin, one of his own accounts …). */
    val protectedReason: String? = null,
    val isProtected: Boolean = false,
) {
    fun inRoom(roomId: String?): CbMembership? = groups.firstOrNull { it.roomId == roomId }
}

/** One group's answer of `POST /cbmod/remove`. */
data class CbGroupResult(val roomId: String, val groupName: String?, val outcome: Outcome, val error: String?) {
    enum class Outcome {
        /** Removed now. */
        REMOVED,

        /** Was not (or no longer) in that group — nothing to do, not a failure. */
        NOT_MEMBER,

        /** Not removed: [error] says why. */
        FAILED,
    }
}

data class CbRemoveResult(
    val groups: List<CbGroupResult>,
    /** True = message deleted, false = not deleted, null = there was no message to delete. */
    val redacted: Boolean?,
    val redactError: String?,
    /** The server refused the whole thing (his own account, a bot, an admin without force …). */
    val refused: String?,
)

/** The structured part of a message in the "🚨 Connect Bern spam alerts" room. */
data class CbAlert(
    val roomId: String,
    val eventId: String?,
    val sender: String,
    val senderName: String?,
    val groupName: String?,
    /** 0–100. */
    val score: Double?,
    val reason: String?,
) {
    val displayName: String get() = senderName?.takeIf { it.isNotBlank() } ?: sender

    companion object {
        const val CONTENT_KEY = "website.chagai.cbmod.alert"

        /** From a whole event (`{"content":{…}}`) or from the content alone. Null = not an alert. */
        fun fromEventJson(json: String?): CbAlert? {
            if (json.isNullOrBlank() || !json.contains(CONTENT_KEY)) return null
            val root = CbJson.obj(json) ?: return null
            val content = root["content"] as? JsonObject ?: root
            return fromContent(content)
        }

        /**
         * The contract's score is a whole percent (`97`, Matrix content allows no decimals); a
         * decimal 0–1 fraction (`0.97`, the first draft) is read as 97 too. Null = no score.
         */
        fun scorePercent(p: JsonPrimitive?): Double? {
            if (p == null || p is JsonNull) return null
            p.longOrNull?.let { return it.toDouble() }
            val d = p.doubleOrNull ?: return null
            return if (d <= 1.0) d * 100 else d
        }

        fun fromContent(content: JsonObject): CbAlert? {
            val a = content[CONTENT_KEY] as? JsonObject ?: return null
            val roomId = a.str("room_id") ?: return null
            val sender = a.str("sender") ?: a.str("user_id") ?: return null
            return CbAlert(
                roomId = roomId,
                eventId = a.str("event_id"),
                sender = sender,
                senderName = a.str("sender_name"),
                groupName = a.str("group_name"),
                score = scorePercent(a["score"] as? JsonPrimitive),
                reason = a.str("reason"),
            )
        }
    }
}

/** The JSON helpers shared by every parser of this module. */
object CbJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun obj(text: String?): JsonObject? = runCatching { json.parseToJsonElement(text.orEmpty()) as? JsonObject }.getOrNull()

    fun element(text: String?): JsonElement? = runCatching { json.parseToJsonElement(text.orEmpty()) }.getOrNull()

    fun parseGroups(text: String): CbGroups {
        val root = element(text)
        val list = when (root) {
            is JsonArray -> root
            is JsonObject -> root["groups"] as? JsonArray ?: root["rooms"] as? JsonArray
            else -> null
        } ?: JsonArray(emptyList())
        val groups = list.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.str("room_id") ?: return@mapNotNull null
            CbGroup(id, o.str("name") ?: id, o.str("network"))
        }
        return CbGroups(groups, (root as? JsonObject)?.str("alert_room_id"))
    }

    fun parseMember(text: String, userId: String): CbMemberInfo {
        val root = obj(text) ?: JsonObject(emptyMap())
        val groups = (root["groups"] as? JsonArray ?: root["rooms"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.str("room_id") ?: return@mapNotNull null
            CbMembership(
                roomId = id,
                groupName = o.str("name") ?: o.str("group_name"),
                membership = o.str("membership"),
                joinedAt = o.time("joined_at"),
                addedBy = o.personId("added_by"),
                addedByName = o.str("added_by_name") ?: o.personName("added_by"),
                addedHow = o.str("added_how"),
                isAdmin = o.bool("admin") ?: o.bool("is_admin") ?: false,
                adminSince = o.time("admin_since"),
                madeAdminBy = o.personId("made_admin_by"),
                madeAdminByName = o.str("made_admin_by_name") ?: o.personName("made_admin_by"),
            )
        }
        val history = (root["history"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { e ->
            when (e) {
                is JsonObject -> CbHistoryEntry(
                    ts = e.time("ts") ?: e.time("at") ?: e.time("time"),
                    roomId = e.str("room_id"),
                    text = e.str("text") ?: historyText(e) ?: return@mapNotNull null,
                )
                is JsonPrimitive -> e.contentOrNullSafe()?.let { CbHistoryEntry(null, null, it) }
                else -> null
            }
        }
        return CbMemberInfo(
            userId = root.str("user_id") ?: userId,
            displayName = root.str("display_name") ?: root.str("name"),
            groups = groups,
            history = history,
            protectedReason = root.str("protected_reason"),
            isProtected = root.bool("protected") ?: false,
        )
    }

    /** One `history` entry of the contract: `{kind, by:{user_id,display_name}, group_name, via, detail}`. */
    private fun historyText(e: JsonObject): String? {
        val kind = e.str("kind") ?: e.str("action") ?: return null
        val what = when (kind) {
            "added" -> "added"
            "joined" -> "joined"
            "left" -> "left"
            "removed" -> "removed"
            "made_admin" -> "made admin"
            "admin_removed" -> "admin rights removed"
            else -> kind.replace('_', ' ')
        }
        val by = e.str("by_name") ?: e.personName("by") ?: e.personId("by")
        val group = e.str("group_name")
        val detail = e.str("detail")
        return buildString {
            append(what.replaceFirstChar { it.uppercase() })
            if (by != null) append(" by ").append(by)
            if (group != null) append(" in ").append(group)
            if (detail != null) append(" (").append(detail).append(")")
        }
    }

    /** The reason of a 409 "protected" answer. */
    fun refusal(o: JsonObject?): String? {
        o ?: return null
        val reason = o.str("reason")
        val error = o.str("error")
        return when {
            reason != null && error == "protected" -> "protected — $reason"
            reason != null -> reason
            else -> error
        }
    }

    fun parseRemove(text: String): CbRemoveResult {
        val root = obj(text) ?: JsonObject(emptyMap())
        val list = root["results"] as? JsonArray ?: root["groups"] as? JsonArray ?: JsonArray(emptyList())
        val groups = list.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.str("room_id") ?: return@mapNotNull null
            val status = (o.str("status") ?: o.str("result"))?.lowercase()
            val ok = o.bool("ok") ?: o.bool("removed") ?: o.bool("success")
            val outcome = when {
                status in setOf("not_member", "not_in_group", "not_joined", "already_left", "absent", "skipped") -> CbGroupResult.Outcome.NOT_MEMBER
                status in setOf("removed", "kicked", "ok", "done", "success", "would_remove") -> CbGroupResult.Outcome.REMOVED
                status in setOf("failed", "error", "refused", "forbidden") -> CbGroupResult.Outcome.FAILED
                ok == true -> CbGroupResult.Outcome.REMOVED
                else -> CbGroupResult.Outcome.FAILED
            }
            CbGroupResult(id, o.str("name") ?: o.str("group_name"), outcome, o.str("error") ?: o.str("reason")?.takeIf { outcome == CbGroupResult.Outcome.FAILED })
        }
        val redactedEl = root["redacted"] ?: root["message_deleted"]
        val redacted = when (redactedEl) {
            null, is JsonNull -> null
            is JsonPrimitive -> redactedEl.booleanOrNull
            is JsonObject -> redactedEl.bool("ok")
            else -> null
        }
        val redactError = root.str("redaction_error") ?: root.str("redact_error") ?: (redactedEl as? JsonObject)?.str("error")
        val refused = root.str("refused") ?: if (root.bool("ok") == false) root.str("error") ?: root.str("reason") else null
        return CbRemoveResult(groups, redacted, redactError, refused)
    }

    /** Milliseconds; accepts ms, seconds, or an ISO-8601 string. */
    fun parseTime(e: JsonElement?): Long? {
        val p = e as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        p.longOrNull?.let { return if (it < 100_000_000_000L) it * 1000 else it }
        p.doubleOrNull?.let { return if (it < 100_000_000_000.0) (it * 1000).toLong() else it.toLong() }
        val s = p.contentOrNullSafe() ?: return null
        return runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(s.replace(' ', 'T') + if (s.endsWith("Z")) "" else "Z").toEpochMilli() }.getOrNull()
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNullSafe()?.takeIf { it.isNotBlank() }

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let { if (it is JsonNull) null else it.booleanOrNull }

internal fun JsonObject.time(key: String): Long? = CbJson.parseTime(this[key])

/** A `person` (`{"user_id","display_name"}`) or a plain user-id string. */
internal fun JsonObject.personId(key: String): String? = (this[key] as? JsonObject)?.str("user_id") ?: str(key)

internal fun JsonObject.personName(key: String): String? = (this[key] as? JsonObject)?.str("display_name")

private fun JsonPrimitive.contentOrNullSafe(): String? = if (this is JsonNull) null else content
