/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.topbars

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.messages.impl.SharedHistoryIcon
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.anAvatarData
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Fork (Matrix Chat): the pencil right of the chat name. */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessagesViewTopBarRenameTest : RobolectricTest() {
    @Test
    fun `pencil shows and opens rename, not room details`() = runAndroidComposeUiTest {
        ensureCalledOnce { onRename ->
            setSafeContent {
                MessagesViewTopBar(
                    roomName = "+41774560530",
                    roomAvatar = anAvatarData(name = "+41774560530", size = AvatarSize.TimelineRoom),
                    isTombstoned = false,
                    heroes = persistentListOf(),
                    dmUserIdentityState = null,
                    sharedHistoryIcon = SharedHistoryIcon.NONE,
                    dmUserStatus = null,
                    onRoomDetailsClick = EnsureNeverCalled(),
                    onBackClick = EnsureNeverCalled(),
                    onRenameClick = onRename,
                    menuActions = {},
                )
            }
            System.getenv("RENAME_SHOT")?.let { path ->
                runCatching {
                    val bmp = onRoot().captureToImage().asAndroidBitmap()
                    File(path).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            onNodeWithTag("chagai.rename.pencil").performClick()
        }
    }

    @Test
    fun `no pencil without a rename action`() = runAndroidComposeUiTest {
        setSafeContent {
            MessagesViewTopBar(
                roomName = "Anna",
                roomAvatar = anAvatarData(name = "Anna", size = AvatarSize.TimelineRoom),
                isTombstoned = false,
                heroes = persistentListOf(),
                dmUserIdentityState = null,
                sharedHistoryIcon = SharedHistoryIcon.NONE,
                dmUserStatus = null,
                onRoomDetailsClick = EnsureNeverCalled(),
                onBackClick = EnsureNeverCalled(),
                menuActions = {},
            )
        }
        onNodeWithTag("chagai.rename.pencil").assertDoesNotExist()
    }
}
