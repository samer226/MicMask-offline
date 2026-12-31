package com.taocrypt.micmask

import com.taocrypt.micmask.speech.SpeechKind
import com.taocrypt.micmask.speech.SpeechModel
import com.taocrypt.micmask.speech.SpeechModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class LibraryTest {
    private val info = RecInfo(RecInfo.AI, "Anna \"x\"", "ai|anna|2.0", "Pitch 2\nIndex 30%", "fr", 1766000000000, listOf("work", "Ja"), -21.5f, "مرحبا\n\"ok\"", true, true, cue = "bye, 3anjad")

    @Test fun detailsSurviveSavingAndDamage() {
        assertEquals(info, RecInfo.decode(info.encode())); assertEquals(RecInfo(), RecInfo.decode("{}"))
        assertNull(RecInfo.decode("")); assertNull(RecInfo.decode("[1]")); assertNull(RecInfo.decode("{\"a\":"))
        assertEquals(RecInfo(tags = listOf("1", "b")), RecInfo.decode("""{"tags":[1,"b","b"],"loud":"NaN","fav":"yes","created":"x"}"""))
    }

    @Test fun tagsAreSplitAndCleaned() { assertEquals(listOf("a", "b c", "D"), RecInfo.tags(" a, b c；D ,,A")); assertTrue(RecInfo.tags(" , ").isEmpty()) }

    @Test fun filtersCombine() {
        fun s(pack: String, i: RecInfo?) = SoundBoard.Sound(SoundBoard.REC + pack, "n", File("n"), i)
        val l = listOf(s("calls", info), s("calls", info.copy(lang = "ar", tags = emptyList())), s("fun", info.copy(source = RecInfo.TTS)), s("fun", null))
        fun n(f: RecFilter) = l.count { f.fits(it) }
        assertEquals(4, n(RecFilter())); assertEquals(2, n(RecFilter(group = SoundBoard.REC + "calls"))); assertEquals(2, n(RecFilter(tag = "WORK"))); assertEquals(1, n(RecFilter(source = RecInfo.AI, lang = "fr")))
        assertEquals(3, n(RecFilter(voice = info.voice))); assertEquals(0, n(RecFilter(group = SoundBoard.REC + "fun", lang = "ar")))
    }

    @Test fun loudnessIgnoresPauses() {
        val sr = SoundBoard.SR; val tone = ShortArray(sr) { (3276.7 * sin(2 * PI * 300 * it / sr)).toInt().toShort() }
        assertEquals(-23f, RecInfo.loudness(tone), 0.3f); assertEquals(-23f, RecInfo.loudness(tone + ShortArray(sr * 3)), 0.3f); assertEquals(-90f, RecInfo.loudness(ShortArray(sr)), 0f); assertEquals(-90f, RecInfo.loudness(ShortArray(0)), 0f)
    }

    @Test fun arabicTextGetsAVoiceThatCanReadIt() {
        val en = SpeechModel(SpeechKind.VITS, "vits-piper-en_US-amy-low", "en"); val ar = SpeechModel(SpeechKind.VITS, "vits-piper-ar_JO-kareem-medium-int8", "ar"); val many = SpeechModel(SpeechKind.KOKORO, "kokoro-multi", "")
        assertEquals("ar", SpeechModels.langOf(SpeechKind.VITS, ar.name)); assertEquals("ar", SpeechModels.langOf(SpeechKind.VITS, "vits-piper-ar_JO-SA_miro-high")); assertEquals("fr", SpeechModels.langOf(SpeechKind.VITS, "vits-piper-fr_FR-siwis-low-int8"))
        assertEquals(ar, SpeechModels.voiceFor("مرحبا", en, listOf(en, ar))); assertNull(SpeechModels.voiceFor("مرحبا", en, listOf(en))); assertEquals(en, SpeechModels.voiceFor("hello", en, listOf(ar, en))); assertEquals(many, SpeechModels.voiceFor("مرحبا", many, listOf(many, ar)))
    }
}
