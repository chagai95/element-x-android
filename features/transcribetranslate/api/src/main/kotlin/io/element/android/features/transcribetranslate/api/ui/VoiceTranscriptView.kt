/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.transcribetranslate.api.R
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import io.element.android.features.transcribetranslate.api.TtSettings
import io.element.android.features.transcribetranslate.api.detect.InlineTranslateRule
import io.element.android.features.transcribetranslate.api.detect.LanguageDetections
import io.element.android.features.transcribetranslate.api.model.Transcript
import io.element.android.features.transcribetranslate.api.model.TranscriptFlow
import io.element.android.features.transcribetranslate.api.model.TranscriptOrigin
import io.element.android.features.transcribetranslate.api.model.TranscriptStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fork (Matrix Chat, chagai.22): the transcript of a voice (or audio) message, shown under it —
 * his Cinny's 🎤 popover (`TranscribeButton.tsx`), made for a phone:
 *
 * - **No tap needed** when his server already transcribed the note automatically (it usually
 *   has): the lookup is a few milliseconds and the text simply appears (Settings can turn this
 *   off; then it is one tap on "Transcript").
 * - Otherwise "Transcript" asks the server, which transcribes it on the spot with local Whisper.
 * - A draft is swapped for the better version while you look (poll every 5 s for 2 min).
 * - Copy, Hide — and Translate ⌄ (the transcript into any of his languages) when this chat's
 *   "Show Translate button" switch is on and the transcript is surely in a language he does not
 *   read (chagai.36). Long-press → Translate always translates the transcript.
 *
 * Shown only on this phone — nothing is ever posted to the chat. The text is untrusted content and
 * is shown as plain text only.
 */
@Composable
fun VoiceTranscriptView(
    roomId: String,
    eventId: String,
    mxcUrl: String?,
    mediaJson: String?,
    modifier: Modifier = Modifier,
) {
    if (!TtHook.isAvailable) return
    val context = LocalContext.current
    remember { TtRepository.init(context) }
    val prefs by remember { TtSettings.get(context) }.state.collectAsState()
    val requested by TtHook.openTranscripts.collectAsState()
    val scope = rememberCoroutineScope()
    val flow = remember { TranscriptFlow() }

    var transcript by remember(eventId) { mutableStateOf(TtRepository.cachedTranscript(eventId)) }
    var phase by remember(eventId) { mutableStateOf(Phase.Idle) }
    var error by remember(eventId) { mutableStateOf<String?>(null) }
    var polling by remember(eventId) { mutableStateOf(false) }
    // Hidden by the user; survives scrolling (saveable inside the timeline's lazy list).
    var hidden by rememberSaveable(eventId) { mutableStateOf(false) }
    var showAll by rememberSaveable(eventId) { mutableStateOf(false) }
    var copied by remember(eventId) { mutableStateOf(false) }
    val job = remember(eventId) { mutableStateOf<Job?>(null) }
    val translation = remember(eventId) { TranslationUi("transcript:$eventId") }

    fun keepPolling(start: Transcript) {
        if (start.status != TranscriptStatus.Improving && start.status != TranscriptStatus.Pending) return
        scope.launch {
            polling = true
            try {
                flow.pollForBetter(start, poll = { TtRepository.lookupTranscript(roomId, eventId) }, onUpdate = { transcript = it })
            } finally {
                polling = false
            }
        }
    }

    /** Ask for it properly: lookup first on the server, local Whisper when nothing is stored. */
    fun request() {
        if (job.value?.isActive == true) return
        hidden = false
        error = null
        job.value = scope.launch {
            phase = Phase.Looking
            val slow = launch {
                delay(SLOW_AFTER_MS)
                phase = Phase.Transcribing
            }
            try {
                val first = TtRepository.requestTranscript(roomId, eventId, mxcUrl, mediaJson, prefs.transcribeLanguage.ifBlank { null })
                slow.cancel()
                transcript = first
                phase = Phase.Idle
                keepPolling(first)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                slow.cancel()
                phase = Phase.Idle
                error = e.shortReason()
            }
        }
    }

    // Peek: the server's automatic transcript, without ever making it transcribe.
    LaunchedEffect(eventId, prefs.autoShowTranscripts) {
        val cached = transcript
        if (cached != null) {
            keepPolling(cached)
        } else if (prefs.autoShowTranscripts) {
            runCatching { TtRepository.lookupTranscript(roomId, eventId) }.onSuccess {
                if (it.hasText || it.status == TranscriptStatus.Pending || it.status == TranscriptStatus.Skipped) transcript = it
                keepPolling(it)
            }
        }
    }
    // The long-press sheet's "Show transcript".
    val fromSheet = eventId in requested
    LaunchedEffect(eventId, fromSheet) {
        if (fromSheet) {
            hidden = false
            if (transcript?.hasText != true) request()
        }
    }

    // chagai.36: "Translate" for the transcript — asked for with the chip, the ⌄ or the long-press
    // menu. Kept in TtHook, so a translation that is showing survives scrolling away and back.
    val translateRequests by TtHook.openTranslations.collectAsState()
    val translateAsked = translateRequests.containsKey(eventId)
    val translateLang = translateRequests[eventId]
    val transcriptText = transcript?.takeIf { it.hasText }?.text
    LaunchedEffect(eventId, translateAsked, translateLang, transcriptText) {
        if (!translateAsked) return@LaunchedEffect
        hidden = false
        if (transcriptText == null) {
            request()
        } else {
            TtRepository.refreshConfig()
            translation.dismissed = false
            translation.run(transcriptText, translateLang ?: TtRepository.config.value.resolve(roomId).targetLang, quiet = false)
        }
    }
    // The Translate chip in the transcript's row follows the same rule as under a text message:
    // this chat's switch on AND the transcript surely in a language he does not read.
    val inlineRooms by TtRepository.inlineRooms.collectAsState()
    val switchOn = inlineRooms[roomId] == true
    val readLanguages by TtRepository.readLanguages.collectAsState()
    LaunchedEffect(roomId) {
        TtRepository.refreshReadLanguages()
        TtRepository.keepRoomInlineFresh(roomId)
    }
    val detectionId = "transcript:$eventId"
    val detection by produceState(transcriptText?.let { LanguageDetections.cached(detectionId, it) }, eventId, transcriptText, switchOn) {
        value = transcriptText?.let { LanguageDetections.cached(detectionId, it) ?: if (switchOn) LanguageDetections.detect(detectionId, it) else null }
    }
    val showTranslate = translation.visible || translation.loading || translation.error != null ||
        InlineTranslateRule.showButton(switchOn, detection, readLanguages)

    val t = transcript
    val busy = phase != Phase.Idle
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when {
            busy -> TtChip(
                text = stringResource(if (phase == Phase.Looking) R.string.chagai_tt_transcript_looking else R.string.chagai_tt_transcript_transcribing),
                onClick = {},
                loading = true,
            )
            hidden || t == null || (!t.hasText && t.status != TranscriptStatus.Pending && t.status != TranscriptStatus.Skipped) -> {
                if (t != null && t.status == TranscriptStatus.Done && !t.hasText && !hidden) {
                    TtNote(stringResource(R.string.chagai_tt_transcript_empty), Modifier.padding(horizontal = 6.dp))
                }
                TtChip(
                    text = stringResource(R.string.chagai_tt_transcript_show),
                    icon = CompoundIcons.Chat(),
                    onClick = {
                        hidden = false
                        if (t?.hasText == true) TtHook.requestTranscript(eventId) else request()
                    },
                )
            }
            !t.hasText && t.status == TranscriptStatus.Pending -> Row(verticalAlignment = Alignment.CenterVertically) {
                TtChip(text = stringResource(R.string.chagai_tt_transcript_pending), onClick = {}, loading = polling)
            }
            !t.hasText && t.status == TranscriptStatus.Skipped -> Row(verticalAlignment = Alignment.CenterVertically) {
                TtNote(stringResource(R.string.chagai_tt_transcript_skipped), Modifier.padding(start = 6.dp))
                TtChip(text = stringResource(R.string.chagai_tt_transcript_transcribe_now), icon = CompoundIcons.Chat(), onClick = { request() })
            }
            else -> {
                val long = t.text.length > LONG_TEXT
                TtBox(
                    header = stringResource(R.string.chagai_tt_transcript),
                    text = t.text,
                    maxLines = if (long && !showAll) COLLAPSED_LINES else Int.MAX_VALUE,
                    footer = {
                        TtNote(originLine(t))
                        if (t.status == TranscriptStatus.Improving) {
                            TtNote(stringResource(if (polling) R.string.chagai_tt_draft_polling else R.string.chagai_tt_draft))
                        }
                    },
                )
                translation.TranslationBody()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (long) {
                        TtChip(text = stringResource(if (showAll) R.string.chagai_tt_less else R.string.chagai_tt_more), onClick = { showAll = !showAll })
                    }
                    TtChip(
                        text = stringResource(if (copied) R.string.chagai_tt_copied else R.string.chagai_tt_copy),
                        icon = CompoundIcons.Copy(),
                        onClick = {
                            copyToClipboard(context, t.text)
                            copied = true
                        },
                    )
                    if (showTranslate) {
                        TtChip(
                            text = stringResource(if (translation.visible) R.string.chagai_tt_translate_hide else R.string.chagai_tt_translate),
                            icon = CompoundIcons.Translate(),
                            loading = translation.loading,
                            onClick = {
                                if (translation.visible) {
                                    translation.hide()
                                    TtHook.closeTranslation(eventId)
                                } else {
                                    TtHook.requestTranslation(eventId)
                                }
                            },
                        )
                        TtLanguageChevron(
                            selected = translation.shownLang,
                            onPick = { lang -> TtHook.requestTranslation(eventId, lang) },
                        )
                    }
                    TtChip(
                        text = stringResource(R.string.chagai_tt_transcript_hide),
                        onClick = {
                            hidden = true
                            TtHook.closeTranscript(eventId)
                        },
                    )
                }
            }
        }
        error?.let { msg ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                TtNote(stringResource(R.string.chagai_tt_transcript_error, msg), Modifier.padding(start = 6.dp), critical = true)
                TtChip(text = stringResource(R.string.chagai_tt_retry), onClick = { request() })
            }
        }
    }
}

@Composable
private fun originLine(t: Transcript): String {
    val o = TranscriptOrigin.of(t)
    val parts = mutableListOf(
        stringResource(
            when (o.kind) {
                TranscriptOrigin.Kind.Automatic -> R.string.chagai_tt_origin_automatic
                TranscriptOrigin.Kind.EarlierInApp -> R.string.chagai_tt_origin_earlier
                TranscriptOrigin.Kind.JustNow -> R.string.chagai_tt_origin_now
            }
        )
    )
    o.model?.let { parts += it }
    if (o.polished) parts += stringResource(R.string.chagai_tt_origin_polished)
    o.ts?.let { parts += DateUtils.getRelativeTimeSpanString(it).toString() }
    return parts.joinToString(" · ")
}

private enum class Phase { Idle, Looking, Transcribing }

private const val SLOW_AFTER_MS = 1_500L
private const val LONG_TEXT = 600
private const val COLLAPSED_LINES = 8
