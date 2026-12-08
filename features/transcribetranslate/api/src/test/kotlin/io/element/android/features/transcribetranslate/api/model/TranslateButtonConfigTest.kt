/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import com.google.common.truth.Truth.assertThat
import io.element.android.features.transcribetranslate.api.TtApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/** The two account-data documents the phone shares with his Cinny. */
class TranslateButtonConfigTest {
    @Test
    fun `the event types and the default are the ones agreed with Cinny`() {
        assertThat(TranslateButtonConfig.ROOM_TYPE).isEqualTo("website.chagai.translate")
        assertThat(TranslateButtonConfig.SETTINGS_TYPE).isEqualTo("website.chagai.translate.settings")
        assertThat(TranslateButtonConfig.DEFAULT_READ_LANGUAGES).containsExactly("en", "de", "he").inOrder()
    }

    @Test
    fun `a chat without the setting is off`() {
        assertThat(TranslateButtonConfig.parseRoomInline(null)).isFalse()
        assertThat(TranslateButtonConfig.parseRoomInline("")).isFalse()
        assertThat(TranslateButtonConfig.parseRoomInline("{}")).isFalse()
        assertThat(TranslateButtonConfig.parseRoomInline("not json")).isFalse()
        assertThat(TranslateButtonConfig.parseRoomInline("""{"inline":"true"}""")).isFalse()
        assertThat(TranslateButtonConfig.parseRoomInline("""{"inline":false}""")).isFalse()
    }

    @Test
    fun `inline true is on`() {
        assertThat(TranslateButtonConfig.parseRoomInline("""{"inline":true}""")).isTrue()
    }

    @Test
    fun `writing the switch keeps what else is in the document`() {
        val next = TranslateButtonConfig.roomInlineJson("""{"inline":false,"cinnyFuture":{"a":1}}""", true)
        val obj = Json.parseToJsonElement(next).jsonObject
        assertThat(TranslateButtonConfig.parseRoomInline(next)).isTrue()
        assertThat(obj["cinnyFuture"].toString()).isEqualTo("""{"a":1}""")
        assertThat(TranslateButtonConfig.roomInlineJson(null, false)).isEqualTo("""{"inline":false}""")
    }

    @Test
    fun `no languages document means English, German, Hebrew`() {
        assertThat(TranslateButtonConfig.parseReadLanguages(null)).containsExactly("en", "de", "he").inOrder()
        assertThat(TranslateButtonConfig.parseReadLanguages("{}")).containsExactly("en", "de", "he").inOrder()
        assertThat(TranslateButtonConfig.parseReadLanguages("""{"read_languages":"en"}""")).containsExactly("en", "de", "he").inOrder()
    }

    @Test
    fun `his list is read as written, tidied`() {
        assertThat(TranslateButtonConfig.parseReadLanguages("""{"read_languages":["en","FR","iw","en",5,""]}""")).containsExactly("en", "fr", "he").inOrder()
        assertThat(TranslateButtonConfig.parseReadLanguages("""{"read_languages":[]}""")).isEmpty()
    }

    @Test
    fun `writing the languages keeps what else is in the document`() {
        val next = TranslateButtonConfig.readLanguagesJson("""{"read_languages":["en"],"other":true}""", listOf("en", "de", "it"))
        assertThat(TranslateButtonConfig.parseReadLanguages(next)).containsExactly("en", "de", "it").inOrder()
        assertThat(Json.parseToJsonElement(next).jsonObject["other"].toString()).isEqualTo("true")
    }

    @Test
    fun `the room account data address on his homeserver`() {
        assertThat(TtApi.roomAccountDataUrl("https://mx.chagai.website", "@me:chagai.website", "!abc:chagai.website", TranslateButtonConfig.ROOM_TYPE))
            .isEqualTo("https://mx.chagai.website/_matrix/client/v3/user/%40me%3Achagai.website/rooms/%21abc%3Achagai.website/account_data/website.chagai.translate")
    }
}
