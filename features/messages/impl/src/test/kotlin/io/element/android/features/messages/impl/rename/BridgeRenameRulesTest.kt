/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.rename

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.rename.BridgeRenameRules.PowerLevels
import org.junit.Test

/** Power levels copied from real rooms on chagai.website (2026-12-14). Same cases as Cinny's test-room-rename.mjs. */
class BridgeRenameRulesTest {
    private val me = "@me:chagai.website"
    private val wa = "@whatsappbot:chagai.website"
    private val fb = "@messengerbot:chagai.website"
    private val teams = "@msteamsbot:chagai.website"

    private val waOldDm = PowerLevels.parse(
        """{"users":{"$wa":9001},"users_default":0,"events":{"m.room.encryption":100},"events_default":0,"state_default":50}"""
    )
    private val waNewDm = PowerLevels.parse("""{"users":{"$wa":9001},"events":{"m.room.name":0},"state_default":50}""")
    private val fbDm = PowerLevels.parse(
        """{"users":{"@messenger_1:chagai.website":50,"$fb":100},"events":{"m.room.name":50,"m.room.power_levels":100},"state_default":50}"""
    )

    @Test
    fun `he can rename when his level is enough`() {
        assertThat(BridgeRenameRules.canSetName(waNewDm, me)).isTrue()
        assertThat(BridgeRenameRules.canSetName(waOldDm, me)).isFalse()
        assertThat(BridgeRenameRules.canSetName(waOldDm, me, setOf(me))).isTrue()
        assertThat(BridgeRenameRules.canSetName(PowerLevels.parse(null), me)).isTrue()
    }

    @Test
    fun `finds the WhatsApp bot and asks for 100`() {
        val bot = BridgeRenameRules.findBridgeBot(listOf(me, wa, "@whatsapp_4177:chagai.website"), me, waOldDm)!!
        assertThat(bot.prefix).isEqualTo("!wa")
        assertThat(BridgeRenameRules.targetLevel(bot.botLevel, BridgeRenameRules.nameLevel(waOldDm))).isEqualTo(100)
    }

    @Test
    fun `Meta bot at exactly 100 - ask for 99`() {
        val bot = BridgeRenameRules.findBridgeBot(listOf(me, fb), me, fbDm)!!
        assertThat(bot.prefix).isEqualTo("!fb")
        assertThat(BridgeRenameRules.targetLevel(bot.botLevel, 50)).isEqualTo(99)
    }

    @Test
    fun `room v12 creator bot counts`() {
        val create = """{"sender":"$teams","content":{"room_version":"12"}}"""
        val creators = BridgeRenameRules.creators(create)
        assertThat(creators).containsExactly(teams)
        val bot = BridgeRenameRules.findBridgeBot(listOf(me, teams), me, PowerLevels.parse("""{"users":{},"state_default":50}"""), creators)!!
        assertThat(bot.prefix).isEqualTo("!msteams")
        assertThat(BridgeRenameRules.targetLevel(bot.botLevel, 50)).isEqualTo(100)
        assertThat(BridgeRenameRules.creators("""{"sender":"$teams","content":{"room_version":"10"}}""")).isEmpty()
    }

    @Test
    fun `no bot, foreign bot, powerless bot`() {
        assertThat(BridgeRenameRules.findBridgeBot(listOf(me, "@anna:chagai.website"), me, waOldDm)).isNull()
        assertThat(BridgeRenameRules.findBridgeBot(listOf(me, "@whatsappbot:other.org"), me, PowerLevels.parse("""{"users":{"@whatsappbot:other.org":100}}"""))).isNull()
        assertThat(BridgeRenameRules.findBridgeBot(listOf(me, wa), me, PowerLevels.parse("""{"users":{},"state_default":50}"""))).isNull()
        assertThat(BridgeRenameRules.hasBridgeBot(listOf(me, wa), me)).isTrue()
    }

    @Test
    fun `command text`() {
        assertThat(BridgeRenameRules.setPlCommand("!wa", "!room:chagai.website", me, 100, true))
            .isEqualTo("!wa doin !room:chagai.website set-pl @me:chagai.website 100")
        assertThat(BridgeRenameRules.setPlCommand("!tg", "!room:chagai.website", me, 100, false))
            .isEqualTo("!tg set-pl @me:chagai.website 100")
    }

    @Test
    fun `bot chat = m direct room with exactly him and the bot`() {
        val joined = mapOf("!a" to listOf(me, wa, "@x:y"), "!b" to listOf(me, wa), "!c" to listOf(me))
        assertThat(BridgeRenameRules.pickManagementRoom(listOf("!c", "!a", "!b"), wa, me) { joined[it] }).isEqualTo("!b")
        assertThat(BridgeRenameRules.pickManagementRoom(null, wa, me) { joined[it] }).isNull()
    }
}
