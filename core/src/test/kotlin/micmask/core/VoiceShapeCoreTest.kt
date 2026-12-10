package micmask.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-formant shaping, whisper, pitch tracker and time stretch (pure JVM) */
class VoiceShapeCoreTest {
    private val sr = 48000

    private fun formantEnv(f: Double): Double {
        fun res(fc: Double, bw: Double) = 1.0 / hypot((f * f - fc * fc) / (fc * fc), f * bw / (fc * fc))
        return (res(600.0, 80.0) + 0.6 * res(1500.0, 100.0) + 0.35 * res(2600.0, 140.0)) * exp(-f / 4000.0)
    }

    private fun vowel(f0: Double, seconds: Double, seed: Long = 1): FloatArray {
        val n = (sr * seconds).toInt(); val r = java.util.Random(seed); val y = DoubleArray(n)
        var h = 1
        while (h * f0 < sr / 2 - 200) {
            val f = h * f0; val a = formantEnv(f); val ph = r.nextDouble() * 2 * PI; val w = 2 * PI * f / sr
            for (i in 0 until n) y[i] += a * cos(w * i + ph)
            h++
        }
        val mx = y.maxOf { abs(it) }
        return FloatArray(n) { (y[it] / mx * 0.5).toFloat() }
    }

    private fun run(s: FormantEnvShifter, x: FloatArray, block: Int = 480): FloatArray {
        val y = x.copyOf(); var i = 0
        while (i < y.size) { val n = minOf(block, y.size - i); s.process(y, i, n); i += n }
        return y
    }

    private fun amp(x: FloatArray, from: Int, len: Int, f: Double): Double {
        var re = 0.0; var im = 0.0; val w = 2 * PI * f / sr
        for (i in 0 until len) { val v = x[from + i] * (0.5 - 0.5 * cos(2 * PI * i / len)); re += v * cos(w * i); im -= v * sin(w * i) }
        return hypot(re, im)
    }

    /** Smoothed spectral peak (Hz) of [x] in [lo, hi], sampled on the harmonics of f0 */
    private fun peak(x: FloatArray, f0: Double, lo: Double, hi: Double): Double {
        val from = x.size / 2; val len = 9600
        var best = lo; var bv = -1.0; var h = 1
        while (h * f0 <= hi) { val f = h * f0; if (f >= lo) { val a = amp(x, from, len, f); if (a > bv) { bv = a; best = f } }; h++ }
        return best
    }

    private fun bandEnergy(x: FloatArray, f0: Double, lo: Double, hi: Double): Double {
        val from = x.size / 2; var e = 0.0; var h = 1
        while (h * f0 <= hi) { val f = h * f0; if (f >= lo) { val a = amp(x, from, 9600, f); e += a * a }; h++ }
        return e
    }

    @Test fun uniformShapeEqualsSetSemitonesBitExact() {
        val x = vowel(140.0, 1.0)
        val a = FormantEnvShifter(sr).also { it.setSemitones(3f) }
        val b = FormantEnvShifter(sr).also { it.setShape(floatArrayOf(3f, 3f, 3f, 3f), floatArrayOf(0f, 0f, 0f, 0f)) }
        assertArrayEquals("统一偏移必须与 setSemitones 逐样本一致", run(a, x), run(b, x), 0f)
    }

    @Test fun neutralShapeIsBypass() {
        val x = vowel(140.0, 0.5)
        val s = FormantEnvShifter(sr).also { it.setShape(FloatArray(4), FloatArray(4), FormantEnvShifter.DEF_HZ, 1f, 0f) }
        assertArrayEquals(x, run(s, x), 0f)
        assertTrue(!s.active)
    }

    @Test fun f2OnlyShiftMovesF2NotF1() {
        val f0 = 120.0; val x = vowel(f0, 1.5)
        val s = FormantEnvShifter(sr).also { it.setShape(floatArrayOf(0f, 4f, 0f, 0f), FloatArray(4)) }
        val y = run(s, x)
        val f1In = peak(x, f0, 300.0, 900.0); val f1Out = peak(y, f0, 300.0, 900.0)
        val f2In = peak(x, f0, 1100.0, 2300.0); val f2Out = peak(y, f0, 1100.0, 2300.0)
        println("F1 $f1In → $f1Out, F2 $f2In → $f2Out")
        assertTrue("F1 应基本不动", abs(f1Out - f1In) <= f0 + 1)
        assertTrue("F2 应上移", f2Out > f2In + f0 - 1)
    }

    @Test fun formantGainBoostsItsBand() {
        val f0 = 120.0; val x = vowel(f0, 1.5)
        val s = FormantEnvShifter(sr).also { it.setShape(FloatArray(4), floatArrayOf(0f, 0f, 9f, 0f)) }
        val y = run(s, x)
        val rIn = bandEnergy(x, f0, 2300.0, 2900.0) / bandEnergy(x, f0, 300.0, 900.0)
        val rOut = bandEnergy(y, f0, 2300.0, 2900.0) / bandEnergy(y, f0, 300.0, 900.0)
        println("F3/F1 energy ratio $rIn → $rOut")
        assertTrue("F3 增益应抬高 F3 相对 F1 的能量", rOut > rIn * 2)
    }

    @Test fun whisperRemovesHarmonicStructureKeepsLevel() {
        val f0 = 150.0; val x = vowel(f0, 1.5)
        val s = FormantEnvShifter(sr).also { it.setShape(FloatArray(4), FloatArray(4), FormantEnvShifter.DEF_HZ, 1f, 1f) }
        val y = run(s, x)
        fun rms(v: FloatArray) = sqrt(v.drop(v.size / 2).sumOf { it.toDouble() * it } / (v.size / 2))
        // harmonic vs in-between energy around 1 kHz
        fun hnr(v: FloatArray): Double { var h = 0.0; var b = 0.0; for (k in 5..10) { h += amp(v, v.size / 2, 9600, k * f0); b += amp(v, v.size / 2, 9600, (k + 0.5) * f0) }; return h / b }
        println("rms ${rms(x)} → ${rms(y)}, HNR ${hnr(x)} → ${hnr(y)}")
        assertTrue(y.all { it.isFinite() })
        assertTrue("耳语后谐波结构应消失", hnr(y) < hnr(x) / 4)
        assertTrue("响度应大致保持", rms(y) in rms(x) * 0.4..rms(x) * 1.6)
    }

    @Test fun sharpnessAndExtremesStayFinite() {
        val x = vowel(200.0, 0.8)
        for (sharp in floatArrayOf(0f, 2f)) {
            val s = FormantEnvShifter(sr).also { it.setShape(floatArrayOf(-12f, 12f, -12f, 12f), floatArrayOf(18f, -18f, 18f, -18f), floatArrayOf(9000f, 100f, 50000f, Float.NaN), sharp, 0.5f) }
            val y = run(s, x)
            assertTrue(y.all { it.isFinite() && abs(it) < 4f })
        }
    }

    @Test fun mcAdamsMovesFormantsKeepsLevel() {
        val f0 = 120.0; val x = vowel(f0, 1.5)
        val s = FormantEnvShifter(sr).also { it.setShape(FloatArray(4), FloatArray(4), mcadams = 0.8f) }
        assertTrue("McAdams must leave bypass", run(FormantEnvShifter(sr).also { it.setShape(FloatArray(4), FloatArray(4), mcadams = 1f) }, x).contentEquals(x))
        val y = run(s, x)
        // energy-weighted centroid of the F1 region (the single strongest harmonic can stay put on a very narrow resonance)
        fun centroid(v: FloatArray): Double { var e = 0.0; var fe = 0.0; var h = 3; while (h * f0 <= 1400.0) { val a = amp(v, v.size / 2, 9600, h * f0); e += a * a; fe += a * a * h * f0; h++ }; return fe / e }
        fun rms(v: FloatArray) = sqrt(v.drop(v.size / 2).sumOf { it.toDouble() * it } / (v.size / 2))
        println("McAdams 0.8: F1-region centroid ${centroid(x)} → ${centroid(y)}, rms ${rms(x)} → ${rms(y)}")
        assertTrue(y.all { it.isFinite() })
        assertTrue("alpha < 1 raises the low formants", centroid(y) > centroid(x) + 150)
        assertTrue(rms(y) in rms(x) * 0.4..rms(x) * 1.6)
    }

    @Test fun genericMorphShrinksTimbreDifferenceBetweenSpeakers() {
        val f0 = 130.0
        val bright = vowel(f0, 3.0)
        // a "darker" speaker: same vowel through a one-pole low-pass
        val dark = bright.copyOf().also { var z = 0f; for (i in it.indices) { z += (it[i] - z) * 0.15f; it[i] = z * 2.5f } }
        fun tilt(v: FloatArray) = kotlin.math.ln(bandEnergy(v, f0, 2000.0, 4000.0) / bandEnergy(v, f0, 300.0, 900.0))
        val dIn = abs(tilt(bright) - tilt(dark))
        val yb = run(FormantEnvShifter(sr).also { it.setShape(FloatArray(4), FloatArray(4), morph = 1f) }, bright)
        val yd = run(FormantEnvShifter(sr).also { it.setShape(FloatArray(4), FloatArray(4), morph = 1f) }, dark)
        val dOut = abs(tilt(yb) - tilt(yd))
        println("tilt difference between speakers $dIn → $dOut")
        assertTrue(yb.all { it.isFinite() } && yd.all { it.isFinite() })
        assertTrue("morph should pull both towards the same average timbre", dOut < dIn * 0.6)
    }

    @Test fun pitchTrackerFindsF0() {
        for (f0 in doubleArrayOf(90.0, 180.0, 320.0)) {
            val x = vowel(f0, 0.5)
            val t = PitchTracker(sr)
            var i = 0; val got = ArrayList<Float>()
            while (i + 480 <= x.size) { t.push(x, i, 480); if (i > 4800) got += t.f0; i += 480 }
            val med = got.sorted()[got.size / 2]
            println("f0 $f0 → $med")
            assertEquals(f0, med.toDouble(), f0 * 0.03)
        }
        val t = PitchTracker(sr); t.push(FloatArray(4800)); assertEquals(0f, t.f0)
    }

    @Test fun timeStretchChangesLengthKeepsPitch() {
        val f0 = 200.0; val x = vowel(f0, 2.0)
        for (rate in floatArrayOf(0.5f, 1.5f)) {
            val y = TimeStretch.stretch(x, sr, rate)
            assertEquals((x.size / rate).toDouble(), y.size.toDouble(), 2.0)
            val t = PitchTracker(sr); var i = 0; val got = ArrayList<Float>()
            while (i + 480 <= y.size) { t.push(y, i, 480); if (i > 9600 && i < y.size - 9600) got += t.f0; i += 480 }
            val med = got.filter { it > 0 }.sorted().let { it[it.size / 2] }
            println("rate $rate: len ${x.size} → ${y.size}, f0 → $med")
            assertEquals(f0, med.toDouble(), f0 * 0.04)
        }
    }

    @Test fun pauseScalingOnlyTouchesSilence() {
        val v = vowel(150.0, 0.3)
        val gap = FloatArray(sr / 2)
        val x = v + gap + v
        val y = TimeStretch.scalePauses(x, sr, 2f)
        println("len ${x.size} → ${y.size}")
        assertTrue(y.size in (x.size + gap.size * 8 / 10)..(x.size + gap.size * 12 / 10))
        assertArrayEquals("开头的语音不应被改动", v.copyOf(v.size - 480), y.copyOf(v.size - 480), 0f)
        assertArrayEquals(x, TimeStretch.scalePauses(x, sr, 1f), 0f)
    }
}
