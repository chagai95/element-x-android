/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppReleaseTest {
    private val latest = """
        {"app":"Matrix Chat","version":"26.09.4-chagai.19","versionCode":20260923,"notes":"Reactions.",
         "artifacts":[{"abi":"arm64-v8a","url":"https://chagai.website/matrix-chat/x.apk","sha256":"ab","size":12}]}
    """.trimIndent()

    @Test
    fun `parses release json`() {
        val r = AppRelease.parse(latest)!!
        assertThat(r.version).isEqualTo("26.09.4-chagai.19")
        assertThat(r.shortName).isEqualTo("chagai.19")
        assertThat(r.versionCode).isEqualTo(20260923)
        assertThat(r.apkUrl).isEqualTo("https://chagai.website/matrix-chat/x.apk")
        assertThat(r.sha256).isEqualTo("ab")
        assertThat(r.size).isEqualTo(12)
        assertThat(r.notes).isEqualTo("Reactions.")
    }

    @Test
    fun `bad json is no release`() {
        assertThat(AppRelease.parse("nope")).isNull()
        assertThat(AppRelease.parse("""{"version":"x","versionCode":1,"artifacts":[]}""")).isNull()
    }

    @Test
    fun `installed code carries an abi digit`() {
        val r = AppRelease.parse(latest)!!
        assertThat(AppRelease.isNewer(r, installedVersionCode = 202609222)).isTrue() // chagai.18 arm64
        assertThat(AppRelease.isNewer(r, installedVersionCode = 202609232)).isFalse() // chagai.19 itself
        assertThat(AppRelease.isNewer(r, installedVersionCode = 202609242)).isFalse()
    }
}
