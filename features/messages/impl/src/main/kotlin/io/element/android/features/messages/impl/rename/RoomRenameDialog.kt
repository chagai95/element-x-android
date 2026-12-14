/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.rename

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import kotlinx.coroutines.launch

/** Fork (Matrix Chat): the Rename dialog behind the pencil in the chat's top bar. */
@Composable
internal fun RoomRenameDialog(
    roomId: String,
    currentName: String?,
    onDismiss: () -> Unit,
) {
    val renamer = remember { RoomRenamer() }
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<RoomRenamer.Step?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var groupNote by remember { mutableStateOf(false) }
    LaunchedEffect(roomId) { groupNote = renamer.bridgedGroupNote(roomId) }

    val status = when (step) {
        RoomRenamer.Step.ASKING_BRIDGE -> "Asking the bridge for rights…"
        RoomRenamer.Step.WAITING_BRIDGE -> "Waiting for the bridge…"
        RoomRenamer.Step.SAVING -> "Saving…"
        null -> error ?: if (groupNote) "Bridged group: the new name may also show for everyone on the other app." else null
    }
    TextFieldDialog(
        title = "Rename chat",
        value = currentName,
        placeholder = "Chat name",
        submitText = "Save",
        supportingText = status,
        onDismissRequest = { if (step == null) onDismiss() },
        onSubmit = { input ->
            val name = input.trim()
            if (step != null) return@TextFieldDialog
            if (name.isEmpty() || name == currentName) {
                onDismiss()
                return@TextFieldDialog
            }
            error = null
            scope.launch {
                try {
                    renamer.rename(roomId, name) { step = it }
                    step = null
                    onDismiss()
                } catch (e: java.io.IOException) {
                    step = null
                    error = e.message ?: "Could not rename the chat"
                }
            }
        },
    )
}
