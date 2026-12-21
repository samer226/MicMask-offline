package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class MaskFinderTest {
    @Test fun picksTheLowestScoreAndSkipsWhatCouldNotBeMeasured() {
        val scores = listOf(0.4f, null, 0.15f, 0.3f)
        assertEquals(2 to 0.15f, MaskFinder.best(scores.size, { false }) { scores[it] })
        assertNull("nothing measurable", MaskFinder.best(2, { false }) { null })
    }

    @Test fun cancelLeavesNoResult() {
        var tried = 0
        assertNull(MaskFinder.best(24, { tried >= 3 }) { tried++; 0.1f })
        assertEquals("stops at once", 3, tried)
    }

    @Test fun everyTryIsIrreversibleAndStaysInModerateRanges() {
        val base = FxChain.neutral()
        val t = MaskFinder.variations(base, 120f, java.util.Random(1))
        assertEquals(MaskFinder.TRIES, t.size)
        assertEquals("the first is the current voice", base[F.P_FORMANT], t[0][F.P_FORMANT], 0f)
        for (q in t) assertEquals(1f, q[F.P_IRREV], 0f)
        for (q in t.drop(1)) {
            assertTrue(q[F.P_F0_TGT] in 120f * 0.74f..120f * 1.35f); assertTrue(q[F.P_FORMANT] in -2.5f..1.5f); assertTrue(q[F.P_MCADAMS] in 0.9f..1.2f)
        }
        assertTrue("they differ", t.drop(1).map { it[F.P_FORMANT] }.distinct().size > 20)
    }

    @Test fun undoReversesTheSettingsAnAttackerKnows() {
        val p = FxChain.neutral().also { it[F.P_FORMANT] = -2f; it[F.P_MCADAMS] = 1.25f; it[F.P_F2] = 1f }
        val (q, s) = MaskFinder.undo(p, 3f, 130f)
        assertEquals(2f, q[F.P_FORMANT], 0f); assertEquals(0.8f, q[F.P_MCADAMS], 1e-6f); assertEquals(-1f, q[F.P_F2], 0f); assertEquals(-3f, s, 0f)
        val (m, ms) = MaskFinder.undo(p.also { it[F.P_F0_MAP] = 1f }, 3f, 130f)
        assertEquals("a mapped pitch goes back to the suspect's own", 130f, m[F.P_F0_TGT], 0f); assertEquals(0f, ms, 0f)
    }

    @Test fun renderKeepsTheLengthAndFindsThePitch() {
        val x = FloatArray(MaskFinder.SR * 2) { 0.3f * sin(2 * PI * 150 * it / MaskFinder.SR).toFloat() }
        assertEquals(x.size, MaskFinder.render(x, FxChain.neutral(), 0f, 1L).size)
        assertEquals(150f, MaskFinder.medianHz(x), 3f)
    }
}
