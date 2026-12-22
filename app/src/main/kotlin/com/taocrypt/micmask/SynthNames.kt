package com.taocrypt.micmask

import java.io.File

/**
 * "Standard names" of the real-time synthesizers (the names under which the app hands them to the injection process, which doesn't have to know the voice).
 *
 * Since 2.1.4-alpha.9 the prefix is micmask: micmask_stream_{qdq,b50_qdq,fp32,d8,compat}.onnx, micmask_stream_index.bin.
 * It used to be atri48_stream_* (same as the default voice's id atri48). The two are separate now:
 *  - [CANON]: only for names between app ↔ injection process and files in the injection process's folder;
 *  - the default voice's id is still atri48 ([ModelStore.DEFAULT_VOICE]); its files on the phone are still called atri48_stream_*.onnx and aren't renamed.
 * atri48_stream_* left by old versions in the injection process's folder are removed by [pruneLegacy] (the app's model folder doesn't pass through here and isn't affected).
 * Only java.io, no Android dependency (tested directly by JVM unit tests).
 */
object SynthNames {
    /** Prefix of the standard name */
    const val CANON = "micmask"
    /** Old prefix of the standard name (≤ 2.1.4-alpha.8), only to clean up / move old files in the injection process's folder */
    const val LEGACY = "atri48"
    private const val STREAM = "_stream"

    /** Whether it is a (new) standard name of a synthesizer / index */
    fun isCanon(name: String) = name.startsWith(CANON + STREAM)

    /** Standard name → file name of a voice on the phone (micmask_stream_qdq.onnx + voice abc → abc_stream_qdq.onnx) */
    fun voiceFile(voice: String, canonical: String) =
        if (isCanon(canonical)) voice + canonical.removePrefix(CANON) else canonical

    /** File name of a voice (voice id [voice] already split off) → standard name */
    fun canonOf(file: String, voice: String) = CANON + file.removePrefix(voice)

    /** New standard name → old standard name (to move speed test settings and to find old files); other names are returned as they are */
    fun legacyName(name: String) = if (isCanon(name)) LEGACY + name.removePrefix(CANON) else name

    /** Old standard name → new standard name; other names are returned as they are */
    fun fromLegacy(name: String) = if (LEGACY_FILE.matches(name)) CANON + name.removePrefix(LEGACY) else name

    /** Model files with old standard names in the injection process's folder (including .part left by an interrupted copy) */
    val LEGACY_FILE = Regex("^" + LEGACY + "_stream(?:(?:_b50)?_(?:qdq|fp32|d8|compat)\\.onnx|_index\\.bin)(?:\\.part)?$")
    /** Cache entries of models with old standard names: .ortcache/<file name>.<size>…ort, .voccache/<without extension>__… (including NEON splits, the compilation caches of Dimensity .mtk / Snapdragon .qnn and .running markers) */
    private val LEGACY_CACHE = Regex("^" + LEGACY + "_stream(?:_b50)?_(?:qdq|fp32|d8|compat)(?:\\.onnx\\.|__).*")
    private val CACHE_DIRS = listOf(".ortcache", ".voccache")

    /**
     * The new standard name [name] ([size] bytes) arrives, the target folder [dir] doesn't have it yet, but has a file of the same content with the old standard name (synthesizers have one folder per content,
     * so same folder and size = same model) → rename it and go on using it: saves copying 40–80 MB, and the modification time stays (needed to move the speed test settings). Returns whether it was renamed.
     */
    fun adoptLegacy(dir: File, name: String, size: Long): Boolean {
        if (!isCanon(name)) return false
        val dst = File(dir, name)
        if (dst.exists()) return false
        val old = File(dir, legacyName(name))
        return old.isFile && old.length() == size && old.renameTo(dst)
    }

    class Pruned(val files: Int, val bytes: Long, val renamed: Int)

    /**
     * Cleans the injection process's folder [root] (all s_* synthesizer folders with their .ortcache / .voccache, and the caches in the root folder) of files with the old standard name atri48_stream_*,
     * all voices in one pass:
     *  - old-named models in s_* folders: if the new-named file isn't there yet → renamed and kept (other voices needn't be copied again later, and their speed test settings can still be moved); if it is there → deleted;
     *  - .part of interrupted copies and old-named files directly in the root folder → deleted;
     *  - caches of old-named models (.ort, NEON splits, Dimensity / Snapdragon compilation caches with the old prefix in their names) → always deleted, made again under the new name when needed.
     * [inUse] = absolute paths of files in use: these and their caches aren't touched. Can be repeated: once clean there is nothing left to do (all 0).
     */
    fun pruneLegacy(root: File, inUse: Set<String>): Pruned {
        var n = 0; var b = 0L; var mv = 0
        fun kill(f: File) {
            val sz = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
            if (if (f.isDirectory) f.deleteRecursively() else f.delete()) { n++; b += sz }
        }
        val dirs = listOf(root) + (root.listFiles()?.filter { it.isDirectory && it.name.startsWith("s_") } ?: emptyList())
        for (d in dirs) {
            val legacy = d.listFiles()?.filter { it.isFile && LEGACY_FILE.matches(it.name) }.orEmpty()
            // Old-named files in use (shouldn't happen: a new app only sends new names) are kept together with their caches
            val keep = legacy.filter { it.absolutePath in inUse }.map { it.name }
            fun kept(entry: String) = keep.any { k -> entry.startsWith("$k.") || entry.startsWith(k.removeSuffix(".onnx") + "__") }
            for (f in legacy) {
                if (f.absolutePath in inUse) continue
                val dst = File(d, fromLegacy(f.name))
                if (d != root && !f.name.endsWith(".part") && !dst.exists() && f.renameTo(dst)) mv++ else kill(f)
            }
            for (c in CACHE_DIRS) File(d, c).listFiles()?.filter { LEGACY_CACHE.matches(it.name) && !kept(it.name) && it.absolutePath !in inUse }?.forEach(::kill)
        }
        return Pruned(n, b, mv)
    }
}
