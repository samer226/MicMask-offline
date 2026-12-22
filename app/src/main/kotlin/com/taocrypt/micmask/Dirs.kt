package com.taocrypt.micmask

import java.io.File

/**
 * Shared directory-creation logic (added after the NPU component download ENOENT): File.mkdirs() only returns false on failure, the reason is lost;
 * subdirectories under the external directory Android/data/<package>/files may silently fail to be created after cleaner apps delete them, and only the later file write reports ENOENT.
 */
object Dirs {
    /** Create a directory (java.nio Files.createDirectories); returns null on success, the real reason on failure (exception class name + message) */
    fun mkdirsWhy(dir: File): String? {
        if (dir.isDirectory) return null
        return try {
            java.nio.file.Files.createDirectories(dir.toPath())
            if (dir.isDirectory) null else "createDirectories reported no error, but the folder still doesn't exist"
        } catch (t: Throwable) {
            if (dir.isDirectory) null else "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /**
     * Only for directories the app process reads and writes itself (TTS, voice models: both reading them and sending them to the injection process are done by the app):
     * use the external directory if it can be created; otherwise record why and switch to the internal directory (lookups in both places already accept the internal directory).
     */
    fun extOrInternal(ext: File, internal: File, what: String, log: (String) -> Unit = { L.w(it) }): File {
        val why = mkdirsWhy(ext) ?: return ext
        log("$what: external directory ${ext.path} can't be created ($why), using internal directory ${internal.path}")
        mkdirsWhy(internal)?.let { log("$what: internal directory ${internal.path} can't be created either ($it)") }
        return internal
    }
}

/**
 * The external private directory (getExternalFilesDir, Android/data/com.taocrypt.micmask/files) exists but can't be written:
 * common after clearing data / reinstalling when the directory owner is messed up, or after root / shell processes wrote to it (in the logs qq_pending.txt and the files under tts and models were all EACCES).
 * Checked once at app start: one log line per process; the hint is given only once (stored in prefs), the record is cleared when the directory is writable again, and if it breaks again the hint is shown once more.
 */
object ExtDirCheck {
    private const val KEY = "ext_unwritable_hinted"
    @Volatile private var checked = false

    /** Directory exists and is writable / directory does not exist → null; exists but not writable → reason (exception class name + message) */
    fun unwritable(dir: java.io.File?): String? {
        if (dir == null || !dir.isDirectory) return null
        val probe = java.io.File(dir, ".mm-write-probe")
        return try {
            java.nio.file.Files.write(probe.toPath(), byteArrayOf(1))
            java.nio.file.Files.deleteIfExists(probe.toPath())
            null
        } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }
    }

    /** Checks on the first call in this process; returns the hint text when the user needs to be told (only once), otherwise null. Does disk IO, don't call on the main thread */
    fun onAppStart(ctx: android.content.Context): String? {
        if (checked) return null
        checked = true
        val dir = ctx.getExternalFilesDir(null)
        val why = unwritable(dir)
        val sp = ctx.getSharedPreferences("ext_dir", 0)
        if (why == null) {
            if (sp.getBoolean(KEY, false)) { sp.edit().remove(KEY).apply(); L.i("External data directory writable again: ${dir?.path}") }
            return null
        }
        val first = !sp.getBoolean(KEY, false)
        L.w("External data directory not writable: ${dir?.path} ($why); features that depend on it (QQ pending recordings, TTS text, recordings / output, external model directory) may fail; ${if (first) "user notified" else "already notified earlier, not notifying again"}")
        if (!first) return null
        sp.edit().putBoolean(KEY, true).apply()
        return tr("App 外部数据目录（Android/data/com.taocrypt.micmask）无法写入，部分功能可能失败。可用文件管理器或 root 删除该目录后重启 App")
    }
}
