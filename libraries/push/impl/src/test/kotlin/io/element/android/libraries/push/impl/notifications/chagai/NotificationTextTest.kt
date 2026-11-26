/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NotificationTextTest {
    @Test
    fun `the exact bridge body becomes the short visible link`() {
        val body = "[https://www.instagram.com/reel/DgIrYCBjGmQ/](https://www.instagram.com/reel/DgIrYCBjGmQ/?id=4037667833378531728_981925837&is_sponsored=false&is_ineligible_for_clips_chaining=false)"
        assertThat(NotificationText.tidy(body)).isEqualTo("https://www.instagram.com/reel/DgIrYCBjGmQ/")
    }

    @Test
    fun `text around a markdown link is kept, an empty label shows the target`() {
        assertThat(NotificationText.tidy("look [this reel](https://example.org/a?b=1) now")).isEqualTo("look this reel now")
        assertThat(NotificationText.tidy("[](https://example.org/a)")).isEqualTo("https://example.org/a")
        assertThat(NotificationText.tidy("[a](https://x.org/1) and [b](<https://x.org/2>)")).isEqualTo("a and b")
    }

    @Test
    fun `plain text, bare links and non-web brackets are untouched`() {
        assertThat(NotificationText.tidy(null)).isNull()
        assertThat(NotificationText.tidy("hello")).isEqualTo("hello")
        assertThat(NotificationText.tidy("https://www.instagram.com/reel/abc/")).isEqualTo("https://www.instagram.com/reel/abc/")
        assertThat(NotificationText.tidy("[x] done (really)")).isEqualTo("[x] done (really)")
        assertThat(NotificationText.tidy("[note](not a link)")).isEqualTo("[note](not a link)")
        assertThat(NotificationText.tidy("array[0](arg)")).isEqualTo("array[0](arg)")
    }
}
