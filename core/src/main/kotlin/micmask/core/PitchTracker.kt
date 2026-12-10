package micmask.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight real-time pitch tracker (YIN) for the basic voice changer: intonation range and vocal fry.
 *
 * Input at [sampleRate] is low-passed (4th-order Butterworth, 3.6 kHz) and decimated to ~16 kHz; one estimate
 * per [push] over the most recent [WINDOW_MS] window. Cost per 10 ms block: about window × maxLag MACs (~85k at 60 Hz floor).
 * Not thread-safe: call from the audio thread; [setRange] may be called from any thread.
 */
class PitchTracker(val sampleRate: Int = 48000) {
    companion object {
        const val WINDOW_MS = 20
        private const val THRESH = 0.15
        private const val SILENCE = 1e-3   // RMS below this (≈ −60 dBFS) is unvoiced
    }

    private val dec = maxOf(1, sampleRate / 16000)
    private val rate = sampleRate.toDouble() / dec
    private val win = (rate * WINDOW_MS / 1000).toInt()
    private val maxLagCap = (rate / 40).toInt()          // lowest settable f0: 40 Hz
    private val ring = DoubleArray(Integer.highestOneBit(win + maxLagCap + 2) shl 1)
    private val rmask = ring.size - 1
    private var w = 0L
    private val buf = DoubleArray(win + maxLagCap + 2)
    private var phase = 0
    private val d = DoubleArray(maxLagCap + 2)

    @Volatile private var fMin = 60f
    @Volatile private var fMax = 500f

    /** Last estimate in Hz; 0 when unvoiced or silent */
    var f0 = 0f; private set
    val voiced: Boolean get() = f0 > 0f

    fun setRange(min: Float, max: Float) {
        val lo = if (min.isNaN()) 60f else min.coerceIn(40f, 400f)
        val hi = if (max.isNaN()) 500f else max.coerceIn(lo * 1.5f, 1200f)
        fMin = lo; fMax = hi
    }

    fun reset() { ring.fill(0.0); w = 0L; phase = 0; f0 = 0f; z.fill(0.0) }

    // Anti-alias low-pass before decimation: two biquads (Butterworth Q 0.5412 / 1.3066)
    private val q1 = lp(3600.0, 0.5412); private val q2 = lp(3600.0, 1.3066)
    private val z = DoubleArray(4)
    private fun lp(f: Double, q: Double): DoubleArray {
        val w = 2 * PI * f / sampleRate; val c = cos(w); val a = sin(w) / (2 * q); val a0 = 1 + a
        return doubleArrayOf((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - a) / a0)
    }
    private fun bq(q: DoubleArray, x: Double, zi: Int): Double {
        val y = q[0] * x + z[zi]; z[zi] = q[1] * x - q[3] * y + z[zi + 1]; z[zi + 1] = q[2] * x - q[4] * y; return y
    }

    /** Feed audio and update [f0] from the latest window */
    fun push(x: FloatArray, off: Int = 0, len: Int = x.size - off) {
        for (i in off until off + len) {
            val v = x[i].toDouble().let { if (it.isNaN()) 0.0 else it }
            val y = if (dec > 1) bq(q2, bq(q1, v, 0), 2) else v
            if (++phase >= dec) { phase = 0; ring[(w and rmask.toLong()).toInt()] = y; w++ }
        }
        f0 = estimate()
    }

    private fun estimate(): Float {
        val minLag = maxOf(2, (rate / fMax).toInt())
        val maxLag = minOf(maxLagCap, (rate / fMin).toInt())
        val n = win + maxLag
        if (w < n || minLag >= maxLag) return 0f
        for (j in 0 until n) buf[j] = ring[((w - n + j) and rmask.toLong()).toInt()]   // latest n samples, oldest first
        val s = 0
        var e = 0.0
        for (j in 0 until win) { val v = buf[s + maxLag + j]; e += v * v }
        if (sqrt(e / win) < SILENCE) return 0f
        // YIN difference function + cumulative mean normalisation
        var run = 0.0
        d[0] = 1.0
        for (tau in 1..maxLag) {
            var acc = 0.0
            for (j in 0 until win) { val a = buf[s + j] - buf[s + j + tau]; acc += a * a }
            run += acc
            d[tau] = if (run > 0.0) acc * tau / run else 1.0
        }
        var tau = minLag
        while (tau <= maxLag && d[tau] >= THRESH) tau++
        if (tau > maxLag) return 0f
        while (tau + 1 <= maxLag && d[tau + 1] < d[tau]) tau++
        // parabolic interpolation around the minimum
        var t = tau.toDouble()
        if (tau in 1 until maxLag) {
            val a = d[tau - 1]; val b = d[tau]; val c = d[tau + 1]
            val den = a - 2 * b + c
            if (den > 1e-12) t += 0.5 * (a - c) / den
        }
        val f = rate / t
        return if (f in fMin.toDouble()..fMax.toDouble()) f.toFloat() else 0f
    }

    /** Semitones of [f] relative to 100 Hz (handy for intonation math) */
    fun semis(f: Float): Float = (12.0 * ln(f / 100.0) / ln(2.0)).toFloat()
}
