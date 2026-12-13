package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class OutFilterTest {
    private val SR = 48000; private val HOP = 480

    private fun gainDb(hp: Float, lp: Float, f: Float): Double {
        val o = OutFilter(SR).also { it.set(FxChain.neutral().also { p -> p[FxChain.P_OUT_HP] = hp; p[FxChain.P_OUT_LP] = lp }) }
        val x = FloatArray(SR) { sin(2 * PI * f * it / SR).toFloat() }
        var i = 0; while (i < x.size) { val b = x.copyOfRange(i, i + HOP); o.process(b, HOP); System.arraycopy(b, 0, x, i, HOP); i += HOP }
        var e = 0.0; for (k in SR / 2 until SR) e += x[k] * x[k]
        return 20 * log10(sqrt(e / (SR / 2)) * sqrt(2.0))
    }

    @Test fun phoneProfilesHaveTheirEdgesAndStopAboveThem() {
        for ((name, band) in OutFilter.PROFILES.drop(1)) {
            val (hp, lp) = band
            assertEquals("$name low edge", -3.0, gainDb(hp, lp, hp), 0.5)
            assertEquals("$name high edge", -3.0, gainDb(hp, lp, lp), 0.5)
            assertEquals("$name middle", 0.0, gainDb(hp, lp, 1000f), 0.3)
            assertTrue("$name octave above", gainDb(hp, lp, lp * 2) < -40)
            assertTrue("$name octave below", gainDb(hp, lp, hp / 2) < -20)
        }
    }

    @Test fun offIsBitExact() {
        val x = FloatArray(SR / 10) { (0.5 * sin(2 * PI * 5000.0 * it / SR)).toFloat() }
        val y = x.copyOf(); OutFilter(SR).also { it.set(FxChain.neutral()) }.process(y, y.size)
        assertArrayEquals(x, y, 0f)
    }
}
