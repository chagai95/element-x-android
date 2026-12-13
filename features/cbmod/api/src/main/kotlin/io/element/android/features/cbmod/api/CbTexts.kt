/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import io.element.android.features.cbmod.api.model.CbGroup
import io.element.android.features.cbmod.api.model.CbGroupResult
import io.element.android.features.cbmod.api.model.CbHistoryEntry
import io.element.android.features.cbmod.api.model.CbMemberInfo
import io.element.android.features.cbmod.api.model.CbMembership
import io.element.android.features.cbmod.api.model.CbRemoveResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Fork (Matrix Chat): every sentence the Connect Bern moderation UI shows, in one place and with no
 * Android, so the wording is unit-tested. Plain English, like the rest of his fork's own screens.
 */
object CbTexts {
    const val REMOVE_LABEL = "Delete from all CB groups + remove user"
    const val REMOVE_MEMBER_LABEL = "Remove from all CB groups"
    const val UNDO = "Undo"
    const val UNKNOWN = "unknown"

    fun countdown(name: String, secondsLeft: Int): String = "Removing $name in ${secondsLeft.coerceAtLeast(0)} s"

    fun working(name: String): String = "Removing $name from all Connect Bern groups…"

    fun undone(name: String): String = "Cancelled — $name was not removed"

    fun failed(name: String, why: String?): String = "Could not remove $name" + (why?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")

    /**
     * "Removed from 4 of 5 groups, message deleted" — the count is over the groups the person was
     * in; groups where they were not a member are not failures. Failures are named with their reason.
     */
    fun result(r: CbRemoveResult, name: String? = null): String {
        r.refused?.let { return "Not removed: $it" }
        val removed = r.groups.count { it.outcome == CbGroupResult.Outcome.REMOVED }
        val failed = r.groups.filter { it.outcome == CbGroupResult.Outcome.FAILED }
        val inGroups = removed + failed.size
        val who = name?.let { "$it " }.orEmpty()
        val head = when {
            inGroups == 0 -> if (name == null) "Not in any Connect Bern group" else "$name was not in any Connect Bern group"
            failed.isEmpty() -> "Removed ${who}from ${if (inGroups == 1) "the only group" else "all $inGroups groups"}"
            else -> "Removed ${who}from $removed of $inGroups groups"
        }
        val message = when (r.redacted) {
            true -> ", message deleted"
            false -> ", message NOT deleted" + (r.redactError?.let { " ($it)" } ?: "")
            null -> ""
        }
        val n = r.matchingDeleted.size
        val copies = if (n == 0) "" else ", same message deleted in $n other group" + if (n == 1) "" else "s"
        val failures = if (failed.isEmpty()) "" else ". Failed: " + failed.joinToString("; ") { f ->
            (f.groupName ?: f.roomId) + (f.error?.let { " ($it)" } ?: "")
        }
        val copyFailures = if (r.matchingFailed.isEmpty()) "" else ". Copy NOT deleted in: " + r.matchingFailed.joinToString("; ")
        return head + message + copies + failures + copyFailures
    }

    /** True when everything that could be done was done (for the colour / icon of the result). */
    fun isFullSuccess(r: CbRemoveResult): Boolean =
        r.refused == null && r.groups.none { it.outcome == CbGroupResult.Outcome.FAILED } && r.redacted != false &&
            r.matchingFailed.isEmpty()

    fun date(ms: Long?, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        ms?.let { DateTimeFormatter.ofPattern("d MMM yyyy", locale).withZone(zone).format(Instant.ofEpochMilli(it)) } ?: UNKNOWN

    /** "Added by Anna · 3 Dec 2026 (invited)", "Added by: unknown". */
    fun addedBy(m: CbMembership, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val by = m.addedByName ?: m.addedBy
        val how = how(m.addedHow)
        return when {
            by == null && m.joinedAt == null && how == null -> "Added by: $UNKNOWN"
            by == null -> "Added by: $UNKNOWN · ${date(m.joinedAt, zone, locale)}" + (how?.let { " ($it)" } ?: "")
            else -> "Added by $by · ${date(m.joinedAt, zone, locale)}" + (how?.let { " ($it)" } ?: "")
        }
    }

    /** Null when not an admin. "Made admin by Ben · 4 Dec 2026", "Made admin by: unknown". */
    fun madeAdminBy(m: CbMembership, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String? {
        if (!m.isAdmin) return null
        val by = m.madeAdminByName ?: m.madeAdminBy
        return if (by == null) "Made admin by: $UNKNOWN" + (m.adminSince?.let { " · ${date(it, zone, locale)}" } ?: "")
        else "Made admin by $by · ${date(m.adminSince, zone, locale)}"
    }

    fun how(addedHow: String?): String? = when (addedHow?.lowercase()) {
        null, "", "unknown" -> null
        "invite", "invited", "added" -> "added"
        "join", "joined", "self", "self_join" -> "joined by themselves"
        "bridge-sync", "bridge_sync" -> "via the bridge — WhatsApp / Telegram does not say who"
        "link", "invite_link", "via_link" -> "joined with the invite link"
        "request", "join_request", "approved" -> "join request approved"
        else -> addedHow
    }

    fun scorePercent(score: Double): Int = Math.round(score).toInt().coerceIn(0, 100)

    // ---- v1.1 member summary (contract § 2a) ----

    /**
     * The plain summary lines of a member in [roomId]:
     * "First joined <date> (<group>)", "Current membership since <date>, added by <name> / adder unknown",
     * "Removed before: no / yes (<date>, by <name>)", "Admin: never / made admin by <name> on <date> /
     * not visible in this group".
     */
    fun memberSummary(
        info: CbMemberInfo,
        roomId: String?,
        group: CbGroup?,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): List<String> {
        val all = info.groups + info.pastGroups
        val lines = mutableListOf<String>()
        // First joined: the earliest start of any membership, current or past.
        val starts = all.flatMap { m -> listOf(m.groupName to m.since) + m.previous.map { m.groupName to it.startedAt } }
            .filter { it.second != null }
        starts.minByOrNull { it.second!! }?.let { (g, t) ->
            lines += "First joined ${date(t, zone, locale)}" + (g?.let { " ($it)" } ?: "")
        } ?: run { lines += "First joined: $UNKNOWN" }

        val m = info.inRoom(roomId)
        if (m != null) {
            val by = m.addedByName ?: m.addedBy
            val who = when {
                by != null -> "added by $by"
                m.joinMethodGuess == "self-join-likely" -> "adder unknown — probably joined by themselves (invite link / community)"
                m.joinMethodGuess == "link-or-room-directory" -> "joined by themselves (link or room directory)"
                m.addedHow == "join" -> "joined by themselves"
                else -> "adder unknown"
            }
            lines += "Current membership since ${date(m.since, zone, locale)}, $who" + if (m.cameBack) " (came back)" else ""
        } else {
            lines += "Not in this group now"
        }

        // Removed before: the latest earlier membership that ended by removal / ban, in any group.
        val removals = all.flatMap { g -> g.previous.filter { isRemoval(it.endedHow) }.map { g to it } }
        val last = removals.maxByOrNull { it.second.endedAt ?: 0L }
        lines += if (last == null) {
            "Removed before: no"
        } else {
            val (g, p) = last
            val by = p.endedBy ?: "unknown"
            "Removed before: yes (${date(p.endedAt, zone, locale)}, by $by" + (g.groupName?.let { ", $it" } ?: "") + ")" +
                if (removals.size > 1) " · ${removals.size} times in all" else ""
        }
        lines += adminLine(m, group, zone, locale)
        return lines
    }

    fun isRemoval(endedHow: String?): Boolean = endedHow != null && (endedHow.startsWith("removed") || endedHow.startsWith("banned"))

    /**
     * "Admin: never", "Admin: made admin by <name> on <date>", "Admin: was admin until <date>", or "not visible
     * in this group" — a group bridged to Telegram AND WhatsApp has its power levels owned by the
     * Telegram bridge, so WhatsApp admins do not show there (contract § 2).
     */
    fun adminLine(m: CbMembership?, group: CbGroup?, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        if (m != null && m.isAdmin) {
            val by = m.madeAdminByName ?: m.madeAdminBy
            return if (by == null) "Admin: yes, made admin by $UNKNOWN" + (m.adminSince?.let { " on ${date(it, zone, locale)}" } ?: "")
            else "Admin: made admin by $by on ${date(m.adminSince, zone, locale)}"
        }
        val lastDemotion = m?.adminHistory?.lastOrNull { it.kind == "admin_removed" }
        if (lastDemotion != null) return "Admin: not now (was admin until ${date(lastDemotion.ts, zone, locale)})"
        val telegramOwned = group != null && "telegram" in group.networks && "whatsapp" in group.networks
        return if (telegramOwned) "Admin: not visible in this group (WhatsApp admins are not shown here)" else "Admin: never"
    }

    /** One line of the per-group history: "3 Dec 2025 · Added by Anna · WhatsApp told us who". */
    fun historyLine(h: CbHistoryEntry, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val what = when (h.kind) {
            "added" -> "Added"
            "joined" -> "Joined"
            "left" -> "Left"
            "removed" -> if (h.detail?.startsWith("banned") == true) "Banned" else "Removed"
            "made_admin" -> "Made admin"
            "admin_removed" -> "Admin rights removed"
            null -> h.text
            else -> h.kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
        } + if (h.returning) " (came back)" else ""
        val who = h.by?.let { " by $it" }.orEmpty()
        val how = howWeKnow(h)?.let { " · $it" }.orEmpty()
        val detail = h.detail?.takeIf { h.kind != "removed" || !it.startsWith("banned") }?.let { " ($it)" }.orEmpty()
        return date(h.ts, zone, locale) + " · " + what + who + detail + how
    }

    /** Where the actor of a history entry comes from, said plainly. */
    fun howWeKnow(h: CbHistoryEntry): String? = when {
        h.via == "bridge-sync" -> "synced by the bridge, adder unknown"
        h.by != null && h.via == "whatsapp" -> "WhatsApp told us who"
        h.by != null && h.via == "telegram" -> "Telegram told us who"
        h.by != null && h.via == "matrix" -> "Matrix event"
        h.by != null -> null
        h.via == "whatsapp" -> "WhatsApp did not say who"
        h.via == "telegram" -> "Telegram did not say who"
        h.kind in setOf("added", "joined") -> "public group, never recorded"
        else -> "actor not recorded"
    }

    /** The history grouped per group (name → lines), newest group activity first. */
    fun historyByGroup(info: CbMemberInfo, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): List<Pair<String, List<String>>> {
        val names = (info.groups + info.pastGroups).associate { it.roomId to it.groupName }
        return info.history
            .groupBy { it.roomId }
            .map { (room, entries) ->
                val name = entries.firstNotNullOfOrNull { it.groupName } ?: names[room] ?: room ?: "Other"
                Triple(name, entries.maxOfOrNull { it.ts ?: 0L } ?: 0L, entries.sortedBy { it.ts ?: 0L }.map { historyLine(it, zone, locale) })
            }
            .sortedByDescending { it.second }
            .map { it.first to it.third }
    }

    fun alertTitle(senderName: String, groupName: String?): String =
        "Possible spam by $senderName" + (groupName?.let { " in $it" } ?: "")

    fun alertDetail(score: Double?, reason: String?): String? =
        listOfNotNull(reason?.takeIf { it.isNotBlank() }?.replace('_', ' '), score?.let { "score ${scorePercent(it)}%" })
            .joinToString(" · ")
            .ifBlank { null }
}
