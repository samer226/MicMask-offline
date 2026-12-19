package com.taocrypt.micmask.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.taocrypt.micmask.L
import com.taocrypt.micmask.Prefs
import com.taocrypt.micmask.SoundBoard
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * A folder the user picked once (system file picker, no permission needed): Settings and Presets get a dated backup file each, the newest [KEEP] stay;
 * Recordings gets the sounds and recordings as WAV files next to their details, only new and changed ones are copied and nothing is ever deleted there.
 */
object BackupFolder {
    private const val KEEP = 5
    private const val DAY = 86_400_000L
    const val AUTO = "backup_auto"; const val VOICEPRINT = "backup_vp"
    private val DIRS = mapOf(BackupCodec.SETTINGS to "Settings", BackupCodec.PRESETS to "Presets")
    private const val RECORDINGS = "Recordings"

    /** null = none picked, or the access was withdrawn */
    fun tree(ctx: Context): Uri? = Prefs.main(ctx).getString("backup_tree", null)?.let { Uri.parse(it) }
        ?.takeIf { u -> ctx.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission && it.isReadPermission } }
    fun pick(ctx: Context, u: Uri) {
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        ctx.contentResolver.takePersistableUriPermission(u, rw)
        tree(ctx)?.takeIf { it != u }?.let { old -> runCatching { ctx.contentResolver.releasePersistableUriPermission(old, rw) } }
        Prefs.main(ctx).edit().putString("backup_tree", u.toString()).remove("backup_last").apply()
    }
    fun name(ctx: Context): String = tree(ctx)?.let { DocumentsContract.getTreeDocumentId(it).substringAfterLast(':').ifEmpty { "/" } } ?: ""
    fun last(ctx: Context): Long = Prefs.main(ctx).getLong("backup_last", 0)

    private class Node(val id: String, val name: String, val dir: Boolean, val size: Long, val changed: Long)
    private class Tree(val ctx: Context, val uri: Uri) {
        val cr = ctx.contentResolver; val root: String = DocumentsContract.getTreeDocumentId(uri)
        fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(uri, id)
        fun list(id: String): List<Node> = buildList {
            (cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(uri, id), arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null) ?: throw IOException("folder not readable")).use { c ->
                while (c.moveToNext()) add(Node(c.getString(0), c.getString(1) ?: continue, c.getString(2) == Document.MIME_TYPE_DIR, c.getLong(3), c.getLong(4))) }
        }
        fun dir(parent: String, name: String): String = list(parent).firstOrNull { it.dir && it.name == name }?.id
            ?: DocumentsContract.getDocumentId(DocumentsContract.createDocument(cr, uri(parent), Document.MIME_TYPE_DIR, name) ?: throw IOException("cannot create $name"))
        /** A neutral type, or the provider would add an extension of its own. A half-written new file is removed again */
        fun write(parent: String, name: String, old: Node?, out: (java.io.OutputStream) -> Unit) {
            val u = old?.let { uri(it.id) } ?: DocumentsContract.createDocument(cr, uri(parent), "application/octet-stream", name) ?: throw IOException("cannot create file")
            try { (cr.openOutputStream(u, "wt") ?: throw IOException("openOutputStream null")).use(out) }
            catch (e: Throwable) { if (old == null) runCatching { DocumentsContract.deleteDocument(cr, u) }; throw e }
        }
    }

    class Result(val recordings: Int, val skipped: Int)

    /** Blocking. Throws if the folder cannot be written */
    @Synchronized fun backup(ctx: Context): Result {
        val t = Tree(ctx, tree(ctx) ?: throw IOException("no folder")); val sp = Prefs.main(ctx)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        for ((part, dirName) in DIRS) {
            val d = t.dir(t.root, dirName); val what = BackupManager.What(part == BackupCodec.SETTINGS, part == BackupCodec.PRESETS, false, part == BackupCodec.SETTINGS && sp.getBoolean(VOICEPRINT, false))
            t.write(d, "$PREFIX$part-$stamp.zip", null) { BackupManager.write(ctx, it, what) }
            for (old in obsolete(t.list(d).filter { !it.dir }.map { it.name }, part)) t.list(d).firstOrNull { it.name == old }?.let { runCatching { DocumentsContract.deleteDocument(t.cr, t.uri(it.id)) } }
        }
        var n = 0; var skipped = 0; val rec = t.dir(t.root, RECORDINGS)
        for (g in SoundBoard.dir(ctx).listFiles().orEmpty().filter { it.isDirectory }) {
            val files = g.listFiles().orEmpty().filter { (it.extension == "pcm" || it.extension == "json") && BackupCodec.keepFile("sounds", "${g.name}/${it.name}") }
            if (files.none { it.extension == "pcm" }) continue
            val d = t.dir(rec, g.name); val there = t.list(d).associateBy { it.name }
            for (f in files) { val pcm = f.extension == "pcm"; val name = if (pcm) f.nameWithoutExtension + ".wav" else f.name; val old = there[name]
                if (old != null && old.size == f.length() + (if (pcm) HEADER else 0) && old.changed >= f.lastModified()) { skipped++; continue }
                t.write(d, name, old) { o -> if (pcm) o.write(wavHeader(f.length().toInt(), SoundBoard.SR)); f.inputStream().use { it.copyTo(o) } }; if (pcm) n++ }
        }
        sp.edit().putLong("backup_last", System.currentTimeMillis()).apply()
        L.i("Backup folder: settings and presets saved, $n recordings copied, $skipped files unchanged")
        return Result(n, skipped)
    }

    /** Once a day, when the app is opened */
    fun auto(ctx: Context): Throwable? {
        if (!Prefs.main(ctx).getBoolean(AUTO, false) || System.currentTimeMillis() - last(ctx) in 0 until DAY) return null
        return runCatching { backup(ctx) }.onFailure { L.w("Backup folder: automatic backup failed: ${it.javaClass.simpleName}") }.exceptionOrNull()
    }

    /** The newest backup of [part] (settings or presets) in the folder */
    fun newest(ctx: Context, part: String): Uri? {
        val t = Tree(ctx, tree(ctx) ?: return null); val d = t.list(t.root).firstOrNull { it.dir && it.name == DIRS[part] } ?: return null
        return t.list(d.id).filter { !it.dir && it.name.startsWith("$PREFIX$part-") }.maxByOrNull { it.name }?.let { t.uri(it.id) }
    }

    /** Copies the recordings that are not on this phone back; nothing is overwritten. Returns how many */
    fun restoreRecordings(ctx: Context): Int {
        val t = Tree(ctx, tree(ctx) ?: return 0); val rec = t.list(t.root).firstOrNull { it.dir && it.name == RECORDINGS } ?: return 0
        var n = 0
        for (g in t.list(rec.id).filter { it.dir }) { val files = t.list(g.id); val dir = File(SoundBoard.dir(ctx), SoundBoard.safe(g.name))
            for (f in files.filter { it.name.endsWith(".wav") }) {
                val name = SoundBoard.safe(f.name.removeSuffix(".wav")); val to = File(dir, "$name.pcm"); if (to.exists()) continue
                dir.mkdirs(); val tmp = File(dir, "$name.part")
                val ok = runCatching { t.cr.openInputStream(t.uri(f.id))!!.use { i -> pcmOf(i) && tmp.outputStream().use { i.copyTo(it) } > 0 } }.getOrDefault(false)
                if (!ok || !tmp.renameTo(to)) { tmp.delete(); L.w("Backup folder: a recording could not be read"); continue }
                n++; files.firstOrNull { it.name == f.name.removeSuffix(".wav") + ".json" && it.size in 1..100_000 }?.let { j -> runCatching { t.cr.openInputStream(t.uri(j.id))!!.use { i -> File(dir, "$name.json").outputStream().use { i.copyTo(it) } } } }
            } }
        L.i("Backup folder: $n recordings restored"); return n
    }

    private const val PREFIX = "MicMask-"
    private const val HEADER = 44
    /** Names of the [part]'s backups beyond the newest [KEEP]; other files in the folder are never touched */
    internal fun obsolete(names: List<String>, part: String): List<String> =
        names.filter { Regex("\\Q$PREFIX$part-\\E\\d{8}-\\d{6}\\.zip").matches(it) }.sortedDescending().drop(KEEP)
    /** Header of a mono 16-bit WAV file with [bytes] of sound */
    internal fun wavHeader(bytes: Int, sr: Int): ByteArray = java.nio.ByteBuffer.allocate(HEADER).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(sr); putInt(sr * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(bytes) }.array()
    /** Skips the header of a file [wavHeader] started; false = something else */
    internal fun pcmOf(i: InputStream): Boolean {
        val h = ByteArray(HEADER); var k = 0; while (k < HEADER) { val r = i.read(h, k, HEADER - k); if (r < 0) return false; k += r }
        val want = wavHeader(0, SoundBoard.SR)
        return h.indices.all { it in 4..7 || it >= 40 || h[it] == want[it] }
    }
}
