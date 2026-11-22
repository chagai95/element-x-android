/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.api.chagai

/**
 * Fork (Matrix Chat, chagai.19): the order of the quick-reaction row in the message action sheet.
 *
 * Upstream shows its fixed suggestions, then the recent emojis. The emoji module's
 * reaction favourites (his picks, most used, recent — see `libraries/emoji/impl/.../chagai`)
 * replace [order] as soon as a session is up; until then, and in tests, it is upstream's order.
 */
object QuickReactionsHook {
    @Volatile
    var order: (suggested: List<String>, recent: List<String>) -> List<String> = { suggested, recent ->
        (suggested + recent).distinct()
    }
}
