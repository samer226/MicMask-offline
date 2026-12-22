package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** after-211: keep the downgrade trial on "insufficient evidence" / keep the downgrade within a session / voiceprint suggestion threshold */
class TierHoldVpSuggestTest {

    /** kadun-0000 night scenario: 300 ms tier critical path p50≈330–340 ms, most blocks exceed the budget → keep 500 ms even with insufficient evidence */
    @Test fun overloadedStandardHoldsLargerTier() {
        val o = RvcTierOverload()
        var t = 1_000_000L
        val works = listOf(313, 372, 342, 349, 280, 376, 332, 328, 337, 335, 310, 324, 260, 361, 347, 307, 285, 341)
        for (w in works) { t += 300; o.block(t, 300, w.toLong()) }
        val s = o.snapshot(t, 300)
        assertEquals(works.size, s.samples)
        assertTrue(s.overBudget * 2 >= s.samples)
        assertTrue(s.workP50 > 300)
        assertTrue(s.overloaded)
        assertTrue(RvcTierOverload.hold(RvcTierOverload.INSUFFICIENT, s))
        // other withdrawal reasons (slower / no gain / more underruns) withdraw as usual
        assertFalse(RvcTierOverload.hold("slower", s))
        assertFalse(RvcTierOverload.hold("no-clear-gain", s))
        assertFalse(RvcTierOverload.hold("capture-loss-increased", s))
        assertFalse(RvcTierOverload.hold(RvcTierOverload.INSUFFICIENT, null))
    }

    @Test fun healthyOrSparseStandardStillRestores() {
        val o = RvcTierOverload()
        var t = 0L
        // occasional spike: 3 of 20 blocks over budget, no underrun → not counted as sustained over budget
        repeat(20) { i -> t += 300; o.block(t, 300, if (i % 7 == 0) 340L else 250L) }
        val healthy = o.snapshot(t, 300)
        assertFalse(healthy.overloaded)
        assertFalse(RvcTierOverload.hold(RvcTierOverload.INSUFFICIENT, healthy))
        // fewer than 8 block samples: not kept even if all are over budget
        val few = RvcTierOverload()
        repeat(7) { i -> few.block(i * 300L, 300, 400) }
        assertFalse(few.snapshot(7 * 300L, 300).overloaded)
        // blocks of other block lengths (the 500 ms blocks tried earlier) are not counted in the original 300 ms tier
        val mixed = RvcTierOverload()
        repeat(10) { i -> mixed.block(i * 300L, 500, 600) }
        assertEquals(0, mixed.snapshot(3000L, 300).samples)
        // old blocks beyond 120 s are not counted
        val old = RvcTierOverload()
        repeat(10) { i -> old.block(i * 300L, 300, 400) }
        assertEquals(0, old.snapshot(200_000L, 300).samples)
    }

    @Test fun troublesLowerTheOverBudgetBar() {
        val o = RvcTierOverload()
        var t = 0L
        // 6 of 20 blocks (30%) over budget: the share alone is not enough for 50%
        repeat(20) { i -> t += 300; o.block(t, 300, if (i % 10 < 3) 330L else 280L) }
        assertFalse(o.snapshot(t, 300).overloaded)
        // in the last 60 s underruns / dropped blocks ≥ 3 times and over-budget share ≥ 25% → sustained over budget
        repeat(3) { o.trouble(t - it * 1000L) }
        val s = o.snapshot(t, 300)
        assertEquals(3, s.troubles)
        assertTrue(s.overloaded)
        // underruns older than 60 s are not counted
        assertEquals(0, o.snapshot(t + 120_000L, 300).troubles)
        o.clear()
        assertEquals(0, o.snapshot(t, 300).samples)
    }

    @Test fun sessionTierAppliesOnlyToAutoReloadOfSameGraph() {
        val st = RvcSessionTier("micmask_stream_qdq.onnx", "micmask_stream_b50_qdq.onnx", 500)
        assertTrue(st.applies("micmask_stream_qdq.onnx", tier = 0, fixedProfile = false, force = false, toAvailable = true))
        assertFalse(st.applies("micmask_stream_fp32.onnx", 0, false, false, true))   // the benchmark chose another synthesizer
        assertFalse(st.applies("micmask_stream_qdq.onnx", 1, false, false, true))    // manual standard tier
        assertFalse(st.applies("micmask_stream_qdq.onnx", 0, true, false, true))     // there is a benchmark configuration
        assertFalse(st.applies("micmask_stream_qdq.onnx", 0, false, true, true))     // performance test
        assertFalse(st.applies("micmask_stream_qdq.onnx", 0, false, false, false))   // the downgraded synthesizer file is gone
        assertFalse(st.applies(null, 0, false, false, true))
    }

    /** kadun-0000: the user's own measured similarity 0.4–0.6, pass threshold set at 0.7 → suggest 0.35 */
    @Test fun suggestsThresholdFromOwnScores() {
        assertNull(VpSuggest.suggest(List(VpSuggest.MIN_SAMPLES - 1) { 0.5f }))
        val sims = listOf(0.45f, 0.43f, 0.41f, 0.43f, 0.44f, 0.50f, 0.59f, 0.45f, 0.45f, 0.38f,
            0.52f, 0.48f, 0.55f, 0.60f, 0.42f, 0.47f, 0.51f, 0.44f, 0.49f, 0.53f)
        val r = VpSuggest.suggest(sims)!!
        assertEquals(20, r.n)
        assertEquals(0.41f, r.low, 1e-6f)
        assertEquals(0.35f, r.thr, 1e-6f)
        assertEquals(0, r.clamp)
        // pass 0.35 / block 0.28: the user's own scores are all above the block threshold
        assertTrue(sims.all { it >= VpDecision.thresholds(r.thr).second })
        // the user's own score is very low → clamped to the lower bound 0.25, and flagged
        val low = VpSuggest.suggest(List(30) { 0.15f + it * 0.005f })!!
        assertEquals(VpSuggest.LO, low.thr, 1e-6f)
        assertEquals(-1, low.clamp)
        // very high → upper bound 0.70
        val high = VpSuggest.suggest(List(30) { 0.9f })!!
        assertEquals(VpSuggest.HI, high.thr, 1e-6f)
        assertEquals(1, high.clamp)
        // rounded down to a 0.05 step: P10=0.4299 → 0.3799 → 0.35
        val stepped = VpSuggest.suggest(List(30) { 0.4299f })!!
        assertEquals(0.35f, stepped.thr, 1e-6f)
        // exactly on a step: P10=0.45 → 0.40
        assertEquals(0.40f, VpSuggest.suggest(List(30) { 0.45f })!!.thr, 1e-6f)
    }

    @Test fun calibrationResetsOnNewVoiceprintAndCaps() {
        val c = VpCalib(cap = 5)
        val a = VpCalib.keyOf(FloatArray(4) { 0.5f })
        val b = VpCalib.keyOf(FloatArray(4) { -0.5f })
        assertTrue(a != b)
        // a last-digit difference in normalization does not change the fingerprint
        assertEquals(a, VpCalib.keyOf(FloatArray(4) { 0.50000006f }))
        repeat(7) { c.note(a, 0.4f + it * 0.01f) }
        assertEquals(5, c.snapshot(a).size)          // keep only the first cap after enrollment
        assertEquals(0, c.note(a, 0.9f))
        assertEquals(0, c.snapshot(b).size)
        assertEquals(1, c.note(b, 0.6f))             // voiceprint changed: clear and start over
        assertEquals(listOf(0.6f), c.snapshot(b))
        assertEquals(0, c.snapshot(a).size)
        assertEquals(0, c.note(b, Float.NaN))
    }
}
