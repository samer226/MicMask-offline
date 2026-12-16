package com.taocrypt.micmask.inject

import micmask.core.Fft
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Band limit that removes instead of attenuates: a linear-phase FIR (Kaiser window, −100 dB) run as overlap-save FFT convolution.
 * The whole slope lies inside the band, so at the two edges and everywhere beyond them only the rounding error of 16-bit audio is left.
 * Delays the sound by [DELAY] samples (37.5 ms at 48 kHz); a slope this steep is not possible with less.
 */
internal class BrickWall(private val sr: Int) {
    private class Spec { val re = DoubleArray(FFT); val im = DoubleArray(FFT) }
    private var now = Spec(); private var old = Spec(); private var fade = false
    private val hist = DoubleArray(FFT); private val re = DoubleArray(FFT); private val im = DoubleArray(FFT)
    private val prev = DoubleArray(MAX_BLOCK)

    /** Keep only [low]..[high] Hz (0 = no lower edge, sr / 2 = no upper edge). [fresh] = was off before: forget the old sound */
    fun set(low: Float, high: Float, fresh: Boolean) {
        if (fresh) hist.fill(0.0) else { val s = old; old = now; now = s }
        fade = !fresh
        val half = SLOPE_HZ * sr / 48000 / 2
        val f1 = if (low > 0f) (low + half) / sr else 0.0; val f2 = if (high < sr / 2f) (high - half) / sr else 0.5
        now.re.fill(0.0); now.im.fill(0.0)
        for (i in 0 until TAPS) {
            val m = i - DELAY
            now.re[i] = WINDOW[i] * if (m == 0) 2 * (f2 - f1) else (sin(2 * PI * f2 * m) - sin(2 * PI * f1 * m)) / (PI * m)
        }
        Fft.fft(now.re, now.im)
    }

    fun reset() = hist.fill(0.0)

    fun process(x: FloatArray, n: Int) {
        var at = 0
        while (at < n) {
            val m = minOf(n - at, MAX_BLOCK)
            System.arraycopy(hist, m, hist, 0, FFT - m)
            for (i in 0 until m) hist[FFT - m + i] = x[at + i].toDouble()
            // the band moved: one block of crossfade, a hard switch would click
            if (fade) { convolve(old); System.arraycopy(re, FFT - m, prev, 0, m) }
            convolve(now)
            for (i in 0 until m) { var y = re[FFT - m + i]; if (fade) y = prev[i] + (y - prev[i]) * (i + 1) / m; x[at + i] = y.toFloat() }
            fade = false; at += m
        }
    }

    /** [hist] filtered with [h] → [re]; only the last [MAX_BLOCK] samples are valid (overlap-save) */
    private fun convolve(h: Spec) {
        System.arraycopy(hist, 0, re, 0, FFT); im.fill(0.0)
        Fft.fft(re, im)
        // inverse FFT = forward FFT of the conjugate (the result is real)
        for (k in 0 until FFT) { val r = re[k] * h.re[k] - im[k] * h.im[k]; im[k] = -(re[k] * h.im[k] + im[k] * h.re[k]) / FFT; re[k] = r / FFT }
        Fft.fft(re, im)
    }

    companion object {
        private const val FFT = 4096
        private const val TAPS = 3601
        const val DELAY = TAPS / 2
        private const val MAX_BLOCK = FFT - TAPS + 1
        /** Width of each slope at 48 kHz for [TAPS] and −100 dB (Kaiser: 85 Hz), plus a little margin */
        private const val SLOPE_HZ = 90.0
        private const val BETA = 0.1102 * (100 - 8.7)
        private fun i0(x: Double): Double { var s = 1.0; var t = 1.0; var k = 1; while (t > s * 1e-15) { t *= (x / 2 / k) * (x / 2 / k); s += t; k++ }; return s }
        private val WINDOW = DoubleArray(TAPS) { val r = (it - DELAY) / DELAY.toDouble(); i0(BETA * sqrt(1 - r * r)) / i0(BETA) }
    }
}
