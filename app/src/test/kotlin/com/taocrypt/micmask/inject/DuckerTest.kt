package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** test17: talk ducking gain calculation (Ducker); in the mixer only the backing is ducked, and with it off by default output is unchanged sample by sample */
class DuckerTest {
    private val sr = 48000
    private val hop = sr / 100   // 10 ms per block

    @Test fun offStaysUnity() {
        val d = Ducker(sr)
        repeat(100) { assertEquals(1f, d.step(0.8f, hop, false, -12f), 0f) }
        assertFalse(d.speaking)
    }

    @Test fun speakingDucksToDepthWithAttack() {
        val d = Ducker(sr)
        val target = Ducker.dbToLin(-12f)
        // starts dropping from the first block, but not all the way at once (attack smoothing)
        val g1 = d.step(0.3f, hop, true, -12f)
        assertTrue("第一块开始压低：$g1", g1 < 1f)
        assertTrue("启动平滑：第一块不直接到目标", g1 > target + 0.05f)
        assertTrue(d.speaking)
        // 20 ms attack constant: should be basically at target after 200 ms
        repeat(19) { d.step(0.3f, hop, true, -12f) }
        assertEquals(target, d.gain, 1e-3f)
        // gain never rises
        var last = d.gain
        repeat(10) { val g = d.step(0.3f, hop, true, -12f); assertTrue(g <= last + 1e-6f); last = g }
    }

    @Test fun holdThenSlowRelease() {
        val d = Ducker(sr)
        repeat(40) { d.step(0.3f, hop, true, -12f) }
        val ducked = d.gain
        // 100 ms pause (< 180 ms hold): still ducked
        repeat(10) { d.step(0f, hop, true, -12f) }
        assertEquals(ducked, d.gain, 1e-3f)
        assertTrue(d.speaking)
        // starts recovering after the hold period, release (400 ms) is slower than attack: still clearly below 1 after 100 ms of recovery
        repeat(10) { d.step(0f, hop, true, -12f) }
        assertFalse(d.speaking)
        repeat(10) { d.step(0f, hop, true, -12f) }
        assertTrue("释放平滑：${d.gain}", d.gain < 0.75f && d.gain > ducked)
        // back to 1 after another 4 s
        repeat(400) { d.step(0f, hop, true, -12f) }
        assertEquals(1f, d.gain, 1e-3f)
    }

    @Test fun belowThresholdNoDuck() {
        val d = Ducker(sr)
        val quiet = Ducker.dbToLin(-50f)   // below the -38 dBFS criterion (noise floor)
        repeat(50) { d.step(quiet, hop, true, -12f) }
        assertEquals(1f, d.gain, 0f)
    }

    @Test fun depthClampedAndSwitchOffRecoversSmoothly() {
        val d = Ducker(sr)
        repeat(100) { d.step(0.5f, hop, true, -80f) }
        assertEquals(Ducker.dbToLin(Ducker.DEPTH_MIN), d.gain, 1e-3f)
        // switch off: returns smoothly to 1, no jump
        val g = d.step(0.5f, hop, false, -80f)
        assertTrue(g < 0.5f)
        repeat(300) { d.step(0.5f, hop, false, -80f) }
        assertEquals(1f, d.gain, 1e-3f)
    }

    @Test fun consoleDucksOnlyAccompaniment() {
        val c = ConsoleMix(sr)
        val p = ConsoleMix.defaults()
        assertEquals(0f, p[ConsoleMix.P_DUCK], 0f)
        assertEquals(Ducker.DEPTH_DEFAULT, p[ConsoleMix.P_DUCK_DB], 0f)
        p[ConsoleMix.P_DUCK] = 1f; p[ConsoleMix.P_DUCK_DB] = -12f
        c.set(p)
        val mon = FloatArray(hop); val sfx = FloatArray(hop)
        val acc = FloatArray(hop) { 0.2f }
        var buf = FloatArray(hop)
        // voice 0.3 talking continuously + backing 0.2 (imported file, also mixed into monitor)
        repeat(60) { buf = FloatArray(hop) { 0.3f }; c.accPrepare(acc, true, false, hop); c.mix(buf, sfx, false, mon, hop) }
        val g = Ducker.dbToLin(-12f)
        assertEquals(g, c.duckGain, 1e-3f)
        // send = voice (not ducked) + backing × ducking gain; same for monitor
        assertEquals(0.3f + 0.2f * g, buf[hop - 1], 2e-3f)
        assertEquals(0.3f + 0.2f * g, mon[hop - 1], 2e-3f)
    }

    @Test fun consoleDuckOffBitExact() {
        // off by default: with backing, identical sample by sample to before ducking was added (ducking gain always 1, the multiply branch is not taken)
        val a = ConsoleMix(sr); val b = ConsoleMix(sr)
        val pb = ConsoleMix.defaults(); pb[ConsoleMix.P_DUCK_DB] = -30f; b.set(pb)   // only change the duck amount, not on: should have no effect either
        val monA = FloatArray(hop); val monB = FloatArray(hop); val sfx = FloatArray(hop)
        for (k in 0 until 30) {
            val v = FloatArray(hop) { i -> 0.5f * kotlin.math.sin((k * hop + i) * 0.05f) }
            val acc = FloatArray(hop) { i -> 0.25f * kotlin.math.sin((k * hop + i) * 0.013f) }
            val ba = v.copyOf(); val bb = v.copyOf()
            a.accPrepare(acc, true, false, hop); a.mix(ba, sfx, false, monA, hop)
            b.accPrepare(acc, true, false, hop); b.mix(bb, sfx, false, monB, hop)
            assertArrayEquals(ba, bb, 0f); assertArrayEquals(monA, monB, 0f)
        }
        assertTrue(abs(b.duckGain - 1f) < 1e-9f)
    }
}
