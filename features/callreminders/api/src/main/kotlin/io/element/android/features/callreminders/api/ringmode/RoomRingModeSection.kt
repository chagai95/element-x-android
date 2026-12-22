/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.api.ringmode

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.callreminders.api.R
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * "Notify / Ring like a call" and "Never ring for calls here" for one chat, shown at the bottom of the room's notification
 * settings.
 *
 * Self-contained (reads and writes [RoomRingModes] itself) so the upstream screen needs exactly
 * one call to show it and nothing in its presenter, state or tests changes — which keeps upstream
 * merges of that screen trivial.
 *
 * [isWebsiteRoom] only changes the wording: in the website's callbot chat the choice reads as
 * what it means there, "Website visitors".
 */
@Composable
fun RoomRingModeSection(
    roomId: String,
    isWebsiteRoom: Boolean,
    modifier: Modifier = Modifier,
) {
    if (LocalInspectionMode.current) {
        RoomRingModeSectionContent(
            ringLikeACall = true,
            isWebsiteRoom = isWebsiteRoom,
            neverRingForCalls = false,
            onSelect = {},
            onNeverRingForCalls = {},
            modifier = modifier,
        )
        return
    }
    val context = LocalContext.current
    val modes = remember(context) { RoomRingModes.get(context) }
    val rooms by modes.ringingRooms.collectAsState()
    val neverRingRooms by modes.neverRingCallRooms.collectAsState()
    RoomRingModeSectionContent(
        ringLikeACall = roomId in rooms,
        isWebsiteRoom = isWebsiteRoom,
        neverRingForCalls = roomId in neverRingRooms,
        onSelect = { modes.setRingLikeACall(roomId, it) },
        onNeverRingForCalls = { modes.setNeverRingForCalls(roomId, it) },
        modifier = modifier,
    )
}

@Composable
private fun RoomRingModeSectionContent(
    ringLikeACall: Boolean,
    isWebsiteRoom: Boolean,
    neverRingForCalls: Boolean,
    onSelect: (Boolean) -> Unit,
    onNeverRingForCalls: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    PreferenceCategory(
        modifier = modifier,
        title = stringResource(if (isWebsiteRoom) R.string.room_ring_mode_title_website else R.string.room_ring_mode_title),
    ) {
        ListItem(
            content = { Text(stringResource(R.string.room_ring_mode_notify)) },
            supportingContent = { Text(stringResource(R.string.room_ring_mode_notify_description)) },
            trailingContent = ListItemContent.RadioButton(selected = !ringLikeACall),
            onClick = { onSelect(false) },
        )
        ListItem(
            content = { Text(stringResource(R.string.room_ring_mode_ring)) },
            supportingContent = {
                Text(
                    stringResource(
                        if (isWebsiteRoom) R.string.room_ring_mode_ring_description_website else R.string.room_ring_mode_ring_description,
                        RoomRingModes.RING_SECONDS,
                    )
                )
            },
            trailingContent = ListItemContent.RadioButton(selected = ringLikeACall),
            onClick = { onSelect(true) },
        )
        // chagai.52: a bridge's "Incoming call" notice in this chat never rings (a normal notification only).
        ListItem(
            content = { Text(stringResource(R.string.room_ring_mode_never_ring_calls)) },
            supportingContent = { Text(stringResource(R.string.room_ring_mode_never_ring_calls_description)) },
            trailingContent = ListItemContent.Switch(checked = neverRingForCalls),
            onClick = { onNeverRingForCalls(!neverRingForCalls) },
        )
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.room_ring_mode_footnote),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun RoomRingModeSectionPreview() = ElementPreview {
    Column {
        RoomRingModeSectionContent(ringLikeACall = true, isWebsiteRoom = true, neverRingForCalls = false, onSelect = {}, onNeverRingForCalls = {})
        RoomRingModeSectionContent(ringLikeACall = false, isWebsiteRoom = false, neverRingForCalls = true, onSelect = {}, onNeverRingForCalls = {})
    }
}
