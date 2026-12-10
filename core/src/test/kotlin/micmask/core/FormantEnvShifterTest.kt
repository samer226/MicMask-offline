package micmask.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** Formant: true-envelope warp (experimental). Pure JVM, independent of Android / tr() */
class FormantEnvShifterTest {
    private val sr = 48000

    /** Synthesized vowel: F0 harmonics, amplitudes follow the envelope of three formants (600/1500/2600 Hz), random phase, peak normalized to [peak] */
    private fun vowel(f0: Double, seconds: Double, peak: Float = 0.5f, seed: Long = 1): FloatArray {
        val n = (sr * seconds).toInt()
        val r = java.util.Random(seed)
        val y = DoubleArray(n)
        var h = 1
        while (h * f0 < sr / 2 - 200) {
            val f = h * f0
            val a = formantEnv(f)
            val ph = r.nextDouble() * 2 * PI
            val w = 2 * PI * f / sr
            for (i in 0 until n) y[i] += a * cos(w * i + ph)
            h++
        }
        val mx = y.maxOf { abs(it) }
        return FloatArray(n) { (y[it] / mx * peak).toFloat() }
    }

    private fun formantEnv(f: Double): Double {
        fun res(fc: Double, bw: Double) = 1.0 / hypot((f * f - fc * fc) / (fc * fc), f * bw / (fc * fc))
        return (res(600.0, 80.0) + 0.6 * res(1500.0, 100.0) + 0.35 * res(2600.0, 140.0)) * exp(-f / 4000.0)
    }

    private fun run(x: FloatArray, semis: Float, block: Int = 14400, s: FormantEnvShifter = FormantEnvShifter(sr)): FloatArray {
        s.setSemitones(semis)
        val y = x.copyOf()
        var i = 0
        while (i < y.size) { val n = minOf(block, y.size - i); s.process(y, i, n); i += n }
        return y
    }

    /** Single-frequency DFT magnitude with a Hann window */
    private fun amp(x: FloatArray, from: Int, len: Int, f: Double): Double {
        var re = 0.0; var im = 0.0
        val w = 2 * PI * f / sr
        for (i in 0 until len) {
            val v = x[from + i] * (0.5 - 0.5 * cos(2 * PI * i / len))
            re += v * cos(w * i); im -= v * sin(w * i)
        }
        return hypot(re, im)
    }

    /** Harmonic-sum fundamental estimate: sweep over [lo, hi] and take the frequency whose first 8 harmonics have the largest summed magnitude */
    private fun f0Of(x: FloatArray, from: Int, len: Int, lo: Double, hi: Double): Double {
        var best = lo; var bestV = -1.0
        var f = lo
        while (f <= hi) {
            var s = 0.0
            for (h in 1..8) s += amp(x, from, len, f * h)
            if (s > bestV) { bestV = s; best = f }
            f += 0.05
        }
        return best
    }

    private fun naiveDft(re: DoubleArray, im: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val n = re.size
        val or = DoubleArray(n); val oi = DoubleArray(n)
        for (k in 0 until n) for (j in 0 until n) {
            val a = -2 * PI * ((j.toLong() * k) % n) / n
            or[k] += re[j] * cos(a) - im[j] * sin(a); oi[k] += re[j] * sin(a) + im[j] * cos(a)
        }
        return or to oi
    }

    @Test fun mixedFftMatchesNaiveDft() {
        val r = java.util.Random(3)
        for (n in intArrayOf(1, 2, 3, 4, 5, 8, 15, 60, 480, 960, 1024)) {
            val re = DoubleArray(n) { r.nextGaussian() }; val im = DoubleArray(n) { r.nextGaussian() }
            val (er, ei) = naiveDft(re, im)
            MixedFft(n).forward(re, im)
            for (k in 0 until n) { assertEquals("n=$n re[$k]", er[k], re[k], 1e-8 * n); assertEquals("n=$n im[$k]", ei[k], im[k], 1e-8 * n) }
        }
    }

    @Test fun realFftAndDct1RoundTrip() {
        val r = java.util.Random(4)
        for (n in intArrayOf(16, 120, 1920, 2048)) {
            val x = DoubleArray(n) { r.nextGaussian() }
            val (er, ei) = naiveDft(x, DoubleArray(n))
            val re = DoubleArray(n / 2 + 1); val im = DoubleArray(n / 2 + 1)
            val f = RealFft(n); f.forward(x, re, im)
            for (k in 0..n / 2) { assertEquals(er[k], re[k], 1e-8 * n); assertEquals(ei[k], im[k], 1e-8 * n) }
            val back = DoubleArray(n); f.inverse(re, im, back)
            for (i in 0 until n) assertEquals(x[i], back[i], 1e-10)
        }
        for (m in intArrayOf(8, 60, 960)) {
            val x = DoubleArray(m + 1) { r.nextGaussian() }
            val want = DoubleArray(m + 1) { k -> 0.5 * (x[0] + (if (k % 2 == 0) 1 else -1) * x[m]) + (1 until m).sumOf { j -> x[j] * cos(PI * j * k / m) } }
            val got = DoubleArray(m + 1); val d = Dct1(m); d.transform(x, got)
            for (k in 0..m) assertEquals("m=$m k=$k", want[k], got[k], 1e-9 * m)
            d.transform(got, got)
            for (k in 0..m) assertEquals(x[k] * m / 2, got[k], 1e-9 * m)
        }
    }

    @Test fun zeroSemitonesIsBitExactBypass() {
        val x = vowel(180.0, 1.0)
        val s = FormantEnvShifter(sr)
        s.setSemitones(0.01f)
        val y = x.copyOf()
        var i = 0; var b = 0
        val sizes = intArrayOf(14400, 7, 480, 12000, 1)
        while (i < y.size) { val n = minOf(sizes[b++ % sizes.size], y.size - i); s.process(y, i, n); i += n }
        for (k in x.indices) assertEquals(x[k].toRawBits(), y[k].toRawBits())
        assertEquals(0L, s.frames)
        assertTrue(!s.active)
    }

    @Test fun shiftKeepsPitchAndMovesFormantsTheRightWay() {
        for (f0 in doubleArrayOf(150.0, 220.0)) {
            val x = vowel(f0, 1.5)
            val from = sr / 2; val len = 16384
            val fin = f0Of(x, from, len, f0 * 0.95, f0 * 1.05)
            for (st in floatArrayOf(3f, -3f)) {
                val y = run(x, st)
                val fout = f0Of(y, from, len, f0 * 0.95, f0 * 1.05)
                assertTrue("f0=$f0 st=$st f0 $fin → $fout", abs(fout - fin) / fin < 0.01)
                // Direction of the envelope peak shift: in the F1 (300–1100 Hz) and F2 (1100–2200 Hz) regions, fit a parabola to the log magnitudes of the strongest harmonic and its left and right neighbours, and take the vertex frequency;
                // also look at the centroid of harmonic energy in 200–3500 Hz. (The excitation residual makes the strongest harmonic stay put — the true envelope is still slightly lower on a narrow-band formant — so look at the vertex rather than the strongest harmonic)
                fun vertex(z: FloatArray, lo: Double, hi: Double): Double {
                    var bh = 0; var bv = -1.0
                    var h = 1
                    while (h * f0 <= hi) { if (h * f0 >= lo) { val v = amp(z, from, len, h * f0); if (v > bv) { bv = v; bh = h } }; h++ }
                    val l = Math.log(amp(z, from, len, (bh - 1) * f0)); val c = Math.log(bv); val r = Math.log(amp(z, from, len, (bh + 1) * f0))
                    val d = (l - r) / (2 * (l - 2 * c + r))
                    return (bh + d.coerceIn(-1.0, 1.0)) * f0
                }
                fun centroid(z: FloatArray, lo: Double, hi: Double): Double {
                    var num = 0.0; var den = 0.0
                    var h = 1
                    while (h * f0 <= hi) { val f = h * f0; if (f >= lo) { val a = amp(z, from, len, f); num += f * a * a; den += a * a }; h++ }
                    return num / den
                }
                val f1a = vertex(x, 300.0, 1100.0); val f1b = vertex(y, 300.0, 1100.0)
                val f2a = vertex(x, 1100.0, 2200.0); val f2b = vertex(y, 1100.0, 2200.0)
                val ca = centroid(x, 200.0, 3500.0); val cb = centroid(y, 200.0, 3500.0)
                println("f0=$f0 st=$st: f0 ${"%.2f".format(fin)} → ${"%.2f".format(fout)} Hz (${"%+.3f".format((fout - fin) / fin * 100)}%), " +
                    "F1 peak ${"%.0f".format(f1a)} → ${"%.0f".format(f1b)} (×${"%.3f".format(f1b / f1a)}), F2 peak ${"%.0f".format(f2a)} → ${"%.0f".format(f2b)} (×${"%.3f".format(f2b / f2a)}), " +
                    "overall centroid ${"%.0f".format(ca)} → ${"%.0f".format(cb)} Hz (×${"%.3f".format(cb / ca)}; expected α=${"%.3f".format(Math.pow(2.0, st / 12.0))})")
                if (st > 0) { assertTrue(f1b > f1a); assertTrue(f2b > f2a); assertTrue(cb > ca) } else { assertTrue(f1b < f1a); assertTrue(f2b < f2a); assertTrue(cb < ca) }
            }
        }
    }

    @Test fun noClippingNoNaN() {
        val x = vowel(200.0, 1.2, peak = 0.7f)
        for (st in floatArrayOf(-6f, -3f, 3f, 6f, 12f, -12f)) {
            val y = run(x, st)
            val pk = y.maxOf { abs(it) }
            println("st=$st input peak 0.70 → output peak ${"%.3f".format(pk)}")
            assertTrue("st=$st 出现 NaN/Inf", y.all { it.isFinite() })
            assertTrue("st=$st 峰值 $pk", pk < 1.0f)
        }
        // Extreme inputs: silence, full-scale white noise, a single impulse, a block containing NaN
        val r = java.util.Random(9)
        val noise = FloatArray(sr) { (r.nextFloat() * 2 - 1) }
        val imp = FloatArray(sr).also { it[10000] = 1f }
        val bad = FloatArray(sr) { if (it % 997 == 0) Float.NaN else 0.1f * sin(it * 0.05f) }
        for ((name, z) in listOf("静音" to FloatArray(sr), "白噪声" to noise, "脉冲" to imp, "含 NaN" to bad)) assertTrue(name, run(z, 4f).all { it.isFinite() })
    }

    @Test fun blockBoundariesAreSeamless() {
        val x = vowel(170.0, 1.2)
        // The same signal processed in 300 ms blocks / 10 ms blocks / the whole at once gives sample-identical output → no block boundary exists
        val a = run(x, 3f, 14400); val b = run(x, 3f, 480); val c = run(x, 3f, x.size)
        for (i in x.indices) { assertEquals(a[i], b[i], 1e-6f); assertEquals(a[i], c[i], 1e-6f) }
        // Sample difference at a block boundary is no larger than the largest sample difference within a block
        var inner = 0f; var edge = 0f
        for (i in 1 until a.size) { val d = abs(a[i] - a[i - 1]); if (i % 14400 == 0) edge = maxOf(edge, d) else inner = maxOf(inner, d) }
        assertTrue("边界 $edge 块内 $inner", edge <= inner)
    }

    @Test fun switchingOnAndOffIsClean() {
        val x = vowel(160.0, 3.0)
        val s = FormantEnvShifter(sr)
        val y = x.copyOf()
        var i = 0; var blk = 0
        while (i < y.size) {
            s.setSemitones(if (blk in 2..4) 3f else 0f)
            s.process(y, i, 14400); i += 14400; blk++
        }
        var inner = 0f
        for (k in 1 until x.size) inner = maxOf(inner, abs(x[k] - x[k - 1]))
        var worst = 0f
        for (k in 1 until y.size) worst = maxOf(worst, abs(y[k] - y[k - 1]))
        assertTrue("切换处差 $worst，原信号最大样本差 $inner", worst < inner * 2.5f)
        assertTrue(y.all { it.isFinite() })
        // Continuously voiced: after returning to 0 it stays a pure delay for 1 s, then cross-fades back to bypass
        assertTrue(!s.active)
        // After returning to bypass it matches the input sample for sample
        for (k in 14400 * 9 until y.size) assertEquals(x[k], y[k], 0f)
    }

    @Test fun identityWhileActiveIsPureDelay() {
        val x = vowel(190.0, 1.0)
        val s = FormantEnvShifter(sr)
        val y = x.copyOf()
        s.setSemitones(3f); s.process(y, 0, 14400)
        s.setSemitones(0f); s.process(y, 14400, 14400); s.process(y, 28800, 14400)
        assertTrue(s.active)
        val d = s.latencySamples
        assertEquals(1440, d)
        assertEquals(30f, s.latencyMs, 1e-3f)
        // Interval covered by pure-delay frames: output = input delayed by d
        for (k in 14400 + 1920 until 43200) assertEquals(x[k - d], y[k], 1e-5f)
        s.reset(); assertTrue(!s.active)
    }
}
