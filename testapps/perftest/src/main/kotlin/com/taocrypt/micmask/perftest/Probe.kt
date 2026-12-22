package com.taocrypt.micmask.perftest

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Three-tier benchmark: CPU / QNN-GPU / QNN-HTP (NPU). Shared by the app process (MainActivity) and the shell process (ShellProbe).
 * For each model: session creation time, first-run time, average of 5 runs, and the maximum relative error against the CPU output;
 * HTP is run once more with "CPU fallback disabled" to see whether the whole graph can run on the NPU.
 * qnntest-4: first run, steady-state p50/p95 (20 runs), SNR against the CPU output; when a <model>.onnx.inputs file sits next to the model, its real inputs are used;
 * new tier htp_ctx (whole graph + QNN context cache).
 */
object Probe {
    const val VERSION = "perftest-1.3"  // 1.3: a hang no longer freezes the screen, the last log can be exported; 1.2: Stop + a time limit for each check of 12; 1.1: status bar / notice when finished; 1.0 = the old qnntest-9c (renamed perftest on 2026-12-12, version numbers start again)
    private val env by lazy { OrtEnvironment.getEnvironment() }

    fun header(out: (String) -> Unit, where: String) {
        out("== MicMask performance test $VERSION · $where ==")
        out("device ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
        if (android.os.Build.VERSION.SDK_INT >= 31) out("SoC ${android.os.Build.SOC_MANUFACTURER} ${android.os.Build.SOC_MODEL}")
        out("hardware ${android.os.Build.HARDWARE} · board ${android.os.Build.BOARD}")
        out("uid ${android.os.Process.myUid()} · ORT ${runCatching { env.version }.getOrDefault("?")} · available EP ${runCatching { OrtEnvironment.getAvailableProviders() }.getOrNull()}")
        out("ADSP_LIBRARY_PATH=${System.getenv("ADSP_LIBRARY_PATH")}")
        if (android.os.Build.VERSION.SDK_INT >= 31) out("HTP architecture guess ${htpArch(android.os.Build.SOC_MODEL) ?: "unknown"} (the qnntest-6 package only contains V75)")
        listOf("/dev/fastrpc-cdsp", "/dev/fastrpc-cdsp-secure", "/dev/fastrpc-adsp", "/dev/adsprpc-smd", "/dev/kgsl-3d0").forEach { p ->
            val f = File(p); out("  $p exists=${f.exists()} readable/writable=${f.canRead() && f.canWrite()}")
        }
    }

    /**
     * <model>.onnx.inputs written next to the model by the conversion script (convert/dec_rewrite.py): raw little-endian bytes concatenated in session input order
     * (float→fp32, int64→int64). Not used if the size does not match.
     */
    private fun fileInputs(s: OrtSession, model: File?): Map<String, OnnxTensor>? {
        val f = model?.let { File(it.path + ".inputs") } ?: return null
        if (!f.isFile) return null
        val infos = s.inputNames.map { it to (s.inputInfo[it]!!.info as TensorInfo) }
        if (infos.any { (_, ti) -> ti.shape.any { it <= 0 } }) return null
        val need = infos.sumOf { (_, ti) -> ti.shape.fold(1L) { a, b -> a * b } * (if (ti.type == OnnxJavaType.INT64) 8 else 4) }
        if (f.length() != need) return null
        val bb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val m = LinkedHashMap<String, OnnxTensor>()
        for ((name, ti) in infos) {
            val n = ti.shape.fold(1L) { a, b -> a * b }.toInt()
            m[name] = if (ti.type == OnnxJavaType.INT64) OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { bb.long }), ti.shape)
            else OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(n) { bb.float }), ti.shape)
        }
        return m
    }

    /** Generate inputs: guessed from name and shape (streaming synthesizer phone/pitch/pitchf, hubert source, rmvpe input) */
    private fun inputs(s: OrtSession, model: File? = null): Map<String, OnnxTensor> {
        fileInputs(s, model)?.let { return it }
        val r = java.util.Random(1)
        return s.inputInfo.mapValues { (name, ni) ->
            val ti = ni.info as TensorInfo
            val shape = ti.shape.mapIndexed { i, d ->
                if (d > 0) d else when {
                    i == 0 -> 1L
                    name == "source" -> 16320L
                    name == "input" -> 128L
                    else -> 100L
                }
            }.toLongArray()
            val n = shape.fold(1L) { a, b -> a * b }.toInt()
            when (ti.type) {
                OnnxJavaType.INT64 -> OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { if (name == "sid") 0 else 120L }), shape)
                else -> OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(n) { when (name) { "pitchf" -> 300f; "source" -> (r.nextFloat() - 0.5f) * 0.2f; else -> r.nextFloat() - 0.5f } }), shape)
            }
        }
    }

    private fun firstOut(res: OrtSession.Result): FloatArray? = runCatching {
        val t = res.get(0) as OnnxTensor
        val fb = t.floatBuffer; FloatArray(fb.remaining()).also { fb.get(it) }
    }.getOrNull()

    class R(val ms: Double, val out: FloatArray?, val load: Double = 0.0, val first: Double = 0.0, val p50: Double = 0.0, val p95: Double = 0.0, val realInput: Boolean = false)

    /** For qnntest-4: first run + 3 warm-ups + 20 individually timed runs, giving p50/p95. model is used to find the .inputs file (for ctx-cache models pass the original model). */
    internal fun bench4(path: String, model: File, label: String, opts: OrtSession.SessionOptions, out: (String) -> Unit): R? {
        val t0 = System.nanoTime()
        val s = try { env.createSession(path, opts) } catch (t: Throwable) {
            out("  [$label] session creation failed: ${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(4)?.joinToString(" | ")}"); return null
        }
        val tLoad = (System.nanoTime() - t0) / 1e6
        out("  [$label] session created %.0fms".format(tLoad))
        try {
            val fi = fileInputs(s, model)
            val ins = fi ?: inputs(s)
            val usedReal = fi != null
            try {
                val a = System.nanoTime()
                val first = s.run(ins).use { firstOut(it) }
                val tFirst = (System.nanoTime() - a) / 1e6
                repeat(3) { s.run(ins).close() }
                val ts = DoubleArray(20) { val b = System.nanoTime(); s.run(ins).close(); (System.nanoTime() - b) / 1e6 }
                val sorted = ts.sorted()
                val p50 = sorted[sorted.size / 2]; val p95 = sorted[Math.ceil(0.95 * sorted.size).toInt() - 1]
                out("  [$label] first run %.1fms · steady p50 %.1fms · p95 %.1fms · average %.1fms (20 runs) · input=%s".format(tFirst, p50, p95, ts.average(), if (usedReal) "real (.inputs)" else "random"))
                return R(ts.average(), first, tLoad, tFirst, p50, p95, usedReal)
            } finally { ins.values.forEach { it.close() } }
        } catch (t: Throwable) {
            out("  [$label] run failed: ${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(4)?.joinToString(" | ")}"); return null
        } finally { s.close() }
    }

    internal fun snrDb(ref: FloatArray?, x: FloatArray?): String {
        if (ref == null || x == null || ref.size != x.size) return "can't compare"
        var e = 0.0; var p = 0.0; var bad = 0
        for (i in ref.indices) {
            if (x[i].isNaN() || x[i].isInfinite()) { bad++; continue }
            val d = (ref[i] - x[i]).toDouble(); e += d * d; p += ref[i].toDouble() * ref[i]
        }
        if (bad > 0) return "NaN/Inf×$bad"
        return "%.1fdB".format(10 * Math.log10(p / maxOf(e, 1e-30)))
    }

    private fun bench(path: String, label: String, opts: OrtSession.SessionOptions, out: (String) -> Unit): R? {
        val t0 = System.nanoTime()
        val s = try { env.createSession(path, opts) } catch (t: Throwable) {
            out("  [$label] session creation failed: ${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(3)?.joinToString(" | ")}"); return null
        }
        val tLoad = (System.nanoTime() - t0) / 1e6
        try {
            val ins = inputs(s)
            try {
                val a = System.nanoTime()
                val first = s.run(ins).use { firstOut(it) }
                val tFirst = (System.nanoTime() - a) / 1e6
                val b = System.nanoTime()
                repeat(5) { s.run(ins).close() }
                val avg = (System.nanoTime() - b) / 5e6
                out("  [$label] load %.0fms · first run %.0fms · average %.1fms".format(tLoad, tFirst, avg))
                return R(avg, first)
            } finally { ins.values.forEach { it.close() } }
        } catch (t: Throwable) {
            out("  [$label] run failed: ${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(3)?.joinToString(" | ")}"); return null
        } finally { s.close() }
    }

    internal fun relErr(a: FloatArray?, b: FloatArray?): String {
        if (a == null || b == null || a.size != b.size) return "can't compare"
        var mx = 1e-9; var d = 0.0
        for (i in a.indices) { mx = maxOf(mx, Math.abs(a[i].toDouble())); d = maxOf(d, Math.abs((a[i] - b[i]).toDouble())) }
        return "%.3f".format(d / mx)
    }

    internal fun cpuOpts(th: Int): OrtSession.SessionOptions = cpu(th)
    private fun cpu(th: Int) = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT); setIntraOpNumThreads(th); setInterOpNumThreads(1)
        // QNN only accepts static shapes: fix the dynamic dimensions to the length used by real-time inference
        setSymbolicDimensionValue("T", 16320); setSymbolicDimensionValue("time", 128)
    }

    private fun qnn(backend: String, strict: Boolean, extra: Map<String, String> = emptyMap(), cfg: Map<String, String> = emptyMap()) = cpu(4).apply {
        val m = HashMap<String, String>()
        m["backend_path"] = qnnDir?.let { "$it/$backend" } ?: backend
        m.putAll(extra)
        cfg.forEach { (k, v) -> addConfigEntry(k, v) }
        // fp32 graph + enable_htp_fp16_precision=1: executed by the HTP in fp16 (supported by the ORT 1.22 QNN EP)
        if (backend.contains("Htp")) { m["htp_performance_mode"] = "burst"; m["enable_htp_fp16_precision"] = "1" }
        addQnn(m)
        if (strict) addConfigEntry("session.disable_cpu_ep_fallback", "1")
        setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO)
    }

    /** qnntest-7: ORT WebGPU EP (Dawn/Vulkan), same as mobile-rvc; needs -PperftestWebgpu=true to build with the generic onnxruntime-android */
    private fun webgpu(): OrtSession.SessionOptions {
        env.version  // create the OrtEnvironment first: otherwise addWebGPU reports "DefaultLogger not registered"
        return cpu(4).apply { addWebGPU(HashMap()); setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO) }
    }
    private fun nnapi(): OrtSession.SessionOptions {
        env.version
        return cpu(4).apply { addNnapi(); setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO) }
    }
    val TIERS7 = listOf("cpu" to "CPU 4 threads", "nnapi" to "NNAPI(APU/NPU)", "webgpu" to "GPU(WebGPU/Vulkan)")

    val TIERS = listOf("cpu" to "CPU 4 threads", "gpu" to "GPU(QNN)", "htp" to "NPU(QNN HTP)", "htp_strict" to "NPU whole graph (no fallback)")
    /** qnntest-4: the vocoder graph / hubert fp32 graph run in fp16 on the HTP */
    val TIERS4 = listOf("cpu" to "CPU 4 threads", "htp" to "NPU fp16 (fallback allowed)", "htp_strict" to "NPU fp16 whole graph (no fallback)", "htp_ctx" to "NPU fp16 whole graph + context cache")
    /** Which models qnntest-4 tests: the output of dec_rewrite.py and the fp32 hubert */
    fun isQ4Model(name: String) = name.contains("_dec_") || name.contains("_synth_rw") || name.startsWith("hubert_f32")
    internal fun tierLabel(t: String) = (TIERS + TIERS4 + TIERS6 + TIERS7 + TIERS9).firstOrNull { it.first == t }?.second ?: t

    /** ORT writes its logs to logcat on Android: grab the lines in this process about QNN partitioning / failure reasons */
    private fun qnnLogs(since: String, out: (String) -> Unit) {
        runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "tag", "--pid=${android.os.Process.myPid()}", "-T", since).redirectErrorStream(true).start()
            val keys = Regex("(?i)partition|supported|failed|error|fastrpc|transport|backend|op type|validation|qnn|safeint|fp16|precision|context")
            var n = 0
            p.inputStream.bufferedReader().forEachLine { l ->
                if (keys.containsMatchIn(l) && n < 60) { out("    log: " + l.take(260)); n++ }
            }
            p.waitFor()
        }
    }

    /** A single model × a single tier (each item runs in its own process, so a crash only loses that one). Finally outputs RESULT|model|tier|average ms, or FAIL */
    fun runOne(f: File, tier: String, out: (String) -> Unit) {
        if (isQ4Model(f.name)) { runOne4(f, tier, out); return }
        val label = tierLabel(tier)
        val since = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        val opts = when (tier) {
            "cpu" -> cpu(4); "gpu" -> qnn("libQnnGpu.so", false); "webgpu" -> webgpu(); "nnapi" -> nnapi()
            "htp" -> qnn("libQnnHtp.so", false); else -> qnn("libQnnHtp.so", true)
        }
        val r = bench(f.absolutePath, label, opts, out)
        if (tier != "cpu") qnnLogs(since, out)
        if (r != null && tier != "cpu") {
            val c = bench(f.absolutePath, "against CPU", cpu(4)) {}
            out("  [$label] error against the CPU output ${relErr(c?.out, r.out)}")
        }
        out("RESULT|${f.name}|$tier|${r?.let { "%.1f".format(it.ms) } ?: "FAIL"}")
    }

    /**
     * qnntest-4: a single model × tier. Outputs
     *   RESULT|model|tier|average ms (compatible with the old summary)
     *   RESULT4|model|tier|session creation ms|first run ms|p50|p95|SNR against CPU|input
     */
    fun runOne4(f: File, tier: String, out: (String) -> Unit) {
        val label = tierLabel(tier)
        val since = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        var r: R? = null
        var loadNote = ""
        when (tier) {
            "cpu" -> r = bench4(f.absolutePath, f, label, cpu(4), out)
            "gpu" -> r = bench4(f.absolutePath, f, label, qnn("libQnnGpu.so", false), out)
            "webgpu" -> r = bench4(f.absolutePath, f, label, webgpu(), out)
            "nnapi" -> r = bench4(f.absolutePath, f, label, nnapi(), out)
            "htp" -> r = bench4(f.absolutePath, f, label, qnn("libQnnHtp.so", false), out)
            "htp_strict" -> r = bench4(f.absolutePath, f, label, qnn("libQnnHtp.so", true), out)
            "htp_ctx" -> {
                // Step 1: compile and export the QNN context (finalization mode 3, same as mobile-rvc); step 2: load from the cache and measure again
                val dir = File(f.parentFile, "ctxcache").also { it.mkdirs() }
                val ctx = File(dir, f.name.removeSuffix(".onnx") + "_htp_ctx.onnx"); ctx.delete()
                val opt = mapOf("htp_graph_finalization_optimization_mode" to "3")
                val t0 = System.nanoTime()
                val ok = try {
                    env.createSession(f.absolutePath, qnn("libQnnHtp.so", true, opt, mapOf("ep.context_enable" to "1", "ep.context_file_path" to ctx.absolutePath, "ep.context_embed_mode" to "1"))).close(); true
                } catch (t: Throwable) { out("  [$label] context generation failed: ${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(4)?.joinToString(" | ")}"); false }
                val tGen = (System.nanoTime() - t0) / 1e6
                if (ok && ctx.isFile) {
                    out("  [$label] context generated %.0fms (%.1f MB)".format(tGen, ctx.length() / 1e6))
                    loadNote = "created %.0f".format(tGen)
                    r = bench4(ctx.absolutePath, f, "$label · from the cache", qnn("libQnnHtp.so", true, opt), out)
                } else if (ok) out("  [$label] session created but no context file was written ${ctx.path}")
            }
            else -> out("  unknown tier $tier")
        }
        if (tier != "cpu") qnnLogs(since, out)
        var snr = "-"
        if (r != null && tier != "cpu") {
            val c = bench4(f.absolutePath, f, "against CPU", cpu(4)) {}
            snr = snrDb(c?.out, r.out)
            out("  [$label] SNR against the CPU output $snr · max relative error ${relErr(c?.out, r.out)}")
        }
        out("RESULT|${f.name}|$tier|${r?.let { "%.1f".format(it.ms) } ?: "FAIL"}")
        out("RESULT4|${f.name}|$tier|" + (r?.let { "%.0f%s|%.1f|%.1f|%.1f|%s|%s".format(it.load, if (loadNote.isEmpty()) "" else "($loadNote)", it.first, it.p50, it.p95, snr, if (it.realInput) "real" else "random") } ?: "FAIL"))
    }

    /** qnntest-9: Dimensity NPU through LiteRT (LiteRtProbe.kt); matching models <name>.onnx + <name>.tflite + <name>.onnx.inputs */
    val TIERS9 = listOf("ort_cpu" to "ORT CPU 4 threads", "lrt_cpu" to "LiteRT CPU 4 threads", "lrt_npu" to "LiteRT NPU fp16", "lrt_npu_cache" to "LiteRT NPU + compile cache")

    /** qnntest-9 summary: one line per check; the last line has p50 / SNR / NPU share of every model in one line */
    fun summary9(lines: List<String>, where: String): List<String> {
        val rows = lines.filter { it.startsWith("RESULT9|") }.map { it.split('|') }
        val crash = lines.filter { it.startsWith("RESULT|") }.map { it.split('|') }.filter { it.size >= 4 && (it[3] == "CRASH" || it[3] == "TIMEOUT") }
        val byModel = LinkedHashMap<String, MutableMap<String, List<String>>>()
        rows.forEach { p -> byModel.getOrPut(p[1]) { LinkedHashMap() }[p[2]] = p }
        crash.forEach { p -> byModel.getOrPut(p[1]) { LinkedHashMap() }[p[2]] = listOf("", p[1], p[2], p[3]) }
        val short = mapOf("ort_cpu" to "ORT", "lrt_cpu" to "LRT-CPU", "lrt_npu" to "NPU", "lrt_npu_cache" to "NPU cache")
        val one = byModel.map { (m, t) ->
            "$m " + TIERS9.joinToString(" ") { (k, _) ->
                val p = t[k]
                "${short[k]}=" + when {
                    p == null -> "-"
                    p.size < 9 -> p.getOrNull(3) ?: "FAIL"
                    else -> "${p[5]}ms" + (if (k != "ort_cpu") "/${p[7]}" else "") + (if (k.startsWith("lrt_npu")) "/${p[8]}" else "") + (if (k == "lrt_npu_cache") "/load${p[3]}" else "")
                }
            }
        }
        return listOf("== $VERSION summary · $where (build ms|first run ms|p50|p95|SNR vs ORT CPU|share on the NPU) ==") +
            rows.map { p -> "${p[1]} · ${tierLabel(p[2])}: " + p.drop(3).joinToString(" | ") } +
            crash.map { p -> "${p[1]} · ${tierLabel(p[2])}: ${p[3]}" } +
            listOf("$VERSION summary in one line ($where, p50/SNR/NPU): " + one.joinToString("; "))
    }

    /** qnntest-4 summary: one line per model × tier */
    fun summary4(lines: List<String>): List<String> {
        val rows = lines.filter { it.startsWith("RESULT4|") }.map { it.split('|') }
        val crash = lines.filter { it.startsWith("RESULT|") }.map { it.split('|') }.filter { it.size >= 4 && (it[3] == "CRASH" || it[3] == "TIMEOUT") }
        return listOf("== $VERSION summary (session ms|first run ms|p50|p95|SNR vs CPU|input) ==") +
            rows.map { p -> "${p[1]} · ${tierLabel(p[2])}: " + p.drop(3).joinToString(" | ") } +
            crash.map { p -> "${p[1]} · ${tierLabel(p[2])}: ${p[3]}" }
    }

    /** Summarize the RESULT lines */
    fun summary(lines: List<String>): List<String> {
        val res = LinkedHashMap<String, MutableMap<String, String>>()
        lines.filter { it.startsWith("RESULT|") }.forEach { l ->
            val p = l.split('|'); if (p.size >= 4) res.getOrPut(p[1]) { HashMap() }[p[2]] = p[3]
        }
        return listOf("== summary (mean ms per run; FAIL=failed, CRASH=process crashed) ==") + res.map { (m, t) ->
            "$m: " + TIERS.joinToString(" · ") { (k, n) -> "$n ${t[k] ?: "-"}" }
        }
    }

    // ---------------- qnntest-6: the QNN libraries are not in the APK; they are downloaded to an external directory on demand and then loaded ----------------

    /** SoC → HTP architecture (stub/skel version) */
    fun htpArch(soc: String?): String? = when (soc?.uppercase()) {
        "SM8550", "SM8550P" -> "V73"; "SM8650", "SM8650P" -> "V75"; "SM8750", "SM8750P" -> "V79"; "SM8850", "SM8850P" -> "V81"
        "SM7675", "SM7635" -> "V73"; "SM8635" -> "V75"; else -> null
    }

    /** When non-empty, backend_path uses an absolute path under this directory */
    @Volatile var qnnDir: String? = null

    /**
     * Preload the QNN libraries from dir (System.load by absolute path), so that when libQnnHtp later dlopens stub/prepare by soname it hits the already loaded libraries;
     * then put dir at the front of ADSP_LIBRARY_PATH so the DSP side finds the skel through it.
     */
    fun useQnnDir(dir: String, out: (String) -> Unit): Boolean {
        val d = File(dir)
        if (!File(d, "libQnnHtp.so").isFile) { out("  QNN directory $dir has no libQnnHtp.so"); return false }
        qnnDir = d.absolutePath
        runCatching { android.system.Os.setenv("ADSP_LIBRARY_PATH", "${d.absolutePath};/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp", true) }
        val stubs = d.listFiles()?.map { it.name }?.filter { Regex("libQnnHtpV\\d+Stub\\.so").matches(it) }?.sorted() ?: emptyList()
        val order = listOf("libQnnSystem.so") + stubs + listOf("libQnnHtp.so", "libQnnHtpPrepare.so")
        val loaded = ArrayList<String>()
        for (n in order) {
            val f = File(d, n)
            if (!f.isFile) { out("  preload $n: not in the directory"); continue }
            try { System.load(f.absolutePath); loaded += n } catch (t: Throwable) { out("  preload $n failed: ${t.javaClass.simpleName}: ${t.message?.take(200)}") }
        }
        out("  QNN directory ${d.absolutePath} · preloaded ${loaded.joinToString()}")
        return true
    }

    /** Look at /proc/self/maps for the QNN libraries actually mapped in, and their paths */
    private fun mapsQnn(out: (String) -> Unit) {
        val libs = runCatching { File("/proc/self/maps").readLines().mapNotNull { l -> l.substringAfter(" /", "").takeIf { it.contains("libQnn") }?.let { "/$it".trim() } }.distinct() }.getOrDefault(emptyList())
        out("  mapped QNN libraries: " + (if (libs.isEmpty()) "none" else libs.joinToString(", ")))
    }

    val TIERS6 = listOf("cpu" to "CPU 4 threads", "x_htp" to "external QNN · NPU fp16 whole graph", "x_ctx" to "external QNN · whole graph + context cache", "x_noprep" to "external QNN · no compiler · cache only")

    /**
     * qnntest-6: a single model × tier. dir = the full QNN package directory; noprepDir = the same package without libQnnHtpPrepare.so.
     * x_ctx generates ctxcache/<model>_x_ctx.onnx; x_noprep loads only from this cache (simulating the compiler download being deleted after use).
     */
    fun runOne6(f: File, tier: String, dir: String?, noprepDir: String?, out: (String) -> Unit) {
        val label = tierLabel(tier)
        val since = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        var r: R? = null
        var loadNote = ""
        val ctx = File(File(f.parentFile, "ctxcache").also { it.mkdirs() }, f.name.removeSuffix(".onnx") + "_x_ctx.onnx")
        val opt = mapOf("htp_graph_finalization_optimization_mode" to "3")
        if (tier != "cpu") {
            val use = if (tier == "x_noprep") noprepDir else dir
            if (use == null || !useQnnDir(use, out)) { out("RESULT|${f.name}|$tier|FAIL"); out("RESULT4|${f.name}|$tier|FAIL"); return }
        }
        when (tier) {
            "cpu" -> r = bench4(f.absolutePath, f, label, cpu(4), out)
            "x_htp" -> r = bench4(f.absolutePath, f, label, qnn("libQnnHtp.so", true), out)
            "x_ctx" -> {
                ctx.delete()
                val t0 = System.nanoTime()
                val ok = try {
                    env.createSession(f.absolutePath, qnn("libQnnHtp.so", true, opt, mapOf("ep.context_enable" to "1", "ep.context_file_path" to ctx.absolutePath, "ep.context_embed_mode" to "1"))).close(); true
                } catch (t: Throwable) { out("  [$label] context generation failed: ${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(4)?.joinToString(" | ")}"); false }
                val tGen = (System.nanoTime() - t0) / 1e6
                if (ok && ctx.isFile) {
                    out("  [$label] context generated %.0fms (%.1f MB)".format(tGen, ctx.length() / 1e6))
                    loadNote = "created %.0f".format(tGen)
                    r = bench4(ctx.absolutePath, f, "$label · from the cache", qnn("libQnnHtp.so", true, opt), out)
                } else if (ok) out("  [$label] session created but no context file was written ${ctx.path}")
            }
            "x_noprep" -> {
                if (!ctx.isFile) out("  [$label] no context cache ${ctx.path} (run x_ctx first)")
                else r = bench4(ctx.absolutePath, f, label, qnn("libQnnHtp.so", true, opt), out)
            }
            else -> out("  unknown tier $tier")
        }
        if (tier != "cpu") { mapsQnn(out); qnnLogs(since, out) }
        var snr = "-"
        if (r != null && tier != "cpu") {
            val c = bench4(f.absolutePath, f, "against CPU", cpu(4)) {}
            snr = snrDb(c?.out, r.out)
            out("  [$label] SNR against the CPU output $snr · max relative error ${relErr(c?.out, r.out)}")
        }
        out("RESULT|${f.name}|$tier|${r?.let { "%.1f".format(it.ms) } ?: "FAIL"}")
        out("RESULT4|${f.name}|$tier|" + (r?.let { "%.0f%s|%.1f|%.1f|%.1f|%s|%s".format(it.load, if (loadNote.isEmpty()) "" else "($loadNote)", it.first, it.p50, it.p95, snr, if (it.realInput) "real" else "random") } ?: "FAIL"))
    }

    /** Model directory on the shell side of the MicMask release build; if present, test the ones here (standard names) */
    const val MM_DIR = "/data/local/tmp/micmask-models"
    val MODEL_NAMES = listOf("hubert_f32_static.onnx", "hubert_qnn_a16w8.onnx", "synth_qnn_a16w8.onnx", "synth_f32_static.onnx", "hubert_dyn8.onnx", "rmvpe_q8.onnx", "atri48_stream_qdq.onnx", "atri48_stream_b50_qdq.onnx", "atri48_stream_fp32.onnx")
}
