/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import io.element.android.features.cbmod.api.model.CbGroupResult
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
    const val REMOVE_LABEL = "Remove from all groups + delete"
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
        val failures = if (failed.isEmpty()) "" else ". Failed: " + failed.joinToString("; ") { f ->
            (f.groupName ?: f.roomId) + (f.error?.let { " ($it)" } ?: "")
        }
        return head + message + failures
    }

    /** True when everything that could be done was done (for the colour / icon of the result). */
    fun isFullSuccess(r: CbRemoveResult): Boolean =
        r.refused == null && r.groups.none { it.outcome == CbGroupResult.Outcome.FAILED } && r.redacted != false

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

    fun alertTitle(senderName: String, groupName: String?): String =
        "Possible spam by $senderName" + (groupName?.let { " in $it" } ?: "")

    fun alertDetail(score: Double?, reason: String?): String? =
        listOfNotNull(reason?.takeIf { it.isNotBlank() }?.replace('_', ' '), score?.let { "score ${scorePercent(it)}%" })
            .joinToString(" · ")
            .ifBlank { null }
}
