/*
 * Fork (Matrix Chat): the "Open chat" row of the member sheet. See docs/chagai/OPEN-CHAT.md.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 */

package io.element.android.features.roommembermoderation.impl.chagai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roommembermoderation.impl.R
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.chagai.ExistingChat
import io.element.android.libraries.matrix.api.chagai.ExistingChatFinder
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What the "Open chat" row shows. */
sealed interface OpenChatState {
    /** No row (the member is me). */
    data object Hidden : OpenChatState

    /** Still looking: the row is there but cannot be tapped yet. */
    data object Searching : OpenChatState

    /** The existing chat: a tap opens it. */
    data class Found(val roomId: RoomId) : OpenChatState

    /** There is no chat with this person. Nothing is created. */
    data object NotFound : OpenChatState

    /** Could not look (offline). */
    data object Failed : OpenChatState
}

/** Starts the lookup when the sheet opens for a member and drops it when the sheet closes. */
class OpenChatLookup(
    private val scope: CoroutineScope,
    private val me: SessionId,
    private val finder: ExistingChatFinder,
) {
    val state: MutableState<OpenChatState> = mutableStateOf(OpenChatState.Hidden)
    private var job: Job? = null

    fun lookFor(userId: UserId) {
        job?.cancel()
        if (userId == me) {
            state.value = OpenChatState.Hidden
            return
        }
        state.value = OpenChatState.Searching
        // Undispatched: an answer that is already known (remembered) shows at once, without a "looking" flash.
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            state.value = when (val result = finder.find(userId)) {
                is ExistingChat.Found -> OpenChatState.Found(result.roomId)
                ExistingChat.None -> OpenChatState.NotFound
                ExistingChat.Unknown -> OpenChatState.Failed
            }
        }
    }

    fun reset() {
        job?.cancel()
        job = null
        state.value = OpenChatState.Hidden
    }
}

@Composable
internal fun OpenChatRow(
    state: OpenChatState,
    onOpen: (RoomId) -> Unit,
) {
    val label = when (state) {
        OpenChatState.Hidden -> return
        OpenChatState.Searching -> R.string.chagai_member_open_chat_searching
        is OpenChatState.Found -> R.string.chagai_member_open_chat
        OpenChatState.NotFound -> R.string.chagai_member_open_chat_none
        OpenChatState.Failed -> R.string.chagai_member_open_chat_failed
    }
    ListItem(
        content = { Text(stringResource(label)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Chat())),
        onClick = { (state as? OpenChatState.Found)?.let { onOpen(it.roomId) } },
        enabled = state is OpenChatState.Found,
    )
}
