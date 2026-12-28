package com.taocrypt.micmask

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteOrder

/**
 * Sound pack: music / sound-effect material. On import everything is decoded to 48k mono PCM16LE (.pcm),
 * and on playback the file fd is handed to the injection process, which mixes it into the microphone channel after the effect chain.
 * Directory files/sounds/<group>/<name>.pcm; group = pack name (locally imported ones go to "本地" (local)).
 */
object SoundBoard {
    const val SR = 48000
    const val MAX_SEC = 600
    const val PACK_FX = "效果包"
    const val PACK_LOCAL = "本地"
    /** Built-in effect pack version: add 1 whenever an mp3 in the assets/sfx resources changes; newly added ones get installed */
    private const val BUILTIN_VER = 4
    internal val ORDER = listOf("大笑", "鼓掌", "欢呼", "唏嘘", "哇哦", "叮", "失败", "冷笑话", "乌鸦", "女人笑", "摩托车", "火车", "汽车", "狗叫", "婴儿哭", "下雨", "咖啡馆", "门铃", "电话铃", "键盘", "警笛")

    fun isFx(s: Sound) = s.pack != PACK_LOCAL
    /** Preset sounds: the ones that ship with the app cannot be deleted / renamed (other sounds the user adds to the "预设音效" group can still be deleted as usual) */
    fun isPreset(s: Sound) = s.pack == PACK_FX && s.name in ORDER || isExpr(s.pack) && !s.file.exists()
    // the stored name stays Chinese (it is the asset file name and the dedupe key); only the label is translated
    private val EN = mapOf("大笑" to "Laughter", "鼓掌" to "Applause", "欢呼" to "Cheering", "唏嘘" to "Booing", "哇哦" to "Wow",
        "叮" to "Ding", "失败" to "Sad trombone", "冷笑话" to "Rimshot", "乌鸦" to "Crow", "女人笑" to "Woman laughing", "摩托车" to "Motorcycle", "火车" to "Train", "汽车" to "Car",
        "狗叫" to "Dog", "婴儿哭" to "Baby crying", "下雨" to "Rain", "咖啡馆" to "Café", "门铃" to "Doorbell", "电话铃" to "Phone ringing", "键盘" to "Keyboard", "警笛" to "Siren")
    fun label(s: Sound): String = if (isExpr(s.pack)) tr(s.name) else if (I18n.english && isPreset(s)) EN[s.name] ?: s.name else s.name
    fun packLabel(pack: String): String = when { pack == PACK_FX -> tr("预设音效"); pack == PACK_LOCAL -> tr("本地音频"); isExpr(pack) -> EXPR + tr(pack.removePrefix(EXPR)); else -> pack }

    /** On first launch decode the streamer-favorite sound effects in assets/sfx into the "效果包" pack; deleted ones are not restored */
    fun installBuiltins(ctx: Context) {
        val sp = Prefs.main(ctx)
        if (sp.getInt("sfx_builtin_ver", 0) >= BUILTIN_VER) return
        val names = runCatching { ctx.assets.list("sfx")?.toList() }.getOrNull().orEmpty().filter { it.endsWith(".mp3") || it.endsWith(".mim3") }
            .sortedBy { ORDER.indexOf(it.substringBeforeLast('.')).let { i -> if (i < 0) 99 else i } }
        val done = sp.getStringSet("sfx_builtin_done", emptySet())!!.toMutableSet()
        for (a in names) {
            val n = a.substringBeforeLast('.')
            // Preset sounds cannot be deleted: restore even ones deleted earlier (skip if the file is already there)
            if (File(File(dir(ctx), PACK_FX), "$n.pcm").exists()) { done += n; continue }
            runCatching {
                val tmp = File(ctx.cacheDir, "sfx_tmp.mp3")
                ctx.assets.open("sfx/$a").use { i -> tmp.outputStream().use { i.copyTo(it) } }
                importFile(ctx, tmp, PACK_FX, n); tmp.delete()
                done += n
            }.onFailure { L.e("Built-in effect pack $a decode failed", it) }
        }
        sp.edit().putStringSet("sfx_builtin_done", done).putInt("sfx_builtin_ver", BUILTIN_VER).apply()
    }

    // ---------------------------------------------------------------- phrases
    /** Groups of ready-made spoken phrases: assets/phrases/index.json + f/ and m/ (female / male synthetic voice, made by tools/phrases.py) */
    const val PHRASE = "💬 "
    fun isPhrase(pack: String) = pack.startsWith(PHRASE)
    /** Groups of the recording library */
    const val REC = "🎙 "
    fun isRec(pack: String) = pack.startsWith(REC)
    /** Heard instead of the user, so the microphone stays off when the channel is only opened for it */
    fun isSpoken(pack: String) = isPhrase(pack) || isRec(pack) || isExpr(pack)

    /** Decode the phrases of one voice ("f" / "m") into their groups. Replaces the other voice; sounds the user added to these groups stay */
    fun installPhrases(ctx: Context, voice: String, progress: (Int, Int) -> Unit) {
        val groups = org.json.JSONArray(ctx.assets.open("phrases/index.json").use { it.readBytes().toString(Charsets.UTF_8) })
        val all = (0 until groups.length()).flatMap { g -> val o = groups.getJSONObject(g); val l = o.getJSONArray("items")
            List(l.length()) { (PHRASE + o.getString("group")) to l.getJSONObject(it) } }
        val tmp = File(ctx.cacheDir, "phrase.ogg")
        try {
            all.forEachIndexed { i, (pack, o) ->
                progress(i + 1, all.size)
                val name = safe(o.getString("name"))
                ctx.assets.open("phrases/$voice/${o.getString("file")}.ogg").use { s -> tmp.outputStream().use { s.copyTo(it) } }
                val pcm = decode(null, tmp.absolutePath)
                File(File(dir(ctx), safe(pack)), "$name.pcm").delete()
                save(ctx, pack, name, pcm)
            }
        } finally { tmp.delete() }
    }

    // ---------------------------------------------------------------- vocal expressions
    /** Cough, sigh, laugh …: assets/expressions/index.json + f/ and m/ (recordings of women and men, chosen by tools/expressions.py). They stay packed until they are played */
    const val EXPR = "😮 "
    fun isExpr(pack: String) = pack.startsWith(EXPR)
    /** [f], [m] = how many recordings there are, [noise] = no AI can do it (no voice in it, or a scream), [word] = spoken ("oh no", "hmm") */
    private class Expression(val file: String, val f: Int, val m: Int, val noise: Boolean, val word: Boolean) { var last = 0 }
    @Volatile private var expressions: Map<String, Expression>? = null
    private fun expressions(ctx: Context) = expressions ?: LinkedHashMap<String, Expression>().also { all ->
        val groups = org.json.JSONArray(ctx.assets.open("expressions/index.json").use { it.readBytes().toString(Charsets.UTF_8) })
        for (g in 0 until groups.length()) { val o = groups.getJSONObject(g); val l = o.getJSONArray("items")
            for (i in 0 until l.length()) l.getJSONObject(i).let { all["$EXPR${o.getString("group")}/${it.getString("name")}"] = Expression(it.getString("file"), it.getInt("f"), it.getInt("m"), it.optBoolean("noise"), it.optBoolean("word")) } }
        expressions = all }

    /** [s] with a file that can be played, 48k PCM. For an expression one of its recordings by [voice] ("f" / "m") is unpacked, not the same as last time; the caller deletes that file */
    fun open(ctx: Context, s: Sound, voice: String): Sound {
        val e = expressions(ctx)[s.id] ?: return s
        val n = if (voice == "m") e.m else e.f
        e.last = if (n < 2) 1 else (1..n).filter { it != e.last }.random()
        val ogg = File.createTempFile("expr", ".ogg", ctx.cacheDir)
        try {
            ctx.assets.open("expressions/$voice/${e.file}-${e.last}.ogg").use { i -> ogg.outputStream().use { i.copyTo(it) } }
            return s.copy(file = File.createTempFile("expr", ".pcm", ctx.cacheDir).also { it.writeBytes(bytes(decode(null, ogg.absolutePath))) })
        } finally { ogg.delete() }
    }

    /** Effect packs accept only .mim3 */
    fun isMim3(ctx: Context, uri: Uri): Boolean =
        runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }
            .getOrNull()?.lowercase()?.endsWith(".mim3") == true

    // ---------------------------------------------------------------- .mim3 effect pack
    /**
     * .mim3 = zip: manifest.json in the root + audio files (mostly mp3, ogg/m4a/wav/flac also accepted).
     * manifest.json example:
     * {"format":"mim3","version":1,"group":"Streamer favorites","author":"Someone","description":"…","created":"2026-11-19",
     *  "sounds":[{"file":"Laughing.mp3","name":"Laughing"}]}
     * group decides the group after import; when sounds is omitted, the audio file names in the zip are imported.
     * Backward compatible: a .mim3 that is not a zip is imported as a single mp3 into the "效果包" group.
     */
    data class PackInfo(val group: String, val author: String = "", val description: String = "", val count: Int = 0)
    private val AUDIO_EXT = Regex("\\.(mp3|ogg|m4a|aac|wav|flac|opus)$", RegexOption.IGNORE_CASE)
    private const val META = ".pack.json"

    private fun isZip(f: File) = runCatching { f.inputStream().use { val b = ByteArray(4); it.read(b) == 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() } }.getOrDefault(false)

    /** Import a .mim3 file (zip or old bare mp3), returns the imported material */
    fun importMim3(ctx: Context, src: File, fallbackName: String): List<Sound> {
        if (!isZip(src)) return listOf(importFile(ctx, src, PACK_FX, fallbackName))
        val work = File(ctx.cacheDir, "mim3_${System.nanoTime()}").also { it.mkdirs() }
        try {
            var manifest: org.json.JSONObject? = null
            val files = HashMap<String, File>()
            var total = 0L
            java.util.zip.ZipInputStream(src.inputStream().buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val base = e.name.substringAfterLast('/')
                    if (base.startsWith(".") || e.name.contains("..")) continue
                    if (base.equals("manifest.json", true)) {
                        manifest = org.json.JSONObject(z.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF"))
                    } else if (AUDIO_EXT.containsMatchIn(base)) {
                        val f = File(work, "${files.size}_" + safe(base))
                        f.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val n = z.read(b); if (n < 0) break; total += n
                            if (total > 300L shl 20) throw java.io.IOException(tr("音效包过大")); o.write(b, 0, n) } }
                        files[base] = f
                    }
                }
            }
            val m = manifest ?: throw IllegalArgumentException(tr("音效包缺少 manifest.json"))
            if (m.optString("format", "mim3") != "mim3") throw IllegalArgumentException(tr("不是 mim3 声明文件"))
            if (m.optInt("version", 1) > 1) throw IllegalArgumentException(tr("音效包版本过新，请更新 MicMask"))
            val group = safe(m.optString("group").ifBlank { m.optString("name").ifBlank { fallbackName } })
            require(group != PACK_LOCAL) { tr("分组名不能叫「本地」") }
            val list = m.optJSONArray("sounds")
            val pairs = ArrayList<Pair<File, String>>()
            if (list != null && list.length() > 0) {
                for (i in 0 until list.length()) {
                    val o = list.optJSONObject(i) ?: continue
                    val fn = o.optString("file"); val f = files[fn.substringAfterLast('/')] ?: run { L.w("mim3 missing file $fn"); null } ?: continue
                    pairs += f to o.optString("name").ifBlank { fn.substringBeforeLast('.') }
                }
            } else files.forEach { (k, f) -> pairs += f to k.substringBeforeLast('.') }
            require(pairs.isNotEmpty()) { tr("音效包里没有音频") }
            val out = pairs.mapNotNull { (f, n) -> runCatching { importFile(ctx, f, group, n) }.onFailure { L.e("mim3 decode $n failed", it) }.getOrNull() }
            require(out.isNotEmpty()) { tr("音效包里的音频都无法解码") }
            runCatching {
                val meta = org.json.JSONObject().put("group", group).put("author", m.optString("author")).put("description", m.optString("description"))
                    .put("created", m.optString("created")).put("version", m.optInt("version", 1))
                File(File(dir(ctx), group), META).writeText(meta.toString())
            }
            L.i("mim3 import group=$group author=${m.optString("author")} total ${out.size}/${pairs.size}")
            return out
        } finally { work.deleteRecursively() }
    }

    fun importMim3Uri(ctx: Context, uri: Uri): List<Sound> {
        val tmp = File(ctx.cacheDir, "in_${System.nanoTime()}.mim3")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            return importMim3(ctx, tmp, safe(displayName(ctx, uri)))
        } finally { tmp.delete() }
    }

    /** Group info (author, description); null if there is no declaration file */
    fun packInfo(ctx: Context, group: String): PackInfo? = runCatching {
        val f = File(File(dir(ctx), group), META); if (!f.exists()) return null
        val o = org.json.JSONObject(f.readText())
        PackInfo(group, o.optString("author"), o.optString("description"))
    }.getOrNull()

    data class PackItem(val uri: Uri, val name: String, val ext: String)

    /** Pack the selected audio as is (no transcoding) into a .mim3, written to Download/MicMask/<group>.mim3, returns the path */
    fun buildMim3(ctx: Context, group: String, author: String, desc: String, items: List<PackItem>): String {
        val g = safe(group); require(g != PACK_LOCAL) { tr("分组名不能叫「本地」") }
        require(items.isNotEmpty()) { tr("至少选一个音频") }
        val used = HashSet<String>()
        val arr = org.json.JSONArray()
        val entries = items.map { it ->
            var fn = safe(it.name) + "." + it.ext.lowercase(); var k = 2
            while (!used.add(fn.lowercase())) fn = safe(it.name) + " ($k)." + it.ext.lowercase().also { k++ }
            arr.put(org.json.JSONObject().put("file", fn).put("name", safe(it.name)))
            fn to it.uri
        }
        val m = org.json.JSONObject().put("format", "mim3").put("version", 1).put("group", g).put("author", author.trim())
            .put("description", desc.trim()).put("created", java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
            .put("app", "MicMask " + BuildConfig.VERSION_NAME).put("sounds", arr)
        val name = writeMim3(ctx, g, m, entries.map { (fn, u) -> fn to { z: java.io.OutputStream -> ctx.contentResolver.openInputStream(u)!!.use { it.copyTo(z) }; Unit } })
        L.i("mim3 pack group=$g author=$author total ${entries.size} → Downloads/MicMask/$name")
        return tr("下载/MicMask/{0}", name)
    }

    /** Write a .mim3 (zip) to Download/MicMask/, returns the actual file name */
    private fun writeMim3(ctx: Context, g: String, m: org.json.JSONObject, entries: List<Pair<String, (java.io.OutputStream) -> Unit>>): String {
        // round5 lint NewApi: MediaStore.Downloads is API 29
        if (android.os.Build.VERSION.SDK_INT < 29) throw IllegalStateException(tr("Android 9 及以下暂不支持导出音效包到下载目录"))
        var name = "$g.mim3"
        val cv = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/MicMask")
        }
        val out = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException(tr("无法在下载目录创建文件"))
        try {
            ctx.contentResolver.openOutputStream(out)!!.use { os ->
                java.util.zip.ZipOutputStream(os).use { z ->
                    z.putNextEntry(java.util.zip.ZipEntry("manifest.json")); z.write(m.toString(1).toByteArray()); z.closeEntry()
                    for ((fn, w) in entries) { z.putNextEntry(java.util.zip.ZipEntry(fn)); w(z); z.closeEntry() }
                }
            }
        } catch (t: Throwable) { runCatching { ctx.contentResolver.delete(out, null, null) }; throw t }
        runCatching { ctx.contentResolver.query(out, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) } }
        return name
    }

    /** Export an imported group as a .mim3 (audio stored as 48k mono WAV), returns the path */
    fun exportGroup(ctx: Context, group: String, author: String = "", desc: String = ""): String {
        val list = list(ctx).filter { it.pack == group }
        require(list.isNotEmpty()) { tr("这个分组是空的") }
        val info = packInfo(ctx, group)
        val arr = org.json.JSONArray()
        val used = HashSet<String>()
        val entries = list.map { so ->
            var fn = safe(so.name) + ".wav"; var k = 2
            while (!used.add(fn.lowercase())) fn = safe(so.name) + " ($k).wav".also { k++ }
            arr.put(org.json.JSONObject().put("file", fn).put("name", so.name))
            fn to { z: java.io.OutputStream ->
                val n = so.file.length().toInt()
                val hd = java.nio.ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                hd.put("RIFF".toByteArray()).putInt(36 + n).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16)
                    .putShort(1).putShort(1).putInt(SR).putInt(SR * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n)
                z.write(hd.array()); so.file.inputStream().use { it.copyTo(z) }; Unit
            }
        }
        val g = if (group == PACK_FX) "预设音效" else group
        val m = org.json.JSONObject().put("format", "mim3").put("version", 1).put("group", g)
            .put("author", author.ifBlank { info?.author.orEmpty() }).put("description", desc.ifBlank { info?.description.orEmpty() })
            .put("created", java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
            .put("app", "MicMask " + BuildConfig.VERSION_NAME).put("sounds", arr)
        val name = writeMim3(ctx, safe(g), m, entries)
        L.i("mim3 export group=$group total ${entries.size} → Downloads/MicMask/$name")
        return tr("下载/MicMask/{0}", name)
    }

    /** Groups already in the sound packs (for choosing a group in "Add sound") */
    fun fxGroups(ctx: Context): List<String> = list(ctx).map { it.pack }.filter { it != PACK_LOCAL && !isExpr(it) }.distinct()

    fun audioExt(ctx: Context, uri: Uri): String {
        val n = runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull().orEmpty()
        val e = n.substringAfterLast('.', "").lowercase()
        if (e in setOf("mp3", "ogg", "m4a", "aac", "wav", "flac", "opus")) return e
        return when (ctx.contentResolver.getType(uri)) { "audio/mpeg" -> "mp3"; "audio/ogg" -> "ogg"; "audio/mp4", "audio/aac" -> "m4a"; "audio/wav", "audio/x-wav" -> "wav"; "audio/flac" -> "flac"; else -> "mp3" }
    }

    data class Sound(val pack: String, val name: String, val file: File, val info: RecInfo? = null, val noise: Boolean = false, val word: Boolean = false) {
        val id: String get() = "$pack/$name"
        val durMs: Long get() = file.length() / 2 * 1000 / SR
    }

    fun dir(ctx: Context) = File(ctx.filesDir, "sounds").also { it.mkdirs() }

    fun list(ctx: Context): List<Sound> =
        (dir(ctx).listFiles() ?: emptyArray()).filter { it.isDirectory }.sortedBy { if (it.name == "本地") "" else it.name }
            .flatMap { d -> (d.listFiles() ?: emptyArray()).filter { it.name.endsWith(".pcm") }
                .sortedWith(compareBy<File>({ ORDER.indexOf(it.name.removeSuffix(".pcm")).let { i -> if (i < 0) 99 else i } }, { it.lastModified() }))
                .map { f -> Sound(d.name, f.name.removeSuffix(".pcm"), f, info(f)) } } +
            expressions(ctx).map { (id, e) -> val f = File(dir(ctx), "$id.pcm"); Sound(id.substringBefore('/'), f.name.removeSuffix(".pcm"), f, info(f), e.noise, e.word) }

    private fun info(pcm: File) = infoFile(pcm).takeIf { it.length() in 1..100_000 }?.let { RecInfo.decode(it.readText()) }
    private fun infoFile(pcm: File) = File(pcm.parentFile, pcm.name.removeSuffix(".pcm") + ".json")
    fun setInfo(s: Sound, info: RecInfo) { infoFile(s.file).also { it.parentFile?.mkdirs() }.writeText(info.encode()) }
    fun saveRecording(ctx: Context, group: String, name: String, pcm: ShortArray, info: RecInfo): Sound =
        save(ctx, REC + group.removePrefix(REC), safe(name), pcm).also { setInfo(it, info.copy(loud = RecInfo.loudness(pcm))) }

    fun find(ctx: Context, id: String): Sound? = list(ctx).firstOrNull { it.id == id }

    fun safe(n: String) = SfxGroups.safe(n)

    fun displayName(ctx: Context, uri: Uri): String =
        runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }
            .getOrNull()?.substringBeforeLast('.')
            ?: uri.takeIf { it.scheme == "file" }?.lastPathSegment?.substringBeforeLast('.')   // Local file handed back by the quick recorder
            ?: "素材"

    /** Import from SAF; returns the saved material */
    fun importUri(ctx: Context, uri: Uri, pack: String = PACK_LOCAL): Sound {
        val name = safe(displayName(ctx, uri))
        val pcm = ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { decode(it.fileDescriptor, null) }
        return save(ctx, pack, name, pcm)
    }

    /**
     * Audio coming in via share / open-with (content:// from WeChat, QQ, file managers, etc.): first copy the whole thing to a private cache directory, then decode.
     * Some providers (FileProvider / streaming Uri) cannot give a seekable descriptor, so calling MediaExtractor.setDataSource(fd) directly would fail.
     * The name is taken from DISPLAY_NAME (without extension); the temporary file is deleted right after copying. On failure an exception is thrown whose message is shown to the user.
     */
    fun importShared(ctx: Context, uri: Uri, pack: String = PACK_LOCAL): Sound {
        val full = runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }
            .getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "素材"
        val name = safe(full.substringBeforeLast('.').ifEmpty { full })
        val ext = full.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } } ?: "audio"
        val tmpDir = File(ctx.cacheDir, "share-import").also { it.mkdirs() }
        val tmp = File(tmpDir, "${System.nanoTime()}.$ext")
        try {
            val n = (ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException(tr("打不开分享的文件"))).use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            if (n <= 0L) throw java.io.IOException(tr("分享的文件是空的"))
            val head = runCatching { tmp.inputStream().use { s -> ByteArray(12).let { b -> val k = s.read(b); if (k > 0) String(b, 0, k, Charsets.ISO_8859_1) else "" } } }.getOrDefault("")
            if (head.contains("#!SILK")) throw IllegalArgumentException(tr("这是 QQ/微信的 SILK 语音，手机系统解不开，请先转成 mp3/wav"))
            return save(ctx, pack, name, decode(null, tmp.absolutePath))
        } finally { tmp.delete() }
    }

    fun importFile(ctx: Context, src: File, pack: String, name: String): Sound {
        val pcm = decode(null, src.absolutePath)
        return save(ctx, safe(pack), safe(name), pcm)
    }

    private fun save(ctx: Context, pack: String, name: String, pcm: ShortArray): Sound {
        require(pcm.size > SR / 20) { tr("解码后没有声音") }
        val d = File(dir(ctx), safe(pack)).also { it.mkdirs() }
        var f = File(d, "$name.pcm"); var k = 2
        while (f.exists()) f = File(d, "$name ($k).pcm").also { k++ }
        f.writeBytes(bytes(pcm))
        L.i("Sound pack import ${f.parentFile?.name}/${f.name} ${pcm.size * 1000L / SR}ms")
        return Sound(d.name, f.name.removeSuffix(".pcm"), f)
    }

    fun pcm(f: File): ShortArray = java.nio.ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { b -> ShortArray(b.remaining()).also { b.get(it) } }
    fun write(f: File, pcm: ShortArray) = f.writeBytes(bytes(pcm))
    private fun bytes(pcm: ShortArray): ByteArray = java.nio.ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(pcm) }.array()

    fun delete(s: Sound) { if (isPreset(s)) return; s.file.delete(); infoFile(s.file).delete(); s.file.parentFile?.let { d -> if (d.list()?.none { it.endsWith(".pcm") } == true) d.deleteRecursively() } }

    fun rename(s: Sound, newName: String, pack: String = s.pack): Boolean {
        if (isPreset(s)) return false
        val dst = File(File(s.file.parentFile!!.parentFile, safe(pack)).also { it.mkdirs() }, safe(newName) + ".pcm")
        if (dst == s.file) return true
        if (dst.exists() || !s.file.renameTo(dst)) return false
        infoFile(s.file).renameTo(infoFile(dst))
        if (pack != s.pack) s.file.parentFile?.let { d -> if (d.list()?.none { it.endsWith(".pcm") } == true) d.deleteRecursively() }
        return true
    }

    /**
     * round5: rename a group (folder + the group in .pack.json). Returns null = success, otherwise the reason to show to the user.
     * The group of preset sounds (effect packs) can't be renamed: the presets are always installed there.
     */
    fun renameGroup(ctx: Context, from: String, input: String): Pair<String?, String?> {
        if (from == PACK_FX || from == PACK_LOCAL) return null to tr("预设音效和本地音频分组不能改名")
        val src = File(dir(ctx), from)
        if (!src.isDirectory) return null to tr("分组不存在")
        val groups = list(ctx).map { it.pack }.distinct() + ((dir(ctx).listFiles() ?: emptyArray()).filter { it.isDirectory }.map { it.name })
        return when (val c = SfxGroups.checkNew(input, groups.distinct(), from)) {
            is SfxGroups.Check.Empty -> null to tr("分组名不能为空")
            is SfxGroups.Check.Reserved -> null to tr("「{0}」是保留名，换一个", input.trim())
            is SfxGroups.Check.Same -> from to null
            is SfxGroups.Check.Exists -> null to tr("已有分组「{0}」：要合并，请多选音效后用「移动到分组」", c.name)
            is SfxGroups.Check.Ok -> {
                val dst = File(dir(ctx), c.name)
                if (!src.renameTo(dst)) return null to tr("改名失败")
                runCatching {
                    val m = File(dst, META); if (m.exists()) { val o = org.json.JSONObject(m.readText()); o.put("group", c.name); m.writeText(o.toString()) }
                }.onFailure { L.w("group rename: failed to update $META ${it.message}") }
                L.i("sound group renamed $from → ${c.name}")
                c.name to null
            }
        }
    }

    /** round5: moves sounds to the group [group] (created if missing); a number is added if the name exists there. Preset sounds aren't moved. Returns the sounds after moving */
    fun moveTo(ctx: Context, s: Sound, group: String): Sound? {
        if (isPreset(s) || s.pack == group) return null
        val d = File(dir(ctx), group).also { it.mkdirs() }
        val n = SfxGroups.uniqueName(s.name) { File(d, "$it.pcm").exists() }
        val dst = File(d, "$n.pcm")
        if (!s.file.renameTo(dst)) { s.file.copyTo(dst); s.file.delete() }
        // The source group is empty now: delete it with its manifest (as when sounds are deleted)
        s.file.parentFile?.let { p -> if (p.list()?.none { it.endsWith(".pcm") } == true && p.name != PACK_FX) p.deleteRecursively() }
        return Sound(group, n, dst)
    }

    /** Any audio Android can decode -> 48k mono PCM16 (at most MAX_SEC seconds) */
    fun decode(fd: FileDescriptor?, path: String?): ShortArray {
        val ex = MediaExtractor()
        if (fd != null) ex.setDataSource(fd) else ex.setDataSource(path!!)
        try {
            val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IllegalArgumentException(tr("不是音频文件"))
            ex.selectTrack(ti)
            val inFmt = ex.getTrackFormat(ti)
            val codec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(inFmt, null, null, 0)
            codec.start()
            var sr = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var mono = FloatArray(1 shl 18); var n = 0
            val info = MediaCodec.BufferInfo()
            var inEos = false; var outEos = false
            val maxIn = MAX_SEC.toLong() * 192000
            try {
                while (!outEos) {
                    if (!inEos) {
                        val ii = codec.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = codec.getInputBuffer(ii)!!
                            val sz = ex.readSampleData(buf, 0)
                            if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                            else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(info, 10_000)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (oi >= 0) {
                        val ob = codec.getOutputBuffer(oi)!!.order(ByteOrder.LITTLE_ENDIAN)
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val frames = if (isFloat) info.size / 4 / ch else info.size / 2 / ch
                        if (n + frames > mono.size) mono = mono.copyOf(maxOf(mono.size * 2, n + frames))
                        if (isFloat) { val fb = ob.asFloatBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until ch) s += fb.get(); mono[n++] = s / ch } }
                        else { val sb = ob.asShortBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until ch) s += sb.get() / 32768f; mono[n++] = s / ch } }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
                        if (n.toLong() * 4 > maxIn) outEos = true
                    }
                }
            } finally { runCatching { codec.stop() }; codec.release() }
            return to48k(mono, n, sr)
        } finally { ex.release() }
    }

    /** First [n] samples at [sr] → 48k PCM16. Band-limited: linear interpolation left mirror images above the source's range, heard as static on 16 kHz recordings */
    fun to48k(x: FloatArray, n: Int, sr: Int): ShortArray {
        var peak = 1e-6f
        for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(x[i]))
        val norm = if (peak > 0.99f) 0.99f / peak else 1f
        val rs = if (sr == SR) null else micmask.core.Resampler(sr, SR)
        return ShortArray((n.toLong() * SR / sr).toInt().coerceAtMost(SR * MAX_SEC)) { i ->
            ((rs?.at(x, n, i) ?: x[i]) * norm * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
