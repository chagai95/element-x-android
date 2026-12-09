/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import io.element.android.features.cbmod.api.model.CbGroup
import io.element.android.features.cbmod.api.model.CbJson
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

/** The member summary of contract § 2a (v1.1): first joined, current membership, removed before, admin, per-group history. */
class CbMemberSummaryTest {
    private val utc = ZoneOffset.UTC
    private val en = Locale.ENGLISH

    // 1725449652931 = 4 Sep 2024, 1725788662017 = 8 Sep 2024, 1725803340299 = 8 Sep 2024, 1751000000000 = 27 Jun 2025
    private val cameBack = CbJson.parseMember(
        """{"user_id":"@x:s","display_name":"X","groups":[
             {"room_id":"!sib","name":"Staying in Bern - big group","membership":"join",
              "added_at":1725803340299,"joined_at":1725803340467,"added_how":"invite",
              "added_by":{"user_id":"@me:chagai.website","display_name":"Chagai"},"join_method_guess":null,
              "admin":true,"admin_since":1751000000000,"made_admin_by":{"user_id":"@me:chagai.website","display_name":"Chagai"},
              "made_admin_via":"whatsapp",
              "admin_history":[{"ts":1751000000000,"kind":"made_admin","by":{"user_id":"@me:chagai.website","display_name":"Chagai"},"via":"whatsapp","detail":"power level 0 -> 50"}],
              "came_back":true,"times_removed":1,"times_left":0,
              "previous_memberships":[{"started_at":1725449652931,"added_at":1725449652931,"joined_at":1725449653100,
                 "added_how":"bridge-sync","added_by":null,"join_method_guess":null,
                 "ended_at":1725788662017,"ended_how":"removed","ended_by":{"user_id":"@me:chagai.website","display_name":"Chagai"},
                 "ended_detail":null,"returning":false}]}],
           "past_groups":[],
           "history":[
             {"ts":1725449652931,"room_id":"!sib","group_name":"Staying in Bern - big group","kind":"joined","by":null,"via":"bridge-sync","detail":null,"returning":false},
             {"ts":1725788662017,"room_id":"!sib","group_name":"Staying in Bern - big group","kind":"removed","by":{"user_id":"@me:chagai.website","display_name":"Chagai"},"via":"whatsapp","detail":null,"returning":false},
             {"ts":1725803340299,"room_id":"!sib","group_name":"Staying in Bern - big group","kind":"added","by":{"user_id":"@me:chagai.website","display_name":"Chagai"},"via":"whatsapp","detail":null,"returning":true},
             {"ts":1751000000000,"room_id":"!sib","group_name":"Staying in Bern - big group","kind":"made_admin","by":{"user_id":"@me:chagai.website","display_name":"Chagai"},"via":"whatsapp","detail":"power level 0 -> 50","returning":false}]}""",
        "@x:s",
    )

    @Test
    fun `came back after a removal, made admin`() {
        val lines = CbTexts.memberSummary(cameBack, "!sib", CbGroup("!sib", "SIB", "whatsapp", listOf("whatsapp")), utc, en)
        assertThat(lines).containsExactly(
            "First joined 4 Sep 2024 (Staying in Bern - big group)",
            "Current membership since 8 Sep 2024, added by Chagai (came back)",
            "Removed before: yes (8 Sep 2024, by Chagai, Staying in Bern - big group)",
            "Admin: made admin by Chagai on 27 Jun 2025",
        ).inOrder()
    }

    @Test
    fun `per-group history says how we know`() {
        val h = CbTexts.historyByGroup(cameBack, utc, en)
        assertThat(h).hasSize(1)
        assertThat(h[0].first).isEqualTo("Staying in Bern - big group")
        assertThat(h[0].second).containsExactly(
            "4 Sep 2024 · Joined · synced by the bridge, adder unknown",
            "8 Sep 2024 · Removed by Chagai · WhatsApp told us who",
            "8 Sep 2024 · Added (came back) by Chagai · WhatsApp told us who",
            "27 Jun 2025 · Made admin by Chagai (power level 0 -> 50) · WhatsApp told us who",
        ).inOrder()
    }

    @Test
    fun `unknown adder, never removed, never admin, self-join hint`() {
        val info = CbJson.parseMember(
            """{"groups":[{"room_id":"!g","name":"G","added_at":1725449652931,"added_how":"invite","added_by":null,
                 "join_method_guess":"self-join-likely","admin":false,"previous_memberships":[],"admin_history":[]}],
               "history":[{"ts":1725449652931,"room_id":"!g","kind":"added","by":null,"via":"whatsapp"},
                          {"ts":1725449652999,"room_id":"!g","kind":"joined","by":null,"via":null}]}""",
            "@x:s",
        )
        assertThat(CbTexts.memberSummary(info, "!g", CbGroup("!g", "G", "whatsapp", listOf("whatsapp")), utc, en)).containsExactly(
            "First joined 4 Sep 2024 (G)",
            "Current membership since 4 Sep 2024, adder unknown — probably joined by themselves (invite link / community)",
            "Removed before: no",
            "Admin: never",
        ).inOrder()
        assertThat(CbTexts.historyByGroup(info, utc, en)[0].second)
            .containsExactly("4 Sep 2024 · Added · WhatsApp did not say who", "4 Sep 2024 · Joined · public group, never recorded").inOrder()
    }

    @Test
    fun `admin not visible in a group whose power levels the Telegram bridge owns`() {
        val info = CbJson.parseMember("""{"groups":[{"room_id":"!main","name":"CB main","joined_at":1725449652931,"added_how":"bridge-sync","admin":false}]}""", "@x:s")
        val main = CbGroup("!main", "Connect Bern - main group", "whatsapp", listOf("whatsapp", "telegram"))
        val lines = CbTexts.memberSummary(info, "!main", main, utc, en)
        assertThat(lines[1]).isEqualTo("Current membership since 4 Sep 2024, adder unknown")
        assertThat(lines[3]).isEqualTo("Admin: not visible in this group (WhatsApp admins are not shown here)")
    }

    @Test
    fun `first joined comes from a past group too, removal from a past group counts`() {
        val info = CbJson.parseMember(
            """{"groups":[{"room_id":"!g","name":"G","joined_at":1751000000000,"admin":false}],
               "past_groups":[{"room_id":"!old","name":"Old","membership":"ban","previous_memberships":[
                  {"started_at":1725449652931,"ended_at":1725788662017,"ended_how":"banned (actor unknown, bridge sync)","ended_by":null}]}]}""",
            "@x:s",
        )
        val lines = CbTexts.memberSummary(info, "!g", null, utc, en)
        assertThat(lines[0]).isEqualTo("First joined 4 Sep 2024 (Old)")
        assertThat(lines[2]).isEqualTo("Removed before: yes (8 Sep 2024, by unknown, Old)")
        assertThat(info.pastGroups.single().roomId).isEqualTo("!old")
    }

    @Test
    fun `demoted admin, and nothing known at all`() {
        val info = CbJson.parseMember(
            """{"groups":[{"room_id":"!g","admin":false,"admin_history":[
                 {"ts":1725449652931,"kind":"made_admin","by":null},{"ts":1725788662017,"kind":"admin_removed","by":null}]}]}""",
            "@x:s",
        )
        val lines = CbTexts.memberSummary(info, "!g", null, utc, en)
        assertThat(lines).containsExactly(
            "First joined: unknown",
            "Current membership since unknown, adder unknown",
            "Removed before: no",
            "Admin: not now (was admin until 8 Sep 2024)",
        ).inOrder()
    }

    @Test
    fun `groups keep their networks`() {
        val g = CbJson.parseGroups("""{"groups":[{"room_id":"!m","name":"M","network":"whatsapp","networks":["whatsapp","telegram"]}]}""")
        assertThat(g.groups.single().networks).containsExactly("whatsapp", "telegram").inOrder()
    }
}
