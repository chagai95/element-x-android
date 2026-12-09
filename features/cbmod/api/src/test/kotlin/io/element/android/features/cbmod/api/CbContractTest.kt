/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import io.element.android.features.cbmod.api.model.CbAlert
import io.element.android.features.cbmod.api.model.CbGroupResult.Outcome.FAILED
import io.element.android.features.cbmod.api.model.CbGroupResult.Outcome.NOT_MEMBER
import io.element.android.features.cbmod.api.model.CbGroupResult.Outcome.REMOVED
import io.element.android.features.cbmod.api.model.CbJson
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

/** The examples of the final shared contract (matrix-os/docs/cbmod-contract.md, v1 2026-12-09), verbatim. */
class CbContractTest {
    @Test
    fun `base url and setting type`() {
        assertThat(CbMod.API_BASE).isEqualTo("https://mx.chagai.website/cbmod")
        assertThat(CbMod.SETTINGS_TYPE).isEqualTo("website.chagai.cbmod.settings")
    }

    @Test
    fun `groups example`() {
        val g = CbJson.parseGroups(
            """{"groups":[{"room_id":"!AAAAexamplemain:chagai.website","name":"Connect Bern - main group","network":"whatsapp","networks":["whatsapp","telegram"],"spam_filter":true,"bridged":true},
               {"room_id":"!BBBBexampleold:chagai.website","name":"Connect Bern (old copy)","network":"whatsapp","networks":[],"spam_filter":true,"bridged":false}],
               "alert_room_id":"!CCCCexamplealerts:chagai.website"}"""
        )
        assertThat(g.groups.map { it.roomId }).containsExactly("!AAAAexamplemain:chagai.website", "!BBBBexampleold:chagai.website").inOrder()
        assertThat(g.alertRoomId).isEqualTo("!CCCCexamplealerts:chagai.website")
        assertThat(CbModRules.mayBeAlertRoom("!CCCCexamplealerts:chagai.website", null, g.alertRoomId)).isTrue()
    }

    @Test
    fun `member example - people are objects, bridge-sync means unknown adder`() {
        val info = CbJson.parseMember(
            """{"user_id":"@whatsapp_lid-111111111111111:chagai.website","display_name":"Spam Example (WA)","network":"whatsapp","network_id":"+41790000000",
               "protected":false,"protected_reason":null,
               "groups":[{"room_id":"!AAAAexamplemain:chagai.website","name":"Connect Bern - main group","membership":"join","joined_at":1765000000000,
                          "added_by":null,"added_how":"bridge-sync","admin":false,"power_level":0,"admin_since":null,"made_admin_by":null},
                         {"room_id":"!DDDDexamplesib:chagai.website","name":"Staying in Bern - big group","membership":"join","joined_at":1750000000000,
                          "added_by":{"user_id":"@whatsapp_lid-222222222222222:chagai.website","display_name":"Admin Example (WA)"},"added_how":"invite",
                          "admin":true,"power_level":50,"admin_since":1751000000000,"made_admin_by":{"user_id":"@me:chagai.website","display_name":"Chagai"}}],
               "history":[{"ts":1750000000000,"room_id":"!DDDDexamplesib:chagai.website","group_name":"Staying in Bern - big group","kind":"added",
                           "by":{"user_id":"@whatsapp_lid-222222222222222:chagai.website","display_name":"Admin Example (WA)"},"via":"whatsapp","detail":null},
                          {"ts":1751000000000,"room_id":"!DDDDexamplesib:chagai.website","group_name":"Staying in Bern - big group","kind":"made_admin",
                           "by":{"user_id":"@me:chagai.website","display_name":"Chagai"},"via":"whatsapp","detail":"power level 0 -> 50"}]}""",
            "@x:s",
        )
        val utc = ZoneOffset.UTC
        val en = Locale.ENGLISH
        val main = info.inRoom("!AAAAexamplemain:chagai.website")!!
        assertThat(CbTexts.addedBy(main, utc, en)).isEqualTo("Added by: unknown · 6 Dec 2025 (via the bridge — WhatsApp / Telegram does not say who)")
        assertThat(CbTexts.madeAdminBy(main, utc, en)).isNull()
        val sib = info.inRoom("!DDDDexamplesib:chagai.website")!!
        assertThat(sib.addedBy).isEqualTo("@whatsapp_lid-222222222222222:chagai.website")
        assertThat(CbTexts.addedBy(sib, utc, en)).isEqualTo("Added by Admin Example (WA) · 15 Jun 2025 (added)")
        assertThat(CbTexts.madeAdminBy(sib, utc, en)).isEqualTo("Made admin by Chagai · 27 Jun 2025")
        assertThat(info.history.map { it.text }).containsExactly(
            "Added by Admin Example (WA) in Staying in Bern - big group",
            "Made admin by Chagai in Staying in Bern - big group (power level 0 -> 50)",
        ).inOrder()
        assertThat(info.isProtected).isFalse()
    }

    @Test
    fun `member - protected`() {
        val info = CbJson.parseMember("""{"user_id":"@a:s","protected":true,"protected_reason":"has admin rights in Matrix (G)","groups":[],"history":[]}""", "@a:s")
        assertThat(info.isProtected).isTrue()
        assertThat(info.protectedReason).isEqualTo("has admin rights in Matrix (G)")
    }

    @Test
    fun `remove example`() {
        val r = CbJson.parseRemove(
            """{"user_id":"@whatsapp_lid-111111111111111:chagai.website","results":[
                 {"room_id":"!AAAAexamplemain:chagai.website","name":"Connect Bern - main group","removed":true,"status":"removed","error":null,"acted_as":"@me:chagai.website","network_status":"ok"},
                 {"room_id":"!EEEEexamplehousing:chagai.website","name":"Connect Bern – Housing","removed":false,"status":"not_member","error":null,"acted_as":null,"network_status":"n/a"},
                 {"room_id":"!FFFFexamplegirls:chagai.website","name":"Connect Bern Girls Hangouts","removed":false,"status":"failed","error":"not admin in this group","acted_as":null,"network_status":"n/a"}],
               "redacted":true,"redaction_error":null,"audit_id":17,"dry_run":false}"""
        )
        assertThat(r.groups.map { it.outcome }).containsExactly(REMOVED, NOT_MEMBER, FAILED).inOrder()
        assertThat(CbTexts.result(r, "Spam Example (WA)"))
            .isEqualTo("Removed Spam Example (WA) from 1 of 2 groups, message deleted. Failed: Connect Bern Girls Hangouts (not admin in this group)")
    }

    @Test
    fun `remove - bridge refused and message not deleted`() {
        val r = CbJson.parseRemove(
            """{"results":[{"room_id":"!a","name":"A","removed":false,"status":"failed","error":"WhatsApp refused: x (removed in Matrix only)","network_status":"failed"}],
               "redacted":false,"redaction_error":"matrix error: M_FORBIDDEN"}"""
        )
        assertThat(CbTexts.result(r)).isEqualTo("Removed from 0 of 1 groups, message NOT deleted (matrix error: M_FORBIDDEN). Failed: A (WhatsApp refused: x (removed in Matrix only))")
    }

    @Test
    fun `409 protected reads as a refusal`() {
        val text = CbJson.refusal(CbJson.obj("""{"error":"protected","reason":"has admin rights in Matrix (Staying in Bern - big group)","force_allowed":true}"""))
        assertThat(text).isEqualTo("protected — has admin rights in Matrix (Staying in Bern - big group)")
    }

    @Test
    fun `alert example`() {
        val a = CbAlert.fromEventJson(
            """{"content":{"msgtype":"m.text","body":"Possible spam in Connect Bern - main group from Spam Example (WA) (+41 79 000 00 00): https://t.me/+example …",
               "website.chagai.cbmod.alert":{"room_id":"!AAAAexamplemain:chagai.website","event_id":"${'$'}examplespamevent",
                 "sender":"@whatsapp_lid-111111111111111:chagai.website","sender_name":"Spam Example (WA)","group_name":"Connect Bern - main group",
                 "score":97,"reason":"telegram_invite_link","level":"spam","deleted":false}}}"""
        )!!
        assertThat(a.eventId).isEqualTo("\$examplespamevent")
        assertThat(a.sender).isEqualTo("@whatsapp_lid-111111111111111:chagai.website")
        assertThat(CbTexts.alertDetail(a.score, a.reason)).isEqualTo("telegram invite link · score 97%")
    }
}
