/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class CinnyTranslationConfigTest {
    // What Cinny's translationConfig.ts writes.
    private val cinny = """
        {"globalAuto":false,"globalTargetLang":"de",
         "rooms":{"!volo:chagai.website":{"auto":true,"targetLang":"it"},"!x:chagai.website":{"targetLang":"fr"}},
         "futureCinnyKey":{"a":1}}
    """.trimIndent()

    @Test
    fun `parses Cinny's document`() {
        val c = CinnyTranslationConfig.parse(cinny)
        assertThat(c.globalAuto).isFalse()
        assertThat(c.globalTargetLang).isEqualTo("de")
        assertThat(c.rooms["!volo:chagai.website"]?.auto).isTrue()
    }

    @Test
    fun `room override beats global, like resolveRoomAutoTranslate`() {
        val c = CinnyTranslationConfig.parse(cinny)
        assertThat(c.resolve("!volo:chagai.website")).isEqualTo(CinnyTranslationConfig.Effective(auto = true, targetLang = "it", isOverride = true))
        // A room entry without a boolean "auto" is not an override (Cinny's rule).
        assertThat(c.resolve("!x:chagai.website")).isEqualTo(CinnyTranslationConfig.Effective(auto = false, targetLang = "de", isOverride = false))
        assertThat(c.resolve("!other:chagai.website").isOverride).isFalse()
    }

    @Test
    fun `missing or broken document gives the defaults`() {
        assertThat(CinnyTranslationConfig.parse(null).resolve("!r:s")).isEqualTo(CinnyTranslationConfig.Effective(false, "en", false))
        assertThat(CinnyTranslationConfig.parse("not json").globalTargetLang).isEqualTo("en")
        assertThat(CinnyTranslationConfig.parse("""{"globalAuto":"yes"}""").globalAuto).isFalse()
    }

    @Test
    fun `writing keeps keys it does not know`() {
        val c = CinnyTranslationConfig.parse(cinny)
            .withRoom("!new:chagai.website", CinnyTranslationConfig.RoomTranslation(auto = true, targetLang = "en"))
            .copy(globalAuto = true)
        val out = Json.parseToJsonElement(c.toJson()).jsonObject
        assertThat(out["futureCinnyKey"].toString()).isEqualTo("""{"a":1}""")
        assertThat(out["globalAuto"]!!.jsonPrimitive.content).isEqualTo("true")
        val back = CinnyTranslationConfig.parse(c.toJson())
        assertThat(back.resolve("!new:chagai.website").auto).isTrue()
        assertThat(back.resolve("!volo:chagai.website").targetLang).isEqualTo("it")
    }

    @Test
    fun `use global setting removes the override`() {
        val c = CinnyTranslationConfig.parse(cinny).withRoom("!volo:chagai.website", null)
        assertThat(CinnyTranslationConfig.parse(c.toJson()).rooms).doesNotContainKey("!volo:chagai.website")
    }
}
