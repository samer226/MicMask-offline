package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** automatic bypass on overrun: warm-up not judged, triggers only after N consecutive windows over budget, one normal window in between restarts the count, rearm resets and recovers at the start of the next segment */
class OverrunGuardTest {
    private val blk = 10_000_000L   // 10 ms
    private fun g() = OverrunGuard("t", budgetFrac = 0.35f, limit = 5, warmupWindows = 10, windowNs = blk)

    @Test fun warmupNeverTrips() {
        val g = g()
        repeat(10) { assertFalse(g.feed(blk * 5, blk)) }   // severe overrun during warm-up is not judged either
        assertFalse(g.bypassed)
        assertEquals(0, g.streak)
    }

    @Test fun tripsAfterConsecutiveOverruns() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(4) { assertFalse(g.feed(4_000_000L, blk)) }   // 4 ms > 3.5 ms budget
        assertFalse(g.bypassed)
        assertTrue(g.feed(4_000_000L, blk))
        assertTrue(g.bypassed)
        assertTrue(g.takeReport()); assertFalse(g.takeReport())
        assertEquals(3_500_000L, g.tripBudgetNs)
        assertEquals(4_000_000L, g.tripElapsedNs)
        assertFalse(g.feed(4_000_000L, blk))   // already bypassed: not counted any more
        assertTrue(g.describeTrip().contains("module=t"))
    }

    @Test fun oneGoodWindowResetsStreak() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(20) { i -> g.feed(if (i % 4 == 3) 1_000_000L else 4_000_000L, blk) }   // one normal in between every 3 overruns
        assertFalse(g.bypassed)
    }

    @Test fun exactlyAtBudgetIsNotOverrun() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(50) { g.feed(3_500_000L, blk) }
        assertFalse(g.bypassed)
    }

    @Test fun accumulatesSmallChunksIntoWindows() {
        // variable block length (GTCRN capture thread): 1 ms small blocks, one in every 10 takes 3 ms (hits an inference), 3.9 ms total per window ≤ 50% → no trigger
        val g = OverrunGuard("gt", 0.5f, 3, 0, 10_000_000L)
        repeat(1000) { i -> g.feed(if (i % 10 == 0) 3_000_000L else 100_000L, 1_000_000L) }
        assertFalse(g.bypassed)
        // every small block 0.6 ms (60%) → triggers after 3 consecutive windows
        repeat(30) { g.feed(600_000L, 1_000_000L) }
        assertTrue(g.bypassed)
    }

    @Test fun rearmRestoresOnNextBlockAndCountsAgain() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(5) { g.feed(9_000_000L, blk) }
        assertTrue(g.bypassed)
        assertFalse(g.rearmIfAsked())     // no request: unchanged
        assertTrue(g.bypassed)
        val t = Thread { g.rearm() }; t.start(); t.join()   // request from any thread
        assertTrue(g.bypassed)            // not yet at the start of the next segment
        assertTrue(g.rearmIfAsked())
        assertFalse(g.bypassed)
        assertEquals(0, g.windows)
        // after warming up again it can still trigger again, and reports once more
        repeat(10) { g.feed(9_000_000L, blk) }
        assertFalse(g.bypassed)
        repeat(5) { g.feed(9_000_000L, blk) }
        assertTrue(g.bypassed)
        assertTrue(g.takeReport())
    }

    @Test fun presetValues() {
        val c = OverrunGuard.card("x")
        assertEquals(0.35f, c.budgetFrac); assertEquals(20, c.limit); assertEquals(100, c.warmupWindows)
        val gt = OverrunGuard.gtcrn()
        assertEquals(0.5f, gt.budgetFrac); assertEquals(5, gt.limit); assertEquals(100_000_000L, gt.windowNs)
    }

    // test10: kX-specific criterion: on real devices test8/test9, 4–6 ms per 10 ms block did not break audio, must not bypass
    @Test fun kxDoesNotTripAtTypicalPhoneLoad() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(2000) { i -> g.feed(if (i % 7 == 0) 7_000_000L else 5_500_000L, blk) }   // mostly 55%, occasionally 70%
        assertFalse(g.bypassed)
    }

    @Test fun kxTripsOnSustainedOverload() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(OverrunGuard.KX_LIMIT - 1) { assertFalse(g.feed(8_000_000L, blk)) }   // 80% > 75%
        assertTrue(g.feed(8_000_000L, blk))
    }

    @Test fun kxHysteresisHoldsStreakBetween60And75() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(30) { g.feed(8_000_000L, blk) }
        repeat(100) { g.feed(6_800_000L, blk) }   // 68%: neither reset nor increase
        assertEquals(30, g.streak)
        g.feed(5_000_000L, blk)                    // 50% < 60%: reset
        assertEquals(0, g.streak)
    }

    @Test fun kxBlockLongerThanAudioCountsDouble() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(OverrunGuard.KX_LIMIT / 2 - 1) { assertFalse(g.feed(12_000_000L, blk)) }
        assertTrue(g.feed(12_000_000L, blk))
    }
}
