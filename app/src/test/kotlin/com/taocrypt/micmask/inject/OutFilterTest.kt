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

    private fun notched(hp: Float, lp: Float, cut: Boolean, vararg n: Pair<Float, Float>) =
        OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, hp, lp, false, cut, n.toList()) }) }
    private fun level(o: OutFilter, f: Float): Double { val y = live(o, FloatArray(SR) { (0.5 * sin(2 * PI * f * it / SR)).toFloat() })
        var e = 0.0; for (k in SR / 2 until SR) e += y[k] * y[k]; return 10 * log10(e / (SR / 2)) }
    private val full = 20 * log10(0.5 * 0.7 / sqrt(2.0))

    @Test fun notchesRemoveTheirRangeAndLeaveTheRestOfTheBand() {
        // 1100–1200 and the single frequency 1400 Hz out of 1000–1500, with and without "remove everything outside the band", and without any band
        for ((hp, lp, cut) in listOf(Triple(1000f, 1500f, true), Triple(1000f, 1500f, false), Triple(20f, 20000f, false))) {
            fun o() = notched(hp, lp, cut, 1100f to 1200f, 1400f to 1400f)
            val name = "$hp–$lp cut=$cut"
            for (f in listOf(1100f, 1125f, 1150f, 1200f, 1400f)) assertTrue("$name: $f Hz leaves ${level(o(), f)} dBFS", level(o(), f) < -84)
            if (hp < 25f) for (f in listOf(100f, 1050f, 1250f, 1300f, 1350f, 1450f, 9000f)) assertEquals("$name keeps $f Hz", full, level(o(), f), 0.1)
            else {   // a notch removes everything outside the band as well, even with that switch off
                for (f in listOf(1050f, 1250f, 1350f, 1450f)) assertEquals("$name keeps $f Hz", full, level(o(), f), 0.2)
                for (f in listOf(50f, 500f, 980f, 1000f, 1500f, 1520f, 3000f, 15000f)) assertTrue("$name: $f Hz leaves ${level(o(), f)} dBFS", level(o(), f) < -84)
            }
            // loud noise: not one bin inside the hole stands out of the 16-bit rounding error
            val g = java.util.Random(2); val y = live(o(), FloatArray(SR * 2) { (g.nextGaussian() * 0.6).toFloat() })
            val n = 65536; val re = DoubleArray(n) { i -> val t = 2 * PI * i / n
                y[SR / 2 + i] * (0.35875 - 0.48829 * kotlin.math.cos(t) + 0.14128 * kotlin.math.cos(2 * t) - 0.01168 * kotlin.math.cos(3 * t)) }
            val im = DoubleArray(n); micmask.core.Fft.fft(re, im)
            val worst = (0..n / 2).filter { it * SR.toFloat() / n in 1104f..1196f }.maxOf { 10 * log10(4 * (re[it] * re[it] + im[it] * im[it]) / n / n / 0.1287 + 1e-30) }
            assertTrue("$name: strongest bin in the notch $worst dBFS", worst < -110)
        }
    }

    @Test fun notchesCanBeMovedWhileTalkingAndCanEmptyTheBand() {
        val steps = listOf(1100f to 1200f, 1090f to 1200f, 1080f to 1180f, 1060f to 1100f); val o = notched(800f, 1500f, true, steps[0])
        val y = live(o, FloatArray(SR) { (0.5 * sin(2 * PI * 1300 * it / SR)).toFloat() }) { i ->
            if (i >= SR / 2) steps.getOrNull((i - SR / 2) / HOP)?.let { s -> o.set(FxChain.neutral().also { p -> OutFilter.put(p, 800f, 1500f, false, true, listOf(s)) }) } }
        var step = 0f; for (k in SR / 4 until SR) step = maxOf(step, kotlin.math.abs(y[k] - y[k - 1]))
        assertTrue("largest step $step", step < 0.35f * 2 * PI.toFloat() * 1300 / SR * 1.05f)
        // nothing left, overlapping and out-of-band notches: silence, never NaN
        val s = live(notched(800f, 1500f, true, 700f to 1200f, 1100f to 1600f, 5000f to 6000f), FloatArray(SR) { sin(2 * PI * 1150 * it / SR).toFloat() })
        assertTrue(s.all { kotlin.math.abs(it) < 1e-3f })
        assertEquals(0f, OutFilter.left(800f, 1500f, listOf(700f to 1200f, 1100f to 1600f)), 0f)
        assertEquals(220f, OutFilter.left(1000f, 1500f, listOf(1100f to 1200f)), 1f)
        // a whole recording keeps its length and timing with the longer filter too
        val x = FloatArray(SR) { (0.6 * sin(2 * PI * 1300 * it / SR)).toFloat() }; val r = notched(800f, 1500f, true, 1100f to 1200f).offline(x)
        assertEquals(x.size, r.size); for (k in SR / 5 until SR * 4 / 5) assertEquals(x[k], r[k], 0.01f)
    }

    @Test fun savedNotchesSurviveAndJunkIsDropped() {
        assertEquals(listOf(1100f to 1200f, 1400f to 1400f), OutFilter.notches("1100.0,1200.0,1400.0,1400.0"))
        for (junk in listOf(null, "", "x", "1100", "1200,1100", "5,10", "NaN,NaN")) assertEquals("$junk", emptyList<Any>(), OutFilter.notches(junk))
        assertEquals(FxChain.NOTCHES, OutFilter.notches((1..9).joinToString(",") { "${it}00,${it}50" }).size)
    }

    @Test fun cutNeverClipsAndSilenceIsNeverPureZero() {
        // hard-clipped tone in the middle of the band: the filter makes it higher than the input
        val y = live(cut(700f, 1900f), FloatArray(SR) { if (sin(2 * PI * 1000 * it / SR) > 0) 1f else -1f })
        assertTrue("peak ${y.max()}", y.max() in 0.3f..0.95f)
        // badly overdriven syllables with abrupt starts, through a wide band with a big notch: clipping would fill the notch again
        val g = java.util.Random(3); val z = FloatArray(SR * 2) { i -> if (i / (SR / 10) % 3 == 0) 0f else (30 * (sin(2 * PI * 170 * i / SR) + sin(2 * PI * 850 * i / SR) + 0.3 * g.nextGaussian())).toFloat() }
        val w = live(notched(300f, 3400f, false, 1000f to 1500f), z); assertTrue("peak ${w.maxOf { kotlin.math.abs(it) }}", w.all { kotlin.math.abs(it) < 0.99f })
        val (_, out) = outside(w, SR / 2, 300f, 3400f); assertTrue("strongest bin outside $out", out < -110)
        val s = live(cut(1200f, 1800f), FloatArray(SR))
        var zeros = 0; var worst = 0; for (v in s.drop(SR / 4)) { zeros = if (v == 0f) zeros + 1 else 0; worst = maxOf(worst, zeros) }
        assertTrue("$worst zeros in a row", worst < SR / 100)
    }

    private fun capped(db: Float, hp: Float = 20f, lp: Float = 20000f, cut: Boolean = false, vararg n: Pair<Float, Float>) =
        OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, hp, lp, false, cut, n.toList(), db) }) }

    @Test fun eightBitsHave255StepsAndStayInsideTheBandAndUnderTheCeiling() {
        fun eight(hp: Float = 20f, lp: Float = 20000f, cut: Boolean = false, db: Float = 0f) = OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, hp, lp, false, cut, max = db, bits = 8) }) }
        val x = FloatArray(SR * 3) { (0.7 * sin(2 * PI * 1003 * it / SR)).toFloat() }
        val y = live(eight(), x)
        // silence carries ±2 of 32768 instead of pure 0, everything else sits on a step
        assertTrue(y.all { val v = Math.round(it * 32768f); v % 256 == 0 || kotlin.math.abs(v) <= 2 }); assertTrue(y.map { Math.round(it * 128f) }.toSet().size in 100..255)
        for (i in y.indices) assertEquals(x[i], y[i], 0.5f / 128 + 1e-4f)
        assertTrue("wild input stays in range", live(eight(), FloatArray(SR) { if (it % 2 == 0) 9f else -9f }).all { kotlin.math.abs(it) <= 127f / 128 })
        assertTrue("ceiling", live(eight(db = -20f), x).all { kotlin.math.abs(it) <= 0.1f })
        val (sum, _) = outside(live(eight(700f, 1900f, true), x), SR, 700f, 1900f); assertTrue("outside the band $sum dB", sum < -80)
        val whole = eight().offline(x); for (i in whole.indices) { assertEquals(x[i], whole[i], 0.5f / 128 + 1e-4f); assertEquals(Math.round(whole[i] * 128f) / 128f, whole[i], 0f) }
    }

    @Test fun nothingGoesOutLouderThanTheCeiling() {
        val g = java.util.Random(4)
        // overdriven syllables, single clicks in silence, noise bursts, full-scale square wave, loud rumble
        val nasty = listOf<(Int) -> Float>({ i -> if (i / (SR / 10) % 3 == 0) 0f else (30 * (sin(2 * PI * 170 * i / SR) + sin(2 * PI * 850 * i / SR) + 0.3 * g.nextGaussian())).toFloat() },
            { i -> if (i % 7001 == 0) 1f else 0f }, { i -> if (i / 3000 % 2 == 0) 0.02f * g.nextGaussian().toFloat() else g.nextGaussian().toFloat() },
            { i -> if (sin(2 * PI * 1000 * i / SR) > 0) 1f else -1f }, { i -> (0.9 * sin(2 * PI * 40 * i / SR) + 0.3 * sin(2 * PI * 1300 * i / SR)).toFloat() })
        for (db in listOf(-3f, -10f, -30f)) for ((k, f) in nasty.withIndex()) { val x = FloatArray(SR * 2) { f(it) }; val top = Math.pow(10.0, db / 20.0).toFloat()
            for ((name, o) in listOf("no filter" to capped(db), "phone" to capped(db, 300f, 3400f), "wall" to capped(db, 1000f, 1500f, true), "notch" to capped(db, 300f, 3400f, false, 1000f to 1500f), "notch only" to capped(db, 20f, 20000f, false, 1100f to 1200f))) {
                val b = FloatArray(HOP); var pk = 0f; val y = FloatArray(x.size)   // before the 16-bit clamp: the limiter itself has to keep the promise, or notches fill up again
                for (i in 0..x.size - HOP step HOP) { System.arraycopy(x, i, b, 0, HOP); o.process(b, HOP)
                    for (j in 0 until HOP) { pk = maxOf(pk, kotlin.math.abs(b[j]) * if (name in listOf("no filter", "phone")) 1f else 0.7f); y[i + j] = o.pcm16(b[j]) / 32768f } }
                assertTrue("$name, $db dB, signal $k: peak ${20 * log10(pk)}", pk <= top * 1.0001f + 1f / 32768 && y.all { kotlin.math.abs(it) <= top + 3f / 32768 })
                o.reset(); assertTrue("$name, $db dB, signal $k: whole recording", o.offline(x).all { kotlin.math.abs(it) <= top * 1.0001f })
                if (name == "notch" && k == 0) { val (_, out) = outside(y, SR / 2, 300f, 3400f); assertTrue("strongest bin outside $out", out < -110) }
            } }
        assertTrue("uses the room it has", live(capped(-10f), FloatArray(SR) { sin(2 * PI * 300 * it / SR).toFloat() }).drop(SR / 2).max() > 0.30f)
    }

    @Test fun normalizerAndCompressorEvenOutLoudnessAndStayUnderTheCeiling() {
        fun set(norm: Int, comp: Float, db: Float = 0f, cut: Boolean = false) = OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, if (cut) 700f else 20f, if (cut) 1900f else 20000f, false, cut, emptyList(), db, norm, comp) }) }
        // syllables of 0.2 s with pauses; background at −70 dBFS; the second half is 18 dB louder than the first
        val g = java.util.Random(5); val x = FloatArray(SR * 16) { i -> val a = if (i % (SR * 3 / 10) < SR / 5) (if (i < SR * 8) 0.02 else 0.16) else 0.0
            (a * sin(2 * PI * 1000 * i / SR) + 0.0003 * g.nextGaussian()).toFloat() }
        fun db(y: FloatArray, a: Double, b: Double): Double { var e = 0.0; var n = 0; for (i in (a * SR).toInt() until (b * SR).toInt()) if (i % (SR * 3 / 10) in SR / 20..SR * 3 / 20) { e += y[i] * y[i]; n++ }; return 10 * log10(e / n) }
        fun step(y: FloatArray) = db(y, 14.0, 16.0) - db(y, 6.0, 8.0)
        assertEquals(18.0, step(x), 0.3)
        val gentle = live(set(1, 0f), x); val strong = live(set(2, 0f), x); val comp = live(set(0, 1f), x)
        println("step 18 dB → gentle %.1f, strong %.1f, compressor %.1f; levels %.1f %.1f %.1f".format(step(gentle), step(strong), step(comp), db(gentle, 14.0, 16.0), db(strong, 14.0, 16.0), db(comp, 14.0, 16.0)))
        for ((y, off) in listOf(gentle to 3.5, strong to 1.0)) { assertTrue(kotlin.math.abs(step(y)) < off); assertEquals(-26.0, db(y, 14.0, 16.0), off) }
        assertTrue("strong is there within half a second", kotlin.math.abs(db(strong, 8.6, 9.2) + 26) < 2.5 && db(gentle, 8.6, 9.2) > -18)
        assertTrue("compressor ${step(comp)}", step(comp) < 9)
        // pauses: the background follows the gain of the speech and no more
        var e = 0.0; var n = 0; for (i in SR * 6 until SR * 8) if (i % (SR * 3 / 10) > SR / 4) { e += strong[i] * strong[i]; n++ }
        assertTrue("background ${10 * log10(e / n)}", 10 * log10(e / n) < -70 + 18)
        // never over the ceiling, in front of the wall either, however loud it gets in
        val loud = FloatArray(SR * 3) { i -> if (i / 9000 % 2 == 0) 0.001f * g.nextGaussian().toFloat() else (3 * g.nextGaussian()).toFloat() }
        for (cut in listOf(false, true)) for (m in listOf(0f, -10f, -25f)) for ((no, co) in listOf(2 to 1f, 1 to 0f, 0 to 1f)) { val o = set(no, co, m, cut); val b = FloatArray(HOP); var pk = 0f
            for (i in 0..loud.size - HOP step HOP) { System.arraycopy(loud, i, b, 0, HOP); o.process(b, HOP); pk = maxOf(pk, b.maxOf { kotlin.math.abs(it) } * if (cut) 0.7f else 1f) }
            assertTrue("norm $no comp $co max $m cut $cut: ${20 * log10(pk)}", pk <= Math.pow(10.0, m / 20.0) * 1.0001 + 1.0 / 32768) }
        // pure silence stays silent
        assertTrue(live(set(2, 1f, -10f), FloatArray(SR)).all { kotlin.math.abs(it) < 1e-3f })
    }

    @Test fun quietSpeechPassesTheCeilingUnchangedAndLoudSoundDoesNotDistort() {
        val x = FloatArray(SR) { (0.2 * sin(2 * PI * 440 * it / SR)).toFloat() }
        val y = capped(-10f).offline(x); assertEquals(x.size, y.size); for (i in x.indices) assertEquals(x[i], y[i], 1e-5f)
        // a steady loud tone stays a pure tone: what is left next to it
        val z = live(capped(-20f), FloatArray(SR * 2) { (0.9 * sin(2 * PI * 440 * it / SR)).toFloat() }); var re = 0.0; var im = 0.0; var e = 0.0
        for (i in SR until 2 * SR) { re += z[i] * sin(2 * PI * 440 * i / SR); im += z[i] * kotlin.math.cos(2 * PI * 440 * i / SR); e += z[i] * z[i] }
        val rest = 10 * log10((e / SR - 2 * (re * re + im * im) / SR / SR) / (e / SR)); assertTrue("distortion $rest dB", rest < -50)
        // rumble outside the band does not push the voice inside down
        fun voice(rumble: Double): Double { val w = live(capped(-15f, 700f, 1900f, true), FloatArray(SR * 2) { (rumble * sin(2 * PI * 50 * it / SR) + 0.05 * sin(2 * PI * 1200 * it / SR)).toFloat() })
            var s = 0.0; for (i in SR until 2 * SR) s += w[i] * w[i]; return 10 * log10(s / SR) }
        assertEquals(voice(0.0), voice(0.9), 0.1)
    }

    /** 0.25 s each of a, i, u, e, gliding 50 ms into the next one; [f0] Hz. Returns the sound and F1–F4 at any sample */
    private fun vowels(f0: Double, secs: Int = 2): Pair<FloatArray, (Int) -> DoubleArray> {
        val v = listOf(doubleArrayOf(700.0, 1200.0, 2600.0, 3600.0), doubleArrayOf(300.0, 2300.0, 3000.0, 3700.0), doubleArrayOf(320.0, 850.0, 2300.0, 3400.0), doubleArrayOf(500.0, 1800.0, 2550.0, 3500.0))
        val len = SR / 4; val glide = SR / 20
        val at = { i: Int -> val a = v[i / len % 4]; val b = v[(i / len + 1) % 4]; val t = ((i % len - (len - glide)).toDouble() / glide).coerceAtLeast(0.0); DoubleArray(4) { a[it] + (b[it] - a[it]) * t } }
        val z = Array(4) { DoubleArray(2) }; var ph = 0.0; var src = 0.0
        val x = FloatArray(SR * secs) { i ->
            ph += f0 / SR; var s = 0.0; if (ph >= 1) { ph -= 1; s = 1.0 }
            src = src * 0.97 + s; s = src
            for ((k, f) in at(i).withIndex()) { val r = kotlin.math.exp(-PI * (60 + 30 * k) / SR); val c = 2 * r * kotlin.math.cos(2 * PI * f / SR)
                val y = s * (1 - c + r * r) + c * z[k][0] - r * r * z[k][1]; z[k][1] = z[k][0]; z[k][0] = y; s = y }
            s.toFloat() }
        val pk = x.maxOf { kotlin.math.abs(it) }; for (i in x.indices) x[i] *= 0.5f / pk
        return x to at
    }
    /** Kaiser window whose own leakage stays below −150 dB: F4 lies up to 60 dB under F1, so a common window would show F1 in its place */
    private val sharp = DoubleArray(4096) { fun i0(x: Double): Double { var s = 1.0; var t = 1.0; var k = 1; while (t > s * 1e-17) { t *= (x / 2 / k) * (x / 2 / k); s += t; k++ }; return s }
        val r = (it - 2047.5) / 2047.5; i0(16 * sqrt(1 - r * r)) / i0(16.0) }
    /** dB of [x] within 80 Hz of [f], 4096 samples around [mid] */
    private fun near(x: FloatArray, mid: Int, f: Double): Double {
        val re = DoubleArray(8192) { if (it < 4096) x[mid - 2048 + it] * sharp[it] else 0.0 }; val im = DoubleArray(8192); micmask.core.Fft.fft(re, im)
        var e = 1e-30; for (k in 0..4096) if (kotlin.math.abs(k * SR / 8192.0 - f) < 80) e += re[k] * re[k] + im[k] * im[k]
        return 10 * log10(e)
    }
    private val AUTO = OutFilter.Formants.AUTO
    private fun only(f: OutFilter.Formants, vararg n: Pair<Float, Float>) = OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, 20f, 20000f, false, false, n.toList(), fmt = f) }) }

    @Test fun formantsThatAreOffAreGoneAndTheOthersStay() {
        // every formant off alone, every one on alone, one with a notch (the slower wall: the holes have to wait longer for the sound)
        val jobs = listOf(110.0, 210.0).flatMap { f0 -> val v = vowels(f0); listOf(1, 2, 4, 8, 14, 13, 11, 7, -10).map { v to it } }
        val bad = jobs.parallelStream().map { (v, off) -> val (x, at) = v; val drop = kotlin.math.abs(off)
            val y = only(OutFilter.Formants(drop), *(if (off < 0) arrayOf(5000f to 5100f) else emptyArray())).offline(x)
            val gone = ArrayList<Double>(); val kept = ArrayList<Double>()
            for (mid in SR / 2 until x.size - SR / 10 step SR / 100) { val len = SR / 4; if (mid % len !in 2048..len - SR / 20 - 2048) continue   // the steady part of each vowel
                for (k in 0..3) { val f = at(mid)[k]; (if (drop shr k and 1 == 1) gone else kept) += near(y, mid, f) - near(x, mid, f) } }
            kept.sort(); println("off $off: gone %.0f dB, kept median %.1f, worst %.1f dB".format(gone.max(), kept[kept.size / 2], kept[0]))
            // a kept formant loses some dB for the moment right after a glide: the hole beside it stays wide until the formant that is off has surely left
            if (gone.max() < -75 && kept[0] > -12 && kept[kept.size / 2] > -0.5) null else "off $off: gone ${gone.max()}, kept ${kept[0]}" }.toList().filterNotNull()
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun onlyTheChosenRangesGoThrough() {
        // F1 in 300–800 Hz, F2 in 1200–2000 Hz, nothing else
        val f = OutFilter.Formants(12, listOf(300f to 800f, 1200f to 2000f, AUTO, AUTO))
        for (hz in listOf(400f, 550f, 700f, 1300f, 1600f)) assertEquals("$hz Hz stays", full, level(only(f), hz), 0.3)
        for (hz in listOf(50f, 200f, 300f, 800f, 1000f, 1200f, 4000f, 12000f)) assertTrue("$hz Hz leaves ${level(only(f), hz)} dBFS", level(only(f), hz) < -84)
        // all on, one with its own range: only the gap beside it goes; a formant that is off stays out of another one's range
        val one = DoubleArray(4) { doubleArrayOf(500.0, 1500.0, 2600.0, 3800.0)[it] }
        assertEquals(listOf(0f to 300f, 700f to 866f), OutFilter.Formants(0, listOf(300f to 700f, AUTO, AUTO, AUTO)).holes(one).map { it.first to Math.floor(it.second.toDouble()).toFloat() })
        assertTrue(OutFilter.Formants(14, listOf(300f to 3000f, AUTO, AUTO, AUTO)).holes(one).any { it.first < 900f && it.second > 1900f })
        // a formant that is off, with its own range: all of that range is gone all the time, wherever the formant is
        val cut = OutFilter.Formants(2, listOf(AUTO, 900f to 2500f, AUTO, AUTO))
        for (hz in listOf(900f, 1000f, 1700f, 2400f, 2500f)) assertTrue("$hz Hz leaves ${level(only(cut), hz)} dBFS", level(only(cut), hz) < -84)
        val (v, _) = vowels(120.0); val z = live(only(cut), v); val seg = DoubleArray(65536) { i -> val t = 2 * PI * i / 65536; z[SR / 4 + i] * (0.35875 - 0.48829 * kotlin.math.cos(t) + 0.14128 * kotlin.math.cos(2 * t) - 0.01168 * kotlin.math.cos(3 * t)) }
        val im = DoubleArray(65536); micmask.core.Fft.fft(seg, im)
        val top = (0..32768).filter { it * SR / 65536.0 in 904.0..2496.0 }.maxOf { 10 * log10(4 * (seg[it] * seg[it] + im[it] * im[it]) / 65536 / 65536 / 0.1287 + 1e-30) }; assertTrue("strongest bin of the voice in there $top dBFS", top < -105)
        // loud noise: not one bin outside the ranges stands out
        val g = java.util.Random(6); val y = live(only(f), FloatArray(SR * 2) { (g.nextGaussian() * 0.6).toFloat() })
        val (_, bin) = outside(y, SR / 2, 300f, 2000f); assertTrue("strongest bin outside $bin", bin < -110)
        // all off: silence; blocks of any size
        for (n in listOf(HOP, 100, 1000)) assertTrue(live(only(OutFilter.Formants(15)), FloatArray(SR) { sin(2 * PI * 700 * it / SR).toFloat() }, n).all { kotlin.math.abs(it) < 1e-3f })
        val (x, _) = vowels(130.0, 1); val ten = only(f); val odd = only(f); val u = live(ten, x); val w = live(odd, x, 170)
        var d = 0.0; var e = 0.0; for (i in 0 until SR - 1000) { d += (u[i] - w[i]).let { it * it }; e += u[i] * u[i] }   // only the crossfades get shorter
        assertTrue("${10 * log10(d / e)} dB", d < e * 0.003)
    }

    @Test fun switchingFormantsWhileTalkingDoesNotClick() {
        val steps = listOf(0, 1, 5, 2, 0).map { OutFilter.Formants(it) } + OutFilter.Formants(8, listOf(300f to 800f, AUTO, AUTO, AUTO)); val o = only(steps[0])
        val y = live(o, FloatArray(SR * 2) { (0.5 * sin(2 * PI * 600 * it / SR)).toFloat() }) { i -> if (i % (SR / 4) == 0) steps.getOrNull(i / (SR / 4))?.let { f -> o.set(FxChain.neutral().also { p -> OutFilter.put(p, 20f, 20000f, false, false, fmt = f) }) } }
        // from the first one on the same wall stays in use
        var step = 0f; for (k in SR / 2 until SR) step = maxOf(step, kotlin.math.abs(y[k] - y[k - 1])); assertTrue("largest step $step", step < 0.35f * 2 * PI.toFloat() * 600 / SR * 1.1f)
    }

    @Test fun formantChoiceSurvivesSavingAndJunkIsHarmless() {
        val f = OutFilter.Formants(5, listOf(AUTO, 900f to 2200f, AUTO, 3000f to 8000f)); val p = FxChain.neutral().also { OutFilter.put(it, 20f, 20000f, false, false, fmt = f) }
        assertEquals(f, OutFilter.Formants.of(f.toArray().joinToString(","))); assertEquals(f, OutFilter.Formants.inside(FxSpec.sanitize(p)))
        assertTrue(f.mark.isNotEmpty() && OutFilter.Formants().mark.isEmpty() && f.mark != f.copy(off = 4).mark)
        for (junk in listOf(null, "", "x", "1,2", "0,NaN,NaN,0,0,0,0,0,0", "0,800,300,0,0,0,0,0,0", "0,300,350,0,0,0,0,0,0")) assertTrue("$junk", OutFilter.Formants.of(junk).all)
    }

    @Test fun movingTheBandWhileTalkingDoesNotClick() {
        val o = cut(700f, 1900f); val bands = listOf(700f to 1900f, 710f to 1900f, 720f to 1900f, 730f to 1800f)
        val y = live(o, FloatArray(SR) { (0.5 * sin(2 * PI * 1200 * it / SR)).toFloat() }) { i ->
            bands.getOrNull((i - SR / 2) / HOP)?.let { (h, l) -> if (i >= SR / 2) o.set(FxChain.neutral().also { p -> OutFilter.put(p, h, l, false, true) }) } }
        var step = 0f; for (k in SR / 4 until SR) step = maxOf(step, kotlin.math.abs(y[k] - y[k - 1]))
        assertTrue("largest step $step", step < 0.35f * 2 * PI.toFloat() * 1200 / SR * 1.05f)
    }

    @Test fun wholeRecordingsKeepTheirLengthTimingAndEnd() {
        val x = FloatArray(SR) { (0.6 * sin(2 * PI * 1200 * it / SR)).toFloat() }   // steady tones above about 0.63 meet the limiter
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
