/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.CallLinkAnswer
import io.element.android.features.call.impl.CallLinkAnswer.Action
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
}
