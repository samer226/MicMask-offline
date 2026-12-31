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

/** One recognised sentence (memory only, never logged); with translation [out] = what is spoken instead, [why] = the reason why nothing (more) is spoken, see [Interpreter.say] */
data class SpeechLine(val seq: Int, val lang: String, val text: String, val out: String = "", val why: String = "")

/**
 * Offline recognisers sherpa-onnx runs. Whisper is the heaviest: it always encodes a 30 s window and writes the text word by word.
 * Moonshine (English) scales with the sentence length, SenseVoice and Paraformer write the whole sentence in one step, Zipformer
 * (transducer) is small: all much faster on a phone, so the synthetic voice starts sooner.
 */
enum class AsrType { WHISPER, MOONSHINE, MOONSHINE2, SENSEVOICE, PARAFORMER, TRANSDUCER, NEMO_CTC }

/** A recogniser folder: [files] in the order its config takes them, tokens last */
data class AsrFiles(val type: AsrType, val files: List<String>)

/** Speech mode settings (prefs sp_*): [asr] / [voice] = [SpeechModel.rel] ("" = first installed), [lang] = recogniser language ("" = detect), [into] = translate into this language ("" = off) */
data class SpeechPrefs(val asr: String = "", val voice: String = "", val lang: String = "", val sid: Int = 0, val speed: Float = 1f, val pause: Float = 0.6f,
                       val fillers: Boolean = false, val replace: String = "", val fresh: Boolean = false, val numbers: Boolean = false, val into: String = "")

/**
 * Speech mode models (sherpa-onnx formats), imported offline as whole folders the user unpacked on a PC:
 * Whisper (`*-encoder*.onnx`, `*-decoder*.onnx`, `*tokens.txt`), Piper/VITS voices (one `.onnx`, `tokens.txt`, `espeak-ng-data/`)
 * and Kokoro voices (`model*.onnx`, `voices.bin`, `tokens.txt`, `espeak-ng-data/`, optional `lexicon*.txt` / `dict/`).
 * Only the files the engine needs are copied (Whisper folders ship fp32 and int8 copies and test wavs).
 */
object SpeechModels {
    const val VAD = "vad/silero_vad.onnx"
    const val MARKS = "marks/arabic_marks.onnx"

    // ---------------------------------------------------------------- pure (unit-tested)
    /** What a folder holds and which of its files (relative, '/'-separated) to keep; null = not a supported model.
     *  [folder] = the folder's name (SenseVoice and Paraformer folders hold just model + tokens and are told apart by it) */
    fun plan(paths: List<String>, folder: String = ""): Pair<SpeechKind, List<String>>? {
        if (paths.any { !safeRel(it) }) return null
        val top = paths.filter { '/' !in it }
        val espeak = paths.filter { it.startsWith("espeak-ng-data/") }
        asrFiles(top, folder)?.let { return SpeechKind.ASR to it.files }
        if ("voices.bin" in top && "tokens.txt" in top && espeak.isNotEmpty()) {
            val model = pickOnnx(top.filter { it.startsWith("model") && it.endsWith(".onnx") }) ?: return null
            return SpeechKind.KOKORO to listOf(model, "voices.bin", "tokens.txt") + espeak +
                paths.filter { it.startsWith("dict/") || (('/' !in it) && it.startsWith("lexicon") && it.endsWith(".txt")) }
        }
        val onnx = top.filter { it.endsWith(".onnx") }
        if ("tokens.txt" in top && espeak.isNotEmpty() && onnx.size == 1) return SpeechKind.VITS to listOf(onnx[0], "tokens.txt") + espeak
        return null
    }

    /** The recogniser in a folder's top-level files (int8 preferred), by sherpa-onnx's release layouts, or null */
    fun asrFiles(top: List<String>, folder: String = ""): AsrFiles? {
        val tok = top.firstOrNull { it.endsWith("tokens.txt") } ?: return null
        fun one(f: (String) -> Boolean) = pickOnnx(top.filter { it.endsWith(".onnx") && f(it) })
        // Moonshine: preprocess, encode, uncached_decode, cached_decode
        one { it.startsWith("preprocess") }?.let { pre ->
            val e = one { it.startsWith("encode") } ?: return null
            val u = one { it.startsWith("uncached_decode") } ?: return null
            val c = one { it.startsWith("cached_decode") } ?: return null
            return AsrFiles(AsrType.MOONSHINE, listOf(pre, e, u, c, tok))
        }
        // Moonshine since 2026: two .ort files, one language per folder
        if ("encoder_model.ort" in top && "decoder_model_merged.ort" in top) return AsrFiles(AsrType.MOONSHINE2, listOf("encoder_model.ort", "decoder_model_merged.ort", tok))
        val enc = one { "encoder" in it }; val dec = one { "decoder" in it }
        // Zipformer / transducer: also an encoder and a decoder, so it is checked before Whisper
        one { "joiner" in it }?.let { j -> return if (enc != null && dec != null) AsrFiles(AsrType.TRANSDUCER, listOf(enc, dec, j, tok)) else null }
        if (enc != null && dec != null) return AsrFiles(AsrType.WHISPER, listOf(enc, dec, tok))
        val model = one { it.startsWith("model") } ?: return null
        val f = folder.lowercase().filter { it.isLetter() }
        return when {
            "sensevoice" in f -> AsrFiles(AsrType.SENSEVOICE, listOf(model, tok))
            "paraformer" in f -> AsrFiles(AsrType.PARAFORMER, listOf(model, tok))
            "nemo" in f && "ctc" in f -> AsrFiles(AsrType.NEMO_CTC, listOf(model, tok))
            else -> null
        }
    }

    private fun pickOnnx(l: List<String>) = l.firstOrNull { it.endsWith(".int8.onnx") } ?: l.minByOrNull { it.length }

    /** Voice language from the folder name: `vits-piper-de_DE-thorsten-medium` → "de", `vits-coqui-fr-css10` → "fr";
     *  English-only Whisper (`…tiny.en`) → "en"; anything else "" (Kokoro speaks several, multilingual Whisper detects) */
    fun langOf(kind: SpeechKind, folder: String): String = when (kind) {
        SpeechKind.ASR -> if ("moonshine" in folder.lowercase()) Regex("-(ar|es|ja|ko|uk|vi|zh)(-|$)").find(folder.lowercase())?.groupValues?.get(1) ?: "en"
            else if ("nemo" !in folder.lowercase() && Regex("[.-]en(\\b|$)").containsMatchIn(folder)) "en" else ""
        SpeechKind.KOKORO -> ""
        SpeechKind.VITS -> Regex("(?:^|[-_])([a-z]{2,3})_[A-Z]{2}(?:[-_]|$)").find(folder)?.groupValues?.get(1)
            ?: Regex("^vits-coqui-([a-z]{2})-").find(folder)?.groupValues?.get(1) ?: ""
    }

    /** English accent from a Piper folder name (a key for tr); "" = not known. Kokoro speakers have numbers only, no names */
    fun accentOf(folder: String): String = when {
        "en_US" in folder -> "美式口音"
        "en_GB" !in folder -> ""
        "-alba-" in folder -> "苏格兰口音"
        "northern_english" in folder -> "北英格兰口音"
        "jenny" in folder -> "爱尔兰口音"
        else -> "英式口音"
    }

    /** Whisper reports e.g. "<|de|>" or "de" */
    fun normLang(s: String?): String = s.orEmpty().lowercase().filter { it in 'a'..'z' }

    /** Index of the voice for a detected language: [default] if it has it, else the first voice tagged with it, else [default] */
    fun pickVoice(langs: List<String>, lang: String, default: Int): Int =
        if (lang.isNotEmpty() && langs.getOrNull(default) == lang) default   // or the chosen one of two English accents is never used
        else langs.indexOfFirst { it.isNotEmpty() && it == lang }.takeIf { it >= 0 } ?: default.coerceIn(0, maxOf(0, langs.size - 1))

    /** The recogniser for something said in [lang] ("" = not known): one that knows only this language is the fastest and best, else the chosen one, else one for several. NeMo's don't know Arabic */
    fun asrFor(models: List<SpeechModel>, lang: String, chosen: String): SpeechModel? {
        val all = models.filter { it.kind == SpeechKind.ASR }; fun knows(m: SpeechModel) = m.lang == lang || m.lang.isEmpty() && !("nemo" in m.name.lowercase() && lang == "ar")
        return if (lang.isEmpty()) all.firstOrNull { it.rel == chosen } ?: all.firstOrNull { it.lang.isEmpty() && "nemo" !in it.name.lowercase() } ?: all.firstOrNull { it.lang.isEmpty() } ?: all.firstOrNull()
            else all.firstOrNull { it.lang == lang } ?: all.firstOrNull { it.rel == chosen && knows(it) } ?: all.firstOrNull { "nemo" in it.name.lowercase() && knows(it) } ?: all.firstOrNull(::knows)
    }

    /** Whether the voice that [pickVoice] takes for [lang] speaks it; [voices] = kind to language. A folder of unknown language counts as able to, except that Kokoro reads everything as English here */
    fun speaks(voices: List<Pair<String, String>>, lang: String, default: Int): Boolean =
        voices.getOrNull(pickVoice(voices.map { it.second }, lang, default))?.let { (kind, l) -> l == lang || l.isEmpty() && (kind != SpeechKind.KOKORO.dir || lang == "en") } ?: false

    /** [chosen], or for Arabic writing a voice that can read it; null = there is none (a voice of unknown language counts as able to) */
    fun voiceFor(text: String, chosen: SpeechModel, voices: List<SpeechModel>): SpeechModel? =
        if (text.none { it in '\u0620'..'\u064A' } || chosen.lang.isEmpty() || chosen.lang in ARABIC_SCRIPT) chosen else voices.firstOrNull { it.lang == "ar" }
    private val ARABIC_SCRIPT = setOf("ar", "fa", "ur", "ps", "ckb", "ug")

    /** A relative path from an untrusted source: no absolute path, no "..", no empty or hidden-trick segments */
    fun safeRel(p: String): Boolean = p.isNotEmpty() && !p.startsWith("/") && '\\' !in p && ':' !in p &&
        p.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

    fun safeName(s: String): String = s.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "model" }

    /** The models a session uses (recogniser + every voice, so each language finds its voice) and the injection process's config JSON;
     *  null without a recogniser or a voice. [leaveOut] = words not to be spoken */
    fun config(models: List<SpeechModel>, p: SpeechPrefs, leaveOut: List<String> = emptyList()): Pair<List<SpeechModel>, String>? {
        val asr = asrOf(models, p) ?: return null
        val voices = models.filter { it.kind != SpeechKind.ASR }.ifEmpty { return null }
        val json = org.json.JSONObject().put("asr", asr.rel).put("asrLang", asr.lang.ifEmpty { p.lang })   // an English-only Whisper stays English
            .put("voices", org.json.JSONArray(voices.map { org.json.JSONObject().put("rel", it.rel).put("kind", it.kind.dir).put("lang", it.lang) }))
            .put("def", voices.indexOfFirst { it.rel == p.voice }.coerceAtLeast(0)).put("sid", p.sid)
            .put("speed", p.speed.toDouble()).put("pause", p.pause.toDouble())
            .put("fillers", p.fillers).put("fresh", p.fresh).put("numbers", p.numbers).put("into", p.into).put("replace", p.replace + leaveOut.joinToString("") { "\n$it =" })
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
    fun vadFile(ctx: Context): File = bundled(ctx, VAD, "speech/silero_vad.onnx")
    /** Bundled model that adds Arabic vowel marks */
    fun marksFile(ctx: Context): File = bundled(ctx, MARKS, "speech/arabic_marks.onnx")
    /** Bundled models for bleeping out words and for taking out laughs and coughs (see Bleeper) */
    fun earFiles(ctx: Context, words: Boolean, sounds: Boolean): List<Pair<String, File>> =
        ((if (words) listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt", "scores.txt").map { "kws/$it" } else emptyList()) + (if (sounds) listOf("tag/model.onnx", "tag/labels.csv") else emptyList()))
            .map { it to bundled(ctx, it, "speech/$it") }
    internal fun bundled(ctx: Context, rel: String, asset: String): File = File(root(ctx), rel).also { f ->
        if (!f.isFile) { f.parentFile?.mkdirs(); val t = File(f.path + ".part"); ctx.assets.open(asset).use { i -> t.outputStream().use { i.copyTo(it) } }; t.renameTo(f) }
    }

    /** The translation models the settings need, those that are there */
    fun mtFiles(ctx: Context, models: List<SpeechModel>, p: SpeechPrefs): List<Pair<String, File>> = MtModels.files(ctx, needed(models, p)).map { it.relativeTo(root(ctx)).invariantSeparatorsPath to it }
    /** The translation directions the settings need */
    fun needed(models: List<SpeechModel>, p: SpeechPrefs): List<String> = Interpreter.needed(asrOf(models, p)?.lang.orEmpty().ifEmpty { p.lang }, p.into)
    fun asrOf(models: List<SpeechModel>, p: SpeechPrefs) = models.firstOrNull { it.kind == SpeechKind.ASR && it.rel == p.asr } ?: models.firstOrNull { it.kind == SpeechKind.ASR }

    /** Every file of the given models plus the VAD, as (path relative to the speech folder, file) for the injection process */
    fun filesFor(ctx: Context, models: List<SpeechModel>, p: SpeechPrefs): List<Pair<String, File>> {
        val r = root(ctx)
        return mtFiles(ctx, models, p) + (models.flatMap { m -> File(r, m.rel).walkTopDown().filter { it.isFile }.toList() } + vadFile(ctx) +
            if (models.any { it.kind != SpeechKind.ASR && (it.lang == "ar" || it.lang.isEmpty()) }) listOf(marksFile(ctx)) else emptyList())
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
        val (kind, keep) = plan(found.keys.toList(), name) ?: error(com.taocrypt.micmask.tr("没认出模型：需要 Whisper（encoder、decoder、tokens）、Piper 或 Kokoro 语音（.onnx、tokens.txt、espeak-ng-data）的文件夹"))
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
