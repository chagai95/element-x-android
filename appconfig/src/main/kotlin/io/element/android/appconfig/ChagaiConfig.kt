/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.appconfig

/**
 * Fork-only configuration: the handful of values that tie Matrix Chat to Chagai's server.
 *
 * One place, so a different deployment changes these lines and nothing else. Nothing here is
 * secret — they are public Matrix ids and host names.
 */
object ChagaiConfig {
    /**
     * The bot that posts "someone on the website wants to talk" (the callping relay) and the
     * server's "ring now" requests. Its messages get an **Open link** notification action, and it
     * is the one non-self account allowed to ring the phone.
     */
    const val CALLBOT_USER_ID = "@callbot:chagai.website"

    /** Senders whose messages get an "Open link" action on their notification. */
    val LINK_ACTION_SENDERS: Set<String> = setOf(CALLBOT_USER_ID)

    /** The website the callbot speaks for; used for wording only. */
    const val WEBSITE_HOST = "chagai.website"
}
