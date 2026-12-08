/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import io.element.android.features.transcribetranslate.api.model.CinnyTranslationConfig
import io.element.android.features.transcribetranslate.api.model.TranslationResult
import io.element.android.features.transcribetranslate.api.model.TtLanguages
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Fork (Matrix Chat, chagai.22): "Translate ⌄" under a text message, like his Cinny's
 * `MessageTranslation.tsx` — tap = translate into his preferred language, ⌄ = pick another (and
 * switch "Auto-translate this chat"). The translation appears in a grey box below, only on this
 * phone; nothing is ever sent to the chat.
 *
 * In an auto-translated chat (his setting, shared with Cinny) other people's messages translate by
 * themselves; one that already is in the target language stays quiet.
 *
 * chagai.36 — the row is **off by default**: it shows only in a chat whose switch "Show Translate
 * button in this chat" is on, and there only under a message that is surely in a language he does
 * not read ([InlineTranslateRule]; checked on the phone, off the main thread, once per message).
 * A translation that is showing keeps its row; long-press → Translate always works.
 *
 * Renders nothing when the feature is unavailable (not signed in on chagai.website).
 */
@Composable
fun MessageTranslationView(
    roomId: String,
    eventId: String,
    body: String,
    isMine: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!TtHook.isAvailable || body.isBlank()) return
    val context = LocalContext.current
    remember { TtRepository.init(context) }
    val prefs by remember { TtSettings.get(context) }.state.collectAsState()
    val config by TtRepository.config.collectAsState()
    val effective = remember(config, roomId) { config.resolve(roomId) }
    val requested by TtHook.openTranslations.collectAsState()
    val requestedFromSheet = requested.containsKey(eventId)
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        TtRepository.refreshConfig()
        TtRepository.refreshReadLanguages()
    }
    // chagai.36: the button is off unless this chat's switch is on AND the message is surely in a
    // language he does not read. The switch is re-read while the chat is open (Cinny may change it).
    val inlineRooms by TtRepository.inlineRooms.collectAsState()
    val switchOn = inlineRooms[roomId] == true
    val readLanguages by TtRepository.readLanguages.collectAsState()
    LaunchedEffect(roomId) { TtRepository.keepRoomInlineFresh(roomId) }
    val detection by produceState(LanguageDetections.cached(eventId, body), eventId, body, switchOn) {
        value = LanguageDetections.cached(eventId, body) ?: if (switchOn) LanguageDetections.detect(eventId, body) else null
    }

    val state = remember(eventId) { TranslationUi(eventId) }

    // Auto-translate (never one's own messages: no point translating what you just wrote).
    val auto = effective.auto && !isMine
    LaunchedEffect(eventId, auto, effective.targetLang) {
        if (auto && !state.dismissed) state.run(body, effective.targetLang, quiet = prefs.hideSameLanguage)
    }
    // A manual "Translate" (chip, ⌄ or the long-press sheet). Kept in TtHook so it survives the
    // row scrolling out of view and back.
    val requestedLang = requested[eventId]
    LaunchedEffect(eventId, requestedFromSheet, requestedLang, effective.targetLang) {
        if (requestedFromSheet) {
            state.dismissed = false
            state.run(body, requestedLang ?: effective.targetLang, quiet = false)
        }
    }

    val showRow = InlineTranslateRule.showRow(
        button = InlineTranslateRule.showButton(switchOn, detection, readLanguages),
        translationShowing = state.visible || state.loading || state.error != null,
        askedFromMenu = requestedFromSheet,
    )
    if (!showRow) return

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        state.TranslationBody()
        Row(verticalAlignment = Alignment.CenterVertically) {
            TtChip(
                text = stringResource(if (state.visible) R.string.chagai_tt_translate_hide else R.string.chagai_tt_translate),
                icon = CompoundIcons.Translate(),
                loading = state.loading,
                onClick = {
                    if (state.visible) {
                        state.hide()
                        TtHook.closeTranslation(eventId)
                    } else {
                        TtHook.requestTranslation(eventId)
                    }
                },
            )
            TtLanguageChevron(
                selected = state.shownLang ?: effective.targetLang,
                onPick = { lang -> TtHook.requestTranslation(eventId, lang) },
                extra = { close ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chagai_tt_auto_this_chat) + if (effective.auto) "  ✓" else "") },
                        onClick = {
                            close()
                            scope.launch {
                                TtRepository.editConfig {
                                    it.withRoom(roomId, CinnyTranslationConfig.RoomTranslation(auto = !effective.auto, targetLang = effective.targetLang))
                                }
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chagai_tt_button_this_chat) + if (switchOn) "  ✓" else "") },
                        onClick = {
                            close()
                            scope.launch { TtRepository.setRoomInline(roomId, !switchOn) }
                        },
                    )
                },
            )
        }
    }
}

/** One translation's state; also used for a transcript's translation. */
internal class TranslationUi(private val key: String) {
    var result by mutableStateOf<TranslationResult?>(null)
    var shownLang by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var visible by mutableStateOf(false)

    /** The user hid an automatic translation: don't bring it back on recomposition. */
    var dismissed = false

    suspend fun run(text: String, lang: String, quiet: Boolean) {
        TtRepository.cachedTranslation(key, lang)?.let {
            show(it, lang, quiet)
            return
        }
        loading = true
        error = null
        try {
            show(TtRepository.translate(key, text, lang), lang, quiet)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!quiet) error = e.shortReason()
        } finally {
            loading = false
        }
    }

    private fun show(r: TranslationResult, lang: String, quiet: Boolean) {
        result = r
        shownLang = lang
        error = null
        // Quiet (automatic) runs don't show "already in English" under every English message.
        visible = !(quiet && (r.isSameLanguage || !r.ok))
    }

    fun hide() {
        visible = false
        dismissed = true
    }

    @Composable
    fun TranslationBody() {
        val r = result
        if (visible && r != null) {
            val header = buildString {
                append(stringResource(R.string.chagai_tt_translation_header, TtLanguages.label(r.target)))
                if (r.detectedSource.isNotBlank() && r.detectedSource != r.target) {
                    append(" · ").append(stringResource(R.string.chagai_tt_translation_from, TtLanguages.name(r.detectedSource)))
                }
                if (r.isSameLanguage) append(" · ").append(stringResource(R.string.chagai_tt_translation_same))
            }
            TtBox(header = header, text = r.translated)
        }
        error?.let { TtNote(stringResource(R.string.chagai_tt_translation_error, it), critical = true) }
    }
}
