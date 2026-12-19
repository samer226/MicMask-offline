package com.taocrypt.micmask

import com.taocrypt.micmask.backup.MiniJson
import micmask.core.VocoderSplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.Random
import kotlin.math.tanh

/**
 * A small random network with the structure of a real voice. The JVM has no GPU: with GPU_CHECK=<folder> this test also writes shaders, weights, input and the expected output there, and
 * tools/gpu_check/check.py runs them on the computer's graphics card and compares.
 */
class GpuPlanTest {
    private val rnd = Random(11)
    private fun half(n: Int, amp: Double) = ShortBuffer.wrap(ShortArray(n) { VocoderSplit.floatToHalf((rnd.nextGaussian() * amp).toFloat()).toShort() })
    private fun conv(o: Int, i: Int, k: Int, dil: Int = 1, up: Boolean = false, stride: Int = 1, pad: Int = dil * (k - 1) / 2) =
        QnnVocoder.Conv(half(o * i * k, 0.9 / Math.sqrt(i * k.toDouble())), if (up) longArrayOf(i.toLong(), o.toLong(), k.toLong()) else longArrayOf(o.toLong(), i.toLong(), k.toLong()), FloatArray(o) { rnd.nextFloat() * 0.1f - 0.05f }, k, pad, stride, dil)
    /** Small, or [full] = the sizes of an RVC v2 48k voice */
    private fun spec(rb1: Boolean, full: Boolean = false): QnnVocoder.Spec {
        val ups = if (full) listOf(Triple(12, 24, 256), Triple(10, 20, 128), Triple(2, 4, 64), Triple(2, 4, 32)) else listOf(Triple(10, 16, 16), Triple(6, 12, 8), Triple(2, 4, 8), Triple(2, 4, 4))
        val upp = ups.fold(1) { a, u -> a * u.first }; val c0 = if (full) 512 else 32; val cin = if (full) 192 else 12; var ci = c0; var cum = 1
        val st = ups.map { (rate, k, co) -> cum *= rate; val s = upp / cum
            val noise = if (s == 1) conv(co, 1, 1) else conv(co, 1, 2 * s, stride = s, pad = s / 2)
            QnnVocoder.Stage(rate, conv(co, ci, k, up = true, stride = rate, pad = (k - rate) / 2), noise, s,
                listOf(3, 7, 11).map { kk -> if (rb1) listOf(1, 1, 3, 1, 5, 1).map { conv(co, co, kk, it) } else listOf(1, 3).map { conv(co, co, kk, it) } }).also { ci = co } }
        return QnnVocoder.Spec(cin, c0, 3, rb1, upp, conv(c0, cin, 7), st, conv(1, ci, 7).with(null), 1, 1, 0, upp, FloatArray(0))
    }

    /** The network straight from its definition, [channels][time] */
    private fun plain(sp: QnnVocoder.Spec, z: Array<FloatArray>, har: FloatArray): FloatArray {
        fun act(x: Array<FloatArray>, s: Float) = Array(x.size) { c -> FloatArray(x[c].size) { val v = x[c][it]; if (v < 0) v * s else v } }
        fun conv(c: QnnVocoder.Conv, x: Array<FloatArray>, stride: Int = 1) = Array(c.dims[0].toInt()) { o -> FloatArray(x[0].size / stride) { t ->
            var a = (c.b?.get(o) ?: 0f).toDouble(); for (i in x.indices) for (k in 0 until c.k) { val m = t * stride + k * c.dil - c.pad; if (m in x[i].indices) a += c.w[(o * x.size + i) * c.k + k].toDouble() * x[i][m] }; a.toFloat() } }
        fun plus(a: Array<FloatArray>, b: Array<FloatArray>) = Array(a.size) { c -> FloatArray(a[c].size) { a[c][it] + b[c][it] } }
        var x = conv(sp.pre, z)
        for (st in sp.stages) {
            val a = act(x, 0.1f); val co = st.up.dims[1].toInt(); val y = Array(co) { o -> FloatArray(a[0].size * st.rate) { st.up.b!![o] } }
            for (i in a.indices) for (m in a[0].indices) for (o in 0 until co) for (k in 0 until st.up.k) { val t = m * st.rate + k - st.up.pad; if (t in y[o].indices) y[o][t] += a[i][m] * st.up.w[(i * co + o) * st.up.k + k] }
            val n = plus(y, conv(st.noise, arrayOf(har), st.noiseS)); var sum: Array<FloatArray>? = null
            for (l in st.res) { var r = n
                if (sp.rb1) for (m in l.indices step 2) r = plus(conv(l[m + 1], act(conv(l[m], act(r, 0.1f)), 0.1f)), r) else for (c in l) r = plus(conv(c, act(r, 0.1f)), r)
                sum = sum?.let { plus(it, r) } ?: r }
            x = Array(co) { c -> FloatArray(sum!![c].size) { sum[c][it] / sp.nk } }
        }
        return conv(sp.post, act(x, 0.01f))[0].let { y -> FloatArray(y.size) { tanh(y[it]) } }
    }

    @Test fun everyPassIsComplete() {
        // 9: not a multiple of the four moments per step. 4 = full size, seconds of work, only with the graphics card
        for (rb1 in listOf(true, false)) for (t in listOf(9, 12) + if (rb1 && System.getenv("GPU_CHECK") != null) listOf(4) else listOf()) {
            val sp = spec(rb1, t == 4)
            val z = Array(sp.cin) { FloatArray(t) { rnd.nextGaussian().toFloat() } }; val har = FloatArray(t * sp.upp) { (0.5 * Math.sin(it * 0.05)).toFloat() }
            val ref = plain(sp, z, har); assertTrue(ref.any { kotlin.math.abs(it) > 0.05f })
            // The way the work is cut up must not change the sound. Full size only once: its files are large
            for (shape in if (t == 4) GpuPlan.SHAPES.take(1) else GpuPlan.SHAPES) {
            assertTrue("every ES 3.1 chip can do this", shape.x * shape.y <= 128 && shape.x <= 128 && shape.y <= 128)
            val p = GpuPlan(sp, t, shape = shape); assertEquals(p.samples, ref.size)
            assertTrue(p.passes.none { "null" in it.shader })
            assertTrue("a pass never reads what it writes", p.passes.all { it.write != it.read && it.write != it.add })
            assertEquals("pre, post, up, noise, resblocks, sums", 2 + 4 * (2 + 3 * (if (rb1) 6 else 2) + 2), p.passes.size)
            assertEquals(GpuPlan.OUT, p.passes.last().write); assertTrue(p.passes.map { it.shader }.toSet().size <= 40)
            val written = hashSetOf(GpuPlan.Z, GpuPlan.HAR)
            p.passes.forEach { assertTrue(it.read in written && (it.add < 0 || it.add in written)); written += it.write }
            val dir = System.getenv("GPU_CHECK")?.let { File(it, "${if (rb1) "rb1" else "rb2"}_${t}_${shape.x}x${shape.y}") } ?: continue
            dir.mkdirs(); fun floats(n: String, a: FloatArray) = File(dir, n).writeBytes(ByteBuffer.allocate(a.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(a) }.array())
            floats("0.bin", FloatArray(sp.cin * t) { z[it % sp.cin][it / sp.cin] }); floats("1.bin", har); floats("ref.bin", ref)
            p.weights.map { it() }.forEachIndexed { i, w -> File(dir, "w$i.bin").writeBytes(ByteArray(w.remaining()).also { w.duplicate().get(it) }) }
            File(dir, "plan.json").writeText(MiniJson.write(mapOf("sizes" to p.sizes.toList(), "passes" to p.passes.map { mapOf("shader" to it.shader, "x" to it.x, "y" to it.y, "read" to it.read, "weights" to it.weights, "write" to it.write, "add" to it.add, "ints" to it.ints.toList()) })))
            }
        }
    }
}
