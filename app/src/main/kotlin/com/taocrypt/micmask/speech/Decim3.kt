package com.taocrypt.micmask.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Streaming 48 kHz → 16 kHz for the speech recogniser: 63-tap Hamming windowed-sinc low-pass (cut-off 7.2 kHz), keep every third sample */
class Decim3 {
    private companion object {
        const val TAPS = 63
        val H: FloatArray = run {
            val m = (TAPS - 1) / 2.0; val fc = 7200.0 / 48000
            val k = DoubleArray(TAPS) { i ->
                val t = i - m
                (if (t == 0.0) 2 * fc else sin(2 * PI * fc * t) / (PI * t)) * (0.54 - 0.46 * cos(2 * PI * i / (TAPS - 1)))
            }
            val s = k.sum(); FloatArray(TAPS) { (k[it] / s).toFloat() }
        }
    }
    private val ring = FloatArray(TAPS)
    private var pos = 0; private var phase = 0

    /** Takes [n] PCM16 samples of [x]; writes the 16 kHz output into [out] from 0 and returns how many (n / 3 give or take one) */
    fun process(x: ShortArray, n: Int, out: FloatArray): Int {
        var k = 0
        for (i in 0 until n) {
            ring[pos] = x[i] / 32768f; pos = if (pos + 1 == TAPS) 0 else pos + 1
            if (++phase == 3) {
                phase = 0
                var acc = 0f; var j = pos   // pos = oldest sample; the filter is symmetric
                for (t in 0 until TAPS) { acc += H[t] * ring[j]; j = if (j + 1 == TAPS) 0 else j + 1 }
                out[k++] = acc
            }
        }
        return k
    }
}
