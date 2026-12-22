package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Model loading: the first time, optimize the .onnx and save it as .ort (ORT format); afterwards load it directly via mmap.
 * Benefit of mmap: weights use the file-mapped pages directly instead of reading the whole file into memory and parsing it, so switching voices / restarting live is faster and uses less memory.
 * The cache lives in .ortcache/ next to the model; the file name carries the original model size + mtime + ORT version, and any change regenerates it;
 * if the mmap load fails, the cache is deleted automatically and it falls back to the original .onnx.
 */
object OrtLoad {
    private const val DIR = ".ortcache"
    // ORT requires both the options and any directly mapped model bytes to outlive their session.
    private class Inputs(val options: OrtSession.SessionOptions, val modelBytes: ByteBuffer?)
    private val keep = java.util.WeakHashMap<OrtSession, Inputs>()

    private fun open(options: OrtSession.SessionOptions, modelBytes: ByteBuffer? = null, create: (OrtSession.SessionOptions) -> OrtSession): OrtSession =
        try {
            create(options).also { session -> synchronized(keep) { keep[session] = Inputs(options, modelBytes) } }
        } catch (t: Throwable) {
            options.close()
            throw t
        }

    internal fun OrtSession.closeOwned() {
        close()
        synchronized(keep) { keep.remove(this) }?.options?.close()
    }

    fun create(env: OrtEnvironment, path: String, mk: () -> OrtSession.SessionOptions) =
        open(mk()) { env.createSession(path, it) }

    private fun ver() = runCatching { OrtEnvironment.getEnvironment().version }.getOrDefault("x").replace(Regex("[^0-9A-Za-z.]"), "")
    private fun cacheOf(f: File) = File(File(f.parentFile, DIR), "${f.name}.${f.length()}.${f.lastModified()}.v${ver()}.ort")

    /** Delete all .ort caches of a model (called when deleting a model, otherwise the cache stays behind occupying space) */
    fun dropCache(f: File) {
        File(f.parentFile, DIR).listFiles()?.filter { it.name.startsWith(f.name + ".") }?.forEach { it.delete() }
    }

    /** mk must return a new SessionOptions every time (config items get added to it here) */
    fun create(env: OrtEnvironment, f: File, mk: () -> OrtSession.SessionOptions): OrtSession {
        val c = cacheOf(f)
        if (c.isFile && c.length() > 0) {
            val t = System.nanoTime()
            val s = runCatching {
                val buf = RandomAccessFile(c, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
                open(mk(), buf) { options ->
                    options.addConfigEntry("session.use_ort_model_bytes_directly", "1")
                    options.addConfigEntry("session.use_ort_model_bytes_for_initializers", "1")
                    env.createSession(buf, options)
                }
            }.onFailure { L.e("ort cache load failed, deleting it and falling back to onnx: ${c.name}", it); c.delete() }.getOrNull()
            if (s != null) { L.i("ort mmap load ${f.name} took ${(System.nanoTime() - t) / 1_000_000}ms"); return s }
        }
        // First time: load normally, and save an .ort on the side
        val t = System.nanoTime()
        val dir = c.parentFile
        val tmp = File(dir, c.name + ".tmp")
        val canSave = runCatching { dir!!.mkdirs(); dir.isDirectory && dir.canWrite() }.getOrDefault(false)
        if (canSave) cleanup(f, dir!!)
        val s = runCatching {
            open(mk()) { options ->
                if (canSave) {
                    options.setOptimizedModelFilePath(tmp.absolutePath)
                    options.addConfigEntry("session.save_model_format", "ORT")
                }
                env.createSession(f.absolutePath, options)
            }
        }.getOrElse {
            tmp.delete()
            // round7 N14: the file itself is broken (truncated / not ONNX): don't print the misleading "save failed" and retry, report a readable "model file corrupt" directly
            if (corrupt(it)) { L.e("ort model file damaged: ${f.name} (${f.length() shr 20}MB)", it); throw IllegalStateException(corruptMsg(f.name), it) }
            // A failed save must not affect use: load once more without saving
            L.e("ort save failed, loading directly ${f.name}", it)
            return try {
                create(env, f.absolutePath, mk)
            } catch (e: Throwable) {
                if (corrupt(e)) throw IllegalStateException(corruptMsg(f.name), e)
                throw e
            }
        }
        if (canSave) { if (tmp.isFile && tmp.length() > 0 && tmp.renameTo(c)) L.i("ort cache generated ${c.name} (${c.length() shr 20}MB)") else tmp.delete() }
        L.i("ort first load ${f.name} took ${(System.nanoTime() - t) / 1_000_000}ms")
        return s
    }

    /** Only a parse failure identifies a corrupt model. An INVALID_GRAPH can be a missing operator. */
    fun corrupt(t: Throwable): Boolean = generateSequence(t) { it.cause }.any { e ->
        val m = e.message.orEmpty(); m.contains("INVALID_PROTOBUF") || m.contains("Protobuf parsing failed") }
    /** Unified corruption message (the app recognizes the file name by the "模型文件损坏：" prefix) */
    fun corruptMsg(name: String) = "Model file damaged: $name, delete it and import it again"

    /** Delete this model's old caches, and caches whose original model no longer exists */
    private fun cleanup(f: File, dir: File) = runCatching {
        val keepName = cacheOf(f).name
        dir.listFiles()?.forEach { x ->
            val base = x.name.substringBefore(".onnx.", "")
            val stale = base.isEmpty() || !File(f.parentFile, "$base.onnx").exists() || (x.name.startsWith(f.name + ".") && x.name != keepName)
            if (stale) x.delete()
        }
    }

    /** Total cache usage (bytes), for display/cleanup in the settings page */
    fun size(modelDir: File) = File(modelDir, DIR).listFiles()?.sumOf { it.length() } ?: 0L
    fun clear(modelDir: File) = File(modelDir, DIR).deleteRecursively()
}
