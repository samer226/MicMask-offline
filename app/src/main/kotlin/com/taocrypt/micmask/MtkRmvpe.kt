package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.flatbuffers.FlatBufferBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * RMVPE (pitch) on the Dimensity NPU (2.1.4-alpha.7, in testing). As in MtkHubert: no extra model download; the graph is written on the phone from the weights in rmvpe_q8.onnx.
 * rmvpe_q8 = U-Net of QLinearConv (124 int8 convolutions + 5 ConvTranspose) + bidirectional GRU(256) + fc(512→360) + Sigmoid.
 * Split in two:
 *  - part one (NPU, .tflite): mel [1,T,128,1] (NHWC: H=frames, W=mel) → U-Net → cnn convolution → [1,T,128,3].
 *    Goes through the nodes in their order: Q/DQ and Pad with zeros count as aliases; QLinearConv is dequantized into an fp32 CONV_2D (k=3 SAME / k=1), and the only Relu behind it is fused in;
 *    ConvTranspose(k3 s2 p1 op1) + BN folded into the weights → VALID TRANSPOSE_CONV (gives 2n+1) + SLICE without the first row and column + RELU;
 *    AveragePool 2×2 → AVERAGE_POOL_2D; Concat (channels) → CONCATENATION (axis 3); input BN → MUL + ADD.
 *  - part two (CPU, ORT): writes a small onnx on the spot (Transpose/Reshape → GRU → MatMul (fc dequantized) → Add → Sigmoid), about 4.6 MB.
 *    A GRU would have to be unrolled per frame on the NPU, which isn't worth it; in ORT it takes about 12% of the original model.
 * Sandbox prototype work/q9conv/rmvpe2tfl.py (written the same way, T=128: 207 operators; LiteRT CPU interpreter + ORT tail against the complete rmvpe_q8:
 * salience cosine 0.995–0.9998, voiced decision different in 3 frames over 5 pieces, median f0 difference 0.4–1.7 cents).
 * Only used if "HuBERT / pitch on NPU" is on and the pitch algorithm is RMVPE; if the number of frames T differs from the graph (tier change) this call runs on the CPU. Crash protection as in MtkVocoder.
 */
object MtkRmvpe {
    /** Cosine limit (salience, [T,360], mean per frame): fp32 against the q8 model starts at 0.995 in the sandbox, and the NPU adds fp16 */
    const val CHECK_COS = 0.97

    private const val ADD = 0; private const val AVG = 1; private const val CONCAT = 2; private const val CONV = 3; private const val MUL = 18
    private const val RELU = 19; private const val SLICE = 65; private const val TCONV = 67

    // ------------------------------------------------------------ Part one: writing the tflite

    private class B(val g: MtkVocoder.G) {
        fun shp(x: Int) = g.ts[x].shape
        fun i32(p: String, xs: IntArray) = g.add(MtkVocoder.Tn("${p}_${g.n++}", intArrayOf(xs.size), 2, xs.size * 4) { bb -> xs.forEach { bb.putInt(it) } })
        fun fl(p: String, a: FloatArray, shape: IntArray = intArrayOf(a.size)) = g.floats(p, shape, a.size) { bb -> a.forEach { bb.putFloat(it) } }
        fun op(code: Int, ins: IntArray, shape: IntArray, optType: Int = 0, opt: ((FlatBufferBuilder) -> Int)? = null): Int {
            val y = g.act("t", shape); g.ops += MtkVocoder.Op(code, ins, intArrayOf(y), optType, opt); return y
        }
        private fun bshape(a: IntArray, b: IntArray): IntArray {
            val n = maxOf(a.size, b.size)
            return IntArray(n) { i -> maxOf(a.getOrElse(i - (n - a.size)) { 1 }, b.getOrElse(i - (n - b.size)) { 1 }) }
        }
        fun add(a: Int, b: Int) = op(ADD, intArrayOf(a, b), bshape(shp(a), shp(b)), 11) { fb -> fb.startTable(2); fb.endTable() }
        fun mul(a: Int, b: Int) = op(MUL, intArrayOf(a, b), bshape(shp(a), shp(b)), 21) { fb -> fb.startTable(1); fb.endTable() }
        fun relu(x: Int) = op(RELU, intArrayOf(x), shp(x))
        /** CONV_2D: w is already filled as OHWI; SAME for k=3 (same as padding 1 on both sides), VALID for k=1 */
        fun conv(x: Int, co: Int, k: Int, relu: Boolean, bias: FloatArray, p: String, wFill: (ByteBuffer) -> Unit): Int {
            val s = shp(x); val ci = s[3]
            val w = g.floats("${p}_w", intArrayOf(co, k, k, ci), co * k * k * ci, wFill)
            val b = fl("${p}_b", bias)
            return op(CONV, intArrayOf(x, w, b), intArrayOf(s[0], s[1], s[2], co), 1) { fb ->
                fb.startTable(7); fb.addByte(0, (if (k == 3) 0 else 1).toByte(), 0); fb.addInt(1, 1, 0); fb.addInt(2, 1, 0)
                fb.addByte(3, (if (relu) 1 else 0).toByte(), 0); fb.endTable()
            }
        }
        fun avg(x: Int): Int {
            val s = shp(x)
            return op(AVG, intArrayOf(x), intArrayOf(s[0], s[1] / 2, s[2] / 2, s[3]), 5) { fb ->
                fb.startTable(6); fb.addByte(0, 1.toByte(), 0); fb.addInt(1, 2, 0); fb.addInt(2, 2, 0); fb.addInt(3, 2, 0); fb.addInt(4, 2, 0); fb.endTable()
            }
        }
        /** ConvTranspose k3 s2 p1 output_padding 1 = VALID (gives 2n+1) without the first row and column; w filled as [co][3][3][ci] */
        fun tconv(x: Int, co: Int, bias: FloatArray, p: String, wFill: (ByteBuffer) -> Unit): Int {
            val s = shp(x); val ci = s[3]; val oh = 2 * s[1] + 1; val ow = 2 * s[2] + 1
            val w = g.floats("${p}_w", intArrayOf(co, 3, 3, ci), co * 9 * ci, wFill)
            val y = op(TCONV, intArrayOf(i32("${p}_os", intArrayOf(s[0], oh, ow, co)), w, x, fl("${p}_b", bias)), intArrayOf(s[0], oh, ow, co), 49) { fb ->
                fb.startTable(4); fb.addByte(0, 1.toByte(), 0); fb.addInt(1, 2, 0); fb.addInt(2, 2, 0); fb.endTable()
            }
            val size = intArrayOf(s[0], 2 * s[1], 2 * s[2], co)
            return op(SLICE, intArrayOf(y, i32("b", intArrayOf(0, 1, 1, 0)), i32("s", size)), size)
        }
        fun concat(xs: IntArray): Int {
            val s = shp(xs[0]).copyOf(); s[3] = xs.sumOf { shp(it)[3] }
            return op(CONCAT, xs, s, 10) { fb -> fb.startTable(2); fb.addInt(0, 3, 0); fb.endTable() }
        }
    }

    private fun bn(o: MtkHubert.Onnx, n: MtkHubert.Node): Pair<FloatArray, FloatArray> {
        val gm = o.f32(n.inputs[1]); val bt = o.f32(n.inputs[2]); val mu = o.f32(n.inputs[3]); val v = o.f32(n.inputs[4])
        val a = FloatArray(gm.size) { (gm[it] / kotlin.math.sqrt(v[it] + 1e-5f)) }
        return a to FloatArray(gm.size) { bt[it] - mu[it] * a[it] }
    }

    /** Writes part one; returns the number of operators. t = number of frames (multiple of 32) */
    fun writeTflite(src: File, t: Int, out: File): Int {
        val o = MtkHubert.Onnx(src)
        val g = MtkVocoder.G(); val b = B(g)
        val x0 = g.input("mel", intArrayOf(1, t, 128, 1))
        val m = HashMap<String, Int>()
        val cons = HashMap<String, MutableList<MtkHubert.Node>>()
        for (n in o.order) for (i in n.inputs) cons.getOrPut(i) { ArrayList() } += n
        val fused = HashSet<MtkHubert.Node>()
        fun tin(name: String) = m[name] ?: error("RMVPE graph: tensor $name not found")
        var out0 = -1
        loop@ for (n in o.order) {
            if (n in fused) continue
            when (n.op) {
                "Constant" -> {}
                "Transpose", "Unsqueeze" -> {
                    require(n.name == "/Transpose" || n.name == "/Unsqueeze") { "RMVPE graph: unexpected ${n.op} ${n.name}" }
                    m[n.outputs[0]] = x0
                }
                "QuantizeLinear", "DequantizeLinear", "Pad" -> {
                    if (n.op == "Pad") require(n.inputs.size == 1 || n.inputs.drop(1).all { it.isEmpty() || o.has(it) }) { "RMVPE graph: Pad ${n.name}" }
                    m[n.outputs[0]] = tin(n.inputs[0])
                }
                "BatchNormalization" -> {   // only the input one is left (those of the decoder are folded into ConvTranspose)
                    val (a, c) = bn(o, n)
                    m[n.outputs[0]] = b.add(b.mul(tin(n.inputs[0]), b.fl("bna", a)), b.fl("bnb", c))
                }
                "QLinearConv" -> {
                    val xs = o.f32(n.inputs[1])[0]
                    val wI = o.init(n.inputs[3]); val wd = wI.dims; require(wI.type == 3) { "RMVPE convolution weights are not int8" }
                    // Read directly from the memory map while filling the graph (without copying about 90 MB of int8 weights to the Java heap first)
                    val wi = wI.ints; val wOff = wI.off
                    val wq: (Int) -> Int = if (wi != null) { i -> wi[i].toByte().toInt() } else { i -> o.b.get(wOff + i).toInt() }
                    val co = wd[0]; val ci = wd[1]; val k = wd[2]
                    require(wd.size == 4 && wd[3] == k && (k == 3 || k == 1)) { "RMVPE convolution ${n.name} shape ${wd.toList()}" }
                    val wsA = o.f32(n.inputs[4]); val ws = FloatArray(co) { wsA[if (wsA.size == 1) 0 else it] }
                    val wzA = o.zp(n.inputs[5]); val wz = FloatArray(co) { wzA[if (wzA.size == 1) 0 else it] }
                    val bias = if (n.inputs.size > 8 && n.inputs[8].isNotEmpty()) o.i32(n.inputs[8]).let { q -> FloatArray(co) { (q[it].toDouble() * xs * ws[it]).toFloat() } } else FloatArray(co)
                    // Fuse if the only consumer behind it (through DQ) is Relu
                    val dq = cons[n.outputs[0]].orEmpty()
                    val rl = if (dq.size == 1 && dq[0].op == "DequantizeLinear") cons[dq[0].outputs[0]].orEmpty().singleOrNull()?.takeIf { it.op == "Relu" } else null
                    val y = b.conv(tin(n.inputs[0]), co, k, rl != null, bias, "cv") { bb ->
                        for (oo in 0 until co) for (yy in 0 until k) for (xx in 0 until k) for (c in 0 until ci)
                            bb.putFloat((wq(((oo * ci + c) * k + yy) * k + xx) - wz[oo]) * ws[oo])
                    }
                    m[n.outputs[0]] = y
                    if (rl != null) { m[rl.outputs[0]] = y; fused += rl }
                    if (n.name == "/cnn/Conv_quant") { out0 = y; break@loop }
                }
                "Relu" -> m[n.outputs[0]] = b.relu(tin(n.inputs[0]))
                "Add" -> m[n.outputs[0]] = b.add(tin(n.inputs[0]), tin(n.inputs[1]))
                "AveragePool" -> m[n.outputs[0]] = b.avg(tin(n.inputs[0]))
                "ConvTranspose" -> {
                    val wn = n.inputs[1]; val wd = o.init(wn).dims; val ci = wd[0]; val co = wd[1]
                    require(wd.toList() == listOf(ci, co, 3, 3)) { "RMVPE transposed convolution ${n.name} shape ${wd.toList()}" }
                    val bnN = cons[n.outputs[0]].orEmpty().singleOrNull()?.takeIf { it.op == "BatchNormalization" } ?: error("RMVPE: no BN after ${n.name}")
                    val rl = cons[bnN.outputs[0]].orEmpty().singleOrNull()?.takeIf { it.op == "Relu" } ?: error("RMVPE: no Relu after ${bnN.name}")
                    val (a, c) = bn(o, bnN)
                    val wI = o.init(wn); require(wI.type == 1) { "RMVPE transposed convolution weights are not float" }; val wOff = wI.off
                    var y = b.tconv(tin(n.inputs[0]), co, c, "tc") { bb ->
                        for (oo in 0 until co) for (yy in 0 until 3) for (xx in 0 until 3) for (i in 0 until ci) bb.putFloat(o.b.getFloat(wOff + 4 * (((i * co + oo) * 3 + yy) * 3 + xx)) * a[oo])
                    }
                    y = b.relu(y)
                    m[rl.outputs[0]] = y; fused += bnN; fused += rl
                }
                "Concat" -> m[n.outputs[0]] = b.concat(IntArray(n.inputs.size) { tin(n.inputs[it]) })
                else -> error("RMVPE graph: unknown operator ${n.op} (${n.name})")
            }
        }
        require(out0 >= 0) { "RMVPE graph: /cnn/Conv_quant not found" }
        require(b.shp(out0).toList() == listOf(1, t, 128, 3)) { "RMVPE stage one output ${b.shp(out0).toList()}" }
        MtkVocoder.write(g, out0, out, "micmask_rmvpe")
        return g.ops.size
    }

    // ------------------------------------------------------------ Part two: writing the tail onnx (minimal protobuf)

    private class Pb {
        val o = ByteArrayOutputStream()
        fun v(x: Long) { var y = x; while (true) { if (y and 0x7f.inv().toLong() == 0L) { o.write(y.toInt()); return }; o.write(((y and 0x7f) or 0x80).toInt()); y = y ushr 7 } }
        fun tag(num: Int, w: Int) = v(((num shl 3) or w).toLong())
        fun int(num: Int, x: Long) { tag(num, 0); v(x) }
        fun bytes(num: Int, b: ByteArray) { tag(num, 2); v(b.size.toLong()); o.write(b) }
        fun str(num: Int, s: String) = bytes(num, s.toByteArray(Charsets.UTF_8))
        fun msg(num: Int, f: Pb.() -> Unit) = bytes(num, Pb().apply(f).o.toByteArray())
    }
    private fun Pb.node(op: String, ins: List<String>, outs: List<String>, attrs: Pb.() -> Unit = {}) = msg(1) {
        ins.forEach { str(1, it) }; outs.forEach { str(2, it) }; str(3, op + "_" + outs[0]); str(4, op); attrs()
    }
    private fun Pb.attrInt(name: String, x: Long) = msg(5) { str(1, name); int(3, x); int(20, 2) }
    private fun Pb.attrInts(name: String, xs: LongArray) = msg(5) { str(1, name); xs.forEach { int(8, it) }; int(20, 7) }
    private fun Pb.attrStr(name: String, s: String) = msg(5) { str(1, name); str(4, s); int(20, 3) }
    private fun Pb.tensor(name: String, dims: LongArray, type: Int, raw: ByteArray) = msg(5) { dims.forEach { int(1, it) }; int(2, type.toLong()); str(8, name); bytes(9, raw) }
    private fun Pb.vinfo(num: Int, name: String, dims: LongArray) = msg(num) {
        str(1, name); msg(2) { msg(1) { int(1, 1); msg(2) { dims.forEach { d -> msg(1) { int(1, d) } } } } }
    }
    private fun fbytes(a: FloatArray): ByteArray = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { bb -> a.forEach { bb.putFloat(it) } }.array()
    private fun lbytes(a: LongArray): ByteArray = ByteBuffer.allocate(a.size * 8).order(ByteOrder.LITTLE_ENDIAN).also { bb -> a.forEach { bb.putLong(it) } }.array()

    fun writeTail(src: File, t: Int, out: File) {
        val o = MtkHubert.Onnx(src)
        val gru = o.order.firstOrNull { it.op == "GRU" } ?: error("RMVPE: no GRU")
        val w = o.f32(gru.inputs[1]); val r = o.f32(gru.inputs[2]); val bb = o.f32(gru.inputs[3])
        require(o.init(gru.inputs[1]).dims.toList() == listOf(2, 768, 384) && o.init(gru.inputs[2]).dims.toList() == listOf(2, 768, 256)) { "RMVPE GRU: unexpected shape" }
        val mm = o.node("/fc/fc.1/MatMul_quant")
        val fq = o.i8arr(mm.inputs[3]); val fd = o.init(mm.inputs[3]).dims; require(fd.toList() == listOf(512, 360)) { "RMVPE fc shape ${fd.toList()}" }
        val fsA = o.f32(mm.inputs[4]); val fzA = o.zp(mm.inputs[5])
        val fw = FloatArray(512 * 360) { val c = it % 360; (fq[it] - fzA[if (fzA.size == 1) 0 else c]) * fsA[if (fsA.size == 1) 0 else c] }
        val fb = o.f32(o.initIn("/fc/fc.1/Add"))
        val tl = t.toLong()
        val model = Pb().apply {
            int(1, 8)   // ir_version
            msg(8) { str(1, ""); int(2, 17) }   // opset
            msg(7) {
                node("Transpose", listOf("x"), listOf("a")) { attrInts("perm", longArrayOf(0, 1, 3, 2)) }
                node("Reshape", listOf("a", "s1"), listOf("b"))
                node("Transpose", listOf("b"), listOf("c")) { attrInts("perm", longArrayOf(1, 0, 2)) }
                node("GRU", listOf("c", "W", "R", "B"), listOf("y")) { attrStr("direction", "bidirectional"); attrInt("hidden_size", 256); attrInt("linear_before_reset", 1) }
                node("Transpose", listOf("y"), listOf("d")) { attrInts("perm", longArrayOf(2, 0, 1, 3)) }
                node("Reshape", listOf("d", "s2"), listOf("e"))
                node("MatMul", listOf("e", "FW"), listOf("f"))
                node("Add", listOf("f", "FB"), listOf("g"))
                node("Sigmoid", listOf("g"), listOf("out"))
                str(2, "rmvpe_tail")
                tensor("s1", longArrayOf(3), 7, lbytes(longArrayOf(1, tl, 384)))
                tensor("s2", longArrayOf(3), 7, lbytes(longArrayOf(1, tl, 512)))
                tensor("W", longArrayOf(2, 768, 384), 1, fbytes(w))
                tensor("R", longArrayOf(2, 768, 256), 1, fbytes(r))
                tensor("B", longArrayOf(2, 1536), 1, fbytes(bb))
                tensor("FW", longArrayOf(512, 360), 1, fbytes(fw))
                tensor("FB", longArrayOf(360), 1, fbytes(fb))
                vinfo(11, "x", longArrayOf(1, tl, 128, 3))
                vinfo(12, "out", longArrayOf(1, tl, 360))
            }
        }
        out.writeBytes(model.o.toByteArray())
    }

    // ------------------------------------------------------------ Running

    private class CacheCtx(private val dir: File) : android.content.ContextWrapper(null) {
        override fun getCacheDir(): File = dir
    }

    class Rm internal constructor(private val env: Environment, private val m: CompiledModel, private val ort: OrtEnvironment,
                                  val tail: OrtSession, override val t: Int, override var desc: String, private val closeTail: (OrtSession) -> Unit) : NpuRmvpe {
        private val ins = m.createInputBuffers()
        private val outs = m.createOutputBuffers()
        private val tr = FloatArray(t * 128)
        /** flat = [mel][frames] of Rmvpe.padMel, flattened (t frames) → salience [t·360] */
        @Synchronized override fun run(flat: FloatArray): FloatArray {
            require(flat.size == 128 * t) { "RMVPE NPU input ${flat.size} ≠ ${128 * t}" }
            for (mm in 0 until 128) { val o = mm * t; for (f in 0 until t) tr[f * 128 + mm] = flat[o + f] }
            ins[0].writeFloat(tr); MtkVocoder.infer { m.run(ins, outs) }
            val h = outs[0].readFloat()
            OnnxTensor.createTensor(ort, FloatBuffer.wrap(h), longArrayOf(1, t.toLong(), 128, 3)).use { x ->
                tail.run(mapOf("x" to x)).use { res -> return (res.get(0) as OnnxTensor).floatBuffer.let { fb -> FloatArray(fb.remaining()).also { fb.get(it) } } }
            }
        }
        override fun close() {
            ins.forEach { runCatching { it.close() } }; outs.forEach { runCatching { it.close() } }
            runCatching { m.close() }; runCatching { env.close() }; runCatching { closeTail(tail) }
        }
    }

    private fun cosine(a: FloatArray, b: FloatArray, frames: Int): Double {
        var sum = 0.0
        for (i in 0 until frames) {
            var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (j in 0 until 360) { val x = a[i * 360 + j].toDouble(); val y = b[i * 360 + j].toDouble(); ab += x * y; aa += x * x; bb += y * y }
            sum += ab / kotlin.math.sqrt(aa * bb + 1e-30)
        }
        return sum / maxOf(frames, 1)
    }

    /**
     * Opens the Dimensity NPU RMVPE. t = number of frames (after padMel); mels = padMel inputs for the check; frames = real number of frames per piece (only these are compared);
     * ref = salience of the CPU version ([t·360]); mkTail = opens the tail onnx with LiveRvc's session options.
     * Files: <stem>.mtkrmv<T>_<VERSION>.tflite / .tail.onnx / .cache/ / .json
     */
    fun open(src: File, t: Int, ort: OrtEnvironment, mels: List<FloatArray>, frames: Int, ref: (FloatArray) -> FloatArray,
             mkTail: (File) -> OrtSession, closeTail: (OrtSession) -> Unit): Rm? {
        if (!MtkVocoder.supported) return null
        val base = File(src.parentFile, src.name.removeSuffix(".onnx") + ".mtkrmv${t}_${MtkVocoder.VERSION}")
        val meta = File(base.path + ".json")
        if (!MtkVocoder.crashEnter(base, meta, "Dimensity NPU pitch")) return null
        try { return openBody(src, t, ort, base, meta, mels, frames, ref, mkTail, closeTail) } finally { MtkVocoder.crashExit(base) }
    }

    /**
     * mtknpu8: only "write the graph + compile into the cache for the first time", no session, no check. Runs alongside the first compilation of HuBERT when voice changing starts
     * (measured on MT6993: HuBERT 16.4 s + pitch 12.8 s, one after the other about 36 s); after that [open] loads from the cache.
     * Does nothing if there is a complete cache / it was judged unusable / it crashed on this phone. Returns whether it really compiled.
     */
    fun precompile(src: File, t: Int): Boolean {
        if (!MtkVocoder.supported) return false
        val lib = MtkVocoder.libDir() ?: return false
        val base = File(src.parentFile, src.name.removeSuffix(".onnx") + ".mtkrmv${t}_${MtkVocoder.VERSION}")
        val meta = File(base.path + ".json")
        val mj = if (meta.isFile) runCatching { org.json.JSONObject(meta.readText()) }.getOrNull() else null
        if (mj?.optBoolean("ok", true) == false) return false
        val tfl = File(base.path + ".tflite"); val tailF = File(base.path + ".tail.onnx"); val cache = File(base.path + ".cache")
        if (tfl.isFile && tfl.length() > 0 && tailF.isFile && File(cache.path + ".ok").isFile && !cache.listFiles().isNullOrEmpty()) return false
        if (!MtkVocoder.crashEnter(base, meta, "Dimensity NPU pitch (compiling ahead)")) return false
        try {
            val t0 = System.nanoTime()
            if (!tfl.isFile || tfl.length() == 0L || !tailF.isFile || tailF.length() == 0L) {
                runCatching { writeTflite(src, t, tfl); MtkVocoder.atomicWrite(tailF) { f -> writeTail(src, t, f) } }
                    .onFailure { tfl.delete(); tailF.delete(); L.w("Dimensity NPU pitch, compiling ahead: writing the graph failed (${it.message}), trying again the normal way when voice changing starts"); return false }
                cache.deleteRecursively()
            }
            MtkVocoder.cacheGuard(cache, "Dimensity NPU pitch")
            cache.mkdirs()
            if (!cache.listFiles().isNullOrEmpty()) return false
            runCatching { android.system.Os.setenv("TMPDIR", File(cache.parentFile, ".npu_tmp").apply { mkdirs() }.absolutePath, true) }
            val opts = mapOf(Environment.Option.DispatchLibraryDir to lib, Environment.Option.CompilerPluginLibraryDir to lib)
            val env = runCatching { Environment.create(CacheCtx(cache), opts, true) }.getOrNull() ?: return false
            try {
                val m = runCatching { CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env) }
                    .onFailure { L.w("Dimensity NPU pitch: compiling ahead failed (${it.message?.take(120)}), trying again the normal way when voice changing starts"); cache.deleteRecursively() }.getOrNull() ?: return false
                runCatching { m.close() }
            } finally { runCatching { env.close() } }
            MtkVocoder.cacheOk(cache)
            L.i("Dimensity NPU pitch: compiled ahead alongside HuBERT in ${(System.nanoTime() - t0) / 1_000_000}ms (cache ${cache.walkTopDown().filter { it.isFile }.sumOf { it.length() } shr 20} MB)")
            return true
        } finally { MtkVocoder.crashExit(base) }
    }

    private fun openBody(src: File, t: Int, ort: OrtEnvironment, base: File, meta: File, mels: List<FloatArray>, frames: Int,
                         ref: (FloatArray) -> FloatArray, mkTail: (File) -> OrtSession, closeTail: (OrtSession) -> Unit): Rm? {
        val lib = MtkVocoder.libDir() ?: run { L.w("Dimensity NPU pitch: LiteRT MediaTek library not found"); return null }
        val mj = if (meta.isFile) runCatching { org.json.JSONObject(meta.readText()) }.getOrNull() else null
        if (mj?.optBoolean("ok", true) == false) { L.w("Dimensity NPU pitch: judged unusable earlier (${mj.optString("why")}); delete ${meta.name} to try again"); return null }
        val soc = MtkVocoder.soc()
        val tfl = File(base.path + ".tflite"); val tailF = File(base.path + ".tail.onnx"); val cache = File(base.path + ".cache")
        fun bad(why: String, e: Throwable? = null): Rm? {
            if (e != null) L.e("Dimensity NPU pitch: $why", e) else L.w("Dimensity NPU pitch: $why")
            runCatching { meta.writeText(org.json.JSONObject().put("ok", false).put("why", why + (e?.message?.take(160)?.let { ": $it" } ?: "")).put("soc", soc).toString()) }
            return null
        }
        var writeMs = 0L
        if (!tfl.isFile || tfl.length() == 0L || !tailF.isFile || tailF.length() == 0L) {
            val t0 = System.nanoTime()
            // mtknpu5: the tail is also written to a temporary file and renamed (it used to be written directly; leaving halfway left half a file, the next session failed and it was judged unusable)
            val nOps = try { writeTflite(src, t, tfl).also { MtkVocoder.atomicWrite(tailF) { f -> writeTail(src, t, f) } } } catch (e: Throwable) { tfl.delete(); tailF.delete(); return bad("writing the graph failed", e) }
            writeMs = (System.nanoTime() - t0) / 1_000_000
            L.i("Dimensity NPU pitch: wrote ${tfl.name} (${tfl.length() shr 20} MB, $nOps operators) + tail ${tailF.length() shr 10} KB, ${writeMs}ms")
            cache.deleteRecursively()
        }
        val tail = try { mkTail(tailF) } catch (e: Throwable) { tailF.delete(); return bad("creating the session for the tail (GRU) failed", e) }
        MtkVocoder.cacheGuard(cache, "Dimensity NPU pitch")
        cache.mkdirs()
        val fresh = cache.listFiles().isNullOrEmpty()
        runCatching { android.system.Os.setenv("TMPDIR", File(cache.parentFile, ".npu_tmp").apply { mkdirs() }.absolutePath, true) }
        val t1 = System.nanoTime()
        val held = MtkVocoder.loadGate(fresh, "Dimensity NPU pitch")
        val opts = mapOf(Environment.Option.DispatchLibraryDir to lib, Environment.Option.CompilerPluginLibraryDir to lib)
        val env = try { Environment.create(CacheCtx(cache), opts, true) } catch (e: Throwable) { MtkVocoder.unloadGate(held); closeTail(tail); L.e("Dimensity NPU pitch: creating the LiteRT environment failed", e); return null }
        val m = try { CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env) } catch (e: Throwable) { MtkVocoder.unloadGate(held);
            runCatching { env.close() }; closeTail(tail); cache.deleteRecursively(); return bad("building the model failed ($soc)", e)
        }
        MtkVocoder.unloadGate(held)
        val loadMs = (System.nanoTime() - t1) / 1_000_000
        val cacheMb = (cache.walkTopDown().filter { it.isFile }.sumOf { it.length() } shr 20)
        val rm = try { Rm(env, m, ort, tail, t, "", closeTail) } catch (e: Throwable) { runCatching { m.close() }; runCatching { env.close() }; closeTail(tail); return bad("creating the input/output buffers failed", e) }
        val runMs = try {
            val x = mels.first(); rm.run(x)
            List(3) { val a = System.nanoTime(); rm.run(x); (System.nanoTime() - a) / 1e6 }.sorted()[1]
        } catch (e: Throwable) { rm.close(); cache.deleteRecursively(); return bad("trial run failed ($soc)", e) }
        rm.desc = "Dimensity NPU (LiteRT ${MtkVocoder.VERSION.substringAfter('-')}) fp16 · $soc · T=$t · " +
            (if (fresh) "first compilation ${loadMs}ms" else "loaded from the cache in ${loadMs}ms") + " · cache $cacheMb MB · one run (with the CPU tail) %.1fms".format(runMs) +
            (if (writeMs > 0) " · graph written in ${writeMs}ms" else "")
        L.i("Dimensity NPU pitch: ${rm.desc}")
        if (mj == null) {
            val each = ArrayList<String>()
            val cos = try {
                mels.map { x -> cosine(ref(x), rm.run(x), frames).also { each += "%.4f".format(it) } }.average()
            } catch (e: Throwable) { rm.close(); return bad("error during the check", e) }
            val ok = cos >= CHECK_COS
            val why = "mean cosine of the salience against the CPU version ${"%.4f".format(cos)} (${mels.size} samples ${each.joinToString("/")}, threshold $CHECK_COS)"
            L.i("Dimensity NPU pitch check: $why → ${if (ok) "passed" else "failed"}")
            runCatching { meta.writeText(org.json.JSONObject().put("ok", ok).put("why", why).put("cos", cos).put("soc", soc).put("runMs", runMs).toString()) }
            if (!ok) { rm.close(); cache.deleteRecursively(); tfl.delete(); tailF.delete(); return null }
        }
        MtkVocoder.cacheOk(cache)
        return rm
    }
}
