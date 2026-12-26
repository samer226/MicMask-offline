package com.taocrypt.micmask

import micmask.core.GtcrnStream
import java.util.concurrent.ArrayBlockingQueue

/**
 * GTCRN path of the AI voice "Input noise reduction" (default since 2.1.4-alpha.15).
 *
 * On the capture thread (live-pump, not pinned to big cores, not on the RVC feature / synthesis threads): new 48 kHz samples → streaming 3:1 decimation with the same Kaiser kernel as [LiveDecimator]
 * → [GtcrnStream] denoises hop by hop (16 ms) and mixes back the original → stored in a ring buffer by absolute 16 kHz index.
 * When each block is submitted, a copy is taken by window position ([snapshot]); the feature thread lays it over the 16 kHz window decimated by LiveDecimator ([overlay]),
 * then it goes to HuBERT / RMVPE as usual. Silence gate, loudness following and formant still read the 48 kHz original.
 *
 * Latency: the not-yet-final part at the end of the window (overlap-add 256 + 0–255 to fill a hop + the right half of the decimation kernel, 16 samples at 16 kHz, about 17–33 ms)
 * is not waited for; the original is kept there, with a linear cross-fade of [XF16] samples at the junction, so the RVC chain waits no longer and the algorithm's extra latency = 0.
 *
 * Threads: [append] / [snapshot] / [reset] are called only on the capture thread; [overlay] is called on the feature thread and returns the snapshot to the pool when done (no memory allocation).
 */
internal class LiveInputDenoise(private val newModel: () -> GtcrnStream.Model) : AutoCloseable {
    companion object {
        const val WIN16 = LiveRvc.WIN48 / 3
        /** Cross-fade length at the junction of the denoised and original parts (16 kHz samples, 2 ms) */
        const val XF16 = 32
        private const val RING = 1 shl 15            // > WIN16 + one block, enough for snapshots
        private const val R48 = 256                  // small 48 kHz ring (the decimation kernel has 97 taps)
        private const val HALF = 48
        /** Minimum length of original kept at the end of the window (ms, 256 + 16 samples at 16 kHz); actually 0–16 ms more to fill a hop */
        const val RAW_TAIL_MIN_MS = (GtcrnStream.OLA_DELAY + HALF / 3) * 1000 / GtcrnStream.SR
    }

    class Snap { val buf = FloatArray(WIN16); var from = 0; var to = 0 }

    private val kernel = LiveDecimator.kernel()
    private var stream: GtcrnStream? = null
    private val x48 = FloatArray(R48)
    private var n48 = 0L            // 48 kHz samples appended since reset (in sync with CaptureWindow)
    private var start48 = -1L       // start of this denoising segment (multiple of 3); -1 = not denoising
    private var next16 = 0L         // next 16 kHz index to decimate
    private var first16 = 0L        // first 16 kHz index of this denoising segment
    private var end16 = 0L          // end of the finalized denoised samples (exclusive)
    private val dec = FloatArray(256)
    private var decN = 0
    private val out = FloatArray(dec.size + GtcrnStream.HOP)
    private val ring = FloatArray(RING)
    private val pool = ArrayBlockingQueue<Snap>(8)

    /** GTCRN frames done in this segment / non-finite frames bypassed (for logs) */
    val frames get() = stream?.frames ?: 0L
    val badFrames get() = stream?.badFrames ?: 0L
    val active get() = start48 >= 0

    fun reset() { n48 = 0; start48 = -1; decN = 0 }

    /**
     * Called in step with history.append. [on] = whether GTCRN is enabled at this moment; on off → on it restarts from the next sample that is a multiple of 3 (caches cleared),
     * the part of the window before that is marked invalid in [snapshot] and keeps the original.
     */
    fun append(pcm: ShortArray, off: Int, n: Int, on: Boolean, dry: Float) {
        if (!on) {
            start48 = -1; decN = 0
            for (i in 0 until n) { x48[(n48 and (R48 - 1).toLong()).toInt()] = pcm[off + i] / 32768f; n48++ }
            return
        }
        val s = stream ?: newModel().let { GtcrnStream(it) }.also { stream = it }
        s.dry = dry
        for (i in 0 until n) {
            val a = n48
            if (start48 < 0) {
                start48 = (a + 2) / 3 * 3
                next16 = start48 / 3; first16 = next16; end16 = first16; decN = 0
                s.reset()
            }
            x48[(a and (R48 - 1).toLong()).toInt()] = pcm[off + i] / 32768f
            n48 = a + 1
            // output j is centered on the 3j-th 48 kHz sample, so wait until 3j + 48 has arrived
            while (3 * next16 + HALF < n48) {
                val c = 3 * next16
                var acc = 0f
                for (t in 0..2 * HALF) {
                    val p = c + t - HALF
                    if (p >= start48) acc += x48[(p and (R48 - 1).toLong()).toInt()] * kernel[t]
                }
                dec[decN++] = acc; next16++
                if (decN == dec.size) flush(s)
            }
        }
        if (decN > 0) flush(s)
    }

    private fun flush(s: GtcrnStream) {
        val m = s.process(dec, 0, decN, out, 0)
        decN = 0
        for (k in 0 until m) ring[((end16 + k) and (RING - 1).toLong()).toInt()] = out[k]
        end16 += m
    }

    /**
     * The denoised segment for the current window (the last WIN48 48 kHz samples); returns null when not denoising.
     * pumpLoop always submits on block boundaries (block lengths 14400 / 24000 and WIN48 are multiples of 3), so the window start matches this segment's 3:1 decimation phase, aligned sample by sample;
     * if the phase differs (only by 1/3–2/3 of a 16 kHz sample, ≤ 42 µs), the nearest sample is taken.
     */
    fun snapshot(): Snap? {
        if (start48 < 0) return null
        val snap = pool.poll() ?: Snap()
        val base = Math.floorDiv(n48 - LiveRvc.WIN48 + 1, 3L)   // the i-th 16 kHz sample of the window ≈ absolute index base + i
        val lo = maxOf(first16, end16 - RING + 1)
        snap.from = (lo - base).coerceIn(0L, WIN16.toLong()).toInt()
        snap.to = (end16 - base).coerceIn(snap.from.toLong(), WIN16.toLong()).toInt()
        for (i in snap.from until snap.to) snap.buf[i] = ring[((base + i) and (RING - 1).toLong()).toInt()]
        return snap
    }

    /** Feature thread: lay the denoised segment over the decimated 16 kHz window, cross-fade at the junction, then return the snapshot to the pool */
    fun overlay(a16: FloatArray, snap: Snap) {
        try {
            val from = snap.from; val to = minOf(snap.to, a16.size)
            if (to - from <= 2 * XF16) return
            val b = snap.buf
            for (i in from until to) {
                val w = when {
                    from > 0 && i < from + XF16 -> (i - from + 0.5f) / XF16
                    i >= to - XF16 -> (to - i - 0.5f) / XF16
                    else -> 1f
                }
                a16[i] = if (w >= 1f) b[i] else w * b[i] + (1f - w) * a16[i]
            }
        } finally { pool.offer(snap) }
    }

    /** Return an unused snapshot to the pool (block dropped / skipped by the gate) */
    fun recycle(snap: Snap?) { if (snap != null) pool.offer(snap) }

    override fun close() { runCatching { stream?.close() }; stream = null }
}
