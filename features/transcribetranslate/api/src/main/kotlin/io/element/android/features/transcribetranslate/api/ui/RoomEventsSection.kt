/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.transcribetranslate.api.R
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.roomevents.RoomEventsRepository
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.launch

/**
 * Fork (Matrix Chat, "hide room events"): room details → "Chat history" → "Show room events in
 * this chat". Off by default; room account data `website.chagai.timeline`, shared with Cinny.
 */
@Composable
fun RoomEventsSection(roomId: String) {
    if (!TtHook.isAvailable) return
    val context = LocalContext.current
    remember { RoomEventsRepository.init(context) }
    val scope = rememberCoroutineScope()
    val showRooms by RoomEventsRepository.showRooms.collectAsState()
    val on = showRooms[roomId] == true
    LaunchedEffect(roomId) {
        RoomEventsRepository.refresh(roomId, maxAgeMs = 0)
        RoomEventsRepository.keepFresh(roomId)
    }
    PreferenceCategory(title = stringResource(R.string.chagai_room_events_section)) {
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.History())),
            content = { Text(stringResource(R.string.chagai_room_events_show)) },
            supportingContent = { Text(stringResource(R.string.chagai_room_events_show_description)) },
            trailingContent = ListItemContent.Switch(checked = on),
            onClick = { scope.launch { RoomEventsRepository.set(roomId, !on) } },
        )
    }
}
