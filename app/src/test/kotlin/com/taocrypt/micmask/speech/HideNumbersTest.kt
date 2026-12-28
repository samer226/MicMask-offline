package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class HideNumbersTest {
    private fun h(t: String, lang: String = "en") = HideNumbers().apply(t, lang)
    private fun hidden(lang: String, vararg cases: Pair<String, String>) = assertEquals("", cases.filter { h(it.first, lang) != it.second }.joinToString("\n") { "${it.first} → ${h(it.first, lang)}, expected ${it.second}" })
    private fun stays(lang: String, vararg cases: String) = assertEquals("", cases.filter { h(it, lang) != it }.joinToString("\n") { "$it → ${h(it, lang)}" })

    @Test fun englishHidden() = hidden("en",
        "My number is 06 12 34 56 78." to "My number is number.",
        "Call +49 170 1234567 tonight" to "Call number tonight",
        "Call 1-800-555-1234, please" to "Call number, please",
        "Call one eight hundred five five five one two three four" to "Call number",
        "Call me at (212) 555-0147 after 6 pm." to "Call me at number after 6 pm.",
        "zero seven seven, zero zero, nine hundred, one two three" to "number",
        "I'm at example.com now" to "address now",
        "Card 4111-1111-1111-1111, ok?" to "Card number, ok?",
        "Card 4111, 1111, 1111, 1111, ok?" to "Card number, ok?",
        "It's oh six one two three four five six." to "It's number.",
        "oh six, um, twelve thirty-four fifty-six" to "number",
        "Code five five five, one two three." to "Code number.",
        "double oh seven one two three" to "double number",
        "PIN is 482913." to "PIN is number.",
        "It is 06. 12. 34. 56. 78. Three people know it." to "It is number. Three people know it.",
        "Pay GB82 WEST 1234 5698 7654 32 today" to "Pay number today",
        "Write to anna dot smith at gmail dot com please" to "Write to address please",
        "It is anna underscore smith at example dot co dot uk" to "It is address",
        "Mail anna.smith@example.co.uk now" to "Mail address now",
        "Mail anna+shop@mail.me and 0612345678." to "Mail address and number.",
        "See www.example.com/page." to "See address.",
        "Go to example dot com" to "Go to address")

    @Test fun frenchHidden() = hidden("fr",
        "Mon numéro est zéro six douze trente-quatre cinquante-six soixante-dix-huit." to "Mon numéro est numéro.",
        "zéro six quatre-vingt-dix-sept douze" to "numéro",
        "zéro six vingt-deux trente-quatre" to "numéro",
        "zéro quatre cent septante-sept douze trente-quatre cinquante-six" to "numéro",
        "Appelle le 06.12.34.56.78 demain" to "Appelle le numéro demain",
        "Appelle le 06\u00A012\u00A034\u00A056\u00A078 demain" to "Appelle le numéro demain",
        "C'est le 06 12 34 56 78, mille mercis" to "C'est le numéro, mille mercis",
        "06, 12, 34, 56, 78" to "numéro",
        "IBAN FR76 3000 6000 0112 3456 7890 189 merci" to "IBAN numéro merci",
        "Écris à jean point dupont arobase orange point fr" to "Écris à adresse",
        "Écris à marie tiret claire arobase hotmail point be" to "Écris à adresse",
        "Le site est www point exemple point fr" to "Le site est adresse")

    @Test fun arabicHidden() = hidden("ar",
        "رقمي صفر ستة واحد اثنين ثلاثة أربعة" to "رقمي رقم",
        "رقمي ٠٦١٢٣٤٥٦٧٨" to "رقمي رقم",
        "٠٦١٢٣٤٥٦٧٨" to "رقم",
        "اتصل على ٠٦ ١٢ ٣٤ ٥٦" to "اتصل على رقم",
        "اتصل على ٠٦، ١٢، ٣٤، ٥٦" to "اتصل على رقم",
        "صفر ستة خمسة وثلاثين اثنا عشر" to "رقم",
        "راسلني anna@gmail.com" to "راسلني عنوان",
        "راسلني سارة آت جيميل نقطة كوم" to "راسلني عنوان",
        "الموقع مثال نقطة كوم" to "الموقع عنوان")

    @Test fun ordinaryNumbersStay() {
        stays("en", "See you at 14:30.", "It costs 1299.99 dollars.", "That's $250000.", "It is 1 250 500 euros.", "Born in 1987.", "From 1990 to 2024.", "2019, 2020, 2021", "2019-2024", "She is 42 years old.", "2 or 3 people", "room 214",
            "Due 12/05/2024 at 10:00", "On 2024-05-12.", "On 12.05.2024.", "1,250,000 views", "two hundred thousand dollars", "Oh, two hundred fifty thousand six hundred twelve dollars", "I need 20, 30, 40 chairs", "one of the two", "Page 12 of 340", "between 100 and 200",
            "Look at the point I made.", "I will at some point be there.", "He paid one thousand two hundred thirty-four dollars and fifty-six cents.", "My zip code is 90210 and the pin is four eight two nine.", "Meet me at noon. Come on.", "Oh six people came.")
        stays("fr", "Rendez-vous à 9 h 45.", "Ça coûte 15 000 euros.", "2 millions 500 000 euros", "En 2023 ou 2024.", "J'ai vingt et un ans.", "cinq cent mille habitants", "deux cent cinquante mille six cent douze", "La chambre 214, au deuxième étage.", "À quel point tu es sûr ?",
            "quatre-vingt-dix-neuf", "mille neuf cent quatre-vingt-sept", "Le 12 mai 2024 à 8 heures.", "Ça fait 1 234,56 euros, ou 1.234,56 €.", "On est le quinze zéro trois deux mille vingt-quatre.")
        stays("ar", "الساعة ١٠:٣٠", "عمري خمسة وعشرين سنة", "عمري خمسة عشر سنة", "السعر ١٢٠٠ درهم", "سنة 2024", "شخصين أو ثلاثة", "الغرفة ٢١٤", "ثلاثة آلاف دولار", "عندي مئة وخمسين", "المبلغ ١٥٠٬٠٠٠ دينار", "الموعد يوم ١٢/٠٥/٢٠٢٤ الساعة ٩:٣٠")
    }

    @Test fun numberInParts() {
        val s = HideNumbers()
        assertEquals("It is oh six one two", s.apply("It is oh six one two", "en"))
        assertEquals("number, call me.", s.apply("three four five six, call me.", "en"))
        assertEquals("Room 214.", s.apply("Room 214.", "en"))
        assertEquals("300 guests came.", s.apply("300 guests came.", "en"))
        // two digits at a time, as French numbers are said
        assertEquals(listOf("C'est le zéro six.", "Douze.", "numéro.", "numéro.", "numéro.", "Voilà, 2 ou 3 fois."),
            listOf("C'est le zéro six.", "Douze.", "Trente-quatre.", "56.", "78.", "Voilà, 2 ou 3 fois.").map { s.apply(it, "fr") })
        // short answers aren't the start of one
        assertEquals(listOf("1200.", "1500 with the case.", "Twenty-one.", "2024 was good.", "It is 0.5.", "1200 people voted."),
            listOf("1200.", "1500 with the case.", "Twenty-one.", "2024 was good.", "It is 0.5.", "1200 people voted.").map { s.apply(it, "en") })
    }

    @Test fun findSaysWhere() {
        val t = "Mail anna@gmail.com or call ٠٦ 12 34 56 78 today."
        assertEquals(listOf("anna@gmail.com" to true, "٠٦ 12 34 56 78" to false), HideNumbers().find(t).map { (at, address) -> t.substring(at) to address })
        assertEquals(emptyList<Any>(), HideNumbers().find(""))
    }

    /** Typed text can be anything: no regular expression may run away on it */
    @Test(timeout = 5000) fun oddTextIsQuick() { listOf("_", "a_", "a.", "a ", "a dot ", "1 ", "1.", "one ", "1111 ", "http://", "ab12 ").forEach { h(it.repeat(4000 / it.length)) } }

    @Test fun onlyWhenSwitchedOn() {
        assertEquals("Call 0612345678", SpeechFilter.clean("Call 0612345678", false, emptyList()))
        assertEquals("Call number", SpeechFilter.clean("Um, call 0612345678", true, emptyList(), HideNumbers(), "en"))
    }
}
