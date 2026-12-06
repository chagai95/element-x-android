/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.MessagingStyle
import io.element.android.libraries.push.impl.notifications.factories.DefaultNotificationCreator

/**
 * Fork (Matrix Chat, chagai.32): rewrites ONE message line of a chat notification that is already
 * on the phone, leaving everything else as it is.
 *
 * The builder is recovered from the posted notification (the same thing upstream does when a second
 * message arrives in a chat), so the channel, group, the other messages, "Mark as read", "Quick
 * reply", "Open link", the tap and swipe intents and the lock-screen visibility all stay what they
 * were. Only the text of the message with this event id changes, and the re-post is silent
 * (`setOnlyAlertOnce`: no sound, no vibration, no second pop-up).
 */
object VoiceTranscriptNotification {
    /** What the line said before the first transcript went in, kept on the message itself. */
    const val EXTRA_ORIGINAL_TEXT = "chagai_transcript_original_text"

    sealed interface Result {
        /** No message with this event id in the notification (or it is not a chat notification). */
        data object Missing : Result

        /** The line already says exactly this. */
        data object Unchanged : Result

        data class Updated(val notification: Notification) : Result
    }

    /** [newText] gets the line's original text and returns what it should say now. */
    fun rewrite(context: Context, existing: Notification, eventId: String, newText: (original: String) -> String): Result {
        val style = MessagingStyle.extractMessagingStyleFromNotification(existing) ?: return Result.Missing
        val index = style.messages.indexOfFirst { it.extras.getString(DefaultNotificationCreator.MESSAGE_EVENT_ID) == eventId }
        if (index < 0) return Result.Missing
        val old = style.messages[index]
        // An image line shows its picture, not its text: leave it alone.
        if (old.dataUri != null) return Result.Missing
        val current = old.text?.toString().orEmpty()
        val original = old.extras.getString(EXTRA_ORIGINAL_TEXT) ?: current
        val text = newText(original)
        if (text == current) return Result.Unchanged

        val newStyle = MessagingStyle(style.user)
        newStyle.conversationTitle = style.conversationTitle
        newStyle.isGroupConversation = style.isGroupConversation
        style.historicMessages.forEach { newStyle.addHistoricMessage(it) }
        style.messages.forEachIndexed { i, message ->
            if (i == index) {
                val replaced = MessagingStyle.Message(text, old.timestamp, old.person)
                replaced.extras.putAll(old.extras)
                replaced.extras.putString(EXTRA_ORIGINAL_TEXT, original)
                newStyle.addMessage(replaced)
            } else {
                newStyle.addMessage(message)
            }
        }
        val notification = NotificationCompat.Builder(context, existing)
            .setStyle(newStyle)
            .setOnlyAlertOnce(true)
            .build()
        return Result.Updated(notification)
    }
}
