package micmask.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Pitch shift after MeanVC2 (SOLA delay line). JVM only, no Android / tr() */
class SolaPitchShifterTest {
    private val sr = 48000

    private fun sine(f: Double, seconds: Double, amp: Float = 0.5f) = FloatArray((sr * seconds).toInt()) { (amp * sin(2 * PI * f * it / sr)).toFloat() }

    /** fed in blocks of 20 ms (about what MeanVc2Live pulls at a time) */
    private fun run(p: SolaPitchShifter, x: FloatArray, block: Int = 960): FloatArray {
        val out = FloatArray(x.size); var i = 0
        while (i < x.size) { val n = minOf(block, x.size - i); p.process(x.copyOfRange(i, i + n)).copyInto(out, i); i += n }
        return out
    }

    /** Goertzel sweep, returns the frequency with the most energy within [lo, hi] Hz (steps of 1 Hz) */
    private fun peakHz(x: FloatArray, lo: Int, hi: Int): Int {
        var best = lo; var bestP = -1.0
        for (f in lo..hi) {
            val w = 2 * PI * f / sr; val c = 2 * cos(w)
            var s1 = 0.0; var s2 = 0.0
            for (i in x.indices) {
                val win = 0.5 - 0.5 * cos(2 * PI * i / (x.size - 1))
                val s0 = x[i] * win + c * s1 - s2; s2 = s1; s1 = s0
            }
            val p = s1 * s1 + s2 * s2 - c * s1 * s2
            if (p > bestP) { bestP = p; best = f }
        }
        return best
    }

    private fun rms(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    @Test fun up12_440_to_880() {
        val p = SolaPitchShifter(sr); p.setSemis(12f)
        val y = run(p, sine(440.0, 2.0))
        val seg = y.copyOfRange(sr / 2, sr / 2 + sr)      // skip the fade-in at the start
        val f = peakHz(seg, 100, 2000)
        println("SOLA +12: main frequency $f Hz, ${p.jumps} jumps, delay range ${p.delayRangeMs()} ms, mean ${"%.1f".format(p.takeMeanDelayMs())} ms, RMS ${"%.3f".format(rms(seg))}")
        assertTrue("+12 semitones: the main frequency should be about 880 Hz, it is $f", f in 870..890)
        assertTrue("the loudness must not collapse", rms(seg) > 0.25)
    }

    @Test fun down12_440_to_220() {
        val p = SolaPitchShifter(sr); p.setSemis(-12f)
        val y = run(p, sine(440.0, 2.0))
        val seg = y.copyOfRange(sr / 2, sr / 2 + sr)
        val f = peakHz(seg, 100, 2000)
        println("SOLA -12: main frequency $f Hz, ${p.jumps} jumps, delay range ${p.delayRangeMs()} ms, mean ${"%.1f".format(p.takeMeanDelayMs())} ms, RMS ${"%.3f".format(rms(seg))}")
        assertTrue("-12 semitones: the main frequency should be about 220 Hz, it is $f", f in 215..225)
        assertTrue("the loudness must not collapse", rms(seg) > 0.25)
    }

    @Test fun zero_is_bypass() {
        val p = SolaPitchShifter(sr); p.setSemis(0f)
        val x = sine(440.0, 1.0)
        val y = run(p, x)
        assertArrayEquals(x, y, 0f)
        assertEquals(0f, p.delayRangeMs().second, 0f)
    }

    @Test fun back_to_zero_ends_in_bypass() {
        val p = SolaPitchShifter(sr); p.setSemis(5f)
        run(p, sine(440.0, 0.5))
        p.setSemis(0f)
        run(p, sine(440.0, 0.1))              // fade out into the original
        val x = sine(300.0, 0.2)
        assertArrayEquals(x, p.process(x), 0f)
    }

    @Test fun small_shifts_and_extremes() {
        for (s in listOf(1f, -1f, 3f, 7f, -7f, 19f, 24f, -24f)) {
            val p = SolaPitchShifter(sr); p.setSemis(s)
            val y = run(p, sine(440.0, 1.5))
            val seg = y.copyOfRange(sr / 2, sr / 2 + sr / 2)
            val want = 440.0 * Math.pow(2.0, s / 12.0)
            val f = peakHz(seg, 80, 2000)
            val (lo, hi) = p.delayRangeMs()
            println("SOLA ${s} semitones: expected ${"%.0f".format(want)} Hz, measured $f Hz, delay ${"%.1f".format(lo)}–${"%.1f".format(hi)} ms, mean ${"%.1f".format(p.takeMeanDelayMs())} ms")
            assertTrue("$s semitones: the main frequency is too far off: $f vs $want", kotlin.math.abs(f - want) / want < 0.03)
            assertTrue("$s semitones: the largest delay should be ≤ 40 ms, it is $hi", hi <= 40f)
        }
    }
}
