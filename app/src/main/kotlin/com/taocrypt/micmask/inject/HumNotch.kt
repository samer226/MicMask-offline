package com.taocrypt.micmask.inject

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Mains hum remover: narrow notches at 50 and 60 Hz and their 2nd–4th harmonics (8 biquads, Q 10: 5–24 Hz wide, so the grid’s ±0.2 Hz drift, ×n at the n-th harmonic, stays 20 dB down).
 * The hum's tiny frequency drift follows the power grid, and grid operators log it; matching a recording's hum against those
 * logs (ENF analysis) can tell when, and roughly where, it was made. The notches are wide enough for the grid's usual
 * ±0.2 Hz drift and narrow enough that a voice keeps its sound. Higher harmonics are left alone: they hold more voice than hum.
 */
class HumNotch(sr: Int) {
    private val n = HZ.size
    private val b1 = FloatArray(n); private val a0i = FloatArray(n); private val a2 = FloatArray(n)
    private val z1 = FloatArray(n); private val z2 = FloatArray(n)
    init {
        for (i in 0 until n) {
            val w = 2 * PI * HZ[i] / sr; val alpha = sin(w) / (2 * Q)
            val c = (-2 * cos(w)).toFloat(); val a0 = (1 + alpha).toFloat()
            b1[i] = c / a0; a0i[i] = 1f / a0; a2[i] = ((1 - alpha) / (1 + alpha)).toFloat()
        }
    }

    fun reset() { z1.fill(0f); z2.fill(0f) }

    /** In place */
    fun process(x: FloatArray, len: Int) {
        for (k in 0 until len) {
            var s = x[k]
            // notch: b0 = b2 = 1/a0, b1 = a1 = −2cos(w)/a0 (transposed direct form II)
            for (i in 0 until n) { val y = a0i[i] * s + z1[i]; z1[i] = b1[i] * s - b1[i] * y + z2[i]; z2[i] = a0i[i] * s - a2[i] * y; s = y }
            x[k] = if (s.isNaN()) 0f else s
        }
    }

    companion object {
        val HZ = floatArrayOf(50f, 100f, 150f, 200f, 60f, 120f, 180f, 240f)
        const val Q = 10.0
    }
}
