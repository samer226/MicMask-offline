package com.taocrypt.micmask.speech

import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.Vad
import com.taocrypt.micmask.inject.ShortRing
import micmask.core.Resampler
import org.json.JSONObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue

/**
 * Speech mode, inside the injection process: the real mic is never passed on. Silero VAD cuts the mic into sentences,
 * a recogniser (Whisper, or the lighter and faster Moonshine / SenseVoice / Paraformer / Zipformer, see [AsrType]) turns each
 * into text, a Piper/Kokoro voice speaks it, and that audio is what the target app hears.
 *
 * The audio thread only copies ([feed] / [read]); one worker thread does the rest. Transcripts stay in memory ([last]) and
 * are never logged: the log gets timings and lengths only.
 *
 * Config (JSON from the app, paths relative to [root]): asr, asrLang ("" = detect), voices [{rel, kind, lang}], def, sid, speed, pause,
 * fillers (drop um/uh…), replace ("old = new" lines, see [SpeechFilter]), fresh (a new voice every session, see [freshVoice]), into (translate into this language, see [interpret]).
 */
class SpeechChanger(private val root: File, cfgJson: String, private val log: (Char, String) -> Unit) {
    private class Voice(val rel: String, val kind: String, val lang: String)

    private val cfg = JSONObject(cfgJson)
    private val asrRel = cfg.getString("asr")
    private val voices = cfg.getJSONArray("voices").let { a -> List(a.length()) { a.getJSONObject(it).run { Voice(getString("rel"), getString("kind"), optString("lang")) } } }
    /** Same models as [json]: only the light settings changed, [update] is enough */
    fun sameModels(json: String) = JSONObject(json).let { it.getString("asr") == asrRel && it.getJSONArray("voices").toString() == cfg.getJSONArray("voices").toString() }

    @Volatile private var asrLang = cfg.optString("asrLang")
    @Volatile private var def = cfg.optInt("def")
    @Volatile private var sid = cfg.optInt("sid")
    @Volatile private var speed = cfg.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2f)
    @Volatile private var pause = cfg.optDouble("pause", 0.6).toFloat().coerceIn(0.2f, 2f)
    @Volatile private var vadDirty = false
    @Volatile private var fillers = cfg.optBoolean("fillers")
    @Volatile private var numbers = cfg.optBoolean("numbers")
    private val hide = HideNumbers(); private val hideOut = HideNumbers()   // what is recognised, what is translated; worker thread only
    @Volatile private var rules = SpeechFilter.rules(cfg.optString("replace"))
    @Volatile private var into = cfg.optString("into")
    @Volatile private var mtDirty = true
    /** One changer = one session: with "fresh" the voice, speaker and speed are drawn here once, secretly, so two calls don't sound alike */
    private val fresh = cfg.optBoolean("fresh")
    private val rnd = java.security.SecureRandom()
    private val freshSpeed = if (fresh) 0.9f + 0.2f * rnd.nextFloat() else 1f
    private val freshPick = HashMap<Int, Pair<Int, Int>>()   // worker thread only: voice the language asked for → (voice, speaker) used

    fun update(json: String) {
        val c = JSONObject(json)
        asrLang = c.optString("asrLang"); def = c.optInt("def"); sid = c.optInt("sid")
        speed = c.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2f)
        val p = c.optDouble("pause", 0.6).toFloat().coerceIn(0.2f, 2f)
        if (p != pause) { pause = p; vadDirty = true }
        fillers = c.optBoolean("fillers"); numbers = c.optBoolean("numbers"); rules = SpeechFilter.rules(c.optString("replace")); into = c.optString("into"); mtDirty = true
    }

    private val inRing = ShortRing(SR * 30)
    private val outRing = ShortRing(SR * 60)
    private val outTmp = ShortArray(SR / 10)
    private val says = LinkedBlockingQueue<String>()
    @Volatile private var running = true
    /** loading / listening / speaking / error:<reason> */
    @Volatile var state = "loading"; private set
    @Volatile var last: SpeechLine? = null; private set
    private var seq = 0

    // worker thread only
    private var vad: Vad? = null
    private var asr: OfflineRecognizer? = null
    private val tts = HashMap<Int, OfflineTts>()
    private val interpreter = Interpreter(log) { MtModel(File(root, "${MtModels.DIR}/$it")) }

    init { Thread({ work() }, "speech").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() } }

    /** Audio thread: the mic block (48 kHz) */
    fun feed(mic: ShortArray, n: Int) { if (running) inRing.write(mic, 0, n) }

    /** Audio thread: the next [n] output samples (synthetic speech or silence) into [out] */
    fun read(out: FloatArray, n: Int) {
        val k = outRing.read(outTmp, 0, minOf(n, outTmp.size))
        for (i in 0 until k) out[i] = outTmp[i] / 32768f
        for (i in k until n) out[i] = 0f
    }

    /** Speak typed text (default voice) */
    fun say(text: String) { text.trim().takeIf { it.isNotEmpty() }?.let { says.offer(it.take(2000)) } }

    fun stop() { running = false }

    private fun work() {
        try {
            load()
            state = "listening"
            val mic = ShortArray(SR / 10); val f16 = FloatArray(SR / 30 + 2); val dec = Decim3()
            while (running) {
                if (mtDirty) { mtDirty = false; interpreter.prepare(Interpreter.needed(asrLang, into)) }
                val typed = says.poll()
                if (typed != null) { SpeechFilter.clean(typed, fillers, rules, if (numbers) HideNumbers() else null, asrLang).takeIf { t -> t.any { it.isLetterOrDigit() } }?.let { interpret(it, asrLang.ifEmpty { if (into.isEmpty()) "" else Interpreter.guess(it).ifEmpty { last?.lang.orEmpty() } }, ++seq, System.nanoTime(), 0) }; continue }
                if (vadDirty) { vadDirty = false; vad?.release(); vad = newVad() }
                val k = inRing.read(mic, 0, mic.size)
                if (k == 0) { Thread.sleep(20); continue }
                val m = dec.process(mic, k, f16)
                val v = vad ?: break
                v.acceptWaveform(f16.copyOf(m))
                while (running && !v.empty()) { val seg = v.front(); v.pop(); sentence(seg.samples) }
            }
        } catch (t: Throwable) {
            state = "error:" + (t.message ?: t.javaClass.simpleName).replace('|', '/').take(200)
            log('E', "speech mode stopped: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            runCatching { vad?.release() }; runCatching { asr?.release() }; tts.values.forEach { runCatching { it.release() } }; marks?.close(); marks = null; interpreter.close()
            vad = null; asr = null; tts.clear()
        }
    }

    private fun path(rel: String) = File(root, rel).absolutePath

    private fun newVad() = Transcriber.vad(path(SpeechModels.VAD), pause)

    private fun load() {
        val t0 = System.nanoTime()
        vad = newVad()
        val dir = File(root, asrRel)
        val a = SpeechModels.asrFiles(dir.list()?.toList().orEmpty(), dir.name) ?: error("recognizer files missing in $asrRel")
        asr = Transcriber.recognizer(dir, a, asrLang)
        log('I', "speech recognizer: ${a.type}")
        ttsFor(def.coerceIn(0, maxOf(0, voices.size - 1)))   // default voice now, so a broken one shows up before the first sentence
        log('I', "speech mode ready in ${(System.nanoTime() - t0) / 1_000_000} ms: ${voices.size} voice(s)")
    }

    private fun ttsFor(i: Int): OfflineTts = tts.getOrPut(i) { Speaker.open(File(root, (voices.getOrNull(i) ?: error("no voice")).rel)) }

    /** The voice and speaker for voice [vi]: the user's choice, or with "fresh" a random voice of the same language and a random speaker of it */
    private fun freshVoice(vi: Int): Pair<Int, Int> = if (!fresh) vi to (if (vi == def) sid else 0) else freshPick.getOrPut(vi) {
        val same = voices.indices.filter { voices[it].lang == voices[vi].lang }
        val v = same[rnd.nextInt(same.size)]
        v to rnd.nextInt(maxOf(1, ttsFor(v).numSpeakers()))
    }

    private var marks: VowelMarks? = null; private var marksBroken = false
    /** Arabic with its vowel marks, or the text as it is if that doesn't work */
    private fun marked(text: String): String {
        val f = File(root, SpeechModels.MARKS)
        if (marksBroken || !VowelMarks.isArabic(text) || !f.isFile) return text
        return runCatching { (marks ?: VowelMarks(f).also { marks = it }).add(text) }.getOrElse { marksBroken = true; log('W', "Arabic vowel marks failed: ${it.javaClass.simpleName}"); text }
    }

    private fun sentence(pcm16k: FloatArray) {
        val t0 = System.nanoTime()
        val r = asr ?: return
        val s = r.createStream()
        val res = try { s.acceptWaveform(pcm16k, 16000); r.decode(s); r.getResult(s) } finally { s.release() }
        // Whisper marks non-speech as [BLANK_AUDIO], (music)…: drop those, and anything without a letter or digit
        // ...and the user's word filter: what is shown and spoken is the cleaned text
        val lang = asrLang.ifEmpty { SpeechModels.normLang(res.lang) }
        val text = SpeechFilter.clean(res.text.replace(Regex("\\[[^]]*]|\\([^)]*\\)"), " ").trim(), fillers, rules, hide.takeIf { numbers }, lang)
        if (text.none { it.isLetterOrDigit() }) return
        last = SpeechLine(++seq, lang, text)
        interpret(text, lang, seq, t0, pcm16k.size / 16)
    }

    /** Speaks [text], or its translation. If that can't be done there is silence and [last] says why: never the original instead */
    private fun interpret(text: String, lang: String, n: Int, t0: Long, heardMs: Int) {
        val to = into; var said = ""
        if (to.isEmpty()) return speak(text, lang, t0, heardMs)
        val why = if (!SpeechModels.speaks(voices.map { it.kind to it.lang }, to, def)) "voice" else if (lang == to) { speak(text, to, t0, heardMs); null }
            else interpreter.say(text, lang, to) { t ->
                // words and numbers that must never be heard may come back through the translation
                val clean = SpeechFilter.clean(t, false, rules.filter { it.second.isEmpty() }, hideOut.takeIf { numbers }, to); said = "$said $clean".trim(); last = SpeechLine(n, lang, text, said); speak(clean, to, t0, heardMs)
            }
        if (why != null) log('W', "speech sentence not spoken: $why")
        last = SpeechLine(n, lang, text, said, why.orEmpty())
    }

    private fun speak(text: String, lang: String, t0: Long, heardMs: Int) {
        val (vi, who) = freshVoice(SpeechModels.pickVoice(voices.map { it.lang }, lang, def))
        val t1 = System.nanoTime()
        state = "speaking"
        val a = ttsFor(vi).generate(marked(text), who, (speed * freshSpeed).coerceIn(0.5f, 2f))
        if (a.samples.isEmpty()) log('E', "speech voice $vi makes no sound: its files don't fit this sherpa-onnx version")
        val pcm = Resampler.convert(a.samples, a.sampleRate, SR)
        val t2 = System.nanoTime()
        val buf = ShortArray(SR / 10)
        var i = 0
        while (i < pcm.size && running) {
            if (outRing.capacity - outRing.size() < buf.size) { Thread.sleep(50); continue }
            val n = minOf(buf.size, pcm.size - i)
            for (j in 0 until n) buf[j] = (pcm[i + j] * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            outRing.write(buf, 0, n); i += n
        }
        state = "listening"
        // never the text itself: what the user said stays out of the logs
        log('I', "speech sentence: heard ${heardMs} ms, recognise ${(t1 - t0) / 1_000_000} ms, voice ${vi} lang '${lang}' synth ${(t2 - t1) / 1_000_000} ms, " +
            "${text.length} chars -> ${pcm.size * 1000L / SR} ms audio")
    }

    private companion object { const val SR = 48000 }
}
