package micmask.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Makes a frame of speech from scratch, for [FormantEnvShifter] (same frames: [nFft] long, one per hop, Hann window on the way out).
 * From the speaker only three things get in: the pitch (as the voice changer has set it), the loudness in [STEP_DB] steps, and which of the
 * shared sound shapes ([VoiceShapes], averages over many people) are nearest to this moment. The tone is a sum of new harmonics, the rest
 * is new noise; nothing of the recorded wave, its phases, its breath or the room is in the result.
 */
class VoiceRebuilder(sampleRate: Int, private val nFft: Int, private val hop: Int) {
    companion object {
        /** Bands of a sound shape, evenly spaced on the mel scale */
        const val BANDS = 28
        private const val LOW_HZ = 100.0; private const val HIGH_HZ = 7800.0
        private const val STEP_DB = 2.0
        /** Further than this under the loudest recent moment is background: left out */
        private const val RANGE_DB = 42.0
        /** Closer than this to the quietest recent moment is the room */
        private const val ROOM_DB = 4.0
        /** Four overlapping frames of the same wave add up, frames of new noise only by their power: Σw² / √Σw⁴ of the Hann window */
        internal const val NOISE_UP = 1.434
        /** Low, middle and high bands are looked up separately (first band of each part): with one shape for all of them half the words were lost */
        val PARTS = intArrayOf(0, 10, 19, BANDS)
        /** So many nearest shapes are averaged: one alone jumps audibly from frame to frame */
        private const val NEAR = 4
        private const val DB = 20.0 / 2.302585092994046
        private fun mel(f: Double) = 2595.0 * log10(1 + f / 700.0)
    }

    private val m = nFft / 2; private val nb = m + 1; private val binHz = sampleRate.toDouble() / nFft
    private val centre = DoubleArray(BANDS) { i -> 700.0 * (10.0.pow((mel(LOW_HZ) + (mel(HIGH_HZ) - mel(LOW_HZ)) * i / (BANDS - 1)) / 2595.0) - 1) }
    /** Position of every bin between the band centres */
    private val bandAt = IntArray(nb); private val bandFr = DoubleArray(nb)
    private val fft = RealFft(nFft)
    private val ln = DoubleArray(nb); private val phase = DoubleArray(nb); private val cep = DoubleArray(nFft); private val zero = DoubleArray(nb)
    private val nRe = DoubleArray(nb); private val nIm = DoubleArray(nb)
    private val near = IntArray(NEAR); private val nearD = DoubleArray(NEAR)

    init {
        for (k in 0 until nb) {
            val f = (k * binHz).coerceIn(LOW_HZ, HIGH_HZ); var i = 0
            while (i < BANDS - 2 && f > centre[i + 1]) i++
            bandAt[k] = i; bandFr[k] = (mel(f) - mel(centre[i])) / (mel(centre[i + 1]) - mel(centre[i]))
        }
    }

    /** Band levels of the latest frame in dB around their own average: also what tools/anoneval/Codebook.kt learns the shapes from */
    val shape = DoubleArray(BANDS)
    /** Level of the latest frame, dBFS */
    var level = -200.0; private set
    private val made = DoubleArray(BANDS)
    /** [own]: how much stronger the speaker's first harmonic is than the second (average, ln amplitude), from so many frames */
    private var h12 = 0.0; private var h12N = 0
    private var turn = 0.0; private var lastF0 = 0f; private var top = -200.0; private var low = -60.0
    private var rng = 1L
    private fun rand(): Double { rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17); return (rng ushr 11) / (1L shl 53).toDouble() }
    fun seed(s: Long) { rng = if (s == 0L) 1L else s }
    fun reset() { turn = 0.0; lastF0 = 0f; top = -200.0; low = -60.0; h12 = 0.0; h12N = 0 }

    /** Replaces a spectral envelope (natural log) by the nearest shared shapes */
    fun snap(env: DoubleArray) {
        measure(env); choose()
        for (k in 0 until nb) {
            var v = made[bandAt[k]] + (made[bandAt[k] + 1] - made[bandAt[k]]) * bandFr[k]
            val hz = k * binHz
            if (hz > HIGH_HZ) v -= 18 * ln(hz / HIGH_HZ) / ln(2.0) else if (hz < LOW_HZ) v -= 12 * (1 - hz / LOW_HZ) * 2
            env[k] = v / DB
        }
    }

    /**
     * Keeps the speaker's own envelope: only what [frame] makes of it is new, the same vocal cords for everybody. The one trace the cords leave in an envelope is
     * the first harmonic: stronger than the second in a breathy voice, weaker in a creaky one. Both get equally strong, the average of 26 speakers. [f0] = pitch the envelope was taken at (0 = no voice), learned from only if it is [sure].
     */
    fun own(env: DoubleArray, f0: Float, sure: Boolean) {
        measure(env); shape.copyInto(made)
        if (f0 <= 0f) return
        val h = f0 / binHz
        if (sure && level > top - 15) h12 += (env[h.roundToInt()] - env[(2 * h).roundToInt()] - h12) * maxOf(1.0 / ++h12N, 0.005)
        val d = -h12.coerceIn(-1.15, 1.15) * minOf(1.0, h12N / 25.0)   // at most 10 dB
        for (k in 0 until (2 * h).toInt()) env[k] += d * minOf(1.0, 2 - k / h)
    }

    /**
     * Replaces the frame [re] / [im] (its energy is the loudness, [fullScale] that of a full-scale one). [env] = the envelope it gets, from [snap] or [own], perhaps moved since;
     * [f0] = pitch of the new voice in Hz, 0 = no tone; [whisper] 0..1 takes the tone away.
     */
    fun frame(env: DoubleArray, f0: Float, whisper: Double, fullScale: Double, re: DoubleArray, im: DoubleArray) {
        var e = 1e-20; for (k in 0 until nb) e += re[k] * re[k] + im[k] * im[k]
        level = 10 * log10(e / fullScale)
        top = maxOf(level, top - 0.05)   // forgets 5 dB a second
        low = maxOf(minOf(level, low + 0.1, top - 30), -70.0)   // a closed microphone (digital silence) is not the room
        re.fill(0.0); im.fill(0.0)
        val voicedNow = f0 > 0f; val voiced = ((if (voicedNow) 0.5 else 0.0) + (if (lastF0 > 0f) 0.5 else 0.0)) * (1 - whisper)
        val f = if (voicedNow) f0 else lastF0
        // the tone goes on where the last frame left it: both agree half-way between the two frames
        if (f > 0f) { turn += 0.5 * (f + (if (lastF0 > 0f) lastF0 else f)) * hop / (binHz * nFft); turn -= kotlin.math.floor(turn) }
        lastF0 = f0
        if (level < maxOf(top - RANGE_DB, low + ROOM_DB, -60.0)) return
        var mean = 0.0; for (k in 0 until nb) mean += env[k]
        mean /= nb; for (k in 0 until nb) ln[k] = env[k] - mean
        minimumPhase()
        // sounds that live on their hiss (z, v) have no tone up there
        val hiss = ((made.copyOfRange(BANDS - 6, BANDS).average() - made.copyOfRange(0, 8).average() + 12) / 12).coerceIn(0.0, 1.0)
        if (voiced > 0) tone(f / binHz, voiced, hiss, re, im)
        var got = 1e-20; for (k in 0 until nb) got += re[k] * re[k] + im[k] * im[k]
        got += noise(voiced, hiss, re, im)
        re[0] = 0.0; im[0] = 0.0; re[m] = 0.0; im[m] = 0.0
        val g = sqrt(fullScale * 10.0.pow((level / STEP_DB).roundToInt() * STEP_DB / 10) / got)
        for (k in 0 until nb) { re[k] *= g; im[k] *= g }
    }

    /** Share of the tone at [hz]: pure below 2 kHz, gone at 8 kHz */
    private fun tonal(hz: Double, hiss: Double): Double { val t = ((hz - 2000) / 6000).coerceIn(0.0, 1.0); return (1 - t) * (1 - t) * (1 - hiss * (hz / 3000).coerceIn(0.0, 1.0)) }

    /** Harmonics of [f0] (in bins): each is the Hann window's spectrum at its place, so the pitch is exact, not rounded to a bin */
    private fun tone(f0: Double, voiced: Double, hiss: Double, re: DoubleArray, im: DoubleArray) {
        val amp = sqrt(f0 / 1.5 * voiced); var h = 1
        while (h * f0 < m - 4) {
            val f = h * f0; val i = f.toInt(); val fr = f - i
            val a = amp * exp(ln[i] + (ln[i + 1] - ln[i]) * fr) * sqrt(tonal(f * binHz, hiss)); h++
            if (a < 1e-9) continue
            val ph = 2 * PI * (h - 1) * turn + phase[i] + (phase[i + 1] - phase[i]) * fr
            val c = a * cos(ph); val s = a * sin(ph)
            for (b in maxOf(1, i - 2)..i + 3) {
                val d = b - f; val w = if (abs(d) < 1e-6) 1.0 else if (abs(abs(d) - 1) < 1e-6) 0.5 else sin(PI * d) / (PI * d * (1 - d * d))
                val x = if (b and 1 == 0) w else -w   // time zero is the middle of the frame
                re[b] += x * c; im[b] += x * s
            }
        }
    }

    /** Returns the energy it will be heard with */
    private fun noise(voiced: Double, hiss: Double, re: DoubleArray, im: DoubleArray): Double {
        for (k in 0 until nb) {
            val share = 1 - voiced * tonal(k * binHz, hiss) * 0.99   // a trace of breath under the tone
            val a = exp(ln[k]) * sqrt(share / 0.375); val ph = 2 * PI * rand(); nRe[k] = a * cos(ph); nIm[k] = a * sin(ph)
        }
        // the Hann window, as a convolution
        var e = 0.0
        for (k in 1 until m) { val x = 0.5 * nRe[k] - 0.25 * (nRe[k - 1] + nRe[k + 1]); val y = 0.5 * nIm[k] - 0.25 * (nIm[k - 1] + nIm[k + 1]); e += x * x + y * y; re[k] += NOISE_UP * x; im[k] += NOISE_UP * y }
        return e
    }

    /** The phase a throat with this envelope would have: without it the pulses sound like a buzzer */
    private fun minimumPhase() {
        fft.inverse(ln, zero, cep)
        for (i in 1 until m) cep[i] *= 2.0
        java.util.Arrays.fill(cep, m + 1, nFft, 0.0)
        fft.forward(cep, nRe, phase)
    }

    private fun measure(env: DoubleArray) {
        val sum = shape; sum.fill(0.0); var mean = 0.0
        for (b in 0 until BANDS) {
            val lo = if (b == 0) centre[0] * 0.7 else centre[b - 1]; val hi = if (b == BANDS - 1) centre[b] * 1.02 else centre[b + 1]
            var w = 0.0; var v = 0.0
            for (k in (lo / binHz).toInt() + 1..minOf(m, (hi / binHz).toInt())) {
                val f = k * binHz; val t = if (f <= centre[b]) (f - lo) / (centre[b] - lo) else (hi - f) / (hi - centre[b])
                if (t > 0) { w += t; v += t * env[k] }
            }
            sum[b] = v / w * DB; mean += sum[b]
        }
        mean /= BANDS; for (b in 0 until BANDS) shape[b] = (shape[b] - mean).coerceIn(-48.0, 30.0)
    }

    /** [made] = average of the nearest shared shapes, the nearer the more; each of [PARTS] on its own */
    private fun choose() {
        val all = VoiceShapes.ALL; val n = all.size / BANDS
        for (part in 0 until PARTS.size - 1) {
            val from = PARTS[part]; val to = PARTS[part + 1]
            nearD.fill(1e18)
            for (i in 0 until n) {
                var d = 0.0; val at = i * BANDS
                for (b in from until to) { val x = all[at + b] - shape[b]; d += x * x; if (d >= nearD[NEAR - 1]) break }
                if (d < nearD[NEAR - 1]) {
                    var j = NEAR - 1
                    while (j > 0 && nearD[j - 1] > d) { nearD[j] = nearD[j - 1]; near[j] = near[j - 1]; j-- }
                    nearD[j] = d; near[j] = i
                }
            }
            var sw = 0.0; java.util.Arrays.fill(made, from, to, 0.0)
            for (j in 0 until minOf(NEAR, n)) { val w = 1 / (nearD[j] + 1.0); sw += w; for (b in from until to) made[b] += w * all[near[j] * BANDS + b] }
            for (b in from until to) made[b] /= sw
        }
    }
}
