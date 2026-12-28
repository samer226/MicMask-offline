package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class TellingTest {
    private fun marks(lang: String, vararg text: String, own: List<String> = emptyList()): List<String> {
        val l = text.map { SpeechLine(0, lang, it) }
        return Telling.find(l, own).flatMapIndexed { i, r -> r.map { text[i].substring(it) } }
    }

    @Test fun numbersAndMailAreMarkedWhereTheyAre() {
        assertEquals(listOf("06 12 34 56 78"), marks("fr", "Mon numéro, c'est le 06 12 34 56 78, merci."))
        assertEquals(listOf("anna.smith@gmail.com"), marks("en", "Write to anna.smith@gmail.com please"))
        assertEquals(listOf("0612345678"), marks("en", "The number is number 0612345678."))
        assertEquals(listOf("٠٦١٢٣٤٥٦٧٨"), marks("ar", "رقمي ٠٦١٢٣٤٥٦٧٨ شكرا"))
    }

    @Test fun namesAfterTheUsualWords() {
        assertEquals(listOf("Anna Smith"), marks("en", "Hello, my name is Anna Smith and I call about the car."))
        assertEquals(listOf("Zoé"), marks("fr", "Bonjour, je m'appelle Zoé, enchantée."))
        assertEquals(listOf("Zoé"), marks("fr", "Bonjour, je m’appelle Zoé et toi ?"))
        assertEquals(listOf("سمير خليل"), marks("ar", "مرحبا أنا إسمي سمير خليل، كيف حالك"))
        assertEquals(listOf("سمير"), marks("ar", "اسمي سمير وأنا هنا"))
        assertEquals(listOf("Peter"), marks("en", "Hi, this is Peter from work."))
        assertEquals(emptyList<String>(), marks("en", "I'm tired and this is good. I'M GOING HOME.", "What is your name?"))
    }

    @Test fun placesAndStreets() {
        assertEquals(listOf("12 rue de la Paix"), marks("fr", "On se voit au 12 rue de la Paix."))
        assertEquals(listOf("Lyon"), marks("fr", "J'habite à Lyon."))
        assertEquals(listOf("221 Baker Street"), marks("en", "Come to 221 Baker Street, second floor"))
        assertEquals(listOf("دبي"), marks("ar", "أنا أسكن في دبي."))
        assertEquals(emptyList<String>(), marks("en", "There are 5 people in the street. I have 2 cars."))
    }

    @Test fun theUsersOwnWords() {
        assertEquals(listOf("Zoe", "ZOE"), marks("en", "Ask Zoe. ZOE knows, Zoeller doesn't.", own = listOf("Zoé")))
        assertEquals(listOf("لأحمد", "احمد"), marks("ar", "قلت لأحمد إن احمد هنا", own = listOf("أحمد")))
        assertEquals(listOf("C++ (x)"), marks("en", "I use C++ (x) here", own = listOf("c++ (x)")))
    }

    @Test fun aNumberSaidInTwoSentences() = assertEquals(listOf("zero six one two three four", "five six seven eight"), marks("en", "zero six one two three four", "five six seven eight"))
}
