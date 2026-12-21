package micmask.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * Follows the speaker's first four formants from frame to frame, so that the F1–F4 controls act on the resonances that
 * are really there (F2 alone moves between about 800 and 2500 Hz from vowel to vowel).
 *
 * Linear prediction on the part of the spectrum that holds F1–F4 (autocorrelation from the power spectrum, Levinson),
 * peaks of the LPC spectrum, then the cheapest ascending assignment of peaks to formants: near the expected position
 * and near the previous frame, and standing out from its surroundings. Frames without clear voicing keep the last positions and drift back to the expected ones.
 */
class FormantTracker(private val binHz: Double) {
    /** Current positions in Hz, ascending */
    val hz = DoubleArray(4)
    private val ref = DoubleArray(4)
    private var m = 0
    private var cosT = DoubleArray(0); private var sinT = DoubleArray(0)
    private var pow = DoubleArray(0); private var spec = DoubleArray(0)
    private val r = DoubleArray(ORDER + 1); private val a = DoubleArray(ORDER + 1); private val b = DoubleArray(ORDER + 1)
    /** Frames in a row each formant found no peak: its old position counts that much less (after an "ee", the F2 of an "oh" lies too far from it to be taken otherwise) */
    private val miss = IntArray(4)
    private val pk = DoubleArray(ORDER); private val weak = DoubleArray(ORDER); private val cost = Array(5) { DoubleArray(ORDER + 1) }; private val took = Array(5) { BooleanArray(ORDER + 1) }

    /** Expected positions; starts over from them when they change */
    fun setExpected(h: FloatArray) {
        if (m != 0 && (0..3).all { ref[it] == h[it].toDouble() }) return
        for (i in 0..3) { ref[i] = h[i].toDouble(); hz[i] = ref[i] }
        m = ceil(ref[3] * TOP / binHz).toInt()
        cosT = DoubleArray(2 * m) { cos(PI * it / m) }; sinT = DoubleArray(2 * m) { sin(PI * it / m) }
        pow = DoubleArray(m); spec = DoubleArray(m)
    }

    fun reset() { for (i in 0..3) hz[i] = ref[i]; miss.fill(0) }

    /** One frame's spectrum (at least up to TOP × the expected F4); [minPow] = power sum below which the frame counts as silence */
    fun update(re: DoubleArray, im: DoubleArray, minPow: Double) {
        var lo = 0.0; var all = 0.0
        val n = minOf(m, re.size); val split = (ref[0] * 2.4 / binHz).toInt()
        for (k in 0 until n) { val p = re[k] * re[k] + im[k] * im[k]; all += p; if (k < split) lo += p; pow[k] = p * (1.81 - 1.8 * cosT[k]) }   // pre-emphasis 0.9
        if (all < minPow || lo < 0.5 * all || !lpc(n)) { for (i in 0..3) hz[i] += (ref[i] - hz[i]) * 0.02; return }
        for (k in 0 until n) {
            var x = 0.0; var y = 0.0; var q = 0
            for (j in 0..ORDER) { x += a[j] * cosT[q]; y += a[j] * sinT[q]; q += k; if (q >= 2 * m) q -= 2 * m }
            spec[k] = -ln(x * x + y * y + 1e-12)
        }
        // peaks and how far each one stands out from the valleys beside it
        var c = 0; var valley = spec[0]; var top = 0.0
        for (k in 1 until n - 1) {
            if (spec[k] > spec[k - 1] && spec[k] >= spec[k + 1] && c < pk.size) {
                if (c > 0) weak[c - 1] = maxOf(weak[c - 1], WEAK * exp(valley - top))
                val d = spec[k - 1] - 2 * spec[k] + spec[k + 1]
                pk[c] = (k + if (d < 0) 0.5 * (spec[k - 1] - spec[k + 1]) / d else 0.0) * binHz
                top = spec[k]; weak[c++] = WEAK * exp(valley - top); valley = top
            }
            valley = minOf(valley, spec[k])
        }
        assign(c)
    }

    /** Power spectrum → LPC coefficients [a]; false when the frame is degenerate */
    private fun lpc(n: Int): Boolean {
        for (l in 0..ORDER) { var s = 0.0; var q = 0; for (k in 0 until n) { s += pow[k] * cosT[q]; q += l; if (q >= 2 * m) q -= 2 * m }; r[l] = s }
        var e = r[0] * 1.0001
        a.fill(0.0); a[0] = 1.0
        for (i in 1..ORDER) {
            if (!(e > 0.0)) return false
            var s = r[i]; for (j in 1 until i) s += a[j] * r[i - j]
            val k = -s / e
            System.arraycopy(a, 0, b, 0, i)
            for (j in 1 until i) a[j] = b[j] + k * b[i - j]
            a[i] = k; e *= 1 - k * k
        }
        return true
    }

    /** Dynamic programming over (formant, peak): each formant takes one peak or none, in ascending order */
    private fun assign(n: Int) {
        for (j in 0..n) cost[0][j] = 0.0
        for (i in 1..4) for (j in 0..n) {
            var best = cost[i - 1][j] + MISS; var t = false
            if (j > 0) {
                if (cost[i][j - 1] < best) { best = cost[i][j - 1]; t = false }
                val f = pk[j - 1]; val q = f / ref[i - 1]
                if (q > LOW[i - 1] && q < HIGH[i - 1]) {
                    val v = cost[i - 1][j - 1] + abs(ln(q)) + abs(ln(f / hz[i - 1])) / (1 + miss[i - 1]) + weak[j - 1]
                    if (v < best) { best = v; t = true }
                }
            }
            cost[i][j] = best; took[i][j] = t
        }
        var i = 4; var j = n
        while (i > 0) when {
            took[i][j] -> { hz[i - 1] *= exp(FOLLOW * ln(pk[j - 1] / hz[i - 1])); miss[i - 1] = 0; i--; j-- }
            j > 0 && cost[i][j] == cost[i][j - 1] -> j--
            else -> { miss[i - 1]++; i-- }
        }
        // formants without a peak of their own stay put; keep the order strict
        for (k in 1..3) if (hz[k] < hz[k - 1] * 1.1) hz[k] = hz[k - 1] * 1.1
    }

    private companion object {
        const val ORDER = 12
        /** Analysed band: up to this multiple of the expected F4 */
        const val TOP = 1.45
        /** Cost of leaving a formant without a peak (sum of two log distances); high enough that "ee" and "oo" (F1 near 280 Hz) still count */
        const val MISS = 1.6
        /** Cost of a peak that hardly stands out; falls to 0 with its height above the valleys (ln power) */
        const val WEAK = 1.5
        /** Share of the way to the new position per 10 ms frame */
        const val FOLLOW = 0.6
        /** Allowed range of each formant relative to its expected position */
        val LOW = doubleArrayOf(0.4, 0.48, 0.65, 0.75); val HIGH = doubleArrayOf(2.1, 1.85, 1.45, 1.4)
    }
}
