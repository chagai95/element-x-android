/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.incoming.Bridge
import org.junit.Test

class WhatsAppAppChoiceTest {
    @Test
    fun `WhatsApp Business is tried first by default, the regular app is the fallback`() {
        assertThat(Bridge.WhatsApp.packagesInOrder(whatsAppBusiness = true))
            .containsExactly("com.whatsapp.w4b", "com.whatsapp").inOrder()
    }

    @Test
    fun `choosing the regular WhatsApp puts it first, Business stays the fallback`() {
        assertThat(Bridge.WhatsApp.packagesInOrder(whatsAppBusiness = false))
            .containsExactly("com.whatsapp", "com.whatsapp.w4b").inOrder()
    }

    @Test
    fun `other bridges are not affected by the WhatsApp choice`() {
        assertThat(Bridge.Signal.packagesInOrder(whatsAppBusiness = true)).isEqualTo(Bridge.Signal.packages)
        assertThat(Bridge.Telegram.packagesInOrder(whatsAppBusiness = false)).isEqualTo(Bridge.Telegram.packages)
    }

    @Test
    fun `WhatsApp links are recognised, other links are not`() {
        listOf(
            "https://wa.me/41791234567",
            "https://api.whatsapp.com/send?phone=41791234567",
            "https://chat.whatsapp.com/AbCdEf",
            "whatsapp://send?phone=41791234567",
            "HTTPS://WA.ME/41791234567",
        ).forEach { assertThat(Bridge.isWhatsAppLink(it)).isTrue() }
        listOf(
            "https://meet.jit.si/room",
            "https://chagai.website/wa.me",
            "https://wa.me.evil.example/x",
        ).forEach { assertThat(Bridge.isWhatsAppLink(it)).isFalse() }
    }

    @Test
    fun `a WhatsApp call notice is still recognised as WhatsApp`() {
        assertThat(Bridge.fromName("WhatsApp")).isEqualTo(Bridge.WhatsApp)
        assertThat(Bridge.fromSender("@whatsapp_lid-113400088674558:chagai.website")).isEqualTo(Bridge.WhatsApp)
    }
}
