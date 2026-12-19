package com.taocrypt.micmask.inject

import micmask.core.Fft
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Numbers as saved in Settings ("1.0,2.0,…"); damaged entries become NaN, which the parameter table turns into the default */
internal fun numbers(saved: String?) = if (saved.isNullOrEmpty()) FloatArray(0) else saved.split(',').map { it.toFloatOrNull() ?: Float.NaN }.toFloatArray()

/**
 * The microphone before the voice is changed, in every mode: gain, noise gate, range, notches, hum, loudness.
 * Travels in the parameter array from [FxChain.P_IN] on, like the output filter.
 */
data class MicIn(val gain: Float = 0f, val gate: Float = -80f, val hp: Float = 20f, val lp: Float = 20000f, val cut: Boolean = false, val hum: Boolean = false,
                 val max: Float = 0f, val norm: Int = 0, val comp: Float = 0f, val notch: List<Pair<Float, Float>> = emptyList()) {
    val off get() = this == MicIn()
    fun toArray(): FloatArray = floatArrayOf(gain, gate, hp, lp, if (cut) 1f else 0f, if (hum) 1f else 0f, max, norm.toFloat(), comp) +
        FloatArray(2 * FxChain.NOTCHES) { i -> notch.getOrNull(i / 2)?.let { if (i % 2 == 0) it.first else it.second } ?: 0f }
    fun put(p: FloatArray) { toArray().copyInto(p, FxChain.P_IN) }

    companion object {
        const val SIZE = 9 + 2 * FxChain.NOTCHES
        /** Out of any mode's parameters */
        fun inside(p: FloatArray): MicIn {
            val a = FxSpec.sanitize(p).copyOfRange(FxChain.P_IN, FxChain.P_IN + SIZE)
            return MicIn(a[0], a[1], a[2], maxOf(a[3], a[2] + 300f), a[4] >= 0.5f, a[5] >= 0.5f, a[6], a[7].toInt(), a[8], OutFilter.notches(a.copyOfRange(9, SIZE)))
        }
        /** As saved in Settings */
        fun of(saved: String?): MicIn = inside(FxChain.neutral().also { numbers(saved).let { a -> a.copyInto(it, FxChain.P_IN, 0, minOf(a.size, SIZE)) } })
    }
}

/**
 * Runs [MicIn] on the microphone, right after echo cancellation. Before it, the gate of push to talk ([FxChain.P_SHUT]): here and not at the output, because the
 * AI is up to a second behind. What was said while the button was held still comes out whole after it is let go, and nothing from before it was pressed does.
 */
class MicStage(private val sr: Int = 48000) {
    private val filter = OutFilter(sr)
    @Volatile private var pending: MicIn? = null
    private var cfg = MicIn(); private var gain = 1f; private var gate = 0f
    private var env = 0f; private var open = 0f
    private val envRel = exp(-1f / (0.15f * sr))
    private var out = ShortArray(0); private var buf = FloatArray(0)

    /** Any thread; applied at the next block */
    fun set(params: FloatArray) { pending = MicIn.inside(params); shut = params.getOrElse(FxChain.P_SHUT) { 0f } >= 0.5f }
    fun reset() { clear(); talk = if (shut) 0f else 1f }
    private fun clear() { filter.reset(); env = 0f; open = 0f }
    @Volatile private var shut = false
    /** 1 = the microphone is open, 0 = closed; 5 ms from one to the other */
    private var talk = 1f; private val talkStep = 200f / sr

    private fun apply() {
        val c = pending ?: return; pending = null
        if (c == cfg) return
        if (cfg.off) clear()
        cfg = c; gain = 10f.pow(c.gain / 20f); gate = if (c.gate > -79f) 10f.pow(c.gate / 20f) else 0f
        filter.set(FxChain.neutral().also { OutFilter.put(it, c.hp, c.lp, c.hum, c.cut, c.notch, c.max, c.norm, c.comp) })
    }

    /** Gain, then the gate: opens within 1 ms, closes over 40 ms once nothing has been louder than the threshold for about 0.15 s */
    private fun level(x: FloatArray, n: Int) {
        for (i in 0 until n) {
            var s = x[i] * gain
            if (gate > 0f) { env = maxOf(abs(s), env * envRel); open += if (env > gate) (1f - open) * 0.02f else -open * 0.0005f; s *= open }
            x[i] = s
        }
    }

    /** The same array if nothing is set, else one that is valid until the next call */
    fun process(mic: ShortArray, n: Int = mic.size): ShortArray {
        apply()
        val gated = shut || talk < 1f
        if (cfg.off && !gated) return mic
        if (out.size < n) { out = ShortArray(n); buf = FloatArray(n) }
        for (i in 0 until n) { if (gated) talk = (if (shut) talk - talkStep else talk + talkStep).coerceIn(0f, 1f); buf[i] = mic[i] / 32768f * talk }
        if (cfg.off) { for (i in 0 until n) out[i] = (buf[i] * 32768f).toInt().toShort(); return out }
        level(buf, n); filter.process(buf, n)
        for (i in 0 until n) out[i] = filter.pcm16(buf[i]).toShort()
        return out
    }

    /** A whole recording: same length, without the filter's delay */
    fun offline(x: ShortArray): ShortArray {
        apply()
        if (cfg.off) return x
        val f = FloatArray(x.size) { x[it] / 32768f }
        level(f, f.size)
        val y = filter.offline(f)
        return ShortArray(y.size) { Math.round(y[it] * 32767f).coerceIn(-32768, 32767).toShort() }
    }
}

/**
 * The microphone others seem to hear: the tone of other hardware, put on the finished voice (the AI voice would erase it if it came earlier).
 * [curve] = dB at [BANDS]; [noise] = its own hiss in dBFS; [comp] = built-in compression; [drive] = overload; [rate] = index into [RATES];
 * [far] = 0 at the mouth … 1 across the room. Travels in the parameter array from [FxChain.P_SIM] on.
 */
data class MicSim(val on: Boolean = false, val curve: List<Float> = List(BANDS.size) { 0f }, val hp: Float = 20f, val lp: Float = 20000f,
                  val noise: Float = -90f, val comp: Float = 0f, val drive: Float = 0f, val rate: Int = 0, val far: Float = 0f) {
    fun toArray(): FloatArray = floatArrayOf(if (on) 1f else 0f) + curve + floatArrayOf(hp, lp, noise, comp, drive, rate.toFloat(), far)
    fun put(p: FloatArray) { toArray().copyInto(p, FxChain.P_SIM) }
    /** Highest frequency that gets through */
    val top get() = if (RATES[rate] == 0) lp else minOf(lp, RATES[rate] * 0.46f)

    companion object {
        val BANDS = floatArrayOf(60f, 120f, 250f, 500f, 1000f, 2000f, 3000f, 4000f, 6000f, 8000f, 11000f, 15000f)
        /** Sample rates to imitate, 0 = leave it */
        val RATES = intArrayOf(0, 32000, 22050, 16000, 11025, 8000)
        const val SIZE = 8 + 12
        /** Strongest boost or cut of one band, dB */
        const val MAX_DB = 24f
        fun inside(p: FloatArray): MicSim {
            val a = FxSpec.sanitize(p).copyOfRange(FxChain.P_SIM, FxChain.P_SIM + SIZE); val b = 1 + BANDS.size
            return MicSim(a[0] >= 0.5f, a.slice(1 until b), a[b], maxOf(a[b + 1], a[b] + 300f), a[b + 2], a[b + 3], a[b + 4], a[b + 5].toInt(), a[b + 6])
        }
        fun of(saved: String?): MicSim = inside(FxChain.neutral().also { numbers(saved).let { a -> a.copyInto(it, FxChain.P_SIM, 0, minOf(a.size, SIZE)) } })

        /** Average speech, level per third of an octave at [BANDS] (Byrne et al. 1994, men and women together, dB) */
        private val SPEECH = floatArrayOf(38f, 57.4f, 60.3f, 62.1f, 53.7f, 48.7f, 47.1f, 45.6f, 44.4f, 43.7f, 42.5f, 40.8f)
        /** How much louder [curve] makes average speech, dB */
        internal fun loudness(curve: List<Float>): Float {
            var a = 0.0; var b = 0.0
            for (i in SPEECH.indices) { val p = 10.0.pow(SPEECH[i] / 10.0); b += p; a += p * 10.0.pow(curve[i] / 10.0) }
            return (10 * log10(a / b)).toFloat()
        }

        /**
         * The microphone a speech recording was made with: its tone compared with average speech, its range and its hiss. A few seconds of the
         * voice's own tone are in it too, so longer recordings (30 s and more) come closer. Throws if there is too little speech.
         */
        fun match(x: FloatArray, sr: Int): MicSim {
            val n = 4096; val hop = n / 2; val win = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / n) }
            val frames = (0..x.size - n step hop).toList()
            fun db(at: Int): Float { var e = 0.0; for (i in at until at + n) e += x[i].toDouble() * x[i]; return (10 * log10(e / n + 1e-12)).toFloat() }
            val level = frames.map { db(it) }; val sorted = level.sorted()
            require(sorted.isNotEmpty()) { "too short" }
            val loud = sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.size - 1)]; val quiet = sorted[sorted.size / 20]
            val talk = frames.filterIndexed { i, _ -> level[i] > loud - 20f && level[i] > quiet + 6f }
            require(talk.size * hop >= 3 * sr) { "too little speech" }
            val pow = DoubleArray(n / 2 + 1); val re = DoubleArray(n); val im = DoubleArray(n)
            for (at in talk) { for (i in 0 until n) { re[i] = x[at + i] * win[i]; im[i] = 0.0 }; Fft.fft(re, im); for (k in pow.indices) pow[k] += re[k] * re[k] + im[k] * im[k] }
            fun band(lo: Double, hi: Double): Float { var s = 0.0
                for (k in maxOf(1, (lo * n / sr).toInt())..minOf(n / 2, maxOf((lo * n / sr).toInt() + 1, (hi * n / sr).toInt()))) s += pow[k]
                return (10 * log10(s / talk.size + 1e-20)).toFloat() }
            val third = 2.0.pow(1.0 / 6)
            val nyq = sr / 2f
            val got = BANDS.map { if (it * third > nyq) Float.NaN else band(it / third, it * third) }
            // where the sound ends: the last 500 Hz step that is less than 50 dB below the loudest one
            val step = 500; val steps = (0 until (nyq / step).toInt()).map { band(it * step.toDouble(), (it + 1) * step.toDouble()) }
            val most = steps.max(); val end = ((steps.indexOfLast { it > most - 50f } + 1) * step).toFloat()
            val mid = (3..7).map { got[it] - SPEECH[it] }.average().toFloat()
            var last = 0f
            val curve = BANDS.indices.map { i -> if (!got[i].isNaN() && BANDS[i] < end) last = (got[i] - SPEECH[i] - mid).coerceIn(-MAX_DB, MAX_DB); last }
            return MicSim(true, curve, 20f, if (end >= nyq - step && nyq >= 19900f) 20000f else end.coerceIn(1000f, 20000f), (quiet - (loud + 20f)).coerceIn(-90f, -40f))
        }
    }
}

/** Runs [MicSim] inside the output filter; adds no delay */
internal class MicSimFx(private val sr: Int) {
    var cfg = MicSim(); private set
    private class Bq { var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y } }
    private val hp = Array(2) { Bq() }; private var hpOn = false
    private var taps = FloatArray(TAPS); private var old: FloatArray? = null
    private var hist = FloatArray(TAPS - 1 + sr / 100)
    private val comp = Compressor(sr); private val rnd = java.util.Random(); private var hiss = 0f
    // first reflections of the room (desk, wall), the later ones duller
    private val room = FloatArray(sr / 20); private var roomAt = 0; private val lags = intArrayOf(7, 13, 23, 37).map { it * sr / 1000 }.toIntArray(); private var dull = 0f

    fun set(c: MicSim) {
        if (c == cfg) return
        val fresh = !cfg.on; cfg = c
        if (!c.on) return
        // the voice stays as loud as it was; the distance takes away the closeness (bass)
        val far = floatArrayOf(-9f, -8f, -5f, -2f, 0f, 0f, 0f, -0.5f, -1.5f, -3f, -5f, -7f)
        val curve = c.curve.mapIndexed { i, v -> v + far[i] * c.far }; val even = MicSim.loudness(curve)
        val next = design(curve.map { it - even }, c.top)
        if (fresh) { hist.fill(0f); room.fill(0f); dull = 0f; comp.reset(); for (q in hp) { q.z1 = 0f; q.z2 = 0f }; old = null } else old = taps
        taps = next
        hpOn = c.hp > 25f
        if (hpOn) for ((i, q) in hp.withIndex()) { val w = 2 * PI * c.hp / sr; val a = sin(w) / (2 * HP_Q[i]); val a0 = 1 + a; val k = (1 + cos(w)) / 2
            q.b0 = (k / a0).toFloat(); q.b1 = (-2 * k / a0).toFloat(); q.b2 = q.b0; q.a1 = (-2 * cos(w) / a0).toFloat(); q.a2 = ((1 - a) / a0).toFloat() }
        comp.amount = c.comp
        hiss = if (c.noise > -89f) 10f.pow((c.noise + 8f * c.far) / 20f) else 0f   // farther away = turned up more
    }

    /** Minimum-phase filter for the curve (dB at the bands, straight lines between them on the pitch scale), nothing above [top] */
    private fun design(curve: List<Float>, top: Float): FloatArray {
        val n = 4096; val re = DoubleArray(n); val im = DoubleArray(n); val b = MicSim.BANDS
        for (k in 0..n / 2) {
            val f = k.toFloat() * sr / n
            var d = when { f <= b[0] -> curve[0]; f >= b.last() -> curve.last()
                else -> { val i = b.indexOfLast { it <= f }; val t = ln(f / b[i]) / ln(b[i + 1] / b[i]); curve[i] + (curve[i + 1] - curve[i]) * t } }
            if (top < 19900f && f > top) d -= minOf(80f, (f - top) / (top * 0.06f + 100f) * 80f)
            re[k] = d * LN10_20; if (k in 1 until n / 2) re[n - k] = re[k]
        }
        // real cepstrum, folded: log magnitude → minimum phase
        Fft.fft(re, im)
        for (k in 0 until n) { re[k] /= n; im[k] = 0.0 }
        for (k in 1 until n / 2) { re[k] *= 2.0; re[n - k] = 0.0 }
        Fft.fft(re, im)
        for (k in 0 until n) { val m = exp(re[k]); val p = im[k]; re[k] = m * cos(p); im[k] = -m * sin(p) }   // conjugate: the forward transform then works as the inverse one
        Fft.fft(re, im)
        return FloatArray(TAPS) { i -> (re[i] / n * if (i < TAPS * 3 / 4) 1.0 else 0.5 + 0.5 * cos(PI * (i - TAPS * 3 / 4) / (TAPS / 4))).toFloat() }
    }

    fun process(x: FloatArray, n: Int, from: Int = 0) {
        if (!cfg.on) return
        if (hist.size < TAPS - 1 + n) hist = hist.copyOf(TAPS - 1 + n)
        val far = cfg.far; val h = hist
        for (i in 0 until n) {
            var s = x[from + i]; if (s.isNaN()) s = 0f
            if (far > 0f) {
                var r = 0f; for (j in lags.indices) r += room[Math.floorMod(roomAt - lags[j], room.size)] * ROOM[j]
                dull += 0.35f * (r - dull); room[roomAt] = s; roomAt = (roomAt + 1) % room.size
                s = s * (1f - 0.25f * far) + dull * far
            }
            if (hiss > 0f) s += (rnd.nextFloat() * 2f - 1f) * 1.732f * hiss
            h[TAPS - 1 + i] = s
        }
        val o = old; old = null
        for (i in 0 until n) {
            var y = conv(h, taps, TAPS - 1 + i)
            if (o != null) { val t = (i + 1f) / n; y = y * t + conv(h, o, TAPS - 1 + i) * (1f - t) }
            if (hpOn) { y = hp[0].run(y); y = hp[1].run(y) }
            if (cfg.drive > 0f) { val g = 1f + 9f * cfg.drive; y = tanh(y * g) / sqrt(g) }
            if (cfg.comp > 0f) y = comp.run(y)
            val a = abs(y); if (a > 0.7f) y = (0.7f + 0.3f * tanh((a - 0.7f) / 0.3f)) * if (y < 0) -1 else 1   // a strong boost must not clip hard
            x[from + i] = y
        }
        System.arraycopy(h, n, h, 0, TAPS - 1)
    }
    private fun conv(h: FloatArray, t: FloatArray, at: Int): Float { var s = 0f; for (j in 0 until TAPS) s += t[j] * h[at - j]; return s }

    private companion object {
        const val TAPS = 512
        const val LN10_20 = 0.11512925464970229
        val HP_Q = doubleArrayOf(0.5412, 1.3066)
        val ROOM = floatArrayOf(0.42f, 0.34f, 0.27f, 0.2f)
    }
}
