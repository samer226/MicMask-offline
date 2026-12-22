package com.taocrypt.micmask

import micmask.core.CpuPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Benchmark / auto configuration and "bind to big cores by default" recovery, ai_pin semantics, echo-opt change alignment */
class BenchAlignTest {
    private val pinned = RvcDefaultPin.Plan(listOf(4, 5, 6, 7), "绑大核")
    private val none = RvcDefaultPin.Plan(emptyList(), "天玑机型交系统调度")

    @Test fun baselineOnlyWhenDefaultPinIsExpressible() {
        // 4 big cores, default 3/4: the alpha.27 rule is serial 4/4
        assertEquals(RvcDefaultPin.Threads(4, 4, true), RvcDefaultPin.calBaseline(pinned, listOf(7, 6, 5, 4), 3, 4, 3, 4))
        // 6 big cores, default 3/4: total 7 ≤ 6+1, parallel is still used
        val six = RvcDefaultPin.Plan(listOf(2, 3, 4, 5, 6, 7), "绑大核")
        assertEquals(RvcDefaultPin.Threads(3, 4, false), RvcDefaultPin.calBaseline(six, (2..7).toList(), 3, 4, 3, 4))
        // manual 4/4 on 4 big cores is scaled down proportionally to 5 threads in parallel
        assertEquals(RvcDefaultPin.Threads(3, 2, false), RvcDefaultPin.calBaseline(pinned, listOf(4, 5, 6, 7), 4, 4, 3, 4))
        // Dimensity / no core binding: there is no baseline (system scheduling is among the candidates anyway); big cores differ from the FAST core group: cannot be reproduced exactly
        assertNull(RvcDefaultPin.calBaseline(none, listOf(4, 5, 6, 7), 3, 4, 3, 4))
        assertNull(RvcDefaultPin.calBaseline(pinned, listOf(6, 7), 3, 4, 3, 4))
    }

    @Test fun oldBenchComparesSerialBaselineFairly() {
        // the serial baseline (features 120 + synthesis 150 = 270 ms/block) must not be computed as the parallel 150 ms
        assertEquals(270, RvcDefaultPin.benchCost(120, 150, serial = true))
        assertEquals(150, RvcDefaultPin.benchCost(120, 150, serial = false))
        // parallel 2/2: features 140, synthesis 180 → 180 ms/block, faster than the serial baseline 270, should win; before, comparing by max 150 < 180 would stay on the baseline
        assertTrue(RvcDefaultPin.benchBetter(180, 320, 270, 270))
        assertFalse(RvcDefaultPin.benchBetter(180, 320, 150, 270))
        // within 5 ms of each other, look at the total
        assertTrue(RvcDefaultPin.benchBetter(152, 250, 150, 270))
        assertFalse(RvcDefaultPin.benchBetter(152, 268, 150, 270))
    }

    @Test fun calibrationIncludesDefaultPinBaseline() {
        val model = "micmask_stream_qdq.onnx"
        val anchors = RvcTuning.anchors(listOf(model), false, 8)
        val t = RvcDefaultPin.Threads(4, 4, true)
        val log = mutableListOf<String>()
        val quickSeen = mutableListOf<RvcProfile>()
        fun good(p: RvcProfile, lag: Long) = RvcReplay(24, 24, 24L * p.blockMs, lag / 2, lag, 40, 0, 0, "simulated",
            23L * p.blockMs, pendingAtMixerP95Ms = p.blockMs + lag + 40)
        val isBase = { p: RvcProfile -> p.placement == CpuPolicy.FAST && p.serial && p.featThreads == 4 && p.synThreads == 4 }
        val m = RvcTuning.run(anchors, 8, 4, null,
            quickTrial = { p -> quickSeen += p; if (isBase(p)) RvcQuick(100, 120) else RvcQuick(140, 200) },
            replayTrial = { p -> good(p, if (isBase(p)) 60 else 200) },
            cancelled = { false }, log = { log += it }, defaultPin = t)
        assertTrue(quickSeen.any(isBase))
        assertTrue(m.replay.keys.any(isBase))
        assertTrue(RvcTuning.winner(m.replay)!!.let(isBase))
        assertTrue(log.any { it.startsWith("RVC-CAL baseline") })
        // when no baseline is passed (Dimensity / no core binding) behaviour is unchanged: no FAST 4/4 serial baseline log appears
        val log2 = mutableListOf<String>()
        RvcTuning.run(anchors, 8, 0, null, quickTrial = { RvcQuick(140, 200) }, replayTrial = { p -> good(p, 100) },
            cancelled = { false }, log = { log2 += it })
        assertFalse(log2.any { it.startsWith("RVC-CAL baseline") })
        // if the baseline pre-screening already times out (load > 1) it is not forced into the replay
        val slow = RvcTuning.baseline(anchors.associateWith { RvcQuick(140, 200) }, t)!!
        val q = anchors.associateWith { RvcQuick(140, 200) } + (slow to RvcQuick(300, 300))
        assertEquals(RvcTuning.finalists(q, 8), RvcTuning.finalists(q, 8, slow))
    }

    @Test fun calibrationIdentity() {
        val base = RvcCalSettings.of(0, 3, 4, true, 0.3f, 0)
        // retrieval ratio, pitch algorithm (FCPE bit) do not invalidate the configuration; the retrieval switch, threads, core binding and vocoder do
        assertEquals(base, RvcCalSettings.of(0, 3, 4, true, 0.75f, LiveRvc.FCPE_FLAG))
        assertNotEquals(base, RvcCalSettings.of(0, 3, 4, true, 0f, 0))
        assertNotEquals(base, RvcCalSettings.of(0, 3, 3, true, 0.3f, 0))
        assertNotEquals(base, RvcCalSettings.of(0, 3, 4, false, 0.3f, 0))
        assertNotEquals(base, RvcCalSettings.of(0, 3, 4, true, 0.3f, 2))
        // does not include things that change on every upgrade such as the app install time: the same settings give the same identity
        assertEquals(base, RvcCalSettings.of(0, 3, 4, true, 0.3f, 0))
        // devices that normally bind to big cores switch to a different benchmark criterion; Dimensity / no core binding keep the original criterion
        assertEquals(RvcTuner.CAL_LOGIC, RvcTuner.calLogic(false))
        assertNotEquals(RvcTuner.CAL_LOGIC, RvcTuner.calLogic(true))
    }
}
