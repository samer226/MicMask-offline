package com.taocrypt.micmask.skin

import android.content.Context
import com.taocrypt.micmask.L
import java.io.File

/**
 * Imported .mkxs skins: filesDir/skins/<id>/ holds the files extracted after validation, filesDir/skins/<id>.mkxs is the original package (for sharing).
 * The built-in default skin (assets/skins/default.mkxs, id = micmask.default) is not written to disk and cannot be overwritten or deleted.
 * The selected skin is stored in Prefs "skin_cur" (empty = default); "Low power: show first frame of animated backgrounds" is stored in "skin_lowpower".
 */
class SkinStore(private val ctx: Context) {
    class Info(val id: String, val name: String, val author: String, val builtin: Boolean)
    /** A loaded skin: validation result + file directory (null for the built-in default skin, resources are read from [mem]) */
    class Loaded(val r: SkinPackage.Result, val dir: File?, val mem: Map<String, ByteArray>) {
        val id get() = r.manifest.id
        fun bytes(path: String): ByteArray? = mem[path] ?: dir?.let { d -> File(d, path).takeIf { it.isFile && it.canonicalPath.startsWith(d.canonicalPath + File.separator) }?.readBytes() }
        fun file(path: String): File? = dir?.let { d -> File(d, path).takeIf { it.isFile && it.canonicalPath.startsWith(d.canonicalPath + File.separator) } }
    }

    private val root = File(ctx.filesDir, "skins")
    private val prefs = com.taocrypt.micmask.Prefs.main(ctx)

    var current: String
        get() = prefs.getString("skin_cur", "").orEmpty()
        set(v) { prefs.edit().putString("skin_cur", v).apply() }
    var lowPower: Boolean
        get() = prefs.getBoolean("skin_lowpower", false)
        set(v) { prefs.edit().putBoolean("skin_lowpower", v).apply() }

    fun list(): List<Info> {
        val l = arrayListOf(Info(DEFAULT_ID, "MicMask", "MicMask", true))
        root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.sortedBy { it.name }?.forEach { d ->
            val m = runCatching { SkinManifest.parse(SkinJson.parse(File(d, "manifest.json").readText()), d.walkTopDown().filter { it.isFile }.map { it.relativeTo(d).path }.toSet()) }.getOrNull()
            if (m != null) l += Info(m.id, m.name, m.author, false)
        }
        return l
    }

    /** Read the current skin; fall back to the default if broken / deleted */
    fun load(id: String = current): Loaded {
        if (id.isNotEmpty() && id != DEFAULT_ID) {
            val pkg = File(root, "$id$EXT")
            val dir = File(root, id)
            val r = runCatching { if (pkg.isFile && dir.isDirectory) SkinPackage.read(pkg.readBytes()) else null }.onFailure { L.w("Skin $id failed to load, using the default skin: ${it.message}") }.getOrNull()
            if (r != null) return Loaded(r, dir, emptyMap())
        }
        return builtin(ctx)
    }

    /**
     * Import a .mkxs: whole-package validation (see [SkinPackage.read]), on success extract to a temporary directory then rename to skins/<id>/, the original package is saved as skins/<id>.mkxs. Returns the skin id.
     * Throws [SkinError] on validation failure (the UI shows tr(key, args)).
     */
    fun import(bytes: ByteArray): String {
        root.mkdirs()
        val tmp = File(root, ".tmp-" + System.nanoTime()); tmp.mkdirs()
        try {
            val r = SkinPackage.read(bytes) { name, data -> File(tmp, name).apply { parentFile?.mkdirs() }.writeBytes(data) }
            val id = r.manifest.id
            if (id == DEFAULT_ID) throw SkinError("不能覆盖内置默认皮肤")
            val dir = File(root, id)
            dir.deleteRecursively()
            if (!tmp.renameTo(dir)) throw SkinError("保存皮肤失败")
            File(root, "$id$EXT").writeBytes(bytes)
            current = id
            return id
        } finally { tmp.deleteRecursively() }
    }

    /** Bytes of the original skin package (used by 'duplicate and edit' in the editor); the built-in default skin is read from assets */
    fun packageBytes(id: String): ByteArray? =
        if (id.isEmpty() || id == DEFAULT_ID) ctx.assets.open(ASSET).use { it.readBytes() } else File(root, "$id$EXT").takeIf { it.isFile }?.readBytes()
    /** Existing skin ids (to avoid duplicates when the editor picks a new id) */
    fun ids(): Set<String> = list().map { it.id }.toSet()

    fun delete(id: String) {
        if (id == DEFAULT_ID || id.isEmpty() || id.contains('/') || id.startsWith(".")) return
        File(root, id).deleteRecursively(); File(root, "$id$EXT").delete()
        if (current == id) current = ""
    }

    /** For sharing: copy the original package to cache/skinshare/<name>.mkxs (FileProvider path), returns the file */
    fun shareFile(id: String): File? {
        val src = if (id == DEFAULT_ID || id.isEmpty()) null else File(root, "$id$EXT").takeIf { it.isFile }
        val d = File(ctx.cacheDir, "skinshare").apply { deleteRecursively(); mkdirs() }
        val out = File(d, (if (src == null) "micmask-default" else id).replace(Regex("[^A-Za-z0-9._-]"), "_") + EXT)
        if (src != null) src.copyTo(out, true) else ctx.assets.open(ASSET).use { i -> out.outputStream().use { i.copyTo(it) } }
        return out
    }

    /** test12 batch share: copy several original packages to cache/skinshare/ (numbered if duplicated), returns the files */
    fun shareFiles(ids: List<String>): List<File> {
        val d = File(ctx.cacheDir, "skinshare").apply { deleteRecursively(); mkdirs() }
        val used = HashSet<String>()
        return ids.mapNotNull { id ->
            val src = if (id == DEFAULT_ID || id.isEmpty()) null else (File(root, "$id$EXT").takeIf { it.isFile } ?: return@mapNotNull null)
            val base = (if (src == null) "micmask-default" else id).replace(Regex("[^A-Za-z0-9._-]"), "_")
            var n = base; var k = 2; while (!used.add(n)) n = "$base-${k++}"
            val out = File(d, n + EXT)
            if (src != null) src.copyTo(out, true) else ctx.assets.open(ASSET).use { i -> out.outputStream().use { i.copyTo(it) } }
            out
        }
    }

    companion object {
        const val EXT = SkinPackage.EXT
        const val DEFAULT_ID = "micmask.default"
        const val ASSET = "skins/default.mkxs"
        /** MIME for sharing / export (systems usually do not know .mkxs, the file name keeps .mkxs) */
        const val SHARE_MIME = "application/zip"
        /** Import filter: the system file picker mostly reports .mkxs as zip or octet-stream */
        val PICK_MIME = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")

        @Volatile private var builtinCache: Loaded? = null
        fun builtin(ctx: Context): Loaded = builtinCache ?: synchronized(this) {
            builtinCache ?: run {
                val bytes = ctx.assets.open(ASSET).use { it.readBytes() }
                val mem = HashMap<String, ByteArray>()
                Loaded(SkinPackage.read(bytes) { n, d -> mem[n] = d }, null, mem).also { builtinCache = it }
            }
        }
    }
}
