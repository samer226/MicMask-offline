package com.taocrypt.micmask

import micmask.core.VocoderSplit
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The NSF-HiFiGAN sound generator of an RVC voice as OpenGL ES 3.1 compute passes, which nearly every phone GPU can run (Adreno, Mali, Xclipse, PowerVR, Maleoon). Pure Kotlin: [GpuVocoder] runs it on
 * the phone, tools/gpu_check runs the same shader text on a computer and compares with a plain implementation.
 *
 * Sound is stored as [time][channels / 4] vec4. Weights are half floats, 4x4 blocks in the order the loops read them; four moments are computed at once because they share their weights.
 * [prec] = precision of the sums: mediump (half floats on most phones, about twice as fast) or highp.
 */
class GpuPlan(val sp: QnnVocoder.Spec, val t: Int, private val prec: String = "mediump", shape: Shape = Shape()) {
    /** How the work is cut up: [x] times [y] work items per group (at most 128, every ES 3.1 chip can do that), [flush] = hand it over in portions, so the GPU starts while the rest is still being prepared. Which is fastest differs between chips */
    data class Shape(val x: Int = 8, val y: Int = 8, val flush: Boolean = false)
    private val LX = shape.x; private val LY = shape.y
    /** [read], [add], [write] = sound buffers (-1 = none), [weights] = index into [weights] (-1 = none), [ints] = the shader's uniform u (length, dilation, padding) */
    class Pass(val shader: String, val x: Int, val y: Int, val read: Int, val weights: Int, val write: Int, val add: Int, val ints: IntArray)
    val passes = ArrayList<Pass>()
    /** Made one at a time while uploading: together they are about 30 MB, and Android counts direct buffers as app memory */
    val weights = ArrayList<() -> ByteBuffer>()
    /** Bytes each sound buffer needs */
    val sizes = IntArray(COUNT)
    val samples = t * sp.upp

    init {
        fun size(b: Int, floats: Int) { sizes[b] = maxOf(sizes[b], floats * 4) }
        size(Z, sp.cin * t); size(HAR, samples); size(OUT, samples)
        require(sp.cin % 4 == 0 && sp.c0 % 4 == 0 && sp.stages.all { it.up.dims[1] % 4 == 0L }) { "the number of channels is not a multiple of 4" }
        var cur = A; var len = t
        conv(sp.pre, sp.cin, sp.c0, len, 1f, Z, A, -1); size(A, sp.c0 * len)
        for (st in sp.stages) {
            val ci = st.up.dims[0].toInt(); val co = st.up.dims[1].toInt(); val lo = len * st.rate
            for (b in intArrayOf(A, B, C, T, N)) size(b, co * lo)
            up(st.up, ci, co, len, st.rate, cur, T); noise(st.noise, st.noiseS, co, lo, T, N)
            var sum = -1
            fun free(vararg used: Int) = intArrayOf(A, B, C).first { it !in used }
            st.res.forEachIndexed { j, l ->
                var x = N; var m = 0
                while (m < l.size) {
                    val y = free(x, sum)
                    if (sp.rb1) { conv(l[m], co, co, lo, 0.1f, x, T, -1); conv(l[m + 1], co, co, lo, 0.1f, T, y, x); m += 2 } else { conv(l[m], co, co, lo, 0.1f, x, y, x); m++ }
                    x = y
                }
                sum = if (sum < 0) x else free(x, sum).also { y -> add(x, sum, y, co, lo, if (j == st.res.lastIndex) 1f / sp.nk else 1f) }
            }
            cur = sum; len = lo
        }
        conv(sp.post, sp.stages.last().up.dims[1].toInt(), 1, len, 0.01f, cur, OUT, -1, last = true)
    }

    private fun groups(n: Int, size: Int) = (n + size - 1) / size
    private fun f(v: Float) = java.lang.Float.toString(v)
    /** Header of every shader; [src] = element type of the input */
    private fun head(ly: Int, src: String, dst: String, w: Boolean, add: Boolean) = """#version 310 es
precision highp float; precision highp int;
layout(local_size_x = $LX, local_size_y = $ly) in;
layout(std430, binding = 0) readonly buffer X { $src x[]; };
layout(std430, binding = 2) writeonly buffer Y { $dst y[]; };
${if (w) "layout(std430, binding = 1) readonly buffer W { uvec4 w[]; };\n" else ""}${if (add) "layout(std430, binding = 3) readonly buffer R { vec4 r[]; };\n" else ""}uniform ivec3 u;
"""
    /** s0..s3 += weights at p (and p + 1) times the four inputs v0..v3 */
    private val mac get() = "uvec4 a = w[p], b = w[p + 1]; p += 2;\n$prec vec4 a0 = vec4(unpackHalf2x16(a.x), unpackHalf2x16(a.y)), a1 = vec4(unpackHalf2x16(a.z), unpackHalf2x16(a.w)), a2 = vec4(unpackHalf2x16(b.x), unpackHalf2x16(b.y)), a3 = vec4(unpackHalf2x16(b.z), unpackHalf2x16(b.w));\n" +
        (0 until 4).joinToString("") { "s$it += a0 * v$it.x + a1 * v$it.y + a2 * v$it.z + a3 * v$it.w;\n" }
    private val sums get() = (0 until 4).joinToString("") { "$prec vec4 s$it = bias;\n" }
    /** v[i] = activated input at time m[i], 0 outside */
    private fun load(ci4: Int, slope: Float) = (0 until 4).joinToString("") { "$prec vec4 v$it = x[i$it + c] * g$it;\n" + if (slope == 1f) "" else "v$it = max(v$it, v$it * ${f(slope)});\n" }
    private fun places(ci4: Int, at: (Int) -> String) = (0 until 4).joinToString("") { "int m$it = ${at(it)}; $prec float g$it = m$it >= 0 && m$it < N ? 1.0 : 0.0; int i$it = clamp(m$it, 0, N - 1) * $ci4;\n" }

    private fun conv(c: QnnVocoder.Conv, ci: Int, co: Int, len: Int, slope: Float, from: Int, to: Int, res: Int, last: Boolean = false) {
        val ci4 = ci / 4; val co4 = (co + 3) / 4; val ly = minOf(LY, co4)
        val text = head(ly, "vec4", if (last) "float" else "vec4", true, res >= 0) + """void main() {
int t = int(gl_GlobalInvocationID.x) * 4, o = int(gl_GlobalInvocationID.y), N = u.x; if (t >= N || o >= $co4) return;
vec4 bias = uintBitsToFloat(w[o]); int p = $co4 + o * ${c.k * ci4 * 2};
$sums for (int k = 0; k < ${c.k}; k++) { int q = t + k * u.y - u.z;
${places(ci4) { "q + $it" }} for (int c = 0; c < $ci4; c++) {
${load(ci4, slope)} $mac } }
${(0 until 4).joinToString("") { i -> "if (t + $i < N) y[(t + $i) * $co4 + o] = " + (if (last) "tanh(float(s$i.x))" else "vec4(s$i)" + if (res >= 0) " + r[(t + $i) * $co4 + o]" else "") + ";\n" }}}
"""
        weights += { pack(c.b, co, ci, c.k) { o, i, k -> if (o < co) c.half((o * ci + i) * c.k + k) else 0 } }
        passes += Pass(text, groups(groups(len, 4), LX), groups(co4, ly), from, weights.lastIndex, to, res, intArrayOf(len, c.dil, c.pad))
    }

    /** Transposed convolution: moments with the same position between two inputs share their weights, so four of those are computed together */
    private fun up(c: QnnVocoder.Conv, ci: Int, co: Int, len: Int, rate: Int, from: Int, to: Int) {
        val ci4 = ci / 4; val co4 = co / 4; val ly = minOf(LY, co4)
        val text = head(ly, "vec4", "vec4", true, false) + """void main() {
int g = int(gl_GlobalInvocationID.x), o = int(gl_GlobalInvocationID.y), N = u.x, h = g % $rate, n = g / $rate * 4; if (n >= N || o >= $co4) return;
vec4 bias = uintBitsToFloat(w[o]); int e = h + u.z, q = n + e / $rate;
$sums for (int k = e % $rate; k < ${c.k}; k += $rate, q--) { int p = $co4 + (o * ${c.k} + k) * ${ci4 * 2};
${places(ci4) { "q + $it" }} for (int c = 0; c < $ci4; c++) {
${load(ci4, 0.1f)} $mac } }
${(0 until 4).joinToString("") { i -> "if (n + $i < N) y[((n + $i) * $rate + h) * $co4 + o] = vec4(s$i);\n" }}}
"""
        weights += { pack(c.b, co, ci, c.k) { o, i, k -> c.half((i * co + o) * c.k + k) } }
        passes += Pass(text, groups(groups(len, 4) * rate, LX), groups(co4, ly), from, weights.lastIndex, to, -1, intArrayOf(len, 1, c.pad))
    }

    /** The excitation (sine source) through its own convolution, added to [from] */
    private fun noise(c: QnnVocoder.Conv, stride: Int, co: Int, lo: Int, from: Int, to: Int) {
        val co4 = co / 4; val ly = minOf(LY, co4)
        val text = head(ly, "float", "vec4", true, true) + """void main() {
int t = int(gl_GlobalInvocationID.x), o = int(gl_GlobalInvocationID.y); if (t >= u.x || o >= $co4) return;
$prec vec4 s = uintBitsToFloat(w[o]); int q = t * $stride - u.z;
for (int k = 0; k < ${c.k}; k++) { int m = q + k; if (m < 0 || m >= ${lo * stride}) continue; int p = o * ${c.k} + k; uvec4 a = w[$co4 + p / 2]; uvec2 b = (p & 1) == 0 ? a.xy : a.zw;
s += vec4(unpackHalf2x16(b.x), unpackHalf2x16(b.y)) * x[m]; }
y[t * $co4 + o] = vec4(s) + r[t * $co4 + o]; }
"""
        weights += {
            val b = ByteBuffer.allocateDirect((co4 + (co4 * c.k + 1) / 2) * 16).order(ByteOrder.nativeOrder()); bias(b, c.b, co)
            for (o in 0 until co4) for (k in 0 until c.k) for (l in 0 until 4) b.putShort(c.half((o * 4 + l) * c.k + k).toShort())
            b.rewind(); b
        }
        passes += Pass(text, groups(lo, LX), groups(co4, ly), HAR, weights.lastIndex, to, from, intArrayOf(lo, 1, c.pad))
    }

    private fun add(a: Int, b: Int, to: Int, co: Int, len: Int, scale: Float) {
        val text = head(1, "vec4", "vec4", false, true) + "void main() { int i = int(gl_GlobalInvocationID.x); if (i < u.x) y[i] = (x[i] + r[i]) * ${f(scale)}; }\n"
        val n = co / 4 * len; passes += Pass(text, 1, 1, a, -1, to, b, intArrayOf(n, 0, 0)).let { Pass(it.shader.replace("local_size_x = $LX, local_size_y = 1", "local_size_x = 64, local_size_y = 1"), groups(n, 64), 1, a, -1, to, b, it.ints) }
    }

    private fun bias(b: ByteBuffer, v: FloatArray?, co: Int) { for (o in 0 until (co + 3) / 4 * 4) b.putFloat(v?.getOrNull(o) ?: 0f) }
    /** Bias, then for every 4 outputs, tap and 4 inputs a 4x4 block, input by input */
    private inline fun pack(bias: FloatArray?, co: Int, ci: Int, k: Int, at: (Int, Int, Int) -> Int): ByteBuffer {
        val co4 = (co + 3) / 4; val b = ByteBuffer.allocateDirect(co4 * 16 + co4 * k * ci / 4 * 32).order(ByteOrder.nativeOrder()); bias(b, bias, co)
        for (o in 0 until co4) for (q in 0 until k) for (i in 0 until ci) for (l in 0 until 4) b.putShort(at(o * 4 + l, i, q).toShort())
        b.rewind(); return b
    }

    companion object {
        const val Z = 0; const val HAR = 1; const val A = 2; const val B = 3; const val C = 4; const val T = 5; const val N = 6; const val OUT = 7; const val COUNT = 8
        val SHAPES = listOf(Shape(), Shape(16, 4), Shape(4, 4), Shape(16, 8), Shape(32, 4))
    }
}
