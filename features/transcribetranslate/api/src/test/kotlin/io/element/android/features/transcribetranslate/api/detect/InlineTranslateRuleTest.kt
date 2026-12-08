/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.detect

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** When the small "Translate" button shows under a message — the rule shared with his Cinny. */
class InlineTranslateRuleTest {
    private val read = listOf("en", "de", "he")
    private val english = LanguageDetector.detect("Hey, are you coming tonight?")
    private val german = LanguageDetector.detect("Kommst du heute Abend?")
    private val hebrew = LanguageDetector.detect("מה נשמע? נתראה מחר")
    private val french = LanguageDetector.detect("Salut, tu viens ce soir ?")
    private val russian = LanguageDetector.detect("Привет, как дела?")
    private val tooShort = LanguageDetector.detect("Merci")
    private val emoji = LanguageDetector.detect("👍👍")
    private val mixed = LanguageDetector.detect("Ok super, on se voit demain at the station, I will call you when I am there")

    @Test
    fun `switch off - no button, whatever the language`() {
        listOf(english, german, hebrew, french, russian, tooShort, emoji, mixed, null).forEach {
            assertThat(InlineTranslateRule.showButton(switchOn = false, detection = it, readLanguages = read)).isFalse()
        }
    }

    @Test
    fun `switch on and a language he reads - no button`() {
        listOf(english, german, hebrew).forEach {
            assertThat(InlineTranslateRule.showButton(switchOn = true, detection = it, readLanguages = read)).isFalse()
        }
    }

    @Test
    fun `switch on and surely a foreign language - button`() {
        listOf(french, russian).forEach {
            assertThat(InlineTranslateRule.showButton(switchOn = true, detection = it, readLanguages = read)).isTrue()
        }
    }

    @Test
    fun `switch on but unsure - too short, emoji-only, mixed - no button`() {
        listOf(tooShort, emoji, mixed).forEach {
            assertThat(InlineTranslateRule.showButton(switchOn = true, detection = it, readLanguages = read)).isFalse()
        }
    }

    @Test
    fun `switch on but the language is not known yet - nothing is shown until it is`() {
        assertThat(InlineTranslateRule.showButton(switchOn = true, detection = null, readLanguages = read)).isFalse()
    }

    @Test
    fun `the languages he reads decide - German is foreign once it is taken off the list`() {
        assertThat(InlineTranslateRule.showButton(true, german, listOf("en", "he"))).isTrue()
        assertThat(InlineTranslateRule.showButton(true, hebrew, listOf("en", "de"))).isTrue()
        assertThat(InlineTranslateRule.showButton(true, french, listOf("en", "de", "he", "fr"))).isFalse()
    }

    @Test
    fun `a translation that is showing keeps its row, switch off and language he reads included`() {
        val button = InlineTranslateRule.showButton(switchOn = false, detection = english, readLanguages = read)
        assertThat(button).isFalse()
        assertThat(InlineTranslateRule.showRow(button, translationShowing = true, askedFromMenu = false)).isTrue()
    }

    @Test
    fun `Translate from the long-press menu opens the row in any chat and any language`() {
        listOf(english, german, hebrew, french, tooShort, null).forEach {
            val button = InlineTranslateRule.showButton(switchOn = false, detection = it, readLanguages = read)
            assertThat(InlineTranslateRule.showRow(button, translationShowing = false, askedFromMenu = true)).isTrue()
        }
    }

    @Test
    fun `no button, no translation, nothing asked - no row`() {
        assertThat(InlineTranslateRule.showRow(button = false, translationShowing = false, askedFromMenu = false)).isFalse()
    }

    @Test
    fun `a message is checked once - the second ask comes from the cache without any work`() = runTest {
        LanguageDetections.clear()
        val dispatcher = StandardTestDispatcher(testScheduler)
        assertThat(LanguageDetections.cached("\$e1", "Salut, tu viens ce soir ?")).isNull()
        val first = LanguageDetections.detect("\$e1", "Salut, tu viens ce soir ?", dispatcher)
        assertThat(first.language).isEqualTo("fr")
        assertThat(LanguageDetections.cached("\$e1", "Salut, tu viens ce soir ?")).isSameInstanceAs(first)
        assertThat(LanguageDetections.detect("\$e1", "Salut, tu viens ce soir ?", dispatcher)).isSameInstanceAs(first)
        // An edited message (same event, new text) is checked again.
        assertThat(LanguageDetections.cached("\$e1", "Hey, are you coming tonight?")).isNull()
    }
}
