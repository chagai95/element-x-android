/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

/**
 * Fork (Matrix Chat): makes a notification's text readable when the message body is markdown.
 *
 * Bridges write a link as `[visible](https://target?with=tracking)` in the plain body. For a text
 * message the notification uses the HTML rendering, which is clean; for a media caption (a shared
 * Instagram Reel is an `m.video` with the link as caption) the raw body was shown. A markdown link
 * with a web target is replaced by its visible text (by the target when the text is empty).
 * Anything else is left untouched.
 */
object NotificationText {
    private val MARKDOWN_LINK = Regex("""\[([^\]\n]*)]\(\s*<?(https?://[^\s)>]+)>?\s*\)""", RegexOption.IGNORE_CASE)

    fun tidy(text: String?): String? = text?.let { t ->
        if ('[' !in t) t else MARKDOWN_LINK.replace(t) { m -> m.groupValues[1].trim().ifEmpty { m.groupValues[2] } }
    }
}
