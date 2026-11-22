/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.actionlist

import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.transcribetranslate.api.TtHook

/**
 * Fork (Matrix Chat, chagai.22): the long-press sheet's "Translate" (text messages) and
 * "Show transcript" (voice / audio messages). Both only open what is drawn under the message
 * (`TranscribeTranslateUnderBubble`) — nothing is sent anywhere.
 */
internal object ChagaiTranscribeTranslateActions {
    fun forItem(item: TimelineItem.Event): List<TimelineItemAction> {
        if (!TtHook.isAvailable || !item.isRemote || item.eventId == null) return emptyList()
        return when (val content = item.content) {
            is TimelineItemTextBasedContent -> if (content.body.isNotBlank()) listOf(TimelineItemAction.Translate) else emptyList()
            is TimelineItemVoiceContent, is TimelineItemAudioContent -> listOf(TimelineItemAction.ShowTranscript)
            else -> emptyList()
        }
    }

    fun handle(action: TimelineItemAction, item: TimelineItem.Event) {
        val eventId = item.eventId?.value ?: return
        when (action) {
            TimelineItemAction.Translate -> TtHook.requestTranslation(eventId)
            TimelineItemAction.ShowTranscript -> TtHook.requestTranscript(eventId)
            else -> Unit
        }
    }
}
