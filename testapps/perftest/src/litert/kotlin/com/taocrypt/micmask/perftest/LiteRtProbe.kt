package com.taocrypt.micmask.perftest

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.TensorInfo
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.NpuCompatibilityChecker
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * qnntest-9: Dimensity NPU through LiteRT CompiledModel + MediaTek NeuroPilot (JIT, compiled on the device).
 *
 * The models are in the model folder in pairs: <name>.onnx (for ORT, also the reference for the SNR), <name>.tflite (for LiteRT, an fp32 graph converted with convert/onnx2tflite.py,
 * same input and output shapes as the ONNX file), <name>.onnx.inputs (real inputs, used by both).
 *
 * tiers
 *   ort_cpu        ORT CPU, 4 threads (.onnx)
 *   lrt_cpu        LiteRT CPU, 4 threads (.tflite, XNNPACK)
 *   lrt_npu        LiteRT NPU: Options(NPU) (falls back to the CPU by itself), no compile cache → compiled on the device every time;
 *                  for fp32 graphs the MediaTek compiler plugin always sets relaxComputationFloat32toFloat16, so the NPU computes in fp16 (read in LiteRT v2.4.2 compile_model.cc)
 *   lrt_npu_cache  as above + compile cache: empties the cache folder and fills it once, then builds the model again from the same folder (loaded from the cache) and measures
 *
 * How much the NPU takes: LiteRT writes "Partitioned subgraph<i>, selected X ops, from a total of Y ops" to logcat (tag litert); the share is worked out from it;
 * then /proc/self/maps is checked for libLiteRtDispatch_MediaTek / libneuron*.
 */
object LiteRtProbe {
    const val AVAILABLE = true
    private const val VER = "2.4.2"
    const val VERSION_NAME = "LiteRT $VER + litert-npu-runtime-mediatek $VER"
    private val ortEnv by lazy { OrtEnvironment.getEnvironment() }
    val NEURON_LIBS = listOf("libneuronusdk_adapter.mtk.so", "libneuronusdk_adapter.9.mtk.so", "libneuron_adapter_mgvi.so", "libneuron_sys_util.mtk.so", "libapuwareutils_v2.mtk.so")

    /** A Context that only overrides getCacheDir: Environment.create(context, …, enableCompilerCache=true) uses it only for the cache folder (read in Environment.kt) */
    private class CacheCtx(private val dir: File) : android.content.ContextWrapper(null) {
        override fun getCacheDir(): File = dir
    }

    private fun npuOptions(libDir: String?): Map<Environment.Option, String> =
        if (libDir == null) emptyMap() else mapOf(Environment.Option.DispatchLibraryDir to libDir, Environment.Option.CompilerPluginLibraryDir to libDir)

    fun header(out: (String) -> Unit, libDir: String?) {
        out("LiteRT $VER (com.google.ai.edge.litert:litert + litert-npu-runtime-mediatek) · libDir=$libDir")
        out("  NpuCompatibilityChecker.Mediatek=${runCatching { NpuCompatibilityChecker.Mediatek.isDeviceSupported() }.getOrElse { "error $it" }}")
        for (n in listOf("libLiteRt.so", "libLiteRtCompilerPlugin_MediaTek.so", "libLiteRtDispatch_MediaTek.so", "liblitert_jni.so"))
            out("  $n in libDir: ${libDir?.let { File(it, n).isFile } ?: "?"}")
        for (n in NEURON_LIBS) {
            val onDisk = listOf("/vendor/lib64/$n", "/system/lib64/$n", "/system_ext/lib64/$n").firstOrNull { File(it).exists() }
            val load = try { System.loadLibrary(n.removePrefix("lib").removeSuffix(".so")); "loads" } catch (t: Throwable) { "failed to load: ${t.message?.take(140)}" }
            out("  $n: ${onDisk ?: "file not found"} · $load")
        }
        runCatching {
            val pub = File("/vendor/etc").listFiles()?.filter { it.name.startsWith("public.libraries") }.orEmpty()
            val hits = pub.flatMap { f -> f.readLines().filter { it.contains("neuron") || it.contains("apuware") }.map { "${f.name}: ${it.trim()}" } }
            out("  neuron/apuware in vendor public.libraries: ${if (hits.isEmpty()) "none (or not readable)" else hits.joinToString("; ")}")
        }
        runCatching {
            Environment.create(npuOptions(libDir)).use { e -> out("  accelerators available to Environment: ${e.getAvailableAccelerators()}") }
        }.onFailure { out("  creating Environment failed: $it") }
    }

    /** ORT CPU reference: reads .onnx.inputs (in the order of the session's inputs, fp32), returns the input arrays, the input shapes and the first output */
    private class Ref(val ins: List<FloatArray>, val shapes: List<LongArray>, val out: FloatArray?)

    private fun ortRef(onnx: File, out: (String) -> Unit): Ref? {
        val inF = File(onnx.path + ".inputs")
        if (!onnx.isFile) { out("  ${onnx.name} is missing (needed as SNR reference and for the ORT tier)"); return null }
        if (!inF.isFile) { out("  ${inF.name} is missing"); return null }
        val opts = ai.onnxruntime.OrtSession.SessionOptions().apply { setIntraOpNumThreads(4); setInterOpNumThreads(1) }
        ortEnv.createSession(onnx.path, opts).use { s ->
            val infos = s.inputNames.map { it to (s.inputInfo[it]!!.info as TensorInfo) }
            if (infos.any { it.second.type != OnnxJavaType.FLOAT }) { out("  has an input that isn't float, qnntest-9 doesn't support that"); return null }
            val bb = ByteBuffer.wrap(inF.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val need = infos.sumOf { it.second.shape.fold(1L) { a, b -> a * b } * 4 }
            if (inF.length() != need) { out("  ${inF.name}: size ${inF.length()} ≠ the $need needed"); return null }
            val arrs = infos.map { (_, ti) -> FloatArray(ti.shape.fold(1L) { a, b -> a * b }.toInt()) { bb.float } }
            val tensors = infos.mapIndexed { i, (n, ti) -> n to OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(arrs[i]), ti.shape) }.toMap()
            try {
                val o = s.run(tensors).use { r -> (r.get(0) as OnnxTensor).floatBuffer.let { fb -> FloatArray(fb.remaining()).also { fb.get(it) } } }
                return Ref(arrs, infos.map { it.second.shape }, o)
            } finally { tensors.values.forEach { it.close() } }
        }
    }

    private fun litertLogs(since: String, out: (String) -> Unit): String {
        var sel = 0L; var tot = 0L; var parts = 0L; var seen = false
        runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "tag", "--pid=${android.os.Process.myPid()}", "-T", since).redirectErrorStream(true).start()
            val keys = Regex("(?i)partition|selected|plugin|dispatch|npu|neuron|mediatek|mtk|apu|accelerat|fallback|compil|cache|fail|error|unsupported|not supported")
            val re = Regex("selected (\\d+) ops, from a total of (\\d+) ops\\. resulted in (\\d+) partitions")
            var n = 0
            p.inputStream.bufferedReader().forEachLine { l ->
                re.find(l)?.let { m -> seen = true; sel += m.groupValues[1].toLong(); tot += m.groupValues[2].toLong(); parts += m.groupValues[3].toLong() }
                if (keys.containsMatchIn(l) && n < 50) { out("    log: " + l.take(260)); n++ }
            }
            p.waitFor()
        }
        return if (seen) "NPU ${sel}/${tot} ops (${if (tot > 0) "%.0f".format(100.0 * sel / tot) else "?"}%) · ${parts} parts" else "no partition log seen"
    }

    private fun mapsNpu(out: (String) -> Unit): Boolean {
        val libs = runCatching {
            File("/proc/self/maps").readLines().mapNotNull { l -> l.substringAfter(" /", "").takeIf { s -> Regex("(?i)LiteRtDispatch|LiteRtCompilerPlugin|neuron|apuware|apusys").containsMatchIn(s) }?.let { "/$it".trim() } }.distinct()
        }.getOrDefault(emptyList())
        out("  NPU libraries mapped: " + (if (libs.isEmpty()) "none" else libs.joinToString(", ")))
        return libs.any { it.contains("LiteRtDispatch_MediaTek") }
    }

    private class B(val load: Double, val first: Double, val p50: Double, val p95: Double, val avg: Double, val out: FloatArray?)

    /** After building the model: write the inputs, first run, 3 warm-up runs, 20 timed runs; the output taken is the one with as many elements as the reference */
    private fun benchModel(m: CompiledModel, ref: Ref, load: Double, label: String, out: (String) -> Unit): B? {
        val ins = m.createInputBuffers(); val outs = m.createOutputBuffers()
        try {
            if (ins.size != ref.ins.size) { out("  [$label] number of inputs ${ins.size} ≠ ONNX ${ref.ins.size}"); return null }
            ins.forEachIndexed { i, b -> b.writeFloat(ref.ins[i]) }
            val a = System.nanoTime(); m.run(ins, outs); val first = (System.nanoTime() - a) / 1e6
            val res = outs.map { it.readFloat() }
            val y = res.firstOrNull { it.size == ref.out?.size } ?: res.firstOrNull()
            repeat(3) { m.run(ins, outs) }
            val ts = DoubleArray(20) { val b = System.nanoTime(); m.run(ins, outs); (System.nanoTime() - b) / 1e6 }
            val s = ts.sorted(); val p50 = s[s.size / 2]; val p95 = s[Math.ceil(0.95 * s.size).toInt() - 1]
            out("  [$label] first run %.1fms · steady p50 %.1fms · p95 %.1fms · mean %.1fms (20 runs) · %d outputs".format(first, p50, p95, ts.average(), res.size))
            return B(load, first, p50, p95, ts.average(), y)
        } finally { ins.forEach { it.close() }; outs.forEach { it.close() } }
    }

    private fun err(t: Throwable) = "${t.javaClass.simpleName}: ${t.message?.lineSequence()?.take(4)?.joinToString(" | ")}"

    /** One model × tier; f is a .tflite (or a .onnx for the ort_cpu tier) */
    fun runOne9(f: File, tier: String, libDir: String?, cacheRoot: File, out: (String) -> Unit) {
        val base = f.path.removeSuffix(".tflite").removeSuffix(".onnx")
        val onnx = File("$base.onnx"); val tfl = File("$base.tflite"); val name = File(base).name
        val since = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        runCatching { android.system.Os.setenv("TMPDIR", cacheRoot.absolutePath, true) }
        var b: B? = null; var note = ""; var npu = "-"
        if (tier == "ort_cpu") {
            val r = Probe.bench4(onnx.path, onnx, "ORT CPU 4 threads", Probe.cpuOpts(4), out)
            if (r != null) b = B(r.load, r.first, r.p50, r.p95, r.ms, null)
            emit(name, tier, b, note, "-", "-", out); return
        }
        if (!tfl.isFile) { out("  ${tfl.name} is missing"); emit(name, tier, null, note, "-", "-", out); return }
        val ref = try { ortRef(onnx, out) } catch (t: Throwable) { out("  ORT reference failed: ${err(t)}"); null }
        if (ref == null) { emit(name, tier, null, note, "-", "-", out); return }
        System.gc()
        when (tier) {
            "lrt_cpu" -> try {
                Environment.create().use { env ->
                    val o = CompiledModel.Options(Accelerator.CPU).apply { cpuOptions = CompiledModel.CpuOptions(numThreads = 4) }
                    val t0 = System.nanoTime()
                    CompiledModel.create(tfl.path, o, env).use { m ->
                        val load = (System.nanoTime() - t0) / 1e6; out("  [LiteRT CPU] building the model %.0fms".format(load))
                        b = benchModel(m, ref, load, "LiteRT CPU 4 threads", out)
                    }
                }
            } catch (t: Throwable) { out("  [LiteRT CPU] failed: ${err(t)}") }
            "lrt_npu" -> try {
                Environment.create(npuOptions(libDir)).use { env ->
                    out("  [LiteRT NPU] accelerators available to Environment: ${runCatching { env.getAvailableAccelerators() }.getOrNull()}")
                    val t0 = System.nanoTime()
                    CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env).use { m ->
                        val load = (System.nanoTime() - t0) / 1e6; out("  [LiteRT NPU] building the model (compiling on the device included) %.0fms".format(load)); note = "compiled"
                        b = benchModel(m, ref, load, "LiteRT NPU fp16", out)
                        mapsNpu(out)
                    }
                }
            } catch (t: Throwable) { out("  [LiteRT NPU] failed: ${err(t)}") }
            "lrt_npu_cache" -> {
                val dir = File(cacheRoot, "lrtcache/$name"); dir.deleteRecursively(); dir.mkdirs()
                var gen = -1.0
                try {
                    Environment.create(CacheCtx(dir), npuOptions(libDir), true).use { env ->
                        val t0 = System.nanoTime()
                        CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env).use { }
                        gen = (System.nanoTime() - t0) / 1e6
                    }
                    val sz = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    out("  [NPU+cache] creating %.0fms · cache %d files %.1f MB (%s)".format(gen, dir.walkTopDown().count { it.isFile }, sz / 1e6, dir.path))
                    if (sz == 0L) out("  [NPU+cache] the cache folder is empty: the compiled result wasn't written (the whole graph may have fallen back to the CPU, or this version doesn't cache)")
                } catch (t: Throwable) { out("  [NPU+cache] creating failed: ${err(t)}") }
                if (gen >= 0) try {
                    Environment.create(CacheCtx(dir), npuOptions(libDir), true).use { env ->
                        val t0 = System.nanoTime()
                        CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env).use { m ->
                            val load = (System.nanoTime() - t0) / 1e6; out("  [NPU+cache] building the model from the cache %.0fms".format(load)); note = "created %.0f".format(gen)
                            b = benchModel(m, ref, load, "LiteRT NPU+cache", out)
                            mapsNpu(out)
                        }
                    }
                } catch (t: Throwable) { out("  [NPU+cache] loading from the cache failed: ${err(t)}") }
            }
            else -> out("  unknown tier $tier")
        }
        npu = litertLogs(since, out)
        val snr = Probe.snrDb(ref.out, b?.out)
        if (b != null) out("  SNR against the ORT CPU output $snr · largest relative error ${Probe.relErr(ref.out, b?.out)} · $npu")
        emit(name, tier, b, note, snr, npu, out)
    }

    private fun emit(name: String, tier: String, b: B?, note: String, snr: String, npu: String, out: (String) -> Unit) {
        out("RESULT|$name|$tier|${b?.let { "%.1f".format(it.avg) } ?: "FAIL"}")
        out("RESULT9|$name|$tier|" + (b?.let { "%.0f%s|%.1f|%.1f|%.1f|%s|%s".format(it.load, if (note.isEmpty()) "" else "($note)", it.first, it.p50, it.p95, snr, npu) } ?: "FAIL"))
    }
}
