package com.taocrypt.micmask

import com.taocrypt.micmask.skin.SkinJson
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * .mvscp preset package (since test12, renamed from .mkx in test13; format in docs/preset-spec.md): a zip containing
 * (the importer still accepts the old .mkx suffix, same zip structure inside; the version key in preset.json is still called "mkx")
 * - preset.json: {"mkx": 1, "app": "MicMask", "preset": <UserPreset v2>}; preset.card.files lists path / sha256 / size of each external file;
 * - files/<path>: external files as they are (kX racks .kxrack, Liveprog scripts).
 * When reading a package: whole package ≤ [MAX_PACKAGE], entries ≤ [MAX_ENTRIES], single file ≤ [MAX_FILE] (counted by actual decompressed bytes, zip headers not trusted);
 * entry names may only be preset.json or safe relative paths under files/ (absolute paths, .., backslashes, drive letters, control characters are rejected = zip slip);
 * every listed file must be in the package with a matching sha256; unlisted entries are ignored. Pure Kotlin, unit testable.
 */
object PresetMkx {
    const val FORMAT = 1
    const val EXT = ".mvscp"
    /** Old suffix (packages exported by test12), still accepted on import */
    const val LEGACY_EXT = ".mkx"
    /** Whether the suffix (without dot, lowercase) is a preset package */
    fun isPackageExt(ext: String) = ext == EXT.drop(1) || ext == LEGACY_EXT.drop(1)
    const val MAX_PACKAGE = 8 shl 20
    const val MAX_FILE = 4 shl 20
    const val MAX_ENTRIES = 32
    /** Share MIME: the system doesn't know .mvscp, so use generic binary (application/zip makes some receivers rename / unzip it as an archive); the file name stays .mvscp */
    const val MIME = "application/octet-stream"

    class MkxError(val key: String, vararg val args: Any) : Exception(key)
    class Unpacked(val preset: UserPreset, val files: Map<String, ByteArray>)

    fun sha256(b: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** File name inside the package: keep only safe characters, use file if empty */
    fun safeName(n: String): String = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N}._ ()-]"), "_").trim('.', ' ', '_').take(80).ifEmpty { "file" }

    /** Path check (zip slip): relative path under files/, no segment may be . / .., no backslash / colon / control characters */
    fun safePath(p: String): Boolean {
        if (p.isEmpty() || p.length > 200 || p.startsWith("/") || p.contains('\\') || p.contains(':') || p.any { it < ' ' }) return false
        val segs = p.split('/')
        return segs.none { it.isEmpty() || it == "." || it == ".." }
    }

    /** Pack: [files] = relative path inside the package (without the files/ prefix) → content; sha256 / size in preset.card.files are recomputed from the actual content */
    fun pack(p: UserPreset, files: Map<String, ByteArray>): ByteArray {
        for (k in files.keys) require(safePath(k)) { "bad path $k" }
        val card = p.card?.let { c -> c.copy(files = c.files.map { f -> files[f.path]?.let { b -> f.copy(sha256 = sha256(b), size = b.size.toLong()) } ?: f }) }
        val doc = linkedMapOf<String, Any?>("mkx" to FORMAT, "app" to "MicMask", "preset" to p.copy(card = card).toMap())
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("preset.json")); z.write(Jc.str(doc).toByteArray()); z.closeEntry()
            for ((k, b) in files) { z.putNextEntry(ZipEntry("files/$k")); z.write(b); z.closeEntry() }
        }
        return bo.toByteArray()
    }

    fun isZip(b: ByteArray) = b.size >= 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()

    fun unpack(bytes: ByteArray): Unpacked {
        if (bytes.size > MAX_PACKAGE) throw MkxError("预设包过大（上限 {0} MB）", MAX_PACKAGE shr 20)
        if (!isZip(bytes)) throw MkxError("不是 .mvscp 预设包")
        var json: ByteArray? = null
        val files = HashMap<String, ByteArray>()
        var n = 0; var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++n > MAX_ENTRIES) throw MkxError("预设包条目过多")
                val name = e.name
                if (e.isDirectory) { if (name != "files/" && !(name.startsWith("files/") && safePath(name.removePrefix("files/").trimEnd('/')))) throw MkxError("预设包里有不安全的路径：{0}", name.take(60)); continue }
                val rel = when {
                    name == "preset.json" -> null
                    name.startsWith("files/") && safePath(name.removePrefix("files/")) -> name.removePrefix("files/")
                    else -> throw MkxError("预设包里有不安全的路径：{0}", name.take(60))
                }
                val bo = ByteArrayOutputStream(); val buf = ByteArray(16384)
                while (true) {
                    val r = z.read(buf); if (r < 0) break
                    bo.write(buf, 0, r); total += r
                    if (bo.size() > MAX_FILE) throw MkxError("预设包里的文件过大（上限 {0} MB）", MAX_FILE shr 20)
                    if (total > MAX_PACKAGE * 2L) throw MkxError("预设包过大（上限 {0} MB）", MAX_PACKAGE shr 20)
                }
                if (rel == null) { if (json != null) throw MkxError("预设包格式不对"); json = bo.toByteArray() }
                else { if (rel in files) throw MkxError("预设包格式不对"); files[rel] = bo.toByteArray() }
            }
        }
        val j = json ?: throw MkxError("预设包里没有 preset.json")
        val doc = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(String(j, Charsets.UTF_8), 24, MAX_FILE)) }.getOrNull() ?: throw MkxError("预设包格式不对")
        val ver = (doc["mkx"] as? Number)?.toInt() ?: throw MkxError("预设包格式不对")
        if (ver > FORMAT) throw MkxError("预设包版本较新（{0}），请先升级 App", ver)
        val p = runCatching { UserPreset.fromMap(com.taocrypt.micmask.skin.J.obj(doc["preset"]) ?: throw IllegalArgumentException()) }.getOrNull() ?: throw MkxError("预设包格式不对")
        val keep = HashMap<String, ByteArray>()
        for (f in p.card?.files.orEmpty()) {
            if (!safePath(f.path)) throw MkxError("预设包里有不安全的路径：{0}", f.path.take(60))
            val b = files[f.path] ?: continue          // not packed: treated as a missing external file
            if (sha256(b) != f.sha256) throw MkxError("外部文件校验失败：{0}", f.name.ifEmpty { f.path })
            keep[f.path] = b
        }
        return Unpacked(p, keep)
    }
}
