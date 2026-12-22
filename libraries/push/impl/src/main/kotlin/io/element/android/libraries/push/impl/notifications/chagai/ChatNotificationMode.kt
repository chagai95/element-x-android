/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * Fork (Matrix Chat, chagai.52): the notification mode **chosen for one chat** (Muted, Mentions and
 * keywords only, All messages), for the "ring like a call" decision — a bridge's call notice in a
 * muted chat must not ring (see `IncomingRingDecider` in callreminders/impl).
 *
 * Null when the chat follows the account default, or the answer is not there within
 * [TIMEOUT_MILLIS] — a ring must never wait on this; null means "ring as before".
 * The value is the upstream `RoomNotificationMode` name, the literal `IncomingRingReceiver` reads.
 */
fun interface ChatNotificationMode {
    suspend fun chosenMode(sessionId: SessionId, roomId: RoomId): String?
}

@ContributesBinding(AppScope::class)
class DefaultChatNotificationMode(
    private val matrixClientProvider: MatrixClientProvider,
) : ChatNotificationMode {
    override suspend fun chosenMode(sessionId: SessionId, roomId: RoomId): String? = withTimeoutOrNull(TIMEOUT_MILLIS) {
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return@withTimeoutOrNull null
        // isEncrypted / isOneToOne only pick the *default* rule, which is ignored here.
        client.notificationSettingsService.getRoomNotificationSettings(roomId, isEncrypted = false, isOneToOne = false)
            .onFailure { Timber.w(it, "Could not read the notification mode of %s", roomId) }
            .getOrNull()
            ?.takeUnless { it.isDefault }
            ?.mode
            ?.name
    }

    private companion object {
        const val TIMEOUT_MILLIS = 1_500L
    }
}
