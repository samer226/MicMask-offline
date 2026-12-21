package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

class CableOutTest {
    @Test fun onlyACableCountsNeverTheLoudspeakerOrBluetooth() {
        assertEquals("earpiece, speaker, Bluetooth call and music", -1, CableOut.pick(listOf(1, 2, 7, 8)))
        assertEquals(-1, CableOut.pick(emptyList()))
        assertEquals("headphone socket", 2, CableOut.pick(listOf(2, 1, 4)))
        assertEquals("a cable that looks like a headset", 1, CableOut.pick(listOf(2, 3)))
        assertEquals("the socket before USB", 2, CableOut.pick(listOf(2, 22, 4)))
        assertEquals("USB adapter", 1, CableOut.pick(listOf(2, 11)))
    }

    private fun set(hp: Float, lp: Float, max: Float = 0f) = FxChain.neutral().also { OutFilter.put(it, hp, lp, false, false, max = max); it[FxChain.P_FORMANT] = 3f; it[FxChain.P_F0_MAP] = 1f }

    @Test fun theCallSettingNeverWidensTheBandAndLeavesTheVoiceAlone() {
        for ((hp, lp) in listOf(20f to 20000f, 300f to 3400f, 700f to 1900f, 20f to 3000f, 1200f to 1800f, 500f to 8000f)) for (call in 1..2) {
            val a = set(hp, lp); val b = a.copyOf(); CableOut.fit(b, call); val (lo, hi) = CableOut.band(call)!!
            assertTrue("$hp–$lp", b[FxChain.P_OUT_HP] >= hp && b[FxChain.P_OUT_LP] <= lp && b[FxChain.P_OUT_HP] >= lo && b[FxChain.P_OUT_LP] <= hi && b[FxChain.P_OUT_CUT] == 1f)
            if (hp >= lo && lp <= hi) { assertEquals(hp, b[FxChain.P_OUT_HP], 0f); assertEquals(lp, b[FxChain.P_OUT_LP], 0f) }
            val mine = setOf(FxChain.P_OUT_HP, FxChain.P_OUT_LP, FxChain.P_OUT_CUT, FxChain.P_OUT_MAX); for (i in a.indices) if (i !in mine) assertEquals("parameter $i", a[i], b[i], 0f)
        }
        val a = set(300f, 3000f); val b = a.copyOf(); CableOut.fit(b, 0); assertArrayEquals("off = untouched", a, b, 0f)
        assertEquals(-20f, set(20f, 20000f, -20f).also { CableOut.fit(it, 1) }[FxChain.P_OUT_MAX], 0f); assertEquals(-6f, set(20f, 20000f, -3f).also { CableOut.fit(it, 1) }[FxChain.P_OUT_MAX], 0f)
    }

    @Test fun ownBandPeakLimitAndOutputChoice() {
        val a = set(20f, 20000f); CableOut.fit(a, 3, 500f to 2500f, -10f)
        assertEquals(500f, a[FxChain.P_OUT_HP], 0f); assertEquals(2500f, a[FxChain.P_OUT_LP], 0f); assertEquals(-10f, a[FxChain.P_OUT_MAX], 0f); assertEquals(1f, a[FxChain.P_OUT_CUT], 0f)
        val b = set(700f, 1900f).also { CableOut.fit(it, 3, 500f to 2500f) }
        assertEquals("never wider", 700f, b[FxChain.P_OUT_HP], 0f); assertEquals(1900f, b[FxChain.P_OUT_LP], 0f)
        assertEquals("the peak limit can't be switched off", CableOut.MAX_PEAK, set(20f, 20000f).also { CableOut.fit(it, 1, peak = 0f) }[FxChain.P_OUT_MAX], 0f)
        assertEquals("only the socket", 0, CableOut.pick(listOf(3, 11), 1)); assertEquals("only USB", 1, CableOut.pick(listOf(3, 11), 2))
        assertEquals("the chosen one isn't there: silence", -1, CableOut.pick(listOf(11, 2), 1))
    }

    /** Level of one frequency, dB */
    private fun at(y: FloatArray, f: Double): Double { val n = 24000; val from = y.size - n; var c = 0.0; var s = 0.0
        for (i in 0 until n) { val w = 0.5 - 0.5 * cos(2 * PI * i / n); c += y[from + i] * w * cos(2 * PI * f * i / 48000); s += y[from + i] * w * sin(2 * PI * f * i / 48000) }
        return 20 * log10(Math.hypot(c, s) * 4 / n + 1e-9) }

    /** Overloaded on purpose: a limiter behind the band limit would put harmonics back outside it */
    @Test fun nothingOutsideTheCallBandEvenWhenItIsLoud() {
        val f = OutFilter(48000).also { o -> o.set(set(20f, 20000f).also { CableOut.fit(it, 1) }) }
        val x = FloatArray(96000) { i -> listOf(60.0, 500.0, 1500.0, 2500.0, 3300.0, 5000.0, 9000.0).sumOf { 0.4 * sin(2 * PI * it * i / 48000) }.toFloat() }
        for (i in 0 until x.size / 480) { val b = x.copyOfRange(i * 480, i * 480 + 480); f.process(b, 480); b.copyInto(x, i * 480) }
        for (inside in listOf(500.0, 1500.0, 2500.0)) assertTrue("$inside Hz ${at(x, inside)}", at(x, inside) > -30)
        for (outside in listOf(60.0, 3900.0, 4500.0, 5000.0, 7500.0, 9000.0, 12000.0)) assertTrue("$outside Hz ${at(x, outside)}", at(x, outside) < -75)
        assertTrue(x.drop(48000).maxOf { abs(it) } <= 0.56f)
    }

    /** The last step: a quiet cable, a clock that runs away and a button in the middle must not bring back what the filter took out */
    @Test fun levelAndTimingDontWidenTheBand() {
        val x = ShortArray(48000 * 3) { i -> (listOf(750.0, 1230.0, 1840.0).sumOf { 5000 * sin(2 * PI * it * i / 48000) }).toInt().toShort() }
        for (db in listOf(0f, -30f, -50f)) for (speed in listOf(1.0, 1 + CableFeed.MAX_DRIFT, 1 - CableFeed.MAX_DRIFT)) {
            val f = CableFeed(48000); val y = ArrayList<Float>(); val out = FloatArray(960); val g = Math.pow(10.0, db / 20.0).toFloat()
            for (i in 0 until x.size / 480) { val k = f.run(x.copyOfRange(i * 480, i * 480 + 480), 480, speed, g, out); for (j in 0 until k) y += out[j] }
            assertEquals(x.size / speed, y.size.toDouble(), 4.0)
            val z = y.toFloatArray(); val voice = at(z, 1230.0 * speed)
            assertEquals("level at $db dB", 20 * log10(5000 / 32768.0) + db, voice, 0.3)
            for (hz in listOf(60.0, 300.0, 500.0, 2300.0, 3000.0, 4100.0, 6000.0, 11000.0, 20000.0)) assertTrue("$db dB, speed $speed, $hz Hz: ${at(z, hz) - voice}", at(z, hz) - voice < -80)
        }
        val f = CableFeed(48000); val out = FloatArray(960); val b = ShortArray(480) { 20000 }
        f.run(b, 480, 1.0, 1f, out); assertTrue("starts softly", out[0] == 0f && (1 until 480).all { abs(out[it] - out[it - 1]) < 0.005f })
        repeat(3) { f.run(b, 480, 1.0, 1f, out) }; f.run(b, 480, 1.0, 0f, out); assertTrue("and stops softly", (1 until 480).all { abs(out[it] - out[it - 1]) < 0.003f })
        assertEquals(1.0, f.speed(1920.0, 1920), 0.0); assertEquals(1.0, f.speed(2200.0, 1920), 0.0); assertTrue(f.speed(3500.0, 1920) > 1.001); assertTrue(f.speed(500.0, 1920) < 0.999)
    }
}
