package micmask.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Offline timing changes for recordings (record-then-play mode). Live audio can't be sped up: you can't output
 * speech faster than it is spoken, and slowing it builds up delay without limit.
 *  - [stretch]: WSOLA — speaking rate without changing pitch.
 *  - [scalePauses]: lengthen / shorten silent gaps only.
 */
object TimeStretch {
    /** [rate] > 1 = faster / shorter, < 1 = slower / longer (clamped 0.25..4). Output length ≈ x.size / rate. */
    fun stretch(x: FloatArray, sr: Int, rate: Float): FloatArray {
        val r = if (rate.isNaN()) 1f else rate.coerceIn(0.25f, 4f)
        if (x.isEmpty() || kotlin.math.abs(r - 1f) < 0.005f) return x.copyOf()
        val n = (sr * 0.04).toInt().coerceAtLeast(64) and 1.inv()   // 40 ms frames, even
        val hs = n / 2                                               // synthesis hop (50 % overlap, Hann sums to 1)
        val ha = hs * r                                              // analysis hop
        val tol = (sr * 0.012).toInt()                               // ±12 ms search
        val outLen = (x.size / r).roundToInt().coerceAtLeast(1)
        val out = FloatArray(outLen + n)
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
        fun at(i: Int) = if (i in x.indices) x[i] else 0f
        var prev = 0          // input position of the previous chosen frame
        var m = 0
        while (m * hs < outLen) {
            val ideal = (m * ha).roundToInt()
            var best = ideal
            if (m > 0) {
                // pick the offset whose frame best continues the previous frame's natural continuation
                val nat = prev + hs
                var bestC = Double.NEGATIVE_INFINITY
                var d = -tol
                while (d <= tol) {
                    val p = ideal + d
                    var c = 0.0; var e = 1e-9
                    var j = 0
                    while (j < hs) { val a = at(p + j); c += a * at(nat + j); e += a * a; j += 2 }
                    val score = c / sqrt(e)
                    if (score > bestC) { bestC = score; best = p }
                    d += 2
                }
            }
            val o = m * hs
            for (j in 0 until n) out[o + j] += at(best + j) * win[j]
            prev = best
            m++
        }
        return out.copyOf(outLen)
    }

    /**
     * Scale silent gaps (frames quieter than [thresholdDb] lasting ≥ [minPauseMs]) by [factor] (0.25..3).
     * Speech is untouched; each gap is resized with [stretch] so its room tone stays natural.
     */
    fun scalePauses(x: FloatArray, sr: Int, factor: Float, minPauseMs: Float = 150f, thresholdDb: Float = -45f): FloatArray {
        val f = if (factor.isNaN()) 1f else factor.coerceIn(0.25f, 3f)
        if (x.isEmpty() || kotlin.math.abs(f - 1f) < 0.01f) return x.copyOf()
        val hop = sr / 100
        val frames = (x.size + hop - 1) / hop
        val quiet = BooleanArray(frames) { k ->
            var e = 0.0; val s = k * hop; val end = minOf(x.size, s + hop)
            for (i in s until end) e += x[i] * x[i]
            10 * log10(e / (end - s).coerceAtLeast(1) + 1e-12) < thresholdDb
        }
        val minFrames = (minPauseMs.coerceIn(20f, 2000f) / 10f).roundToInt().coerceAtLeast(2)
        val out = ArrayList<FloatArray>()
        var k = 0; var segStart = 0
        while (k < frames) {
            if (!quiet[k]) { k++; continue }
            var e = k; while (e < frames && quiet[e]) e++
            if (e - k >= minFrames) {
                val a = k * hop; val b = minOf(x.size, e * hop)
                out += x.copyOfRange(segStart, a)
                out += stretch(x.copyOfRange(a, b), sr, 1f / f)
                segStart = b
            }
            k = e
        }
        out += x.copyOfRange(segStart, x.size)
        val res = FloatArray(out.sumOf { it.size })
        var p = 0
        for (s in out) { System.arraycopy(s, 0, res, p, s.size); p += s.size }
        return res
    }
}
