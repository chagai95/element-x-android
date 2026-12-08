/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.detect

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** Realistic short chat messages: what the on-phone language check makes of them. */
class LanguageDetectorTest {
    private val read = listOf("en", "de", "he")

    private fun assertLanguage(expected: String, vararg messages: String) = messages.forEach {
        assertWithMessage(it).that(LanguageDetector.detect(it).language).isEqualTo(expected)
    }

    private fun assertForeign(readLanguages: List<String>, vararg messages: String) = messages.forEach {
        val d = LanguageDetector.detect(it)
        assertWithMessage("$it → $d").that(d.isConfidentlyNoneOf(readLanguages)).isTrue()
    }

    private fun assertNotForeign(readLanguages: List<String>, vararg messages: String) = messages.forEach {
        val d = LanguageDetector.detect(it)
        assertWithMessage("$it → $d").that(d.isConfidentlyNoneOf(readLanguages)).isFalse()
    }

    @Test
    fun `English chat messages are English and never foreign`() {
        val messages = arrayOf(
            "Hey, are you coming tonight?",
            "Can you send me the address please?",
            "I'll be there in 10 minutes",
            "Thanks a lot, see you tomorrow!",
            "Did you get my message about the flat?",
            "No worries, we can do it next week",
            "What time does the train leave?",
            "I don't think that's a good idea",
            "Happy birthday!! Hope you have a great day",
            "Let me know when you're home",
            "Sounds good, I will call you later",
            "Where are you? We are waiting outside",
        )
        assertLanguage("en", *messages)
        assertNotForeign(read, *messages)
        assertNotForeign(listOf("en"), *messages)
    }

    @Test
    fun `German chat messages are German and never foreign for him`() {
        val messages = arrayOf(
            "Kommst du heute Abend?",
            "Ich bin gleich da, warte kurz",
            "Danke dir, bis morgen!",
            "Hast du meine Nachricht gesehen?",
            "Kein Problem, wir können das nächste Woche machen",
            "Wann fährt der Zug?",
            "Alles Gute zum Geburtstag!",
            "Sag mir Bescheid wenn du zuhause bist",
            "Ich weiss nicht ob das eine gute Idee ist",
            "Wo bist du? Wir warten draussen",
            "Merci vielmal, das ist sehr nett von dir",
        )
        assertLanguage("de", *messages)
        assertNotForeign(read, *messages)
    }

    @Test
    fun `German is foreign for somebody who only reads English`() {
        assertForeign(
            listOf("en"),
            "Kommst du heute Abend?",
            "Ich bin gleich da, warte kurz",
            "Hast du meine Nachricht gesehen?",
            "Kein Problem, wir können das nächste Woche machen",
        )
    }

    @Test
    fun `Hebrew is recognised by its letters, and is not foreign for him`() {
        val messages = arrayOf("מה נשמע? נתראה מחר", "תודה רבה!", "אני בדרך, עוד עשר דקות", "שלום")
        assertLanguage("he", *messages)
        assertNotForeign(read, *messages)
        assertForeign(listOf("en", "de"), *messages)
    }

    @Test
    fun `French, Italian and Spanish are foreign`() {
        val french = arrayOf(
            "Salut, tu viens ce soir ?",
            "Je suis en retard, désolé",
            "Merci beaucoup, à demain !",
            "Tu peux m'envoyer l'adresse s'il te plaît ?",
            "On se voit la semaine prochaine, pas de problème",
            "Bonjour, ça va ?",
            "Je ne sais pas si c'est une bonne idée",
        )
        val italian = arrayOf(
            "Ciao, come stai? Ci vediamo domani",
            "Grazie mille, a domani!",
            "Sono in ritardo, scusa",
            "Mi puoi mandare l'indirizzo per favore?",
            "Non so se è una buona idea",
            "Dove sei? Ti sto aspettando fuori",
        )
        val spanish = arrayOf(
            "Hola, ¿cómo estás? Nos vemos mañana",
            "Muchas gracias, hasta luego",
            "Llego tarde, lo siento",
            "¿Me puedes mandar la dirección por favor?",
            "No sé si es una buena idea",
            "¿Dónde estás? Te estoy esperando fuera",
        )
        assertLanguage("fr", *french)
        assertLanguage("it", *italian)
        assertLanguage("es", *spanish)
        assertForeign(read, *french, *italian, *spanish)
    }

    @Test
    fun `Arabic and Russian are recognised by their letters and are foreign`() {
        val arabic = arrayOf("مرحبا، كيف حالك؟", "شكرا جزيلا", "أنا في الطريق")
        val russian = arrayOf("Привет, как дела?", "Спасибо большое!", "Я уже в пути, буду через десять минут")
        assertLanguage("ar", *arabic)
        assertLanguage("ru", *russian)
        assertForeign(read, *arabic, *russian)
        // Somebody who reads Russian does not get a button on Russian — and neither does a reader of
        // Ukrainian, because Cyrillic alone does not tell the two apart for sure.
        assertNotForeign(listOf("en", "ru"), *russian)
        assertNotForeign(listOf("en", "uk"), *russian)
    }

    @Test
    fun `other languages - Dutch, Portuguese, Turkish, Polish, Greek, Chinese`() {
        assertLanguage("nl", "Hoe gaat het met je? Ik kom morgen", "Dank je wel, tot morgen!")
        assertLanguage("pt", "Olá, tudo bem? Vejo você amanhã", "Muito obrigado, até logo")
        assertLanguage("tr", "Merhaba, nasılsın? Yarın görüşürüz", "Çok teşekkür ederim, iyi geceler")
        assertLanguage("pl", "Cześć, jak się masz? Do zobaczenia jutro", "Dziękuję bardzo, dobranoc")
        assertLanguage("el", "Γεια σου, τι κάνεις;")
        assertLanguage("zh", "你好，明天见")
        assertLanguage("ja", "こんにちは、また明日")
        assertForeign(
            read,
            "Hoe gaat het met je? Ik kom morgen",
            "Olá, tudo bem? Vejo você amanhã",
            "Merhaba, nasılsın? Yarın görüşürüz",
            "Cześć, jak się masz? Do zobaczenia jutro",
            "Γεια σου, τι κάνεις;",
            "你好，明天见",
        )
    }

    @Test
    fun `mixed English and German is never foreign for him`() {
        assertNotForeign(
            read,
            "Danke dir, see you tomorrow!",
            "Ok I'll come später, bin noch at work",
            "Das Meeting ist morgen at 10, can you join?",
            "Super, dann bis later",
            "Ich schick dir the link gleich",
        )
    }

    @Test
    fun `a foreign sentence mixed with a language he reads is unsure, so no button`() {
        assertNotForeign(
            read,
            "Ok super, on se voit demain at the station, I will call you when I am there",
            "Das ist ein Restaurant, il s'appelle Chez Marie, wir gehen heute hin",
        )
    }

    @Test
    fun `Hebrew mixed with English words - mostly Hebrew counts as Hebrew, half-half is unsure`() {
        assertLanguage("he", "אני בפגישה עכשיו, אתקשר אליך אחר כך ok")
        val half = LanguageDetector.detect("meeting tomorrow מחר בבוקר")
        assertWithMessage(half.toString()).that(half.reason).isEqualTo(Detection.Reason.Mixed)
        assertNotForeign(listOf("en"), "meeting tomorrow מחר בבוקר")
    }

    @Test
    fun `too short, emoji-only, numbers, links and names are unsure - no button`() {
        val unsure = arrayOf(
            "ok",
            "Merci",
            "Oui oui",
            "👍",
            "😂😂😂",
            "12:30",
            "",
            "   ",
            "https://example.org/un/article/en/francais/sur/les/vacances",
            "@marie:example.org",
            "Hahaha lol",
            "Ciao ciao",
            "Pizza?",
            "Marco Rossi",
            "כן",
        )
        unsure.forEach {
            val d = LanguageDetector.detect(it)
            assertWithMessage("$it → $d").that(d.isConfidentlyNoneOf(read)).isFalse()
            assertWithMessage("$it → $d").that(d.isConfidentlyNoneOf(emptyList())).isFalse()
        }
    }

    @Test
    fun `Swiss German dialect and transliterated Hebrew do not get a button`() {
        assertNotForeign(read, "Hoi zäme, chunsch hüt au?", "Ma nishma achi, hakol beseder?", "Sali, wie gahts dir so?")
    }

    @Test
    fun `English with foreign-looking words stays English`() {
        assertNotForeign(
            read,
            "No problem, come in",
            "I am in a bar with Marco and Giulia",
            "Pizza or pasta tonight?",
            "Me too man, see you at the piazza",
            "We had a croissant and a café au lait in Paris",
            "The restaurant is called La Dolce Vita",
        )
    }

    @Test
    fun `links and mentions inside a message are ignored`() {
        assertLanguage("fr", "Regarde ça, c'est très bien fait https://www.youtube.com/watch?v=the-best-of-english-songs")
        assertLanguage("en", "@giovanni.rossi:chagai.website can you look at this please")
    }

    @Test
    fun `language codes are normalised`() {
        val hebrew = LanguageDetector.detect("מה נשמע? נתראה מחר")
        assertWithMessage("iw").that(hebrew.isConfidentlyNoneOf(listOf("iw"))).isFalse()
        assertWithMessage("HE").that(hebrew.isConfidentlyNoneOf(listOf("HE"))).isFalse()
        val french = LanguageDetector.detect("Salut, tu viens ce soir ?")
        assertWithMessage("fr-CH").that(french.isConfidentlyNoneOf(listOf("fr-CH"))).isFalse()
    }
}
