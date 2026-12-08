/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.actionlist

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.fixtures.aMessageEvent
import io.element.android.features.messages.impl.timeline.components.chagai.transcribableMediaSource
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemFileContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemVideoContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemVoiceContent
import io.element.android.features.transcribetranslate.api.TtHook
import io.element.android.features.transcribetranslate.api.TtSession
import io.element.android.libraries.matrix.api.media.MediaSource
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Which messages get "Show transcript" / "Translate" — and the transcript line under them. */
class ChagaiTranscribeTranslateActionsTest {
    @Before
    fun setUp() {
        TtHook.session = FakeTtSession("@me:chagai.website")
    }

    @After
    fun tearDown() {
        TtHook.session = null
    }

    @Test
    fun `voice message offers Show transcript`() {
        val item = aMessageEvent(content = aTimelineItemVoiceContent())
        assertThat(ChagaiTranscribeTranslateActions.forItem(item)).containsExactly(TimelineItemAction.ShowTranscript, TimelineItemAction.Translate)
    }

    @Test
    fun `audio message offers Show transcript`() {
        val item = aMessageEvent(content = aTimelineItemAudioContent())
        assertThat(ChagaiTranscribeTranslateActions.forItem(item)).containsExactly(TimelineItemAction.ShowTranscript, TimelineItemAction.Translate)
    }

    @Test
    fun `video message offers Show transcript, exactly like a voice message`() {
        val item = aMessageEvent(content = aTimelineItemVideoContent())
        assertThat(ChagaiTranscribeTranslateActions.forItem(item)).containsExactly(TimelineItemAction.ShowTranscript, TimelineItemAction.Translate)
    }

    @Test
    fun `video message with a caption still offers Show transcript`() {
        val item = aMessageEvent(content = aTimelineItemVideoContent(caption = "look at this"))
        assertThat(ChagaiTranscribeTranslateActions.forItem(item)).containsExactly(TimelineItemAction.ShowTranscript, TimelineItemAction.Translate)
    }

    @Test
    fun `text message offers Translate`() {
        val item = aMessageEvent(content = aTimelineItemTextContent(body = "Ciao"))
        assertThat(ChagaiTranscribeTranslateActions.forItem(item)).containsExactly(TimelineItemAction.Translate)
    }

    @Test
    fun `image and file messages offer nothing`() {
        assertThat(ChagaiTranscribeTranslateActions.forItem(aMessageEvent(content = aTimelineItemImageContent()))).isEmpty()
        assertThat(ChagaiTranscribeTranslateActions.forItem(aMessageEvent(content = aTimelineItemFileContent()))).isEmpty()
    }

    @Test
    fun `nothing is offered for a video when signed in on another server`() {
        TtHook.session = FakeTtSession("@me:matrix.org")
        assertThat(ChagaiTranscribeTranslateActions.forItem(aMessageEvent(content = aTimelineItemVideoContent()))).isEmpty()
    }

    @Test
    fun `nothing is offered for a video that is not sent yet`() {
        val item = aMessageEvent(eventId = null, content = aTimelineItemVideoContent())
        assertThat(ChagaiTranscribeTranslateActions.forItem(item)).isEmpty()
    }

    @Test
    fun `the transcript under the bubble uses the media of voice, audio and video messages`() {
        val source = MediaSource(url = "mxc://chagai.website/abc", json = """{"url":"mxc://chagai.website/abc"}""")
        assertThat(aTimelineItemVideoContent(mediaSource = source).transcribableMediaSource()).isEqualTo(source)
        assertThat(aTimelineItemVoiceContent(mediaSource = source).transcribableMediaSource()).isEqualTo(source)
        assertThat(aTimelineItemAudioContent().transcribableMediaSource()).isNotNull()
        assertThat(aTimelineItemImageContent().transcribableMediaSource()).isNull()
        assertThat(aTimelineItemTextContent().transcribableMediaSource()).isNull()
    }

    @Test
    fun `Show transcript on a video opens its transcript`() {
        val item = aMessageEvent(content = aTimelineItemVideoContent())
        val eventId = item.eventId!!.value
        ChagaiTranscribeTranslateActions.handle(TimelineItemAction.ShowTranscript, item)
        assertThat(TtHook.openTranscripts.value).contains(eventId)
        TtHook.closeTranscript(eventId)
    }

    // chagai.36: the Translate button under messages is off by default and language-dependent;
    // the long-press menu must not be.
    @Test
    fun `Translate is in the long-press menu for every text message, whatever its language`() {
        listOf(
            "Are you coming tonight?",
            "Kommst du heute Abend?",
            "מה נשמע? נתראה מחר",
            "Salut, tu viens ce soir ?",
            "ok",
            "👍",
        ).forEach { body ->
            val item = aMessageEvent(content = aTimelineItemTextContent(body = body))
            assertThat(ChagaiTranscribeTranslateActions.forItem(item)).containsExactly(TimelineItemAction.Translate)
        }
    }

    @Test
    fun `Translate on a voice message asks for the translation of its transcript`() {
        val item = aMessageEvent(content = aTimelineItemVoiceContent())
        val eventId = item.eventId!!.value
        ChagaiTranscribeTranslateActions.handle(TimelineItemAction.Translate, item)
        assertThat(TtHook.openTranslations.value).containsKey(eventId)
        TtHook.closeTranslation(eventId)
    }

    private class FakeTtSession(override val userId: String) : TtSession {
        override suspend fun accessToken(): String? = null
        override suspend fun getAccountData(type: String): String? = null
        override suspend fun setAccountData(type: String, json: String): Boolean = true
    }
}
