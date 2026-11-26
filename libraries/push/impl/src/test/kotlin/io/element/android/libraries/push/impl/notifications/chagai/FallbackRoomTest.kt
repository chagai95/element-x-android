/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

class FallbackRoomTest {
    private val a = RoomId("!a:server")
    private val b = RoomId("!b:server")

    @Test
    fun `one chat - opens that chat`() {
        assertThat(FallbackRoom.merge(false, null, listOf(a))).isEqualTo(a.value)
        assertThat(FallbackRoom.merge(false, null, listOf(a, a))).isEqualTo(a.value)
        assertThat(FallbackRoom.merge(true, a.value, listOf(a))).isEqualTo(a.value)
    }

    @Test
    fun `two chats - chat list`() {
        assertThat(FallbackRoom.merge(false, null, listOf(a, b))).isEqualTo(FallbackRoom.MIXED)
        assertThat(FallbackRoom.merge(true, a.value, listOf(b))).isEqualTo(FallbackRoom.MIXED)
        assertThat(FallbackRoom.merge(true, FallbackRoom.MIXED, listOf(a))).isEqualTo(FallbackRoom.MIXED)
    }

    @Test
    fun `an older notification without the room, or no room at all - chat list`() {
        assertThat(FallbackRoom.merge(true, null, listOf(a))).isEqualTo(FallbackRoom.MIXED)
        assertThat(FallbackRoom.merge(false, null, emptyList())).isEqualTo(FallbackRoom.MIXED)
    }
}
