package com.taocrypt.micmask

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** A committed pair can finish installing after process death. Both weights exist before publication starts. */
internal object PthInstall {
    val suffixes = listOf("_stream_qdq.onnx", "_stream_b50_qdq.onnx")
    private val voiceId = Regex("[\\p{L}\\p{N}_-]+")
    private val active = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, java.util.concurrent.FutureTask<String>>()
    private val conversion = Any()
    private val staleLock = Any()

    fun convertOnce(uri: String, name: String, work: () -> String): String {
        val key = uri to name
        val task = java.util.concurrent.FutureTask { synchronized(conversion) { work() } }
        val existing = active.putIfAbsent(key, task)
        if (existing != null) return awaitNativeWork { existing.get() }
        return try { task.run(); awaitNativeWork { task.get() } } finally { active.remove(key, task) }
    }

    @Synchronized fun publish(dir: File, external: File, staged: File, voice: String) {
        require(voiceId.matches(voice) && staged.parentFile == dir)
        require(suffixes.all { File(staged, voice + it).length() > 0 })
        recover(dir, external)
        File(staged, "voice").writeText(voice)
        Files.move(staged.toPath(), File(dir, ".pth-ready").toPath(), ATOMIC_MOVE)
        recover(dir, external)
    }

    @Synchronized fun recover(dir: File, external: File, log: (String) -> Unit = { L.w(it) },
                             del: (java.nio.file.Path) -> Boolean = Files::deleteIfExists) {
        val ready = File(dir, ".pth-ready")
        if (!ready.isDirectory) return
        val marker = File(ready, "voice")
        if (!marker.exists() && ready.list()?.isEmpty() == true) { Files.delete(ready.toPath()); return }
        // The leftover .pth-ready is incomplete (left by an alpha.3 failure, files already missing, etc.): log one line, discard it entirely and return normally without throwing --
        // otherwise the recover at the start of publish keeps failing, importing any voice afterwards fails too, and startup logs a warning every time (alpha.4 device log)
        val voice = if (marker.isFile) runCatching { marker.readText() }.getOrNull() else null
        if (voice == null || !voiceId.matches(voice)) {
            discard(ready, "voice marker ${if (voice == null) "missing / not readable" else "invalid ($voice)"}", log); return
        }
        val bad = incomplete(dir, ready, voice)
        if (bad != null) { discard(ready, "voice=$voice lacks $bad", log); return }
        for (suffix in suffixes) {
            val name = voice + suffix
            val src = File(ready, name)
            val dst = File(dir, name)
            if (src.isFile) Files.move(src.toPath(), dst.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            check(dst.isFile && dst.length() > 0) { "converted model $name is missing" }
        }
        // The model is already in the internal directory; if an old external copy of the same name cannot be deleted (wrong owner of the external directory, EACCES), just log one line and do not fail the whole install
        for (suffix in suffixes) dropExternal(dir, external, voice + suffix, "pth installation", log, del)
        Files.delete(marker.toPath())
        Files.delete(ready.toPath())
    }

    /**
     * Whether the leftover ready is complete; if incomplete, returns the missing file name (null = complete). The only legal state is: the first few tiers in [suffixes] order have been moved into [dir],
     * and the rest are still in [ready] (process killed midway through recover). A tier that is in neither ready nor internal, or a later tier no longer in ready while an earlier one still is
     * (only one tier left, so this install was incomplete anyway), counts as incomplete and is discarded
     */
    private fun incomplete(dir: File, ready: File, voice: String): String? {
        var moved = true
        for (suffix in suffixes) {
            val name = voice + suffix
            val inReady = File(ready, name).let { it.isFile && it.length() > 0 }
            if (inReady) { moved = false; continue }
            if (!moved) return "$name (this tier is missing in ready, the other one is still there)"
            if (!File(dir, name).let { it.isFile && it.length() > 0 }) return "$name (neither in ready nor in the internal folder)"
        }
        return null
    }

    /** Discard the whole .pth-ready (including leftover files in it); if it cannot be deleted, rename it aside so that later publish can use .pth-ready. Throws only if both fail */
    private fun discard(ready: File, why: String, log: (String) -> Unit) {
        val left = ready.list()?.joinToString(",").orEmpty()
        val gone = ready.deleteRecursively()
        val aside = if (gone) null else File(ready.parentFile, ".pth-stale-${System.nanoTime()}")
        val moved = aside != null && runCatching { Files.move(ready.toPath(), aside.toPath(), ATOMIC_MOVE); true }.getOrDefault(false)
        val tail = if (gone) "" else if (moved) "; the folder can't be deleted, renamed to ${aside?.name}" else "; the folder can be neither deleted nor renamed"
        log("pth installation: an unfinished installation was incomplete, discarded ($why; files left: ${left.ifEmpty { "none" }})$tail")
        check(gone || moved) { "the unfinished installation can't be deleted: ${ready.path}" }
    }

    /** List under the internal directory: old same-name copies that cannot be deleted externally but are still visible (name\tlength\tmodified time). Lookups prefer the internal file for these names */
    const val STALE = ".ext-stale"

    /**
     * After the new file has been written into the internal directory [internal], delete the old same-name copy in the external directory [external].
     * If it cannot be deleted (any exception), just log one line; if the old copy is still visible, record it in [STALE], so ModelStore lookups skip it later and use the internal one.
     */
    fun dropExternal(internal: File, external: File, name: String, what: String, log: (String) -> Unit = { L.w(it) },
                     del: (java.nio.file.Path) -> Boolean = Files::deleteIfExists) {
        val f = File(external, name)
        val err = try { del(f.toPath()); null } catch (e: Exception) { e }
            ?: return
        log("$what: could not delete the old external copy, ignored (the new file in the internal directory wins): ${f.path} (${err.javaClass.simpleName}: ${err.message})")
        val seen = try { f.isFile } catch (_: Exception) { false }
        if (!seen) return
        try {
            synchronized(staleLock) {
                val list = File(internal, STALE)
                val keep = readStale(list).filterKeys { it != name }
                val line = "$name\t${f.length()}\t${f.lastModified()}"
                list.writeText((keep.values + line).joinToString("\n", postfix = "\n"))
            }
        } catch (e: Exception) { log("$what: failed to record the old external copy: ${e.javaClass.simpleName}: ${e.message}") }
    }

    /** Names of files in external that are still "the copy that could not be deleted back then" (length and modified time unchanged); entries whose external file is gone or was replaced are cleaned up along the way */
    fun staleExternal(internal: File, external: File): Set<String> {
        val list = File(internal, STALE)
        if (!list.isFile) return emptySet()
        return try {
            synchronized(staleLock) {
                val all = readStale(list)
                val live = all.filter { (n, line) ->
                    val p = line.split('\t'); val f = File(external, n)
                    p.size == 3 && f.isFile && f.length().toString() == p[1] && f.lastModified().toString() == p[2]
                }
                if (live.size != all.size) {
                    if (live.isEmpty()) list.delete() else list.writeText(live.values.joinToString("\n", postfix = "\n"))
                }
                live.keys
            }
        } catch (_: Exception) { emptySet() }
    }

    private fun readStale(list: File): Map<String, String> =
        if (!list.isFile) emptyMap()
        else list.readLines().filter { it.isNotBlank() }.associateBy { it.substringBefore('\t') }
}
