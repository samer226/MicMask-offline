package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * RMVPE (pitch) on the Snapdragon NPU (QNN HTP fp16, 2.1.4-alpha.7, in testing). Split as in [MtkRmvpe]:
 *  - part one (QNN): writes a static fp32 NCHW onnx from rmvpe_q8.onnx on the phone (weights in an external .data):
 *    mel [1,1,T,128] → U-Net (QLinearConv dequantized into Conv, ConvTranspose + BN folded into the weights, output_padding 1) → cnn convolution
 *    → Transpose → [1,T,128,3]. The ORT QNN EP makes a context cache from it (as in QnnHubert), then the onnx in between is deleted.
 *    The complete graph used to fail on HTP because of QLinearConv / GRU / dynamic shapes; all three are gone here.
 *  - part two (CPU): the same tail as on Dimensity, written by [MtkRmvpe.writeTail] (GRU + fc + Sigmoid).
 * Sandbox prototype work/q9conv/rmvpe2onnx.py (part one in ORT on the CPU + tail against the complete rmvpe_q8: salience cosine 0.995–0.9998,
 * voiced decision different in 3 frames over 5 pieces, median f0 difference 0.4–1.7 cents; same as the Dimensity tflite). Whether HTP takes all of it hasn't been verified on a phone.
 */
object QnnRmvpe {
    const val CHECK_COS = 0.97

    // ------------------------------------------------------------ Writing the onnx of part one (external weights)

    internal class Pb {
        val o = ByteArrayOutputStream()
        fun v(x: Long) { var y = x; while (true) { if (y and 0x7f.inv().toLong() == 0L) { o.write(y.toInt()); return }; o.write(((y and 0x7f) or 0x80).toInt()); y = y ushr 7 } }
        fun tag(num: Int, w: Int) = v(((num shl 3) or w).toLong())
        fun int(num: Int, x: Long) { tag(num, 0); v(x) }
        fun bytes(num: Int, b: ByteArray) { tag(num, 2); v(b.size.toLong()); o.write(b) }
        fun str(num: Int, s: String) = bytes(num, s.toByteArray(Charsets.UTF_8))
        fun msg(num: Int, f: Pb.() -> Unit) = bytes(num, Pb().apply(f).o.toByteArray())
        fun f32(num: Int, x: Float) { tag(num, 5); val b = java.lang.Float.floatToIntBits(x); for (i in 0 until 4) o.write((b ushr (8 * i)) and 0xff) }
    }

    internal class W(val data: File) : java.io.Closeable {
        val nodes = Pb(); val inits = Pb()
        private val os = BufferedOutputStream(FileOutputStream(data), 1 shl 20)
        private var off = 0L; private var k = 0
        private val buf = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        fun nm(p: String) = "${p}_${++k}"
        /** Writes one fp32 initializer to .data (float by float, without the whole weight block on the Java heap) */
        fun init(p: String, dims: IntArray, count: Int, gen: (Int) -> Float): String {
            val name = nm(p); val start = off
            for (i in 0 until count) {
                if (!buf.hasRemaining()) { os.write(buf.array(), 0, buf.position()); buf.clear() }
                buf.putFloat(gen(i))
            }
            os.write(buf.array(), 0, buf.position()); buf.clear()
            off += count * 4L
            inits.msg(5) {
                dims.forEach { int(1, it.toLong()) }; int(2, 1); str(8, name)
                msg(13) { str(1, "location"); str(2, data.name) }
                msg(13) { str(1, "offset"); str(2, start.toString()) }
                msg(13) { str(1, "length"); str(2, (count * 4L).toString()) }
                int(14, 1)
            }
            return name
        }
        fun node(op: String, ins: List<String>, out: String, attrs: Pb.() -> Unit = {}) = nodes.msg(1) {
            ins.forEach { str(1, it) }; str(2, out); str(3, out); str(4, op); attrs()
        }
        fun nodeDom(op: String, dom: String, ins: List<String>, out: String, attrs: Pb.() -> Unit = {}) = nodes.msg(1) {
            ins.forEach { str(1, it) }; str(2, out); str(3, out); str(4, op); attrs(); str(7, dom)
        }
        /** Small constants (shapes and so on) are embedded in the model: int64 */
        fun i64(p: String, xs: LongArray): String {
            val name = nm(p); val bb = ByteBuffer.allocate(8 * xs.size).order(ByteOrder.LITTLE_ENDIAN); xs.forEach { bb.putLong(it) }
            inits.msg(5) { int(1, xs.size.toLong()); int(2, 7); str(8, name); bytes(9, bb.array()) }
            return name
        }
        /** Small constant: fp32 scalar */
        fun f1(p: String, x: Float): String {
            val name = nm(p); val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(x)
            inits.msg(5) { int(2, 1); str(8, name); bytes(9, bb.array()) }
            return name
        }
        override fun close() = os.close()
    }
    internal fun Pb.ints(name: String, xs: IntArray) = msg(5) { str(1, name); xs.forEach { int(8, it.toLong()) }; int(20, 7) }
    internal fun Pb.i1(name: String, x: Long) = msg(5) { str(1, name); int(3, x); int(20, 2) }
    internal fun Pb.fl(name: String, x: Float) = msg(5) { str(1, name); f32(2, x); int(20, 1) }
    internal fun Pb.vinfo(num: Int, name: String, dims: IntArray) = msg(num) {
        str(1, name); msg(2) { msg(1) { int(1, 1); msg(2) { dims.forEach { d -> msg(1) { int(1, d.toLong()) } } } } }
    }

    private fun bn(o: MtkHubert.Onnx, n: MtkHubert.Node): Pair<FloatArray, FloatArray> {
        val gm = o.f32(n.inputs[1]); val bt = o.f32(n.inputs[2]); val mu = o.f32(n.inputs[3]); val v = o.f32(n.inputs[4])
        val a = FloatArray(gm.size) { (gm[it] / kotlin.math.sqrt(v[it] + 1e-5f)) }
        return a to FloatArray(gm.size) { bt[it] - mu[it] * a[it] }
    }

    /** Writes part one to out (small onnx) + data (weights); returns the number of nodes */
    fun writeHead(src: File, t: Int, out: File, data: File): Int {
        val o = MtkHubert.Onnx(src)
        val cons = HashMap<String, MutableList<MtkHubert.Node>>()
        for (n in o.order) for (i in n.inputs) cons.getOrPut(i) { ArrayList() } += n
        val fused = HashSet<MtkHubert.Node>()
        val m = HashMap<String, String>()
        fun tin(name: String) = m[name] ?: error("RMVPE graph: tensor $name not found")
        var nNodes = 0
        var out0 = ""
        W(data).use { w ->
            fun node(op: String, ins: List<String>, p: String, attrs: Pb.() -> Unit = {}): String { val y = w.nm(p); w.node(op, ins, y, attrs); nNodes++; return y }
            loop@ for (n in o.order) {
                if (n in fused) continue
                when (n.op) {
                    "Constant" -> {}
                    "Transpose", "Unsqueeze" -> {
                        require(n.name == "/Transpose" || n.name == "/Unsqueeze") { "RMVPE graph: unexpected ${n.op} ${n.name}" }
                        m[n.outputs[0]] = "mel"
                    }
                    "QuantizeLinear", "DequantizeLinear", "Pad" -> m[n.outputs[0]] = tin(n.inputs[0])
                    "BatchNormalization" -> {
                        val (a, c) = bn(o, n); val ch = a.size
                        val y1 = node("Mul", listOf(tin(n.inputs[0]), w.init("bna", intArrayOf(1, ch, 1, 1), ch) { a[it] }), "bnm")
                        m[n.outputs[0]] = node("Add", listOf(y1, w.init("bnb", intArrayOf(1, ch, 1, 1), ch) { c[it] }), "bnb")
                    }
                    "QLinearConv" -> {
                        val xs = o.f32(n.inputs[1])[0]
                        val wI = o.init(n.inputs[3]); val wd = wI.dims; require(wI.type == 3) { "RMVPE convolution weights are not int8" }
                        val wi = wI.ints; val wOff = wI.off
                        val wq: (Int) -> Int = if (wi != null) { i -> wi[i].toByte().toInt() } else { i -> o.b.get(wOff + i).toInt() }
                        val co = wd[0]; val ci = wd[1]; val k = wd[2]
                        require(wd.size == 4 && wd[3] == k && (k == 3 || k == 1)) { "RMVPE convolution ${n.name} shape ${wd.toList()}" }
                        val wsA = o.f32(n.inputs[4]); val ws = FloatArray(co) { wsA[if (wsA.size == 1) 0 else it] }
                        val wzA = o.zp(n.inputs[5]); val wz = FloatArray(co) { wzA[if (wzA.size == 1) 0 else it] }
                        val bias = if (n.inputs.size > 8 && n.inputs[8].isNotEmpty()) o.i32(n.inputs[8]).let { q -> FloatArray(co) { (q[it].toDouble() * xs * ws[it]).toFloat() } } else FloatArray(co)
                        val per = ci * k * k
                        // The ONNX Conv weights [co][ci][k][k] have the same layout as the QLinearConv of the source
                        val wn = w.init("w", intArrayOf(co, ci, k, k), co * per) { i -> val oo = i / per; (wq(i) - wz[oo]) * ws[oo] }
                        val bn0 = w.init("b", intArrayOf(co), co) { bias[it] }
                        val p = if (k == 3) 1 else 0
                        var y = node("Conv", listOf(tin(n.inputs[0]), wn, bn0), "cv") { ints("kernel_shape", intArrayOf(k, k)); ints("pads", intArrayOf(p, p, p, p)) }
                        val dq = cons[n.outputs[0]].orEmpty()
                        val rl = if (dq.size == 1 && dq[0].op == "DequantizeLinear") cons[dq[0].outputs[0]].orEmpty().singleOrNull()?.takeIf { it.op == "Relu" } else null
                        if (rl != null) { y = node("Relu", listOf(y), "relu"); m[rl.outputs[0]] = y; fused += rl }
                        m[n.outputs[0]] = y
                        if (n.name == "/cnn/Conv_quant") { out0 = y; break@loop }
                    }
                    "Relu" -> m[n.outputs[0]] = node("Relu", listOf(tin(n.inputs[0])), "relu")
                    "Add" -> m[n.outputs[0]] = node("Add", listOf(tin(n.inputs[0]), tin(n.inputs[1])), "add")
                    "AveragePool" -> m[n.outputs[0]] = node("AveragePool", listOf(tin(n.inputs[0])), "avg") {
                        ints("kernel_shape", intArrayOf(2, 2)); ints("strides", intArrayOf(2, 2))
                    }
                    "ConvTranspose" -> {
                        val wn = n.inputs[1]; val wI = o.init(wn); val wd = wI.dims; val ci = wd[0]; val co = wd[1]
                        require(wd.toList() == listOf(ci, co, 3, 3)) { "RMVPE transposed convolution ${n.name} shape ${wd.toList()}" }
                        require(wI.type == 1) { "RMVPE transposed convolution weights are not float" }
                        val bnN = cons[n.outputs[0]].orEmpty().singleOrNull()?.takeIf { it.op == "BatchNormalization" } ?: error("RMVPE: no BN after ${n.name}")
                        val rl = cons[bnN.outputs[0]].orEmpty().singleOrNull()?.takeIf { it.op == "Relu" } ?: error("RMVPE: no Relu after ${bnN.name}")
                        val (a, c) = bn(o, bnN); val wOff = wI.off
                        // The ONNX ConvTranspose weights [ci][co][3][3] (as in the source), multiplied by the BN factor per output channel
                        val tw = w.init("tw", intArrayOf(ci, co, 3, 3), ci * co * 9) { i -> o.b.getFloat(wOff + 4 * i) * a[(i / 9) % co] }
                        val tb = w.init("tb", intArrayOf(co), co) { c[it] }
                        val y = node("ConvTranspose", listOf(tin(n.inputs[0]), tw, tb), "tc") {
                            ints("kernel_shape", intArrayOf(3, 3)); ints("strides", intArrayOf(2, 2))
                            ints("pads", intArrayOf(1, 1, 1, 1)); ints("output_padding", intArrayOf(1, 1))
                        }
                        m[rl.outputs[0]] = node("Relu", listOf(y), "relu"); fused += bnN; fused += rl
                    }
                    "Concat" -> m[n.outputs[0]] = node("Concat", n.inputs.map { tin(it) }, "cat") { i1("axis", 1) }
                    else -> error("RMVPE graph: unknown operator ${n.op} (${n.name})")
                }
            }
            require(out0.isNotEmpty()) { "RMVPE graph: /cnn/Conv_quant not found" }
            w.node("Transpose", listOf(out0), "out") { ints("perm", intArrayOf(0, 2, 3, 1)) }; nNodes++
            val model = Pb().apply {
                int(1, 8)   // ir_version
                str(2, "micmask")
                msg(7) {
                    this.o.write(w.nodes.o.toByteArray())
                    str(2, "micmask_rmvpe_qnn")
                    this.o.write(w.inits.o.toByteArray())
                    vinfo(11, "mel", intArrayOf(1, 1, t, 128))
                    vinfo(12, "out", intArrayOf(1, t, 128, 3))
                }
                msg(8) { str(1, ""); int(2, 17) }   // opset 17
            }
            out.writeBytes(model.o.toByteArray())
        }
        return nNodes
    }

    // ------------------------------------------------------------ Running

    class Rm internal constructor(private val ort: OrtEnvironment, private val head: OrtSession, val tail: OrtSession,
                                  override val t: Int, override var desc: String, private val closeTail: (OrtSession) -> Unit) : NpuRmvpe {
        private val tr = FloatArray(t * 128)
        @Synchronized override fun run(flat: FloatArray): FloatArray {
            require(flat.size == 128 * t) { "RMVPE NPU input ${flat.size} ≠ ${128 * t}" }
            for (mm in 0 until 128) { val o = mm * t; for (f in 0 until t) tr[f * 128 + mm] = flat[o + f] }
            val h = OnnxTensor.createTensor(ort, FloatBuffer.wrap(tr), longArrayOf(1, 1, t.toLong(), 128)).use { x ->
                head.run(mapOf(head.inputNames.first() to x)).use { res -> (res.get(0) as OnnxTensor).floatBuffer.let { fb -> FloatArray(fb.remaining()).also { fb.get(it) } } }
            }
            OnnxTensor.createTensor(ort, FloatBuffer.wrap(h), longArrayOf(1, t.toLong(), 128, 3)).use { x ->
                tail.run(mapOf("x" to x)).use { res -> return (res.get(0) as OnnxTensor).floatBuffer.let { fb -> FloatArray(fb.remaining()).also { fb.get(it) } } }
            }
        }
        override fun close() { runCatching { head.close() }; runCatching { closeTail(tail) } }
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

    private fun opts(dir: File, gen: File?, threads: Int = 2): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        setIntraOpNumThreads(threads); setInterOpNumThreads(1)
        addQnn(mapOf(
            "backend_path" to File(dir, "libQnnHtp.so").absolutePath,
            "htp_performance_mode" to "burst",
            "enable_htp_fp16_precision" to "1",
            "htp_graph_finalization_optimization_mode" to "3",
        ))
        if (gen != null) {
            addConfigEntry("ep.context_enable", "1")
            addConfigEntry("ep.context_file_path", gen.absolutePath)
            addConfigEntry("ep.context_embed_mode", "1")
        }
    }

    /**
     * Opens the Snapdragon NPU RMVPE. Parameters as in [MtkRmvpe.open]; dir = folder of the QNN runtime libraries.
     * Files: <stem>.qnnrmv<T>_<arch>_<QNN version>.ctx.onnx / .tail.onnx / .json (the .head.onnx(.data) in between is deleted afterwards;
     * if some nodes stay on the CPU, .data has to stay for them, with the same name prefix)
     */
    fun open(env: OrtEnvironment, dir: File, src: File, t: Int, mels: List<FloatArray>, frames: Int, ref: (FloatArray) -> FloatArray,
             mkTail: (File) -> OrtSession, closeTail: (OrtSession) -> Unit): Rm? {
        val arch = QnnPack.deviceArch() ?: return null
        val base = File(src.parentFile, src.name.removeSuffix(".onnx") + ".qnnrmv${t}_${arch}_${QnnPack.VERSION}")
        val meta = File(base.path + ".json")
        if (!MtkVocoder.crashEnter(base, meta, "Snapdragon NPU pitch")) return null
        try { return openBody(env, dir, src, t, base, meta, mels, frames, ref, mkTail, closeTail) } finally { MtkVocoder.crashExit(base) }
    }

    private fun openBody(env: OrtEnvironment, dir: File, src: File, t: Int, base: File, meta: File, mels: List<FloatArray>, frames: Int,
                         ref: (FloatArray) -> FloatArray, mkTail: (File) -> OrtSession, closeTail: (OrtSession) -> Unit): Rm? {
        val mj = if (meta.isFile) runCatching { org.json.JSONObject(meta.readText()) }.getOrNull() else null
        if (mj?.optBoolean("ok", true) == false) { L.w("Snapdragon NPU pitch: judged unusable earlier (${mj.optString("why")}); delete ${meta.name} to try again"); return null }
        val soc = QnnPack.deviceSoc() ?: "?"
        val ctx = File(base.path + ".ctx.onnx"); val tailF = File(base.path + ".tail.onnx")
        val headF = File(base.path + ".head.onnx"); val dataF = File(base.path + ".head.onnx.data")
        fun bad(why: String, e: Throwable? = null): Rm? {
            if (e != null) L.e("Snapdragon NPU pitch: $why", e) else L.w("Snapdragon NPU pitch: $why")
            runCatching { meta.writeText(org.json.JSONObject().put("ok", false).put("why", why + (e?.message?.take(160)?.let { ": $it" } ?: "")).put("soc", soc).toString()) }
            return null
        }
        if (!tailF.isFile || tailF.length() == 0L) {
            try { MtkVocoder.atomicWrite(tailF) { MtkRmvpe.writeTail(src, t, it) } } catch (e: Throwable) { return bad("writing the tail failed", e) }
        }
        var genMs = 0L
        if (!ctx.isFile || ctx.length() == 0L) {
            val t0 = System.nanoTime()
            val nNodes = try { writeHead(src, t, headF, dataF) } catch (e: Throwable) { headF.delete(); dataF.delete(); return bad("writing the graph failed", e) }
            L.i("Snapdragon NPU pitch: wrote ${headF.name} ($nNodes nodes, weights ${dataF.length() shr 20} MB, ${(System.nanoTime() - t0) / 1_000_000}ms)")
            val tmp = File(ctx.path + ".tmp"); tmp.delete()
            try { env.createSession(headF.absolutePath, opts(dir, tmp)).close() } catch (e: Throwable) {
                tmp.delete(); headF.delete(); dataF.delete(); return bad("generating the QNN context failed ($soc)", e)
            }
            if (!tmp.isFile || tmp.length() == 0L || !tmp.renameTo(ctx)) { tmp.delete(); headF.delete(); dataF.delete(); return bad("no QNN context file was generated") }
            genMs = (System.nanoTime() - t0) / 1_000_000
            val sum = QnnHubert.ctxSummaryOf(ctx)
            L.i("Snapdragon NPU pitch: generated the QNN context ${ctx.name} (${ctx.length() shr 20} MB, ${genMs}ms); $sum")
            headF.delete()
            // If everything is on the NPU the weights in between aren't needed any more; nodes that stay on the CPU still read .data
            if (Regex("CPU nodes 0\\b").containsMatchIn(sum)) dataF.delete()
        }
        val tail = try { mkTail(tailF) } catch (e: Throwable) { tailF.delete(); return bad("creating the session for the tail (GRU) failed", e) }
        val t1 = System.nanoTime()
        val head = try { env.createSession(ctx.absolutePath, opts(dir, null)) } catch (e: Throwable) {
            closeTail(tail); L.e("Snapdragon NPU pitch: loading from the cache failed, deleting it to rebuild it next time", e); ctx.delete(); dataF.delete(); return null
        }
        val loadMs = (System.nanoTime() - t1) / 1_000_000
        val rm = Rm(env, head, tail, t, "", closeTail)
        val runMs = try {
            val x = mels.first(); rm.run(x)
            List(3) { val a = System.nanoTime(); rm.run(x); (System.nanoTime() - a) / 1e6 }.sorted()[1]
        } catch (e: Throwable) { rm.close(); return bad("trial run failed ($soc)${QnnHubert.qnnErrName(e.message).let { if (it.isEmpty()) "" else " $it" }}", e) }
        rm.desc = "Snapdragon NPU (QNN ${QnnPack.VERSION} HTP) fp16 · $soc · T=$t · " + (if (genMs > 0) "first generation ${genMs}ms" else "loaded from the cache in ${loadMs}ms") +
            " · one run (with the CPU tail) %.1fms".format(runMs)
        L.i("Snapdragon NPU pitch: ${rm.desc}")
        if (mj == null) {
            val each = ArrayList<String>()
            val cos = try { mels.map { x -> cosine(ref(x), rm.run(x), frames).also { each += "%.4f".format(it) } }.average() }
                catch (e: Throwable) { rm.close(); return bad("error during the check", e) }
            val ok = cos >= CHECK_COS
            val why = "mean cosine of the salience against the CPU version ${"%.4f".format(cos)} (${mels.size} samples ${each.joinToString("/")}, threshold $CHECK_COS)"
            L.i("Snapdragon NPU pitch check: $why → ${if (ok) "passed" else "failed"}")
            runCatching { meta.writeText(org.json.JSONObject().put("ok", ok).put("why", why).put("cos", cos).put("soc", soc).put("runMs", runMs).toString()) }
            if (!ok) { rm.close(); ctx.delete(); dataF.delete(); return null }
        }
        return rm
    }
}
