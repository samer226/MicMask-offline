package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** overrun bypass of the 15-band EQ in the sound card chain: once triggered the output equals a chain without EQ and sound continues; recovers after turning EQ off and on in the UI (parameters from all 0 to non-zero) */
class FxChainGuardTest {
    private val sr = 48000
    private fun eqParams(on: Boolean) = FxChain.neutral().also { if (on) for (k in 0 until FxChain.EQ_N) it[FxChain.P_EQ0 + k] = if (k % 2 == 0) 9f else -6f; it[FxChain.P_COMP] = 0.3f }
    private fun tone(n: Int, off: Int) = FloatArray(n) { i -> (0.4 * sin(2 * PI * 300.0 * (i + off) / sr) + 0.2 * sin(2 * PI * 3100.0 * (i + off) / sr)).toFloat() }
    private fun trip(g: OverrunGuard) { repeat(g.warmupWindows + g.limit) { g.feed(g.windowNs, g.windowNs) } }

    @Test fun eqBypassAndRearm() {
        val fx = FxChain(sr); fx.set(eqParams(true))
        val ref = FxChain(sr); ref.set(eqParams(false))
        var off = 0
        repeat(50) { val a = tone(480, off); fx.process(a, 480); ref.process(tone(480, off), 480); off += 480 }
        trip(fx.guardEq)
        assertTrue(fx.guardEq.bypassed)
        assertEquals(OverrunGuard.BIT_EQ15, fx.autoOffBits())
        // after bypass the EQ stage is skipped; no interruption (every block has finite output)
        repeat(20) { val a = tone(480, off); fx.process(a, 480); assertTrue(a.all { it.isFinite() }); assertTrue(a.any { it != 0f }); off += 480 }
        // changing only other parameters (EQ still on) does not reset
        fx.set(eqParams(true).also { it[FxChain.P_COMP] = 0.5f }); fx.process(tone(480, off), 480); off += 480
        assertTrue(fx.guardEq.bypassed)
        // close and reopen the EQ card in the UI → recovers at the start of the next block
        fx.set(eqParams(false)); fx.set(eqParams(true))
        assertTrue(fx.guardEq.bypassed)
        fx.process(tone(480, off), 480)
        assertFalse(fx.guardEq.bypassed)
        assertEquals(0, fx.autoOffBits())
    }

    @Test fun bypassedEqMatchesChainWithoutEq() {
        // EQ bypassed from the start: output should be identical sample by sample to a chain without EQ (other parameters the same except EQ)
        val fx = FxChain(sr); fx.set(eqParams(true)); fx.process(FloatArray(480), 480)
        trip(fx.guardEq)
        val ref = FxChain(sr); ref.set(eqParams(false)); ref.process(FloatArray(480), 480)
        var off = 480
        repeat(30) { val a = tone(480, off); val b = tone(480, off); fx.process(a, 480); ref.process(b, 480); assertArrayEquals(b, a, 0f); off += 480 }
    }

    @Test fun rnGuardRearmsOnDenoiseOrVadRising() {
        val fx = FxChain(sr)
        trip(fx.guardRn); assertTrue(fx.guardRn.bypassed)
        fx.set(FxChain.neutral().also { it[FxChain.P_AGC] = 1f })   // needs VAD: from off to on
        fx.process(FloatArray(480), 480)
        assertFalse(fx.guardRn.bypassed)
        trip(fx.guardRn)
        fx.set(FxChain.neutral().also { it[FxChain.P_AGC] = 1f; it[FxChain.P_COMP] = 0.2f })   // still on: no reset
        fx.process(FloatArray(480), 480)
        assertTrue(fx.guardRn.bypassed)
        fx.set(FxChain.neutral().also { it[FxChain.P_RN] = 0.5f })   // noise suppression from off to on
        fx.process(FloatArray(480), 480)
        assertFalse(fx.guardRn.bypassed)
    }

    /** Binder thread sends parameters back to back while the audio thread processes: the last one is not lost (the old read-then-null had a window that lost it) */
    @Test fun lastSetAlwaysApplied() {
        val fx = FxChain(sr)
        val w = Thread { for (k in 0 until 20_000) fx.set(FxChain.neutral().also { it[FxChain.P_OUT] = (k % 12).toFloat() }) }
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val r = Thread { val a = FloatArray(480); while (!stop.get()) { java.util.Arrays.fill(a, 0.01f); fx.process(a, 480) } }
        r.start(); w.start(); w.join()
        fx.set(FxChain.neutral().also { it[FxChain.P_OUT] = -24f })
        stop.set(true); r.join()
        // process until gain smoothing finishes: -24 dB → 0.01 × 0.063
        val a = FloatArray(480)
        repeat(200) { java.util.Arrays.fill(a, 0.01f); fx.process(a, 480) }
        assertEquals(0.01f * 0.0631f, a[479], 2e-5f)
    }
}
