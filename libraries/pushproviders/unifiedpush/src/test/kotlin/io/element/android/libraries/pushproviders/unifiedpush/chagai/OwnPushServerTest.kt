/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.pushproviders.unifiedpush.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OwnPushServerTest {
    @Test
    fun `an endpoint on our ntfy server uses our gateway directly`() {
        assertThat(OwnPushServer.gatewayFor("https://matrix.chagai.website/upAbC123?up=1"))
            .isEqualTo("https://matrix.chagai.website/_matrix/push/v1/notify")
    }

    @Test
    fun `any other endpoint keeps the usual gateway, never ours`() {
        listOf(
            "https://ntfy.sh/upAbC123?up=1",
            "https://matrix.chagai.website.evil.example/upX",
            "https://mx.chagai.website/upX",
            "http://matrix.chagai.website/upX",
        ).forEach { assertThat(OwnPushServer.gatewayFor(it)).isNull() }
    }
}
