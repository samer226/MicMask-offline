package micmask.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Band-limited (Kaiser-window sinc) resampler.
 *
 * The PC-side baseline uses ffmpeg swr (also in the windowed-sinc family); this is an implementation of equivalent quality,
 * ensuring HuBERT/pitch features do not degrade after 44.1k→16k downsampling.
 */
class Resampler(val srcRate: Int, val dstRate: Int, tapsPerZero: Int = 16) {

    private val taps = tapsPerZero
    private val ratio = dstRate.toDouble() / srcRate
    private val up = dstRate >= srcRate

    // anti-aliasing cutoff (relative to the source Nyquist)
    private val cutoff = if (up) 1.0 else ratio
    /** Kaiser window, about 80 dB stop band */
    private val beta = 8.0
    private val kernelHalf: Double = if (up) taps.toDouble() else (taps / ratio)

    /** Output position i sits at i·dn/up input samples, so only [up] different kernels exist; each is computed once, on first use */
    private val g = java.math.BigInteger.valueOf(srcRate.toLong()).gcd(java.math.BigInteger.valueOf(dstRate.toLong())).toInt()
    private val dn = srcRate / g
    private val phases = dstRate / g
    private val kernels = arrayOfNulls<DoubleArray>(phases)
    /** Weights of inputs ceil(frac − half) … floor(frac + half) relative to the integer position, summing to 1 */
    private fun kernel(phase: Int): DoubleArray = kernels[phase] ?: run {
        val frac = phase.toDouble() / phases
        val j0 = first(phase); val j1 = kotlin.math.floor(frac + kernelHalf).toInt()
        val w = DoubleArray(j1 - j0 + 1) { val d = frac - (j0 + it); cutoff * sinc(cutoff * d) * kaiserWindow(d / kernelHalf) }
        val sum = w.sum()
        if (sum != 0.0) for (i in w.indices) w[i] /= sum
        w.also { kernels[phase] = it }
    }
    private fun first(phase: Int) = kotlin.math.ceil(phase.toDouble() / phases - kernelHalf).toInt()

    fun resample(x: FloatArray): FloatArray {
        val outLen = (x.size.toLong() * dstRate / srcRate).toInt()
        val out = FloatArray(max(outLen, 1))
        for (i in 0 until outLen) out[i] = at(x, x.size, i)
        return out
    }

    /** Output sample [i] of the first [n] samples of [x] (for long files: no second buffer needed) */
    fun at(x: FloatArray, n: Int, i: Int): Float {
        val t = i.toLong() * dn
        val phase = (t % phases).toInt(); val w = kernel(phase); val at = (t / phases).toInt() + first(phase)
        var acc = 0.0
        for (k in max(0, -at) until min(w.size, n - at)) acc += x[at + k] * w[k]
        return acc.toFloat()
    }

    private fun sinc(v: Double): Double {
        if (abs(v) < 1e-9) return 1.0
        val p = PI * v
        return sin(p) / p
    }

    private fun kaiserWindow(t: Double): Double {
        val x = 1.0 - t * t
        if (x <= 0.0) return 0.0
        return besselI0(beta * sqrt(x)) / besselI0(beta)
    }

    companion object {
        private fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (k < 64) {
                term *= (x / (2.0 * k)) * (x / (2.0 * k))
                sum += term
                if (term < 1e-16 * sum) break
                k++
            }
            return sum
        }

        /** Convenience function: any source sample rate -> target sample rate */
        fun convert(x: FloatArray, srcRate: Int, dstRate: Int): FloatArray =
            if (srcRate == dstRate) x else Resampler(srcRate, dstRate).resample(x)
    }
}

/**
 * Linear interpolation to a given length. Corresponds to torch's F.interpolate(mode="linear"),
 * used here to align f0 from the 100Hz grid to the feature frame grid (in this pipeline f0 and the feature frame rate agree,
 * mainly used as a fallback alignment).
 */
object LinearInterp {
    fun toLength(x: FloatArray, n: Int): FloatArray {
        if (x.isEmpty() || n <= 0) return FloatArray(0)
        if (x.size == n) return x.copyOf()
        val out = FloatArray(n)
        val scale = (x.size - 1).toDouble() / max(1, n - 1).toDouble()
        for (i in 0 until n) {
            val p = i * scale
            val i0 = p.toInt()
            val i1 = min(i0 + 1, x.size - 1)
            val f = p - i0
            out[i] = (x[i0] * (1 - f) + x[i1] * f).toFloat()
        }
        return out
    }

    @Suppress("unused")
    private fun unusedRound(v: Double): Long = v.roundToLong()
}
