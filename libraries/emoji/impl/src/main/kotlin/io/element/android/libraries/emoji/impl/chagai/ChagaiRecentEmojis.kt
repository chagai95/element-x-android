/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.emoji.api.recentemojis.AddRecentEmoji
import io.element.android.libraries.emoji.api.recentemojis.GetRecentEmojis
import io.element.android.libraries.emoji.impl.EmojibaseProvider
import io.element.android.libraries.emoji.impl.recentemojis.DefaultAddRecentEmoji
import io.element.android.libraries.emoji.impl.recentemojis.DefaultGetRecentEmojis
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * Fork (chagai.19): every reaction the app adds is counted in the favourites as well as in
 * upstream's recent list. Replaces upstream's binding, so no upstream file is touched.
 */
@ContributesBinding(SessionScope::class, replaces = [DefaultAddRecentEmoji::class])
class ChagaiAddRecentEmoji(
    client: MatrixClient,
    dispatchers: CoroutineDispatchers,
    private val sync: EmojiFavoritesSync,
) : AddRecentEmoji {
    private val upstream = DefaultAddRecentEmoji(client, dispatchers)

    override suspend fun invoke(emoji: String): Result<Unit> {
        sync.start()
        sync.store.record(emoji)
        return upstream(emoji)
    }
}

/**
 * Fork (chagai.19): "recent" = his reactions by last use, from the favourites (which include his
 * whole history, seeded on the server, so reactions sent from WhatsApp or Cinny count too),
 * followed by upstream's own recent list. Used by the quick row and the picker's Recent tab.
 */
@ContributesBinding(SessionScope::class, replaces = [DefaultGetRecentEmojis::class])
class ChagaiGetRecentEmojis(
    client: MatrixClient,
    dispatchers: CoroutineDispatchers,
    emojibaseProvider: EmojibaseProvider,
    private val sync: EmojiFavoritesSync,
) : GetRecentEmojis {
    private val upstream = DefaultGetRecentEmojis(client, dispatchers, emojibaseProvider)

    override suspend fun invoke(): Result<ImmutableList<String>> {
        sync.awaitReady()
        val store = sync.store
        val ours = store.doc.value.recent().map { store.display(it.emoji) }
        val theirs = upstream().getOrNull().orEmpty()
        return Result.success((ours + theirs).distinctBy(EmojiKeys::normalise).toImmutableList())
    }
}
