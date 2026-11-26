/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent

/**
 * Fork (Matrix Chat): the first web link a message points at.
 *
 * Needed because the notification body is the *plain-text rendering* of the HTML, and that
 * rendering drops every `href`: the website ping reads "… wants to talk — join the call", with
 * the actual Jitsi link gone. (Android's own "Open link" smart chip then latched onto the bare
 * "chagai.website" in the text — the wrong link.) So the link is read from the formatted body
 * first and the plain body second, and carried on the event for the "Open link" action and the
 * ring screen.
 */
object MessageLinks {
    private val HREF = Regex("""href\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
    private val BARE = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private const val TRAILING = ".,;:!?)]}'\""

    fun firstLink(html: String?, body: String?): String? {
        html?.let { h ->
            HREF.findAll(h).map { unescape(it.groupValues[1]) }.firstOrNull(::isUseful)?.let { return it }
        }
        return body?.let { b -> BARE.findAll(b).map { it.value.trimEnd(*TRAILING.toCharArray()) }.firstOrNull(::isUseful) }
    }

    /** Mentions and room links are matrix.to permalinks; they are not "the link" of a message. */
    private fun isUseful(url: String): Boolean = !url.startsWith("https://matrix.to/", ignoreCase = true)

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
}

/**
 * Attaches [NotifiableMessageEvent.linkUrl] for text and notice messages, and
 * [NotifiableMessageEvent.instagramUrl] for those plus every message with an attachment: the
 * Instagram bridge delivers a shared Reel as an `m.video` (or `m.image`) whose *caption* is the
 * link, so the caption has to be read too (chagai.26; chagai.25 only looked at text messages and
 * therefore never matched a real bridged Reel).
 */
internal fun NotifiableMessageEvent.withLinkFrom(content: NotificationContent.MessageLike.RoomMessage): NotifiableMessageEvent {
    val link = when (val type = content.messageType) {
        is TextMessageType -> MessageLinks.firstLink(type.formatted?.body, type.body)
        is NoticeMessageType -> MessageLinks.firstLink(type.formatted?.body, type.body)
        else -> null
    }
    val instagram = when (val type = content.messageType) {
        is TextMessageType -> InstagramLinks.first(type.formatted?.body, type.body)
        is NoticeMessageType -> InstagramLinks.first(type.formatted?.body, type.body)
        is MessageTypeWithAttachment -> InstagramLinks.first(type.formattedCaption?.body, type.caption)
        else -> null
    }
    return if (link == null && instagram == null) this else copy(linkUrl = link ?: linkUrl, instagramUrl = instagram)
}
