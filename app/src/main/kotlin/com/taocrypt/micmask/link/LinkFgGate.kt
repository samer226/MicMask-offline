package com.taocrypt.micmask.link

/**
 * Start/stop gate for the Link foreground service (alpha.31, fixes ForegroundServiceDidNotStartInTimeException). Pure logic, main thread only.
 *
 * Crash cause (from reading the code + user log crash-1104): opening the app auto-connects → serviceSync(on) → startForegroundService;
 * the peer had not enabled receiving, the connection failed after 7 ms → serviceSync(off) → stopService. stopService landed before the service had called startForeground,
 * so the system killed the process for "startForegroundService without startForeground"; it repeated on every app launch (6 times in 40 s).
 *
 * Rules:
 * - Already in foreground: only send a plain intent to refresh the notification ([Action.REFRESH]), no new startForegroundService.
 * - Requested but not yet in foreground: send nothing (once the service is up it decides from [want] whether to stay or stopSelf).
 * - Stop requested while the service is not yet in foreground: no stopService; it calls stopSelf itself after startForeground ([onForegroundUp] returns [Action.STOP_SELF]).
 * - Stop requested less than [STOP_GRACE_MS] after reaching foreground: postpone the stop until [STOP_GRACE_MS] has passed (cancelled if started again meanwhile), absorbing "connect then drop" jitter.
 * - Short-lived ≥2 times in a row (stopped less than [SHORT_LIVED_MS] after reaching foreground / failed to start): back off the next start by 1 s, 2 s, 4 s … up to 30 s.
 */
class LinkFgGate {
    enum class Action { NONE, START_FG, REFRESH, STOP, STOP_SELF, SCHEDULE }

    companion object {
        const val STOP_GRACE_MS = 1500L
        const val SHORT_LIVED_MS = 3000L
        const val MAX_BACKOFF_MS = 30_000L
        /** If the service has still not come up this long after the request (the system dropped it): allow requesting again */
        const val REQUEST_STALE_MS = 15_000L
    }

    /** Desired state: true = sending/receiving in progress, the service should be in foreground */
    var want = false; private set
    /** startForegroundService called, service has not called startForeground yet */
    var requested = false; private set
    /** Service is in foreground */
    var up = false; private set
    private var upAt = 0L
    private var requestedAt = 0L
    private var lastDownAt = Long.MIN_VALUE / 2
    var shortLived = 0; private set
    /** Time of the next scheduled action (valid for [Action.SCHEDULE]): call [onTimer] when it is due */
    var timerAt = -1L; private set

    fun backoffMs(): Long = if (shortLived < 2) 0L else minOf(MAX_BACKOFF_MS, 1000L shl minOf(shortLived - 2, 5))

    fun onStartRequest(now: Long): Action {
        want = true
        if (up) { timerAt = -1; return Action.REFRESH }
        if (requested && now - requestedAt < REQUEST_STALE_MS) return Action.NONE
        val at = lastDownAt + backoffMs()
        if (now < at) { timerAt = at; return Action.SCHEDULE }
        timerAt = -1
        requested = true; requestedAt = now
        return Action.START_FG
    }

    fun onStopRequest(now: Long): Action {
        want = false
        if (requested && !up) { timerAt = -1; return Action.NONE }
        if (!up) { timerAt = -1; return Action.NONE }
        val at = upAt + STOP_GRACE_MS
        if (now < at) { timerAt = at; return Action.SCHEDULE }
        timerAt = -1
        return Action.STOP
    }

    /** Timer due: decide again from the current [want] */
    fun onTimer(now: Long): Action {
        if (timerAt < 0 || now < timerAt) return Action.NONE
        timerAt = -1
        return if (want) onStartRequest(now) else onStopRequest(now)
    }

    /** Service startForeground succeeded (the first thing in onCreate / onStartCommand) */
    fun onForegroundUp(now: Long): Action {
        val first = !up
        requested = false; up = true
        if (first) upAt = now
        return if (want) Action.NONE else Action.STOP_SELF
    }

    /** startForeground failed for every type: the service will stopSelf; counts as one short life, the next start backs off */
    fun onForegroundFailed(now: Long) {
        requested = false; up = false
        shortLived++
        lastDownAt = now
    }

    /** Service onDestroy. Returns [Action.SCHEDULE] if foreground is still wanted (stopped by the system): start again at [timerAt] */
    fun onDestroyed(now: Long): Action {
        if (up) shortLived = if (now - upAt < SHORT_LIVED_MS) shortLived + 1 else 0
        up = false; requested = false
        lastDownAt = now
        if (!want) { timerAt = -1; return Action.NONE }
        timerAt = now + backoffMs()
        return Action.SCHEDULE
    }
}
