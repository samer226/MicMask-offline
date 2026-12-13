package com.taocrypt.micmask.speech

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/** Kinds of speech-mode model folders; [dir] = sub-folder under filesDir/speech (and under the shell's speech folder) */
enum class SpeechKind(val dir: String) { ASR("asr"), VITS("vits"), KOKORO("kokoro") }

/** One imported model folder. [lang] = voice language ("" = any / several), for a recognizer the forced language ("" = detect) */
data class SpeechModel(val kind: SpeechKind, val name: String, val lang: String) {
    /** Path relative to the speech folder, the same in the app and in the injection process */
    val rel get() = kind.dir + "/" + name
}

/** One recognised sentence (memory only, never logged) */
data class SpeechLine(val seq: Int, val lang: String, val text: String)

/** Speech mode settings (prefs sp_*): [asr] / [voice] = [SpeechModel.rel] ("" = first installed), [lang] = recogniser language ("" = detect) */
data class SpeechPrefs(val asr: String = "", val voice: String = "", val lang: String = "", val sid: Int = 0, val speed: Float = 1f, val pause: Float = 0.6f,
                       val fillers: Boolean = false, val replace: String = "")

/**
 * Speech mode models (sherpa-onnx formats), imported offline as whole folders the user unpacked on a PC:
 * Whisper (`*-encoder*.onnx`, `*-decoder*.onnx`, `*tokens.txt`), Piper/VITS voices (one `.onnx`, `tokens.txt`, `espeak-ng-data/`)
 * and Kokoro voices (`model*.onnx`, `voices.bin`, `tokens.txt`, `espeak-ng-data/`, optional `lexicon*.txt` / `dict/`).
 * Only the files the engine needs are copied (Whisper folders ship fp32 and int8 copies and test wavs).
 */
object SpeechModels {
    const val VAD = "vad/silero_vad.onnx"

    // ---------------------------------------------------------------- pure (unit-tested)
    /** What a folder holds and which of its files (relative, '/'-separated) to keep; null = not a supported model */
    fun plan(paths: List<String>): Pair<SpeechKind, List<String>>? {
        if (paths.any { !safeRel(it) }) return null
        val top = paths.filter { '/' !in it }
        val espeak = paths.filter { it.startsWith("espeak-ng-data/") }
        asrFiles(top)?.let { return SpeechKind.ASR to it }
        if ("voices.bin" in top && "tokens.txt" in top && espeak.isNotEmpty()) {
            val model = pickOnnx(top.filter { it.startsWith("model") && it.endsWith(".onnx") }) ?: return null
            return SpeechKind.KOKORO to listOf(model, "voices.bin", "tokens.txt") + espeak +
                paths.filter { it.startsWith("dict/") || (('/' !in it) && it.startsWith("lexicon") && it.endsWith(".txt")) }
        }
        val onnx = top.filter { it.endsWith(".onnx") }
        if ("tokens.txt" in top && espeak.isNotEmpty() && onnx.size == 1) return SpeechKind.VITS to listOf(onnx[0], "tokens.txt") + espeak
        return null
    }

    /** Whisper encoder, decoder, tokens (int8 preferred), or null */
    fun asrFiles(top: List<String>): List<String>? {
        val enc = pickOnnx(top.filter { it.contains("encoder") && it.endsWith(".onnx") }) ?: return null
        val dec = pickOnnx(top.filter { it.contains("decoder") && it.endsWith(".onnx") }) ?: return null
        val tok = top.firstOrNull { it.endsWith("tokens.txt") } ?: return null
        return listOf(enc, dec, tok)
    }

    private fun pickOnnx(l: List<String>) = l.firstOrNull { it.endsWith(".int8.onnx") } ?: l.minByOrNull { it.length }

    /** Voice language from the folder name: `vits-piper-de_DE-thorsten-medium` → "de", `vits-coqui-fr-css10` → "fr";
     *  English-only Whisper (`…tiny.en`) → "en"; anything else "" (Kokoro speaks several, multilingual Whisper detects) */
    fun langOf(kind: SpeechKind, folder: String): String = when (kind) {
        SpeechKind.ASR -> if (Regex("[.-]en(\\b|$)").containsMatchIn(folder)) "en" else ""
        SpeechKind.KOKORO -> ""
        SpeechKind.VITS -> Regex("(?:^|[-_])([a-z]{2,3})_[A-Z]{2}(?:[-_]|$)").find(folder)?.groupValues?.get(1)
            ?: Regex("^vits-coqui-([a-z]{2})-").find(folder)?.groupValues?.get(1) ?: ""
    }

    /** Whisper reports e.g. "<|de|>" or "de" */
    fun normLang(s: String?): String = s.orEmpty().lowercase().filter { it in 'a'..'z' }

    /** Index of the voice for a detected language: the first voice tagged with it, else [default] */
    fun pickVoice(langs: List<String>, lang: String, default: Int): Int =
        langs.indexOfFirst { it.isNotEmpty() && it == lang }.takeIf { it >= 0 } ?: default.coerceIn(0, maxOf(0, langs.size - 1))

    /** A relative path from an untrusted source: no absolute path, no "..", no empty or hidden-trick segments */
    fun safeRel(p: String): Boolean = p.isNotEmpty() && !p.startsWith("/") && '\\' !in p && ':' !in p &&
        p.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

    fun safeName(s: String): String = s.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "model" }

    /** The models a session uses (recogniser + every voice, so each language finds its voice) and the injection process's config JSON;
     *  null without a recogniser or a voice */
    fun config(models: List<SpeechModel>, p: SpeechPrefs): Pair<List<SpeechModel>, String>? {
        val asr = models.firstOrNull { it.kind == SpeechKind.ASR && it.rel == p.asr } ?: models.firstOrNull { it.kind == SpeechKind.ASR } ?: return null
        val voices = models.filter { it.kind != SpeechKind.ASR }.ifEmpty { return null }
        val json = org.json.JSONObject().put("asr", asr.rel).put("asrLang", asr.lang.ifEmpty { p.lang })   // an English-only Whisper stays English
            .put("voices", org.json.JSONArray(voices.map { org.json.JSONObject().put("rel", it.rel).put("kind", it.kind.dir).put("lang", it.lang) }))
            .put("def", voices.indexOfFirst { it.rel == p.voice }.coerceAtLeast(0)).put("sid", p.sid)
            .put("speed", p.speed.toDouble()).put("pause", p.pause.toDouble())
            .put("fillers", p.fillers).put("replace", p.replace)
        return (listOf(asr) + voices) to json.toString()
    }

    // ---------------------------------------------------------------- app storage
    fun root(ctx: Context) = File(ctx.filesDir, "speech")

    fun list(ctx: Context): List<SpeechModel> = SpeechKind.values().flatMap { k ->
        File(root(ctx), k.dir).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }
            ?.map { SpeechModel(k, it.name, langOf(k, it.name)) }.orEmpty()
    }

    fun delete(ctx: Context, m: SpeechModel) { File(root(ctx), m.rel).deleteRecursively() }

    /** Bundled Silero VAD, copied out of the APK once */
    fun vadFile(ctx: Context): File = File(root(ctx), VAD).also { f ->
        if (!f.isFile) { f.parentFile?.mkdirs(); ctx.assets.open("speech/silero_vad.onnx").use { i -> f.outputStream().use { i.copyTo(it) } } }
    }

    /** Every file of the given models plus the VAD, as (path relative to the speech folder, file) for the injection process */
    fun filesFor(ctx: Context, models: List<SpeechModel>): List<Pair<String, File>> {
        val r = root(ctx)
        return (models.flatMap { m -> File(r, m.rel).walkTopDown().filter { it.isFile }.toList() } + vadFile(ctx))
            .map { it.relativeTo(r).invariantSeparatorsPath to it }
    }

    /** Import a folder picked with OpenDocumentTree; replaces a model of the same name. Throws with a user-facing message */
    fun import(ctx: Context, tree: Uri): SpeechModel {
        val cr = ctx.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val name = cr.query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "model"
        val found = LinkedHashMap<String, String>()   // relative path → document id
        fun walk(docId: String, prefix: String) {
            cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId),
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0); val n = c.getString(1) ?: continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) { if (n != "test_wavs") walk(id, "$prefix$n/") }
                    else found["$prefix$n"] = id
                    check(found.size <= 5000) { com.taocrypt.micmask.tr("文件夹里的文件太多，不像是模型文件夹") }
                }
            }
        }
        walk(rootId, "")
        val (kind, keep) = plan(found.keys.toList()) ?: error(com.taocrypt.micmask.tr("没认出模型：需要 Whisper（encoder、decoder、tokens）、Piper 或 Kokoro 语音（.onnx、tokens.txt、espeak-ng-data）的文件夹"))
        val dst = File(File(root(ctx), kind.dir), safeName(name))
        val tmp = File(root(ctx), ".import-" + System.nanoTime())
        try {
            for (rel in keep) {
                val f = File(tmp, rel).apply { parentFile?.mkdirs() }
                cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, found.getValue(rel)))?.use { i -> f.outputStream().use { i.copyTo(it, 1 shl 20) } }
                    ?: error(com.taocrypt.micmask.tr("读不了文件：{0}", rel))
            }
            dst.deleteRecursively(); dst.parentFile?.mkdirs()
            check(tmp.renameTo(dst)) { "rename ${dst.name}" }
        } finally { tmp.deleteRecursively() }
        return SpeechModel(kind, dst.name, langOf(kind, dst.name))
    }
}
