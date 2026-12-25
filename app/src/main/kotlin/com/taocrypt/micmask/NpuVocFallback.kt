package com.taocrypt.micmask

/**
 * Seen on MT8796: the Dimensity NPU vocoder's first run failed ("Failed to invoke the compiled model"), the verdict ok=false was written and every later load skipped it;
 * since the setting was "NPU", no NEON candidate was built either, so it stayed on the slow ORT int8 full graph (p50 151 ms).
 * The plain logic of three things (no Android, JVM tests):
 *  - [NpuTrialVerdict]: a "trial run failed" verdict carries the app's versionCode, another version may try once more;
 *  - [NpuVocFallback]: NPU vocoder not usable (not: failed the comparison) → NEON first, the ORT full graph only if NEON can't be built or isn't faster;
 *  - [LiteRtDiag]: picks the native LiteRT / MediaTek error lines out of logcat when a trial run fails.
 */
object NpuTrialVerdict {
    /** "kind" in the verdict file: the trial run (first invoke) failed */
    const val KIND_TRIAL = "trial"

    fun isTrialFail(why: String?, kind: String?): Boolean =
        kind == KIND_TRIAL || (why != null && why.startsWith("trial run failed"))

    /**
     * May an earlier verdict be dropped and tried once more: only for "trial run failed" (not a failed comparison, a graph that couldn't be written, or a crash while compiling),
     * and only if its versionCode differs from the current one (older verdicts have no such field, [storedVer] = -1, that counts as different).
     * If it fails again the new version is written, no more tries within one version.
     */
    fun retry(ok: Boolean?, why: String?, kind: String?, crash: Boolean, storedVer: Long, curVer: Long): Boolean =
        ok == false && !crash && isTrialFail(why, kind) && storedVer != curVer
}

object NpuVocFallback {
    /** Values of MtkVocoder.lastFail(): they mean the NPU vocoder itself can't be used (NEON first); "snr" = failed the comparison, old rules */
    const val SNR = "snr"
    /** Mark in the tier note (benchSummary): set to NPU, NPU vocoder not usable, fell back to NEON / ORT. The latency check looks for it ([LatencyAdvisor.npuVocMissing]) */
    const val NOTE = " (NPU vocoder not usable)"

    fun failed(reason: String?): Boolean = reason != null && reason != SNR

    enum class Choice { NEON, ORT }

    /** NEON measured at [neonMs] (null = not built / trial run failed), ORT full graph at [ortMs] (< 0 = not measured): as in "automatic", NEON only if at least 5% faster */
    fun choose(neonMs: Long?, ortMs: Long): Choice = when {
        neonMs == null || neonMs <= 0 -> Choice.ORT
        ortMs < 0 -> Choice.NEON
        neonMs * 100 < ortMs * 95 -> Choice.NEON
        else -> Choice.ORT
    }
}

object LiteRtDiag {
    private val KEYS = listOf("litert", "tflite", "neuron", "apusys", "apu", "mdla", "npu", "dispatch", "mediatek", "mtk")
    /** At most this many characters per line */
    const val LINE_MAX = 240

    /**
     * Picks native errors out of this process's logcat: lines with a keyword (any case) that aren't the app's own (TAG [ownTag]), the last [max] of them.
     * The app's own lines often contain "NPU" as well; without leaving them out, its own messages would pass for native errors.
     */
    fun pick(lines: List<String>, ownTag: String, max: Int): List<String> =
        lines.asSequence()
            .filter { l -> !l.contains(ownTag) && KEYS.any { l.contains(it, ignoreCase = true) } }
            .map { it.trim().take(LINE_MAX) }
            .filter { it.isNotEmpty() }
            .toList().takeLast(max)

    /** Chain of exceptions: class[status]: message, at most [max] levels; [status] = the status of a LiteRtException (by reflection, null if unreadable) */
    fun chain(e: Throwable, max: Int = 4, status: (Throwable) -> String? = { null }): String =
        generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.take(max).joinToString("; caused by ") { t ->
            t.javaClass.simpleName + (status(t)?.let { "[$it]" } ?: "") + (t.message?.let { ": ${it.take(LINE_MAX)}" } ?: "")
        }
}
