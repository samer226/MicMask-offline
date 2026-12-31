package com.taocrypt.micmask.speech

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Written text of finished recordings, in the app itself, with the recogniser the user imported for Speech mode ([asr], in the speech folder [root]). The models stay in memory until [close].
 * What was said is only returned, never logged. [lang] = "" lets the recogniser detect the language; one that knows a single language keeps that.
 */
class Transcriber(root: File, asr: SpeechModel, lang: String = "") : java.io.Closeable {
    private val lang = asr.lang.ifEmpty { lang }
    private val vad = vad(File(root, SpeechModels.VAD).path, 0.5f)
    private val rec = try { File(root, asr.rel).let { recognizer(it, SpeechModels.asrFiles(it.list()?.toList().orEmpty(), it.name) ?: error("recognizer files missing in ${asr.rel}"), this.lang) } }
        catch (t: Throwable) { vad.release(); throw t }

    /** The sentences in [x] (16 kHz). [stop] is asked before each one, [at] gets how far it is (0..1) */
    fun text(x: FloatArray, stop: () -> Boolean = { false }, at: (Float) -> Unit = {}): List<SpeechLine> {
        val out = ArrayList<SpeechLine>(); var i = 0
        fun sentences() { while (!vad.empty() && !stop()) { val s = vad.front(); vad.pop(); hear(s.samples, out); at(((s.start + s.samples.size).toFloat() / x.size).coerceIn(0f, 1f)) } }
        vad.reset()
        while (i < x.size && !stop()) { val n = minOf(1600, x.size - i); vad.acceptWaveform(x.copyOfRange(i, i + n)); i += n; sentences() }
        if (!stop()) { vad.flush(); sentences() }   // the last one, if the recording ends while somebody speaks
        return out
    }

    private fun hear(x: FloatArray, out: ArrayList<SpeechLine>) {
        val s = rec.createStream()
        val r = try { s.acceptWaveform(x, 16000); rec.decode(s); rec.getResult(s) } finally { s.release() }
        val t = r.text.replace(NOISE, " ").replace(Regex("\\s+"), " ").trim()
        if (t.any { it.isLetterOrDigit() }) out += SpeechLine(out.size, lang.ifEmpty { SpeechModels.normLang(r.lang) }, t)
    }

    override fun close() { runCatching { rec.release() }; runCatching { vad.release() } }

    companion object {
        /** Whisper's notes about what isn't speech: [BLANK_AUDIO], (music) */
        private val NOISE = Regex("\\[[^]]*]|\\([^)]*\\)")

        /** Cuts speech into sentences at pauses of [pause] seconds */
        fun vad(model: String, pause: Float) = Vad(null, VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(model = model, threshold = 0.5f, minSilenceDuration = pause,
                minSpeechDuration = 0.25f, windowSize = 512, maxSpeechDuration = 20f),
            sampleRate = 16000, numThreads = 1))

        fun recognizer(dir: File, a: AsrFiles, lang: String): OfflineRecognizer {
            fun f(i: Int) = File(dir, a.files[i]).path
            val tok = f(a.files.lastIndex)
            val mc = when (a.type) {
                AsrType.WHISPER -> OfflineModelConfig(whisper = OfflineWhisperModelConfig(encoder = f(0), decoder = f(1), language = lang, task = "transcribe"),
                    tokens = tok, numThreads = 2, provider = "cpu")
                AsrType.MOONSHINE -> OfflineModelConfig(moonshine = OfflineMoonshineModelConfig(preprocessor = f(0), encoder = f(1), uncachedDecoder = f(2), cachedDecoder = f(3)),
                    tokens = tok, numThreads = 2, provider = "cpu")
                AsrType.MOONSHINE2 -> OfflineModelConfig(moonshine = OfflineMoonshineModelConfig(encoder = f(0), mergedDecoder = f(1)), tokens = tok, numThreads = 2, provider = "cpu")
                AsrType.NEMO_CTC -> OfflineModelConfig(nemo = OfflineNemoEncDecCtcModelConfig(model = f(0)), tokens = tok, numThreads = 2, provider = "cpu")
                // SenseVoice knows these languages; anything else lets it detect
                AsrType.SENSEVOICE -> OfflineModelConfig(senseVoice = OfflineSenseVoiceModelConfig(model = f(0),
                    language = lang.takeIf { it in setOf("zh", "en", "ja", "ko", "yue") } ?: "auto", useInverseTextNormalization = true),
                    tokens = tok, numThreads = 2, provider = "cpu")
                AsrType.PARAFORMER -> OfflineModelConfig(paraformer = OfflineParaformerModelConfig(model = f(0)), tokens = tok, numThreads = 2, provider = "cpu")
                AsrType.TRANSDUCER -> OfflineModelConfig(transducer = OfflineTransducerModelConfig(encoder = f(0), decoder = f(1), joiner = f(2)),
                    tokens = tok, numThreads = 2, provider = "cpu")
            }
            return OfflineRecognizer(null, OfflineRecognizerConfig(featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = mc, decodingMethod = "greedy_search"))
        }
    }
}
