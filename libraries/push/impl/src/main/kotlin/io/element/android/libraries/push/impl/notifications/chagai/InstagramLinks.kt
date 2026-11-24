/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

/**
 * Fork (Matrix Chat): finds the first Instagram post/reel link in a message, for the notification's
 * **Open link** button. Pure string work: no network, no unfurling.
 *
 * The Instagram bridge posts a bare link as `[https://www.instagram.com/reel/X/](https://www.instagram.com/reel/X/?id=…)`.
 * A markdown link is replaced by its *target* first (that is the URL to open), then bare URLs are
 * scanned in message order. Only exact Instagram hosts count (`notinstagram.com` and
 * `instagram.com.evil.com` do not), and only post-like paths: `/reel/`, `/reels/`, `/p/`, `/tv/`,
 * `/stories/`; any path on `instagr.am`. Host and path are never altered; the query string is kept.
 */
object InstagramLinks {
    private val MARKDOWN = Regex("""\[[^\]]*]\(\s*<?([^\s)>]+)>?[^)]*\)""")
    private val CANDIDATE = Regex(
        """(?<![\w.@/-])(?:https?://)?((?:www\.|m\.)?instagram\.com|(?:www\.)?instagr\.am)(?=[/?#])([^\s<>"'\])]*)""",
        RegexOption.IGNORE_CASE,
    )
    private val POST_PATH = Regex("""^/(?:reel|reels|p|tv|stories)/[^/?#]""", RegexOption.IGNORE_CASE)
    private const val TRAILING = ".,;:!?"

    /** The first Instagram link in [body] (plain or markdown text), else in [html]'s hrefs; null if none. */
    fun first(html: String?, body: String?): String? {
        body?.let { b -> fromText(b)?.let { return it } }
        html?.let { h ->
            val text = HREF.findAll(h).joinToString(" ") { unescape(it.groupValues[1]) }
            return fromText(text)
        }
        return null
    }

    private val HREF = Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    fun fromText(text: String): String? {
        val flat = MARKDOWN.replace(text) { " ${it.groupValues[1]} " }
        for (m in CANDIDATE.findAll(flat)) {
            val host = m.groupValues[1].lowercase()
            val rest = m.groupValues[2].trimEnd(*TRAILING.toCharArray())
            val isShort = host.endsWith("instagr.am")
            if (!isShort && !POST_PATH.containsMatchIn(rest)) continue
            val hadScheme = m.value.startsWith("http", ignoreCase = true)
            return if (hadScheme) m.value.trimEnd(*TRAILING.toCharArray()) else "https://${m.value.trimEnd(*TRAILING.toCharArray())}"
        }
        return null
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
}
