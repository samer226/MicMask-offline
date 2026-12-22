package micmask.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Streaming resampling by the whole factor 3 (48 kHz ↔ 16 kHz, for MeanVC2 in real time). Hann-windowed sinc low-pass, cutoff 7.2 kHz (0.9 × Nyquist of 16 kHz),
 * [TAPS] taps (at 48 kHz), group delay (TAPS-1)/2 samples at 48 kHz ≈ 0.7 ms. Keeps its history between calls, input of any length.
 */
class Resample3 {
    companion object {
        const val TAPS = 72
        private val H: FloatArray = FloatArray(TAPS).also { h ->
            val fc = 7200.0 / 48000.0           // normalized cutoff (relative to the sample rate)
            val m = (TAPS - 1) / 2.0
            var sum = 0.0
            for (i in 0 until TAPS) {
                val x = i - m
                val sinc = if (x == 0.0) 2 * fc else sin(2 * PI * fc * x) / (PI * x)
                val w = 0.5 - 0.5 * cos(2 * PI * i / (TAPS - 1))
                h[i] = (sinc * w).toFloat(); sum += h[i]
            }
            for (i in 0 until TAPS) h[i] = (h[i] / sum).toFloat()    // gain 1 at DC
        }
    }

    /** Decimator 48 kHz → 16 kHz */
    class Down {
        private val hist = FloatArray(TAPS - 1)
        private var phase = 0     // input offset (0..2) of the next output
        fun process(x: FloatArray): FloatArray {
            val buf = FloatArray(hist.size + x.size)
            System.arraycopy(hist, 0, buf, 0, hist.size); System.arraycopy(x, 0, buf, hist.size, x.size)
            val n = (x.size - phase + 2) / 3
            val out = FloatArray(maxOf(0, n))
            var o = 0
            var i = phase
            while (i < x.size) {
                // the output is aligned to sample i of the new input: convolution window buf[i .. i+TAPS-1]
                var acc = 0f
                for (k in 0 until TAPS) acc += H[k] * buf[i + k]
                out[o++] = acc
                i += 3
            }
            phase = i - x.size
            System.arraycopy(buf, buf.size - hist.size, hist, 0, hist.size)
            return if (o == out.size) out else out.copyOf(o)
        }
        fun reset() { hist.fill(0f); phase = 0 }
    }

    /** Interpolator 16 kHz → 48 kHz (zeros inserted ×3, then low-pass, gain ×3) */
    class Up {
        private val hist = FloatArray(TAPS / 3)          // history at 16 kHz (TAPS/3 taps per phase)
        fun process(x: FloatArray): FloatArray {
            val p = TAPS / 3
            val buf = FloatArray(hist.size + x.size)
            System.arraycopy(hist, 0, buf, 0, hist.size); System.arraycopy(x, 0, buf, hist.size, x.size)
            val out = FloatArray(x.size * 3)
            for (j in x.indices) for (ph in 0 until 3) {
                // y[3j+ph] = 3 · Σ_k H[3k + (2-ph)] · x[j-p+1+k] (polyphase form of the zero-filled sequence convolved with H)
                var acc = 0f
                for (k in 0 until p) acc += H[3 * k + (2 - ph)] * buf[j + 1 + k]
                out[3 * j + ph] = 3f * acc
            }
            System.arraycopy(buf, buf.size - hist.size, hist, 0, hist.size)
            return out
        }
        fun reset() { hist.fill(0f) }
    }
}
