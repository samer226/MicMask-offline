package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ShortRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** rt-overload (2026-12-03): input queue limit, NPU grey-zone fallback, ADPF target, summary label */
class RtOverloadTest {
    private val sr = 48_000
    private val block = 14_400   // 300 ms

    @Test fun inputCapDecision() {
        val limit = RvcInputCap.limitSamples(block)
        assertEquals(21_600, limit)                                         // 1.5 blocks = 450 ms
        assertEquals(0, RvcInputCap.drop(limit, block, sr, 5_000))           // exactly at the limit: no drop
        assertEquals(block, RvcInputCap.drop(limit + 1, block, sr, 5_000))   // slightly over: drop 1 block, 0.5 block left
        assertEquals(0, RvcInputCap.drop(block * 3, block, sr, 1_999))       // 2 s grace at the start
        assertEquals(2 * block, RvcInputCap.drop(block * 3 + block / 5, block, sr, 5_000))   // 3.2 blocks: drop 2 blocks, 1.2 blocks left
        assertEquals(0, RvcInputCap.drop(block * 10, 0, sr, 5_000))
        // 500 ms block: limit 750 ms
        assertEquals(24_000 * 3 / 2, RvcInputCap.limitSamples(24_000))
        // the remaining samples must always cover a 10 ms fade-out and fade-in on each side of the seam
        for (q in limit + 1..limit + 3 * block step 997) {
            val d = RvcInputCap.drop(q, block, sr, 5_000)
            assertTrue(d > 0 && d % block == 0 && q - d >= 2 * sr * RvcInputCap.FADE_MS / 1000 && q - d <= limit)
        }
    }

    @Test fun spliceOutKeepsHeadAndFades() {
        val ring = ShortRing(64)
        // write first and read a part, so the read pointer is not at 0, covering wrap-around
        ring.write(ShortArray(40) { 1 }, 0, 40); ring.read(ShortArray(40), 0, 40)
        val src = ShortArray(40) { (1000 + it).toShort() }
        ring.write(src, 0, 40)
        assertEquals(20, ring.spliceOut(keepHead = 4, drop = 20, fade = 4))
        assertEquals(20, ring.size()); assertEquals(20L, ring.trimmedSamples); assertEquals(0L, ring.overwrittenSamples)
        val out = ShortArray(20); ring.read(out, 0, 20)
        // the first 4 are the original 0..3, fading out by 4/5, 3/5, 2/5, 1/5
        for (i in 0 until 4) assertEquals(((1000 + i) * (4 - i) / 5).toShort(), out[i])
        // after the seam come the original 24..27, fading in by 1/5..4/5, then unchanged
        for (i in 0 until 4) assertEquals(((1024 + i) * (i + 1) / 5).toShort(), out[4 + i])
        for (i in 8 until 20) assertEquals((1020 + i).toShort(), out[i])
        // not touched when there are not enough samples
        val small = ShortRing(16); small.write(ShortArray(10), 0, 10)
        assertEquals(0, small.spliceOut(4, 8, 4)); assertEquals(10, small.size())
    }

    /** Overload simulation: capture arrives in real time, inference takes 400 ms per block (block length 300 ms). Without a limit the backlog grows linearly until the 3 s recording ring is overwritten; with a limit the backlog is held within the limit */
    @Test fun capBoundsBacklogUnderOverload() {
        fun run(cap: Boolean): Pair<Int, Long> {
            val ring = ShortRing(sr * 3)
            val hop = 480            // the recording is written every 10 ms
            var procFreeAt = 0L      // time when inference becomes idle (ms)
            var maxQueued = 0
            var t = 0L
            var pending = 0          // samples pulled but not yet enough for one block
            while (t < 60_000) {
                ring.write(ShortArray(hop) { 100 }, 0, hop)
                t += 10
                if (t >= procFreeAt) {
                    // pull the next block only when inference is free (back pressure)
                    val need = block - pending
                    pending += ring.read(ShortArray(need), 0, need)
                    if (pending == block) {
                        pending = 0
                        if (cap) {
                            val d = RvcInputCap.drop(ring.size(), block, sr, t)
                            if (d > 0) ring.spliceOut(sr / 100, d, sr / 100)
                        }
                        procFreeAt = t + 400
                    }
                }
                if (t > 2_000) maxQueued = maxOf(maxQueued, ring.size())
            }
            return maxQueued to ring.overwrittenSamples
        }
        val (rawMax, rawLost) = run(false)
        val (capMax, capLost) = run(true)
        assertTrue("无上限应当被覆盖：$rawLost", rawLost > 0 && rawMax >= sr * 3 - 480)
        assertEquals(0L, capLost)
        // limit 450 ms + the audio newly arrived during one inference (400 ms)
        assertTrue("有上限时最大积压 ${capMax * 1000 / sr}ms", capMax <= RvcInputCap.limitSamples(block) + sr * 400 / 1000 + 480)
    }

    @Test fun npuGreyFallback() {
        assertEquals(RvcNpuGrey.Choice.NOT_GREY, RvcNpuGrey.choose(null, 100, 150, 300, false))
        assertEquals(RvcNpuGrey.Choice.NOT_GREY, RvcNpuGrey.choose(14.9, 100, 150, 300, false))   // < 15 keeps the original logic
        assertEquals(RvcNpuGrey.Choice.NOT_GREY, RvcNpuGrey.choose(20.0, 100, 150, 300, false))   // ≥ 20 passes anyway
        assertEquals(RvcNpuGrey.Choice.NEON, RvcNpuGrey.choose(17.2, 225, 150, 300, false))       // within 75%
        assertEquals(RvcNpuGrey.Choice.ORT, RvcNpuGrey.choose(17.2, 226, 150, 300, false))
        assertEquals(RvcNpuGrey.Choice.ORT, RvcNpuGrey.choose(17.2, null, 150, 300, false))       // NEON not ready
        assertEquals(RvcNpuGrey.Choice.NEON, RvcNpuGrey.choose(15.0, 120, 150, 300, true))        // serial 270 ≤ 90%
        assertEquals(RvcNpuGrey.Choice.ORT, RvcNpuGrey.choose(15.0, 121, 150, 300, true))
        assertEquals(RvcNpuGrey.Choice.ORT, RvcNpuGrey.choose(17.0, 0, 150, 300, false))           // no timing measured
        assertEquals(RvcNpuGrey.Choice.NOT_GREY, RvcNpuGrey.choose(Double.NaN, 100, 150, 300, false))
    }

    @Test fun adpfTargetAndLabels() {
        assertEquals(180_000_000L, RvcAdpf.targetNs(300, true))
        assertEquals(300_000_000L, RvcAdpf.targetNs(300, false))
        assertEquals(300_000_000L, RvcAdpf.targetNs(500, true))
        assertEquals(0L, RvcAdpf.targetNs(0, true))
        assertEquals("NPU", rvcBackendLabel("NPU", false, "micmask_stream_qdq.onnx"))
        assertEquals("NEON fp16", rvcBackendLabel("NEON", false, "micmask_stream_qdq.onnx"))
        assertEquals("ORT int8 full graph", rvcBackendLabel("NEON", true, "micmask_stream_b50_qdq.onnx"))   // Dimensity trial run stays on ORT
        assertEquals("ORT int8 full graph", rvcBackendLabel(null, false, "micmask_stream_qdq.onnx"))
        assertEquals("ORT full graph", rvcBackendLabel(null, false, "micmask_stream_fp32.onnx"))
        assertEquals("cpu3-5 1612/1612 cpu6 1708/2400 cpu7 ?/?",
            CpuFreq.group(listOf(3 to "1612/1612", 4 to "1612/1612", 5 to "1612/1612", 6 to "1708/2400", 7 to "?/?")))
        assertEquals("?", CpuFreq.group(emptyList()))
    }
}
