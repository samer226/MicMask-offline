package com.taocrypt.micmask

/**
 * Throttle for sliders being dragged (plain logic, tested in A16LiveFixTest): the first value in a window passes at once, of the rest only the latest is kept;
 * [flush] hands it out after the window, [finish] (finger lifted) always gives the final value.
 * Before, the log of the ear monitor volume kept the first value of each second and never the last, which looked as if the final value hadn't arrived.
 */
class LatestThrottle<T : Any>(private val windowMs: Long) {
    private var lastMs = Long.MIN_VALUE
    private var pending: T? = null
    private var last: T? = null

    /** New value: returns the value to handle now (window over), else null (kept for [flush] / [finish]) */
    @Synchronized fun offer(v: T, nowMs: Long): T? {
        if (lastMs == Long.MIN_VALUE || nowMs - lastMs >= windowMs) {
            lastMs = nowMs; pending = null; last = v
            return v
        }
        pending = v
        return null
    }

    /** After the window: the latest value held back (not again if it equals the last one passed); null if there is none */
    @Synchronized fun flush(nowMs: Long): T? {
        val p = pending ?: return null
        if (nowMs - lastMs < windowMs) return null
        pending = null; lastMs = nowMs
        if (p == last) return null
        last = p
        return p
    }

    /** Finger lifted: always the final value [v], whatever the window, and clears the one held back */
    @Synchronized fun finish(v: T, nowMs: Long): T {
        pending = null; lastMs = nowMs; last = v
        return v
    }

    @Synchronized fun hasPending(): Boolean = pending != null
}
