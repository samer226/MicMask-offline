package com.taocrypt.micmask.repo

import com.taocrypt.micmask.writeAtomic
import com.taocrypt.micmask.tr

import android.content.Context
import com.taocrypt.micmask.L
import com.taocrypt.micmask.ModelStore
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Online model repository.
 *
 * Put a models.json (manifest) in the repository root, in the format:
 * {
 *   "version": 1,
 *   "base": [ {"name":"hubert_dyn8.onnx","url":"base/hubert_dyn8.onnx","sha256":"…","size":122470000} , … ],
 *   "models": [
 *     {"id":"myvoice","name":"My voice","author":"…","desc":"…","license":"…","sr":48000,
 *      "files":[ {"name":"myvoice_stream_b50_qdq.onnx","url":"myvoice/myvoice_stream_b50_qdq.onnx","sha256":"…","size":41800000} ]}
 *   ]
 * }
 * url can be an absolute address or a path relative to the manifest's directory (GitHub raw / HF resolve both work).
 * base = the feature models shared by all voices (hubert/rmvpe), downloaded only if missing (together with any voice download).
 * pitch = optional pitch models (currently only FCPE: {"name":"fcpe_q8.onnx","url":"…","sha256":"…","size":…}); since versions after 2.1.1-alpha.27,
 *   downloaded only when the user picks that pitch algorithm. Deliberately not put in base: old versions only read a few fixed top-level sections (JSONObject.optJSONArray),
 *   and ignore an unknown "pitch" section entirely; if put in base, an old version downloading a voice would count it among the "missing base files", and a file name not on the whitelist would report "invalid file name".
 * Large files can use "parts":[url…] (concatenated in order; sha256/size are of the concatenated whole), with url still holding the first part for compatibility with old versions.
 * Downloads are written to .part first, verified by sha256 (only if the manifest has one), renamed, and land in ModelStore.internalDir.
 */
object ModelRepo {

    data class RFile(val name: String, val url: String, val sha256: String, val size: Long, val parts: List<String> = emptyList())
    data class RModel(
        val id: String, val name: String, val author: String, val desc: String,
        val license: String, val files: List<RFile>,
        /** Category: "gender" in info.json / the manifest: male / female / anime, anything else counts as other */
        val gender: String = "other",
        /** Which repository it came from (address, filled by fetchAll) */
        val repo: String = "",
        /** Optional preview: manifest "preview":{"male":{…},"female":{…}}, keys are only male / female; if absent it is empty (no preview shown), see VoicePreview */
        val preview: Map<String, VoicePreview.Clip> = emptyMap(),
    ) {
        val totalSize: Long get() = files.sumOf { it.size }
    }
    /** Sound pack material: manifest "sounds":[{"pack":"Variety","name":"Applause","url":"sounds/Variety/Applause.mp3","sha256":"…","size":123}] */
    data class RSound(val pack: String, val name: String, val url: String, val sha256: String, val size: Long) {
        val id: String get() = "$pack/$name"
    }
    /** TTS (GPT-SoVITS) files: manifest "tts":[{"name":"bert.onnx","path":"bert.onnx"|"ref/ref_joy.refbin","url":"tts/…","sha256":"…","size":1}] */
    data class RTts(val path: String, val url: String, val sha256: String, val size: Long, val parts: List<String> = emptyList())
    data class Manifest(val base: List<RFile>, val models: List<RModel>, val sounds: List<RSound> = emptyList(), val tts: List<RTts> = emptyList(),
                        /** File voice changing (sentence level): full synthesizer + retrieval index, manifest "file":[…] */
                        val file: List<RFile> = emptyList(),
                        /** Optional pitch model (FCPE), manifest "pitch":[…]; fetchAll does not deduplicate, keeping every repository's entries in repository order, and downloads fall back in turn */
                        val pitch: List<RFile> = emptyList(),
                        /** fetchAll: repositories that could not be fetched, with reasons */
                        val errors: List<String> = emptyList(),
                        /** Optional: top-level "previewSource" (original voice for the preview), null if absent */
                        val previewSource: VoicePreview.Source? = null) {
        val ttsSize: Long get() = tts.sumOf { it.size }
    }

    /**
     * after-211: automatically fix the repository address the user typed (used when adding / editing a repository):
     * strip all whitespace and zero-width characters; Chinese / full-width punctuation to half-width (：／。．，？＝＆＃％～＿－);
     * fix wrong protocol prefixes (htps, http:/, https//, hhttps, HTTPS, duplicated prefixes, etc.) to http(s)://;
     * add https:// where there is no protocol prefix (the owner/repo shorthand stays unchanged).
     */
    fun normalizeInput(input: String): String {
        var s = input.filterNot { it.isWhitespace() || it == '\u200B' || it == '\u200C' || it == '\u200D' || it == '\uFEFF' || it == '\u3000' }
        val map = mapOf('：' to ':', '／' to '/', '。' to '.', '．' to '.', '，' to ',', '？' to '?', '＝' to '=', '＆' to '&',
            '＃' to '#', '％' to '%', '～' to '~', '＿' to '_', '－' to '-', '＼' to '/', '\\' to '/')
        s = s.map { map[it] ?: it }.joinToString("")
        s = s.trim('"', '\'', '“', '”', '‘', '’', '<', '>', '(', ')', '（', '）', '[', ']', '【', '】', '《', '》')
        // Protocol prefix: the letter part looks like http / https (extra or missing letters and case are allowed), and a wrong number of colons and slashes is fixed too
        val m = Regex("^([A-Za-z]{3,6})[:;]*/*", RegexOption.IGNORE_CASE).find(s)
        if (m != null) {
            val w = m.groupValues[1].lowercase()
            val sep = m.value.substring(m.groupValues[1].length)
            val looksHttp = w.length >= 3 && w.count { it == 't' } >= 1 && w.first() == 'h' && w.all { it in "htps" }
            if (looksHttp && (sep.isNotEmpty() || w != "http" && w != "https")) {
                s = (if ('s' in w) "https://" else "http://") + s.substring(m.value.length)
            }
        }
        // Duplicated protocol prefix https://https://x
        while (Regex("^https?://https?:/*", RegexOption.IGNORE_CASE).containsMatchIn(s))
            s = s.replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
        // Lowercase the host name, keep the path as is
        Regex("^(https?://)([^/?#]+)(.*)$").matchEntire(s)?.let { r -> s = r.groupValues[1] + r.groupValues[2].lowercase() + r.groupValues[3] }
        if (!s.startsWith("http://") && !s.startsWith("https://") && s.isNotEmpty()) {
            val shorthand = Regex("^[\\w-]+/[\\w.-]+$").matches(s)
            if (!shorthand) s = "https://" + s.trimStart('/')
        }
        return s.replace(Regex("(?<!:)/{2,}"), "/")
    }

    /** The repository address the user typed -> manifest URL. Supports giving models.json directly, or a GitHub repository home page. */
    fun manifestUrl(input: String): String {
        val s = input.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        if (s.endsWith(".json")) return s
        // https://cnb.cool|cnb.build/group/repo[/-/tree/branch] → raw (CNB domestic / international)
        Regex("^(?:https?://)?(cnb\\.(?:cool|build))/(.+?)(?:\\.git)?(?:/-/tree/([^/]+))?$").matchEntire(s)?.let { m ->
            val br = m.groupValues[3].ifEmpty { "main" }
            return "https://${m.groupValues[1]}/${m.groupValues[2]}/-/git/raw/$br/models.json"
        }
        // https://modelscope.cn/models/owner/repo[/files|/summary|/tree/branch] → resolve (ModelScope domestic / international site)
        Regex("^(?:https?://)?(?:www\\.)?(modelscope\\.(?:cn|ai))/models/([^/]+)/([^/]+?)(?:/(?:files|summary|feedback))?(?:/tree/([^/]+))?$").matchEntire(s)?.let { m ->
            val br = m.groupValues[4].ifEmpty { "master" }
            return "https://${m.groupValues[1]}/models/${m.groupValues[2]}/${m.groupValues[3]}/resolve/$br/models.json"
        }
        // https://github.com/owner/repo[/tree/branch] → raw
        Regex("^https?://github\\.com/([^/]+)/([^/]+?)(?:\\.git)?(?:/tree/([^/]+))?$").matchEntire(s)?.let { m ->
            val br = m.groupValues[3].ifEmpty { "main" }
            return "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/$br/models.json"
        }
        // owner/repo shorthand
        Regex("^([\\w.-]+)/([\\w.-]+)$").matchEntire(s)?.let { m ->
            return "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/main/models.json"
        }
        return "$s/models.json"
    }

    /** Convert non-ASCII characters such as Chinese paths to %XX */
    private fun ascii(url: String): URL = URL(url).let { u ->
        URL(java.net.URI(u.protocol, u.userInfo, u.host, u.port, java.net.URLDecoder.decode(u.path.replace("+", "%2B"), "UTF-8"), u.query, null).toASCIIString())
    }

    /** What was downloaded is a Git LFS pointer rather than the file itself */
    private fun checkLfs(f: File) {
        if (f.length() in 1..1024 && f.readText(Charsets.UTF_8).startsWith("version https://git-lfs"))
            throw java.io.IOException(tr("{0} 在仓库里是 LFS 指针，raw 地址拿不到本体；请把这个文件放到 Release 附件，清单里写绝对地址", f.name))
    }

    private fun open(url: String): HttpURLConnection {
        if (com.taocrypt.micmask.Offline.BUILD) com.taocrypt.micmask.Offline.deny()
        var u = ascii(url)
        repeat(6) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "MicMask")
            }
            val code = try { c.responseCode } catch (e: java.io.IOException) { c.disconnect(); throw e }
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw java.io.IOException(tr("重定向无地址"))
                c.disconnect(); u = URL(u, loc); return@repeat
            }
            if (code != 200) { c.disconnect(); throw java.io.IOException("HTTP $code：$u") }
            return c
        }
        throw java.io.IOException(tr("重定向次数过多"))
    }

    /**
     * Multiple repositories: fetch the manifests one by one and merge. Voices are deduplicated by id, materials by pack/name, base / file voice changing / TTS by file name; earlier repositories take priority.
     * One repository failing does not affect the others, the reason goes into errors; an exception is thrown only if all of them fail.
     */
    fun fetchAll(inputs: List<String>): Manifest {
        val ok = ArrayList<Manifest>(); val err = ArrayList<String>()
        for (u in inputs) runCatching { fetch(u).let { m -> m.copy(models = m.models.map { it.copy(repo = u) }) } }.onSuccess { ok += it }.onFailure {
            L.w("模型仓库 $u 获取失败：${it.message}"); err += (u.substringAfter("://").take(40) + "：" + (it.message ?: tr("未知错误")))
        }
        if (ok.isEmpty()) throw java.io.IOException(err.joinToString("；"))
        fun <T, K> merge(sel: (Manifest) -> List<T>, key: (T) -> K) = ok.flatMap(sel).distinctBy(key)
        // Preview: the highest-priority repository wins, and previews with the same id and the same sha256 / size in other repositories act as mirrors (ModelScope / CNB / self-hosted repositories fall back in order)
        val allModels = ok.flatMap { it.models }
        val models = merge({ it.models }, { it.id }).map { m ->
            if (m.preview.isEmpty()) m else m.copy(preview = m.preview.mapValues { (k, c) ->
                VoicePreview.withMirrors(c, allModels.filter { it.id == m.id }.mapNotNull { it.preview[k] }) })
        }
        val srcs = ok.mapNotNull { it.previewSource }
        val previewSource = srcs.firstOrNull()?.let { s -> s.copy(clips = s.clips.mapValues { (k, c) -> VoicePreview.withMirrors(c, srcs.mapNotNull { it.clips[k] }) }) }
        return Manifest(base = merge({ it.base }, { it.name }), models = models,
            sounds = merge({ it.sounds }, { it.id }), tts = merge({ it.tts }, { it.path }), file = merge({ it.file }, { it.name }),
            pitch = ok.flatMap { it.pitch }, errors = err, previewSource = previewSource)
    }

    fun fetch(repoInput: String): Manifest {
        val mu = manifestUrl(repoInput)
        require(mu.isNotEmpty()) { tr("还没填模型仓库地址") }
        val text = open(mu).let { c -> c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.also { c.disconnect() } }
        return parse(mu, text)
    }

    /** Result of the check when adding a repository: non-empty error = unusable; warnings = usable but non-conforming; summary = content overview */
    data class Check(val manifestUrl: String, val error: String = "", val warnings: List<String> = emptyList(), val summary: String = "")

    /**
     * after-211: before adding / editing a repository, fetch the manifest once and check its format, so that non-conforming ones are reported on the spot (no longer waiting until a refresh reports "some repositories failed to fetch").
     * Reads only the manifest, does not download model files.
     */
    fun check(repoInput: String): Check {
        val mu = manifestUrl(normalizeInput(repoInput))
        if (mu.isEmpty()) return Check(mu, tr("还没填模型仓库地址"))
        if (!mu.startsWith("http://") && !mu.startsWith("https://")) return Check(mu, tr("地址要以 http:// 或 https:// 开头"))
        val text = try { open(mu).let { c -> c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.also { c.disconnect() } } }
            catch (e: Exception) { return Check(mu, tr("打不开清单 {0}：{1}", mu, e.message ?: e.javaClass.simpleName)) }
        return checkText(mu, text)
    }

    /** Plain-text check (for unit tests) */
    internal fun checkText(mu: String, text: String): Check {
        val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (t.startsWith("<")) return Check(mu, tr("这个地址返回的是网页，不是 models.json；请填仓库主页或清单的原始（raw）链接"))
        if (t.startsWith("version https://git-lfs")) return Check(mu, tr("models.json 是 LFS 指针，请不要用 LFS 存清单"))
        val root = try { JSONObject(t) } catch (e: Exception) { return Check(mu, tr("models.json 不是合法的 JSON：{0}", e.message ?: "")) }
        val m = try { parse(mu, t) } catch (e: Exception) { return Check(mu, tr("清单字段缺失或类型不对：{0}", e.message ?: "")) }
        val total = m.models.size + m.sounds.size + m.base.size + m.tts.size + m.file.size + m.pitch.size
        if (total == 0) return Check(mu, tr("清单里没有任何内容（models、sounds、base 等都为空或缺失）"))
        val w = ArrayList<String>()
        val ids = m.models.groupBy { it.id }.filter { it.value.size > 1 }.keys
        if (ids.isNotEmpty()) w += tr("音色 id 重复：{0}（只会显示第一个）", ids.take(3).joinToString("、"))
        m.models.filter { it.files.isEmpty() }.takeIf { it.isNotEmpty() }?.let { l -> w += tr("{0} 个音色没有 files，下不了：{1}", l.size, l.take(3).joinToString("、") { it.id }) }
        val all = m.models.flatMap { it.files } + m.base + m.file + m.pitch
        all.filter { it.sha256.isEmpty() }.takeIf { it.isNotEmpty() }?.let { l -> w += tr("{0} 个文件没写 sha256，下载后无法校验：{1}", l.size, l.take(3).joinToString("、") { it.name }) }
        all.filter { it.size <= 0L }.takeIf { it.isNotEmpty() }?.let { l -> w += tr("{0} 个文件没写 size，进度和完整性无法判断：{1}", l.size, l.take(3).joinToString("、") { it.name }) }
        val sum = tr("{0} 个音色，{1} 个素材，基础文件 {2} 个", m.models.size, m.sounds.size, m.base.size)
        return Check(mu, warnings = w, summary = sum)
    }

    /** Parse the manifest text (shared by fetch and check) */
    internal fun parse(mu: String, text: String): Manifest {
        val root = JSONObject(text.trimStart('\uFEFF'))
        val baseDir = mu.substringBeforeLast('/') + "/"
        // Relative paths resolve against the manifest's directory; "/…" resolves against the manifest's site (the same manifest works for domestic cnb.cool / international cnb.build)
        fun abs(raw: String): String = VoicePreview.resolve(mu, raw)
        // Preview section: {"male":{…},"female":{…}}; a section with incomplete fields is ignored (VoicePreview.clipOf), the whole section missing = no preview
        fun clips(o: JSONObject?): Map<String, VoicePreview.Clip> = if (o == null) emptyMap() else VoicePreview.KEYS.mapNotNull { k ->
            val c = o.optJSONObject(k) ?: return@mapNotNull null
            VoicePreview.clipOf(mu, c.optString("url", ""), c.optString("sha256", ""), c.optLong("size", 0L),
                c.optDouble("duration", 0.0), c.optInt("pitch", 0))?.let { k to it }
        }.toMap()
        fun parts(o: JSONObject): List<String> = o.optJSONArray("parts")?.let { a -> (0 until a.length()).map { abs(a.getString(it)) } } ?: emptyList()
        fun files(a: org.json.JSONArray?): List<RFile> = if (a == null) emptyList() else (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val raw = o.getString("url")
            RFile(o.getString("name"), abs(raw),
                o.optString("sha256", ""), o.optLong("size", 0L), parts(o))
        }
        val ms = root.optJSONArray("models")
        val models = if (ms == null) emptyList() else (0 until ms.length()).map { i ->
            val o = ms.getJSONObject(i)
            RModel(o.getString("id"), o.optString("name", o.getString("id")), o.optString("author", ""),
                o.optString("desc", ""), o.optString("license", ""), files(o.optJSONArray("files")),
                o.optString("gender", "").lowercase().let { if (it in setOf("female", "male", "anime")) it else "other" },
                preview = clips(o.optJSONObject("preview")))
        }
        val ss = root.optJSONArray("sounds")
        val sounds = if (ss == null) emptyList() else (0 until ss.length()).map { i ->
            val o = ss.getJSONObject(i); val raw = o.getString("url")
            RSound(o.optString("pack", "仓库"), o.optString("name", raw.substringAfterLast('/').substringBeforeLast('.')),
                abs(raw), o.optString("sha256", ""), o.optLong("size", 0L))
        }
        val ta = root.optJSONArray("tts")
        val tts = if (ta == null) emptyList() else (0 until ta.length()).map { i ->
            val o = ta.getJSONObject(i); val raw = o.getString("url")
            RTts(o.optString("path", o.optString("name")), abs(raw),
                o.optString("sha256", ""), o.optLong("size", 0L), parts(o))
        }
        val pitch = files(root.optJSONArray("pitch"))
        val previewSource = root.optJSONObject("previewSource")?.let { o ->
            VoicePreview.Source(o.optString("text", ""), o.optString("license", ""), o.optString("tts", ""), clips(o))
        }?.takeIf { it.clips.isNotEmpty() }
        L.i("模型仓库 $mu：${models.size} 个音色，基础文件 ${root.optJSONArray("base")?.length() ?: 0} 个，素材 ${sounds.size} 个，TTS ${tts.size} 个，音高模型 ${pitch.size} 个，试听 ${models.count { it.preview.isNotEmpty() }} 个")
        return Manifest(files(root.optJSONArray("base")), models, sounds, tts, files(root.optJSONArray("file")), pitch, previewSource = previewSource)
    }

    /** Whether this voice is already installed locally (at least one synthesizer file present) */
    fun installed(ctx: Context, m: RModel): Boolean =
        m.files.any { ModelStore.locate(ctx, it.name) != null }

    /** Synthesizer files of an installed voice that are missing on this device (e.g. only b50 was downloaded, the standard tier is missing); returns empty if not installed */
    fun missing(ctx: Context, m: RModel): List<RFile> {
        val miss = m.files.filter { ModelStore.locate(ctx, it.name) == null }
        return if (miss.size < m.files.size) miss else emptyList()
    }

    /**
     * Download a voice (together with missing base files). [progress] callback 0..1.
     * Only legal file names are accepted (those ModelStore knows or <voice>_stream_…onnx), so a manifest cannot name odd paths.
     */
    fun download(ctx: Context, man: Manifest, m: RModel, onlyMissing: Boolean = false, progress: (Float, String) -> Unit) {
        // Base files: download the missing ones; also re-download those the app itself downloaded to the internal directory whose size does not match the manifest (the repository was updated, e.g. hubert gained the v1 feature output)
        val inner = ModelStore.internalDir(ctx)
        val need = man.base.filter { b ->
            val cur = ModelStore.locate(ctx, b.name)
            cur == null || (b.size > 0 && cur.parentFile == inner && cur.length() != b.size)
        } + (if (onlyMissing) m.files.filter { ModelStore.locate(ctx, it.name) == null } else m.files)
        if (onlyMissing) L.i("Completing voice ${m.id}: missing ${need.joinToString { it.name }}")
        for (f in need) {
            val okName = f.name == f.name.substringAfterLast('/') &&
                (f.name in ModelStore.required || f.name in ModelStore.optional || ModelStore.VOICE_RE.matches(f.name))
            require(okName) { tr("清单里的文件名不合法：{0}", f.name) }
        }
        val total = need.sumOf { it.size }.coerceAtLeast(1L)
        var done = 0L
        val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
        for (f in need) {
            val dst = File(dir, f.name)
            if (dst.exists() && f.size > 0 && dst.length() == f.size && (f.sha256.isEmpty() || sha256(dst) == f.sha256.lowercase())) {
                done += f.size; progress(done.toFloat() / total, f.name); continue
            }
            receive(f.parts.ifEmpty { listOf(f.url) }, dst, f.size, f.sha256) { bytes ->
                progress(((done + bytes).toFloat() / total).coerceAtMost(1f), f.name)
            }
            done += dst.length()
            ModelStore.dropExternal(ctx, f.name, "仓库下载")
            L.i("Repository download finished ${f.name} ${dst.length() / 1048576}MB")
        }
        progress(1f, "")
    }

    /** Download the file voice changing (sentence level) model: synthesizer + index + missing base files */
    fun downloadFileModel(ctx: Context, man: Manifest, progress: (Float, String) -> Unit) {
        require(man.file.isNotEmpty()) { tr("仓库里没有句级模型") }
        download(ctx, man, RModel("file", tr("句级模型"), "", "", "", man.file), progress = progress)
    }

    /** TTS file name whitelist (including the ref/ subdirectory), so a manifest cannot name odd paths */
    private val TTS_RE = Regex("^(?:[\\w.]+\\.(?:onnx|data|txt)|ref/[\\w.]+\\.(?:refbin|txt))$")

    /** Download all TTS files to [dst] (only those missing, or whose size or checksum does not match). */
    fun downloadTts(man: Manifest, dst: File, progress: (Float, String) -> Unit) {
        require(man.tts.isNotEmpty()) { tr("仓库里没有 TTS 模型") }
        man.tts.forEach { require(TTS_RE.matches(it.path)) { tr("清单里的 TTS 路径不合法：{0}", it.path) } }
        val total = man.ttsSize.coerceAtLeast(1L)
        var done = 0L
        for (f in man.tts) {
            val out = File(dst, f.path).also { it.parentFile?.mkdirs() }
            if (out.exists() && f.size > 0 && out.length() == f.size && (f.sha256.isEmpty() || sha256(out) == f.sha256.lowercase())) {
                done += f.size; progress(done.toFloat() / total, f.path); continue
            }
            receive(f.parts.ifEmpty { listOf(f.url) }, out, f.size, f.sha256) { bytes ->
                progress(((done + bytes).toFloat() / total).coerceAtMost(1f), f.path)
            }
            done += out.length()
            L.i("TTS download finished ${f.path} ${out.length() / 1048576}MB")
        }
        progress(1f, "")
    }

    /** Download one material and decode it into the sound pack */
    fun downloadSound(ctx: Context, s: RSound): com.taocrypt.micmask.SoundBoard.Sound {
        val tmp = File(ctx.cacheDir, "sfx_${System.currentTimeMillis()}.${s.url.substringAfterLast('.').take(5)}")
        val md = MessageDigest.getInstance("SHA-256")
        val c = open(s.url)
        try { c.inputStream.use { ins -> tmp.outputStream().use { out ->
            val b = ByteArray(1 shl 16); var tot = 0L
            while (true) { val n = ins.read(b); if (n < 0) break; out.write(b, 0, n); md.update(b, 0, n); tot += n
                if (tot > 200L shl 20) throw java.io.IOException(tr("素材过大")) }
        } } } finally { c.disconnect() }
        try {
            checkLfs(tmp)
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (s.sha256.isNotEmpty() && hex != s.sha256.lowercase()) throw java.io.IOException(tr("{0} 校验失败", s.name))
            return if (tmp.name.endsWith(".mim3", true)) com.taocrypt.micmask.SoundBoard.importMim3(ctx, tmp, s.name).first()
                   else com.taocrypt.micmask.SoundBoard.importFile(ctx, tmp, s.pack, s.name)
        } finally { tmp.delete() }
    }

    /**
     * Direct-link download of a single file (fixed files not in the repository manifest, such as the voiceprint model): [mirrors] are multiple addresses of the same file, tried in order,
     * written to .part first, then renamed to [dst] after verifying size and sha256. If it already exists and verifies, return directly. If all fail, throw an exception (with each address's reason).
     */
    fun downloadDirect(mirrors: List<String>, dst: File, sha256: String, size: Long, progress: (Float) -> Unit) =
        downloadMirrors(mirrors.map { listOf(it) }, dst, sha256, size, progress = progress)

    /**
     * Optional pitch model (manifest pitch section, currently only FCPE): find the entry named [name] in [man].pitch,
     * the first one (highest-priority repository) wins, and entries with the same sha256 in all repositories act as mirrors, falling back in repository order;
     * parts are concatenated as usual, and sha256 + size must match. Returns false (does not throw) if the repository does not have this file.
     */
    fun downloadPitch(man: Manifest, name: String, dst: File, progress: (Float) -> Unit): Boolean {
        val all = man.pitch.filter { it.name == name && it.sha256.isNotEmpty() }
        val first = all.firstOrNull() ?: return false
        val src = all.filter { it.sha256.equals(first.sha256, true) && it.size == first.size }
            .map { it.parts.ifEmpty { listOf(it.url) } }.distinct()
        downloadMirrors(src, dst, first.sha256, first.size, progress = progress)
        return true
    }

    /**
     * Download one preview clip to [dst] (cache directory): try [VoicePreview.Clip.sources] in turn (this repository's address + same-sha mirrors from other repositories),
     * going through the same receive as models (.part -> verify size / sha256 -> rename). If all fail, throw an exception.
     */
    fun downloadPreview(c: VoicePreview.Clip, dst: File) =
        downloadMirrors(c.sources.map { listOf(it) }, dst, c.sha256, c.size, hint = false) { }

    /** Each item of [sources] is one source of the same file (a single address or parts concatenated in order), tried in order; the first success wins */
    private fun downloadMirrors(sources: List<List<String>>, dst: File, sha256: String, size: Long, hint: Boolean = true, progress: (Float) -> Unit) {
        if (dst.isFile && dst.length() == size && sha256(dst) == sha256.lowercase()) { progress(1f); return }
        dst.parentFile?.mkdirs()
        val errs = ArrayList<String>()
        for (u in sources) {
            val r = runCatching {
                receive(u, dst, size, sha256, hint) { bytes ->
                    progress((bytes.toFloat() / size.coerceAtLeast(1L)).coerceAtMost(1f))
                }
            }
            if (r.isSuccess) { L.i("Direct download finished ${dst.name} ${dst.length() / 1048576}MB (${u.first()})"); progress(1f); return }
            val why = r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName } ?: "?"
            L.w("Direct download failed ${dst.name} (${u.first()}): $why")
            errs += u.first().substringAfter("://").substringBefore('/') + "：" + why
        }
        throw java.io.IOException(errs.joinToString("；"))
    }

    @JvmName("receive")
    internal fun receive(urls: List<String>, dst: File, size: Long, expectedSha: String, hint: Boolean = true, progress: (Long) -> Unit) {
        require(urls.isNotEmpty())
        writeAtomic(dst.absoluteFile) { tmp ->
            java.io.RandomAccessFile(tmp, "rw").use { out ->
                val buf = ByteArray(1 shl 16)
                var lastTick = 0L
                for (url in urls) {
                    val start = out.filePointer
                    var retried = false
                    while (true) {
                        try {
                            val c = open(url)
                            try {
                                c.inputStream.buffered().use { input ->
                                    val prefix = "version https://git-lfs".toByteArray()
                                    input.mark(prefix.size)
                                    val peek = java.io.DataInputStream(input)
                                    val head = ByteArray(prefix.size)
                                    try { peek.readFully(head) } catch (_: java.io.EOFException) { }
                                    input.reset()
                                    if (head.contentEquals(prefix)) throw java.io.IOException(tr("{0} 下到的是 LFS 指针，仓库里这个对象还没上传", dst.name))
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        if (hint) DownloadNetHint.bytes(n.toLong())
                                        val now = System.nanoTime()
                                        if (now - lastTick >= 200_000_000L) { progress(out.filePointer); lastTick = now }
                                    }
                                    val length = c.contentLengthLong
                                    if (c.contentEncoding == null && length >= 0 && out.filePointer - start != length)
                                        throw java.io.EOFException("模型分片提前结束")
                                }
                            } finally { c.disconnect() }
                            break
                        } catch (e: java.io.IOException) {
                            val interruptedTransfer = e is java.net.SocketException || e is java.net.SocketTimeoutException ||
                                e is java.io.EOFException || (e is java.net.ProtocolException && e.message.orEmpty().contains("end of stream", true))
                            if (retried || !interruptedTransfer || Thread.currentThread().isInterrupted) throw e
                            retried = true
                            if (hint) DownloadNetHint.retry(e)
                            out.setLength(start); out.seek(start)
                            progress(start)
                            L.w("Model download part retry: ${dst.name} kept ${start} bytes, ${e.javaClass.simpleName}")
                        }
                    }
                }
            }
            if (tmp.length() == 0L || (size > 0 && tmp.length() != size))
                throw java.io.IOException(tr("{0} 下载不完整（文件长度不符），请重新下载", dst.name))
            if (expectedSha.isNotEmpty() && !sha256(tmp).equals(expectedSha, ignoreCase = true))
                throw java.io.IOException(tr("{0} 校验失败（sha256 不符）", dst.name))
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins -> val b = ByteArray(1 shl 16); while (true) { val n = ins.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
