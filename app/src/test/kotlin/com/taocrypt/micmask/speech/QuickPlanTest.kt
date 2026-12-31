package com.taocrypt.micmask.speech

import com.taocrypt.micmask.RecInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** "Speak": which voice says what, recordings in place of words, and the recognisers for dictating */
class QuickPlanTest {
    private val q = QuickText.of(File("src/main/assets/speech/words_en_fr.txt").readText(), File("src/main/assets/speech/lebanese.txt").readText())
    private fun v(l: String, k: SpeechKind = SpeechKind.VITS) = SpeechModel(k, "voice-$l", l)
    private val en = v("en"); private val fr = v("fr"); private val ar = v("ar"); private val all = listOf(en, fr, ar)
    private fun plan(t: String, vs: List<SpeechModel> = all, chosen: SpeechModel? = null, lang: String = "", cues: List<Pair<String, String>> = emptyList()) = QuickPlan.of(t, q, vs, chosen, lang, cues)

    @Test fun everyLanguageGetsItsVoice() {
        assertEquals(listOf(en to "How are you today?", ar to "شُو عَمْ تَعْمِلْ؟", fr to "On se voit ce soir."), plan("How are you today? Shu 3am ta3mel? On se voit ce soir.").map { it.voice to it.text })
        assertEquals(listOf(true, false), plan("kifak").map { it.marked } + plan("السلام عليكم").map { it.marked })   // formal Arabic is left to the vowel model
    }

    @Test fun missingVoices() {
        assertEquals("ar", assertThrows(QuickPlan.NoVoice::class.java) { plan("kifak", listOf(en, fr)) }.lang)
        assertEquals(listOf(en), plan("On se voit ce soir.", listOf(ar, en)).map { it.voice })   // better an accent than nothing
        val kokoro = v("", SpeechKind.KOKORO); assertEquals(listOf(kokoro), plan("On se voit ce soir.", listOf(ar, kokoro)).map { it.voice })
    }

    @Test fun oneVoiceForEverything() {
        assertEquals(listOf(en to "kifak"), plan("kifak", chosen = en).map { it.voice to it.text })
        assertEquals(listOf(ar), plan("كيفك", chosen = en).map { it.voice })
        assertEquals(listOf(ar to "كِيفَكْ"), plan("kifak", chosen = ar).map { it.voice to it.text })
    }

    @Test fun aRecordingInPlaceOfItsWords() {
        val c = listOf("bye" to "R1", "bye bye" to "R2", "3anjad" to "R3")
        assertEquals(listOf(null to "3anjad", en to "I have to go now", null to "Bye bye"), plan("3anjad, I have to go now Bye bye!", cues = c).map { it.voice to it.text })
        assertEquals(listOf("R3", "R2"), plan("3anjad, I have to go now Bye bye!", cues = c).mapNotNull { it.rec })
        assertTrue(plan("goodbye everyone", cues = c).none { it.rec != null })   // whole words only
        val r = RecInfo.decode(RecInfo(cue = "bye, ciao").encode())!!; assertEquals(listOf("bye", "ciao"), RecInfo.tags(r.cue)); assertEquals("", RecInfo.decode("{}")!!.cue)
    }

    @Test fun longTextComesInShortPieces() {
        val s = "I wanted to tell you that I will be late today, because the car broke down on the way home, and nobody is here to help me. Call me."
        val p = plan(s); assertTrue(p.size >= 3); assertTrue(p.all { it.text.length <= 80 }); assertEquals(s.filter { it.isLetter() }, p.joinToString("") { it.text }.filter { it.isLetter() })
        assertTrue(plan("  ...  ").isEmpty())
    }

    @Test fun wordsWithMarksStay() {
        assertEquals("كِيفَكْ الأَكْلْ", VowelMarks.keep("كِيفَكْ الأكل", "كَيْفَكَ الأَكْلُ").replace("الأَكْلُ", "?"))
        assertEquals("المَدِينِ", VowelMarks.spoken("المَدِينَةِ")); assertEquals("الغُرْفِ؟", VowelMarks.spoken("الغُرْفَةُ؟")); assertEquals("سَاعَا", VowelMarks.spoken("سَاعَةٌ"))
        assertTrue(VowelMarks.complete("كِيفَكْ, ok؟")); assertTrue(!VowelMarks.complete("كِيفَكْ سيف"))
    }

    @Test fun equallyLoud() { assertEquals(1f, QuickPlan.gain(-19f), 0.01f); assertEquals(2f, QuickPlan.gain(-40f), 0f); assertEquals(1f, QuickPlan.gain(-90f), 0f) }

    @Test fun recognisersForDictating() {
        fun m(n: String) = SpeechModel(SpeechKind.ASR, n, SpeechModels.langOf(SpeechKind.ASR, n))
        val moonAr = m("sherpa-onnx-moonshine-base-ar-quantized-2026-02-27"); val moonEn = m("sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27"); val nemo = m("sherpa-onnx-nemo-fast-conformer-ctc-en-de-es-fr-14288-int8"); val whisper = m("sherpa-onnx-whisper-tiny")
        assertEquals(listOf("ar", "en", "", ""), listOf(moonAr, moonEn, nemo, whisper).map { it.lang })
        val l = listOf(moonAr, nemo, whisper)
        assertEquals(moonAr, SpeechModels.asrFor(l, "ar", whisper.rel)); assertEquals(whisper, SpeechModels.asrFor(l, "fr", whisper.rel)); assertEquals(nemo, SpeechModels.asrFor(l, "fr", ""))
        assertEquals(whisper, SpeechModels.asrFor(listOf(nemo, whisper), "ar", "")); assertNull(SpeechModels.asrFor(listOf(nemo), "ar", nemo.rel)); assertNull(SpeechModels.asrFor(emptyList(), "", ""))
        assertEquals(whisper, SpeechModels.asrFor(l, "", ""))   // the language isn't known: one for several
        assertEquals(AsrFiles(AsrType.MOONSHINE2, listOf("encoder_model.ort", "decoder_model_merged.ort", "tokens.txt")), SpeechModels.asrFiles(listOf("LICENSE", "decoder_model_merged.ort", "encoder_model.ort", "tokens.txt")))
        assertEquals(AsrFiles(AsrType.NEMO_CTC, listOf("model.int8.onnx", "tokens.txt")), SpeechModels.asrFiles(listOf("model.int8.onnx", "tokens.txt"), "sherpa-onnx-nemo-fast-conformer-ctc-en-de-es-fr-14288-int8"))
    }
}
