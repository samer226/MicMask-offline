package com.taocrypt.micmask.speech

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.taocrypt.micmask.inject.ShortRing
import java.io.File
import java.text.Normalizer
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.sin

/** Listens for words in 16 kHz audio that comes piece by piece; answers with where they were, in seconds from the first sample */
interface WordEar { fun hear(x: FloatArray): List<ClosedFloatingPointRange<Float>>; fun close() {} }

/**
 * Bleeps out words: the microphone is held back for [DELAY_S], a word spotter listens ahead on its own thread, and what it finds is replaced by a tone
 * ([tone], else silence) before it goes on to the voice changer. Sound nobody has listened to yet never goes out: while the spotter loads, falls behind or
 * has failed, there is silence. The words themselves are never logged.
 */
class Bleeper(private val tone: Boolean, private val log: (Char, String) -> Unit = { _, _ -> }, private val open: () -> WordEar) {
    companion object {
        private const val SR = 48000
        /** Long enough for the longest word that is looked for and the spotter's answer after it (measured, see tools/anoneval/README.md) */
        const val DELAY_S = 1.2f
        /** The spotter's own times are a little late at the start of a word and early at its end */
        private const val BEFORE_S = 0.15f; private const val AFTER_S = 0.25f
        /** The spotter works in steps: so far it may be behind the microphone */
        private const val BEHIND_S = 0.3f
        private const val FADE = SR / 200

        /** A whole recording, same length */
        fun offline(x: ShortArray, ear: WordEar, tone: Boolean): ShortArray {
            val dec = Decim3(); val step = SR / 10; val pad = x.copyOf(x.size + SR); val f = FloatArray(step / 3 + 2); val marks = ArrayList<LongRange>(); var i = 0
            while (i < pad.size) { val n = minOf(step, pad.size - i); val m = dec.process(pad.copyOfRange(i, i + n), n, f); ear.hear(f.copyOf(m)).mapTo(marks) { mark(it) }; i += n }
            return Cover(tone).let { c -> marks.forEach(c::add); x.copyOf().also { c.run(it, it.size, 0L) } }
        }
        private fun mark(r: ClosedFloatingPointRange<Float>) = ((r.start - BEFORE_S) * SR).toLong()..((r.endInclusive + AFTER_S) * SR).toLong()
    }

    /** Puts the tone over the marked stretches; 5 ms from one to the other */
    private class Cover(private val tone: Boolean) {
        private val marks = ArrayList<LongRange>(); private var g = 1f; private var ph = 0.0
        fun add(r: LongRange) { marks += r }
        fun run(x: ShortArray, n: Int, at: Long) {
            marks.removeAll { it.last < at }
            if (marks.isEmpty() && g >= 1f) return
            for (i in 0 until n) {
                val on = marks.any { at + i in it }
                g = (g + (if (on) -1f else 1f) / FADE).coerceIn(0f, 1f)
                ph += 2 * PI * 1000 / SR; if (ph > 2 * PI) ph -= 2 * PI
                x[i] = (x[i] * g + (if (tone) 3000f * (1f - g) * sin(ph).toFloat() else 0f)).toInt().toShort()
            }
        }
    }

    private val delay = (DELAY_S * SR).toInt()
    private val line = ShortArray(delay + SR / 10)
    private val inRing = ShortRing(SR * 5)
    private val found = ConcurrentLinkedQueue<LongRange>()
    private val cover = Cover(tone)
    private var fed = 0L; private var out = ShortArray(0); private var gate = 0f
    /** Microphone samples the spotter has listened to */
    @Volatile private var heard = 0L
    @Volatile private var running = true
    /** loading / on / error */
    @Volatile var state = "loading"; private set

    init { Thread({ listen() }, "bleep").apply { isDaemon = true; start() } }
    fun stop() { running = false }

    private fun listen() {
        var ear: WordEar? = null
        try {
            ear = open(); state = "on"; log('I', "bleeping words: ready")
            val mic = ShortArray(SR / 10); val dec = Decim3(); val f = FloatArray(SR / 30 + 2)
            while (running) {
                val k = inRing.read(mic, 0, mic.size)
                if (k == 0) { Thread.sleep(10); continue }
                ear.hear(f.copyOf(dec.process(mic, k, f))).forEach { found.add(mark(it)) }
                heard += k
            }
        } catch (t: Throwable) { state = "error"; log('E', "bleeping words stopped, sending silence: ${t.javaClass.simpleName}: ${t.message}") }
        finally { runCatching { ear?.close() } }
    }

    /** Audio thread: the microphone [DELAY_S] ago, without the words; valid until the next call */
    fun process(mic: ShortArray, n: Int): ShortArray {
        if (out.size < n) out = ShortArray(n)
        if (inRing.capacity - inRing.size() >= n) inRing.write(mic, 0, n) else { state = "error"; running = false }   // seconds behind: the times no longer fit
        for (i in 0 until n) line[((fed + i) % line.size).toInt()] = mic[i]
        val at = fed - delay; fed += n
        while (true) cover.add(found.poll() ?: break)
        val known = at >= 0 && heard >= at + delay - (BEHIND_S * SR).toLong()
        for (i in 0 until n) {
            gate = (gate + (if (known) 1f else -1f) / FADE).coerceIn(0f, 1f)
            out[i] = if (gate == 0f || at + i < 0) 0 else (line[((at + i) % line.size).toInt()] * gate).toInt().toShort()
        }
        cover.run(out, n, at)
        return out
    }
}

/** Splits words into the pieces the spotter knows ([SCORES]: a piece and how common it is per line), the most likely splits first */
class WordPieces(scores: String) {
    private val score = HashMap<String, Float>().also { m -> scores.lines().forEach { l -> val i = l.lastIndexOf(' '); if (i > 0 && l[0] != '<') m[l.substring(0, i)] = l.substring(i + 1).toFloat() } }
    private val longest = score.keys.maxOf { it.length }

    fun split(word: String, n: Int): List<List<String>> {
        val s = plain(word).split(' ').filter { it.isNotEmpty() }.joinToString("") { "▁$it" }
        val best = Array(s.length + 1) { listOf<Pair<Float, List<String>>>() }; best[0] = listOf(0f to emptyList())
        for (i in 1..s.length) best[i] = (maxOf(0, i - longest) until i).flatMap { j -> val p = s.substring(j, i); val v = score[p]
            if (v == null) emptyList() else best[j].map { (a, l) -> a + v to l + p } }.sortedByDescending { it.first }.take(n)
        return if (s.isEmpty()) emptyList() else best[s.length].map { it.second }
    }

    companion object {
        /** Capital Latin letters as the spotter writes them: é → E, no digits or signs */
        fun plain(word: String): String = Normalizer.normalize(word.uppercase(java.util.Locale.ROOT), Normalizer.Form.NFD).replace('’', '\'').filter { it in 'A'..'Z' || it == ' ' || it == '\'' }.trim()
        /** The words of the settings field: one per line or separated by commas. Those with nothing to listen for (other scripts, digits, single letters) are [unknown] */
        fun words(text: String): List<String> = text.split('\n', ',', ';', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        fun unknown(text: String): List<String> = words(text).filter { w -> plain(w).count { it in 'A'..'Z' } < maxOf(2, w.count { it.isLetterOrDigit() }) }
    }
}

/** sherpa-onnx's word spotter: a 3.3 M streaming Zipformer for English (GigaSpeech), in [dir] */
class SherpaEar(dir: File, words: List<String>) : WordEar {
    private val kws: KeywordSpotter; private val stream: com.k2fsa.sherpa.onnx.OnlineStream
    init {
        val pieces = WordPieces(File(dir, "scores.txt").readText())
        val list = words.flatMapIndexed { i, w -> pieces.split(w, SPLITS).map { it.joinToString(" ") + " @W$i" } }
        require(list.isNotEmpty()) { "no word to listen for" }
        // the library only takes a file: gone again as soon as it has been read
        val f = File.createTempFile("w", ".txt", dir)
        kws = try { f.writeText(list.joinToString("\n", postfix = "\n"))
            KeywordSpotter(null, KeywordSpotterConfig(featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80), modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(encoder = File(dir, "encoder.onnx").path, decoder = File(dir, "decoder.onnx").path, joiner = File(dir, "joiner.onnx").path),
                tokens = File(dir, "tokens.txt").path, numThreads = 1, provider = "cpu"),
                maxActivePaths = PATHS, keywordsFile = f.path, keywordsScore = BOOST, keywordsThreshold = THRESHOLD, numTrailingBlanks = 0)) } finally { f.delete() }
        stream = kws.createStream("")
    }
    override fun hear(x: FloatArray): List<ClosedFloatingPointRange<Float>> {
        stream.acceptWaveform(x, 16000); val out = ArrayList<ClosedFloatingPointRange<Float>>()
        while (kws.isReady(stream)) { kws.decode(stream); steps++; val r = kws.getResult(stream)   // reading the result empties it
            if (r.keyword.isNotEmpty()) { val t = r.timestamps
                out += if (t.isEmpty()) steps * STEP_S - 1f..steps * STEP_S else since + t.first()..since + t.last(); kws.reset(stream); since = steps * STEP_S } }
        return out
    }
    /** The spotter counts its seconds from the last reset */
    private var steps = 0L; private var since = 0f
    override fun close() { stream.release(); kws.release() }
    /** [STEP_S] = what this model decodes at a time */
    private companion object { const val STEP_S = 0.32f; const val SPLITS = 3; const val PATHS = 8; const val BOOST = 1.5f; const val THRESHOLD = 0.1f }
}
