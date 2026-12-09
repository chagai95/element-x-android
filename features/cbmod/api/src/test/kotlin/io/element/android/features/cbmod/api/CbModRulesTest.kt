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

/** Who sees the feature, and where. */
class CbModRulesTest {
    private val groups = listOf(CbGroup("!g1:s", "CB Events", "whatsapp"), CbGroup("!g2:s", "CB Housing", null))

    @Test
    fun `403 or 401 hides everything, a 2xx shows it, a network error changes nothing`() {
        assertThat(CbModRules.accessAfter(CbAccess.UNKNOWN, 403)).isEqualTo(CbAccess.FORBIDDEN)
        assertThat(CbModRules.accessAfter(CbAccess.ALLOWED, 401)).isEqualTo(CbAccess.FORBIDDEN)
        assertThat(CbModRules.accessAfter(CbAccess.UNKNOWN, 200)).isEqualTo(CbAccess.ALLOWED)
        assertThat(CbModRules.accessAfter(CbAccess.FORBIDDEN, 200)).isEqualTo(CbAccess.ALLOWED)
        assertThat(CbModRules.accessAfter(CbAccess.ALLOWED, null)).isEqualTo(CbAccess.ALLOWED)
        assertThat(CbModRules.accessAfter(CbAccess.ALLOWED, 502)).isEqualTo(CbAccess.ALLOWED)
        assertThat(CbModRules.accessAfter(CbAccess.UNKNOWN, 500)).isEqualTo(CbAccess.UNKNOWN)
    }

    @Test
    fun `visible only for his server's account after a yes`() {
        assertThat(CbModRules.isVisible(true, CbAccess.ALLOWED)).isTrue()
        assertThat(CbModRules.isVisible(true, CbAccess.FORBIDDEN)).isFalse()
        assertThat(CbModRules.isVisible(true, CbAccess.UNKNOWN)).isFalse()
        assertThat(CbModRules.isVisible(false, CbAccess.ALLOWED)).isFalse()
    }

    @Test
    fun `hidden on 403 - no menu entry, no member section`() {
        val visible = CbModRules.isVisible(true, CbModRules.accessAfter(CbAccess.ALLOWED, 403))
        assertThat(CbModRules.offerMessageAction(visible, "!g1:s", groups, false, true, "\$e", "@x:s", "@me:s")).isFalse()
        assertThat(CbModRules.offerMemberSection(visible, "!g1:s", groups, "@x:s", "@me:s")).isFalse()
    }

    @Test
    fun `CB group detection`() {
        assertThat(CbModRules.isCbGroup("!g1:s", groups)).isTrue()
        assertThat(CbModRules.isCbGroup("!g2:s", groups)).isTrue()
        assertThat(CbModRules.isCbGroup("!other:s", groups)).isFalse()
        assertThat(CbModRules.isCbGroup(null, groups)).isFalse()
        assertThat(CbModRules.isCbGroup("!g1:s", emptyList())).isFalse()
    }

    @Test
    fun `menu entry only on someone else's sent message in a CB group`() {
        fun offer(room: String? = "!g1:s", mine: Boolean = false, remote: Boolean = true, eventId: String? = "\$e", sender: String? = "@x:s") =
            CbModRules.offerMessageAction(true, room, groups, mine, remote, eventId, sender, "@me:s")
        assertThat(offer()).isTrue()
        assertThat(offer(room = "!dm:s")).isFalse()
        assertThat(offer(mine = true)).isFalse()
        assertThat(offer(sender = "@me:s")).isFalse()
        assertThat(offer(remote = false)).isFalse()
        assertThat(offer(eventId = null)).isFalse()
    }

    @Test
    fun `member section not on his own entry`() {
        assertThat(CbModRules.offerMemberSection(true, "!g1:s", groups, "@x:s", "@me:s")).isTrue()
        assertThat(CbModRules.offerMemberSection(true, "!g1:s", groups, "@me:s", "@me:s")).isFalse()
        assertThat(CbModRules.offerMemberSection(true, "!other:s", groups, "@x:s", "@me:s")).isFalse()
    }

    @Test
    fun `alert room - the server's id wins, else the room name`() {
        assertThat(CbModRules.mayBeAlertRoom("!a:s", "🚨 Connect Bern spam alerts", null)).isTrue()
        assertThat(CbModRules.mayBeAlertRoom("!a:s", "Some group", null)).isFalse()
        assertThat(CbModRules.mayBeAlertRoom("!a:s", null, null)).isFalse()
        assertThat(CbModRules.mayBeAlertRoom("!a:s", "anything", "!a:s")).isTrue()
        assertThat(CbModRules.mayBeAlertRoom("!b:s", "🚨 Connect Bern spam alerts", "!a:s")).isFalse()
    }

    @Test
    fun `refresh timing`() {
        val now = 10_000_000_000L
        assertThat(CbModRules.needsRefresh(CbAccess.UNKNOWN, 0, 0, now)).isTrue()
        assertThat(CbModRules.needsRefresh(CbAccess.ALLOWED, now - 60_000, 0, now)).isFalse()
        assertThat(CbModRules.needsRefresh(CbAccess.ALLOWED, now - 31 * 60_000, 0, now)).isTrue()
        assertThat(CbModRules.needsRefresh(CbAccess.FORBIDDEN, now - 31 * 60_000, 0, now)).isFalse()
        assertThat(CbModRules.needsRefresh(CbAccess.FORBIDDEN, now - 7 * 3_600_000, 0, now)).isTrue()
        assertThat(CbModRules.needsRefresh(CbAccess.UNKNOWN, 0, now - 10_000, now)).isFalse()
    }

    @Test
    fun `groups answer - a list or an object, alert room optional`() {
        val a = CbJson.parseGroups("""{"groups":[{"room_id":"!g1:s","name":"CB Events","network":"whatsapp"},{"name":"no id"}],"alert_room_id":"!al:s"}""")
        assertThat(a.groups).containsExactly(CbGroup("!g1:s", "CB Events", "whatsapp"))
        assertThat(a.alertRoomId).isEqualTo("!al:s")
        val b = CbJson.parseGroups("""[{"room_id":"!g2:s"}]""")
        assertThat(b.groups).containsExactly(CbGroup("!g2:s", "!g2:s", null))
        assertThat(b.alertRoomId).isNull()
        assertThat(CbJson.parseGroups("garbage").groups).isEmpty()
    }

    @Test
    fun `the settings switch keeps other keys, absent = ON like the server`() {
        assertThat(CbSettings.spamAlerts(null)).isTrue()
        assertThat(CbSettings.spamAlerts("{}")).isTrue()
        assertThat(CbSettings.spamAlerts("""{"spam_alerts":false}""")).isFalse()
        assertThat(CbSettings.spamAlerts("""{"spam_alerts":true}""")).isTrue()
        assertThat(CbSettings.spamAlerts("""{"spam_alerts":"yes"}""")).isTrue()
        val written = CbJson.obj(CbSettings.withSpamAlerts("""{"spam_alerts":true,"suspect_alerts":false}""", false))!!
        assertThat(written.toString()).isEqualTo("""{"spam_alerts":false,"suspect_alerts":false}""")
        assertThat(CbSettings.withSpamAlerts(null, false)).isEqualTo("""{"spam_alerts":false}""")
        assertThat(CbMod.SETTINGS_TYPE).isEqualTo("website.chagai.cbmod.settings")
    }
}
