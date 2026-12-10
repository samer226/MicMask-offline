package com.taocrypt.micmask.inject

import kotlin.math.floor

/**
 * round7 N6: continuous rate tracking (adaptive resampling) for the Link receive injection.
 *
 * Seen in a QQ call log (Xiaomi 25102RKBEC, receive only): the PC sends packets in real time, but the phone injection channel actually consumes about 6.5% slower than the wall clock,
 * the receive buffer grows 60–70 ms per second, kept in check only by "trim once per second" + silence fill after dropouts, and QQ's AGC twitches along (volume going up and down).
 * Here the deviation of the output buffer's valley over the last 1 s from the target drives a PI controller that continuously adjusts the read rate (±[MAX], default ±8%), with linear-interpolation resampling:
 * on a normal device the clock difference is < 0.1% and the rate stays almost exactly 1 (when the interpolation position is an integer the output equals the input sample by sample); when persistently slow the rate rises smoothly to 1.0x and no more hard trimming.
 * Used only on InjectorService's liveLoop thread (single thread).
 */
class RxRateTracker(private val src: ShortRing, private val sr: Int = 48000) {
    companion object {
        const val MAX = 0.08
        /** Proportional term: valley 100 ms above target → rate +3% */
        const val KP = 0.3
        /** Integral term: valley stays 100 ms above target, rate rises another +1.5% per second (absorbs a constant rate difference) */
        const val KI = 0.15
        /** The rate changes by at most 0.1% per frame (10 ms), to avoid pitch jitter */
        const val SLEW = 0.001
    }

    private val buf = FloatArray(4096)
    private val tmp = ShortArray(2048)
    private var have = 0
    private var pos = 0.0
    @Volatile var ratio = 1.0; private set
    private var target = 1.0
    private var integ = 0.0
    // Statistics (for logging, cleared once taken)
    private var sumR = 0.0; private var nR = 0; private var minR = 9.0; private var maxR = 0.0
    var consumedIn = 0L; private set
    var produced = 0L; private set

    /** Input samples not yet emitted (counted into the buffer level) */
    fun buffered(): Int = (have - floor(pos).toInt()).coerceAtLeast(0)

    /** Call on dropout / re-prebuffering / session change; [keepDrift] = keep the learned rate difference (integral term) */
    fun reset(keepDrift: Boolean) {
        have = 0; pos = 0.0
        if (!keepDrift) integ = 0.0
        target = (1.0 + integ).coerceIn(1 - MAX, 1 + MAX); ratio = target
    }

    /** Once per second: [valley] = output buffer valley over the last 1 s (samples), [want] = target level (samples) */
    fun update(valley: Int, want: Int) {
        val e = (valley - want).toDouble() / sr
        integ = (integ + e * KI).coerceIn(-MAX, MAX)
        target = (1.0 + integ + e * KP).coerceIn(1 - MAX, 1 + MAX)
    }

    /** Reads [n] output samples into [out], returns the actual count (< n = not enough input, dropout) */
    fun read(out: ShortArray, n: Int): Int {
        ratio += (target - ratio).coerceIn(-SLEW, SLEW)
        val r = ratio
        val need = floor(pos + (n - 1) * r).toInt() + 2
        if (have < need) {
            val drop = floor(pos).toInt().coerceAtMost(have)
            if (drop > 0) { System.arraycopy(buf, drop, buf, 0, have - drop); have -= drop; pos -= drop }
            val want = (need - have).coerceAtMost(minOf(tmp.size, buf.size - have))
            val k = src.read(tmp, 0, want)
            for (i in 0 until k) buf[have + i] = tmp[i].toFloat()
            have += k
        }
        var o = 0
        val p0 = pos
        while (o < n) {
            val i0 = floor(pos).toInt()
            if (i0 + 1 >= have) break
            val f = pos - i0
            out[o++] = (buf[i0] + (buf[i0 + 1] - buf[i0]) * f).toInt().coerceIn(-32768, 32767).toShort()
            pos += r
        }
        consumedIn += floor(pos).toLong() - floor(p0).toLong()
        produced += o
        sumR += r; nR++; if (r < minR) minR = r; if (r > maxR) maxR = r
        return o
    }

    /** Takes the statistics: average / min / max rate; returns null when there is no data */
    fun takeStats(): Triple<Double, Double, Double>? {
        if (nR == 0) return null
        val t = Triple(sumR / nR, minR, maxR)
        sumR = 0.0; nR = 0; minR = 9.0; maxR = 0.0
        return t
    }
}
