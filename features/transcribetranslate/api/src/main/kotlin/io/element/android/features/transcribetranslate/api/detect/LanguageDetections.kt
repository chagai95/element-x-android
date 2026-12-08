/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.detect

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * Fork (Matrix Chat, chagai.36): the language of each message, worked out once. Scrolling asks
 * [cached] (instant, no work); a message seen for the first time is checked by [detect] on a
 * background thread, never on the thread that draws the chat. Kept in memory only.
 *
 * The key is the event id plus the text's hash, so an edited message is checked again.
 */
object LanguageDetections {
    private const val MAX_ENTRIES = 4000

    private val cache: MutableMap<String, Detection> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Detection>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Detection>?): Boolean = size > MAX_ENTRIES
        }
    )

    private fun key(id: String, text: String) = id + "|" + text.hashCode()

    fun cached(id: String, text: String): Detection? = cache[key(id, text)]

    suspend fun detect(id: String, text: String, dispatcher: CoroutineDispatcher = Dispatchers.Default): Detection {
        val k = key(id, text)
        cache[k]?.let { return it }
        return withContext(dispatcher) { LanguageDetector.detect(text) }.also { cache[k] = it }
    }

    fun clear() = cache.clear()
}
