/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

/**
 * "Open WhatsApp" / "Open link" / "Open the chat" on a **locked** phone: the decisions, kept free of
 * Android so they can be tested.
 *
 * The bug this replaces (chagai.29 and older): the tap stopped the ring first — sound off, the
 * notification gone, the chat marked read — which closed the call screen, and only then asked the
 * lock screen to go away. With the screen that asked gone, the phone fell back to the lock screen
 * and nothing ever opened; the call was lost as well.
 *
 * Now nothing is taken down until the phone is really unlocked:
 *
 * 1. tap while locked → [Tap.WaitForUnlock]: the call screen stays, the tone pauses, the lock
 *    screen is asked to go away. The ring itself (its notification, its 40-second limit, the unread
 *    chat) is untouched.
 * 2. unlocked → [Resolution.Open]: open the target from the call screen that is still there, and
 *    only then stop the ring, mark the chat read and close.
 * 3. unlock cancelled or failed → [Resolution.ResumeRinging]: the tone comes back for whatever is
 *    left of the 40 seconds. The 40 seconds never stopped counting: when they run out the usual
 *    "Missed" notification appears and a late answer from the lock screen is [Resolution.Nothing].
 */
object IncomingRingUnlock {
    /** What the tap wanted to open. */
    enum class Target {
        /** "Open WhatsApp" / "Open link" / "Open call" — the swipe and the green button. */
        Primary,

        /** "Open the chat instead". */
        Chat,
    }

    /**
     * One pending request to the lock screen.
     *
     * @param token distinguishes this request from an earlier one for the same ring (a second tap
     *   asks again, and the first request's late "cancelled" must not undo the second).
     * @param duringRing false for "Open …" on the *Missed* notification: there is no ring to pause
     *   or resume, only something to open once the phone is unlocked.
     */
    data class Wait(
        val ringId: String,
        val target: Target,
        val token: Long,
        val duringRing: Boolean,
    )

    enum class Tap {
        /** Not locked (or nothing to wait for): do it straight away, exactly as before. */
        Proceed,

        /** Locked: keep everything, ask for the unlock, act on the answer. */
        WaitForUnlock,
    }

    /**
     * @param locked the keyguard is up right now.
     * @param canAskToUnlock the system offers `requestDismissKeyguard` (Android 8+).
     * @param hasTarget there is something to open. When the bridged app is not installed there is
     *   not, and the "… isn't installed" message needs no unlock.
     */
    fun onTap(locked: Boolean, canAskToUnlock: Boolean, hasTarget: Boolean): Tap =
        if (locked && canAskToUnlock && hasTarget) Tap.WaitForUnlock else Tap.Proceed

    /** What the lock screen answered. */
    enum class Outcome { Succeeded, Cancelled, Error }

    sealed interface Resolution {
        /** Unlocked: open [target], then stop the ring, mark read, close the call screen. */
        data class Open(val target: Target) : Resolution

        /** Not unlocked, the call is still ringing: back to the ringing call screen, tone on. */
        data object ResumeRinging : Resolution

        /** Not unlocked and no ring behind it (the Missed notification): just close, keep everything. */
        data object Close : Resolution

        /** A stale answer — another request replaced this one, or the ring has ended meanwhile. */
        data object Nothing : Resolution
    }

    /**
     * @param pending the request that is waiting now, if any.
     * @param token the request this answer belongs to.
     * @param lockedNow whether the keyguard is still up. An [Outcome.Error] with the phone in fact
     *   unlocked ("there was nothing to dismiss") counts as unlocked.
     * @param ringGoing the ring of [pending] is still the one ringing (not timed out, dismissed
     *   from its notification, or replaced).
     */
    fun resolve(pending: Wait?, token: Long, outcome: Outcome, lockedNow: Boolean, ringGoing: Boolean): Resolution {
        if (pending == null || pending.token != token) return Resolution.Nothing
        // The ring ended while the lock screen was up: the Missed notification has taken over.
        if (pending.duringRing && !ringGoing) return Resolution.Nothing
        val unlocked = when (outcome) {
            Outcome.Succeeded -> true
            Outcome.Cancelled -> false
            Outcome.Error -> !lockedNow
        }
        return when {
            unlocked -> Resolution.Open(pending.target)
            pending.duringRing -> Resolution.ResumeRinging
            else -> Resolution.Close
        }
    }

    /**
     * The line shown while waiting, from the action's own label: "Open WhatsApp" → "open WhatsApp",
     * to sit in "Unlock to %s" ("Unlock to open WhatsApp", "Unlock to open link").
     */
    fun inSentence(actionLabel: String): String = actionLabel.trim().replaceFirstChar { it.lowercase() }

    /**
     * How long a request with no ring behind it (the Missed notification's "Open …") may wait for
     * the lock screen before it gives up and closes. A request during a ring needs no limit of its
     * own: the ring's 40 seconds end it.
     */
    const val NO_RING_WAIT_MILLIS = 60_000L

    /** How often the lock state is looked at while waiting, in case the lock screen never answers. */
    const val POLL_MILLIS = 400L
}
