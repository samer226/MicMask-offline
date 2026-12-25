package com.taocrypt.micmask

/**
 * Steps back from an NPU whose HuBERT / pitch sometimes answers very late (seen on MT6991). Plain logic without Android, for JVM tests.
 *
 * What happens: a block normally takes 45–80 ms, now and then one hangs for about 3 s without an error, several in a row (about 3.2 s apart).
 * Meanwhile the recording ring fills up and speech is dropped. Before, only 3 errors in a row changed to the CPU; a slow answer counted as success.
 * Modelled on the vocoder's stall handling (LiveRvc.noteVocStall):
 *  - slow: one call takes ≥ [slowMs] (block length × [SLOW_FACTOR], at least [SLOW_FLOOR_MS]).
 *  - trigger: ≥ [SLOW_MAX] slow calls within [WINDOW_MS], or together they exceed the budget (time − block length) by ≥ [excessMs]
 *   (a single hang of about 3 s is enough to overflow the 3 s ring, no need to wait for a second one).
 *  - first trigger = [Verdict.PARK]: CPU for this session, the NPU object is kept and tried once more at the next start ([sessionStart]);
 *    second trigger = [Verdict.OFF]: no NPU any more until the model is loaded again (then counting starts over).
 * Not thread-safe: only used on the feature thread (LiveRvc's live-feat).
 */
class NpuSlowGuard {
    enum class Verdict { OK, SLOW, PARK, OFF }

    companion object {
        const val SLOW_FACTOR = 2
        /** Never slow below this, even with very short blocks (normal jitter, GC) */
        const val SLOW_FLOOR_MS = 400L
        const val WINDOW_MS = 30_000L
        const val SLOW_MAX = 2
        /** Lower limit of the summed excess; the larger of this and block length × [EXCESS_BLOCKS] counts */
        const val EXCESS_FLOOR_MS = 2000L
        const val EXCESS_BLOCKS = 4
        /** How often the NPU may be tried again after stepping back (each time at the next start) */
        const val RETRIES = 1

        fun slowMs(blockMs: Int): Long = maxOf(blockMs.toLong() * SLOW_FACTOR, SLOW_FLOOR_MS)
        fun excessMs(blockMs: Int): Long = maxOf(blockMs.toLong() * EXCESS_BLOCKS, EXCESS_FLOOR_MS)
    }

    /** Slow calls in the window: [time ms, ms over budget] */
    private val slow = ArrayDeque<LongArray>()
    var trips = 0; private set
    /** true = stepped back (NPU paused), waiting for the next session */
    var parked = false; private set
    val inWindow: Int get() = slow.size
    val windowExcessMs: Long get() = slow.sumOf { it[1] }
    /** At the last [note] judged slow: number of slow calls in the window and their summed excess (the window is emptied by a trigger, the log reads these) */
    var lastCount = 0; private set
    var lastExcessMs = 0L; private set
    /** No NPU any more in this run (triggered more often than retries are allowed) */
    val off: Boolean get() = trips > RETRIES

    /** Notes the time of one NPU call; [blockMs] = current block length (the budget). Returns the verdict for this call */
    fun note(ms: Long, blockMs: Int, nowMs: Long): Verdict {
        if (blockMs <= 0 || ms < slowMs(blockMs)) return Verdict.OK
        while (slow.isNotEmpty() && nowMs - slow.first()[0] > WINDOW_MS) slow.removeFirst()
        slow.addLast(longArrayOf(nowMs, (ms - blockMs).coerceAtLeast(0)))
        lastCount = slow.size; lastExcessMs = windowExcessMs
        if (slow.size < SLOW_MAX && windowExcessMs < excessMs(blockMs)) return Verdict.SLOW
        slow.clear()
        trips++
        return if (trips <= RETRIES) { parked = true; Verdict.PARK } else { parked = false; Verdict.OFF }
    }

    /** New voice changing session: true once if it had stepped back and may try again (the caller brings the NPU back) */
    fun sessionStart(): Boolean {
        slow.clear()
        if (!parked) return false
        parked = false
        return true
    }

    /** The paused NPU object was dropped (other dimension / switched off): don't wait for a retry any more, the count stays */
    fun drop() { slow.clear(); parked = false }

    /** A new NPU model (loaded again / other dimension): count from zero */
    fun reset() { slow.clear(); trips = 0; parked = false }
}
