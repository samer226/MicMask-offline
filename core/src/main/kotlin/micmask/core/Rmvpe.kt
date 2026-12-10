package micmask.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * RMVPE post-processing, aligned line by line with RMVPE.decode / to_local_average_cents in infer/lib/rmvpe.py,
 * and the f0 -> (pitch, pitchf) transform in infer/modules/vc/pipeline.py.
 */
object Rmvpe {

    private const val N_CLASS = 360
    private const val CENTS_BASE = 1997.3794084376191
    private const val PAD = 4

    private val cents = DoubleArray(N_CLASS) { 20.0 * it + CENTS_BASE }

    /**
     * @param hidden (T, 360) salience output by the model
     * @return f0 (T,) in Hz, 0 for unvoiced frames
     */
    fun decode(hidden: Array<FloatArray>, thred: Double = 0.03): FloatArray =
        FloatArray(hidden.size) { decodeFrame(hidden[it], 0, thred) }

    /** ORT already supplies contiguous salience rows, including trailing padded frames. */
    fun decode(flat: FloatArray, frames: Int, stride: Int, thred: Double = 0.03): FloatArray {
        require(frames >= 0 && stride >= N_CLASS && frames.toLong() * stride <= flat.size)
        return FloatArray(frames) { decodeFrame(flat, it * stride, thred) }
    }

    private fun decodeFrame(row: FloatArray, offset: Int, thred: Double): Float {
        var best = 0
        var peak = row[offset]
        for (i in 1 until N_CLASS) {
            val v = row[offset + i]
            if (v > peak) { peak = v; best = i }
        }
        if (peak <= thred) return 0f
        var weighted = 0.0
        var weight = 0.0
        for (i in maxOf(0, best - PAD)..minOf(N_CLASS - 1, best + PAD)) {
            val v = row[offset + i].toDouble()
            weighted += v * cents[i]
            weight += v
        }
        if (weight == 0.0) return 0f
        val hz = 10.0 * 2.0.pow((weighted / weight) / 1200.0)
        return if (hz == 10.0) 0f else hz.toFloat()
    }

    /**
     * f0(Hz) -> pitch (integer mel level) / pitchf (float f0).
     * Aligned with infer/modules/vc/pipeline.py:
     *   lo, hi = 1127*ln(1+50/700), 1127*ln(1+1100/700)
     *   m = 1127*ln(1+f0/700); m[m>0] = (m[m>0]-lo)*254/(hi-lo)+1
     *   m[m<=1] = 1; m[m>255] = 255; pitch = rint(m)   // rint rounds half to even
     *
     * @param pitchShift semitones (f0_up_key), applied before conversion
     */
    fun f0ToPitch(f0: FloatArray, pitchShift: Float = 0f): Pair<LongArray, FloatArray> {
        // Bit-for-bit alignment with numpy's float32 computation (RVC / voice-changer f0 is a float32 array):
        // f*2^(k/12), 1+f/700, log, 1127*… are all float32; for the subtract-lo step numpy promotes to float64 and stores back to float32.
        // On a jfk 10-million-frame random test it differs from numpy 2.5 by 1 frame (the original double version about 7.5e-6)
        val n = f0.size
        val pitch = LongArray(n)
        val pitchf = FloatArray(n)
        val lo = 1127.0 * ln(1.0 + 50.0 / 700.0)
        val hi = 1127.0 * ln(1.0 + 1100.0 / 700.0)
        val scale = 2.0.pow(pitchShift / 12.0).toFloat()

        for (i in 0 until n) {
            val f = f0[i] * scale
            pitchf[i] = f
            val a = 1f + f / 700f
            var m = 1127f * ln(a.toDouble()).toFloat()
            if (m > 0f) m = ((m.toDouble() - lo) * 254.0 / (hi - lo) + 1.0).toFloat()
            if (m <= 1f) m = 1f
            if (m > 255f) m = 255f
            pitch[i] = Math.rint(m.toDouble()).toLong()
        }
        return pitch to pitchf
    }

    /**
     * RMVPE input: pad the frame count to a multiple of 32, with mirror padding (aligned with F.pad(mode="reflect") of voice-changer / Applio).
     * Padding with 0 was used before: in log-mel 0 is like a very loud flat spectrum, and at the tail of the real-time window (exactly the frames in use) voiced/unvoiced misjudgment was about 20%, about 10% after mirroring (measured on jfk).
     * Returns the array flattened as [mel][frame] and the padded frame count.
     */
    fun padMel(mel: Array<FloatArray>): Pair<FloatArray, Int> {
        val nMels = mel.size
        val frames = mel[0].size
        val total = 32 * ((frames - 1) / 32 + 1)
        val flat = FloatArray(nMels * total)
        for (m in 0 until nMels) {
            val row = mel[m]; val o = m * total
            System.arraycopy(row, 0, flat, o, frames)
            for (j in frames until total) {
                var k = 2 * (frames - 1) - j
                if (k < 0) k = 0                           // with too few frames (< the padding amount) degrade to edge replication
                flat[o + j] = row[k]
            }
        }
        return flat to total
    }

    /** Nearest-neighbour upsampling ×2 (equivalent to F.interpolate(scale_factor=2), default mode='nearest') */
    fun nearestUp2(x: Array<FloatArray>): Array<FloatArray> {
        val t = x.size
        if (t == 0) return x
        val d = x[0].size
        val out = Array(t * 2) { FloatArray(d) }
        for (i in 0 until t) {
            System.arraycopy(x[i], 0, out[2 * i], 0, d)
            System.arraycopy(x[i], 0, out[2 * i + 1], 0, d)
        }
        return out
    }

    @Suppress("unused")
    private fun unusedAbs(v: Double) = abs(v).let { exp(it) - 1.0 }
}
