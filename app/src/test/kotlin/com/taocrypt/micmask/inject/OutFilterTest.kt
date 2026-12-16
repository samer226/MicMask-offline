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
            assertEquals("$name middle", 0.0, gainDb(hp, lp, sqrt(hp * lp)), 1.0)   // the slopes of the narrow bands meet there
            assertTrue("$name octave above", gainDb(hp, lp, lp * 2) < -40)
            assertTrue("$name octave below", gainDb(hp, lp, hp / 2) < -20)
        }
    }

    private fun cut(hp: Float, lp: Float) = OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, hp, lp, false, true) }) }
    /** Live path: blocks of 10 ms → 16 bit */
    private fun live(o: OutFilter, x: FloatArray, n: Int = HOP, each: (Int) -> Unit = {}): FloatArray {
        val y = FloatArray(x.size); val b = FloatArray(n)
        for (i in 0..x.size - n step n) { each(i); System.arraycopy(x, i, b, 0, n); o.process(b, n); for (k in 0 until n) y[i + k] = o.pcm16(b[k]) / 32768f }
        return y
    }
    /** dBFS of everything in [x] from [from] on that lies below [lo] or above [hi] Hz, and of the strongest single bin there */
    private fun outside(x: FloatArray, from: Int, lo: Float, hi: Float): Pair<Double, Double> {
        val n = 65536; val re = DoubleArray(n) { i -> val t = 2 * PI * i / n   // Blackman-Harris: own leakage below −92 dB
            x[from + i] * (0.35875 - 0.48829 * kotlin.math.cos(t) + 0.14128 * kotlin.math.cos(2 * t) - 0.01168 * kotlin.math.cos(3 * t)) }
        val im = DoubleArray(n); micmask.core.Fft.fft(re, im)
        var e = 0.0; var pk = 0.0
        for (k in 0..n / 2) { val f = k * SR.toFloat() / n; if (f > lo - 4 && f < hi + 4) continue   // ±4 Hz: the window's own width
            val p = re[k] * re[k] + im[k] * im[k]; e += p; pk = maxOf(pk, p) }
        return 10 * log10(2 * e / n / n / 0.258 + 1e-30) to 10 * log10(4 * pk / n / n / 0.1287 + 1e-30)
    }

    @Test fun cutLeavesNothingOutsideTheBand() {
        val g = java.util.Random(1)
        for ((name, band) in OutFilter.PROFILES.drop(1)) {
            val (hp, lp) = band
            for (f in listOf(50f, hp / 2, hp - 20, hp, lp, lp + 20, lp * 2, 15000f)) {
                val y = live(cut(hp, lp), FloatArray(SR) { sin(2 * PI * f * it / SR).toFloat() })
                var e = 0.0; for (k in SR / 2 until SR) e += y[k] * y[k]
                // what remains is the in-band noise that replaces pure silence, about 1.5 LSB = −87 dBFS
                assertTrue("$name: full-scale $f Hz leaves ${10 * log10(e / (SR / 2))} dBFS", 10 * log10(e / (SR / 2)) < -84)
            }
            // full-band noise loud enough to clip on the way in
            val (all, bin) = outside(live(cut(hp, lp), FloatArray(SR * 2) { (g.nextGaussian() * 0.6).toFloat() }), SR / 2, hp, lp)
            assertTrue("$name: $all dBFS outside the band, strongest bin $bin", all < -90 && bin < -110)
            for (f in listOf(hp + 100, sqrt(hp * lp), lp - 100)) {
                val y = live(cut(hp, lp), FloatArray(SR) { (0.5 * sin(2 * PI * f * it / SR)).toFloat() })
                var e = 0.0; for (k in SR / 2 until SR) e += y[k] * y[k]
                assertEquals("$name keeps $f Hz (3 dB headroom)", 20 * log10(0.5 * 0.7 / sqrt(2.0)), 10 * log10(e / (SR / 2)), 0.2)
            }
        }
    }

    @Test fun cutNeverClipsAndSilenceIsNeverPureZero() {
        // hard-clipped tone in the middle of the band: the filter makes it higher than the input
        val y = live(cut(700f, 1900f), FloatArray(SR) { if (sin(2 * PI * 1000 * it / SR) > 0) 1f else -1f })
        assertTrue("peak ${y.max()}", y.max() in 0.8f..0.95f)
        val s = live(cut(1200f, 1800f), FloatArray(SR))
        var zeros = 0; var worst = 0; for (v in s.drop(SR / 4)) { zeros = if (v == 0f) zeros + 1 else 0; worst = maxOf(worst, zeros) }
        assertTrue("$worst zeros in a row", worst < SR / 100)
    }

    @Test fun movingTheBandWhileTalkingDoesNotClick() {
        val o = cut(700f, 1900f); val bands = listOf(700f to 1900f, 710f to 1900f, 720f to 1900f, 730f to 1800f)
        val y = live(o, FloatArray(SR) { (0.5 * sin(2 * PI * 1200 * it / SR)).toFloat() }) { i ->
            bands.getOrNull((i - SR / 2) / HOP)?.let { (h, l) -> if (i >= SR / 2) o.set(FxChain.neutral().also { p -> OutFilter.put(p, h, l, false, true) }) } }
        var step = 0f; for (k in SR / 4 until SR) step = maxOf(step, kotlin.math.abs(y[k] - y[k - 1]))
        assertTrue("largest step $step", step < 0.35f * 2 * PI.toFloat() * 1200 / SR * 1.05f)
    }

    @Test fun wholeRecordingsKeepTheirLengthTimingAndEnd() {
        val x = FloatArray(SR) { (0.8 * sin(2 * PI * 1200 * it / SR)).toFloat() }
        val y = cut(700f, 1900f).offline(x)
        assertEquals(x.size, y.size)
        for (k in SR / 10 until SR * 9 / 10) assertEquals(x[k], y[k], 0.01f)
        assertTrue("end kept", y.drop(SR - SR / 100).max() > 0.3f)
        val off = OutFilter(SR).also { it.set(FxChain.neutral()) }
        assertArrayEquals(x, off.offline(x), 0f)
    }

    @Test fun mainsHumIsRemovedTheVoiceIsNot() {
        fun level(f: Float, hum: Boolean): Double {
            val o = OutFilter(SR).also { it.set(FxChain.neutral().also { p -> p[FxChain.P_HUM] = if (hum) 1f else 0f }) }
            val x = FloatArray(SR * 2) { sin(2 * PI * f * it / SR).toFloat() }
            var i = 0; while (i < x.size) { val b = x.copyOfRange(i, i + HOP); o.process(b, HOP); System.arraycopy(b, 0, x, i, HOP); i += HOP }
            var e = 0.0; for (k in SR until 2 * SR) e += x[k] * x[k]
            return 20 * log10(sqrt(e / SR) * sqrt(2.0))
        }
        // the grid drifts by about ±0.2 Hz: still well inside the notch
        for (f in listOf(50f, 50.2f, 60f, 59.8f, 100.3f, 120f, 150f, 180.4f)) assertTrue("hum $f Hz: ${level(f, true)} dB", level(f, true) < -20)
        // tones between the notches lose at most ~2 dB (135 Hz, between 120 and 150), higher ones nothing
        for (f in listOf(85f, 135f, 220f, 330f, 1000f)) assertTrue("voice $f Hz: ${level(f, true)} dB", level(f, true) > -3.0)
        assertTrue(level(330f, true) > -0.5 && level(1000f, true) > -0.1)
        assertEquals(0.0, level(50f, false), 0.1)
    }

    @Test fun offIsBitExact() {
        val x = FloatArray(SR / 10) { (0.5 * sin(2 * PI * 5000.0 * it / SR)).toFloat() }
        val y = x.copyOf(); OutFilter(SR).also { it.set(FxChain.neutral()) }.process(y, y.size)
        assertArrayEquals(x, y, 0f)
    }
}
