/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.incoming

/**
 * What the call screen shows and acts on — kept free of Android so it can be tested.
 *
 * The bug behind "I could not get rid of it" (chagai.33 and older): the screen stayed tied to the
 * ring it was *opened* for. When another ring replaced that one (a second message from the
 * website in another chat, say) the screen kept showing the old ring: its Dismiss dismissed a
 * ring that no longer existed, so the new one rang on, and the screen never closed because it was
 * waiting for the old ring to end.
 */
object IncomingRingScreenRules {
    /** The ring that is going **now** wins; the one the screen was opened for is only the fallback. */
    fun shown(going: IncomingRing?, opened: IncomingRing): IncomingRing = going ?: opened

    /** "and wants to talk" plus, for a website ring, who is ringing — one block of text. */
    fun subtitle(base: String, detail: String?): String = when {
        detail.isNullOrBlank() -> base
        base.isBlank() -> detail
        else -> base + "\n" + detail
    }
}
