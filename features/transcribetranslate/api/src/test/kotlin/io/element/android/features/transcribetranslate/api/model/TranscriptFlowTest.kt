/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TranscriptFlowTest {
    private var clock = 0L
    private val flow = TranscriptFlow(sleep = { clock += it }, now = { clock })

    private fun t(text: String, status: TranscriptStatus, model: String? = null) = Transcript(text, status, model = model)

    @Test
    fun `a final answer is shown once and never polled`() = runTest {
        var polls = 0
        val seen = mutableListOf<Transcript>()
        val result = flow.run(request = { t("done", TranscriptStatus.Done) }, poll = { polls++; null }, onUpdate = { seen += it })
        assertThat(result.text).isEqualTo("done")
        assertThat(seen).hasSize(1)
        assertThat(polls).isEqualTo(0)
    }

    @Test
    fun `a draft is replaced by the better version`() = runTest {
        val answers = ArrayDeque(listOf(t("draft", TranscriptStatus.Improving, "tiny"), t("better", TranscriptStatus.Improving, "turbo"), t("best", TranscriptStatus.Done, "large-v3")))
        val seen = mutableListOf<String>()
        val result = flow.run(request = { t("draft", TranscriptStatus.Improving, "tiny") }, poll = { answers.removeFirst() }, onUpdate = { seen += it.text })
        assertThat(result.text).isEqualTo("best")
        assertThat(seen).containsExactly("draft", "better", "best").inOrder()
    }

    @Test
    fun `poll failures and empty answers are ignored`() = runTest {
        val answers = ArrayDeque<() -> Transcript?>(listOf({ error("network") }, { t("", TranscriptStatus.None) }, { null }, { t("final", TranscriptStatus.Done) }))
        val result = flow.pollForBetter(t("draft", TranscriptStatus.Improving), poll = { answers.removeFirst()() }, onUpdate = {})
        assertThat(result.text).isEqualTo("final")
    }

    @Test
    fun `gives up after two minutes`() = runTest {
        var polls = 0
        val result = flow.pollForBetter(t("draft", TranscriptStatus.Improving), poll = { polls++; t("draft", TranscriptStatus.Improving) }, onUpdate = {})
        assertThat(result.status).isEqualTo(TranscriptStatus.Improving)
        assertThat(polls).isEqualTo((TranscriptFlow.MAX_POLL_MS / TranscriptFlow.POLL_INTERVAL_MS).toInt())
    }

    @Test
    fun `a pending note turns into text, or into skipped`() = runTest {
        val r1 = flow.pollForBetter(t("", TranscriptStatus.Pending), poll = { t("here it is", TranscriptStatus.Done) }, onUpdate = {})
        assertThat(r1.text).isEqualTo("here it is")
        val r2 = flow.pollForBetter(t("", TranscriptStatus.Pending), poll = { t("", TranscriptStatus.Skipped) }, onUpdate = {})
        assertThat(r2.status).isEqualTo(TranscriptStatus.Skipped)
    }
}
