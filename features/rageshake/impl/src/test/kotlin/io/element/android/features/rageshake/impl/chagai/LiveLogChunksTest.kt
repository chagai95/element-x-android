/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.impl.chagai

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

class LiveLogChunksTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `sends only complete lines after the offset`() {
        val f = tmp.newFile("logs.2026-11-22-14.log").apply { writeText("one\ntwo\nthr") }
        val c = LiveLogChunks.next(f, 0)!!
        assertThat(String(c.bytes)).isEqualTo("one\ntwo\n")
        assertThat(c.to).isEqualTo(8)
        // Nothing new until the line is complete.
        assertThat(LiveLogChunks.next(f, c.to)).isNull()
        f.appendText("ee\n")
        assertThat(String(LiveLogChunks.next(f, c.to)!!.bytes)).isEqualTo("three\n")
    }

    @Test
    fun `respects the chunk cap and continues next time`() {
        val f = tmp.newFile("a.log").apply { writeText("aaaa\nbbbb\ncccc\n") }
        val first = LiveLogChunks.next(f, 0, maxChunk = 11)!!
        assertThat(String(first.bytes)).isEqualTo("aaaa\nbbbb\n")
        val second = LiveLogChunks.next(f, first.to, maxChunk = 11)!!
        assertThat(String(second.bytes)).isEqualTo("cccc\n")
    }

    @Test
    fun `a single line longer than a chunk still moves on`() {
        val f = tmp.newFile("b.log").apply { writeText("x".repeat(20)) }
        val c = LiveLogChunks.next(f, 0, maxChunk = 8)!!
        assertThat(c.bytes.size).isEqualTo(8)
    }

    @Test
    fun `a file that shrank starts again`() {
        val f = tmp.newFile("c.log").apply { writeText("new\n") }
        assertThat(String(LiveLogChunks.next(f, 999)!!.bytes)).isEqualTo("new\n")
    }

    @Test
    fun `gzip round trip and day from the name`() {
        val gz = LiveLogChunks.gzip("hello\n".toByteArray())
        assertThat(GZIPInputStream(ByteArrayInputStream(gz)).readBytes().decodeToString()).isEqualTo("hello\n")
        assertThat(LiveLogChunks.dayOf("logs.2026-11-22-14.log")).isEqualTo("2026-11-22")
        assertThat(LiveLogChunks.dayOf("logcat.log")).isNull()
    }

    @Test
    fun `endpoint sits next to the bug report url`() {
        assertThat(LiveLogs.endpoint("https://mx.example/rageshake/s3cret/api/submit"))
            .isEqualTo("https://mx.example/rageshake/s3cret/api/applogs")
        assertThat(LiveLogs.endpoint("")).isNull()
        assertThat(LiveLogs.endpoint("https://rageshakes.element.io/api/other")).isNull()
    }
}
