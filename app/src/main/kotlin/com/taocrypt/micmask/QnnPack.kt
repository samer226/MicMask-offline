package com.taocrypt.micmask

import java.io.File
import java.security.MessageDigest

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
    /** File name of the official package on Maven Central, which the user imports from local storage */
    const val AAR_NAME = "qnn-runtime-$VERSION.aar"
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

    /** SoC → HTP architecture, from Google LiteRT (supported_soc.csv) and Meta ExecuTorch (qc_schema.py), which agree where both list a chip. SM7635 and SM8735 are in neither and are guesses. Only V75 (8 Gen 3) was verified
     *  on a real device. V68 chips below the 8 series (778G and similar) are left out: the models need half-float arithmetic, and no source confirms it for them */
    /** 2.1.4-alpha.1 (after PR #5): SoC model normalisation — trim, uppercase, strip suffixes like "-AB", then strip a trailing P (SM8650-AB → SM8650) */
    internal fun socKey(soc: String?): String? = soc?.trim()?.uppercase()?.substringBefore('-')?.trim()?.removeSuffix("P")?.takeIf { it.isNotEmpty() }
    fun archOf(soc: String?): String? = when (socKey(soc)) {
        "SM8350" -> "V68"
        "SM8450", "SM8475", "SM7475", "SM7450", "SM7425" -> "V69"
        "SM8550", "SM8635", "SM7675", "SM7635", "SM7435", "SM6450" -> "V73"
        // round10 P2: Snapdragon 7 Gen 3. Based on Google LiteRT supported_soc.csv "Qualcomm,SM7550,v73"; not verified on a real device, a failed trial run falls back to ORT / NEON
        "SM7550" -> "V73"
        "SM8650" -> "V75"
        "SM8750", "SM8735" -> "V79"
        "SM8850", "SM8845" -> "V81"
        else -> null
    }
    fun deviceSoc(): String? = if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MODEL else null
    fun deviceArch(): String? = archOf(deviceSoc())
    fun verified(arch: String) = arch == "V75"

    fun files(arch: String) = listOf("libQnnSystem.so", "libQnnHtp${arch}Stub.so", "libQnnHtpV${arch.removePrefix("V")}Skel.so", "libQnnHtp.so", "libQnnHtpPrepare.so")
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
        if (!dir.isDirectory) return "folder doesn't exist: ${dir.path}"
        for (n in names) {
            val f = File(dir, n)
            if (!f.isFile) return "$n is missing"
            val h = runCatching { sha256(f) }.getOrElse { return "reading $n failed: $it" }
            if (h != hashes[n]) return "$n failed the checksum ($h)"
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
                if (h != SHA256[n]) { part.delete(); throw SecurityException("$n failed the checksum ($h)") }
                val out = File(dir, n); out.delete()
                if (!part.renameTo(out)) { part.delete(); throw java.io.IOException("writing $n failed") }
                out.setReadable(true, false)
            }
        }
        verifyFiles(dir, want)?.let { throw IllegalStateException("The check after the import failed: $it (please make sure it is the official $AAR_NAME)") }
        File(dir, MARK).writeText("qnn-runtime $VERSION $arch\n" + want.joinToString("\n") { "$it ${SHA256[it]}" })
        L.i("QNN import: installed from local $AAR_NAME to ${dir.path}")
        return dir
    }

    // ------------------------------------------------------------ Install directory

    /**
     * The component directory cannot be created (gone=false) or was deleted externally during download (gone=true). This is a local storage problem and switching mirrors will not help: abort the download directly.
     * message is the text for the logs; the UI produces its own translated text from [dir] / [gone].
     */
    class DirUnavailable(val dir: File, val gone: Boolean, val why: String? = null) : IllegalStateException(
        if (gone) "The NPU component folder was deleted during the import: ${dir.path} (possibly by a cleaner app; import it again)"
        else "Couldn't create the NPU component folder: ${dir.path} (possibly deleted by a cleaner app, or no permission; restart the app and try again)")

    /** Directory state (for logs) */
    fun dirState(dir: File, storageState: String) =
        "folder ${dir.path} exists=${dir.isDirectory} parent exists=${dir.parentFile?.isDirectory} external storage=$storageState"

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
            log("QNN import: external folder not available (${e.why}), using the app's internal folder ${fallback.path} instead (only works in system permission mode)")
            val why = mkdirsWhy(fallback)
            if (why != null) { log("QNN import: the internal folder can't be created either ($why)"); throw e }
            return fallback
        }
    }


    fun delete(dir: File) = dir.deleteRecursively()
    /** Delete in both places (external + internal fallback); returns true if everything was removed (or nothing existed) */
    fun deleteAll(dirs: List<File>) = dirs.map { !it.exists() || it.deleteRecursively() }.all { it }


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
                if (sha256(o) != SHA256[n]) throw SecurityException("$n failed the checksum after copying")
                o.setReadable(true, false)
            }
            File(src, MARK).copyTo(File(dst, MARK), overwrite = true)
            L.i("QNN libraries copied from ${src.path} to ${dst.path}")
            dst
        }.onFailure { L.e("QNN library copy failed", it); dst.deleteRecursively() }.getOrNull()
    }
}
