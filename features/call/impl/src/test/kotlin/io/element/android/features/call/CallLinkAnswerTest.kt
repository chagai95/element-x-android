/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.CallLinkAnswer
import io.element.android.features.call.impl.CallLinkAnswer.Action
import io.element.android.features.call.impl.notifications.aCallNotificationData
import io.element.android.libraries.matrix.api.core.EventId
import org.junit.Test

class CallLinkAnswerTest {
    private val link = "https://meet.chagai.website/molly"

    @Test
    fun `a link set opens it, for Element Call and classic calls alike`() {
        assertThat(CallLinkAnswer.decide(link, null, isLegacy = false)).isEqualTo(Action.OpenLink(link))
        assertThat(CallLinkAnswer.decide(link, null, isLegacy = true)).isEqualTo(Action.OpenLink(link))
        // Not resolved at ring time (server slow): the phone's last known link.
        assertThat(CallLinkAnswer.decide(null, link, isLegacy = false)).isEqualTo(Action.OpenLink(link))
        assertThat(CallLinkAnswer.decide("https://a.org/x", link, isLegacy = false)).isEqualTo(Action.OpenLink("https://a.org/x"))
    }

    @Test
    fun `no link - classic call opens the chat and asks, Element Call stays stock`() {
        assertThat(CallLinkAnswer.decide(null, null, isLegacy = true)).isEqualTo(Action.OpenRoomAndAsk)
        assertThat(CallLinkAnswer.decide(null, null, isLegacy = false)).isEqualTo(Action.ElementCall)
        assertThat(CallLinkAnswer.needsForkAnswer(null, false)).isFalse()
        assertThat(CallLinkAnswer.needsForkAnswer(link, false)).isTrue()
        assertThat(CallLinkAnswer.needsForkAnswer(null, true)).isTrue()
    }

    @Test
    fun `ring text says what Answer will do, stock text untouched otherwise`() {
        assertThat(CallLinkAnswer.ringText("📹 Incoming call", null, false)).isEqualTo("📹 Incoming call")
        assertThat(CallLinkAnswer.ringText("x", link, false)).isEqualTo("Answer opens meet.chagai.website/molly")
        assertThat(CallLinkAnswer.ringText("x", link, true)).isEqualTo("Classic call · Answer opens meet.chagai.website/molly")
        assertThat(CallLinkAnswer.ringText("x", null, true)).isEqualTo("Classic call · no call link set for this chat")
    }

    @Test
    fun `Answer gets the classic call id from the ringing call when the tapped copy lost it (chagai_48)`() {
        val tapped = aCallNotificationData(isLegacy = true, callLink = link)
        val ringing = tapped.copy(legacyCallId = "mclinkX", legacyPartyId = "P1")
        val merged = CallLinkAnswer.mergeLegacy(tapped, ringing)
        assertThat(merged.legacyCallId).isEqualTo("mclinkX")
        assertThat(merged.legacyPartyId).isEqualTo("P1")
        // Another call ringing (other invite): not mixed in.
        val other = ringing.copy(eventId = EventId("\$other"))
        assertThat(CallLinkAnswer.mergeLegacy(tapped, other).legacyCallId).isNull()
        assertThat(CallLinkAnswer.mergeLegacy(tapped, null)).isEqualTo(tapped)
    }

    @Test
    fun `an invite re-read at answer time fills the call id, and the caller's link wins (chagai_48)`() {
        val data = aCallNotificationData(isLegacy = true, callLink = null)
        val full = CallLinkAnswer.withInvite(data, "mclinkY", link)
        assertThat(full.legacyCallId).isEqualTo("mclinkY")
        assertThat(full.legacyPartyId).isNotNull()
        assertThat(full.callLink).isEqualTo(link)
        assertThat(CallLinkAnswer.withInvite(data.copy(callLink = "https://a.org/own"), "mclinkY", link).callLink).isEqualTo(link)
        // Still unreachable: nothing invented.
        val none = CallLinkAnswer.withInvite(data, null, null)
        assertThat(none.legacyCallId).isNull()
        assertThat(none.legacyPartyId).isNull()
    }
}
