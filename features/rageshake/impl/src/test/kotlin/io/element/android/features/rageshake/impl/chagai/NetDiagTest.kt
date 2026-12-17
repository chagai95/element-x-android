/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.impl.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.UnknownHostException

class NetDiagTest {
    @Test
    fun `offline sync state and dns errors count as network failures`() {
        assertThat(NetDiag.isNetworkFailure("Sync state=Offline | ", null)).isTrue()
        assertThat(NetDiag.isNetworkFailure("[Push/DefaultPusherSubscriber] Unable to register the pusher",
            RuntimeException("error sending request for url (https://mx.chagai.website/_matrix/client/v3/pushers/set)"))).isTrue()
        assertThat(NetDiag.isNetworkFailure("x", RuntimeException("wrapped", UnknownHostException("Unable to resolve host \"mx.chagai.website\"")))).isTrue()
    }

    @Test
    fun `ordinary lines do not`() {
        assertThat(NetDiag.isNetworkFailure("Sync state=Running | ", null)).isFalse()
        assertThat(NetDiag.isNetworkFailure("Loaded first 2 members for room", null)).isFalse()
        assertThat(NetDiag.isNetworkFailure("Failed to register pusher", IllegalStateException("M_FORBIDDEN"))).isFalse()
    }

    @Test
    fun `fallback only for our own hostnames`() {
        assertThat(NetDiag.FALLBACK_IPS.keys).containsExactly("chagai.website", "mx.chagai.website")
    }
}
