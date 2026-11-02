/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.remote.RemoteRing
import io.element.android.features.callreminders.impl.remote.RemoteRingLedger
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The remote-ring wire format and its guards. The server side (`ring-phone.py` and the callping
 * relay) writes exactly what [RemoteRing.parse] reads — change one and you must change the other,
 * and this file is what notices.
 */
class RemoteRingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val me = "@me:chagai.website"

    @Test
    fun `a well-formed ring parses completely`() {
        val request = RemoteRing.parse(
            "📞 RING: The website wants you\n" +
                "🔔 r-8f3a2c · sent 1793538785000 · ttl 90"
        )!!
        assertThat(request.id).isEqualTo("r-8f3a2c")
        assertThat(request.reason).isEqualTo("The website wants you")
        assertThat(request.sentAtMillis).isEqualTo(1793538785000)
        assertThat(request.ttlMillis).isEqualTo(90_000)
        assertThat(request.serverReminderId).isNull()
    }

    @Test
    fun `a ring can name the reminder it backs up`() {
        val request = RemoteRing.parse(
            "📞 RING: Call Elisheva\n" +
                "🔔 r-1 · sent 1793538785000 · ttl 60 · reminder 42"
        )!!
        assertThat(request.serverReminderId).isEqualTo("42")
    }

    @Test
    fun `unknown metadata tokens are ignored, not fatal`() {
        val request = RemoteRing.parse(
            "📞 RING: hello\n" +
                "🔔 r-2 · sent 1793538785000 · ttl 60 · colour green"
        )
        assertThat(request).isNotNull()
    }

    @Test
    fun `not a ring, no metadata line, no sent time, or a misshapen id all parse to null`() {
        assertThat(RemoteRing.parse(null)).isNull()
        assertThat(RemoteRing.parse("hello")).isNull()
        assertThat(RemoteRing.parse("📞 RING: hello")).isNull()
        assertThat(RemoteRing.parse("📞 RING: hello\n🔔 r-3 · ttl 60")).isNull()
        assertThat(RemoteRing.parse("📞 RING: hello\n🔔 bad id! · sent 1 · ttl 60")).isNull()
        assertThat(RemoteRing.parse("📞 RING: \n🔔 r-4 · sent 1 · ttl 60")).isNull()
    }

    @Test
    fun `ttl defaults when absent and expiry is measured from sent`() {
        val request = RemoteRing.parse("📞 RING: hi\n🔔 r-5 · sent 1000000")!!
        assertThat(request.ttlMillis).isEqualTo(90_000)
        assertThat(request.isExpiredAt(1000000 + 90_000)).isFalse()
        assertThat(request.isExpiredAt(1000000 + 90_001)).isTrue()
    }

    @Test
    fun `only the account itself and the callbot may ring`() {
        assertThat(RemoteRing.isTrustedSender(me, me)).isTrue()
        assertThat(RemoteRing.isTrustedSender("@callbot:chagai.website", me)).isTrue()
        assertThat(RemoteRing.isTrustedSender("@mallory:chagai.website", me)).isFalse()
        assertThat(RemoteRing.isTrustedSender("@callbot:evil.example", me)).isFalse()
    }

    @Test
    fun `the ledger grants an id once and remembers across a restart`() {
        val file = File(folder.root, "rings.txt")
        val ledger = RemoteRingLedger(file)
        assertThat(ledger.claim("r-1")).isTrue()
        assertThat(ledger.claim("r-1")).isFalse()

        val reloaded = RemoteRingLedger(file)
        assertThat(reloaded.claim("r-1")).isFalse()
        assertThat(reloaded.claim("r-2")).isTrue()
    }

    @Test
    fun `the ledger forgets the oldest beyond its cap, never the newest`() {
        val ledger = RemoteRingLedger(File(folder.root, "cap.txt"))
        repeat(60) { assertThat(ledger.claim("r-$it")).isTrue() }
        // The newest survive the cap; the oldest were dropped and could in principle be claimed
        // again — which is fine, because a 50-ring-old replay is far beyond any ttl.
        assertThat(ledger.claim("r-59")).isFalse()
        assertThat(ledger.claim("r-0")).isTrue()
    }
}
