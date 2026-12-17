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

class NetDiagPacketTest {
    @Test
    fun `query packet and answer parsing round-trip`() {
        val q = NetDiag.buildQuery(0x1234, "mx.chagai.website")
        assertThat(q.size).isEqualTo(12 + 19 + 4)
        // Response: header (rcode 0, 1 q, 1 answer) + question + answer with a compressed name pointer.
        val ans = byteArrayOf(0xc0.toByte(), 0x0c, 0, 1, 0, 1, 0, 0, 1, 0x2c, 0, 4, 65, 21, 15, 84)
        val resp = q.copyOf().also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte(); it[7] = 1 } + ans
        val out = NetDiag.parseAnswer(resp, resp.size)
        assertThat(out.rcode).isEqualTo(0)
        assertThat(out.addrs).containsExactly("65.21.15.84")
        assertThat(out.ok).isTrue()
    }

    @Test
    fun `nxdomain is not ok`() {
        val resp = NetDiag.buildQuery(1, "chagai.website").also { it[3] = 0x83.toByte() }
        val out = NetDiag.parseAnswer(resp, resp.size)
        assertThat(out.rcode).isEqualTo(3)
        assertThat(out.ok).isFalse()
    }
}
