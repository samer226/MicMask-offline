package com.taocrypt.micmask.backup

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.taocrypt.micmask.BuildConfig
import com.taocrypt.micmask.L
import com.taocrypt.micmask.SoundBoard
import com.taocrypt.micmask.TtsLibrary
import com.taocrypt.micmask.tr
import java.io.File

/**
 * The Android side of Settings → "Backup & Restore": collects / writes back SharedPreferences and user content directories, reads and writes the file chosen via SAF.
 * Packing / unpacking, key filtering and path-traversal checks are all in the pure functions of [BackupCodec] (unit-tested). Purely local, no network.
 *
 * Logs record only counts, byte sizes and version numbers, not key values, file names or other contents.
 */
object BackupManager {

    /** Default file name: MicMask-备份-yyyyMMdd-HHmm.zip (MicMask-Backup-… in the English UI) */
    fun defaultName(now: Long = System.currentTimeMillis()): String =
        tr("MicMask-备份") + "-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date(now)) + ".zip"

    /** User content root directory → local directory */
    fun rootDir(ctx: Context, root: String): File? = when (root) {
        "sounds" -> SoundBoard.dir(ctx)
        "voiceprint" -> File(ctx.filesDir, "voiceprint")
        "tts_library" -> TtsLibrary.dir(ctx)
        else -> null
    }

    private fun listRoot(dir: File): List<Pair<String, File>> {
        if (!dir.isDirectory) return emptyList()
        val base = dir.canonicalFile
        return base.walkTopDown().filter { it.isFile }.mapNotNull { f ->
            val rel = f.canonicalFile.path.removePrefix(base.path + File.separator)
            if (rel == f.canonicalFile.path) null else rel.replace(File.separatorChar, '/') to f
        }.toList()
    }

    class Done(val manifest: BackupCodec.Manifest, val bytes: Long)

    /** What goes into a backup. The voiceprint identifies the user, so it is only in there on request */
    data class What(val settings: Boolean = true, val presets: Boolean = true, val sounds: Boolean = true, val voiceprint: Boolean = false) {
        val parts get() = setOfNotNull(BackupCodec.SETTINGS.takeIf { settings }, BackupCodec.PRESETS.takeIf { presets })
        val roots get() = listOfNotNull("sounds".takeIf { sounds }, "tts_library".takeIf { sounds }, "voiceprint".takeIf { voiceprint })
        val nothing get() = parts.isEmpty() && roots.isEmpty()
    }

    /** Back up to a SAF file (blocking, call on an IO thread). Throws on failure */
    fun backup(ctx: Context, uri: Uri, what: What = What()): Done =
        write(ctx, (runCatching { ctx.contentResolver.openOutputStream(uri, "wt") }.getOrNull() ?: ctx.contentResolver.openOutputStream(uri))
            ?: throw java.io.IOException("openOutputStream null"), what)   // some document providers don't support "wt" (truncate) mode

    internal fun write(ctx: Context, to: java.io.OutputStream, what: What): Done {
        val t0 = System.currentTimeMillis()
        val prefs = BackupCodec.PREF_FILES.associateWith { ctx.getSharedPreferences(it, 0).all }
        val files = what.roots.flatMap { r ->
            val d = rootDir(ctx, r) ?: return@flatMap emptyList()
            listRoot(d).map { (rel, f) -> BackupCodec.FileItem(r, rel, f) }
        }
        val created = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US).format(java.util.Date(t0))
        val counter = CountingOut(to)
        val m = counter.use { o ->
            BackupCodec.pack(o, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), t0, created, prefs, files, what.roots, what.parts)
        }
        L.i("Backup & restore: backup done prefs keys=${m.prefs.values.sum()} files=${m.roots.values.sumOf { it.files }} package size=${counter.n}B elapsed=${System.currentTimeMillis() - t0}ms")
        return Done(m, counter.n)
    }

    private class CountingOut(val o: java.io.OutputStream) : java.io.FilterOutputStream(o) {
        var n = 0L
        override fun write(b: Int) { o.write(b); n++ }
        override fun write(b: ByteArray, off: Int, len: Int) { o.write(b, off, len); n += len }
    }

    private fun stagingDir(ctx: Context) = File(ctx.cacheDir, "backup-restore")

    /** Read a backup file: unpack into a staging directory in the cache and validate (blocking). Throws on failure ([BackupCodec.BadBackup] = not a backup / corrupted backup) */
    fun inspect(ctx: Context, uri: Uri): BackupCodec.Unpacked = inspect(ctx, ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("openInputStream null"))
    private fun inspect(ctx: Context, from: java.io.InputStream): BackupCodec.Unpacked {
        val st = stagingDir(ctx); st.deleteRecursively(); st.mkdirs()
        try {
            val u = from.use { BackupCodec.unpack(it, st) }
            L.i("Backup & restore: read backup format v${u.manifest.formatVersion} from ${u.manifest.appVersionName}(${u.manifest.appVersionCode}) prefs keys=${u.prefs.values.sumOf { it.size }} files=${u.files.values.sumOf { it.size }} ignored entries=${u.ignored}")
            return u
        } catch (e: Throwable) { st.deleteRecursively(); throw e }
    }

    fun discard(ctx: Context) { stagingDir(ctx).deleteRecursively() }

    /** The backup comes from a newer version than this device */
    fun fromNewer(m: BackupCodec.Manifest) = m.appVersionCode > BuildConfig.VERSION_CODE.toLong() || m.formatVersion > BackupCodec.FORMAT_VERSION

    /**
     * Overwrite (blocking):
     *  - prefs: for each file present in the backup, first delete all "backed-up keys" in the local file, then write the keys from the backup; excluded keys (device identifiers etc.) keep the local values.
     *    Local keys with the same name but a different type are skipped (to avoid ClassCastException on read).
     *  - directories: roots listed in the manifest are overwritten as a whole: delete the user files under that local root (excluded items such as preset sound effects are kept), then copy in the staged files.
     */
    fun apply(ctx: Context, u: BackupCodec.Unpacked) {
        val t0 = System.currentTimeMillis()
        var keys = 0; var skipped = 0
        for ((name, map) in u.prefs) {
            val sp = ctx.getSharedPreferences(name, 0)
            val cur = sp.all
            val e = sp.edit()
            for (k in cur.keys) if (BackupCodec.keepPrefKey(name, k) && BackupCodec.partOf(k) in u.manifest.parts) e.remove(k)
            for ((k, v) in map) {
                val old = cur[k]
                if (old != null && !sameType(old, v)) { skipped++; continue }
                when (v) {
                    is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
                    is Float -> e.putFloat(k, v); is Boolean -> e.putBoolean(k, v)
                    is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                    else -> { skipped++; continue }
                }
                keys++
            }
            if (!e.commit()) throw java.io.IOException("prefs commit failed: $name")
        }
        var files = 0
        val roots = (u.manifest.roots.keys + u.files.keys).filter { it in BackupCodec.ROOTS }.distinct()
        for (r in roots) {
            val dst = rootDir(ctx, r) ?: continue
            dst.mkdirs()
            for ((rel, f) in listRoot(dst)) if (BackupCodec.keepFile(r, rel)) f.delete()
            val src = File(u.staging, r)
            for (rel in u.files[r].orEmpty()) {
                val s = File(src, rel); val d = File(dst, rel)
                if (!d.canonicalPath.startsWith(dst.canonicalPath + File.separator)) continue
                d.parentFile?.mkdirs()
                s.copyTo(d, overwrite = true); files++
            }
            // Remove emptied subdirectories (such as a sound-effect group)
            dst.walkBottomUp().filter { it != dst && it.isDirectory && it.list()?.isEmpty() == true }.forEach { it.delete() }
        }
        discard(ctx)
        L.i("Backup & restore: restore done prefs keys=$keys skipped=$skipped files=$files elapsed=${System.currentTimeMillis() - t0}ms")
    }

    // ---------------------------------------------------------------- reset

    /** [sections] = null: every setting. The rest is only deleted if asked for */
    data class Reset(val sections: Set<BackupCodec.Section>? = null, val presets: Boolean = false, val sounds: Boolean = false, val voiceprint: Boolean = false, val models: Boolean = false)

    /** What the last reset replaced, to undo it. Holds user data, so "Erase my voice data" deletes it too */
    fun undoFile(ctx: Context) = File(ctx.filesDir, "reset-undo.zip")

    /** Back to the defaults (blocking); the app has to restart afterwards. Throws, with nothing changed yet, if the backup for undoing it cannot be saved. Models cannot be brought back */
    fun reset(ctx: Context, r: Reset) {
        val tmp = File(ctx.filesDir, "reset-undo.part")
        try {
            write(ctx, tmp.outputStream(), What(true, true, r.sounds, r.voiceprint))
            if (!tmp.renameTo(undoFile(ctx)) && !(undoFile(ctx).delete() && tmp.renameTo(undoFile(ctx)))) throw java.io.IOException("backup not saved")
        } finally { tmp.delete() }
        var keys = 0
        for (name in BackupCodec.PREF_FILES) {
            val sp = ctx.getSharedPreferences(name, 0); val e = sp.edit()
            for (k in sp.all.keys) if (BackupCodec.keepPrefKey(name, k) && if (BackupCodec.partOf(k) == BackupCodec.PRESETS) r.presets
                else r.sections == null || BackupCodec.Section.of(name, k) in r.sections) { e.remove(k); keys++ }
            if (!e.commit()) throw java.io.IOException("prefs commit failed: $name")
        }
        var files = 0
        for (root in What(false, false, r.sounds, r.voiceprint).roots) rootDir(ctx, root)?.let { d ->
            for ((rel, f) in listRoot(d)) if (BackupCodec.keepFile(root, rel) && f.delete()) files++
            d.walkBottomUp().filter { it != d && it.isDirectory && it.list()?.isEmpty() == true }.forEach { it.delete() } }
        if (r.models) for (d in listOfNotNull(ctx.filesDir, ctx.getExternalFilesDir(null))) d.listFiles()?.filter { it.isDirectory && (it.name in setOf("models", "speech", "tts") || it.name.startsWith("qnn-")) }
            ?.forEach { files += com.taocrypt.micmask.deleteContents(it) }
        L.i("Reset: ${r.sections?.joinToString { it.name } ?: "all settings"}, settings=$keys files=$files presets=${r.presets} sounds=${r.sounds} voiceprint=${r.voiceprint} models=${r.models}")
    }

    /** Undo the last reset (blocking); restart afterwards */
    fun undoReset(ctx: Context) { apply(ctx, inspect(ctx, undoFile(ctx).inputStream())); undoFile(ctx).delete() }

    private fun sameType(a: Any, b: Any): Boolean = when (a) {
        is String -> b is String; is Int -> b is Int; is Long -> b is Long; is Float -> b is Float
        is Boolean -> b is Boolean; is Set<*> -> b is Set<*>; else -> false
    }

    /** Restart after restore: end the app's other processes (:ts etc.), reopen the main UI and end the current process, so all settings are re-read from disk */
    fun restart(ctx: Context) {
        L.i("Backup & restore: restarting app")
        val app = ctx.applicationContext
        runCatching {
            app.getSystemService(ActivityManager::class.java)?.runningAppProcesses?.forEach { p ->
                if (p.pid != android.os.Process.myPid() && p.uid == android.os.Process.myUid()) android.os.Process.killProcess(p.pid)
            }
        }
        runCatching {
            val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component
            if (launch != null) app.startActivity(Intent.makeRestartActivityTask(launch))
        }.onFailure { L.w("Backup & restore: failed to reopen main UI: ${it.message}") }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
            Runtime.getRuntime().exit(0)
        }, 300)
    }
}
