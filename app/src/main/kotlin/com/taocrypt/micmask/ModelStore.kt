package com.taocrypt.micmask

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream

/**
 * Model repository.
 *
 * Two-directory lookup (whichever has the file wins):
 *  1. External private directory Android/data/com.taocrypt.micmask/files/models/  -- usable by both adb push and file managers
 *  2. Internal private directory /data/data/com.taocrypt.micmask/files/models/    -- always writable inside the sandbox (run-as copy)
 *
 * A pitfall on Android 11+:
 *  - adb push to the external directory leaves the file owner as shell, so the app sometimes still cannot read it;
 *  - and the `run-as` process's SELinux domain is runas_app, which cannot pass the /sdcard FUSE and so cannot write there.
 *  So when loading models onto a real device/emulator, "adb push to /data/local/tmp -> run-as cp into the internal directory" is the most reliable.
 *
 * Three-piece set:
 *  - atri_net_g_t1024_q8.onnx   45.4MB  synthesizer (INT8 static quantization)
 *  - hubert_dyn8.onnx          116.8MB  content features (INT8 dynamic quantization)
 *  - rmvpe_q8.onnx              94.0MB  pitch (INT8 static quantization)
 *  - index_mobile.bin           30.1MB  faiss IVF retrieval structure (optional)
 */
object ModelStore {

    const val NET_G = "atri_net_g_t1024_q8.onnx"
    const val HUBERT = "hubert_dyn8.onnx"
    const val RMVPE = "rmvpe_q8.onnx"
    /** The same model under the name another source gives it (assets/model-links.md): imported as the app's own file. Compared with the official RMVPE on speech of 14 people: same pitch */
    val ALIASES = mapOf("rmvpe-int8-qdq-bypass.onnx" to RMVPE)
    /** FCPE pitch model (optional, downloaded on demand, see FcpeStore); not put in [optional], so it is not shown in the file voice-changing model list */
    const val FCPE = "fcpe_q8.onnx"
    const val INDEX = "index_mobile.bin"
    /** Streaming synthesizer for live voice changing (48k, optional). Canonical name (see [SynthNames]), [voiceFile] turns it into the name on the phone */
    const val LIVE_NETG = "micmask_stream_qdq.onnx"
    /** Compatibility mode: a directly imported w-okada voice-changer exported ONNX (whole-segment dynamic length, fp32), stored as <voice>_stream_compat.onnx */
    const val COMPAT_CANON = "micmask_stream_compat.onnx"
    /** Streaming synthesizer candidates: benchmarked one by one when the app starts live, the fastest is used */
    val LIVE_NETG_ALL = listOf("micmask_stream_qdq.onnx", "micmask_stream_b50_qdq.onnx", "micmask_stream_fp32.onnx", "micmask_stream_d8.onnx", COMPAT_CANON)
    /** File names of the default voice on the phone (atri48_stream_*.onnx, unchanged) */
    val DEFAULT_VOICE_NETG get() = LIVE_NETG_ALL.map { voiceFile(DEFAULT_VOICE, it) }

    val required = listOf(NET_G, HUBERT, RMVPE)
    /** File name on disk (for the model status, import recognition and the manifest check): the default voice's synthesizer by its real file name */
    val optional get() = listOf(INDEX) + DEFAULT_VOICE_NETG

    /** Models live voice changing hands to the shell: features + the synthesizers present on this device (when a quantized one exists, d8 is not passed, it is slowest on ARM) */
    fun liveNames(ctx: Context): List<String> {
        val v = currentVoice(ctx) ?: return listOf(HUBERT, RMVPE)
        // MeanVC2 voiceprint voice (feat/meanvc2): send the MeanVC2 kit + the voiceprint file (always called mv2_voice.emb on the shell side), not the RVC synthesizer
        if (isMv2(ctx, v)) {
            // If the kit isn't there, locate finds nothing → not sent; when loading, shell reports "MeanVC2 model missing" in the status line
            return listOf(HUBERT, RMVPE) + MeanVc2Stream.SHELL.values + mv2Emb(v) + voiceprintNames(ctx) + focusNames(ctx) + fcpeNames(ctx) + BweSr.liveNames(ctx)
        }
        val netg = LIVE_NETG_ALL.map { voiceFile(v, it) }.filter { locate(ctx, it) != null }
            .let { l -> if (l.size > 1) l.filterNot { it.endsWith("_d8.onnx") } else l }
        return listOf(HUBERT, RMVPE) + netg + listOfNotNull(voiceFile(v, LIVE_INDEX).takeIf { locate(ctx, it) != null }) + voiceprintNames(ctx) + focusNames(ctx) + fcpeNames(ctx)
    }
    /** FCPE pitch model: once downloaded it is handed to the shell too (selected or not), so switching the pitch algorithm during voice changing needs no model re-upload */
    private fun fcpeNames(ctx: Context): List<String> = listOfNotNull(FCPE.takeIf { FcpeStore.ready(ctx) })
    /** Voiceprint gate model: once downloaded it is handed to the shell too (switch on or off), so toggling the voiceprint gate during voice changing takes effect immediately without re-uploading the model */
    private fun voiceprintNames(ctx: Context): List<String> = listOfNotNull(SpeakerEmbedder.MODEL.takeIf { Voiceprint.modelReady(ctx) })
    /** Voiceprint focus (Alkove) models: once all three are downloaded they are handed to the shell together (any mode), so switching to focus during voice changing takes effect immediately */
    private fun focusNames(ctx: Context): List<String> = if (AlkoveStore.modelsReady(ctx)) AlkoveStore.FILES else emptyList()

    // ---------------------------------------------------------------- multiple voices
    /** Live voice files: <voice>_stream[_b50]_<qdq|fp32|d8>.onnx; DEFAULT_VOICE is the ID of the default voice (prefix of its files on the phone), unrelated to the canonical prefix [SynthNames.CANON] */
    val VOICE_RE = Regex("^(.+?)_stream(_b50)?_(qdq|fp32|d8|compat)\\.onnx$")
    /** Retrieval index of a voice (converted from the RVC .index to ATRIIDX1): <voice>_stream_index.bin */
    val INDEX_RE = Regex("^(.+?)_stream_index\\.bin$")
    /** MeanVC2 voiceprint voice: <voice>_mv2.emb (256 floats as text, made when a voice is extracted) */
    val MV2_RE = Regex("^(.+?)_mv2\\.emb$")
    fun mv2Emb(v: String) = "${v}_mv2.emb"
    fun isMv2(ctx: Context, v: String) = locate(ctx, mv2Emb(v)) != null
    /**
     * File lookup for [LiveRvc] inside the app process (recording conversion, link with a computer): the standard name is replaced by this voice's file;
     * the shell name mv2_voice.emb by this voice's <voice>_mv2.emb (an RVC voice has no such file, so null, and the engine uses RVC).
     */
    fun engineLocate(ctx: Context, voice: String, canon: String): File? = when {
        canon == MeanVc2Stream.SHELL_EMB -> locate(ctx, mv2Emb(voice))
        SynthNames.isCanon(canon) -> locate(ctx, voiceFile(voice, canon))
        else -> locate(ctx, canon)
    }
    /** Standard name of the retrieval index */
    const val LIVE_INDEX = "micmask_stream_index.bin"
    /** Id of the default voice (also the prefix atri48_stream_* of its files on the phone; used by the alias_ / bench_ keys and the repository manifest), not the prefix of the standard name */
    const val DEFAULT_VOICE = "atri48"
    /** Replace the canonical name (micmask_stream_xxx) with a given voice's file name */
    fun voiceFile(voice: String, canonical: String) = SynthNames.voiceFile(voice, canonical)
    /** Always use the canonical name when sending to the shell, so the shell side need not care about voices */
    fun canonicalName(file: String): String =
        if (MV2_RE.matches(file)) MeanVc2Stream.SHELL_EMB
        else (VOICE_RE.matchEntire(file) ?: INDEX_RE.matchEntire(file))?.let { SynthNames.canonOf(file, it.groupValues[1]) } ?: file
    fun voiceLabel(v: String) = if (v == DEFAULT_VOICE) tr("默认音色") else v
    /** This voice has only a compatibility-mode model (w-okada export, not converted to the streaming version) */
    fun isCompatOnly(ctx: Context, v: String): Boolean {
        val fs = voiceFiles(ctx, v).map { it.name }.filter { it.endsWith(".onnx") }
        return fs.isNotEmpty() && fs.all { it.endsWith("_stream_compat.onnx") }
    }

    /**
     * Checks whether an ONNX is an RVC model exported by w-okada voice-changer (inputs feats/p_len/pitch/pitchf/sid).
     * Returns null if it can be imported as compatibility mode, otherwise the reason it cannot be imported.
     */
    fun checkCompatOnnx(f: File): String? = runCatching {
        val env = ai.onnxruntime.OrtEnvironment.getEnvironment()
        env.createSession(f.absolutePath, ai.onnxruntime.OrtSession.SessionOptions()).use { s ->
            val ins = s.inputInfo
            if ("feats" !in ins || "p_len" !in ins) return tr("不是 RVC 模型（缺 feats/p_len 输入）")
            if ("pitch" !in ins || "pitchf" !in ins) return tr("只支持带音高（f0）的模型")
            val ft = (ins["feats"]!!.info as? ai.onnxruntime.TensorInfo)
            if (ft?.type != ai.onnxruntime.OnnxJavaType.FLOAT) return tr("只支持 fp32 模型（导出时关掉半精度）")
            val m = s.metadata.customMetadata["metadata"]?.let { org.json.JSONObject(it) }
            val emb = m?.optInt("embChannels", 0)?.takeIf { it > 0 } ?: ft.shape.getOrNull(2)?.toInt() ?: 0
            val layer = m?.optInt("embOutputLayer", if (emb == 256) 9 else 12) ?: if (emb == 256) 9 else 12
            val proj = m?.optBoolean("useFinalProj", emb == 256) ?: (emb == 256)
            val ok = (emb == 768 && layer == 12 && !proj) || (emb == 256 && layer == 9 && proj)
            if (!ok) return tr("不支持的特征：{0} 维 第 {1} 层（只支持 hubert_base v1/v2）", emb, layer)
            null
        }
    }.getOrElse { tr("读取模型失败：{0}", it.message) }
    /** Display name the user gave a voice (edited); the default if none */
    fun voiceLabel(ctx: Context, v: String): String =
        ctx.getSharedPreferences("live", 0).getString("alias_$v", null)?.takeIf { it.isNotBlank() } ?: voiceLabel(v)
    fun setVoiceAlias(ctx: Context, v: String, alias: String) {
        ctx.getSharedPreferences("live", 0).edit().putString("alias_$v", alias.trim()).apply()
    }
    /** All files of a voice (both directories) */
    fun voiceFiles(ctx: Context, v: String): List<File> = candidateDirs(ctx).flatMap { d ->
        d.listFiles()?.filter { it.isFile && (VOICE_RE.matchEntire(it.name) ?: INDEX_RE.matchEntire(it.name) ?: MV2_RE.matchEntire(it.name))?.groupValues?.get(1) == v } ?: emptyList()
    }.let { fs -> staleExternal(ctx).let { st -> if (st.isEmpty()) fs else fs.filterNot { it.parentFile == externalDir(ctx) && it.name in st } } }
    fun hasIndex(ctx: Context, v: String) = locate(ctx, voiceFile(v, LIVE_INDEX)) != null
    fun voiceSize(ctx: Context, v: String): Long = voiceFiles(ctx, v).sumOf { it.length() }
    /** Delete a voice: files + benchmark cache + alias */
    fun deleteVoice(ctx: Context, v: String): Int {
        val fs = voiceFiles(ctx, v)
        fs.forEach { OrtLoad.dropCache(it); NeonVocoder.dropCache(it); it.delete() }
        ctx.getSharedPreferences("live", 0).edit().remove("bench_$v").remove("alias_$v").apply()
        return fs.size
    }
    /** Only the models used by file voice changing (synthesizer + retrieval index); hubert/rmvpe are also needed by live, so they are not deleted here */
    val FILE_ONLY = listOf(NET_G, INDEX)
    fun fileOnlyBytes(ctx: Context): Long = FILE_ONLY.sumOf { n -> candidateDirs(ctx).sumOf { File(it, n).takeIf { f -> f.isFile }?.length() ?: 0L } }
    /** Delete the file voice-changing models, returns the number of bytes freed */
    fun deleteFileModels(ctx: Context): Long {
        var b = 0L
        for (d in candidateDirs(ctx)) for (n in FILE_ONLY) {
            val f = File(d, n)
            if (f.isFile) { b += f.length(); OrtLoad.dropCache(f); NeonVocoder.dropCache(f); f.delete() }
        }
        return b
    }
    fun voices(ctx: Context): List<String> = candidateDirs(ctx)
        .flatMap { d -> d.listFiles()?.filter { it.isFile && it.length() > 1024 }?.mapNotNull { (VOICE_RE.matchEntire(it.name) ?: MV2_RE.matchEntire(it.name))?.groupValues?.get(1) } ?: emptyList() }
        .distinct().sortedBy { if (it == DEFAULT_VOICE) "" else it }
    fun currentVoice(ctx: Context): String? {
        val all = voices(ctx)
        val want = ctx.getSharedPreferences("live", 0).getString("voice", DEFAULT_VOICE)
        return if (want in all) want else all.firstOrNull()
    }

    /** External private directory: Android/data/com.taocrypt.micmask/files/models */
    fun externalDir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: File(ctx.filesDir, "ext"), "models")

    /** Internal private directory: /data/data/com.taocrypt.micmask/files/models */
    fun internalDir(ctx: Context): File = File(ctx.filesDir, "models")

    /** Search order: external first (easy to replace at any time), then internal; except same-name stale copies that cannot be deleted externally (see [staleExternal], locate prefers internal for those) */
    fun candidateDirs(ctx: Context): List<File> {
        val internal = internalDir(ctx)
        val external = externalDir(ctx)
        if (File(internal, ".pth-ready").isDirectory) {
            try { PthInstall.recover(internal, external) }
            catch (e: Exception) { L.w("pending voice install: ${e.message}") }
        }
        return listOf(external, internal)
    }

    /** Locate by file name in the candidate directories, null if not found */
    fun locate(ctx: Context, name: String): File? {
        // The MeanVC2 kit is in MeanVc2Store's own folder; shell gets it as mv2_<file name>
        MeanVc2Stream.SHELL.entries.firstOrNull { it.value == name }?.let { (g, _) ->
            return File(MeanVc2Store.dir(ctx), MeanVc2Stream.FILES.getValue(g)).takeIf { it.isFile && it.length() > 1024 }
        }
        // High-frequency models (mv2_sr_*): mapped to sr/ in MeanVc2Store according to the current settings
        if (name.startsWith(BweSr.SHELL_PREFIX)) return BweSr.locateShell(ctx, name)
        val dirs = candidateDirs(ctx)
        val marker = File(internalDir(ctx), ".pth-ready/voice")
        if (marker.isFile && PthInstall.suffixes.any(name::endsWith)) {
            val pending = runCatching { marker.readText() }.getOrNull()
            if (pending == null || PthInstall.suffixes.any { name == pending + it }) return null
        }
        // When the stale external copy of the same name cannot be deleted (external directory not writable), this name prefers the new file in the internal directory
        val order = if (name in staleExternal(ctx)) dirs.reversed() else dirs
        return order.map { File(it, name) }.firstOrNull { it.exists() && it.length() > 1024 }
    }

    /** Names whose external copy cannot be deleted and which already have a new file internally (see [PthInstall.dropExternal]); if the internal one is gone it does not count and external is still used */
    fun staleExternal(ctx: Context): Set<String> {
        val internal = internalDir(ctx)
        return PthInstall.staleExternal(internal, externalDir(ctx)).filterTo(HashSet()) { File(internal, it).let { f -> f.isFile && f.length() > 1024 } }
    }

    /** After the new file is written into the internal directory, delete the stale external copy of the same name; if it cannot be deleted, only log it and prefer internal when searching */
    fun dropExternal(ctx: Context, name: String, what: String) =
        PthInstall.dropExternal(internalDir(ctx), externalDir(ctx), name, what)

    /** Primary directory for display: prefer the one that really holds something */
    fun primaryDir(ctx: Context): File =
        candidateDirs(ctx).firstOrNull { d -> d.listFiles()?.any { it.isFile } == true }
            ?: externalDir(ctx)

    fun modelDir(ctx: Context): File = primaryDir(ctx).let { d ->
        if (d == externalDir(ctx)) Dirs.extOrInternal(d, internalDir(ctx), "model folder") else d.also { it.mkdirs() }
    }

    /** Give both directories, to ease troubleshooting */
    fun modelDirHint(ctx: Context): String = candidateDirs(ctx).joinToString("\n") { it.absolutePath }

    class Status(
        val items: List<Item>,
    ) {
        val ready: Boolean get() = required.all { name -> items.first { it.name == name }.present }
    }

    class Item(val name: String, val present: Boolean, val sizeBytes: Long, val required: Boolean)

    fun status(ctx: Context): Status {
        val items = (required.map { it to true } + optional.map { it to false }).map { (n, req) ->
            val f = locate(ctx, n)
            Item(n, f != null, f?.length() ?: 0L, req)
        }
        return Status(items)
    }

    // ---------------------------------------------------------------- full-package auto import

    /**
     * Release the models bundled in the APK into the working directory -- the key step of "ready to use right after install".
     *
     * Only has work to do for the **full package** (`model_assets/models/` has content);
     * the lite package has no models/ directory in assets, so this returns 0 immediately and does not affect the original adb push flow.
     *
     * Files that already exist with the same size are skipped -- so repeated calls are idempotent,
     * and models the user replaced themselves are not overwritten.
     *
     * @param onProgress callback with copied file count / total file count (called on the UI before switching to a background thread)
     * @return number of files actually copied
     */
    fun ensureExtractedFromAssets(
        ctx: Context,
        onProgress: ((done: Int, total: Int, name: String) -> Unit)? = null,
    ): Int {
        val names = try {
            ctx.assets.list("models")?.filter { !it.isNullOrBlank() }?.sorted() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        if (names.isEmpty()) return 0

        val dir = Dirs.extOrInternal(externalDir(ctx), internalDir(ctx), "importing the built-in models")   // If the external one cannot be created, use internal (lookup honors both places)
        var done = 0
        var copied = 0

        for (n in names) {
            val dst = File(dir, n)
            val assetSize = assetSizeOf(ctx, "models/$n")
            done++
            // Same size = already imported (also covers "the user replaced it with a different model of the same content")
            val upToDate = dst.exists() && dst.length() > 1024 &&
                (assetSize <= 0 || dst.length() == assetSize)
            if (upToDate) {
                onProgress?.invoke(done, names.size, n)
                continue
            }
            try {
                ctx.assets.open("models/$n").use { ins ->
                    FileOutputStream(dst).use { outs -> ins.copyTo(outs, 1 shl 20) }
                }
                copied++
                L.i("import model $n ($(%.1f MB))".format(dst.length() / 1048576.0))
            } catch (t: Throwable) {
                L.w("import model $n failed: ${t.message}")
                // A half-written file must be deleted, otherwise next time it counts as "already exists" and stays permanently corrupt
                runCatching { if (dst.exists()) dst.delete() }
            }
            onProgress?.invoke(done, names.size, n)
        }
        return copied
    }

    /**
     * Read the byte size of a file in assets.
     *
     * `.onnx` / `.bin` / `.data` are declared noCompress in build.gradle.kts,
     * so normally openFd() gets the real length; if one was compressed it degrades to -1,
     * and then the "size comparison" is skipped in favor of "skip if it exists".
     */
    private fun assetSizeOf(ctx: Context, path: String): Long = try {
        ctx.assets.openFd(path).use { it.length }
    } catch (e: Exception) {
        -1L
    }

    /** Whether the assets contain models (= this is the full package) */
    fun hasBundledModels(ctx: Context): Boolean = try {
        !ctx.assets.list("models").isNullOrEmpty()
    } catch (e: Exception) {
        false
    }

    fun externalRootHint(): String =
        Environment.getExternalStorageDirectory().absolutePath
}
