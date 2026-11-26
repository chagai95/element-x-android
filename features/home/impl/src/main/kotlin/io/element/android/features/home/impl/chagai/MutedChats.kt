/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

// Fork (Matrix Chat): muted chats do not sit in the main chat list. See docs/chagai/MUTED-CHATS.md.

package io.element.android.features.home.impl.chagai

import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import kotlinx.coroutines.CancellationException
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter as MatrixRoomListFilter

/**
 * What the chat list does with muted chats, decided by the selected filter chips only.
 */
enum class MutedChatsMode {
    /** Default list, Unread, People, Rooms: muted chats are left out. */
    HideMuted,

    /** The "Muted" chip: only muted chats, done by the SDK with an identifier filter (exact and paginated). */
    OnlyMuted,

    /** Favourites and Invites: untouched, a muted favourite is still listed under Favourites. */
    ShowAll,
}

/**
 * The chat list as shown, plus the way back to the positions in the SDK's list
 * (the SDK loads more rooms by position, so positions must be translated when rows are left out).
 */
class VisibleChats(
    val summaries: List<RoomSummary>,
    /** For each shown row its position in the SDK list; null when nothing was left out. */
    private val rawIndices: IntArray?,
    val rawSize: Int,
) {
    val hiddenCount: Int get() = rawSize - summaries.size

    /**
     * Translate a range of shown rows to the matching range of the SDK list.
     * An empty shown list maps to the end of the SDK list, so that more rooms get loaded.
     */
    fun rawRange(visibleRange: IntRange): IntRange {
        if (rawIndices == null) return visibleRange
        if (visibleRange.isEmpty()) return visibleRange
        if (rawIndices.isEmpty()) return 0..(rawSize - 1).coerceAtLeast(0)
        val first = rawIndices[visibleRange.first.coerceIn(0, rawIndices.lastIndex)]
        // Rows beyond the shown list (footers, over-scroll) mean "the end": everything loaded has been seen.
        val last = if (visibleRange.last >= rawIndices.lastIndex) rawSize - 1 else rawIndices[visibleRange.last.coerceAtLeast(0)]
        return first..last.coerceAtLeast(first)
    }

    companion object {
        val Empty = VisibleChats(emptyList(), null, 0)
    }
}

object MutedChats {
    /**
     * Keep loading SDK pages until at least this many rows can be shown (or the SDK has no more):
     * a first page made only of muted chats must not look like an empty list.
     */
    const val MIN_VISIBLE_ROWS = 20

    fun modeFor(selectedFilters: Collection<RoomListFilter>): MutedChatsMode = when {
        RoomListFilter.Muted in selectedFilters -> MutedChatsMode.OnlyMuted
        RoomListFilter.Favourites in selectedFilters || RoomListFilter.Invites in selectedFilters -> MutedChatsMode.ShowAll
        else -> MutedChatsMode.HideMuted
    }

    /**
     * Muted = the bell-off icon of the row (the mode the SDK caches on every list item), or a room the
     * push rules name as muted ([mutedIds], see [loadMutedIds]). Invitations are never "muted".
     */
    fun isMuted(summary: RoomSummary, mutedIds: Set<RoomId>): Boolean {
        if (summary.info.currentUserMembership == CurrentUserMembership.INVITED) return false
        return summary.info.userDefinedNotificationMode == RoomNotificationMode.MUTE || summary.roomId in mutedIds
    }

    /** One pass over the loaded rows, no lookups: safe on every list update, whatever the number of chats. */
    fun visible(raw: List<RoomSummary>, mode: MutedChatsMode, mutedIds: Set<RoomId>): VisibleChats {
        if (mode != MutedChatsMode.HideMuted) return VisibleChats(raw, null, raw.size)
        var firstMuted = -1
        for (i in raw.indices) {
            if (isMuted(raw[i], mutedIds)) {
                firstMuted = i
                break
            }
        }
        if (firstMuted == -1) return VisibleChats(raw, null, raw.size)
        val kept = ArrayList<RoomSummary>(raw.size)
        val indices = IntArray(raw.size)
        var count = 0
        for (i in raw.indices) {
            val summary = raw[i]
            if (i < firstMuted || !isMuted(summary, mutedIds)) {
                kept.add(summary)
                indices[count++] = i
            }
        }
        return VisibleChats(kept, indices.copyOf(count), raw.size)
    }

    /** The filter handed to the SDK: unchanged, except for the Muted chip which adds "only these rooms". */
    fun sdkFilter(base: MatrixRoomListFilter, mode: MutedChatsMode, mutedIds: Set<RoomId>): MatrixRoomListFilter {
        if (mode != MutedChatsMode.OnlyMuted) return base
        return MatrixRoomListFilter.all(base, MatrixRoomListFilter.Identifiers(mutedIds.sortedBy { it.value }))
    }

    /** True when more SDK pages should be requested because too few rows are left to show. */
    fun needsMoreRows(visible: VisibleChats, lastRequestedAtRawSize: Int): Boolean {
        return visible.hiddenCount > 0 &&
            visible.summaries.size < MIN_VISIBLE_ROWS &&
            visible.rawSize != lastRequestedAtRawSize
    }

    /**
     * The muted rooms according to the account's push rules, read from the SDK's in-memory rules
     * (no network, no server change). Runs off the main thread, at start and when the rules change.
     * Returns null when the rules could not be read (the previous answer is then kept).
     */
    suspend fun loadMutedIds(service: NotificationSettingsService): Set<RoomId>? {
        return try {
            val candidates = service.getRoomsWithUserDefinedRules().getOrNull() ?: return null
            candidates.filterTo(HashSet()) { roomId ->
                // The two flags only select a default rule; a room with a rule of its own ignores them.
                val settings = service.getRoomNotificationSettings(roomId, isEncrypted = false, isOneToOne = false).getOrNull()
                settings != null && !settings.isDefault && settings.mode == RoomNotificationMode.MUTE
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
