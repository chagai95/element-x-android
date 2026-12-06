/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.home.impl.chagai

import io.element.android.features.transcribetranslate.api.chatlist.ChatListTranscriptRules.Kind
import io.element.android.features.transcribetranslate.api.chatlist.ChatListVoice
import io.element.android.libraries.eventformatter.api.RoomLatestEventFormatter
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType

/**
 * Fork (Matrix Chat, chagai.33): the transcript of a voice message in the chat list.
 *
 * This is the one call in upstream's `RoomListRoomSummaryFactory`: it says whether a chat's latest
 * message is a voice / audio / video message (the three kinds his server transcribes) and, if so,
 * hands the row what it needs to look the transcript up later. Everything else — fetching, caching,
 * the text — is in `features/transcribetranslate` (`chatlist/`); the row asks from there.
 *
 * Only a message the server has (remote, own or not): one that is still being sent has no transcript.
 */
internal fun RoomSummary.chatListVoice(formatter: RoomLatestEventFormatter, isDmRoom: Boolean): ChatListVoice? {
    val latest = latestEvent as? LatestEventValue.Remote ?: return null
    val type = (latest.content as? MessageContent)?.type ?: return null
    val kind = type.chatListTranscriptKind() ?: return null
    return ChatListVoice(
        roomId = roomId.value,
        timestamp = latest.timestamp,
        senderId = latest.senderId.value,
        kind = kind,
        caption = (type as? MessageTypeWithAttachment)?.caption?.takeIf { it.isNotBlank() },
        prefix = if (isDmRoom) "" else senderPrefix(full = formatter.format(latest, false), bare = formatter.format(latest, true)),
    )
}

internal fun MessageType.chatListTranscriptKind(): Kind? = when (this) {
    is VoiceMessageType -> Kind.Voice
    is AudioMessageType -> Kind.Audio
    is VideoMessageType -> Kind.Video
    else -> null
}

/**
 * What upstream puts in front of a group's preview ("Name: " / "You: ", with its bold and its
 * text-direction marks) — taken from upstream's own output instead of being rebuilt here: the
 * preview with the sender minus the preview without it. Empty when the two do not line up.
 */
internal fun senderPrefix(full: CharSequence?, bare: CharSequence?): CharSequence {
    if (full.isNullOrEmpty() || bare.isNullOrEmpty()) return ""
    val fullText = full.toString()
    val bareText = bare.toString()
    val at = if (fullText.endsWith(bareText)) {
        fullText.length - bareText.length
    } else {
        // A long preview is cut at the end, so the two differ in their tails only.
        fullText.indexOf(bareText.take(PROBE)).takeIf { bareText.length >= PROBE } ?: return ""
    }
    return if (at > 0) full.subSequence(0, at) else ""
}

private const val PROBE = 24
