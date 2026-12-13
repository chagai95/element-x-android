/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import io.element.android.features.cbmod.api.model.CbGroupResult
import io.element.android.features.cbmod.api.model.CbJson
import io.element.android.features.cbmod.api.model.CbRemoveResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** 2026-12-13: no 5-second wait any more, and the server also deletes the same message in other groups. */
@OptIn(ExperimentalCoroutinesApi::class)
class CbInstantRemoveTest {
    private val target = CbRemoveTarget("@spam:s", "Spammer", "\$e", "!g")
    private val ok = CbRemoveResult(listOf(CbGroupResult("!g", "G", CbGroupResult.Outcome.REMOVED, null)), true, null, null)

    @Test
    fun `the app has no wait`() {
        assertThat(CbUndoTimer.DEFAULT_DELAY_MS).isEqualTo(0L)
    }

    @Test
    fun `default engine calls the server at once, never counts down`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val seen = mutableListOf<CbRemovalState>()
        val e = CbRemovalEngine(scope = backgroundScope, remover = { calls += it; ok }, keepDoneMs = 1_000_000)
        e.listener = { seen += it }
        assertThat(e.start(target)).isTrue()
        runCurrent()
        assertThat(calls).containsExactly(target)
        assertThat(seen.none { it is CbRemovalState.Counting }).isTrue()
        assertThat(e.state(target.userId)).isInstanceOf(CbRemovalState.Done::class.java)
    }

    @Test
    fun `double tap still one call`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = CbRemovalEngine(scope = backgroundScope, remover = { calls += it; ok }, keepDoneMs = 1_000_000)
        e.start(target)
        e.start(target)
        runCurrent()
        e.start(target) // after Done: a new, separate removal is allowed (server is idempotent)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(calls.size).isAtMost(2)
        assertThat(calls.first()).isEqualTo(target)
    }

    @Test
    fun `matching copies deleted in other groups are counted`() {
        val r = CbJson.parseRemove(
            """{"results":[{"room_id":"!a","name":"Housing","removed":true,"status":"removed","error":null}],
               "redacted":true,"redaction_error":null,
               "matching_deleted":[{"room_id":"!b","name":"Co-working","event_id":"${'$'}x","status":"deleted","error":null},
                                   {"room_id":"!c","name":"Bärn Dütsch","event_id":"${'$'}y","status":"deleted","error":null}],
               "matching_deleted_count":2}"""
        )
        assertThat(r.matchingDeleted).containsExactly("Co-working", "Bärn Dütsch").inOrder()
        assertThat(CbTexts.result(r, "Spammer")).isEqualTo("Removed Spammer from the only group, message deleted, same message deleted in 2 other groups")
        assertThat(CbTexts.isFullSuccess(r)).isTrue()
    }

    @Test
    fun `one copy, and a copy that could not be deleted`() {
        val r = CbJson.parseRemove(
            """{"results":[],"redacted":true,
               "matching_deleted":[{"room_id":"!b","name":"Co-working","status":"deleted"},
                                   {"room_id":"!c","name":"Sports","status":"failed","error":"not allowed to delete messages in this group"}]}"""
        )
        assertThat(CbTexts.result(r)).isEqualTo(
            "Not in any Connect Bern group, message deleted, same message deleted in 1 other group. " +
                "Copy NOT deleted in: Sports (not allowed to delete messages in this group)"
        )
        assertThat(CbTexts.isFullSuccess(r)).isFalse()
    }

    @Test
    fun `old server without the field still parses`() {
        val r = CbJson.parseRemove("""{"results":[],"redacted":true}""")
        assertThat(r.matchingDeleted).isEmpty()
        assertThat(r.matchingFailed).isEmpty()
    }

    @Test
    fun `button label`() {
        assertThat(CbTexts.REMOVE_LABEL).isEqualTo("Delete from all CB groups + remove user")
    }
}
