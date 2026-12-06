/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import io.element.android.features.transcribetranslate.api.TtSettings
import io.element.android.features.transcribetranslate.api.model.Transcript
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import timber.log.Timber

/**
 * Fork (Matrix Chat, chagai.33): the chat list's transcripts — the one engine of the app, wired to
 * his server and to the transcript cache the timeline and the notifications use ([TtRepository]).
 */
object ChatListTranscripts {
    private const val TAG = "ListTrace"

    @Volatile private var engine: ChatListTranscriptEngine? = null

    fun engine(context: Context): ChatListTranscriptEngine = engine ?: synchronized(this) {
        engine ?: create(context.applicationContext).also { engine = it }
    }

    /** Settings → "Clear saved transcripts and translations". */
    internal fun clear() {
        engine?.clear()
    }

    private fun create(context: Context): ChatListTranscriptEngine {
        TtRepository.init(context)
        val settings = TtSettings.get(context)
        return ChatListTranscriptEngine(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            source = object : ChatListTranscriptEngine.Source {
                // Only an account on his own server: its token is the only one ever sent.
                override fun available() = TtHook.isAvailable

                override fun enabled() = settings.state.value.chatListTranscripts

                override suspend fun recentEvents(roomId: String) =
                    TtRepository.api.recentMessageEvents(roomId, ChatListTranscriptRules.RESOLVE_LIMIT)

                // Lookup only: the list never makes the server transcribe.
                override suspend fun lookup(roomId: String, eventId: String): Transcript = TtRepository.lookupTranscript(roomId, eventId)

                override suspend fun cached(eventId: String): Transcript? = withContext(Dispatchers.IO) { TtRepository.cachedTranscript(eventId) }

                override suspend fun readSaved(key: String) = withContext(Dispatchers.IO) { TtRepository.chatListSaved(key)?.let(::parseSaved) }

                override suspend fun writeSaved(key: String, saved: ChatListTranscriptEngine.Saved) = withContext(Dispatchers.IO) {
                    TtRepository.saveChatList(key, saved.toJson())
                }
            },
            trace = { level, line ->
                when (level) {
                    ChatListTranscriptEngine.Level.Info -> Timber.tag(TAG).i(line)
                    ChatListTranscriptEngine.Level.Warning -> Timber.tag(TAG).w(line)
                }
            },
        )
    }

    internal fun ChatListTranscriptEngine.Saved.toJson(): String = JsonObject(
        buildMap {
            eventId?.let { put("event_id", JsonPrimitive(it)) }
            put("neg_until", JsonPrimitive(negativeUntil))
            reason?.let { put("reason", JsonPrimitive(it)) }
        }
    ).toString()

    internal fun parseSaved(json: String): ChatListTranscriptEngine.Saved? {
        val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        fun text(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return ChatListTranscriptEngine.Saved(
            eventId = text("event_id"),
            negativeUntil = (obj["neg_until"] as? JsonPrimitive)?.longOrNull ?: 0,
            reason = text("reason"),
        )
    }
}

/** What the row shows: the sender prefix as upstream made it, then "🎤 the text". */
fun ChatListVoice.previewWith(transcript: String): AnnotatedString = buildAnnotatedString {
    when (val p = prefix) {
        is AnnotatedString -> append(p)
        else -> append(p.toString())
    }
    append(ChatListTranscriptRules.text(kind, transcript, caption))
}

/**
 * Fork (Matrix Chat, chagai.33) — the ONE call in upstream's `RoomSummaryRow`: the row's preview,
 * with the transcript in place of "Voice message" when the latest message is a voice / audio /
 * video message and the phone or his server has its transcript.
 *
 * [voice] is null for every other row, and then this is a plain pass-through of [default]. The row
 * is drawn at once with [default]; the transcript replaces it when it is there. The fetch belongs to
 * the row's composition, so rows that are not on screen ask nothing, and a row stops asking when it
 * scrolls away or gets a newer message.
 */
@Composable
fun chatListPreviewWithTranscript(voice: ChatListVoice?, default: CharSequence?): CharSequence? {
    if (voice == null) return default
    val context = LocalContext.current
    val prefs by TtSettings.get(context).state.collectAsState()
    if (!prefs.chatListTranscripts) return default
    val engine = remember { ChatListTranscripts.engine(context) }
    // key(): a newer voice message in the same chat starts from nothing, never from the old one's text.
    return key(voice.key) {
        val shown by remember { engine.shownFor(voice.key) }.collectAsState(initial = engine.shown.value[voice.key])
        LaunchedEffect(Unit) { engine.watch(voice) }
        val text = shown?.text
        if (text == null) default else remember(voice, text) { voice.previewWith(text) }
    }
}
