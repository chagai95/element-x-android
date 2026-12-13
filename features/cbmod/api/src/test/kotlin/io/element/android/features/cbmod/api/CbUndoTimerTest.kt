/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import com.google.common.truth.Truth.assertThat
import io.element.android.features.cbmod.api.model.CbGroupResult
import io.element.android.features.cbmod.api.model.CbRemoveResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

/** The Undo-window mechanism, tested with a 5-second window (the app itself uses none since 2026-12-13). */
@OptIn(ExperimentalCoroutinesApi::class)
class CbUndoTimerTest {
    /** Background work (where the engine runs) is not waited for by advanceUntilIdle: move the clock instead. */
    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private val target = CbRemoveTarget("@spam:s", "Spammer", "\$e", "!g")
    private val ok = CbRemoveResult(listOf(CbGroupResult("!g", "G", CbGroupResult.Outcome.REMOVED, null)), redacted = true, redactError = null, refused = null)

    private fun TestScope.engine(calls: MutableList<CbRemoveTarget>, result: () -> CbRemoveResult = { ok }) =
        CbRemovalEngine(scope = backgroundScope, delayMs = 5_000L, remover = { calls += it; result() }, keepDoneMs = 1_000_000)

    @Test
    fun `undo during the countdown cancels - the server is never called`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        assertThat(e.start(target)).isTrue()
        advanceTimeBy(4_900)
        runCurrent()
        assertThat(e.state(target.userId)).isEqualTo(CbRemovalState.Counting(target, 1))
        assertThat(e.undo(target.userId)).isTrue()
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(calls).isEmpty()
        assertThat(e.state(target.userId)).isEqualTo(CbRemovalState.Undone(target))
    }

    @Test
    fun `no undo - called exactly once after 5 s, never before`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        e.start(target)
        advanceTimeBy(4_999)
        runCurrent()
        assertThat(calls).isEmpty()
        advanceTimeBy(2)
        runCurrent()
        assertThat(calls).containsExactly(target)
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(calls).hasSize(1)
        val s = e.state(target.userId) as CbRemovalState.Done
        assertThat(s.success).isTrue()
        assertThat(s.text).isEqualTo("Removed Spammer from the only group, message deleted")
    }

    @Test
    fun `double tap - one call`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        assertThat(e.start(target)).isTrue()
        advanceTimeBy(1_000)
        assertThat(e.start(target)).isFalse()
        assertThat(e.start(target.copy(eventId = "\$other"))).isFalse()
        settle()
        assertThat(calls).containsExactly(target)
    }

    @Test
    fun `undo after the countdown is too late`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        e.start(target)
        advanceTimeBy(5_001)
        runCurrent()
        assertThat(e.undo(target.userId)).isFalse()
        assertThat(calls).hasSize(1)
    }

    @Test
    fun `the countdown ticks 5 4 3 2 1`() = runTest {
        val ticks = mutableListOf<Int>()
        val t = CbUndoTimer<String>(backgroundScope, 5_000L, onTick = { _, s -> ticks += s })
        t.start("k") {}
        settle()
        assertThat(ticks).containsExactly(5, 4, 3, 2, 1).inOrder()
    }

    @Test
    fun `two different people count down independently`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        val other = CbRemoveTarget("@b:s", null, null, null)
        e.start(target)
        e.start(other)
        e.undo(other.userId)
        settle()
        assertThat(calls).containsExactly(target)
    }

    @Test
    fun `a runner gets the call instead (notification path) - once`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val handed = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        e.start(target) { handed += it }
        e.start(target) { handed += it }
        settle()
        assertThat(handed).containsExactly(target)
        assertThat(calls).isEmpty()
        assertThat(e.state(target.userId)).isEqualTo(CbRemovalState.Working(target))
    }

    @Test
    fun `after one removal finished, the same person can be removed again`() = runTest {
        val calls = mutableListOf<CbRemoveTarget>()
        val e = engine(calls)
        e.start(target)
        settle()
        assertThat(e.start(target)).isTrue()
        settle()
        assertThat(calls).hasSize(2)
    }

    @Test
    fun `a network error ends as a failure, not a crash`() = runTest {
        val e = CbRemovalEngine(scope = backgroundScope, remover = { throw IOException("timeout") }, keepDoneMs = 1_000_000)
        e.start(target)
        settle()
        val s = e.state(target.userId) as CbRemovalState.Done
        assertThat(s.success).isFalse()
        assertThat(s.text).isEqualTo("Could not remove Spammer: timeout")
    }

    @Test
    fun `a 403 on remove hides the feature`() = runTest {
        val codes = mutableListOf<Int>()
        val e = CbRemovalEngine(
            scope = backgroundScope,
            remover = { throw CbModApi.HttpError(403, "forbidden", "") },
            onForbidden = { codes += it },
            keepDoneMs = 1_000_000,
        )
        e.start(target)
        settle()
        assertThat(codes).containsExactly(403)
        assertThat((e.state(target.userId) as CbRemovalState.Done).text).isEqualTo("Could not remove Spammer: this account may not do that")
    }

    @Test
    fun `countdown text`() {
        assertThat(CbRemovalState.Counting(target, 5).text).isEqualTo("Removing Spammer in 5 s")
        assertThat(CbRemovalState.Undone(target).text).isEqualTo("Cancelled — Spammer was not removed")
        assertThat(CbRemoveTarget("@x:s", " ", null, null).name).isEqualTo("@x:s")
    }
}
