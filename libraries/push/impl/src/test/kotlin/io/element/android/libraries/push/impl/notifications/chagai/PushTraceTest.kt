/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.log.chagai.LiveLogHooks
import org.junit.After
import org.junit.Test

class PushTraceTest {
    private val asked = mutableListOf<String>()

    init {
        LiveLogHooks.onNotable = { asked += it }
    }

    @After
    fun tearDown() {
        LiveLogHooks.onNotable = {}
    }

    @Test
    fun `line format is greppable key=value`() {
        assertThat(PushTrace.line("received", "event" to "\$abc", "room" to "!r:x", "missing" to null))
            .isEqualTo("PUSHTRACE kind=received event=\$abc room=!r:x")
        assertThat(PushTrace.line("dropped", "reason" to "chat open \"now\"\nx"))
            .isEqualTo("PUSHTRACE kind=dropped reason=\"chat open 'now' x\"")
    }

    @Test
    fun `failures and drops ask for an upload, successes and badge pushes do not`() {
        PushTrace.result("\$e", "!r", resolved = true, comment = "Success - Push handled successfully", provider = "up")
        PushTrace.result(null, null, resolved = false, comment = "Invalid or ignored push data:\n{}", provider = "up")
        PushTrace.skipped("chat open on screen", "\$e", "!r")
        assertThat(asked).isEmpty()
        PushTrace.result("\$e", "!r", resolved = false, comment = "Unable to resolve event: Event not found", provider = "up")
        PushTrace.dropped("notifications switched off for this device")
        PushTrace.shown("tag", 1, "chan", appEnabled = false, channelImportance = 3)
        assertThat(asked).containsExactly("push-failed", "push-dropped", "notification-blocked").inOrder()
    }
}
