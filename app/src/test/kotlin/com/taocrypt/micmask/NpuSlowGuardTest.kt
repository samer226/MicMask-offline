package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An NPU that sometimes hangs for about 3 s (MT6991): stepping back, recording ring and wider limit, what is kept after a cold start (plain logic) */
class NpuSlowGuardTest {
    private val sr = 48000

    @Test fun thresholds() {
        assertEquals(500L, NpuSlowGuard.slowMs(250))
        assertEquals(600L, NpuSlowGuard.slowMs(300))
        assertEquals(1000L, NpuSlowGuard.slowMs(500))
        assertEquals(400L, NpuSlowGuard.slowMs(100))       // lower limit
        assertEquals(2000L, NpuSlowGuard.excessMs(250))
        assertEquals(2000L, NpuSlowGuard.excessMs(500))
        assertEquals(4000L, NpuSlowGuard.excessMs(1000))
    }

    @Test fun normalAndJitterAreOk() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.OK, g.note(80, 250, 0))
        assertEquals(NpuSlowGuard.Verdict.OK, g.note(499, 250, 100))    // less than twice the block length
        assertEquals(0, g.inWindow)
        assertEquals(0, g.trips)
    }

    @Test fun singleThreeSecondStallParksAtOnce() {
        // From a real log: hubert=3037 / 3051 / 3048 ms with 250 ms blocks: one alone is 2750 ms over, ≥ 2000 ms
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.PARK, g.note(3037, 250, 1_000))
        assertTrue(g.parked)
        assertEquals(1, g.lastCount)
        assertEquals(2787L, g.lastExcessMs)
        assertEquals(0, g.inWindow)                    // a trigger empties the window
    }

    @Test fun twoModerateStallsInWindowPark() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 0))   // 900 over < 2000
        assertEquals(NpuSlowGuard.Verdict.PARK, g.note(900, 300, 10_000))
        assertEquals(2, g.lastCount)
    }

    @Test fun stallsOutsideWindowDoNotAccumulate() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 0))
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 30_001))   // the first one has left the window
        assertEquals(1, g.lastCount)
        assertFalse(g.parked)
    }

    @Test fun retryOnceNextSessionThenOff() {
        val g = NpuSlowGuard()
        assertFalse(g.sessionStart())                                  // hasn't stepped back: nothing to retry
        assertEquals(NpuSlowGuard.Verdict.PARK, g.note(3000, 250, 0))
        assertTrue(g.sessionStart())                                   // next session: the NPU gets one more try
        assertFalse(g.sessionStart())                                  // only once
        assertFalse(g.off)
        assertEquals(NpuSlowGuard.Verdict.OFF, g.note(3000, 250, 60_000))
        assertTrue(g.off)
        assertFalse(g.parked)
        assertFalse(g.sessionStart())                                  // no NPU any more in this run
        g.reset()
        assertFalse(g.off)
        assertEquals(0, g.trips)
    }

    @Test fun sessionStartClearsWindow() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 0))
        g.sessionStart()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 1_000))   // the one of the last session doesn't count
        assertEquals(1, g.lastCount)
    }

    @Test fun dropKeepsTripCount() {
        val g = NpuSlowGuard()
        g.note(3000, 250, 0)
        g.drop()
        assertFalse(g.parked)
        assertFalse(g.sessionStart())
        assertEquals(1, g.trips)
    }

    @Test fun micRingHoldsAThreeSecondStallWithinHoldLimit() {
        // After a hang of about 3 s that much plus one block waits, still within the wider limit; limit + one block (0.5 s tier) fits the ring, so nothing is overwritten first
        val stall = sr * 3 + sr / 2
        assertTrue(stall <= RvcBacklog.holdSamples(sr))
        assertTrue(RvcBacklog.holdSamples(sr) + sr / 2 < sr * RvcBacklog.MIC_RING_MS / 1000)
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, stall, sr * 3 / 10, sr, 5_000, hold = true))
    }

    @Test fun startKeep() {
        // Reload / changed settings: everything dropped
        assertEquals(0, RvcBacklog.startKeepSamples(false, sr * 3, true, 0, sr))
        // First cold start, System Mic mode, target not recording yet: at most 2.5 s
        assertEquals(sr * 5 / 2, RvcBacklog.startKeepSamples(true, sr * 6, true, 0, sr))
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr, true, 0, sr))
        // Target already recording / unknown / not System Mic mode: at most 1 s, as before
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr * 6, true, 1, sr))
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr * 6, true, -1, sr))
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr * 6, false, 0, sr))
        assertEquals(0, RvcBacklog.startKeepSamples(true, 0, true, 0, sr))
    }
}
