package com.taocrypt.micmask.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.taocrypt.micmask.MeanVc2Live
import com.taocrypt.micmask.MeanVc2Store
import com.taocrypt.micmask.MeanVc2Stream
import com.taocrypt.micmask.SoundBoard
import java.io.File

/** Reads typed text aloud with an imported voice, in the app itself and so in every mode. Keeps the last voices loaded until [release] */
object Speaker {
    private val loaded = LinkedHashMap<String, OfflineTts>(4, 0.75f, true); private var marks: VowelMarks? = null; private var clone: MeanVc2Live? = null

    /** Loads [voice] without saying anything; one per language stays, on a phone with little memory only the last one */
    @Synchronized fun ready(ctx: Context, voice: SpeechModel): OfflineTts = loaded[voice.rel] ?: run {
        val keep = if ((ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice) 1 else 3
        while (loaded.size >= keep) { val k = loaded.keys.first(); loaded.remove(k)?.let { runCatching { it.release() } } }
        open(File(SpeechModels.root(ctx), voice.rel)).also { loaded[voice.rel] = it }
    }

    /** Blocking; 48 kHz. [marked] = words with vowel marks are read exactly as they are ([QuickText]). Throws with a message for the user */
    @Synchronized fun say(ctx: Context, voice: SpeechModel, text: String, sid: Int, speed: Float, marked: Boolean = false): ShortArray {
        val t = text.trim().take(5000)
        val a = ready(ctx, voice).generate(if (VowelMarks.isArabic(t) && !(marked && VowelMarks.complete(t))) (marks ?: VowelMarks(SpeechModels.marksFile(ctx)).also { marks = it }).add(t, marked) else t, sid, speed)
        check(a.samples.isNotEmpty()) { "no sound" }
        return SoundBoard.to48k(a.samples, a.samples.size, a.sampleRate)
    }

    /** [pcm] (48 kHz) with the sound of the cloned voice [emb]. Blocking */
    @Synchronized fun sound(ctx: Context, pcm: ShortArray, emb: File): ShortArray {
        val m = clone ?: MeanVc2Live(Runtime.getRuntime().availableProcessors().coerceIn(1, 4)).also { clone = it }
        m.load({ g -> File(MeanVc2Store.dir(ctx), MeanVc2Stream.FILES.getValue(g)) }, emb) {}
        return m.offline(pcm, 0f, {})
    }

    @Synchronized fun release() { loaded.values.forEach { runCatching { it.release() } }; loaded.clear(); marks?.close(); marks = null; clone?.release(); clone = null }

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
