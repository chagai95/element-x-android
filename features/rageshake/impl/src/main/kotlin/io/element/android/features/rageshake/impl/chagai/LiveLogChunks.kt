/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.impl.chagai

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPOutputStream

/**
 * Fork (Matrix Chat): which part of which log file still has to go to the server. The log files
 * (`cacheDir/logs/logs.<date>-<hour>`, written by the Rust SDK's tracing, Timber included) only
 * grow, so each one is tracked by how many bytes are already on the server.
 */
internal object LiveLogChunks {
    /** Never more than this per file and per run; the rest goes next time. */
    const val MAX_CHUNK = 4L * 1024 * 1024

    /** A first run (fresh install / just switched on) sends at most the last day. */
    const val FIRST_RUN_BACKLOG_MS = 24L * 60 * 60 * 1000

    data class Chunk(val file: File, val from: Long, val bytes: ByteArray) {
        val to: Long get() = from + bytes.size
    }

    /**
     * Reads the next chunk of [file] after [offset], cut at the last complete line, or null when
     * there is nothing new. A file that shrank (rotated/re-created) starts again at 0.
     */
    fun next(file: File, offset: Long, maxChunk: Long = MAX_CHUNK): Chunk? {
        val length = file.length()
        val from = if (offset > length) 0L else offset
        if (length <= from) return null
        val size = minOf(length - from, maxChunk).toInt()
        val buffer = ByteArray(size)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(from)
            raf.readFully(buffer)
        }
        val lastNewline = buffer.lastIndexOf('\n'.code.toByte())
        // No complete line yet: wait, unless a single line is longer than a whole chunk.
        val end = when {
            lastNewline >= 0 -> lastNewline + 1
            size.toLong() == maxChunk -> size
            else -> return null
        }
        return Chunk(file, from, buffer.copyOf(end))
    }

    fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size / 4 + 64)
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    /** The day a log file belongs to, from names like `logs.2026-11-22-14`; null if none. */
    fun dayOf(name: String): String? = Regex("""\d{4}-\d{2}-\d{2}""").find(name)?.value
}
