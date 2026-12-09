/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.components.chagai

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.element.android.features.cbmod.api.ui.CbAlertUnderBubble
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVideoContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.transcribetranslate.api.LocalTtRoomId
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.ui.MessageTranslationView
import io.element.android.features.transcribetranslate.api.ui.VoiceTranscriptView
import io.element.android.libraries.matrix.api.media.MediaSource

/**
 * Fork (Matrix Chat, chagai.22): what sits under a message bubble — the transcript of a voice,
 * audio or (chagai.29) video message, the "Translate ⌄" line of a text message. One call from
 * `TimelineItemEventRow`; the feature itself is `features/transcribetranslate`.
 */
@Composable
internal fun ColumnScope.TranscribeTranslateUnderBubble(event: TimelineItem.Event, isDm: Boolean) {
    if (!TtHook.isAvailable) return
    val roomId = LocalTtRoomId.current ?: return
    val eventId = event.eventId?.value ?: return
    val modifier = when {
        event.isMine -> Modifier.align(Alignment.End).padding(end = 16.dp, top = 2.dp)
        isDm -> Modifier.padding(start = 16.dp, top = 2.dp)
        else -> Modifier.padding(start = 32.dp, top = 2.dp)
    }
    // Fork (Matrix Chat): a Connect Bern spam alert gets its "Remove from all groups + delete" card.
    CbAlertUnderBubble(event.debugInfo.originalJson, modifier)
    val content = event.content
    val media = content.transcribableMediaSource()
    when {
        media != null -> VoiceTranscriptView(roomId, eventId, media.safeUrl, media.json, modifier)
        content is TimelineItemTextBasedContent -> MessageTranslationView(roomId, eventId, content.body, event.isMine, modifier)
        else -> Unit
    }
}

/**
 * The media his server can transcribe: a voice, audio or video message (videos since chagai.29,
 * with no length limit — exactly the voice behaviour). Null for everything else. The ONE place
 * that decides which messages get a transcript; the long-press sheet asks here too.
 */
internal fun TimelineItemEventContent.transcribableMediaSource(): MediaSource? = when (this) {
    is TimelineItemVoiceContent -> mediaSource
    is TimelineItemAudioContent -> mediaSource
    is TimelineItemVideoContent -> mediaSource
    else -> null
}
