/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.detect

import java.lang.Character.UnicodeScript

/**
 * Fork (Matrix Chat, chagai.36): which language is this chat message in? Decided **on the phone**,
 * in plain Kotlin — no model download, no Google Play services, no library, and the text never
 * leaves the app for this.
 *
 * Two steps:
 * 1. **The writing system.** Hebrew, Arabic, Cyrillic, Greek, Chinese, Japanese, Korean, Thai… are
 *    recognised by their letters, which is as good as certain even for one word.
 * 2. **Latin letters** (English, German, French, Italian, Spanish, Portuguese, Dutch, Turkish,
 *    Polish, Swedish, Danish, Romanian): every word is looked up in each language's list of very
 *    common words; a word found in several languages counts for each of them in equal parts.
 *    Typical letters (ß, ñ, ç, ł, ı…) and word endings (-ing, -ung, -zione…) add a little.
 *
 * The detector only **scores**; whether that is sure enough to show a "Translate" button is decided
 * by [Detection.isConfidentlyNoneOf] against the languages he reads — unsure always means "no
 * button" (long-press → Translate is always there).
 */
object LanguageDetector {
    /** Longer messages are judged by their beginning; keeps the work tiny. */
    private const val MAX_CHARS = 800

    fun detect(text: String): Detection {
        val clean = strip(text.take(MAX_CHARS))
        val counts = HashMap<UnicodeScript, Int>()
        var letters = 0
        var kana = 0
        for (ch in clean) {
            if (!Character.isLetter(ch)) continue
            val script = UnicodeScript.of(ch.code)
            if (script == UnicodeScript.COMMON || script == UnicodeScript.INHERITED) continue
            letters++
            if (script == UnicodeScript.HIRAGANA || script == UnicodeScript.KATAKANA) kana++
            counts[script] = (counts[script] ?: 0) + 1
        }
        if (letters == 0) return Detection.unsure(Detection.Reason.TooShort)
        val (script, n) = counts.maxByOrNull { it.value }!!.let { it.key to it.value }
        // Japanese mixes kana with Chinese characters: that is one language, not a mix.
        val japanese = kana > 0 && kana + (counts[UnicodeScript.HAN] ?: 0) >= letters * SCRIPT_SHARE
        if (!japanese && n < letters * SCRIPT_SHARE) return Detection.unsure(Detection.Reason.Mixed)
        if (japanese) return if (letters < MIN_LETTERS_CJK) Detection.unsure(Detection.Reason.TooShort) else Detection.script("ja", setOf("ja"))
        if (script == UnicodeScript.LATIN) return latin(clean)
        val min = if (script == UnicodeScript.HAN || script == UnicodeScript.HANGUL) MIN_LETTERS_CJK else MIN_LETTERS_SCRIPT
        if (n < min) return Detection.unsure(Detection.Reason.TooShort)
        return when (script) {
            UnicodeScript.HEBREW -> Detection.script("he", setOf("he", "yi"))
            UnicodeScript.ARABIC -> Detection.script(
                when {
                    clean.any { it in "پچژگ" } -> "fa"
                    clean.any { it in "ٹڈڑںے" } -> "ur"
                    else -> "ar"
                },
                setOf("ar", "fa", "ur", "ps", "ku"),
            )
            UnicodeScript.CYRILLIC -> Detection.script(
                when {
                    clean.any { it in "іїєґІЇЄҐ" } -> "uk"
                    clean.any { it in "ўЎ" } -> "be"
                    else -> "ru"
                },
                setOf("ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "mn", "tg"),
            )
            UnicodeScript.GREEK -> Detection.script("el", setOf("el"))
            UnicodeScript.HAN -> Detection.script("zh", setOf("zh", "ja"))
            UnicodeScript.HANGUL -> Detection.script("ko", setOf("ko"))
            UnicodeScript.THAI -> Detection.script("th", setOf("th"))
            UnicodeScript.DEVANAGARI -> Detection.script("hi", setOf("hi", "mr", "ne"))
            UnicodeScript.ARMENIAN -> Detection.script("hy", setOf("hy"))
            UnicodeScript.GEORGIAN -> Detection.script("ka", setOf("ka"))
            UnicodeScript.BENGALI -> Detection.script("bn", setOf("bn"))
            UnicodeScript.TAMIL -> Detection.script("ta", setOf("ta"))
            UnicodeScript.ETHIOPIC -> Detection.script("am", setOf("am", "ti"))
            // A writing system we have no name for: certainly not Latin, Hebrew, Arabic or Cyrillic.
            else -> Detection.script("und-" + script.name.lowercase(), emptySet())
        }
    }

    // --- Latin: common words, typical letters, typical endings ------------------------------

    private fun latin(clean: String): Detection {
        // Every different word counts once: "no no no no" or "ha ha ha ha" is one word, not four.
        val tokens = WORD.findAll(clean.lowercase()).map { it.value }.filter { it !in LatinWords.neutral }.distinct().toList()
        val letterCount = tokens.sumOf { it.length }
        if (tokens.size < MIN_WORDS || letterCount < MIN_LETTERS_LATIN) return Detection.unsure(Detection.Reason.TooShort)
        val scores = HashMap<String, Double>()
        fun add(lang: String, value: Double) {
            scores[lang] = (scores[lang] ?: 0.0) + value
        }
        for (token in tokens) {
            val langs = LatinWords.languagesOf(token)
            if (langs != null) {
                // A one-letter word ("a", "i", "o", the "t" of "don't") says little.
                val weight = (if (token.length == 1) 0.5 else 1.0) / langs.size
                langs.forEach { add(it, weight) }
            } else if (token.length >= 5) {
                LatinWords.endings.firstOrNull { token.endsWith(it.first) }?.second?.let { ls -> ls.forEach { add(it, ENDING_WEIGHT / ls.size) } }
            }
        }
        var letterHints = 0.0
        for (ch in clean.lowercase()) {
            val ls = LatinWords.letters[ch] ?: continue
            if (letterHints >= MAX_LETTER_HINTS) break
            letterHints += LETTER_WEIGHT
            ls.forEach { add(it, LETTER_WEIGHT / ls.size) }
        }
        if (scores.isEmpty()) return Detection.unsure(Detection.Reason.NoSignal)
        val top = scores.maxByOrNull { it.value }!!.key
        return Detection(language = top, alternatives = emptySet(), scores = scores, words = tokens.size, reason = Detection.Reason.Words)
    }

    /** Links, mentions, room/user ids, e-mail addresses, code and numbers say nothing about the language. */
    private fun strip(text: String): String = text
        .replace(CODE_BLOCK, " ")
        .replace(INLINE_CODE, " ")
        .replace(URL, " ")
        .replace(MATRIX_ID, " ")
        .replace(EMAIL, " ")
        .replace(MENTION, " ")

    private val CODE_BLOCK = Regex("```[\\s\\S]*?```")
    private val INLINE_CODE = Regex("`[^`\\n]*`")
    private val URL = Regex("(?i)\\b(?:https?://|www\\.|matrix:|mxc://)\\S+")
    private val MATRIX_ID = Regex("[@!#$][\\w.=\\-/+]+:[\\w.\\-]+(?::\\d+)?")
    private val EMAIL = Regex("[\\w.+\\-]+@[\\w\\-]+(?:\\.[\\w\\-]+)+")
    private val MENTION = Regex("(?<!\\S)@\\S+")
    private val WORD = Regex("\\p{L}+")

    /** The main writing system must make up this share of the letters; below it the text is "mixed". */
    private const val SCRIPT_SHARE = 0.7
    private const val MIN_LETTERS_SCRIPT = 4
    private const val MIN_LETTERS_CJK = 2
    private const val MIN_WORDS = 3
    private const val MIN_LETTERS_LATIN = 10
    private const val ENDING_WEIGHT = 0.5
    private const val LETTER_WEIGHT = 0.5
    private const val MAX_LETTER_HINTS = 3.0
}

/**
 * What the detector found. [language] is its best guess (ISO 639-1; null = nothing to go on);
 * [isConfidentlyNoneOf] is the only question the "Translate" button asks.
 */
data class Detection(
    val language: String?,
    /** For a writing system shared by several languages (Cyrillic, Arabic…): all of them. */
    val alternatives: Set<String>,
    /** Latin text: the score of every language that got one. */
    val scores: Map<String, Double>,
    /** Latin text: how many different words were looked at. */
    val words: Int,
    val reason: Reason,
) {
    enum class Reason { Script, Words, TooShort, Mixed, NoSignal }

    /**
     * True only when the text is **surely in a language that is not in [read]**:
     * - another writing system than any language he reads uses; or
     * - Latin letters with clear evidence for one foreign language (at least [MIN_SCORE] worth of
     *   its words), enough known words overall (all scores together at least [MIN_COVERAGE] of the
     *   different words — a list of names with two chance hits is not enough) and little for any
     *   language he reads (at most [MAX_READ_SHARE] of the foreign score — so an English/French
     *   mix stays "unsure").
     *
     * Too short, mixed, emoji-only, unknown words → false.
     */
    fun isConfidentlyNoneOf(read: Collection<String>): Boolean {
        val lang = language ?: return false
        val known = read.mapTo(HashSet()) { normalize(it) }
        return when (reason) {
            Reason.Script -> lang !in known && alternatives.none { it in known }
            Reason.Words -> {
                if (lang in known) return false
                val top = scores[lang] ?: return false
                val bestRead = scores.filterKeys { it in known }.values.maxOrNull() ?: 0.0
                top >= MIN_SCORE && scores.values.sum() >= MIN_COVERAGE * words && bestRead <= MAX_READ_SHARE * top
            }
            else -> false
        }
    }

    companion object {
        const val MIN_SCORE = 2.0
        const val MIN_COVERAGE = 0.3
        const val MAX_READ_SHARE = 0.4

        fun unsure(reason: Reason) = Detection(null, emptySet(), emptyMap(), 0, reason)

        fun script(language: String, alternatives: Set<String>) = Detection(language, alternatives, emptyMap(), 0, Reason.Script)

        /** "EN", "en-GB", "iw" → "en", "en", "he". */
        fun normalize(code: String): String = when (val c = code.trim().lowercase().substringBefore('-').substringBefore('_')) {
            "iw" -> "he"
            "ji" -> "yi"
            "in" -> "id"
            "nb", "nn" -> "no"
            else -> c
        }
    }
}
