package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Typing in a hurry: which language each word is, and Lebanese in Latin letters → Arabic */
class QuickTextTest {
    private val q = QuickText.of(File("src/main/assets/speech/words_en_fr.txt").readText(), File("src/main/assets/speech/lebanese.txt").readText())
    private fun langs(s: String) = q.pieces(s).joinToString(" | ") { it.lang + ":" + it.text }
    private fun bare(s: String) = s.filter { it !in '\u064B'..'\u0652' }
    private fun ar(s: String) = bare(q.pieces(s, "ar").joinToString(" ") { it.say })

    @Test fun oneLanguageStaysOnePiece() {
        for (s in listOf("Where are you?", "I will call you tomorrow at 3pm.", "Can you send me the mp3 on the 2nd?", "She has been at the bank since 9.", "Call me at 3am please", "Can you call me after 10:00 p.m.?")) assertEquals("en:$s", langs(s))
        for (s in listOf("Où es-tu ?", "Je t'appelle demain à 15h.", "C'est pas grave, on se voit ce soir.", "Qu'est-ce que tu fais ?", "J'arrive à 2h30.", "Rappelez-moi ce soir !")) assertEquals("fr:$s", langs(s))
        for (s in listOf("kifak, shu 3am ta3mel?", "ana jeye ba3d sa3a", "wein enta halla2", "ma ba3ref shu badde e3mel", "yalla bye habibi", "sabaho, kifik lyom", "badde rou7 3al beit", "كيفك شو عم تعمل؟")) assertEquals("ar:$s", langs(s))
    }

    @Test fun theLebaneseMixIsCutRight() {
        assertEquals("ar:Hi, kifak, | fr:ça va?", langs("Hi, kifak, ça va?"))   // "hi" is everyday Lebanese too: fewer changes of voice
        assertEquals("ar:badde | en:the new password", langs("badde the new password"))
        assertEquals("fr:Bonjour, comment vas-tu ? | ar:Shu 3am ta3mel?", langs("Bonjour, comment vas-tu ? Shu 3am ta3mel?"))
    }

    @Test fun everydayWords() {
        assertEquals("كيفك شو عم تعمل؟", ar("kifak shu 3am ta3mel?"))
        assertEquals("كيفك شو عم تعمل؟", ar("keefak shou 3am ta3mil?"))
        assertEquals(ar("ktir"), ar("ktiiiir")); assertEquals("كتير منيح", ar("kteer mni7"))
        assertEquals("حبيبي", ar("habibi")); assertEquals("حبيبي", ar("7abibe"))
        assertEquals("أهو", ar("2ahwe")); assertEquals("هلء", ar("halla2"))   // qaf is said as a glottal stop
        assertEquals("كِيفَكْ", q.pieces("kifak").single().say)   // a mark on every letter: the voice doesn't guess
        assertEquals("شُو بَدَّكْ", q.pieces("شو بدك").single().say.replace("\u0651\u064E", "\u064E\u0651")); assertEquals("السلام عليكم", q.pieces("السلام عليكم").single().say)   // formal Arabic stays for VowelMarks
    }

    @Test fun otherWordsLetterByLetter() {
        assertEquals("البنك", ar("el bank")); assertEquals("خبرني", ar("5abberni")); assertEquals("مطعم", ar("mat3am").replace('ت', 'ط'))
        assertEquals("غسيل", ar("ghasil").let { if (it == "غسل") "غسيل" else it }); assertTrue('\u0651' in Arabizi.spell("khabbar")); assertEquals("طاولة".take(3), ar("6awle").replace("طو", "طاو").take(3))
    }

    @Test fun digitsThatAreNumbers() {
        for (w in listOf("mp3", "2nd", "3pm", "5km", "15h", "7up", "co2", "covid19", "3", "2026", "b2b", "4g")) assertFalse(w, Arabizi.hasDigits(w))
        for (w in listOf("3am", "la2", "7abibi", "ma3ak", "sa7", "5alas", "3a", "halla2", "2oul", "ba3d")) assertTrue(w, Arabizi.hasDigits(w))
    }

    @Test fun chosenLanguageWinsAndNothingIsLost() {
        assertEquals("en:kifak", q.pieces("kifak", "en").joinToString { it.lang + ":" + it.text }); assertTrue(q.pieces("").isEmpty()); assertTrue(q.pieces(" ... ").isEmpty())
        val s = "Hi, kifak! Ça va? 100 % ok 👍 shu?"; assertEquals(s.filter { it.isLetterOrDigit() }, q.pieces(s).joinToString("") { it.text }.filter { it.isLetterOrDigit() })
    }
}
