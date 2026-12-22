package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import android.content.Context
import android.net.Uri
import micmask.core.PthImport
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Converts an RVC .pth into a MicMask streaming model on the phone (standard tier 0.35 s + power-saving tier 0.55 s).
 * Template pack assets/pthkit.zip: <v1|v2>_<32|40|48>k_L<35|55>_{f32,qdq}.onnx + .plan; cal.bin holds 8 segments of calibration features.
 * Only v1/v2 inference models with pitch (f0=1) are supported; no index retrieval.
 */
object PthConvert {

    /** @return voice id (generates two files: standard tier + power-saving tier) */
    fun run(ctx: Context, uri: Uri, displayName: String, progress: (String) -> Unit): String =
        PthInstall.convertOnce(uri.toString(), displayName) { convert(ctx, listOf(uri to 1f), displayName, progress) }

    /**
     * Voice blend ("model fusion"): a new voice whose weights are (1 − [t])·A + [t]·B, a speaker that does not exist.
     * Both .pth need the same structure (version, sample rate, pitch); indexes are not mixed. Holds both weight sets in memory.
     */
    fun blend(ctx: Context, a: Uri, b: Uri, t: Float, displayName: String, progress: (String) -> Unit): String {
        val w = t.coerceIn(0f, 1f)
        return PthInstall.convertOnce("$a|$b|$w", displayName) { convert(ctx, listOf(a to 1f - w, b to w), displayName, progress) }
    }

    /** The first set of weights with the others added to it, [k] = the share of each. Same names and sizes everywhere; one tensor of each is in memory at a time */
    internal class Mix(private val sets: List<PthImport.Weights>, private val k: List<Float>) : PthImport.Weights {
        override fun get(name: String): FloatArray {
            val a = sets[0][name]
            for ((j, s) in sets.withIndex()) {
                if (j == 0) { for (i in a.indices) a[i] = a[i] * k[0]; continue }
                val b = runCatching { s[name] }.getOrNull()?.takeIf { it.size == a.size } ?: throw IllegalArgumentException(tr("两个音色结构不同，不能混合"))
                for (i in a.indices) a[i] += b[i] * k[j]
            }
            return a
        }
        override fun bytes(name: String) = sets[0].bytes(name)
        override fun writeRaw(name: String, o: java.io.OutputStream) {
            val a = get(name); val b = java.nio.ByteBuffer.allocate(a.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN); b.asFloatBuffer().put(a); o.write(b.array())
        }
        override fun close() = sets.forEach { it.close() }
    }

    private fun convert(ctx: Context, srcs: List<Pair<Uri, Float>>, displayName: String, progress: (String) -> Unit): String {
        val mem = PthImport.MemWatch()
        try {
            return convert(ctx, srcs, displayName, progress, mem)
        } catch (e: OutOfMemoryError) {
            // Low-end phones have a small Java heap (such as 256 MB). Give a message people understand; the original exception goes to the log
            L.e("pth import $displayName: out of memory: $mem", e)
            throw IllegalStateException(tr("内存不足，转换失败（本机给 App 的内存上限 {0} MB）。请关掉其他应用后重试；仍不行请带日志反馈", PthImport.heapMaxMb()), e)
        } finally {
            L.i("pth import memory $displayName: $mem")
        }
    }

    private fun convert(ctx: Context, srcs: List<Pair<Uri, Float>>, displayName: String, progress: (String) -> Unit, mem: PthImport.MemWatch): String {
        mem.mark("start")
        val work = java.nio.file.Files.createTempDirectory(ctx.cacheDir.toPath(), "pthimport-").toFile()
        try {
            progress(tr("读取 .pth"))
            val files = srcs.mapIndexed { i, (uri, _) ->
                File(work, "in$i.pth").also { f -> ctx.contentResolver.openInputStream(uri)!!.use { s -> f.outputStream().use { s.copyTo(it, 1 shl 20) } } }
            }
            val pths = files.map { PthImport.openPth(it) }
            try {
                val p = pths[0]
                val inf = PthImport.info(p)
                for (q in pths.drop(1)) PthImport.info(q).let { o ->
                    if (o.version != inf.version || o.sr != inf.sr || o.f0 != inf.f0 || o.upsample != inf.upsample)
                        throw IllegalArgumentException(tr("两个音色结构不同（{0} 与 {1}），不能混合", "${inf.version} ${inf.sr / 1000}k", "${o.version} ${o.sr / 1000}k"))
                }
                L.i("pth import $displayName: version=${inf.version} sr=${inf.sr} f0=${inf.f0} ups=${inf.upsample} vocoder=${inf.vocoder ?: "-"} speakers=${inf.speakers}; heap limit ${PthImport.heapMaxMb()}MB")
                if (!PthImport.vocoderSupported(inf.vocoder))
                    throw IllegalArgumentException(tr("不支持该声码器（{0}）：只能导入用 HiFi-GAN 声码器训练的 RVC 模型。Applio 训练时「声码器」请选 HiFi-GAN", inf.vocoder ?: "?"))
                if (inf.f0 != 1) throw IllegalArgumentException(tr("不支持无音高（f0=0）模型"))
                if (inf.version != "v1" && inf.version != "v2") throw IllegalArgumentException(tr("不支持的版本 {0}", inf.version))
                if (inf.sr !in listOf(32000, 40000, 48000)) throw IllegalArgumentException(tr("不支持的采样率 {0}", inf.sr))
                val base = "${inf.version}_${inf.sr / 1000}k"
                val need = setOf("cal.bin") + listOf("L35", "L55").flatMap { l -> listOf("${base}_$l.plan", "${base}_${l}_f32.onnx", "${base}_${l}_qdq.onnx") }
                ctx.assets.open("pthkit.zip").use { a -> ZipInputStream(a.buffered()).use { z ->
                    while (true) { val e = z.nextEntry ?: break
                        if (e.name in need) File(work, e.name).outputStream().use { z.copyTo(it) } } } }
                val miss = need.filter { !File(work, it).exists() }
                if (miss.isNotEmpty()) throw IllegalStateException(tr("模板缺失：{0}", miss.joinToString()))
                val emb = if (inf.version == "v2") 768 else 256
                val cal = PthImport.readCal(File(work, "cal.bin"), emb)
                val vid = displayName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}-]+"), "_").trim('_').ifEmpty { "pth" }
                val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
                val env = OrtEnvironment.getEnvironment()
                val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
                val staged = java.nio.file.Files.createTempDirectory(dir.toPath(), ".pth-stage-").toFile()
                mem.mark("template ready")
                // If both tiers have the same recipe (true for all current templates) the weights are calculated once; fp32 weights go to a temporary file and are read back per tensor through mmap when quantizing, so the whole table never stays on the Java heap
                var w: PthImport.Weights? = null; var wPlan: PthImport.Plan? = null
                try {
                    for ((l, suffix) in listOf("L35", "L55").zip(PthInstall.suffixes)) {
                        val tier = if (l == "L35") tr("标准档") else tr("省电档")
                        val plan = PthImport.parsePlan(File(work, "${base}_$l.plan").readText())
                        val prev = wPlan; val had = w
                        val cur: PthImport.Weights
                        if (had != null && prev != null && PthImport.sameRecipe(prev, plan)) {
                            L.i("pth import $l: same recipe as the last tier, weights reused"); cur = had
                        } else {
                            had?.close(); w = null
                            val t1 = System.currentTimeMillis()
                            val ws = pths.mapIndexed { i, q -> PthImport.weightsToFile(q, plan, File(work, "w${i}_$l.f32")) { mem.sample() } }
                            cur = if (ws.size == 1) ws[0] else Mix(ws, srcs.map { it.second })
                            w = cur; wPlan = plan
                            L.i("pth import $l: weights written to a temporary file in ${System.currentTimeMillis() - t1}ms")
                        }
                        mem.mark("$l weights")
                        val dst = File(staged, vid + suffix)
                        val t0 = System.currentTimeMillis()
                        PthImport.build(env, plan, cur, File(work, "${base}_${l}_f32.onnx"), File(work, "${base}_${l}_qdq.onnx"), cal, emb,
                            File(work, "tmp_f32.onnx"), dst, threads) { s, _ -> mem.sample(); progress("$tier · ${trStep(s)}") }
                        mem.mark("$l done")
                        L.i("pth import → ${dst.name} ${dst.length() shr 20}MB in ${System.currentTimeMillis() - t0}ms")
                    }
                    w?.close(); w = null
                    PthInstall.publish(dir, ModelStore.externalDir(ctx), staged, vid)
                    return vid
                } finally { w?.close(); staged.deleteRecursively() }
            } finally { pths.forEach { runCatching { it.close() } } }
        } finally { work.deleteRecursively() }
    }

    private fun trStep(s: String): String = when {
        s.startsWith("校准 ") -> tr("校准 {0}", s.removePrefix("校准 "))
        s.startsWith("拼装") -> tr("拼装模型")
        s == "量化" -> tr("量化")
        else -> tr("完成")
    }
}

/** RVC .index → <voice>_stream_index.bin */
object IndexConvert {
    /** Upper-limit choices for the AI page "Advanced" retrieval count: 10k (default, same as the old version) / 30k / all */
    const val CAP_KEY = "ai_index_cap"
    const val CAP_DEFAULT = 10000
    val CAPS = intArrayOf(10000, 30000, Int.MAX_VALUE)
    fun cap(ctx: Context): Int = Prefs.main(ctx).getInt(CAP_KEY, CAP_DEFAULT).let { if (it in CAPS) it else CAP_DEFAULT }

    /** Kept vectors kept×d×4 take at most 40% of this process's Java heap limit; never squeezed below 10k (the old default, which already worked) */
    fun memBudget(): Long = (Runtime.getRuntime().maxMemory() * 0.4).toLong().coerceAtLeast(CAP_DEFAULT * 768L * 4)
    /** Estimate by memory how many v2 (768-dim) entries can be kept at most, for UI hints */
    fun maxKeepV2(): Int = micmask.core.FaissImport.maxKeep(768, memBudget())

    fun run(ctx: Context, uri: Uri, vid: String): micmask.core.FaissImport.Info {
        val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
        val dst = File(dir, ModelStore.voiceFile(vid, ModelStore.LIVE_INDEX))
        val cap = cap(ctx); val budget = memBudget()
        lateinit var inf: micmask.core.FaissImport.Info
        writeAtomic(dst) { tmp ->
            inf = ctx.contentResolver.openInputStream(uri)!!.use { micmask.core.FaissImport.convert(it, tmp, cap = cap, maxBytes = budget) }
        }
        L.i("index import -> ${dst.name}: original ${inf.ntotal} entries, cap ${if (cap == Int.MAX_VALUE) "all" else cap}, kept ${inf.kept} entries × ${inf.d} dims, " +
            "${inf.nlist} clusters→${inf.lists} groups, ${dst.length() shr 20}MB; heap limit ${Runtime.getRuntime().maxMemory() shr 20}MB, budget ${budget shr 20}MB" +
            if (inf.memCapped) " (reduced to ${inf.limit} entries by memory)" else "")
        return inf
    }

    /** Find a voice for a .index: if the batch imported only one .pth, use it; otherwise look for a voice name contained in the file name (the longest) */
    fun pickVoice(ctx: Context, fileName: String, batch: List<String>): String? {
        if (batch.size == 1) return batch[0]
        val n = fileName.lowercase()
        return (batch + ModelStore.voices(ctx)).distinct().filter { it.length >= 2 && n.contains(it.lowercase()) }.maxByOrNull { it.length }
    }
}
