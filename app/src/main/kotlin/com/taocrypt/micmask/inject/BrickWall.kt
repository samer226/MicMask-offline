package com.taocrypt.micmask.inject

import micmask.core.Fft
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Band limit that removes instead of attenuates: a linear-phase FIR (Kaiser window, −100 dB) run as overlap-save FFT convolution.
 * The whole slope lies inside the band, so at the two edges and everywhere beyond them only the rounding error of 16-bit audio is left.
 * Delays the sound by [delay] samples (37.5 ms at 48 kHz); a slope this steep is not possible with less. [fine] = slopes half as wide
 * for twice the delay (75 ms): a 100 Hz notch would otherwise take 280 Hz of a narrow band with it.
 */
internal class BrickWall(private val sr: Int, fine: Boolean = false) {
    private val fft = if (fine) 8192 else 4096; private val taps = if (fine) 7201 else 3601
    val delay = taps / 2
    /** Width of each slope at 48 kHz for −100 dB (Kaiser: 85 / 43 Hz), plus a little margin */
    private val slope = (if (fine) FINE_HZ else 90.0) * sr / 48000
    private val maxBlock = fft - taps + 1
    private val window = DoubleArray(taps) { val r = (it - delay) / delay.toDouble(); i0(BETA * sqrt(1 - r * r)) / i0(BETA) }
    private inner class Spec { val re = DoubleArray(fft); val im = DoubleArray(fft) }
    private var now = Spec(); private var old = Spec(); private var fade = false
    private val hist = DoubleArray(fft); private val re = DoubleArray(fft / 2); private val im = DoubleArray(fft / 2)
    private val wr = DoubleArray(fft / 4 + 1) { cos(2 * PI * it / fft) }; private val wi = DoubleArray(fft / 4 + 1) { -sin(2 * PI * it / fft) }
    private val prev = DoubleArray(maxBlock)

    /**
     * Keep only [low]..[high] Hz (0 = no lower edge, sr / 2 = no upper edge) without the [notches] (lowest to highest Hz).
     * [fresh] = was off before: forget the old sound. Returns how many Hz are left; 0 = silence.
     */
    fun set(low: Float, high: Float, fresh: Boolean, notches: List<Pair<Float, Float>> = emptyList()): Double {
        if (fresh) hist.fill(0.0) else { val s = old; old = now; now = s }
        fade = !fresh
        val keep = keep(low, high, notches, slope / 2, sr / 2.0)
        now.re.fill(0.0); now.im.fill(0.0)
        for ((a, b) in keep) { val f1 = a / sr; val f2 = b / sr
            now.re[delay] += 2 * (f2 - f1)
            // sin(2πf·m) for m = 1, 2, 3 … by turning a pointer step by step: the edges can move every 10 ms, calling sin for each sample is too slow
            val c1 = cos(2 * PI * f1); val s1 = sin(2 * PI * f1); val c2 = cos(2 * PI * f2); val s2 = sin(2 * PI * f2)
            var x1 = 1.0; var y1 = 0.0; var x2 = 1.0; var y2 = 0.0
            for (m in 1..delay) {
                val t1 = x1 * c1 - y1 * s1; y1 = x1 * s1 + y1 * c1; x1 = t1; val t2 = x2 * c2 - y2 * s2; y2 = x2 * s2 + y2 * c2; x2 = t2
                now.re[delay + m] += window[delay + m] * (y2 - y1) / (PI * m)
            }
        }
        for (m in 1..delay) now.re[delay - m] = now.re[delay + m]   // symmetric
        Fft.fft(now.re, now.im)
        return keep.sumOf { it.second - it.first }
    }

    fun reset() = hist.fill(0.0)
    /** Nothing passes until the next [set] */
    fun silence() { reset(); now.re.fill(0.0); now.im.fill(0.0); fade = false }

    fun process(x: FloatArray, n: Int, from: Int = 0) {
        var at = from; val end = from + n
        while (at < end) {
            val m = minOf(end - at, maxBlock)
            System.arraycopy(hist, m, hist, 0, fft - m)
            for (i in 0 until m) hist[fft - m + i] = x[at + i].toDouble()
            // the band moved: one block of crossfade, a hard switch would click
            if (fade) { convolve(old); for (i in 0 until m) prev[i] = out(fft - m + i) }
            convolve(now)
            for (i in 0 until m) { var y = out(fft - m + i); if (fade) y = prev[i] + (y - prev[i]) * (i + 1) / m; x[at + i] = y.toFloat() }
            fade = false; at += m
        }
    }

    private fun out(i: Int) = if (i and 1 == 0) re[i shr 1] else -im[i shr 1]

    /** [hist] filtered with [h] → [out]; only the last [maxBlock] samples are valid (overlap-save) */
    private fun convolve(h: Spec) {
        // real input: even samples as real, odd ones as imaginary part of an FFT of half the length
        val n = fft / 2
        for (i in 0 until n) { re[i] = hist[2 * i]; im[i] = hist[2 * i + 1] }
        Fft.fft(re, im)
        for (k in 0..n / 2) {
            val j = (n - k) and (n - 1); val c = wr[k]; val s = wi[k]
            // spectra of the even (e) and odd (o) samples → bins k and n − k of the whole signal
            var er = (re[k] + re[j]) / 2; var ei = (im[k] - im[j]) / 2; var or = (im[k] + im[j]) / 2; var oi = (re[j] - re[k]) / 2
            var tr = c * or - s * oi; var ti = c * oi + s * or
            val ar = er + tr; val ai = ei + ti; val br = er - tr; val bi = ti - ei
            val yr = ar * h.re[k] - ai * h.im[k]; val yi = ar * h.im[k] + ai * h.re[k]
            val zr = br * h.re[n - k] - bi * h.im[n - k]; val zi = br * h.im[n - k] + bi * h.re[n - k]
            // and back; inverse FFT = forward FFT of the conjugate
            er = (yr + zr) / 2; ei = (yi - zi) / 2; tr = (yr - zr) / 2; ti = (yi + zi) / 2
            or = c * tr + s * ti; oi = c * ti - s * tr
            re[k] = (er - oi) / n; im[k] = -(ei + or) / n; re[j] = (er + oi) / n; im[j] = (ei - or) / n
        }
        Fft.fft(re, im)
    }

    companion object {
        /** Slope width of the fine version at 48 kHz */
        const val FINE_HZ = 45.0
        /** The pieces to keep, with the slopes inside them: everything else is at least [half] a slope away, where nothing is left */
        fun keep(low: Float, high: Float, notches: List<Pair<Float, Float>>, half: Double, top: Double): List<Pair<Double, Double>> = buildList {
            var from = if (low > 0f) low + half else 0.0; val end = if (high < top) high - half else top
            for ((a, b) in notches.sortedBy { it.first }) {
                if (minOf(a - half, end) > from) add(from to minOf(a - half, end))
                from = maxOf(from, b + half)
            }
            if (end > from) add(from to end)
        }
        private const val BETA = 0.1102 * (100 - 8.7)
        private fun i0(x: Double): Double { var s = 1.0; var t = 1.0; var k = 1; while (t > s * 1e-15) { t *= (x / 2 / k) * (x / 2 / k); s += t; k++ }; return s }
    }
}
