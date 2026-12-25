package com.taocrypt.micmask

import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.flatbuffers.FlatBufferBuilder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Dimensity NPU vocoder (MediaTek NeuroPilot, through LiteRT CompiledModel + litert-npu-runtime-mediatek). Since 2.1.4-alpha.7, in testing.
 *
 * Same idea as the Snapdragon NPU vocoder (QnnVocoder): the dec graph is written on the phone from the MMVOC16 weights of the split and run in fp16 by the NPU;
 * the 48k resampling tail stays on the CPU (measured with perftest: a graph with the tail is calculated wrongly on the Dimensity NPU, 2.6 dB). Differences:
 *  - the graph is written directly as .tflite (FlatBuffer by hand), layout NWC: z [1,1,T,C], h<i> [1,1,L_i,s_i] (the original order of har, no polyphase reordering on the CPU),
 *    output y [1,1,T·upp,1]; only CONV_2D / TRANSPOSE_CONV / LEAKY_RELU / ADD / MUL / TANH, no TRANSPOSE, RESHAPE or SLICE.
 *    Sandbox prototype (the same model has 395 operators from onnx2tf → 204 written this way) against ORT on the CPU: 115.8 dB (a 40k voice) / 110.6 dB (default voice, 48k).
 *  - no component to download: LiteRT and MediaTek's dispatch / compiler plugin come with the app (Google Maven, Apache-2.0); NeuronAdapter is the one of the phone's system.
 *  - compiled on the device once per voice + block length (about 4 s measured with perftest); the cache is in <split folder>/<stem>.mtk<T>_<version>.cache/, later loads take about 0.1 s.
 *  - compared once with the native fp32 vocoder (fixed samples + hysteresis, limits as in QnnVocoder); if it fails the result is remembered and it isn't tried again.
 * Only used if "Vocoder" is set to NPU (never in automatic mode, so the default behavior on Dimensity doesn't change during testing).
 */
object MtkVocoder {
    /** Part of the cache file name: rebuilt if the way the graph is written or the LiteRT version changes */
    const val VERSION = "g1-lrt242"
    private const val RULE = 1

    private val verdicts = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /**
     * mtknpu8: read/write gate for the Dimensity NPU inside the process. Inference (vocoder / HuBERT / pitch) takes the read lock and may run in parallel; loading a new model from the cache takes the write lock,
     * so no new inference starts meanwhile. Measured on MT6991 (12-12 23:34): during a hot switch the NPU vocoder of the new voice was loaded in the background while the old voice was running on the NPU;
     * one block of the old voice took 3002 ms and preparing the new model 3443 ms (about 0.6 s on the same phone without the clash), so the old voice had dropouts + 2.3 s of backlog.
     * The first compilation (empty cache) doesn't take the write lock: it takes 4–16 s and would stop the old voice completely; the write lock waits at most [GATE_WAIT_MS], then goes on without it.
     */
    @PublishedApi internal val gate = java.util.concurrent.locks.ReentrantReadWriteLock(true)
    private const val GATE_WAIT_MS = 1500L
    internal inline fun <T> infer(block: () -> T): T { val l = gate.readLock(); l.lock(); try { return block() } finally { l.unlock() } }
    /** Takes the write lock when loading from the cache; returns whether it was taken (if so, [unloadGate] is needed) */
    internal fun loadGate(fresh: Boolean, what: String): Boolean {
        if (fresh) return false
        val ok = runCatching { gate.writeLock().tryLock(GATE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!ok) L.w("$what: waited more than ${GATE_WAIT_MS}ms for a gap in the NPU inference, loading now")
        return ok
    }
    internal fun unloadGate(held: Boolean) { if (held && gate.isWriteLockedByCurrentThread) gate.writeLock().unlock() }
    private val rejectSnr = ThreadLocal<Double?>()
    fun lastRejectSnr(): Double? = rejectSnr.get()
    /** Why the last [open] gave no NPU vocoder (null = success, or not supported on this phone):
     *  trial = trial run failed / build = building the model failed / env = environment failed / buffer = buffers failed / write = writing the graph failed / lib = library not found /
     *  verdict = judged unusable earlier (not the comparison) / crash = crash protection / snr = failed the comparison ([NpuVocFallback.SNR]) */
    private val failWhy = ThreadLocal<String?>()
    fun lastFail(): String? = failWhy.get()
    /** App version noted in the verdict file (a failed trial run no longer counts in another version, see [NpuTrialVerdict]) */
    private val appVer: Long get() = BuildConfig.VERSION_CODE.toLong()

    /** Chips the MediaTek runtime in the app is made for (named in libLiteRtCompilerPlugin_MediaTek.so 2.4.2; look again when it is updated). No Helio among them */
    private val CHIPS = setOf("mt6853", "mt6877", "mt6878", "mt6879", "mt6886", "mt6893", "mt6895", "mt6897", "mt6983", "mt6985", "mt6989", "mt6991", "mt6993", "mt8171", "mt8188", "mt8189")
    fun listed(soc: String) = soc.lowercase().take(6) in CHIPS

    /** Dimensity + Android 12 or newer + LiteRT considers this phone usable; the result is cached */
    val supported: Boolean by lazy {
        if (!CpuPin.mediaTek || android.os.Build.VERSION.SDK_INT < 31) return@lazy false
        val ok = runCatching { com.google.ai.edge.litert.NpuCompatibilityChecker.Mediatek.isDeviceSupported() }
            .onFailure { L.w("Dimensity NPU: the LiteRT compatibility check failed (${it.javaClass.simpleName}: ${it.message}); treated as usable, falls back to the CPU on failure") }
            .getOrDefault(true)
        if (!ok) L.i("Dimensity NPU: LiteRT says this phone (${soc()}) is not on its list; trying anyway, falls back to the CPU on failure")
        true
    }

    internal fun soc(): String = if (android.os.Build.VERSION.SDK_INT >= 31) "${android.os.Build.SOC_MANUFACTURER} ${android.os.Build.SOC_MODEL}" else android.os.Build.HARDWARE

    /** The app's folder of native libraries (LiteRT looks for MediaTek's compiler plugin / dispatch library here); the shell process finds it through the classLoader too */
    fun libDir(): String? = runCatching {
        (MtkVocoder::class.java.classLoader as? dalvik.system.BaseDexClassLoader)?.findLibrary("LiteRtDispatch_MediaTek")?.let { File(it).parent }
    }.getOrNull()

    // ------------------------------------------------------------ Writing TFLite (FlatBuffer by hand, schema v3)

    private const val ADD = 0; private const val CONV_2D = 3; private const val MUL = 18; private const val TANH = 28
    private const val TRANSPOSE_CONV = 67; private const val LEAKY_RELU = 98
    private const val OPT_CONV = 1; private const val OPT_ADD = 11; private const val OPT_MUL = 21; private const val OPT_TCONV = 49; private const val OPT_LRELU = 75

    internal class Tn(val name: String, val shape: IntArray, val type: Byte = 0, val bytes: Int = 0, val fill: ((ByteBuffer) -> Unit)? = null)
    internal class Op(val code: Int, val ins: IntArray, val outs: IntArray, val optType: Int, val opt: ((FlatBufferBuilder) -> Int)?)

    internal class G {
        val ts = ArrayList<Tn>(); val ops = ArrayList<Op>(); val ins = ArrayList<Int>()
        var n = 0
        fun add(t: Tn): Int { ts += t; return ts.size - 1 }
        fun act(p: String, shape: IntArray) = add(Tn("${p}_${n++}", shape))
        fun input(name: String, shape: IntArray) = add(Tn(name, shape)).also { ins += it }
        fun floats(p: String, shape: IntArray, count: Int, fill: (ByteBuffer) -> Unit) = add(Tn("${p}_${n++}", shape, 0, count * 4, fill))
        fun len(x: Int) = ts[x].shape[2]
        fun ch(x: Int) = ts[x].shape[3]

        /** CONV_2D (1D convolution, SAME, stride 1): w filled as [co][1][k][ci] */
        fun conv(x: Int, co: Int, ci: Int, k: Int, dil: Int, bias: FloatArray?, p: String, wFill: (ByteBuffer) -> Unit): Int {
            val w = floats("${p}_w", intArrayOf(co, 1, k, ci), co * k * ci, wFill)
            val b = floats("${p}_b", intArrayOf(co), co) { bb -> for (i in 0 until co) bb.putFloat(bias?.get(i) ?: 0f) }
            val y = act(p, intArrayOf(1, 1, len(x), co))
            ops += Op(CONV_2D, intArrayOf(x, w, b), intArrayOf(y), OPT_CONV) { fb ->
                fb.startTable(7); fb.addInt(1, 1, 0); fb.addInt(2, 1, 0); fb.addInt(4, dil, 1); fb.endTable()
            }
            return y
        }

        /** Ordinary Conv (ONNX layout [co][ci][k]); only accepts symmetric padding equivalent to SAME */
        fun conv(x: Int, c: QnnVocoder.Conv, p: String): Int {
            val co = c.dims[0].toInt(); val ci = c.dims[1].toInt(); val k = c.k
            require(c.stride == 1 && (k - 1) * c.dil % 2 == 0 && c.pad == (k - 1) * c.dil / 2) { "$p: convolution padding ${c.pad} (k=$k d=${c.dil}) is not SAME" }
            require(ci == ch(x)) { "$p: input channels ${ch(x)} ≠ $ci" }
            return conv(x, co, ci, k, c.dil, c.b, p) { bb -> for (o in 0 until co) for (kk in 0 until k) for (i in 0 until ci) bb.putFloat(c.w[(o * ci + i) * k + kk]) }
        }

        /** ConvTranspose (ONNX layout [ci][co][k]) → TRANSPOSE_CONV SAME (needs k - stride = 2·pad, output = input × stride) */
        fun tconv(x: Int, c: QnnVocoder.Conv, p: String): Int {
            val ci = c.dims[0].toInt(); val co = c.dims[1].toInt(); val k = c.k; val s = c.stride
            require(k - s == 2 * c.pad) { "$p: transposed convolution k=$k stride=$s pad=${c.pad} is not SAME" }
            require(ci == ch(x)) { "$p: input channels ${ch(x)} ≠ $ci" }
            val l = len(x) * s
            val shp = add(Tn("${p}_shape_${n++}", intArrayOf(4), 2, 16) { bb -> bb.putInt(1); bb.putInt(1); bb.putInt(l); bb.putInt(co) })
            val w = floats("${p}_w", intArrayOf(co, 1, k, ci), co * k * ci) { bb -> for (o in 0 until co) for (kk in 0 until k) for (i in 0 until ci) bb.putFloat(c.w[(i * co + o) * k + kk]) }
            val b = floats("${p}_b", intArrayOf(co), co) { bb -> for (i in 0 until co) bb.putFloat(c.b?.get(i) ?: 0f) }
            val y = act(p, intArrayOf(1, 1, l, co))
            ops += Op(TRANSPOSE_CONV, intArrayOf(shp, w, x, b), intArrayOf(y), OPT_TCONV) { fb ->
                fb.startTable(5); fb.addInt(1, s, 0); fb.addInt(2, 1, 0); fb.endTable()
            }
            return y
        }

        fun lrelu(x: Int, a: Float): Int {
            val y = act("lrelu", ts[x].shape)
            ops += Op(LEAKY_RELU, intArrayOf(x), intArrayOf(y), OPT_LRELU) { fb -> fb.startTable(1); fb.addFloat(0, a, 0.0); fb.endTable() }
            return y
        }
        fun addT(a: Int, b: Int): Int {
            val y = act("add", ts[a].shape)
            ops += Op(ADD, intArrayOf(a, b), intArrayOf(y), OPT_ADD) { fb -> fb.startTable(2); fb.endTable() }
            return y
        }
        fun mulC(a: Int, c: Float): Int {
            val k = floats("mulc", IntArray(0), 1) { it.putFloat(c) }
            val y = act("mul", ts[a].shape)
            ops += Op(MUL, intArrayOf(a, k), intArrayOf(y), OPT_MUL) { fb -> fb.startTable(1); fb.endTable() }
            return y
        }
        fun tanh(a: Int): Int {
            val y = act("tanh", ts[a].shape)
            ops += Op(TANH, intArrayOf(a), intArrayOf(y), 0, null)
            return y
        }
    }

    /** Writes the dec graph (without the 48k tail); returns the number of operators */
    fun writeTflite(sp: QnnVocoder.Spec, t: Int, hasCond: Boolean, out: File): Int {
        val g = G()
        val z = g.input("z", intArrayOf(1, 1, t, sp.cin))
        var x = g.conv(z, sp.pre, "pre")
        if (hasCond) x = g.addT(x, g.input("cond", intArrayOf(1, 1, 1, sp.c0)))
        var len = t
        for ((i, st) in sp.stages.withIndex()) {
            len *= st.rate
            val co = st.up.dims[1].toInt()
            val u = g.tconv(g.lrelu(x, 0.1f), st.up, "up$i")
            require(g.len(u) == len) { "up$i output length ${g.len(u)} ≠ $len" }
            val s = st.noiseS; val nk = st.noise.k; val nw = st.noise.w
            val h = g.input("h$i", intArrayOf(1, 1, len, s))
            // Polyphase rewrite of the harmonic source's noise_conv (one input channel, kernel=2s, stride=s): W'[c][p][j] = W[c][(j-1)s+p+s/2], filled here as [c][1][j][p]
            val nc = g.conv(h, co, s, 3, 1, st.noise.b, "noise$i") { bb ->
                for (c in 0 until co) for (j in 0 until 3) for (p in 0 until s) {
                    val kk = (j - 1) * s + p + s / 2
                    bb.putFloat(if (kk in 0 until nk) nw[c * nk + kk] else 0f)
                }
            }
            val xn = g.addT(u, nc)
            val a1 = g.lrelu(xn, 0.1f)
            var xs = -1
            for ((j, convs) in st.res.withIndex()) {
                var r = xn
                if (sp.rb1) {
                    var m = 0
                    while (m + 1 < convs.size) {
                        val a = if (m == 0) a1 else g.lrelu(r, 0.1f)
                        val c1 = g.conv(a, convs[m], "r${i}_${j}_$m")
                        val c2 = g.conv(g.lrelu(c1, 0.1f), convs[m + 1], "r${i}_${j}_${m + 1}")
                        r = g.addT(c2, r); m += 2
                    }
                } else for ((m, c) in convs.withIndex()) {
                    val a = if (m == 0) a1 else g.lrelu(r, 0.1f)
                    r = g.addT(g.conv(a, c, "r${i}_${j}_$m"), r)
                }
                xs = if (xs < 0) r else g.addT(xs, r)
            }
            x = if (sp.nk == 1) xs else g.mulC(xs, 1f / sp.nk)
        }
        val y = g.tanh(g.conv(g.lrelu(x, 0.01f), sp.post, "post"))
        require(g.len(y) == t * sp.upp) { "output length ${g.len(y)} ≠ ${t * sp.upp}" }
        write(g, y, out)
        return g.ops.size
    }

    /**
     * Writes the .tflite. For large graphs (HuBERT about 380 MB) the FlatBuffer isn't on the Java heap but on a memory-mapped temporary file (the heap limit of the shell process is often only 256–512 MB),
     * and is copied to the target file when done.
     */
    internal fun write(g: G, y: Int, out: File, graphName: String = "micmask_dec") {
        val total = g.ts.sumOf { it.bytes.toLong() + 64 } + g.ts.size * 256L + g.ops.size * 256L + (8L shl 20)
        require(total < Int.MAX_VALUE) { "graph too large ${total shr 20} MB" }
        val scratch = File(out.path + ".build")
        var scratchCh: java.nio.channels.FileChannel? = null
        val big = total > (64L shl 20)
        val b = FlatBufferBuilder(total.toInt(), object : FlatBufferBuilder.ByteBufferFactory() {
            override fun newByteBuffer(capacity: Int): ByteBuffer {
                if (!big) return ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN)
                scratchCh?.close(); scratch.delete()
                val ch = java.io.RandomAccessFile(scratch, "rw").channel; scratchCh = ch
                return ch.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, capacity.toLong()).order(ByteOrder.LITTLE_ENDIAN)
            }
        })
        try { writeInto(b, g, y, out, graphName) } finally { runCatching { scratchCh?.close() }; scratch.delete() }
    }

    private fun writeInto(b: FlatBufferBuilder, g: G, y: Int, out: File, graphName: String) {
        fun ints(xs: IntArray): Int { b.startVector(4, xs.size, 4); for (i in xs.indices.reversed()) b.addInt(xs[i]); return b.endVector() }
        fun offs(xs: List<Int>): Int { b.startVector(4, xs.size, 4); for (i in xs.indices.reversed()) b.addOffset(xs[i]); return b.endVector() }
        // buffers: number 0 is empty (required by the specification)
        val bufs = ArrayList<Int>()
        b.startTable(3); bufs += b.endTable()
        val tbuf = IntArray(g.ts.size)
        for ((i, t) in g.ts.withIndex()) {
            val f = t.fill ?: continue
            val v = b.createUnintializedVector(1, t.bytes, 16).order(ByteOrder.LITTLE_ENDIAN)
            f(v); check(v.position() == t.bytes) { "${t.name}: wrote ${v.position()} ≠ ${t.bytes} bytes" }
            val vo = b.endVector()
            b.startTable(3); b.addOffset(0, vo, 0); bufs += b.endTable(); tbuf[i] = bufs.size - 1
        }
        val toffs = g.ts.mapIndexed { i, t ->
            val nm = b.createString(if (i == y) "y" else t.name); val sh = ints(t.shape)
            b.startTable(11); b.addOffset(0, sh, 0); b.addByte(1, t.type, 0); b.addInt(2, tbuf[i], 0); b.addOffset(3, nm, 0); b.endTable()
        }
        val codes = g.ops.map { it.code }.distinct().sorted(); val cidx = codes.withIndex().associate { it.value to it.index }
        val coffs = codes.map { c ->
            b.startTable(4); b.addByte(0, minOf(c, 127).toByte(), 0); b.addInt(2, if (c == TRANSPOSE_CONV) 3 else 1, 1); b.addInt(3, c, 0); b.endTable()
        }
        val ooffs = g.ops.map { op ->
            val opt = op.opt?.invoke(b); val iv = ints(op.ins); val ov = ints(op.outs)
            b.startTable(12); b.addInt(0, cidx.getValue(op.code), 0); b.addOffset(1, iv, 0); b.addOffset(2, ov, 0)
            if (opt != null) { b.addByte(3, op.optType.toByte(), 0); b.addOffset(4, opt, 0) }
            b.endTable()
        }
        val tv = offs(toffs); val iv = ints(g.ins.toIntArray()); val ov = ints(intArrayOf(y)); val opv = offs(ooffs); val sn = b.createString(graphName)
        b.startTable(6); b.addOffset(0, tv, 0); b.addOffset(1, iv, 0); b.addOffset(2, ov, 0); b.addOffset(3, opv, 0); b.addOffset(4, sn, 0)
        val sg = b.endTable()
        fun tmap(i: Int): Int { val nm = b.createString(if (i == y) "y" else g.ts[i].name); b.startTable(2); b.addOffset(0, nm, 0); b.addInt(1, i, 0); return b.endTable() }
        val si = offs(g.ins.map { tmap(it) }); val so = offs(listOf(tmap(y))); val sk = b.createString("serving_default")
        b.startTable(5); b.addOffset(0, si, 0); b.addOffset(1, so, 0); b.addOffset(2, sk, 0); b.addInt(4, 0, 0)
        val sig = b.endTable()
        val sigv = offs(listOf(sig)); val cv = offs(coffs); val sgv = offs(listOf(sg)); val bv = offs(bufs); val desc = b.createString("MicMask $graphName $VERSION")
        b.startTable(10); b.addInt(0, 3, 0); b.addOffset(1, cv, 0); b.addOffset(2, sgv, 0); b.addOffset(3, desc, 0); b.addOffset(4, bv, 0); b.addOffset(7, sigv, 0)
        val model = b.endTable()
        b.finish(model, "TFL3")
        val data = b.dataBuffer()
        val tmp = File(out.path + ".tmp")
        FileOutputStream(tmp).channel.use { ch -> while (data.hasRemaining()) ch.write(data) }
        out.delete(); require(tmp.renameTo(out)) { "writing ${out.name} failed" }
    }

    // ------------------------------------------------------------ Running

    /** A Context that only overrides getCacheDir: Environment.create(context, …, enableCompilerCache=true) uses it only to get the cache folder (as in perftest) */
    private class CacheCtx(private val dir: File) : android.content.ContextWrapper(null) {
        override fun getCacheDir(): File = dir
    }

    class Dec internal constructor(
        private val env: Environment, private val m: CompiledModel, private val sp: QnnVocoder.Spec, val t: Int, private val hasCond: Boolean,
        var desc: String,
    ) : java.io.Closeable {
        private val ins = m.createInputBuffers()
        private val outs = m.createOutputBuffers()
        private val zt = FloatArray(sp.cin * t)
        private val hl = IntArray(sp.stages.size).also { var l = t; for ((i, st) in sp.stages.withIndex()) { l *= st.rate; it[i] = l * st.noiseS } }
        private val zeroCond = FloatArray(sp.c0)

        init { require(ins.size == 1 + (if (hasCond) 1 else 0) + sp.stages.size) { "wrong number of LiteRT inputs: ${ins.size}" } }

        /** Same interface as NeonVocoder.Dec.run: z[C*T] har[T*upp] cond[c0]? → 48k waveform [T*480] */
        @Synchronized fun run(z: FloatArray, tt: Int, har: FloatArray, cond: FloatArray?): FloatArray =
            render(z, tt, har, cond, checkRaw = false)

        @Synchronized internal fun checkWave(z: FloatArray, har: FloatArray, cond: FloatArray?): FloatArray =
            render(z, t, har, cond, checkRaw = true)

        private fun render(z: FloatArray, tt: Int, har: FloatArray, cond: FloatArray?, checkRaw: Boolean): FloatArray {
            require(tt == t) { "block length $tt doesn't match the NPU graph $t" }
            val c = sp.cin
            for (ci in 0 until c) { val base = ci * t; for (k in 0 until t) zt[k * c + ci] = z[base + k] }
            var k = 0
            ins[k++].writeFloat(zt)
            if (hasCond) ins[k++].writeFloat(cond ?: zeroCond)
            for (i in sp.stages.indices) ins[k++].writeFloat(if (har.size == hl[i]) har else har.copyOf(hl[i]))
            infer { m.run(ins, outs) }
            val raw = outs[0].readFloat()
            // Only a check: throws if too short (tail48 would hide the cut with zeros), more than one frame too long, or not finite; tail48 deals with the extra samples as before
            if (checkRaw) fitVocoderWave(raw, vocoderSamples(t, sp.upp), sp.upp, "raw NPU output")
            return QnnVocoder.tail48(sp, t, raw)
        }

        override fun close() {
            ins.forEach { runCatching { it.close() } }; outs.forEach { runCatching { it.close() } }
            runCatching { m.close() }; runCatching { env.close() }
        }
    }

    /**
     * Prepares the Dimensity NPU vocoder for a split. t = number of frames of z from the first half (depends on the block length).
     * Files: <split folder>/<stem>.mtk<T>_<VERSION>.tflite / .cache/ (compilation cache) / .json (result of the check; not tried again if it failed).
     */
    fun open(split: NeonVocoder.Split, t: Int, samples: List<Triple<FloatArray, FloatArray, FloatArray?>>?,
             ref: ((FloatArray, Int, FloatArray, FloatArray?) -> FloatArray)?): Dec? {
        rejectSnr.set(null); failWhy.set(null)
        if (!supported) return null
        val stem = split.blob.name.removeSuffix(".mmvoc")
        val base = File(split.blob.parentFile, "$stem.mtk${t}_$VERSION")
        if (!crashEnter(base, File(base.path + ".json"), "Dimensity NPU vocoder")) { failWhy.set("crash"); return null }
        try { return openBody(split, t, samples, ref) } finally { crashExit(base) }
    }

    // ------------------------------------------------------------ Crash protection
    // alpha.7 on a real phone (OPPO PKM110 / MT6897): MediaTek's Neuron compiler segfaulted in NeuronCompilation_finish and took the whole injection process with it
    // before the result was written, so every restart compiled again and crashed again (4 crashes in a row, 21:25–21:27). Now an "in progress" marker is written before compiling / trying / checking
    // and deleted at a normal end (success or failure at the Java level); if it is still there next time, the process died at this step. After 2 in a row the phone is judged unusable, and
    // a crash file is written in the same folder; after that nothing in this folder is tried on the Dimensity NPU any more (vocoder / HuBERT), so another block length doesn't start a new round of crashes.
    private const val CRASH_LIMIT = 2
    private fun crashFile(dir: File) = File(dir, ".mtk_npu_crash_$VERSION.json")
    /** The Dimensity NPU was judged unusable in this folder because of a process crash: returns the reason */
    internal fun crashedHere(dir: File): String? = crashFile(dir).takeIf { it.isFile }?.let { f ->
        runCatching { org.json.JSONObject(f.readText()).optString("why") }.getOrDefault("?")
    }
    /** Returns false = don't try again (judged to crash) */
    internal fun crashEnter(base: File, meta: File, what: String): Boolean {
        val dir = base.parentFile ?: return true
        crashedHere(dir)?.let { L.w("$what: the process crashed earlier while compiling / trying this on the Dimensity NPU of this phone ($it); not tried again, using the CPU. Delete ${crashFile(dir).name} to try again"); return false }
        val mark = File(base.path + ".running")
        // Content of the marker: "count pid" (with the pid since mtknpu5; the app clears markers by pid according to the last exit reason, see clearStaleMarks)
        val n = if (mark.isFile) runCatching { mark.readText().trim().split(' ')[0].toInt() }.getOrDefault(1) else 0
        if (n >= CRASH_LIMIT) {
            val why = "the process ended $n times in a row while compiling / trying ${base.name} (most likely a crash in MediaTek's Neuron compiler) · ${soc()}"
            L.w("$what: $why; judged unusable on this phone, the CPU is used from now on (delete ${meta.name} and ${crashFile(dir).name} to try again)")
            runCatching { meta.writeText(org.json.JSONObject().put("ok", false).put("why", why).put("crash", true).put("soc", soc()).toString()) }
            runCatching { crashFile(dir).writeText(org.json.JSONObject().put("why", why).put("soc", soc()).put("ver", VERSION).toString()) }
            mark.delete(); return false
        }
        if (n > 0) L.w("$what: the process ended during the last compilation / trial run of ${base.name} (no. $n), trying once more; no more tries after $CRASH_LIMIT in a row")
        runCatching { mark.writeText("${n + 1} ${android.os.Process.myPid()}") }
        synchronized(active) { active.add(base.path) }
        return true
    }
    internal fun crashExit(base: File) { File(base.path + ".running").delete(); synchronized(active) { active.remove(base.path) } }

    // mtknpu5: a process that ends because the user left / swiped the app away / stopped voice changing doesn't count as a crash. Markers of running compilations are kept in active;
    // before leaving on purpose (guardExit of the injection process, normal end of the app process) [clearRunningMarks] deletes them; only a native crash (SIGSEGV and so on) leaves them behind.
    private val active = HashSet<String>()
    /** Called before leaving on purpose: deletes the "in progress" markers of what this process is compiling / trying, returns how many */
    fun clearRunningMarks(why: String): Int {
        val xs = synchronized(active) { active.toList().also { active.clear() } }
        for (p in xs) File("$p.running").delete()
        if (xs.isNotEmpty()) L.i("Dimensity / Snapdragon NPU: leaving on purpose ($why), removed ${xs.size} compile markers, not counted as a crash")
        return xs.size
    }
    /**
     * At app start: if the last app process didn't end with a crash (ended by the user / swiped away / reclaimed by the system), deletes the "in progress" markers written by that pid.
     * Matched by pid, so markers left by the injection process (shell) aren't affected (its own exits are cleared in guardExit).
     */
    fun clearStaleMarks(dirs: List<File>, pids: Set<Int>, why: String): Int {
        if (pids.isEmpty()) return 0
        var c = 0
        for (dir in dirs) if (dir.isDirectory) dir.walkTopDown().maxDepth(3)
            .filter { it.isFile && it.name.endsWith(".running") && (".mtk" in it.name || ".qnnrmv" in it.name) }
            .forEach { f -> val pid = runCatching { f.readText().trim().split(' ').getOrNull(1)?.toInt() }.getOrNull(); if (pid != null && pid in pids) { f.delete(); c++ } }
        if (c > 0) L.i("Dimensity / Snapdragon NPU: last app process: $why, removed $c compile markers (not counted as a crash)")
        return c
    }

    /** Written as <name>.tmp and renamed: if the process is killed halfway only a .tmp stays, which is rewritten next time */
    internal fun atomicWrite(out: File, write: (File) -> Unit) {
        val tmp = File(out.path + ".tmp"); tmp.delete()
        try { write(tmp) } catch (e: Throwable) { tmp.delete(); throw e }
        out.delete(); require(tmp.renameTo(out)) { "writing ${out.name} failed" }
    }

    /**
     * Integrity of the compilation cache: <cache>.ok is written next to the cache only after compiling / trying succeeded. A cache that isn't empty but has no .ok = the process went away halfway,
     * so the whole cache is deleted and compiled again (half a cache used to be loaded as it was). An old .ok next to an empty cache is deleted too.
     */
    internal fun cacheGuard(cache: File, what: String) {
        val ok = File(cache.path + ".ok")
        val has = !cache.listFiles().isNullOrEmpty()
        if (has && !ok.isFile) { L.w("$what: the compilation cache is incomplete (the last compilation was cut short), deleting it and compiling again"); cache.deleteRecursively() }
        if (!has) ok.delete()
    }
    internal fun cacheOk(cache: File) { runCatching { File(cache.path + ".ok").writeText(System.currentTimeMillis().toString()) } }

    /** Status code of a LiteRtException (a private field, by reflection; null if unreadable) */
    private fun liteRtStatus(t: Throwable): String? = if (t !is com.google.ai.edge.litert.LiteRtException) null else
        runCatching { t.javaClass.getDeclaredField("status").apply { isAccessible = true }.get(t)?.toString() }.getOrNull()

    /** Each input / output: the shape we wrote into the graph (NWC), the tensor type LiteRT reports, the buffer it wants (bytes). Logged when a trial run fails */
    private fun shapeLine(m: CompiledModel, sp: QnnVocoder.Spec, t: Int, hasCond: Boolean): String {
        val want = ArrayList<Pair<String, IntArray>>()
        want += "z" to intArrayOf(1, 1, t, sp.cin)
        if (hasCond) want += "cond" to intArrayOf(1, 1, 1, sp.c0)
        var l = t
        for ((i, st) in sp.stages.withIndex()) { l *= st.rate; want += "h$i" to intArrayOf(1, 1, l, st.noiseS) }
        fun one(n: String, shape: IntArray, input: Boolean): String {
            val ty = runCatching { (if (input) m.getInputTensorType(n) else m.getOutputTensorType(n)).toString() }.getOrElse { "?(${it.javaClass.simpleName})" }
            val req = runCatching { (if (input) m.getInputBufferRequirements(n) else m.getOutputBufferRequirements(n)).bufferSize }.getOrNull()
            return "$n expected ${shape.joinToString("×")} (${shape.fold(4L) { a, b -> a * b }} B) LiteRT $ty buffer ${req ?: "?"} B"
        }
        return "tensors: " + (want.map { (n, sh) -> one(n, sh, true) } + one("y", intArrayOf(1, 1, t * sp.upp, 1), false)).joinToString("; ")
    }

    /** Latest native errors of the LiteRT / MediaTek runtime in this process's logcat (at most 12 lines, waits 2 s; says why if unreadable) */
    internal fun nativeLogTail(max: Int = 12): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", "400", "--pid=${android.os.Process.myPid()}", "-v", "brief").redirectErrorStream(true).start()
        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
        val rd = Thread({ runCatching { p.inputStream.bufferedReader().forEachLine { lines.add(it) } } }, "litert-logcat").apply { isDaemon = true; start() }
        if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroy()
        rd.join(500)
        val got = LiteRtDiag.pick(synchronized(lines) { lines.toList() }, L.TAG, max)
        if (got.isEmpty()) "(no LiteRT / MediaTek line among ${lines.size} logcat lines)" else got.joinToString(" | ")
    }.getOrElse { "unreadable (${it.javaClass.simpleName}: ${it.message})" }

    private fun openBody(split: NeonVocoder.Split, t: Int, samples: List<Triple<FloatArray, FloatArray, FloatArray?>>?,
             ref: ((FloatArray, Int, FloatArray, FloatArray?) -> FloatArray)?): Dec? {
        if (!supported) return null
        val lib = libDir() ?: run { L.w("Dimensity NPU vocoder: LiteRT MediaTek library not found (libLiteRtDispatch_MediaTek.so)"); failWhy.set("lib"); return null }
        val stem = split.blob.name.removeSuffix(".mmvoc")
        val base = File(split.blob.parentFile, "$stem.mtk${t}_$VERSION")
        val tfl = File(base.path + ".tflite"); val meta = File(base.path + ".json"); val cache = File(base.path + ".cache")
        val mj0 = if (meta.isFile) runCatching { org.json.JSONObject(meta.readText()) }.getOrNull() else null
        // "Trial run failed" no longer counts for good: if the versionCode in the verdict differs from the current one (an old verdict without one too), delete it and try once more;
        // not if already judged in this run (verdicts)
        val retryTrial = mj0 != null && verdicts[base.path] != false && NpuTrialVerdict.retry(
            if (mj0.has("ok")) mj0.optBoolean("ok", true) else null, mj0.optString("why").takeIf { it.isNotEmpty() },
            mj0.optString("kind").takeIf { it.isNotEmpty() }, mj0.optBoolean("crash", false), mj0.optLong("appVer", -1L), appVer)
        if (retryTrial) {  // retryTrial implies that mj0 isn't null
            L.i("Dimensity NPU vocoder: judged unusable earlier (${mj0.optString("why")}, app version ${mj0.optLong("appVer", -1L).takeIf { it >= 0 } ?: "not noted"}), " +
                "now $appVer: deleting the verdict and trying once more (if it fails again, this version is noted and not tried again)")
            meta.delete()
        }
        val mj = if (retryTrial) null else mj0
        val prevOk: Boolean? = mj?.optBoolean("ok", true)
        val prevSnr: Double? = mj?.optDouble("snr")?.takeIf { !it.isNaN() }
        if (verdicts[base.path] == false || prevOk == false) {
            L.w("Dimensity NPU vocoder: judged unusable earlier (${mj?.optString("why") ?: "already judged in this run"}); delete ${meta.name} to try again" +
                if (mj != null && NpuTrialVerdict.isTrialFail(mj.optString("why"), mj.optString("kind"))) ", or update the app, which tries once more by itself" else "")
            rejectSnr.set(prevSnr); failWhy.set(if (prevSnr != null) NpuVocFallback.SNR else "verdict"); return null
        }
        val soc = soc()
        val hasCond = split.cond != null
        var writeMs = 0L
        val sp = QnnVocoder.parse(split.blob)   // mapped from the file: weights that are never read take no memory
        if (!tfl.isFile || tfl.length() == 0L) {
            val t0 = System.nanoTime()
            try {
                val nOps = writeTflite(sp, t, hasCond, tfl)
                writeMs = (System.nanoTime() - t0) / 1_000_000
                L.i("Dimensity NPU vocoder: wrote ${tfl.name} (${tfl.length() shr 10} KB, $nOps operators, ${writeMs}ms; stages=${sp.stages.joinToString { "×${it.rate}/s${it.noiseS}" }}, nk=${sp.nk}, cond=$hasCond)")
            } catch (e: Throwable) {
                tfl.delete()
                L.e("Dimensity NPU vocoder: writing the graph failed", e)
                meta.writeText(org.json.JSONObject().put("ok", false).put("why", "writing the graph failed: ${e.message?.take(160)}").toString())
                failWhy.set("write"); return null
            }
            cache.deleteRecursively()
        }
        cacheGuard(cache, "Dimensity NPU vocoder")
        cache.mkdirs()
        val fresh = cache.listFiles().isNullOrEmpty()
        runCatching { android.system.Os.setenv("TMPDIR", File(cache.parentFile, ".npu_tmp").apply { mkdirs() }.absolutePath, true) }
        val t1 = System.nanoTime()
        val held = loadGate(fresh, "Dimensity NPU vocoder")
        val opts = mapOf(Environment.Option.DispatchLibraryDir to lib, Environment.Option.CompilerPluginLibraryDir to lib)
        val env = try { Environment.create(CacheCtx(cache), opts, true) } catch (e: Throwable) { unloadGate(held); L.e("Dimensity NPU vocoder: creating the LiteRT environment failed (libDir=$lib); ${LiteRtDiag.chain(e, status = ::liteRtStatus)}", e); failWhy.set("env"); return null }
        val acc = runCatching { env.getAvailableAccelerators().toString() }.getOrDefault("?")
        val m = try { CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env) } catch (e: Throwable) { unloadGate(held);
            L.e("Dimensity NPU vocoder: building the model failed ($soc, accelerator $acc), deleting the cache and trying again next time; ${LiteRtDiag.chain(e, status = ::liteRtStatus)}; native log: ${nativeLogTail()}", e)
            runCatching { env.close() }; cache.deleteRecursively(); failWhy.set("build"); return null
        }
        unloadGate(held)
        val loadMs = (System.nanoTime() - t1) / 1_000_000
        val cacheKb = cache.walkTopDown().filter { it.isFile }.sumOf { it.length() } shr 10
        val dec = try { Dec(env, m, sp, t, hasCond, "") } catch (e: Throwable) {
            L.e("Dimensity NPU vocoder: creating the input/output buffers failed; ${LiteRtDiag.chain(e, status = ::liteRtStatus)}; ${shapeLine(m, sp, t, hasCond)}", e)
            runCatching { m.close() }; runCatching { env.close() }; failWhy.set("buffer"); return null
        }
        // Steady time per block (median of 3): clearly slow mostly means that some operators fell back to the CPU; written to the log so that it can be seen
        var lastErr = ""
        val runMs = samples?.firstOrNull()?.let { (z, har, cond) ->
            runCatching {
                dec.run(z, t, har, cond)
                List(3) { val a = System.nanoTime(); dec.run(z, t, har, cond); (System.nanoTime() - a) / 1e6 }.sorted()[1]
            }.onFailure {
                // Java alone only says "Failed to invoke the compiled model". Added: the chain of exceptions (with LiteRT's status code),
                // expected shape / reported tensor type / wanted buffer of every input and output, and the native errors of the LiteRT and MediaTek runtime from this process's logcat
                L.e("Dimensity NPU vocoder: trial run failed ($soc, accelerator $acc); ${LiteRtDiag.chain(it, status = ::liteRtStatus)}; ${shapeLine(m, sp, t, hasCond)}; native log: ${nativeLogTail()}", it)
                lastErr = LiteRtDiag.chain(it, max = 2, status = ::liteRtStatus)
            }.getOrNull() ?: run { dec.close(); cache.deleteRecursively()
                meta.writeText(org.json.JSONObject().put("ok", false).put("why", "trial run failed").put("kind", NpuTrialVerdict.KIND_TRIAL).put("soc", soc)
                    .put("ver", VERSION).put("appVer", appVer).put("appName", BuildConfig.VERSION_NAME).put("err", lastErr.take(300)).toString())
                failWhy.set("trial"); return null }
        }
        dec.desc = "Dimensity NPU (LiteRT ${VERSION.substringAfter('-')}) fp16 · $soc · T=$t · " +
            (if (fresh) "first compilation ${loadMs}ms" else "loaded from the cache in ${loadMs}ms") + " · cache ${cacheKb} KB" +
            (runMs?.let { " · one block %.1fms".format(it) } ?: "") + (if (writeMs > 0) " · graph written in ${writeMs}ms" else "")
        L.i("Dimensity NPU vocoder: ${dec.desc}; accelerator $acc; libDir=$lib")
        if (!samples.isNullOrEmpty() && ref != null && !meta.isFile && verdicts[base.path] == null) {
            val each = ArrayList<String>()
            val snr = runCatching {
                val energy = VocoderWaveEnergy()
                val expected = vocoderSamples(t, sp.perFrame)
                for ((z, har, cond) in samples) {
                    val reference = ref(z, t, har, cond)
                    val candidate = dec.checkWave(z, har, cond)
                    each += "%.1f".format(energy.add(reference, candidate, expected, sp.perFrame))
                }
                energy.trimNote().takeIf { it.isNotEmpty() }?.let { L.i("Dimensity NPU vocoder check: $it") }
                energy.snr()
            }.onFailure { L.e("Dimensity NPU vocoder: error during the check", it) }.getOrNull()
            if (snr == null || snr.isNaN()) { dec.close(); failWhy.set("check"); return null }
            val ok = QnnVocoder.verdict(snr, prevOk)
            val why = "SNR against the native fp32 vocoder ${"%.1f".format(snr)} dB (${samples.size} fixed samples ${each.joinToString("/")})"
            L.i("Dimensity NPU vocoder check: $why → ${if (ok) "passed" else "failed"}")
            meta.writeText(org.json.JSONObject().put("ok", ok).put("why", why).put("snr", snr).put("rule", RULE).put("soc", soc)
                .put("ver", VERSION).put("runMs", runMs ?: -1.0).toString())
            verdicts[base.path] = ok
            if (!ok) { dec.close(); cache.deleteRecursively(); tfl.delete(); rejectSnr.set(snr); failWhy.set(NpuVocFallback.SNR); return null }
        }
        verdicts.putIfAbsent(base.path, true)
        cacheOk(cache)
        return dec
    }
}
