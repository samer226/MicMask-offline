package com.taocrypt.micmask.inject

import java.util.concurrent.atomic.AtomicInteger

/**
 * Automatic bypass of heavy modules on overrun (idea from the PluginHost watchdog of papergray/MicUp: bypass when over budget repeatedly after warm-up; MIT, code written here).
 *
 * Usage: the processing thread calls [feed] once per processed audio segment (processing time of the segment and duration of the audio itself, both in nanoseconds).
 * Time is accumulated per 'window' ([windowNs] of audio per window, so with variable block lengths one small block that happens to hit an inference does not cause a false verdict),
 * the first [warmupWindows] windows are counted but not judged (JIT / page faults / first allocation); afterwards a window whose time exceeds audio duration × [budgetFrac] counts as one overrun,
 * [limit] overrun windows in a row → [bypassed] = true, the caller skips the module from the next segment on and the audio stream is not interrupted; a single window without overrun restarts the count.
 *
 * Threads: [feed] / [rearmIfAsked] are called only on the processing thread; [rearm] may be called on any thread (it only bumps an atomic counter, the processing thread clears and recovers at the start of the next segment).
 * No memory allocation and no locks anywhere. Logs are written by another thread that reads [takeReport] (no string concatenation on the processing thread).
 */
class OverrunGuard(
    val name: String,
    val budgetFrac: Float,
    val limit: Int,
    val warmupWindows: Int,
    val windowNs: Long,
    /** Hysteresis: the consecutive count is cleared only when a window's time is below audio duration × [resetFrac]; between resetFrac and budgetFrac the count stays unchanged. Default = budgetFrac (old behaviour) */
    val resetFrac: Float = budgetFrac,
    /** A window whose time exceeds the audio duration (really too slow, audio drops) counts as [hardWeight] windows at once; default 1 (old behaviour) */
    val hardWeight: Int = 1,
) {
    private val budgetPermille = Math.round(budgetFrac * 1000f).toLong()
    private val resetPermille = Math.round(resetFrac * 1000f).toLong()
    private fun frac(au: Long, pm: Long) = au / 1000L * pm + au % 1000L * pm / 1000L
    @Volatile var bypassed = false; private set
    /** Time / budget / audio duration (nanoseconds) of the window that triggered, for logs */
    @Volatile var tripElapsedNs = 0L; private set
    @Volatile var tripBudgetNs = 0L; private set
    @Volatile var tripAudioNs = 0L; private set
    /** Number of windows judged since the last reset (including warm-up) */
    var windows = 0; private set
    /** Current number of consecutive overrun windows */
    var streak = 0; private set
    private var accElapsed = 0L
    private var accAudio = 0L
    private val rearmReq = AtomicInteger(0)
    private var rearmSeen = 0
    private val reportGen = AtomicInteger(0)
    private val reported = AtomicInteger(0)

    /** Processing thread: record one segment. No longer counted once bypassed. Returns whether this call just triggered the bypass */
    fun feed(elapsedNs: Long, audioNs: Long): Boolean {
        if (bypassed || audioNs <= 0L) return false
        accElapsed += elapsedNs; accAudio += audioNs
        if (accAudio < windowNs) return false
        val el = accElapsed; val au = accAudio
        accElapsed = 0L; accAudio = 0L
        windows++
        if (windows <= warmupWindows) return false
        val budget = frac(au, budgetPermille)
        if (el > budget) {
            streak += if (el > au) hardWeight else 1
            if (streak >= limit) {
                tripElapsedNs = el; tripBudgetNs = budget; tripAudioNs = au
                bypassed = true
                reportGen.incrementAndGet()
                return true
            }
        } else if (el <= frac(au, resetPermille)) streak = 0
        return false
    }

    /** Any thread: request a reset and recovery (the user turned the module on again in the UI) */
    fun rearm() { rearmReq.incrementAndGet() }

    /** Processing thread: call at the start of each segment; recovers if a reset was requested, returns whether it just recovered */
    fun rearmIfAsked(): Boolean {
        val r = rearmReq.get()
        if (r == rearmSeen) return false
        rearmSeen = r
        val was = bypassed
        bypassed = false; streak = 0; windows = 0; accElapsed = 0L; accAudio = 0L
        return was
    }

    /** Log thread: returns true if there is a trigger not yet reported (only once per trigger) */
    fun takeReport(): Boolean {
        val g = reportGen.get(); val r = reported.get()
        return g != r && reported.compareAndSet(r, g)
    }

    fun describeTrip(): String = "module=$name took ${"%.2f".format(tripElapsedNs / 1e6)}ms/${"%.0f".format(tripAudioNs / 1e6)}ms of audio " +
        "budget=${"%.2f".format(tripBudgetNs / 1e6)}ms (${(budgetFrac * 100).toInt()}%), $limit windows in a row too slow"

    companion object {
        /** Sound card chain (10 ms per block): the budget of one heavy module is 35% of the block duration (leaving headroom for the other modules and the write injection), one window = one block */
        const val CARD_FRAC = 0.35f
        const val CARD_LIMIT = 20                   // 20 blocks in a row ≈ 200 ms
        const val CARD_WARMUP = 100                 // first 100 blocks ≈ 1 s are counted, not judged
        const val CARD_WINDOW_NS = 10_000_000L
        /** AI input noise reduction GTCRN (capture thread, variable block length per pull): one window per 100 ms of audio, budget 50% (the capture thread also has to feed the history window / submit blocks) */
        const val GT_FRAC = 0.5f
        const val GT_LIMIT = 5                      // 5 windows in a row ≈ 500 ms
        const val GT_WARMUP = 20                    // first 2 s counted, not judged (first ORT inference / session warm-up)
        const val GT_WINDOW_NS = 100_000_000L

        fun card(name: String) = OverrunGuard(name, CARD_FRAC, CARD_LIMIT, CARD_WARMUP, CARD_WINDOW_NS)
        /**
         * test10: kX Rack (per sample, adds no latency; on a real device test8 took 4–5 ms / 10 ms per block without dropping audio, while test9's 35% budget often bypassed wrongly).
         * Bypass only when audio would really drop: budget = 75% of the block duration (JamesDSP / write injection after kX are normally < 1 ms); a block longer than the block duration itself counts twice;
         * bypass only after a count of 50 in a row (≈ 0.5 s constantly over 75%); hysteresis: cleared only after falling back below 60%, between 60 and 75% the count neither rises nor falls.
         */
        const val KX_FRAC = 0.75f
        const val KX_RESET_FRAC = 0.60f
        const val KX_LIMIT = 50
        fun kx() = OverrunGuard("kX", KX_FRAC, KX_LIMIT, CARD_WARMUP, CARD_WINDOW_NS, resetFrac = KX_RESET_FRAC, hardWeight = 2)
        fun gtcrn() = OverrunGuard("GTCRN", GT_FRAC, GT_LIMIT, GT_WARMUP, GT_WINDOW_NS)

        /** Auto-bypass bits (fxoff= in the injected process status, the UI shows a hint from it) */
        const val BIT_RNNOISE = 1
        const val BIT_EQ15 = 2
        const val BIT_JDSP = 4
        const val BIT_GTCRN = 8
        const val BIT_KX = 16
    }
}
