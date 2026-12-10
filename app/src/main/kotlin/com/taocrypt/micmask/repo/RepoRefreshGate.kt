package com.taocrypt.micmask.repo

/**
 * Model repository refresh debounce: no duplicate start while one is in progress; after a manual refresh completes, clicking again within the [cooldownMs] cooldown only shows a hint and sends no request;
 * refreshes after adding / editing / toggling / reordering repositories (FORCE) are not subject to the cooldown and, if one is in progress, are merged into one more refresh after it ends;
 * automatic page top-up pulls (AUTO) only guard against concurrency and are not subject to the cooldown (original behavior kept). Pure Kotlin, time is passed in by the caller.
 */
class RepoRefreshGate(private val cooldownMs: Long = COOLDOWN_MS) {
    enum class Kind { MANUAL, AUTO, FORCE }
    sealed class Decision {
        object Start : Decision()
        object Busy : Decision()
        /** Queued: refresh once more after this one ends */
        object Queued : Decision()
        data class Cooldown(val secondsLeft: Int) : Decision()
    }

    var running = false; private set
    private var lastDone = Long.MIN_VALUE
    private var pending = false

    fun request(now: Long, kind: Kind): Decision {
        if (running) {
            if (kind == Kind.FORCE) { pending = true; return Decision.Queued }
            return Decision.Busy
        }
        if (kind == Kind.MANUAL && lastDone != Long.MIN_VALUE) {
            val left = cooldownMs - (now - lastDone)
            if (left > 0 && now >= lastDone) return Decision.Cooldown(((left + 999) / 1000).toInt())
        }
        running = true
        return Decision.Start
    }

    /** This refresh has ended; returns true if a refresh is queued, and the caller should immediately start another one (FORCE) */
    fun finish(now: Long): Boolean {
        running = false; lastDone = now
        val p = pending; pending = false
        return p
    }

    companion object { const val COOLDOWN_MS = 10_000L }
}
