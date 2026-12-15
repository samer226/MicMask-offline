package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Speech mode: folder detection, language tags, voice routing, path safety, 48→16 kHz decimator */
class SpeechModelsTest {
    @Test fun whisperFolderKeepsInt8Only() {
        val (k, keep) = SpeechModels.plan(listOf("tiny-encoder.onnx", "tiny-encoder.int8.onnx", "tiny-decoder.onnx", "tiny-decoder.int8.onnx",
            "tiny-tokens.txt", "README.md", "test_wavs/0.wav"))!!
        assertEquals(SpeechKind.ASR, k)
        assertEquals(listOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt"), keep)
    }

    @Test fun lighterRecognizers() {
        val moon = listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")
        assertEquals(AsrFiles(AsrType.MOONSHINE, moon), SpeechModels.asrFiles(moon + "README.md"))
        val zip = SpeechModels.asrFiles(listOf("encoder-epoch-99-avg-1.onnx", "encoder-epoch-99-avg-1.int8.onnx", "decoder-epoch-99-avg-1.onnx",
            "joiner-epoch-99-avg-1.int8.onnx", "tokens.txt"))
        assertEquals(AsrFiles(AsrType.TRANSDUCER, listOf("encoder-epoch-99-avg-1.int8.onnx", "decoder-epoch-99-avg-1.onnx", "joiner-epoch-99-avg-1.int8.onnx", "tokens.txt")), zip)
        val one = listOf("model.onnx", "model.int8.onnx", "tokens.txt", "test_wavs/en.wav")
        assertEquals(AsrFiles(AsrType.SENSEVOICE, listOf("model.int8.onnx", "tokens.txt")),
            SpeechModels.asrFiles(one.filter { '/' !in it }, "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"))
        assertEquals(SpeechKind.ASR to listOf("model.int8.onnx", "tokens.txt"), SpeechModels.plan(one, "sherpa-onnx-paraformer-zh-2023-09-14"))
        assertNull(SpeechModels.plan(one, "my-model"))                                                   // which recogniser? unknown
        assertNull(SpeechModels.asrFiles(listOf("preprocess.onnx", "encode.onnx", "tokens.txt")))        // Moonshine without its decoders
        assertNull(SpeechModels.asrFiles(listOf("encoder.onnx", "joiner.onnx", "tokens.txt")))           // transducer without a decoder
        assertEquals("en", SpeechModels.langOf(SpeechKind.ASR, "sherpa-onnx-moonshine-tiny-en-int8"))
        assertEquals("en", SpeechModels.langOf(SpeechKind.ASR, "sherpa-onnx-zipformer-en-2023-06-26"))
    }

    @Test fun piperAndKokoroFolders() {
        val (k, keep) = SpeechModels.plan(listOf("en_US-amy-low.onnx", "tokens.txt", "espeak-ng-data/phontab", "espeak-ng-data/voices/!v/m1", "MODEL_CARD"))!!
        assertEquals(SpeechKind.VITS, k)
        assertEquals(listOf("en_US-amy-low.onnx", "tokens.txt", "espeak-ng-data/phontab", "espeak-ng-data/voices/!v/m1"), keep)
        val (k2, keep2) = SpeechModels.plan(listOf("model.onnx", "model.int8.onnx", "voices.bin", "tokens.txt", "espeak-ng-data/phontab",
            "lexicon-us-en.txt", "dict/jieba.dict.utf8", "date-zh.fst"))!!
        assertEquals(SpeechKind.KOKORO, k2)
        assertEquals(listOf("model.int8.onnx", "voices.bin", "tokens.txt", "espeak-ng-data/phontab", "lexicon-us-en.txt", "dict/jieba.dict.utf8"), keep2)
    }

    @Test fun incompleteOrUnsafeFoldersAreRejected() {
        assertNull(SpeechModels.plan(listOf("tiny-encoder.onnx", "tiny-tokens.txt")))
        assertNull(SpeechModels.plan(listOf("voice.onnx", "tokens.txt")))                       // no espeak-ng-data
        assertNull(SpeechModels.plan(listOf("a.onnx", "b.onnx", "tokens.txt", "espeak-ng-data/x")))  // which one?
        assertNull(SpeechModels.plan(listOf("x-encoder.onnx", "x-decoder.onnx", "tokens.txt", "../evil")))
        for (p in listOf("/abs", "a/../b", "a//b", "./a", "a\\b", "c:x", "")) assertFalse(p, SpeechModels.safeRel(p))
        assertTrue(SpeechModels.safeRel("espeak-ng-data/voices/!v/m1"))
        assertEquals("my_voice_", SpeechModels.safeName("my voice/"))
    }

    @Test fun languages() {
        assertEquals("de", SpeechModels.langOf(SpeechKind.VITS, "vits-piper-de_DE-thorsten-medium"))
        assertEquals("en", SpeechModels.langOf(SpeechKind.VITS, "vits-piper-en_US-amy-low"))
        assertEquals("fr", SpeechModels.langOf(SpeechKind.VITS, "vits-coqui-fr-css10"))
        assertEquals("", SpeechModels.langOf(SpeechKind.VITS, "my-voice"))
        assertEquals("en", SpeechModels.langOf(SpeechKind.ASR, "sherpa-onnx-whisper-tiny.en"))
        assertEquals("", SpeechModels.langOf(SpeechKind.ASR, "sherpa-onnx-whisper-base"))
        assertEquals("de", SpeechModels.normLang("<|de|>"))
        // exact language wins, otherwise the default voice
        val langs = listOf("en", "", "de")
        assertEquals(2, SpeechModels.pickVoice(langs, "de", 0))
        assertEquals(1, SpeechModels.pickVoice(langs, "ja", 1))
        assertEquals(0, SpeechModels.pickVoice(langs, "", 0))
        assertEquals(0, SpeechModels.pickVoice(emptyList(), "en", 3))
    }

    @Test fun decimatorLengthDcAndAliasing() {
        fun run(f: (Int) -> Double): FloatArray {
            val d = Decim3(); val x = ShortArray(48000) { (f(it) * 16000).toInt().toShort() }
            val o = FloatArray(16100); val tmp = FloatArray(200); var k = 0; var i = 0
            while (i < x.size) { val n = minOf(480, x.size - i); val m = d.process(x.copyOfRange(i, i + n), n, tmp); System.arraycopy(tmp, 0, o, k, m); k += m; i += n }
            assertEquals(16000, k)
            return o.copyOf(k)
        }
        fun rms(a: FloatArray) = sqrt(a.drop(100).sumOf { (it * it).toDouble() } / (a.size - 100))
        val dc = run { 1.0 }
        assertEquals(16000 / 32768.0, dc[8000].toDouble(), 1e-3)
        val pass = rms(run { sin(2 * PI * 1000 * it / 48000) })
        val stop = rms(run { sin(2 * PI * 12000 * it / 48000) })
        assertTrue("1 kHz kept: $pass", abs(pass - 16000 / 32768.0 / sqrt(2.0)) < 0.01)
        assertTrue("12 kHz attenuated: ${20 * kotlin.math.log10(stop / pass)} dB", stop / pass < 0.01)
    }
}
