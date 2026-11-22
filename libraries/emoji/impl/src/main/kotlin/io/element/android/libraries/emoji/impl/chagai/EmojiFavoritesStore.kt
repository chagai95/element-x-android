/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The phone's copy of the reaction favourites (one per app, like the other fork settings), kept
 * in SharedPreferences and mirrored to account data by [EmojiFavoritesSync].
 *
 * Process-wide so the settings screen (started from Settings, outside the session graph), the
 * emoji picker and the reaction hooks all see the same thing at once.
 */
class EmojiFavoritesStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _doc = MutableStateFlow(EmojiFavoritesDoc.fromJson(prefs.getString(KEY_DOC, null)))
    val doc: StateFlow<EmojiFavoritesDoc> = _doc.asStateFlow()

    /** Fires on every change made on this phone (not on merges from the server). */
    private val _localEdits = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val localEdits: SharedFlow<Unit> = _localEdits.asSharedFlow()

    /** Changed here and not yet written to account data. */
    val isDirty: Boolean get() = prefs.getBoolean(KEY_DIRTY, false)

    /**
     * Emojibase's own form of each emoji, by [EmojiKeys.normalise] key, set once the emoji data
     * is loaded. Used so "❤" sent from WhatsApp shows as the proper "❤️".
     */
    @Volatile
    var canonical: Map<String, String> = emptyMap()

    /** How an emoji is shown and sent: his skin-toned form as is, otherwise emojibase's form. */
    fun display(emoji: String): String =
        if (EmojiKeys.hasSkinTone(emoji)) emoji else canonical[EmojiKeys.normalise(emoji)] ?: emoji

    fun record(emoji: String) = edit { it.record(emoji, System.currentTimeMillis()) }

    fun setMode(mode: ReactionsMode) = edit { it.withMode(mode, System.currentTimeMillis()) }

    fun setPicks(picks: List<String>) = edit { it.withPicks(picks, System.currentTimeMillis()) }

    fun resetStats() = edit { it.reset(System.currentTimeMillis()) }

    /** Fold in what account data holds; marks nothing dirty. */
    fun mergeRemote(remote: EmojiFavoritesDoc) {
        _doc.update { it.merge(remote) }
        save(dirty = isDirty)
    }

    fun markClean() = prefs.edit { putBoolean(KEY_DIRTY, false) }

    private fun edit(change: (EmojiFavoritesDoc) -> EmojiFavoritesDoc) {
        _doc.update(change)
        save(dirty = true)
        _localEdits.tryEmit(Unit)
    }

    private fun save(dirty: Boolean) = prefs.edit {
        putString(KEY_DOC, _doc.value.toJson())
        putBoolean(KEY_DIRTY, dirty)
    }

    companion object {
        private const val PREFS = "chagai_emoji_favorites"
        private const val KEY_DOC = "doc"
        private const val KEY_DIRTY = "dirty"

        @Volatile
        private var instance: EmojiFavoritesStore? = null

        fun get(context: Context): EmojiFavoritesStore =
            instance ?: synchronized(this) {
                instance ?: EmojiFavoritesStore(context.applicationContext).also { instance = it }
            }

        /** Null until something with a context created it (never in plain JVM tests). */
        fun getIfCreated(): EmojiFavoritesStore? = instance
    }
}
