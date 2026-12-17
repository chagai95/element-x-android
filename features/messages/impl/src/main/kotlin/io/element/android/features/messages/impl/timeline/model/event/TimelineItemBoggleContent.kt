/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.model.event

import io.element.android.features.messages.impl.timeline.chagai.boggle.BoggleProtocol

/**
 * Fork (Matrix Chat, "Boggle in the chat"): a Boggle game event (website.chagai.boggle.*), shown as
 * plain text instead of "Unsupported event". [game] is the whole game the event belongs to (ready
 * players, board, words), so each row can say where the game stands.
 */
data class TimelineItemBoggleContent(
    val event: BoggleProtocol.Event,
    val game: BoggleProtocol.Game?,
    val me: String,
    val names: Map<String, String>,
) : TimelineItemEventContent {
    override val type: String = "TimelineItemBoggleContent"
}
