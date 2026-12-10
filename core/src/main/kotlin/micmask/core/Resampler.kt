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
    private val beta = kaiserBeta(8.0)
    private val kernelHalf: Double = if (up) taps.toDouble() else (taps / ratio)

    /** The tap count and step of each output sample both vary with the ratio; a floating-point phase version is done directly here. */
    fun resample(x: FloatArray): FloatArray {
        val outLen = (x.size.toLong() * dstRate / srcRate).toInt()
        val out = FloatArray(max(outLen, 1))
        val invRatio = 1.0 / ratio

        for (i in 0 until outLen) {
            // source signal position corresponding to output point i
            val center = i * invRatio
            val i0 = kotlin.math.ceil(center - kernelHalf).toInt()
            val i1 = kotlin.math.floor(center + kernelHalf).toInt()
            var acc = 0.0
            var wsum = 0.0
            var j = i0
            while (j <= i1) {
                val t = (center - j) / kernelHalf   // -1..1
                val w = cutoff * sinc(cutoff * (center - j)) * kaiserWindow(t)
                val s = if (j < 0 || j >= x.size) 0.0 else x[j].toDouble()
                acc += s * w
                wsum += w
                j++
            }
            out[i] = (if (wsum != 0.0) acc / wsum else acc).toFloat()
        }
        return out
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
        private fun kaiserBeta(atten: Double): Double {
            // empirical formula: 8 dB margin, atten ≈ 80 dB -> beta ≈ 8
            return if (atten > 50) 0.1102 * (atten - 8.7) else 0.0
        }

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
