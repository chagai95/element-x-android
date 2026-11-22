/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import android.content.Context
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.emoji.api.chagai.QuickReactionsHook
import io.element.android.libraries.emoji.impl.EmojibaseProvider
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the phone's [EmojiFavoritesStore] and his account data `website.chagai.emoji_stats` in
 * step: pulls (and merges) on the first use in a session and again when older than
 * [REPULL_AFTER], pushes local changes [PUSH_DEBOUNCE] after the last one (read, merge, write,
 * so a server-side re-seed in between is not lost).
 *
 * Started lazily by the reaction hooks ([ChagaiGetRecentEmojis] / [ChagaiAddRecentEmoji]), which
 * also install the quick-row order into [QuickReactionsHook].
 */
@OptIn(FlowPreview::class)
@SingleIn(SessionScope::class)
@Inject
class EmojiFavoritesSync(
    private val client: MatrixClient,
    @ApplicationContext context: Context,
    @SessionCoroutineScope private val sessionScope: CoroutineScope,
    private val emojibaseProvider: EmojibaseProvider,
) {
    val store: EmojiFavoritesStore = EmojiFavoritesStore.get(context)

    private val started = AtomicBoolean(false)
    private val firstPull = CompletableDeferred<Unit>()
    private val mutex = Mutex()

    @Volatile
    private var lastPullAt = 0L

    fun start() {
        if (!started.compareAndSet(false, true)) {
            if (System.currentTimeMillis() - lastPullAt > REPULL_AFTER.inWholeMilliseconds) {
                sessionScope.launch { pull() }
            }
            return
        }
        QuickReactionsHook.order = { suggested, recent -> QuickRowOrder.order(store.doc.value, suggested, recent, store::display) }
        sessionScope.launch {
            loadCanonicalForms()
            pull()
            firstPull.complete(Unit)
        }
        sessionScope.launch {
            store.localEdits.debounce(PUSH_DEBOUNCE).collect { push() }
        }
    }

    /** Started, and the first pull done (or [timeout] passed — then local data is used). */
    suspend fun awaitReady(timeout: kotlin.time.Duration = 1500.milliseconds) {
        start()
        withTimeoutOrNull(timeout) { firstPull.await() }
    }

    private suspend fun loadCanonicalForms() {
        if (store.canonical.isNotEmpty()) return
        runCatching {
            store.canonical = emojibaseProvider.getStore().allEmojis.associate { EmojiKeys.normalise(it.unicode) to it.unicode }
        }.onFailure { Timber.w(it, "emoji favourites: emojibase not loaded") }
    }

    private suspend fun pull() = mutex.withLock {
        client.getAccountData(EmojiFavoritesDoc.ACCOUNT_DATA_TYPE)
            .onSuccess { json -> if (json != null) store.mergeRemote(EmojiFavoritesDoc.fromJson(json)) }
            .onFailure { Timber.w(it, "emoji favourites: pull failed") }
        lastPullAt = System.currentTimeMillis()
        if (store.isDirty) pushLocked()
    }

    private suspend fun push() = mutex.withLock { pushLocked() }

    private suspend fun pushLocked() {
        client.getAccountData(EmojiFavoritesDoc.ACCOUNT_DATA_TYPE).getOrNull()?.let {
            store.mergeRemote(EmojiFavoritesDoc.fromJson(it))
        }
        client.setAccountData(EmojiFavoritesDoc.ACCOUNT_DATA_TYPE, store.doc.value.toJson())
            .onSuccess { store.markClean() }
            .onFailure { Timber.w(it, "emoji favourites: push failed, will retry on the next change or session") }
    }

    companion object {
        val PUSH_DEBOUNCE = 5.seconds
        val REPULL_AFTER = 10.minutes
    }
}
