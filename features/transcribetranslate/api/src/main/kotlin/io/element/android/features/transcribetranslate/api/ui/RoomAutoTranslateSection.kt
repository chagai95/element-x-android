/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.transcribetranslate.api.R
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtRepository
import io.element.android.features.transcribetranslate.api.model.CinnyTranslationConfig
import io.element.android.features.transcribetranslate.api.model.TtLanguages
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.launch

/**
 * Fork (Matrix Chat, chagai.22): room details → "Translation" — his Cinny's
 * `RoomAutoTranslate.tsx`: auto-translate this chat (on/off, overriding the global setting), the
 * language this chat is translated into, and "Use global setting". Stored in the account data his
 * Cinny uses, so both apps show the same.
 *
 * chagai.36: first row = "Show Translate button in this chat" (room account data
 * `website.chagai.translate`, also shared with Cinny).
 */
@Composable
fun RoomAutoTranslateSection(roomId: String) {
    if (!TtHook.isAvailable) return
    val scope = rememberCoroutineScope()
    val config by TtRepository.config.collectAsState()
    LaunchedEffect(Unit) { TtRepository.refreshConfig(maxAgeMs = 0) }
    val effective = config.resolve(roomId)
    var langMenu by remember { mutableStateOf(false) }

    fun save(room: CinnyTranslationConfig.RoomTranslation?) {
        scope.launch { TtRepository.editConfig { it.withRoom(roomId, room) } }
    }

    // chagai.36: "Show Translate button in this chat" — off by default, shared with Cinny.
    val inlineRooms by TtRepository.inlineRooms.collectAsState()
    val readLanguages by TtRepository.readLanguages.collectAsState()
    val buttonOn = inlineRooms[roomId] == true
    LaunchedEffect(roomId) {
        TtRepository.refreshReadLanguages()
        TtRepository.refreshRoomInline(roomId, maxAgeMs = 0)
        TtRepository.keepRoomInlineFresh(roomId)
    }

    PreferenceCategory(title = stringResource(R.string.chagai_tt_room_section)) {
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Translate())),
            content = { Text(stringResource(R.string.chagai_tt_button_this_chat)) },
            supportingContent = {
                Text(
                    stringResource(
                        R.string.chagai_tt_button_this_chat_description,
                        readLanguages.joinToString(", ") { TtLanguages.name(it) }.ifBlank { "—" },
                    ) + " " + stringResource(R.string.chagai_tt_sync_note)
                )
            },
            trailingContent = ListItemContent.Switch(checked = buttonOn),
            onClick = { scope.launch { TtRepository.setRoomInline(roomId, !buttonOn) } },
        )
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Translate())),
            content = { Text(stringResource(R.string.chagai_tt_auto_this_chat)) },
            supportingContent = {
                Text(
                    stringResource(
                        when {
                            effective.isOverride -> R.string.chagai_tt_room_auto_override
                            effective.auto -> R.string.chagai_tt_room_auto_follows_on
                            else -> R.string.chagai_tt_room_auto_follows_off
                        }
                    ) + " " + stringResource(R.string.chagai_tt_sync_note)
                )
            },
            trailingContent = ListItemContent.Switch(checked = effective.auto),
            onClick = { save(CinnyTranslationConfig.RoomTranslation(auto = !effective.auto, targetLang = effective.targetLang)) },
        )
        Box {
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_room_target)) },
                trailingContent = ListItemContent.Text(TtLanguages.label(effective.targetLang)),
                onClick = { langMenu = true },
            )
            DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }) {
                TtLanguages.translation.forEach { lang ->
                    DropdownMenuItem(
                        text = { Text("${lang.flag}  ${lang.name}") },
                        onClick = {
                            langMenu = false
                            save(CinnyTranslationConfig.RoomTranslation(auto = effective.auto, targetLang = lang.code))
                        },
                    )
                }
            }
        }
        if (effective.isOverride) {
            ListItem(
                content = { Text(stringResource(R.string.chagai_tt_room_reset)) },
                supportingContent = { Text(stringResource(R.string.chagai_tt_room_reset_description)) },
                onClick = { save(null) },
            )
        }
    }
}
