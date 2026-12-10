package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import micmask.core.FaissIvfIndex
import micmask.core.RvcConfig
import micmask.core.RvcPipeline
import micmask.core.Wav
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * On-device inference engine: holds the three ONNX sessions and runs the full RVC pipeline.
 *
 * Only a one-time session load + a single convert, so it naturally has "offline batch" semantics;
 * real-time voice changing (AAudio low latency) takes a different native path, not handled here.
 *
 * [modelDirs] are in priority order; each directory is searched for a file of the same name (external private dir / internal private dir).
 */
class VcEngine(private val modelDirs: List<File>) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var netG: OrtSession? = null
    private var hubert: OrtSession? = null
    private var rmvpe: OrtSession? = null
    private var index: FaissIvfIndex? = null
    private var pipeline: RvcPipeline? = null

    val loaded: Boolean get() = pipeline != null

    /** Time per stage (milliseconds) */
    fun timings(): Map<String, Long> = pipeline?.timings ?: emptyMap()

    private fun need(name: String): File =
        modelDirs.asSequence().map { File(it, name) }
            .firstOrNull { it.exists() && it.length() > 1024 }
            ?: throw IllegalStateException(
                tr("找不到 {0}；已查找：{1}", name, modelDirs.joinToString(" | ") { it.absolutePath })
            )

    fun load(
        withIndex: Boolean = true,
        threads: Int = 0,
        ep: String = "cpu",
        profileDir: File? = null,
        onLog: (String) -> Unit = {},
    ) {
        if (loaded) return
        // ⚠️ Pitfall found in testing (2026-09-30): as soon as setIntraOpNumThreads is called "explicitly" (even set to 1),
        // ORT switches to a different thread pool / kernel path, and the output of the same INT8 graph changes systematically
        // (hubert_dyn8 vs. baseline cos 1.0000 -> 0.9941). Left unset, it is bit-identical to the baseline.
        // So the default threads = 0 = follow the ORT default; pass a value explicitly only when cores need limiting.
        val epName = ep.trim().lowercase()

        fun newOpts(profile: Boolean): OrtSession.SessionOptions =
            OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                if (threads > 0) setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                // Optional execution providers: XNNPACK optimizes ARM quantized convolution well; NNAPI can hand operators to the NPU/GPU
                when (epName) {
                    "xnnpack" -> try {
                        addXnnpack(HashMap())
                    } catch (t: Throwable) {
                        L.e("addXnnpack failed, falling back to CPU", t)
                    }
                    "nnapi" -> try {
                        addNnapi()
                    } catch (t: Throwable) {
                        L.e("addNnapi failed, falling back to CPU", t)
                    }
                }
                if (profile) profileDir?.let {
                    it.mkdirs()
                    try {
                        enableProfiling(it.absolutePath)
                    } catch (t: Throwable) {
                        L.e("enableProfiling failed", t)
                    }
                }
            }

        val opts = newOpts(profile = false)
        // Profiling for net_g gets its own session (otherwise the three sessions would fight over the same profile file)
        val netGOpts = if (profileDir != null) newOpts(profile = true) else opts
        L.i("session options: intraOp=${if (threads > 0) threads.toString() else "default(auto)"} interOp=1 ep=$epName profile=${profileDir != null}")

        val t0 = System.currentTimeMillis()

        val fHubert = need(ModelStore.HUBERT)
        onLog(tr("加载 HuBERT ... {0}", fHubert.parentFile?.name))
        L.i("load hubert: ${fHubert.absolutePath} (${fHubert.length() / 1048576} MB)")
        hubert = env.createSession(fHubert.absolutePath, opts)

        val fRmvpe = need(ModelStore.RMVPE)
        onLog(tr("加载 RMVPE ..."))
        L.i("load rmvpe: ${fRmvpe.absolutePath} (${fRmvpe.length() / 1048576} MB)")
        rmvpe = env.createSession(fRmvpe.absolutePath, opts)

        val fNetG = need(ModelStore.NET_G)
        onLog(tr("加载 net_g ..."))
        L.i("load net_g: ${fNetG.absolutePath} (${fNetG.length() / 1048576} MB)")
        netG = env.createSession(fNetG.absolutePath, netGOpts)

        if (withIndex) {
            val idxFile = modelDirs.asSequence().map { File(it, ModelStore.INDEX) }
                .firstOrNull { it.exists() && it.length() > 1024 }
            if (idxFile != null) {
                onLog(tr("加载检索索引 ..."))
                L.i("load index: ${idxFile.absolutePath}")
                try {
                    index = FaissIvfIndex.load(idxFile)
                } catch (t: Throwable) {
                    L.e("index load failed, degrading to no retrieval", t)
                    onLog(tr("索引加载失败，已跳过"))
                    index = null
                }
            } else {
                L.i("index missing, skipping retrieval")
            }
        }

        pipeline = RvcPipeline(env, netG!!, hubert!!, rmvpe!!, index) { st, pc -> prog(st, pc) }
        L.i("engine ready in ${System.currentTimeMillis() - t0} ms (index=${index != null})")
        onLog(tr("模型就绪"))
    }

    /**
     * Sets the net_g chunk parallelism (1 = serial). Used only on the debug path, to compare the gain from parallelism.
     */
    fun setBlockParallelism(n: Int) {
        pipeline?.blockParallelism = n
        L.i("net_g chunk parallelism -> $n")
    }

    /**
     * Releases the net_g session to force ORT to flush profiling results to disk.
     * Called only on the debug path (the engine is unusable afterwards).
     */
    fun flushProfileAndUnload() {
        try { netG?.close() } catch (_: Exception) {}
        netG = null
        pipeline = null
    }

    /** Stage progress forwarding; throwing from the callback aborts (cancels) between stages */
    @Volatile private var prog: (String, Float) -> Unit = { _, _ -> }

    fun convert(audio16k: FloatArray, cfg: RvcConfig, onProgress: (String, Float) -> Unit): FloatArray {
        val p = pipeline ?: throw IllegalStateException(tr("模型还没加载"))
        val t0 = System.currentTimeMillis()
        prog = onProgress
        val out = try { p.convert(audio16k, cfg.copy(captureDebug = false)) } finally { prog = { _, _ -> } }
        L.i(
            "convert done: in=${audio16k.size} out=${out.size} " +
                "elapsed=${System.currentTimeMillis() - t0}ms"
        )
        return out
    }

    // ---------------------------------------------------------------- for verification

    /**
     * Loads the `blocks_rnd.f32` exported by the baseline ([blocks,192,T0], little-endian f32) as fixed noise.
     *
     * This is key to stage-by-stage alignment checks: a different NSF random excitation makes the waveform completely decorrelated (cos≈0.4),
     * while the spectrum/pitch stay consistent. With the baseline noise reused, a strict comparison with "same input + same noise" is possible.
     */
    fun installRndFromReference(file: File): Int {
        val p = pipeline ?: throw IllegalStateException(tr("模型还没加载"))
        val n = (file.length() / 4).toInt()
        val all = Wav.readF32(file, n)
        val per = 192 * p.blockFrames
        val blocks = if (per > 0) n / per else 0
        L.i("loaded baseline noise ${file.name}: $n values -> $blocks blocks x $per")
        p.rndProvider = { blk ->
            if (blk in 0 until blocks) all.copyOfRange(blk * per, (blk + 1) * per) else null
        }
        return blocks
    }

    /** Capture the intermediate products of every pipeline stage and write them to disk (stage-by-stage comparison against the baseline in tools/android_ref/) */
    fun convertWithDebugDump(audio16k: FloatArray, cfg: RvcConfig, outDir: File): FloatArray {
        val p = pipeline ?: throw IllegalStateException(tr("模型还没加载"))
        outDir.mkdirs()
        val out = p.convert(audio16k, cfg.copy(captureDebug = true))
        val names = ArrayList<String>()
        for ((k, v) in p.debug) {
            when (v) {
                is FloatArray -> {
                    Wav.writeF32(File(outDir, "dbg_$k.f32"), v); names += "dbg_$k.f32=${v.size}"
                }
                is LongArray -> {
                    File(outDir, "dbg_$k.i64").writeBytes(bytesOf(v)); names += "dbg_$k.i64=${v.size}"
                }
                is IntArray -> {
                    File(outDir, "dbg_$k.i32").writeBytes(bytesOf(v)); names += "dbg_$k.i32=${v.size}"
                }
                else -> names += "$k=${v}"
            }
        }
        L.i("debug dump: " + names.joinToString(", "))
        Wav.writeF32(File(outDir, "out_40000_dump.f32"), out)
        return out
    }

    private fun bytesOf(a: LongArray): ByteArray {
        val bb = ByteBuffer.allocate(a.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        bb.asLongBuffer().put(a)
        return bb.array()
    }

    private fun bytesOf(a: IntArray): ByteArray {
        val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asIntBuffer().put(a)
        return bb.array()
    }

    fun close() {
        try { netG?.close() } catch (_: Exception) {}
        try { hubert?.close() } catch (_: Exception) {}
        try { rmvpe?.close() } catch (_: Exception) {}
        netG = null; hubert = null; rmvpe = null; pipeline = null
    }
}
