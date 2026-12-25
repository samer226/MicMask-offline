/*
 * MicMask — GPL-3.0-or-later
 *
 * Writer for "in-process audio supply (module)": the injection service writes the voice-changed 48 kHz mono s16 into /dev/micmask/pcm,
 * and the Zygisk backend inside the target app process takes it directly when the recording is read (no AudioPolicy registered, no injection track built).
 * For the shared-memory layout see tools/magisk-module/native/micmask_shm.h; the JNI is in libmicmask_vocoder (app/src/main/cpp/shm/jni_shm.cpp).
 * The app side (detecting the module, writing the whitelist) also uses the constants here and [writeTargets].
 */
package com.taocrypt.micmask.inject

import java.io.File

object ShmSink {
    const val DIR = "/dev/micmask"
    const val PCM = "$DIR/pcm"
    const val STAT = "$DIR/stat"
    const val TARGETS = "$DIR/targets.txt"
    const val STATUS = "$DIR/status"
    /** Matches sizeof(MmPcm) in micmask_shm.h */
    const val PCM_SIZE = 192128L
    const val TARGET_MS = 40

    @Volatile private var lib: Boolean? = null
    @Volatile var loadError: String? = null; private set

    fun available(): Boolean {
        lib?.let { return it }
        synchronized(this) {
            lib?.let { return it }
            // When the injection service is in a shell process, loadLibrary looks in the APK's native library directory (same as NeonVocoder)
            val ok = runCatching { System.loadLibrary("micmask_vocoder"); true }
                .onFailure { loadError = it.toString() }.getOrDefault(false)
            lib = ok
            return ok
        }
    }

    /** Whether the shared channel file exists (module installed and rebooted) */
    fun present(): Boolean = runCatching { File(PCM).let { it.exists() && it.length() == PCM_SIZE } }.getOrDefault(false)

    /** State written by the module's post-fs-data (selinux=fail means the label was not applied) */
    fun status(): String = runCatching { File(STATUS).readText().trim() }.getOrDefault("")
    /** round11: the module versionCode in status (modules from 2.1.1-alpha.23 on write module_code; old module -> null) */
    fun moduleCode(): Int? = status().lineSequence().firstOrNull { it.startsWith("module_code=") }?.substringAfter('=')?.trim()?.toIntOrNull()
    /** Module version name in status (module=...) */
    fun moduleName(): String = status().lineSequence().firstOrNull { it.startsWith("module=") }?.substringAfter('=')?.trim().orEmpty()
    /** round11: shared stats header "version|build" (old module build=0); empty if unreadable */
    fun statHdr(): String = if (!available()) "" else runCatching { nStatHdr() }.getOrDefault("")

    /** Open the writer; returns null on success */
    fun open(targetMs: Int = TARGET_MS): String? {
        if (!available()) return "loading the native library failed: ${loadError ?: "?"}"
        if (!File(PCM).exists()) return "$PCM doesn't exist (module not installed or phone not rebooted)"
        return runCatching { nOpen(targetMs) }.getOrElse { "opening the shared channel failed: $it" }
    }

    fun close() { if (lib == true) runCatching { nClose() } }
    fun setState(on: Boolean) { if (lib == true) runCatching { nSetState(if (on) 1 else 0) } }
    fun write(pcm: ShortArray, off: Int, n: Int): Boolean = lib == true && runCatching { nWrite(pcm, off, n) }.getOrDefault(false)
    fun beat() { if (lib == true) runCatching { nBeat() } }
    fun target(ms: Int) { if (lib == true) runCatching { nTarget(ms) } }

    /** State of one reader (the target app process) */
    class Consumer(val pkg: String, val pid: Int, val uid: Int, val hookMask: Int, val stage: Int, val error: Int,
                   val lastReadAgoMs: Long, val reads: Long, val underrunMs: Long, val skippedMs: Long, val passthru: Long,
                   val rate: Int, val channels: Int, val alive: Boolean, val smoothed: Long = 0) {
        fun hooks(): String = buildList {
            if (hookMask and 2 != 0) add("AudioRecord")
            if (hookMask and 128 != 0) add("AudioRecord.JNI")
            if (hookMask and 4 != 0) add("AAudio.read")
            if (hookMask and 8 != 0) add("AAudio.cb")
            if (hookMask and 16 != 0) add("OpenSL")
        }.joinToString("+").ifEmpty { "none" } + (if (hookMask and 64 != 0) " (AAudio exclusive mode reduced to shared)" else if (hookMask and 32 != 0) " (the app asked for AAudio exclusive / low latency)" else "") +
            // Module build 6, ByteDance apps (128 = Java recording taken over through JNI, 256 = borrowed the app's own ShadowHook, 512 = still waiting for it)
            (if (hookMask and 256 != 0) " (borrowed the app's own ShadowHook)" else if (hookMask and 512 != 0) " (waiting for the app's own ShadowHook)"
             else if (hookMask and 128 != 0 && hookMask and (2 or 4 or 8 or 16) == 0) " (ByteDance app: only Java recording taken over)" else "")
        fun stageText(): String = when (stage) { 1 -> "mapped"; 2 -> "installing"; 3 -> "hooked"; 4 -> "failed"; else -> "not started" }
        fun line(): String = "$pkg(pid $pid) ${stageText()} hook=${hooks()}" + (if (error != 0) " err=$error" else "") +
            " last read=${if (lastReadAgoMs < 0) "never" else "${lastReadAgoMs}ms ago"} replaced=$reads times short by=${underrunMs}ms skipped=${skippedMs}ms passed through=$passthru smoothed=$smoothed times" +
            (if (rate > 0) " ${rate}Hz/${channels}ch" else "") + (if (!alive) " has ended" else "")
    }

    fun consumers(): List<Consumer> {
        if (lib != true) return emptyList()
        val s = runCatching { nStats() }.getOrDefault("")
        return s.lineSequence().mapNotNull { l ->
            val a = l.split('|'); if (a.size < 14) return@mapNotNull null
            runCatching {
                Consumer(a[0], a[1].toInt(), a[2].toLong().toInt(), a[3].toLong().toInt(), a[4].toInt(), a[5].toLong().toInt(),
                    a[6].toLong(), a[7].toLong(), a[8].toLong(), a[9].toLong(), a[10].toLong(), a[11].toInt(), a[12].toInt(), a[13] == "1", a.getOrNull(14)?.toLongOrNull() ?: 0L)
            }.getOrNull()
        }.toList()
    }

    /** Whitelist normalization: dedupe, keep only valid package names, one per line */
    fun normalize(pkgs: Collection<String>): String = pkgs.map { it.trim() }
        .filter { it.length in 3..220 && it.contains('.') && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '_' } }
        .distinct().sorted().let { l -> if (l.isEmpty()) "" else l.joinToString("\n", postfix = "\n") }

    /** Write the whitelist (written directly by the app process / by the injection service); returns null on success */
    fun writeTargets(text: String): String? = runCatching {
        val f = File(TARGETS)
        if (!f.exists()) return "$TARGETS doesn't exist (module not installed or phone not rebooted)"
        if (f.readText() != text) f.writeText(text)
        null
    }.getOrElse { "writing the allowlist failed: ${it.message}" }

    @JvmStatic private external fun nOpen(targetMs: Int): String?
    @JvmStatic private external fun nClose()
    @JvmStatic private external fun nSetState(on: Int)
    @JvmStatic private external fun nTarget(ms: Int)
    @JvmStatic private external fun nWrite(pcm: ShortArray, off: Int, n: Int): Boolean
    @JvmStatic private external fun nBeat()
    @JvmStatic private external fun nStats(): String
    @JvmStatic private external fun nStatHdr(): String
}
