/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import io.element.android.libraries.core.log.chagai.LiveLogHooks
import timber.log.Timber

/**
 * Fork (Matrix Chat, chagai.18): one greppable line per step of the push → notification pipeline,
 * so a missing notification can be traced from the server (the logs are shipped there, see
 * `LiveLogs`). Every line starts with `PUSHTRACE kind=<step>` followed by `key=value` pairs:
 *
 * | kind | when |
 * |---|---|
 * | `received` | a push with an event arrived (event, room, provider) |
 * | `badge` | a count-only push arrived (unread) |
 * | `result` | the event was resolved (or not): `ok=true/false`, `note=` the reason |
 * | `dropped` | a notification was deliberately not shown, `reason=` why |
 * | `shown` | Android was asked to show it (tag, id, channel, whether notifications are enabled) |
 * | `cancelled` | a notification was removed, `by=` the code path that removed it |
 *
 * Logged at WARN for drops and failures (always written to the log files, and they ask for an
 * early upload), INFO otherwise (release builds write INFO and above).
 */
object PushTrace {
    private const val TAG = "PushTrace"

    fun received(eventId: String, roomId: String, provider: String) =
        info(line("received", "event" to eventId, "room" to roomId, "via" to provider))

    fun badge(unread: Int?, provider: String) =
        info(line("badge", "unread" to unread?.toString(), "via" to provider))

    /** From the push history: every push ends up here with its outcome. */
    fun result(eventId: String?, roomId: String?, resolved: Boolean, comment: String?, provider: String) {
        val note = comment?.lineSequence()?.firstOrNull()?.take(200)
        val text = line("result", "ok" to resolved.toString(), "event" to eventId, "room" to roomId, "via" to provider, "note" to note)
        val filtered = note?.contains("filtered out", ignoreCase = true) == true
        if (resolved && !filtered) {
            info(text)
        } else {
            warn(text)
            // chagai.21: filtered out by push rules = it will never be a notification, so an early
            // ring for it stops. A failed fetch is retried later and may still ring: left alone.
            if (resolved && filtered) eventId?.let { id -> runCatching { DefaultEarlyRing.onNotARing(id) } }
            // A badge push is "invalid" for upstream but normal here, not worth an upload.
            val isBadge = note?.startsWith("Invalid or ignored push data") == true
            if (!resolved && !isBadge) LiveLogHooks.notable("push-failed")
        }
    }

    fun dropped(reason: String, eventId: String? = null, roomId: String? = null) {
        warn(line("dropped", "reason" to reason, "event" to eventId, "room" to roomId))
        LiveLogHooks.notable("push-dropped")
    }

    /** Dropped on purpose and expected (the chat is open on screen): logged, no upload. */
    fun skipped(reason: String, eventId: String? = null, roomId: String? = null) =
        info(line("dropped", "reason" to reason, "event" to eventId, "room" to roomId, "expected" to "true"))

    fun shown(tag: String?, id: Int, channel: String?, appEnabled: Boolean, channelImportance: Int?) {
        val text = line(
            "shown",
            "tag" to tag,
            "id" to id.toString(),
            "channel" to channel,
            "appEnabled" to appEnabled.toString(),
            "channelImportance" to channelImportance?.toString(),
        )
        // Shown into the void: Android will not display it.
        if (!appEnabled || channelImportance == 0) {
            warn("$text silent=true")
            LiveLogHooks.notable("notification-blocked")
        } else {
            info(text)
        }
    }

    fun cancelled(tag: String?, id: Int, by: String) =
        info(line("cancelled", "tag" to tag, "id" to id.toString(), "by" to by))

    /** The nearest callers outside this file and the displayer, e.g. `ReadElsewhere.clearReadNow<DefaultNotificationDrawerManager.clearMessagesForRoom`. */
    fun callers(): String = Throwable().stackTrace
        .asSequence()
        .filterNot { it.className.endsWith("PushTrace") || it.className.contains("NotificationDisplayer") }
        .filterNot { it.className.startsWith("kotlin") || it.className.startsWith("java") || it.methodName.contains("invokeSuspend") }
        .take(3)
        .joinToString("<") { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName}" }

    internal fun line(kind: String, vararg fields: Pair<String, String?>): String = buildString {
        append("PUSHTRACE kind=").append(kind)
        for ((k, v) in fields) {
            if (v == null) continue
            append(' ').append(k).append('=')
            val clean = v.replace('\n', ' ')
            if (clean.any { it == ' ' || it == '"' }) append('"').append(clean.replace("\"", "'")).append('"') else append(clean)
        }
    }

    private fun info(text: String) = Timber.tag(TAG).i(text)

    private fun warn(text: String) = Timber.tag(TAG).w(text)
}
