package com.taocrypt.micmask.inject

/**
 * 2.1.4-alpha.2: pure rules for before/after the target opens the mic, the Bluetooth call link, and the target window summary (no Android API, no tr() calls, JVM unit tests).
 * The log text is assembled by InjectorService; this file only does the decisions and numbers.
 */
object TargetOpenRules {
    /** Hidden UIDs retain the old compatibility fallback; known system clients are not app targets. */
    fun countRecording(uid: Int, all: Boolean, targets: IntArray, caller: Int, self: Int,
                       recorder: Int, telephony: Boolean): Boolean =
        uid != self && uid != recorder && !(uid == caller && uid >= 0) && !telephony &&
            (uid < 0 || (uid >= 10000 && (all || uid in targets)))

    // ---- A1: target mic opened and immediately muted -> go straight to mute handling, don't wait for the per-second count to reach 2 s
    /** If the local capture is muted by the system within this time after the target opens the mic (capture count 0 -> >=1), it counts as "muted on open" */
    const val SIL_FAST_WINDOW_MS = 2000L
    /** Interval for an extra check of the local mute state inside the open window (normally checked once per 1 s) */
    const val SIL_FAST_POLL_MS = 100L
    /** No fast path within this time after the last capture rebuild (any reason, including watchdog read errors), to avoid stacking with the watchdog / other rebuilds */
    const val SIL_FAST_REBUILD_GAP_MS = 1000L

    /** Whether to handle it immediately as "muted by the system for 2 s". [openAgeMs] = time since the target opened the mic; [sinceRebuildMs] = time since the last capture rebuild (pass a very large number if never rebuilt) */
    fun fastSilence(openAgeMs: Long, silenced: Boolean, sinceRebuildMs: Long): Boolean =
        silenced && openAgeMs in 0..SIL_FAST_WINDOW_MS && sinceRebuildMs >= SIL_FAST_REBUILD_GAP_MS

    // ---- A2: trim the old backlog when the target opens the mic
    /** Use the more aggressive policy only if the output was all silence for this long before the mic opened */
    const val QUIET_BEFORE_MS = 1000L
    /** Lower bound of the aggressive policy (ms) */
    const val QUIET_KEEP_MIN_MS = 150
    /** Underrun within this time after aggressive trimming -> this voice-changing session reverts to the original policy (weak-device protection) */
    const val QUIET_GUARD_MS = 2000L

    /** Where the aggressive policy pulls the last 1 s valley to: half of the prebuffer, and not below [QUIET_KEEP_MIN_MS] */
    fun quietTarget(prime: Int, sr: Int): Int = maxOf(sr * QUIET_KEEP_MIN_MS / 1000, prime / 2)

    /**
     * How many samples to keep after trimming at mic open (>= obNow = no trim).
     * Original policy: pull the valley back to the prebuffer, keeping at least prebuffer + margin; aggressive policy ([quietOk]: the output was all silence for the last 1 s before the mic opened, and it was not disabled by weak-device protection this time):
     * pull the valley to [quietTarget], taking whichever of the two keeps fewer. [valley] < 0 (no full 1 s of statistics yet) means no trim.
     */
    fun openKeep(obNow: Int, valley: Int, prime: Int, trimJit: Int, sr: Int, quietOk: Boolean): Int {
        if (valley < 0) return obNow
        val normal = maxOf(prime + trimJit, obNow - (valley - prime))
        if (!quietOk) return normal
        val t = quietTarget(prime, sr)
        return minOf(normal, maxOf(t, obNow - (valley - t)))
    }

    // ---- B2: the Bluetooth mic holds the call link only while the target records
    /** Release the call link this long after the target stops recording (avoids frequent toggling with push-to-talk) */
    const val BT_IDLE_RELEASE_MS = 3000L
    /** Re-opening the call link after the target opens the mic: the communication device is already Bluetooth and this long has passed before switching capture to the Bluetooth mic (SCO setup takes 0.3-1 s, during which the built-in mic fills in) */
    const val BT_READY_MIN_MS = 500L
    /** Wait at most this long; at the deadline switch over regardless of the communication device state (the Bluetooth-mic all-zero check is the fallback afterwards) */
    const val BT_READY_MAX_MS = 1500L

    fun btShouldPark(lazy: Boolean, btSelected: Boolean, fellBack: Boolean, recCount: Int, idleMs: Long, parked: Boolean): Boolean =
        lazy && btSelected && !fellBack && !parked && recCount == 0 && idleMs >= BT_IDLE_RELEASE_MS

    fun btSwitchNow(elapsedMs: Long, commIsBt: Boolean): Boolean =
        (commIsBt && elapsedMs >= BT_READY_MIN_MS) || elapsedMs >= BT_READY_MAX_MS
}

/** 2.1.4-alpha.2 (Kuaishou word-skipping swallow F1): statistics of one target capture window (target capture count >=1 -> 0) */
data class TargetWindow(
    val pkg: String,
    val durMs: Long,
    /** Inference blocks (excluding blocks skipped as silence) */
    val blocks: Long,
    val drops: Long,
    val gated: Long,
    val under: Long,
    val featP50: Long,
    val synP50: Long,
    val blockMs: Int,
    /** Median over the window of the per-second sampled big-core current frequency (highest across big cores), MHz; -1 = unreadable */
    val bigMhz: Int,
    /** Same as above / cpuinfo_max_freq, median; < 0 = unreadable */
    val bigRatio: Float,
    val fg: String,
    val sched27: Boolean,
) {
    val dropPct: Int get() = if (blocks + drops <= 0) 0 else (drops * 100 / (blocks + drops)).toInt()
}

/**
 * Records per target app whether the latest window had "many dropped blocks and was throttled", for the status line / "Latency too high?".
 * Rule: dropped blocks >= [MIN_DROPS] and drop rate >= [SLOW_DROP_PCT]%, and the median current big-core frequency <= [SLOW_FREQ_RATIO] of peak.
 * A later window of the same app with drop rate < [CLEAR_DROP_PCT]% (and enough inference blocks) clears the hint. Thread-safe.
 */
class SlowAppTracker {
    companion object {
        const val MIN_DROPS = 3L
        const val SLOW_DROP_PCT = 20
        const val SLOW_FREQ_RATIO = 0.5f
        const val CLEAR_DROP_PCT = 10
        const val CLEAR_MIN_BLOCKS = 6L

        fun slow(w: TargetWindow): Boolean =
            w.drops >= MIN_DROPS && w.dropPct >= SLOW_DROP_PCT && w.bigRatio >= 0f && w.bigRatio <= SLOW_FREQ_RATIO

        fun clean(w: TargetWindow): Boolean = w.blocks >= CLEAR_MIN_BLOCKS && w.dropPct < CLEAR_DROP_PCT

        /** Median (empty = -1) */
        fun median(v: List<Int>): Int = if (v.isEmpty()) -1 else v.sorted()[v.size / 2]
        fun medianF(v: List<Float>): Float = if (v.isEmpty()) -1f else v.sorted()[v.size / 2]
        /** Most frequent (empty = "?") */
        fun mode(v: List<String>): String = v.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "?"
    }

    private val slowPkgs = LinkedHashMap<String, TargetWindow>()

    /** Record one window; returns this verdict (true = hint active) */
    @Synchronized fun update(w: TargetWindow): Boolean {
        if (w.pkg.isEmpty()) return false
        return when {
            slow(w) -> { slowPkgs.remove(w.pkg); slowPkgs[w.pkg] = w; true }
            clean(w) -> { slowPkgs.remove(w.pkg); false }
            else -> w.pkg in slowPkgs
        }
    }

    /** App most recently judged "many dropped blocks and throttled" (none = null) */
    @Synchronized fun latest(): TargetWindow? = slowPkgs.values.lastOrNull()

    @Synchronized fun clear() = slowPkgs.clear()

    /** Value of the status field slow=: package name,drop rate,big-core MHz,frequency ratio %,27 scheduling (1/0); empty if none */
    @Synchronized fun statusValue(): String = latest()?.let {
        "${it.pkg},${it.dropPct},${it.bigMhz},${if (it.bigRatio < 0f) -1 else (it.bigRatio * 100).toInt()},${if (it.sched27) 1 else 0}"
    } ?: ""
}
