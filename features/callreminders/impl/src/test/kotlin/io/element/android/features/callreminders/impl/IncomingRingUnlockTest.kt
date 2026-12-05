/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock
import io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock.Outcome
import io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock.Resolution
import io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock.Tap
import io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock.Target
import io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock.Wait
import org.junit.Test

/**
 * "Open WhatsApp" on a locked phone (chagai.29 and older): the tap ended the ring, which closed the
 * call screen, and only then asked for the unlock — the phone fell back to the lock screen, WhatsApp
 * never opened and the call was gone. Now the ring is kept until the phone is really unlocked.
 */
class IncomingRingUnlockTest {
    private val wait = Wait(ringId = "\$call", target = Target.Primary, token = 7, duringRing = true)
    private val fromMissed = wait.copy(duringRing = false)

    // --- the tap -----------------------------------------------------------------------------

    @Test
    fun `not locked - the tap opens straight away, as before`() {
        assertThat(IncomingRingUnlock.onTap(locked = false, canAskToUnlock = true, hasTarget = true)).isEqualTo(Tap.Proceed)
    }

    @Test
    fun `locked - the tap waits for the unlock instead of ending the ring`() {
        assertThat(IncomingRingUnlock.onTap(locked = true, canAskToUnlock = true, hasTarget = true)).isEqualTo(Tap.WaitForUnlock)
    }

    @Test
    fun `locked but the app is not installed - nothing to unlock for`() {
        assertThat(IncomingRingUnlock.onTap(locked = true, canAskToUnlock = true, hasTarget = false)).isEqualTo(Tap.Proceed)
    }

    @Test
    fun `locked on an Android that cannot be asked to unlock - as before`() {
        assertThat(IncomingRingUnlock.onTap(locked = true, canAskToUnlock = false, hasTarget = true)).isEqualTo(Tap.Proceed)
    }

    // --- the lock screen's answer, during a ring ---------------------------------------------

    @Test
    fun `unlocked - open what was tapped`() {
        assertThat(resolve(wait, Outcome.Succeeded, lockedNow = false)).isEqualTo(Resolution.Open(Target.Primary))
    }

    @Test
    fun `unlocked for Open the chat - open the chat`() {
        assertThat(resolve(wait.copy(target = Target.Chat), Outcome.Succeeded, lockedNow = false)).isEqualTo(Resolution.Open(Target.Chat))
    }

    @Test
    fun `unlock cancelled - back to ringing, nothing opened`() {
        assertThat(resolve(wait, Outcome.Cancelled, lockedNow = true)).isEqualTo(Resolution.ResumeRinging)
        assertThat(resolve(wait.copy(target = Target.Chat), Outcome.Cancelled, lockedNow = true)).isEqualTo(Resolution.ResumeRinging)
    }

    @Test
    fun `unlock error with the phone still locked - back to ringing`() {
        assertThat(resolve(wait, Outcome.Error, lockedNow = true)).isEqualTo(Resolution.ResumeRinging)
    }

    @Test
    fun `unlock error with the phone in fact unlocked - open`() {
        assertThat(resolve(wait, Outcome.Error, lockedNow = false)).isEqualTo(Resolution.Open(Target.Primary))
    }

    @Test
    fun `cancelled is cancelled even if the lock state reads unlocked`() {
        assertThat(resolve(wait, Outcome.Cancelled, lockedNow = false)).isEqualTo(Resolution.ResumeRinging)
    }

    // --- the 40 seconds ran out (or the ring ended otherwise) while the lock screen was up -----

    @Test
    fun `the ring timed out while waiting - a late unlock opens nothing, Missed has taken over`() {
        // IncomingRinger clears the wait when the ring ends …
        assertThat(resolve(null, Outcome.Succeeded, lockedNow = false)).isEqualTo(Resolution.Nothing)
        // … and even with the wait still there, a ring that is no longer going is not answered.
        assertThat(resolve(wait, Outcome.Succeeded, lockedNow = false, ringGoing = false)).isEqualTo(Resolution.Nothing)
    }

    @Test
    fun `the ring timed out while waiting - a late cancel does not start the tone again`() {
        assertThat(resolve(null, Outcome.Cancelled, lockedNow = true)).isEqualTo(Resolution.Nothing)
        assertThat(resolve(wait, Outcome.Cancelled, lockedNow = true, ringGoing = false)).isEqualTo(Resolution.Nothing)
        assertThat(resolve(wait, Outcome.Error, lockedNow = true, ringGoing = false)).isEqualTo(Resolution.Nothing)
    }

    // --- two requests, answers out of order --------------------------------------------------

    @Test
    fun `an answer to an older request is ignored`() {
        val second = wait.copy(token = 8)
        assertThat(resolve(second, Outcome.Cancelled, lockedNow = true, token = 7)).isEqualTo(Resolution.Nothing)
        assertThat(resolve(second, Outcome.Succeeded, lockedNow = false, token = 7)).isEqualTo(Resolution.Nothing)
        assertThat(resolve(second, Outcome.Succeeded, lockedNow = false, token = 8)).isEqualTo(Resolution.Open(Target.Primary))
    }

    // --- "Open …" on the Missed notification: no ring behind it --------------------------------

    @Test
    fun `from the Missed notification - unlocked opens, with no ring going`() {
        assertThat(resolve(fromMissed, Outcome.Succeeded, lockedNow = false, ringGoing = false)).isEqualTo(Resolution.Open(Target.Primary))
    }

    @Test
    fun `from the Missed notification - cancelled just closes, there is no ring to resume`() {
        assertThat(resolve(fromMissed, Outcome.Cancelled, lockedNow = true, ringGoing = false)).isEqualTo(Resolution.Close)
        assertThat(resolve(fromMissed, Outcome.Error, lockedNow = true, ringGoing = false)).isEqualTo(Resolution.Close)
    }

    // --- wording -------------------------------------------------------------------------------

    @Test
    fun `the waiting line is built from the button's own label`() {
        assertThat(IncomingRingUnlock.inSentence("Open WhatsApp")).isEqualTo("open WhatsApp")
        assertThat(IncomingRingUnlock.inSentence("Open link")).isEqualTo("open link")
        assertThat(IncomingRingUnlock.inSentence("Open call")).isEqualTo("open call")
        assertThat(IncomingRingUnlock.inSentence(" Open Telegram ")).isEqualTo("open Telegram")
    }

    private fun resolve(
        pending: Wait?,
        outcome: Outcome,
        lockedNow: Boolean,
        ringGoing: Boolean = true,
        token: Long = 7,
    ) = IncomingRingUnlock.resolve(pending = pending, token = token, outcome = outcome, lockedNow = lockedNow, ringGoing = ringGoing)
}
