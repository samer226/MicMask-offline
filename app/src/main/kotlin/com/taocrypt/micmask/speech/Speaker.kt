package com.taocrypt.micmask.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.taocrypt.micmask.SoundBoard
import java.io.File

/** Reads typed text aloud with an imported voice, in the app itself and so in every mode. Keeps the last voice loaded until [release] */
object Speaker {
    private var tts: OfflineTts? = null; private var loaded = ""; private var marks: VowelMarks? = null

    /** Blocking; 48 kHz. Throws with a message for the user */
    @Synchronized fun say(ctx: Context, voice: SpeechModel, text: String, sid: Int, speed: Float): ShortArray {
        if (loaded != voice.rel) { release(); tts = open(File(SpeechModels.root(ctx), voice.rel)); loaded = voice.rel }
        val t = text.trim().take(5000)
        val a = tts!!.generate(if (VowelMarks.isArabic(t)) (marks ?: VowelMarks(SpeechModels.marksFile(ctx)).also { marks = it }).add(t) else t, sid, speed)
        check(a.samples.isNotEmpty()) { "no sound" }
        return SoundBoard.to48k(a.samples, a.samples.size, a.sampleRate)
    }

    @Synchronized fun release() { tts?.let { runCatching { it.release() } }; tts = null; loaded = ""; marks?.close(); marks = null }

    /** A Piper/VITS or Kokoro voice folder */
    fun open(dir: File): OfflineTts {
        val names = dir.list()?.toList().orEmpty()
        val (kind, keep) = SpeechModels.plan(names + File(dir, "espeak-ng-data").walkTopDown().filter { it.isFile }.map { "espeak-ng-data/" + it.relativeTo(File(dir, "espeak-ng-data")).invariantSeparatorsPath }.toList())
            ?: error("voice files missing in ${dir.name}")
        val model = File(dir, keep[0]).path; val tokens = File(dir, "tokens.txt").path; val data = File(dir, "espeak-ng-data").path
        val mc = if (kind == SpeechKind.KOKORO) OfflineTtsModelConfig(kokoro = OfflineTtsKokoroModelConfig(model = model, voices = File(dir, "voices.bin").path,
                tokens = tokens, dataDir = data, lexicon = names.filter { it.startsWith("lexicon") && it.endsWith(".txt") }.sorted().joinToString(",") { File(dir, it).path },
                dictDir = File(dir, "dict").takeIf { it.isDirectory }?.path.orEmpty()), numThreads = 2, provider = "cpu")
            else OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model = model, tokens = tokens, dataDir = data), numThreads = 2, provider = "cpu")
        return OfflineTts(null, OfflineTtsConfig(model = mc, maxNumSentences = 1))
    }
}
