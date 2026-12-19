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

    /** Vowel with resonances at [fs]; excited by pulses, so the phases are natural */
    private fun vowelAt(f0: Double, fs: DoubleArray, seconds: Double = 1.0): FloatArray {
        val n = (sr * seconds).toInt(); var y = DoubleArray(n); var ph = 0.0; var lp = 0.0
        for (i in 0 until n) { ph += f0 / sr; var e = 0.0; if (ph >= 1) { ph -= 1; e = 1.0 }; lp += (e - lp) * 0.1; y[i] = lp }
        for ((i, f) in (fs + doubleArrayOf(4700.0)).withIndex()) {
            val r = exp(-PI * (70.0 + 30 * i) / sr); val a1 = 2 * r * cos(2 * PI * f / sr); val a2 = -r * r; val z = DoubleArray(n)
            for (t in 0 until n) z[t] = (1 - a1 - a2) * y[t] + (if (t > 0) a1 * z[t - 1] else 0.0) + (if (t > 1) a2 * z[t - 2] else 0.0)
            y = z
        }
        val mx = y.maxOf { abs(it) }; return FloatArray(n) { (y[it] / mx * 0.5).toFloat() }
    }

    /** Formants of the steady part of [x], looked for around [near] */
    private fun formantsOf(x: FloatArray, near: FloatArray = FormantEnvShifter.DEF_HZ): List<Double> {
        val t = FormantTracker(25.0); val fft = RealFft(1920); val re = DoubleArray(961); val im = DoubleArray(961)
        t.setExpected(near)
        for (j in 0 until 30) { fft.forward(DoubleArray(1920) { x[x.size / 2 + j * 480 + it] * (0.5 - 0.5 * cos(2 * PI * it / 1920)) }, re, im); t.update(re, im, 1.0) }
        return t.hz.toList()
    }
    private val vowels = listOf("ee" to doubleArrayOf(280.0, 2100.0, 2900.0, 3700.0), "ah" to doubleArrayOf(720.0, 1150.0, 2500.0, 3500.0), "oo" to doubleArrayOf(320.0, 900.0, 2250.0, 3400.0))

    @Test fun trackerFindsTheFormants() {
        for ((name, fs) in vowels) {
            val got = formantsOf(vowelAt(120.0, fs)); println("$name ${fs.toList()} tracked as ${got.map { it.toInt() }}")
            for (i in 0..3) assertTrue("$name F${i + 1} ${fs[i]} tracked as ${got[i]}", abs(got[i] / fs[i] - 1) < 0.15)
        }
        val t = FormantTracker(25.0); t.setExpected(FormantEnvShifter.DEF_HZ); t.update(DoubleArray(961), DoubleArray(961), 1.0)
        assertTrue("silence keeps the expected positions", (0..3).all { abs(t.hz[it] - FormantEnvShifter.DEF_HZ[it]) < 1 })
    }

    /** The bug: with fixed positions, "F2" missed the F2 of every vowel that isn't near 1500 Hz and moved almost nothing */
    @Test fun eachFormantSliderMovesThatFormantInEveryVowel() {
        // Averaged over voice pitches: at a single one the measured peak sticks to the nearest harmonic, even for a vowel really spoken that way
        val voices = listOf(90.0, 100.0, 110.0, 125.0, 140.0)
        for ((name, fs) in vowels) {
            val dry = voices.map { vowelAt(it, fs).let { x -> x to formantsOf(x) } }
            for (i in 0..2) for (want in floatArrayOf(2f, -2f)) {
                val moved = DoubleArray(4)
                for ((x, before) in dry) {
                    val y = run(FormantEnvShifter(sr, iters = 6, smooth = 0.3, lifterMax = 120).also { s -> s.setShape(FloatArray(4) { if (it == i) want else 0f }, FloatArray(4)) }, x)
                    formantsOf(y, FloatArray(4) { before[it].toFloat() }).forEachIndexed { j, f -> moved[j] += 12 * kotlin.math.ln(f / before[j]) / kotlin.math.ln(2.0) / voices.size }
                }
                println("$name F${i + 1} $want st: moved ${moved.map { "%.1f".format(it) }}")
                assertTrue("$name: F${i + 1} $want st moved it only ${moved[i]} st", moved[i] / want > 0.25)
                for (j in 0..2) if (j != i) assertTrue("$name: F${i + 1} also moved F${j + 1} by ${moved[j]} st", abs(moved[j]) < 1)
            }
        }
    }

    @Test fun formantChangesKeepTheLoudness() {
        val x = vowelAt(120.0, doubleArrayOf(500.0, 1500.0, 2500.0, 3500.0))
        fun rms(v: FloatArray) = sqrt(v.drop(v.size / 2).sumOf { it.toDouble() * it } / (v.size / 2))
        for (st in listOf(floatArrayOf(4f, 4f, 4f, 4f), floatArrayOf(0f, 0f, 0f, 6f), floatArrayOf(-4f, 0f, 0f, 0f))) {
            val db = 20 * kotlin.math.log10(rms(run(FormantEnvShifter(sr).also { it.setShape(st, FloatArray(4)) }, x)) / rms(x))
            assertTrue("${st.toList()}: level changed by $db dB", abs(db) < 1.5)
        }
    }

    @Test fun resamplerLeavesNoMirrorImages() {
        // 16 kHz → 48 kHz: a 5 kHz tone must not come back at 16 − 5 = 11 kHz (linear interpolation: −18 dB)
        val x = FloatArray(16000) { (0.5 * sin(2 * PI * 5000 * it / 16000)).toFloat() }
        val y = Resampler.convert(x, 16000, 48000)
        assertTrue(amp(y, 12000, 9600, 11000.0) < amp(y, 12000, 9600, 5000.0) * 1e-3)
        val r = Resampler(44100, 48000); val z = r.resample(x)
        for (i in z.indices step 97) assertEquals(z[i], r.at(x, x.size, i), 0f)
    }

    @Test fun wavRoundTripsInEveryBitDepth() {
        val x = FloatArray(1000) { (0.8 * sin(it * 0.1)).toFloat() }; val pk = x.maxOf { abs(it) }
        for ((bits, tol) in listOf(8 to 0.5f / 128 + 1e-6f, 16 to 1e-4f, 24 to 1e-6f, 32 to 1e-7f)) {
            val b = Wav.bytes(x, 44100, pk, bits); val d = Wav.read(b)
            assertEquals(44 + 1000 * bits / 8, b.size); assertEquals(44100, d.sampleRate)
            assertArrayEquals("$bits bit", x, d.samples, tol)
        }
        val odd = Wav.bytes(x.copyOf(999), 44100, pk, 8); assertEquals("padded to an even length", 44 + 1000, odd.size); assertEquals(999, Wav.read(odd).samples.size)
        assertEquals("8-bit silence is 128", 128, Wav.bytes(FloatArray(2), 8000, 1f, 8)[44].toInt() and 0xff)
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
