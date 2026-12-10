package com.taocrypt.micmask

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.Inflater

/**
 * Snapdragon NPU (QNN HTP) runtime libraries: downloaded on demand from the official Maven repository, not shipped with the App and not hosted by this project.
 *
 * The licence of the Qualcomm QNN libraries (AI Stack License, published with com.qualcomm.qti:qnn-runtime) only allows bundling into an app distribution, not distributing them separately,
 * so the App only records the official package coordinates and the SHA-256 of each library, has the user accept the licence before first use, and then reads, directly from Maven Central or its mirrors in China,
 * the few .so files this device needs from the official AAR (HTTP Range, downloading only the needed parts), verifies them one by one and places them in the App external directory;
 * when the injection process (shell) starts inference they are copied to /data/local/tmp/micmask-models/ and loaded from there (native libraries cannot be loaded directly from external storage).
 */
object QnnPack {
    const val VERSION = "2.42.0"
    /** File name of the official package on Maven Central (imported from local storage in the offline build) */
    const val AAR_NAME = "qnn-runtime-$VERSION.aar"
    const val LICENSE_URL = "https://softwarecenter.qualcomm.com/api/download/software/licenses/ai_model_hub/v1/LICENSE.pdf"
    private const val PATH = "com/qualcomm/qti/qnn-runtime/$VERSION/qnn-runtime-$VERSION.aar"
    /** Several public mirrors of the same official AAR (identical sha1: ab1009dfc48ead8c096543a72d41a0e8ecd77d32) */
    val MIRRORS = listOf(
        "https://maven.aliyun.com/repository/central",
        "https://repo.huaweicloud.com/repository/maven",
        "https://mirrors.cloud.tencent.com/nexus/repository/maven-public",
        "https://repo1.maven.org/maven2",
    )
    private val SHA256 = mapOf(
        "libQnnHtp.so" to "429b74453f3dc95c6b94ca20894b4e5f08fbf8604bf339e37ef30fc17819e542",
        "libQnnHtpPrepare.so" to "6db1ae82a43610030e3be326f36cf5f5323ed0f2adf4bb9222e5445e98b86e03",
        "libQnnSystem.so" to "dcdef54ab054072c5713974feada8af8c56558da184b7d9228e2e116aa3c7016",
        "libQnnHtpV68Skel.so" to "160a5a95d3553a6a3e0f12927cf2db4b17e286318c90153c239209c5fe44a4f6",
        "libQnnHtpV68Stub.so" to "e1bb5a7c27be7900996172130320ea03ec0263b2ef3fbf323a95e884fb385f67",
        "libQnnHtpV69Skel.so" to "f9e6fc5a8bcb4dce64e30d63782591bfdc101e469d5e84696515b6e143bfc921",
        "libQnnHtpV69Stub.so" to "8d57cc81e9be654cd71d25d02fab457ad2c8182145c37cb499015cd6e1b96df7",
        "libQnnHtpV73Skel.so" to "5799de9978ccaefd6e560b0aab94cae3e6a93450694df8b21f4ec711e99755cc",
        "libQnnHtpV73Stub.so" to "e91d29f2d6d8077652ba2902c5670dc9045d3caee413662e2d41529dfa93317b",
        "libQnnHtpV75Skel.so" to "443c090f7324b1199c172d0800d080c8c92d9541109a380b8cd34b1941db4e50",
        "libQnnHtpV75Stub.so" to "bec31085d942b9f56bb417ccb81e11b61403fcc452f7011694cf9df1ba1ea5f8",
        "libQnnHtpV79Skel.so" to "b378e9dc83ab255058ff962b4ed334eaa791869c031e9db1c6ec2c780029ddd0",
        "libQnnHtpV79Stub.so" to "9954e242900de0b40cc7a13c1d28696a3e867aa7584a00afaff8191a12f002eb",
        "libQnnHtpV81Skel.so" to "62b289888051553ae9d8d9eb3e37c3db0dc020dffe13e447176d72ec24d134e7",
        "libQnnHtpV81Stub.so" to "2428bc53fe0c1108ab2a0aef784c294755d69caaccbf4f15a7ecedd585a3f62e",
    )
    /** Compressed size (bytes, used to show download volume) */
    private val ZSIZE = mapOf(
        "libQnnHtp.so" to 982010L, "libQnnHtpPrepare.so" to 33969994L, "libQnnSystem.so" to 967800L,
        "V68" to 3021828L + 228120L, "V69" to 3430102L + 228119L, "V73" to 3677710L + 230401L,
        "V75" to 3697261L + 230409L, "V79" to 3781239L + 230395L, "V81" to 4078025L + 259335L,
    )

    /** SoC → HTP architecture. Only V75 (Snapdragon 8 Gen 3) was verified on a real device, the rest are guesses */
    /** 2.1.4-alpha.1 (after PR #5): SoC model normalisation — trim, uppercase, strip suffixes like "-AB", then strip a trailing P (SM8650-AB → SM8650) */
    internal fun socKey(soc: String?): String? = soc?.trim()?.uppercase()?.substringBefore('-')?.trim()?.removeSuffix("P")?.takeIf { it.isNotEmpty() }
    fun archOf(soc: String?): String? = when (socKey(soc)) {
        "SM8350" -> "V68"
        "SM8450", "SM8475" -> "V69"
        "SM8550", "SM7675", "SM7635" -> "V73"
        // round10 P2: Snapdragon 7 Gen 3. Based on Google LiteRT supported_soc.csv "Qualcomm,SM7550,v73"; not verified on a real device, a failed trial run falls back to ORT / NEON
        "SM7550" -> "V73"
        "SM8650", "SM8635" -> "V75"
        "SM8750", "SM8735" -> "V79"
        "SM8850", "SM8845" -> "V81"
        else -> null
    }
    fun deviceSoc(): String? = if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MODEL else null
    fun deviceArch(): String? = archOf(deviceSoc())
    fun verified(arch: String) = arch == "V75"

    fun files(arch: String) = listOf("libQnnSystem.so", "libQnnHtp${arch}Stub.so", "libQnnHtpV${arch.removePrefix("V")}Skel.so", "libQnnHtp.so", "libQnnHtpPrepare.so")
    fun downloadBytes(arch: String) = (ZSIZE["libQnnHtp.so"]!! + ZSIZE["libQnnHtpPrepare.so"]!! + ZSIZE["libQnnSystem.so"]!! + (ZSIZE[arch] ?: 0L))
    fun dirName(arch: String) = "qnn-$VERSION-$arch"
    private const val MARK = "ok.txt"

    /** App-side directory (external private directory, readable by the shell) */
    fun appDir(ctx: android.content.Context, arch: String) = File(ctx.getExternalFilesDir(null) ?: File(ctx.filesDir, "ext"), dirName(arch))

    /**
     * Fallback directory used when the external directory cannot be created: App internal files/qnn-<version>-<arch>.
     * Only system-permission mode (the injection service runs inside the App process, same uid) can read it; in Shizuku / ROOT mode the injection process is the shell (uid 2000),
     * which cannot read the App internal directory (0700 + SELinux app_data_file), so those two modes do not use the fallback directory and just show a clear message.
     */
    fun fallbackDir(filesDir: File, arch: String) = File(filesDir, dirName(arch))

    /** App-side candidate directories (external first); [allowInternal] = currently in system-permission mode */
    fun appDirs(ctx: android.content.Context, arch: String, allowInternal: Boolean): List<File> =
        listOf(appDir(ctx, arch)) + if (allowInternal) listOf(fallbackDir(ctx.filesDir, arch)) else emptyList()

    /** The first directory that is fully installed; null if none is. Used for lookup by both the App side and the injection side */
    fun installedDir(dirs: List<File>, arch: String): File? = dirs.firstOrNull { installed(it, arch) }

    fun installed(dir: File, arch: String): Boolean =
        File(dir, MARK).isFile && files(arch).all { n -> File(dir, n).let { it.isFile && it.length() > 0 } }

    /** Verify the components in dir one by one (exists + SHA-256); returns null if all are fine, otherwise the first problem (for logs / exceptions) */
    fun verifyFiles(dir: File, names: List<String>, hashes: Map<String, String?> = SHA256): String? {
        if (!dir.isDirectory) return "目录不存在：${dir.path}"
        for (n in names) {
            val f = File(dir, n)
            if (!f.isFile) return "缺少 $n"
            val h = runCatching { sha256(f) }.getOrElse { return "读取 $n 失败：$it" }
            if (h != hashes[n]) return "$n 校验不符（$h）"
        }
        return null
    }

    /**
     * Offline install: unpack this device's libraries from a locally supplied official AAR ([AAR_NAME]) and check each
     * against the pinned SHA-256s (a modified or different-version package is rejected). Same directory rules as [download].
     */
    fun installFromAar(aar: java.io.InputStream, primary: File, arch: String, fallback: File? = null, recreate: () -> Unit = {}): File {
        val dir = pickDir(primary, fallback, recreate) { L.w(it) }
        File(dir, MARK).delete()
        val want = files(arch)
        java.util.zip.ZipInputStream(aar.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val n = e.name.substringAfterLast('/')
                if (e.isDirectory || !e.name.startsWith("jni/arm64-v8a/") || n !in want) continue
                val part = File(dir, "$n.part")
                part.outputStream().use { z.copyTo(it) }
                val h = sha256(part)
                if (h != SHA256[n]) { part.delete(); throw SecurityException("$n 校验不符（$h）") }
                val out = File(dir, n); out.delete()
                if (!part.renameTo(out)) { part.delete(); throw java.io.IOException("写入 $n 失败") }
                out.setReadable(true, false)
            }
        }
        verifyFiles(dir, want)?.let { throw IllegalStateException("导入后校验失败：$it（请确认是官方的 $AAR_NAME）") }
        File(dir, MARK).writeText("qnn-runtime $VERSION $arch\n" + want.joinToString("\n") { "$it ${SHA256[it]}" })
        L.i("QNN import: installed from local $AAR_NAME to ${dir.path}")
        return dir
    }

    // ------------------------------------------------------------ Download

    class Progress(val done: Long, val total: Long, val mirror: String, val file: String)

    @Volatile var cancel = false

    /**
     * The component directory cannot be created (gone=false) or was deleted externally during download (gone=true). This is a local storage problem and switching mirrors will not help: abort the download directly.
     * message is the original Chinese text (for logs); the UI produces its own translated text from [dir] / [gone].
     */
    class DirUnavailable(val dir: File, val gone: Boolean, val why: String? = null) : IllegalStateException(
        if (gone) "NPU 组件目录在下载过程中被删除：${dir.path}（可能被清理软件删除，请重新下载）"
        else "无法创建 NPU 组件目录：${dir.path}（可能被清理软件删除或无权限，请重启 App 再试）")

    /** Directory state (for logs) */
    fun dirState(dir: File, storageState: String) =
        "目录 ${dir.path} 存在=${dir.isDirectory} 上级存在=${dir.parentFile?.isDirectory} 外部存储=$storageState"

    /**
     * Create the directory and get the real reason: uses java.nio Files.createDirectories (failure throws an exception with the cause, whereas mkdirs only returns false).
     * Returns null on success, the reason text (exception class name + message) on failure.
     */
    fun mkdirsWhy(dir: File): String? = Dirs.mkdirsWhy(dir)

    /**
     * Ensure dir is a directory: create it once; if that fails call [recreate] once (e.g. ctx.getExternalFilesDir(null) to make the system rebuild
     * Android/data/<package name>/files) and create again; if it still fails throw [DirUnavailable] (with the real reason why). Pure file logic, easy to unit test.
     */
    fun ensureDir(dir: File, recreate: () -> Unit, log: (String) -> Unit = {}) {
        val why1 = mkdirsWhy(dir) ?: return
        log("QNN download: cannot create directory ($why1), asking the system to rebuild the external directory and retrying")
        runCatching { recreate() }.onFailure { log("QNN download: error rebuilding the external directory $it") }
        val why2 = mkdirsWhy(dir)
        if (why2 != null) { log("QNN download: still cannot create the directory after rebuilding ($why2)"); throw DirUnavailable(dir, gone = false, why = why2) }
        log("QNN download: directory rebuilt ${dir.path}")
    }

    /**
     * Pick the download directory: first ensure [primary] (external directory); if it cannot be created and a [fallback] was given (the internal fallback directory in system-permission mode) use that instead.
     * If neither can be created, throw primary's [DirUnavailable]. Returns the directory actually used.
     */
    fun pickDir(primary: File, fallback: File?, recreate: () -> Unit, log: (String) -> Unit = {}): File {
        try { ensureDir(primary, recreate, log); return primary }
        catch (e: DirUnavailable) {
            if (fallback == null) throw e
            log("QNN 下载：外部目录不可用（${e.why}），改用 App 内部备用目录 ${fallback.path}（仅系统权限模式可用）")
            val why = mkdirsWhy(fallback)
            if (why != null) { log("QNN 下载：备用目录也建不出（$why）"); throw e }
            return fallback
        }
    }

    /**
     * Download and install into dir. Resumable (each library's compressed data is first written to .part); if a mirror fails the next one is tried automatically (except directory errors, which abort directly).
     * [recreate]: makes the system rebuild the external directory when it cannot be created; [storageState]: external storage state (for logs).
     */
    fun download(primary: File, arch: String, fallback: File? = null, recreate: () -> Unit = {}, storageState: () -> String = { "?" }, onProgress: (Progress) -> Unit): File {
        cancel = false
        com.taocrypt.micmask.repo.DownloadNetHint.begin()
        L.i("QNN download: starting, ${dirState(primary, runCatching(storageState).getOrDefault("?"))}")
        val dir = pickDir(primary, fallback, recreate) { L.w("$it; ${dirState(primary, runCatching(storageState).getOrDefault("?"))}") }
        val logDir: (String) -> Unit = { L.w("$it; ${dirState(dir, runCatching(storageState).getOrDefault("?"))}") }
        val reDir: () -> Unit = if (dir == primary) recreate else ({})
        File(dir, MARK).delete()
        val mirrors = rankMirrors()
        L.i("QNN download: mirror order ${mirrors.joinToString { host(it.first) + " " + it.second + "ms" }}")
        if (mirrors.isEmpty()) throw IllegalStateException("所有镜像都连不上")
        var lastErr: Throwable? = null
        for ((base, _) in mirrors) {
            try {
                val url = "$base/$PATH"
                val entries = centralDir(url)
                val want = files(arch)
                val total = want.sumOf { n -> entries[n]?.csize ?: throw IllegalStateException("官方包里没有 $n") }
                var doneBefore = 0L
                for (n in want) {
                    val e = entries.getValue(n)
                    val out = File(dir, n)
                    if (out.isFile && out.length() == e.usize && sha256(out) == SHA256[n]) { doneBefore += e.csize; onProgress(Progress(doneBefore, total, host(base), n)); continue }
                    ensureDir(dir, reDir, logDir)   // Re-check before writing each file's .part (a cleaner app may delete it mid-download)
                    val part = File(dir, "$n.part")
                    val start = dataStart(url, e)
                    fetchTo(url, start, e.csize, part) { got -> onProgress(Progress(doneBefore + got, total, host(base), n)) }
                    inflateTo(part, e, out)
                    val h = sha256(out)
                    if (h != SHA256[n]) { out.delete(); part.delete(); throw SecurityException("$n 校验不符（$h）") }
                    part.delete()
                    out.setReadable(true, false)
                    doneBefore += e.csize
                    L.i("QNN download: $n done (${e.usize shr 10} KB, source ${host(base)})")
                }
                // Verify everything once more before writing ok.txt (a cleaner app may have deleted some files mid-download)
                verifyFiles(dir, want)?.let { bad ->
                    if (!dir.isDirectory) throw DirUnavailable(dir, gone = true, why = bad)
                    throw IllegalStateException("下载完成后校验失败：$bad")
                }
                File(dir, MARK).writeText("qnn-runtime $VERSION $arch\n" + want.joinToString("\n") { "$it ${SHA256[it]}" })
                if (dir != primary) L.w("QNN 下载：已装到内部备用目录 ${dir.path}（外部目录不可用；仅系统权限模式能用）")
                return dir
            } catch (t: Throwable) {
                if (cancel) throw InterruptedException("已取消")
                if (t is DirUnavailable) { logDir("QNN 下载：$t"); throw t }
                // The directory vanished mid-download (ENOENT while writing / extracting): other mirrors would fail the same way, so abort with an explanation
                if (!dir.isDirectory) { logDir("QNN 下载：目录被删除（$t）"); throw DirUnavailable(dir, gone = true) }
                lastErr = t
                L.w("QNN download: ${host(base)} failed, switching to the next mirror: $t")
            }
        }
        throw lastErr ?: IllegalStateException("下载失败")
    }

    fun delete(dir: File) = dir.deleteRecursively()
    /** Delete in both places (external + internal fallback); returns true if everything was removed (or nothing existed) */
    fun deleteAll(dirs: List<File>) = dirs.map { !it.exists() || it.deleteRecursively() }.all { it }

    private fun host(u: String) = runCatching { URL(u).host }.getOrDefault(u)

    /** Probe every mirror concurrently (fetch 1 KB), sort by latency, drop the unreachable ones */
    private fun rankMirrors(): List<Pair<String, Long>> {
        val res = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val ts = MIRRORS.map { m ->
            Thread {
                runCatching {
                    val t = System.nanoTime()
                    val b = range("$m/$PATH", 0, 1024)
                    if (b.size == 1024) res[m] = (System.nanoTime() - t) / 1_000_000
                }.onFailure { L.w("QNN mirror ${host(m)} unavailable: $it") }
            }.also { it.start() }
        }
        ts.forEach { it.join(12_000) }
        return res.entries.sortedBy { it.value }.map { it.key to it.value }
    }

    private class Entry(val name: String, val method: Int, val csize: Long, val usize: Long, val lho: Long)

    private fun open(url: String, from: Long, to: Long): HttpURLConnection =
        if (Offline.BUILD) Offline.deny() else (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 20_000
            setRequestProperty("Range", "bytes=$from-$to")
            setRequestProperty("User-Agent", "MicMask")
        }

    private fun range(url: String, from: Long, len: Int): ByteArray {
        val c = open(url, from, from + len - 1)
        try {
            if (c.responseCode != 206) throw IllegalStateException("不支持分段下载（HTTP ${c.responseCode}）")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    private fun totalSize(url: String): Long {
        val c = open(url, 0, 0)
        try {
            if (c.responseCode != 206) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.getHeaderField("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: throw IllegalStateException("没有 Content-Range")
        } finally { c.disconnect() }
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) = u16(b, o).toLong() or (u16(b, o + 2).toLong() shl 16)

    /** Read the zip central directory: file name (path stripped) → entry */
    private fun centralDir(url: String): Map<String, Entry> {
        val size = totalSize(url)
        val tailLen = minOf(size, 65_557L).toInt()
        val tail = range(url, size - tailLen, tailLen)
        var p = tailLen - 22
        while (p >= 0 && u32(tail, p) != 0x06054b50L) p--
        if (p < 0) throw IllegalStateException("不是 zip")
        val cdSize = u32(tail, p + 12); val cdOff = u32(tail, p + 16)
        val cd = range(url, cdOff, cdSize.toInt())
        val m = HashMap<String, Entry>()
        var q = 0
        while (q + 46 <= cd.size && u32(cd, q) == 0x02014b50L) {
            val method = u16(cd, q + 10); val cs = u32(cd, q + 20); val us = u32(cd, q + 24)
            val nl = u16(cd, q + 28); val xl = u16(cd, q + 30); val cl = u16(cd, q + 32); val lho = u32(cd, q + 42)
            val name = String(cd, q + 46, nl, Charsets.UTF_8)
            if (name.startsWith("jni/arm64-v8a/")) { val n = name.substringAfterLast('/'); m[n] = Entry(n, method, cs, us, lho) }
            q += 46 + nl + xl + cl
        }
        return m
    }

    private fun dataStart(url: String, e: Entry): Long {
        val h = range(url, e.lho, 30)
        if (u32(h, 0) != 0x04034b50L) throw IllegalStateException("本地文件头不对")
        return e.lho + 30 + u16(h, 26) + u16(h, 28)
    }

    /** Download [start, start+len) to part in 4 MB chunks, resuming what already exists; each chunk is retried at most 3 times */
    private fun fetchTo(url: String, start: Long, len: Long, part: File, prog: (Long) -> Unit) {
        RandomAccessFile(part, "rw").use { raf ->
            if (raf.length() > len) raf.setLength(0)
            var got = raf.length()
            raf.seek(got)
            val buf = ByteArray(64 * 1024)
            while (got < len) {
                if (cancel) throw InterruptedException("已取消")
                val end = minOf(len, got + 4L * 1024 * 1024)
                var ok = false; var err: Throwable? = null
                for (attempt in 0 until 3) {
                    try {
                        val c = open(url, start + got, start + end - 1)
                        try {
                            if (c.responseCode != 206) throw IllegalStateException("HTTP ${c.responseCode}")
                            c.inputStream.use { ins ->
                                while (got < end) {
                                    if (cancel) throw InterruptedException("已取消")
                                    val k = ins.read(buf, 0, minOf(buf.size.toLong(), end - got).toInt())
                                    if (k < 0) break
                                    raf.write(buf, 0, k); got += k; prog(got)
                                    com.taocrypt.micmask.repo.DownloadNetHint.bytes(k.toLong())
                                }
                            }
                        } finally { c.disconnect() }
                        if (got >= end) { ok = true; break }
                    } catch (t: InterruptedException) { throw t } catch (t: Throwable) { err = t; com.taocrypt.micmask.repo.DownloadNetHint.retry(t); Thread.sleep(500L * (attempt + 1)) }
                }
                if (!ok) throw err ?: IllegalStateException("下载中断")
            }
        }
    }

    private fun inflateTo(part: File, e: Entry, out: File) {
        val tmp = File(out.path + ".tmp")
        part.inputStream().buffered().use { ins ->
            tmp.outputStream().buffered().use { os ->
                if (e.method == 0) ins.copyTo(os)
                else if (e.method == 8) {
                    val inf = Inflater(true); val ib = ByteArray(64 * 1024); val ob = ByteArray(256 * 1024)
                    try {
                        while (!inf.finished()) {
                            if (inf.needsInput()) { val k = ins.read(ib); if (k < 0) break; inf.setInput(ib, 0, k) }
                            val n = inf.inflate(ob); if (n > 0) os.write(ob, 0, n)
                        }
                    } finally { inf.end() }
                } else throw IllegalStateException("不支持的压缩方式 ${e.method}")
            }
        }
        if (tmp.length() != e.usize) { tmp.delete(); throw IllegalStateException("${e.name} 解压后大小不符") }
        out.delete(); if (!tmp.renameTo(out)) throw IllegalStateException("写入 ${out.name} 失败")
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins -> val b = ByteArray(256 * 1024); while (true) { val k = ins.read(b); if (k < 0) break; md.update(b, 0, k) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // ------------------------------------------------------------ shell side

    const val SHELL_ROOT = "/data/local/tmp/micmask-models"

    /**
     * Injection side looking for components the App downloaded: the external directory (readable by the shell) comes first; [appFilesDir] is passed only in system-permission mode (the injection service runs inside the App process),
     * in which case the App internal fallback directory is also accepted (same rule as [fallbackDir]).
     */
    fun shellSources(pkg: String?, arch: String, appFilesDir: File? = null): List<File> =
        listOfNotNull(pkg, "com.taocrypt.micmask").distinct().map { File("/storage/emulated/0/Android/data/$it/files", dirName(arch)) } +
            listOfNotNull(appFilesDir?.let { fallbackDir(it, arch) })

    /**
     * For the injection process: returns the loadable QNN directory (/data/local/tmp/micmask-models/qnn-<version>-<arch>).
     * If missing, copy from the App external directory and verify one by one; returns null if the App never downloaded it or this device is not a known Snapdragon.
     */
    fun shellDir(pkg: String?, root: String = SHELL_ROOT, appFilesDir: File? = null): File? {
        val arch = deviceArch() ?: return null
        val dst = File(root, dirName(arch))
        if (installed(dst, arch)) return dst
        val src = installedDir(shellSources(pkg, arch, appFilesDir), arch) ?: return null
        return runCatching {
            dst.deleteRecursively(); dst.mkdirs()
            for (n in files(arch)) {
                val o = File(dst, n)
                File(src, n).copyTo(o, overwrite = true)
                if (sha256(o) != SHA256[n]) throw SecurityException("$n 复制后校验不符")
                o.setReadable(true, false)
            }
            File(src, MARK).copyTo(File(dst, MARK), overwrite = true)
            L.i("QNN libraries copied from ${src.path} to ${dst.path}")
            dst
        }.onFailure { L.e("QNN library copy failed", it); dst.deleteRecursively() }.getOrNull()
    }
}
