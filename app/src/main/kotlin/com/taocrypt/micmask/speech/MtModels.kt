package com.taocrypt.micmask.speech

import android.content.Context
import android.net.Uri
import com.taocrypt.micmask.tr
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** The translation models, one folder per direction under speech/mt. The user imports them as one file, [ZIP]; a build that has them in its assets uses those the same way */
object MtModels {
    const val ZIP = "MicMask-translation-1.zip"
    const val DIR = "mt"
    val DIRS = listOf("fren", "enfr", "aren", "enar")
    private val FILES = listOf("enc.onnx", "dec.onnx", "vocab.spm")
    private const val INFO = "info.json"

    /** What translating with these settings still lacks: file, voice, asr (the recogniser doesn't understand the languages to translate from) */
    fun missing(models: List<SpeechModel>, p: SpeechPrefs, dirs: Set<String>): List<String> {
        if (p.into.isEmpty()) return emptyList()
        val voices = models.filter { it.kind != SpeechKind.ASR }; val asr = SpeechModels.asrOf(models, p)
        val english = asr != null && (asr.lang == "en" || Regex("(?i)sense-?voice|paraformer").containsMatchIn(asr.name))
        return listOfNotNull("file".takeIf { !dirs.containsAll(SpeechModels.needed(models, p)) },
            "voice".takeIf { !SpeechModels.speaks(voices.map { it.kind.dir to it.lang }, p.into, voices.indexOfFirst { it.rel == p.voice }.coerceAtLeast(0)) },
            "asr".takeIf { asr == null || english && (p.into == "en" || p.lang == "fr" || p.lang == "ar") })
    }

    private fun home(ctx: Context) = File(SpeechModels.root(ctx), DIR)
    /** The directions that are there, with their size in bytes */
    fun installed(ctx: Context): Map<String, Long> = ctx.assets.list("speech/$DIR").orEmpty().let { own -> DIRS.filter { it in own || complete(File(home(ctx), it)) } }
        .associateWith { d -> FILES.sumOf { File(home(ctx), "$d/$it").length() } }
    private fun complete(d: File) = FILES.all { File(d, it).isFile }

    /** Files of the directions in use, those that are there, for the injection process */
    fun files(ctx: Context, dirs: List<String>): List<File> = installed(ctx).keys.filter { it in dirs }.flatMap { d -> FILES.map { SpeechModels.bundled(ctx, "$DIR/$d/$it", "speech/$DIR/$d/$it") } }

    fun delete(ctx: Context) { home(ctx).deleteRecursively() }

    fun import(ctx: Context, u: Uri): List<String> = (ctx.contentResolver.openInputStream(u) ?: throw IOException(tr("读不了文件：{0}", ZIP))).use { unzip(it, home(ctx).apply { mkdirs() }) }

    /** Unpacks into [home], everything or nothing: only the names known here are ever written, and every file has to match its SHA-256. Throws with a message for the user */
    internal fun unzip(zip: InputStream, home: File, free: () -> Long = { home.usableSpace }): List<String> {
        val tmp = File(home, ".import-" + System.nanoTime()); val sums = HashMap<String, String>(); val buf = ByteArray(1 shl 20)
        try {
            try {
                ZipInputStream(zip.buffered(1 shl 20)).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        val p = e.name.split('/').takeLast(2); if (p.size < 2 || p[0] !in DIRS || p[1] !in FILES && p[1] != INFO) continue
                        val f = File(tmp, p.joinToString("/")).apply { parentFile?.mkdirs() }; val sha = java.security.MessageDigest.getInstance("SHA-256"); var n = 0L
                        f.outputStream().use { o -> while (true) {
                            val k = z.read(buf); if (k < 0) break
                            n += k; if (n > MAX_FILE) throw IOException("too big")
                            check(free() > RESERVE) { tr("手机存储空间不够：需要大约 {0} MB", 300) }
                            o.write(buf, 0, k); sha.update(buf, 0, k)
                        } }
                        sums[p.joinToString("/")] = sha.digest().joinToString("") { "%02x".format(it) }
                    }
                }
            } catch (e: IOException) { throw IllegalStateException(tr("翻译文件坏了或没下载完：请重新下载"), e) }
            val dirs = DIRS.filter { d -> complete(File(tmp, d)) && File(tmp, "$d/$INFO").isFile }
            check(dirs.isNotEmpty()) { tr("这不是翻译文件。请原样选择 {0}，不要解压", ZIP) }
            for (d in dirs) { val info = File(tmp, "$d/$INFO").readText()
                for (f in FILES) check(Regex("\"" + Regex.escape(f) + "\"\\s*:\\s*\"([0-9a-fA-F]{64})\"").find(info)?.groupValues?.get(1).equals(sums["$d/$f"], true)) { tr("翻译文件坏了或没下载完：请重新下载") } }
            for (d in dirs) { val dst = File(home, d); dst.deleteRecursively(); check(File(tmp, d).renameTo(dst)) { "rename $d" } }
            return dirs
        } finally { tmp.deleteRecursively() }
    }
    private const val MAX_FILE = 300L shl 20
    private const val RESERVE = 200L shl 20   // the injection process needs its own copy of the directions in use
}
