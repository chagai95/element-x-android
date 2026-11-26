/*
 * Fork (Matrix Chat).
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 */

package io.element.android.libraries.matrix.test.chagai

import io.element.android.libraries.matrix.api.chagai.ExistingChat
import io.element.android.libraries.matrix.api.chagai.ExistingChatFinder
import io.element.android.libraries.matrix.api.core.UserId

class FakeExistingChatFinder(
    private val result: suspend (UserId) -> ExistingChat = { ExistingChat.None },
) : ExistingChatFinder {
    val asked = mutableListOf<UserId>()

    override suspend fun find(userId: UserId): ExistingChat {
        asked += userId
        return result(userId)
    }
}
