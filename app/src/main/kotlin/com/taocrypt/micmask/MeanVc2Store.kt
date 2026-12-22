package com.taocrypt.micmask

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Where the MeanVC2 models live and how they get there. This build never goes online: every file is imported by hand, and size + sha256 are checked ([Mv2Import]).
 * Kept in filesDir/meanvc2/, in three groups:
 *  - the real-time set (fbank, asr, dit, vocos, gtm; about 74 MB), recorded in .ok.json;
 *  - the speaker encoder that takes a voiceprint (speaker/speaker.int8.onnx, 387 MB, CC BY-SA 3.0), recorded in .ok_speaker.json;
 *  - the high-frequency models (sr/, see [BweSr]), each recorded in .ok_<set>.json.
 */
object MeanVc2Store {
    fun dir(ctx: Context) = File(ctx.filesDir, "meanvc2")

    private fun meta(ctx: Context) = File(dir(ctx), ".ok.json")
    private fun speakerMeta(ctx: Context) = File(dir(ctx), ".ok_speaker.json")

    /** All 5 files are there and have the size noted when they last passed the check */
    fun ready(ctx: Context): Boolean {
        val m = runCatching { JSONObject(meta(ctx).readText()) }.getOrNull() ?: return false
        return MeanVc2Stream.FILES.values.all { f -> File(dir(ctx), f).let { it.isFile && it.length() == m.optLong(f, -1) } }
    }

    /** Size of the real-time kit (bytes), without the speaker encoder */
    fun sizeBytes(ctx: Context): Long = MeanVc2Stream.FILES.values.sumOf { File(dir(ctx), it).takeIf { f -> f.isFile }?.length() ?: 0L }

    /** Size of the real-time kit (MB), without the speaker encoder */
    fun sizeMb(ctx: Context): Long = sizeBytes(ctx) shr 20

    /** Delete the real-time kit (the speaker encoder is deleted by [deleteSpeaker]) */
    fun delete(ctx: Context) {
        MeanVc2Stream.FILES.values.forEach { File(dir(ctx), it).let { f -> OrtLoad.dropCache(f); f.delete() } }
        meta(ctx).delete()
    }

    // ---------------------------------------------------------------- speaker encoder (extracting voiceprints)
    /** The encoder file (the .onnx of sets.speaker_int8 when it last passed the check); null if it isn't there */
    fun speakerFile(ctx: Context): File? {
        val m = runCatching { JSONObject(speakerMeta(ctx).readText()) }.getOrNull() ?: return null
        val keys = m.keys().asSequence().toList()
        if (keys.isEmpty()) return null
        if (!keys.all { k -> File(dir(ctx), k).let { it.isFile && it.length() == m.optLong(k, -1) } }) return null
        return keys.firstOrNull { it.endsWith(".onnx") }?.let { File(dir(ctx), it) }
    }

    fun speakerReady(ctx: Context) = speakerFile(ctx) != null

    /** Size of the encoder (including incomplete files) in MB */
    fun speakerSizeMb(ctx: Context): Long =
        File(dir(ctx), "speaker").walkTopDown().filter { it.isFile }.sumOf { it.length() } shr 20

    fun deleteSpeaker(ctx: Context) {
        speakerMeta(ctx).delete()
        File(dir(ctx), "speaker").deleteRecursively()
    }

    // ---------------------------------------------------------------- high-frequency restoration (BweSr): sr_lavasr_fp16 / sr_lavasr_int8 / sr_novasr
    private fun srMeta(ctx: Context, set: String) = File(dir(ctx), ".ok_$set.json")

    /** The file of the set [set] (path and size match what was noted when it last passed the check); null if it isn't there */
    fun srFile(ctx: Context, set: String): File? {
        val m = runCatching { JSONObject(srMeta(ctx, set).readText()) }.getOrNull() ?: return null
        val keys = m.keys().asSequence().toList()
        if (keys.isEmpty() || !keys.all { k -> File(dir(ctx), k).let { it.isFile && it.length() == m.optLong(k, -1) } }) return null
        return keys.firstOrNull { it.endsWith(".onnx") }?.let { File(dir(ctx), it) }
    }

    fun srReady(ctx: Context, set: String) = srFile(ctx, set) != null

    /** Size of the high-frequency models on this phone (bytes) */
    fun srBytes(ctx: Context): Long = File(dir(ctx), "sr").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun deleteSr(ctx: Context) {
        listOf(BweSr.SET_FP16, BweSr.SET_INT8, BweSr.SET_NOVA).forEach { srMeta(ctx, it).delete() }
        File(dir(ctx), "sr").let { d -> d.listFiles()?.forEach { f -> if (f.isFile) OrtLoad.dropCache(f) }; d.deleteRecursively() }
        L.i("High-frequency restoration: models deleted")
    }

    // ---------------------------------------------------------------- manual import (without a repository)
    /** Result of importing one file: [err] = null means it passed, otherwise the reason to show the user */
    class Imported(val spec: Mv2Import.Spec, val err: String?)

    /**
     * Import one MeanVC2 file: stream it to <target>.part while computing the sha256, check size + sha256 against the built-in table ([Mv2Import]),
     * and only then rename it to its place in dir; otherwise delete the .part and say what is wrong. The .ok*.json files are not written here (see [finishImport]).
     */
    fun importOne(ctx: Context, spec: Mv2Import.Spec, input: java.io.InputStream, tick: (Long) -> Unit = {}): Imported {
        val dst = File(dir(ctx), spec.path); dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, dst.name + ".part"); tmp.delete()
        val (n, sha) = tmp.outputStream().buffered(1 shl 20).use { o -> Mv2Import.copyHash(input, o, tick) }
        val bad = Mv2Import.mismatch(spec, n, sha)
        if (bad != null) {
            tmp.delete()
            L.w("MeanVC2 import: ${spec.name} failed the check ($bad: ${n} bytes sha256 ${sha.take(12)}…, expected ${spec.size} bytes ${spec.sha256.take(12)}…)")
            return Imported(spec, if (bad == "size") tr("{0} 大小不对（{1} 字节，应为 {2} 字节），可能没下完整或不是官方文件", spec.name, n, spec.size)
                else tr("{0} 内容校验不符（sha256 不同），不是官方文件或已损坏", spec.name))
        }
        (if (spec.speaker) speakerMeta(ctx) else if (spec.sr != null) srMeta(ctx, spec.sr) else meta(ctx)).delete()
        OrtLoad.dropCache(dst)
        dst.delete()
        if (!tmp.renameTo(dst)) { tmp.delete(); return Imported(spec, tr("改名失败：{0}", dst.name)) }
        L.i("MeanVC2 import: ${spec.name} passed the check (${n shr 20} MB) → ${spec.path}")
        return Imported(spec, null)
    }

    /**
     * Tidy up after an import: [verified] = names of the files that passed this time. When all 5 files of the real-time kit are there with the right size, write .ok.json (the ones not imported this time are first checked against the sha256 of the built-in table);
     * when the encoder passed, write .ok_speaker.json. Returns the names still missing from the real-time kit (empty = complete).
     */
    fun finishImport(ctx: Context, verified: Set<String>): List<String> {
        val d = dir(ctx)
        if (Mv2Import.SPEAKER.name in verified) speakerMeta(ctx).writeText(JSONObject().put(Mv2Import.SPEAKER.path, Mv2Import.SPEAKER.size).toString())
        for (sp in Mv2Import.SR) if (sp.name in verified) srMeta(ctx, sp.sr!!).writeText(JSONObject().put(sp.path, sp.size).toString())
        if (Mv2Import.STREAM.none { it.name in verified } && ready(ctx)) return emptyList()
        val oldMeta = runCatching { JSONObject(meta(ctx).readText()) }.getOrNull()
        val ok = HashSet(verified)
        for (sp in Mv2Import.STREAM) {
            if (sp.name in ok) continue
            val f = File(d, sp.path)
            if (!f.isFile || f.length() != sp.size) continue
            if (oldMeta?.optLong(sp.path, -1) == sp.size || sha256(f).equals(sp.sha256, true)) ok += sp.name
        }
        val miss = Mv2Import.missingStream(ok)
        if (miss.isEmpty()) {
            val m = JSONObject(); Mv2Import.STREAM.forEach { m.put(it.path, it.size) }
            meta(ctx).writeText(m.toString())
            L.i("MeanVC2 import: real-time kit ready")
        }
        return miss
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
