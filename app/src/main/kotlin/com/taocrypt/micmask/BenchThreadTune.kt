package com.taocrypt.micmask

/**
 * Thread tuning for the performance test (non-Dimensity / version-27 scheduling). Since 2.1.1 the result pops up as soon as the main benchmark ends, and thread tuning runs in the background:
 * - [candidates]: the "feature / synthesis" thread groups to try with the selected vocoder (same order as alpha.31);
 * - The instance part is the background tuning state: tapping "Start voice changing" during tuning doesn't fight the benchmark for the injection process; instead it asks tuning to stop,
 *   waits for the group in progress to finish and then starts automatically ([deferStart] → [finish] returns true);
 * - Tuning only sets threads temporarily via MicInjector.liveBench parameters and never changes the global tune parameters, so starting voice changing midway won't run with trial threads.
 */
class BenchThreadTune {
    companion object {
        /** Candidate order since alpha.31 */
        val ORDER: List<Pair<Int, Int>> = listOf(1 to 2, 2 to 2, 1 to 3, 2 to 3, 3 to 3, 3 to 4, 4 to 4, 2 to 4, 4 to 3)

        /** Total threads of both stages not above [thLim]; skips the current setting itself (it is the baseline) */
        fun candidates(thLim: Int, curF: Int, curS: Int): List<Pair<Int, Int>> =
            ORDER.filter { (f, s) -> f + s <= thLim && !(f == curF && s == curS) }

        /** The user changed threads manually during tuning (value in settings differs from when tuning started) → the result doesn't overwrite the user's setting */
        fun userChanged(startF: Int, startS: Int, nowF: Int, nowS: Int): Boolean = startF != nowF || startS != nowS
    }

    private val lock = Any()
    private var active = false
    private var cancelled = false
    private var pendingStart = false

    val isActive: Boolean get() = synchronized(lock) { active }

    /** Start background tuning; returns false if a round is already running */
    fun begin(): Boolean = synchronized(lock) {
        if (active) false else { active = true; cancelled = false; pendingStart = false; true }
    }

    /** The user wants to start voice changing: if tuning → request stop and note "start automatically when done", return true (the caller doesn't start this time); if not tuning return false */
    fun deferStart(): Boolean = synchronized(lock) {
        if (!active) false else { cancelled = true; pendingStart = true; true }
    }

    /** Stop only, no automatic start (e.g. UI destroyed) */
    fun cancel() = synchronized(lock) { if (active) cancelled = true }

    /** Asked by the tuning loop before each group starts */
    fun shouldStop(): Boolean = synchronized(lock) { cancelled }

    /** Tuning thread finished (must be called on normal end / interrupt / error); returns whether a "Start voice changing" must follow */
    fun finish(): Boolean = synchronized(lock) {
        val p = pendingStart
        active = false; cancelled = false; pendingStart = false
        p
    }
}
