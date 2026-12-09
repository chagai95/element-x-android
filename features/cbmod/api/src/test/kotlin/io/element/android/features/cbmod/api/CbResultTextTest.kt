/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import io.element.android.features.cbmod.api.model.CbGroupResult
import io.element.android.features.cbmod.api.model.CbGroupResult.Outcome.FAILED
import io.element.android.features.cbmod.api.model.CbGroupResult.Outcome.NOT_MEMBER
import io.element.android.features.cbmod.api.model.CbGroupResult.Outcome.REMOVED
import io.element.android.features.cbmod.api.model.CbJson
import io.element.android.features.cbmod.api.model.CbMembership
import io.element.android.features.cbmod.api.model.CbRemoveResult
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

/** What the notification, the snackbar and the member sheet say. */
class CbResultTextTest {
    private fun g(n: Int, o: CbGroupResult.Outcome, err: String? = null) = CbGroupResult("!g$n", "Group $n", o, err)

    @Test
    fun `4 of 5 with the message deleted names the failure`() {
        val r = CbRemoveResult(listOf(g(1, REMOVED), g(2, REMOVED), g(3, REMOVED), g(4, REMOVED), g(5, FAILED, "bot is not admin"), g(6, NOT_MEMBER)), true, null, null)
        assertThat(CbTexts.result(r)).isEqualTo("Removed from 4 of 5 groups, message deleted. Failed: Group 5 (bot is not admin)")
        assertThat(CbTexts.isFullSuccess(r)).isFalse()
    }

    @Test
    fun `all groups, message deleted`() {
        val r = CbRemoveResult(listOf(g(1, REMOVED), g(2, REMOVED), g(3, NOT_MEMBER)), true, null, null)
        assertThat(CbTexts.result(r, "Spammer")).isEqualTo("Removed Spammer from all 2 groups, message deleted")
        assertThat(CbTexts.isFullSuccess(r)).isTrue()
    }

    @Test
    fun `no message to delete says nothing about it`() {
        val r = CbRemoveResult(listOf(g(1, REMOVED)), null, null, null)
        assertThat(CbTexts.result(r)).isEqualTo("Removed from the only group")
    }

    @Test
    fun `message not deleted is said plainly`() {
        val r = CbRemoveResult(listOf(g(1, REMOVED), g(2, REMOVED)), false, "M_FORBIDDEN", null)
        assertThat(CbTexts.result(r)).isEqualTo("Removed from all 2 groups, message NOT deleted (M_FORBIDDEN)")
        assertThat(CbTexts.isFullSuccess(r)).isFalse()
    }

    @Test
    fun `not in any group`() {
        val r = CbRemoveResult(listOf(g(1, NOT_MEMBER)), null, null, null)
        assertThat(CbTexts.result(r, "Spammer")).isEqualTo("Spammer was not in any Connect Bern group")
        assertThat(CbTexts.result(r)).isEqualTo("Not in any Connect Bern group")
    }

    @Test
    fun `a refusal wins`() {
        val r = CbRemoveResult(emptyList(), null, null, "this is one of your own accounts")
        assertThat(CbTexts.result(r)).isEqualTo("Not removed: this is one of your own accounts")
        assertThat(CbTexts.isFullSuccess(r)).isFalse()
    }

    @Test
    fun `the server's remove answer is parsed leniently`() {
        val r = CbJson.parseRemove(
            """{"ok":true,"results":[
                 {"room_id":"!a","name":"A","status":"removed"},
                 {"room_id":"!b","name":"B","ok":false,"error":"no power"},
                 {"room_id":"!c","status":"not_member"},
                 {"room_id":"!d","ok":true}],
               "redacted":true}"""
        )
        assertThat(r.groups.map { it.outcome }).containsExactly(REMOVED, FAILED, NOT_MEMBER, REMOVED).inOrder()
        assertThat(r.groups[1].error).isEqualTo("no power")
        assertThat(r.redacted).isTrue()
        assertThat(r.refused).isNull()
        assertThat(CbTexts.result(r)).isEqualTo("Removed from 2 of 3 groups, message deleted. Failed: B (no power)")
    }

    @Test
    fun `a refused answer`() {
        val r = CbJson.parseRemove("""{"ok":false,"error":"refusing: admin of a group (use force)"}""")
        assertThat(r.refused).isEqualTo("refusing: admin of a group (use force)")
    }

    private val utc = ZoneOffset.UTC
    private val en = Locale.ENGLISH

    @Test
    fun `added by and made admin by`() {
        val m = CbMembership("!g", "G", "join", 1_764_720_000_000, "@anna:s", "Anna", "invite", true, 1_764_806_400_000, "@ben:s", "Ben")
        assertThat(CbTexts.addedBy(m, utc, en)).isEqualTo("Added by Anna · 3 Dec 2025 (added)")
        assertThat(CbTexts.madeAdminBy(m, utc, en)).isEqualTo("Made admin by Ben · 4 Dec 2025")
    }

    @Test
    fun `unknown is said honestly`() {
        val m = CbMembership("!g", null, null, null, null, null, null, false, null, null, null)
        assertThat(CbTexts.addedBy(m, utc, en)).isEqualTo("Added by: unknown")
        assertThat(CbTexts.madeAdminBy(m, utc, en)).isNull()
        val admin = m.copy(isAdmin = true, joinedAt = 1_764_720_000_000, addedHow = "join")
        assertThat(CbTexts.addedBy(admin, utc, en)).isEqualTo("Added by: unknown · 3 Dec 2025 (joined by themselves)")
        assertThat(CbTexts.madeAdminBy(admin, utc, en)).isEqualTo("Made admin by: unknown")
        val idOnly = m.copy(addedBy = "@x:s")
        assertThat(CbTexts.addedBy(idOnly, utc, en)).isEqualTo("Added by @x:s · unknown")
    }

    @Test
    fun `the member answer is parsed - times in ms, seconds or ISO`() {
        val info = CbJson.parseMember(
            """{"user_id":"@u:s","display_name":"U","groups":[
                 {"room_id":"!a","name":"A","joined_at":1764720000000,"added_by":"@anna:s","added_by_name":"Anna","added_how":"invite","admin":false},
                 {"room_id":"!b","joined_at":1764720000,"added_by":null,"admin":true,"admin_since":"2025-12-04T00:00:00Z","made_admin_by":"@ben:s"}],
               "history":[{"ts":1764720000000,"room_id":"!a","text":"invited by Anna"},{"action":"promoted","by_name":"Ben"}, 7]}""",
            "@u:s",
        )
        assertThat(info.displayName).isEqualTo("U")
        assertThat(info.groups).hasSize(2)
        assertThat(info.inRoom("!a")!!.addedByName).isEqualTo("Anna")
        assertThat(info.inRoom("!b")!!.joinedAt).isEqualTo(1_764_720_000_000)
        assertThat(info.inRoom("!b")!!.adminSince).isEqualTo(1_764_806_400_000)
        assertThat(info.inRoom("!b")!!.addedBy).isNull()
        assertThat(info.inRoom("!b")!!.isAdmin).isTrue()
        assertThat(info.history.map { it.text }).containsExactly("invited by Anna", "Promoted by Ben", "7").inOrder()
        assertThat(info.inRoom("!zzz")).isNull()
    }

    @Test
    fun `an empty or broken member answer is just unknown`() {
        assertThat(CbJson.parseMember("", "@u:s").groups).isEmpty()
        assertThat(CbJson.parseMember("{}", "@u:s").userId).isEqualTo("@u:s")
    }
}
