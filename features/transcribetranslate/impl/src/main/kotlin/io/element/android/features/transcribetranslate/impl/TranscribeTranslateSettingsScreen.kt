/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.impl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import io.element.android.features.transcribetranslate.api.TtSettings
import io.element.android.features.transcribetranslate.api.model.TtLanguages
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import kotlinx.coroutines.launch

/**
 * Settings → "Transcription & translation".
 *
 * The phone-only switches live in [TtSettings]; the preferred language, "auto-translate every
 * chat" and the per-chat choices are the account data his Cinny uses, so they are the same there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranscribeTranslateSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { TtSettings.get(context) }
    val prefs by settings.state.collectAsState()
    val config by TtRepository.config.collectAsState()
    val scope = rememberCoroutineScope()
    var check by remember { mutableStateOf<String?>(null) }
    var cleared by remember { mutableStateOf(false) }
    val available = TtHook.isAvailable
    val readLanguages by TtRepository.readLanguages.collectAsState()
    LaunchedEffect(Unit) {
        TtRepository.init(context)
        TtRepository.refreshConfig(maxAgeMs = 0)
        TtRepository.refreshReadLanguages(maxAgeMs = 0)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                titleStr = stringResource(R.string.chagai_tt_settings_title),
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            if (!available) {
                Note(stringResource(R.string.chagai_tt_settings_unavailable))
            }

            // --- Voice messages -------------------------------------------------------------
            ListSectionHeader(title = stringResource(R.string.chagai_tt_settings_voice_header), hasDivider = false)
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_settings_auto_show)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_settings_auto_show_description)) },
                trailingContent = ListItemContent.Switch(checked = prefs.autoShowTranscripts),
                onClick = { settings.update { it.copy(autoShowTranscripts = !it.autoShowTranscripts) } },
            )
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_settings_notifications)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_settings_notifications_description)) },
                trailingContent = ListItemContent.Switch(checked = prefs.notificationTranscripts),
                onClick = { settings.update { it.copy(notificationTranscripts = !it.notificationTranscripts) } },
            )
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_settings_chat_list)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_settings_chat_list_description)) },
                trailingContent = ListItemContent.Switch(checked = prefs.chatListTranscripts),
                onClick = { settings.update { it.copy(chatListTranscripts = !it.chatListTranscripts) } },
            )
            LanguageRow(
                title = stringResource(R.string.chagai_tt_settings_transcribe_language),
                description = stringResource(R.string.chagai_tt_settings_transcribe_language_description),
                value = prefs.transcribeLanguage,
                options = TtLanguages.transcription,
                onPick = { code -> settings.update { it.copy(transcribeLanguage = code) } },
            )

            // --- Translation (shared with Cinny) ---------------------------------------------
            ListSectionHeader(
                title = stringResource(R.string.chagai_tt_settings_translate_header),
                hasDivider = true,
                description = { Text(stringResource(R.string.chagai_tt_settings_shared), style = ElementTheme.typography.fontBodySmRegular) },
            )
            LanguageRow(
                title = stringResource(R.string.chagai_tt_settings_target),
                description = stringResource(R.string.chagai_tt_settings_target_description),
                value = config.globalTargetLang,
                options = TtLanguages.translation,
                enabled = available,
                onPick = { code -> scope.launch { TtRepository.editConfig { it.copy(globalTargetLang = code) } } },
            )
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_settings_global_auto)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_settings_global_auto_description)) },
                trailingContent = ListItemContent.Switch(checked = config.globalAuto, enabled = available),
                enabled = available,
                onClick = { scope.launch { TtRepository.editConfig { it.copy(globalAuto = !it.globalAuto) } } },
            )
            val overrides = config.rooms.count { it.value.auto != null }
            if (overrides > 0) {
                ListItem(
                    content = { Text(stringResource(R.string.chagai_tt_settings_reset_rooms, overrides)) },
                    supportingContent = { Text(stringResource(R.string.chagai_tt_settings_reset_rooms_description)) },
                    enabled = available,
                    onClick = { scope.launch { TtRepository.editConfig { it.copy(rooms = emptyMap()) } } },
                )
            }
            // chagai.36: the Translate button is per chat now; here only the languages he reads.
            ReadLanguagesRow(
                selected = readLanguages,
                enabled = available,
                onChange = { next -> scope.launch { TtRepository.setReadLanguages(next) } },
            )
            Note(stringResource(R.string.chagai_tt_settings_button_note))
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_settings_hide_same)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_settings_hide_same_description)) },
                trailingContent = ListItemContent.Switch(checked = prefs.hideSameLanguage),
                onClick = { settings.update { it.copy(hideSameLanguage = !it.hideSameLanguage) } },
            )

            // --- Server ---------------------------------------------------------------------
            ListSectionHeader(title = stringResource(R.string.chagai_tt_settings_server_header), hasDivider = true)
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_settings_check)) },
                supportingContent = { Text(check ?: stringResource(R.string.chagai_tt_settings_check_description)) },
                enabled = available,
                onClick = {
                    check = context.getString(R.string.chagai_tt_settings_checking)
                    scope.launch {
                        val (tl, tr) = TtRepository.api.check()
                        fun ok(b: Boolean) = context.getString(if (b) R.string.chagai_tt_settings_ok else R.string.chagai_tt_settings_not_ok)
                        check = context.getString(R.string.chagai_tt_settings_check_result, ok(tr), ok(tl))
                    }
                },
            )
            ListItem(
                content = { Text(stringResource(if (cleared) R.string.chagai_tt_settings_cleared else R.string.chagai_tt_settings_clear)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_settings_clear_description)) },
                onClick = {
                    scope.launch {
                        TtRepository.clearCache()
                        cleared = true
                    }
                },
            )
            Note(stringResource(R.string.chagai_tt_settings_privacy))
        }
    }
}

@Composable
private fun LanguageRow(
    title: String,
    description: String,
    value: String,
    options: List<TtLanguages.Language>,
    onPick: (String) -> Unit,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListItem(
            content = { Text(title) },
            supportingContent = { Text(description) },
            trailingContent = ListItemContent.Text(options.firstOrNull { it.code == value }?.let { "${it.flag} ${it.name}" } ?: value),
            enabled = enabled,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { lang ->
                DropdownMenuItem(
                    text = { Text("${lang.flag}  ${lang.name}" + if (lang.code == value) "  ✓" else "") },
                    onClick = {
                        open = false
                        onPick(lang.code)
                    },
                )
            }
        }
    }
}

/**
 * chagai.36: "Languages I read" — tap opens the list, each language a checkbox (multi-select).
 * A code set elsewhere (Cinny) that is not in our list is shown and kept.
 */
@Composable
private fun ReadLanguagesRow(
    selected: List<String>,
    enabled: Boolean,
    onChange: (List<String>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val options = TtLanguages.reading + selected.filter { code -> TtLanguages.reading.none { it.code == code } }
        .map { TtLanguages.Language(it, TtLanguages.name(it), TtLanguages.flag(it)) }
    ListItem(
        content = { Text(stringResource(R.string.chagai_tt_settings_read_languages)) },
        supportingContent = {
            Text(
                selected.joinToString(", ") { TtLanguages.name(it) }.ifBlank { stringResource(R.string.chagai_tt_settings_read_languages_none) } +
                    "\n" + stringResource(R.string.chagai_tt_settings_read_languages_description)
            )
        },
        enabled = enabled,
        onClick = { open = !open },
    )
    if (open) {
        options.forEach { lang ->
            val checked = lang.code in selected
            ListItem(
                content = { Text("${lang.flag}  ${lang.name}") },
                trailingContent = ListItemContent.Checkbox(checked = checked, enabled = enabled),
                enabled = enabled,
                onClick = { onChange(if (checked) selected - lang.code else selected + lang.code) },
            )
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}
