package com.taocrypt.micmask.speech

import com.k2fsa.sherpa.onnx.AudioTagging
import com.k2fsa.sherpa.onnx.AudioTaggingConfig
import com.k2fsa.sherpa.onnx.AudioTaggingModelConfig
import com.taocrypt.micmask.inject.ShortRing
import java.io.File
import kotlin.math.sqrt

/**
 * Background sounds that tell where somebody is. [label] = the name on the screen (key for tr), [ids] = AudioSet classes (assets/speech/tag/labels.csv).
 * [min] = how sure the recogniser must be in two of the last three looks, [sure] = enough in a single one; both measured, see tools/anoneval/README.md
 */
enum class Telltale(val label: String, val min: Float, val sure: Float, vararg val ids: Int) {
    TRAIN("火车和地铁", 0.06f, 0.20f, 328, 329, 330, 331, 332, 333, 334),
    SIREN("警笛声", 0.10f, 0.30f, 322, 323, 324, 325, 396, 397),
    DOG("狗叫声", 0.12f, 0.35f, 74, 75, 76, 77, 78, 80),
    BELL("教堂钟声和宣礼", 0.12f, 0.35f, 30, 31, 201, 207),
    MEDIA("电视、收音机和音乐", 0.25f, 0.50f, 137, 524, 525),
    AIRCRAFT("飞机和直升机", 0.12f, 0.35f, 335, 336, 337, 338, 339, 340),
    CHILD("婴儿和小孩", 0.08f, 0.25f, 13, 17, 23, 71),
    PHONE("门铃和电话铃", 0.10f, 0.30f, 355, 356, 389, 390, 391, 395),
    TRAFFIC("车辆", 0.12f, 0.35f, 300, 306, 307, 308, 309, 310, 314, 316, 321, 326, 327);

    companion object { val NAMES: Set<String> = entries.mapTo(LinkedHashSet()) { it.name } }
}

/** How likely each AudioSet class is in a piece of 16 kHz audio, by its index */
interface SoundTagger { fun tag(x: FloatArray): FloatArray; fun close() {} }

/** CED-tiny, the model [SoundEar] uses as well, in [dir] */
class CedTagger(dir: File) : SoundTagger {
    private val t = AudioTagging(null, AudioTaggingConfig(model = AudioTaggingModelConfig(ced = File(dir, "model.onnx").path, numThreads = 1, provider = "cpu"), labels = File(dir, "labels.csv").path, topK = CLASSES))
    override fun tag(x: FloatArray): FloatArray {
        val s = t.createStream()
        try { s.acceptWaveform(x, 16000); val p = FloatArray(CLASSES); t.compute(s, CLASSES).forEach { p[it.index] = it.prob }; return p } finally { s.release() }
    }
    override fun close() = t.release()
    private companion object { const val CLASSES = 527 }
}

/** Looks at the last 2 s of 16 kHz audio every [hop] samples and says which of [kinds] are in it. Speech in it doesn't matter: every class has a probability of its own */
class AlarmEar(private val kinds: Set<Telltale>, private val tagger: SoundTagger, private val hop: Int = WIN / 2) {
    private val last = FloatArray(WIN); private var total = 0L; private var due = hop.toLong()
    private val none = FloatArray(Telltale.entries.size); private var p1 = none; private var p2 = none

    /** The first [n] samples of [x]; [look] gets the end of each window, in samples from the start, and what is there */
    fun hear(x: FloatArray, n: Int, look: (Long, Set<Telltale>) -> Unit) {
        var i = 0
        while (i < n) {
            val k = minOf(n - i, (due - total).toInt()); System.arraycopy(last, k, last, 0, WIN - k); System.arraycopy(x, i, last, WIN - k, k); i += k; total += k
            if (total == due) { due += hop; look(total, judge()) }
        }
    }

    private fun judge(): Set<Telltale> {
        val p = level().let { lv -> if (lv < SILENT) none else { val g = minOf(0.06f / lv, 30f); val all = tagger.tag(FloatArray(WIN) { (last[it] * g).coerceIn(-1f, 1f) })
            FloatArray(none.size) { k -> Telltale.entries[k].ids.maxOf { all[it] } } } }
        val there = kinds.filterTo(HashSet()) { t -> val k = t.ordinal; p[k] >= t.sure || (p[k] >= t.min && (p1[k] >= t.min || p2[k] >= t.min)) }
        p2 = p1; p1 = p
        return there
    }
    /** RMS of the loudest quarter of the window, in 10 ms pieces */
    private fun level(): Float {
        val e = FloatArray(WIN / 160) { b -> var s = 0f; for (j in b * 160 until b * 160 + 160) s += last[j] * last[j]; s / 160 }; e.sort()
        return sqrt(e.copyOfRange(e.size * 3 / 4, e.size).average().toFloat())
    }

    companion object {
        const val WIN = 32000
        /** About -70 dBFS: nothing the others could hear */
        private const val SILENT = 0.0003f

        /** A whole recording at 16 kHz: what is in it and the second it is first heard. [stop] is asked before every look */
        fun scan(x: FloatArray, tagger: SoundTagger, stop: () -> Boolean = { false }): Map<Telltale, Int> {
            val out = LinkedHashMap<Telltale, Int>(); val ear = AlarmEar(Telltale.entries.toSet(), tagger); val pad = x.copyOf(maxOf(x.size + WIN / 2, WIN)); var i = 0
            while (i < pad.size && !stop()) { val n = minOf(WIN / 2, pad.size - i); ear.hear(pad.copyOfRange(i, i + n), n) { end, there -> there.forEach { out.getOrPut(it) { ((end - WIN) / 16000).toInt().coerceAtLeast(0) } } }; i += n }
            return out
        }
    }
}

/**
 * Background alarm: listens to the plain microphone on its own low-priority thread and tells when one of [kinds] begins. With [mute] the microphone is held back for [DELAY_S], and there is
 * silence while the sound is there and [AFTER_S] longer. Then sound that hasn't been judged never goes out either: while the model loads, can't keep up or has failed, there is silence.
 * What was heard says where the user is: it is never logged.
 */
class SoundAlarm(val mute: Boolean, private val kinds: Set<Telltale>, private val log: (Char, String) -> Unit = { _, _ -> }, private val open: () -> SoundTagger) {
    companion object {
        private const val SR = 48000
        /** As long as the [Bleeper] holds the microphone back, so that both together aren't slower than one */
        const val DELAY_S = Bleeper.DELAY_S
        const val AFTER_S = 2f
        /** After this long without it, the same kind is news again */
        private const val AGAIN_S = 30L
        private const val FADE = SR / 200

        /** A whole sentence at 48 kHz ("talk first, send later"), same length: silent wherever it would be silent live */
        fun offline(x: ShortArray, kinds: Set<Telltale>, tagger: SoundTagger): ShortArray {
            val y = x.copyOf(); val ear = AlarmEar(kinds, tagger, AlarmEar.WIN / 4); val dec = Decim3(); val step = SR / 10; val pad = x.copyOf(x.size + SR); val f = FloatArray(step / 3 + 2); var i = 0
            while (i < pad.size) { val n = minOf(step, pad.size - i)
                ear.hear(f, dec.process(pad.copyOfRange(i, i + n), n, f)) { end, there -> if (there.isNotEmpty()) {
                    val a = (end * 3 - DELAY_S * SR).toInt(); val b = (end * 3 + AFTER_S * SR).toInt()
                    for (j in maxOf(0, a)..minOf(x.size - 1, b)) y[j] = (y[j] * maxOf(0f, 1f - minOf(j - a, b - j).toFloat() / FADE)).toInt().toShort() } }
                i += n }
            return y
        }
    }

    private val delay = (DELAY_S * SR).toInt()
    private val line = ShortArray(if (mute) delay + SR / 10 else 0)
    private val inRing = ShortRing(SR * 5)
    private var fed = 0L; private var out = ShortArray(0); private var gate = 0f; private var late = 0
    /** Microphone samples: judged so far, and silence up to here */
    @Volatile internal var judged = 0L; private set
    @Volatile private var quietTo = 0L
    @Volatile private var running = true
    /** loading / on / slow (can't keep up) / error */
    @Volatile var state = "loading"; private set
    /** "number:KIND,KIND" of the latest alarm, "" = none yet */
    @Volatile var news = ""; private set
    /** The others hear silence because of a sound */
    @Volatile var quiet = false; private set

    init { Thread({ listen() }, "sound-alarm").apply { isDaemon = true; priority = if (mute) Thread.NORM_PRIORITY - 1 else Thread.MIN_PRIORITY + 1; start() } }
    fun stop() { running = false }

    private fun listen() {
        var t: SoundTagger? = null
        try {
            t = open(); state = "on"; log('I', "background alarm: ready, mute=$mute")
            val ear = AlarmEar(kinds, t, if (mute) AlarmEar.WIN / 4 else AlarmEar.WIN / 2)
            val seen = LongArray(Telltale.entries.size) { -AGAIN_S * SR - 1 }; var no = 0
            val mic = ShortArray(SR / 10); val dec = Decim3(); val f = FloatArray(SR / 30 + 2)
            while (running) {
                val k = inRing.read(mic, 0, mic.size)
                if (k == 0) { Thread.sleep(20); continue }
                ear.hear(f, dec.process(mic, k, f)) { end, there ->
                    val e = end * 3
                    if (there.isNotEmpty()) {
                        quietTo = e + (AFTER_S * SR).toLong()
                        val new = there.filter { e - seen[it.ordinal] > AGAIN_S * SR }; there.forEach { seen[it.ordinal] = e }
                        if (new.isNotEmpty()) news = "${++no}:" + new.sorted().joinToString(",") { it.name }
                    }
                    judged = e   // after quietTo: the audio thread reads them the other way round
                }
            }
        } catch (t: Throwable) { running = false; state = "error"; log('E', "background alarm stopped${if (mute) ", sending silence" else ""}: ${t.javaClass.simpleName}: ${t.message}") }
        finally { runCatching { t?.close() } }
    }

    /** Audio thread: [mic] = the microphone now, [held] = the same after the [Bleeper], [DELAY_S] old, or null without one. Returns what may go on to the voice changer, valid until the next call */
    fun process(mic: ShortArray, held: ShortArray?, n: Int): ShortArray {
        if (!mute) { inRing.write(mic, 0, n); return held ?: mic }
        if (out.size < n) out = ShortArray(n)
        if (state == "loading") { out.fill(0, 0, n); return out }
        if (inRing.capacity - inRing.size() >= n) inRing.write(mic, 0, n) else { state = "slow"; running = false }   // seconds behind: the times no longer fit
        for (i in 0 until n) line[((fed + i) % line.size).toInt()] = mic[i]
        val at = fed - delay; fed += n
        val known = at >= 0 && judged >= at + n; val hush = at < quietTo
        quiet = hush && known
        if (at >= 0 && running) { late = if (known) maxOf(0, late - n / 4) else late + n; if (late > SR * 2) { late = SR * 2; state = "slow" } else if (late == 0 && state == "slow") state = "on" }
        val open = known && !hush
        for (i in 0 until n) {
            gate = (gate + (if (open) 1f else -1f) / FADE).coerceIn(0f, 1f)
            out[i] = if (gate == 0f || at + i < 0) 0 else ((if (held != null) held[i] else line[((at + i) % line.size).toInt()]) * gate).toInt().toShort()
        }
        return out
    }
}
