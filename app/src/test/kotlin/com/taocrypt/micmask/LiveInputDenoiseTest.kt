package com.taocrypt.micmask

import micmask.core.GtcrnStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Alignment of the GTCRN path on the capture thread: with a fake "output as is" model and no dry mix, the denoised segment overlaid on the LiveDecimator window should match
 * the directly decimated window sample by sample (being off by 1 sample gives a difference of order 0.05 on a 140 Hz harmonic).
 */
class LiveInputDenoiseTest {
    private val identity = { object : GtcrnStream.Model {
        override fun step(mix: FloatArray, enh: FloatArray) { mix.copyInto(enh) }
        override fun reset() {}
        override fun close() {}
    } }

    private fun pcm(n: Int): ShortArray {
        val r = java.util.Random(4)
        return ShortArray(n) { i ->
            val t = i / 48000.0
            var v = 0.0
            for (h in 1..10) v += sin(2 * PI * 140.0 * h * t + h) / h
            (6000 * v + 300 * r.nextGaussian()).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    @Test fun overlayAlignsWithDecimatedWindow() {
        val logging = L.enabled
        L.enabled = false
        try {
            val x = pcm(48000 * 4)
            val dn = LiveInputDenoise(identity)
            val hist = micmask.core.CaptureWindow(LiveRvc.WIN48)
            val r = java.util.Random(9)
            var i = 0; var checks = 0; var nextCheck = 14_400 * 4
            var on = true
            while (i < x.size) {
                // same as pumpLoop: each block is submitted exactly on a block boundary (multiple of 14400), the 48 kHz phase of the window start is always a multiple of 3
                val n = minOf(1 + r.nextInt(900), x.size - i, nextCheck - i)
                hist.append(x, i, n)
                // turn off once midway and on again: after restarting, the front of the window is marked invalid, the original sound is kept
                if (i in 100_000..110_000) on = false else if (i > 110_000) on = true
                dn.append(x, i, n, on, 0f)
                i += n
                if (i >= nextCheck) nextCheck += 14_400 else continue
                if (on) {
                    val win = hist.snapshot()
                    val raw = LiveDecimator().process(win)
                    val snap = dn.snapshot()
                    assertNotNull(snap); snap!!
                    val from = snap.from; val to = snap.to
                    assertTrue("valid $from..$to", to - from > 1000)
                    // the original sound is kept at the end: at least 256 + 16 samples at 16 kHz (OLA + right half of the decimation kernel), at most one more hop
                    val tail = LiveInputDenoise.WIN16 - to
                    assertTrue("tail $tail", tail in 256 + 14..256 + 16 + 256 + 2)
                    val a16 = raw.copyOf()
                    dn.overlay(a16, snap)
                    // LiveDecimator zero-pads both ends of the window, skip 48 points; compare sample by sample outside the crossfade area
                    val lo = maxOf(from + LiveInputDenoise.XF16, 20); val hi = to - LiveInputDenoise.XF16
                    var md = 0f
                    for (k in lo until hi) md = maxOf(md, abs(a16[k] - raw[k]))
                    assertTrue("max diff $md @check $checks", md < 2e-4f)
                    for (k in to until a16.size) assertEquals(raw[k], a16[k], 0f)
                    checks++
                }
            }
            assertTrue(checks >= 8)
            // no more snapshots after turning off
            dn.append(x, 0, 480, false, 0f)
            assertNull(dn.snapshot())
            dn.close()
        } finally { L.enabled = logging }
    }

    /** per-block time of the existing "Lightweight" algorithm (TorchGate) on the feature thread: 0.3 s of new samples + 2048 context, same as LiveRvc.denoiseWindow */
    @Test fun timingLightPerBlock() {
        val tg = TorchGate(48000)
        val x = FloatArray(14_400 + 2048) { i -> (0.3 * sin(2 * PI * 220.0 * i / 48000)).toFloat() + ((i * 7919) % 101 - 50) / 5000f }
        val out = FloatArray(x.size)
        repeat(20) { tg.process(x, 2048, out) }
        val ts = LongArray(50) { val t = System.nanoTime(); tg.process(x, 2048, out); System.nanoTime() - t }
        ts.sort()
        println("TORCHGATE_TIMING msPerBlock(p50)=${"%.2f".format(ts[25] / 1e6)} (JVM, 0.3 s block)")
    }

    @Test fun restartMarksEarlierPartInvalid() {
        val x = pcm(48000 * 2)
        val dn = LiveInputDenoise(identity)
        dn.append(x, 0, 60_000, false, 0f)
        dn.append(x, 60_000, x.size - 60_000, true, 0.25f)
        val snap = dn.snapshot()!!
        // window start = total - WIN48; denoising starts from 60000 (a multiple of 3)
        val base = (x.size - LiveRvc.WIN48 + 1) / 3
        assertEquals(60_000 / 3 - base, snap.from)
        dn.recycle(snap)
    }
}
