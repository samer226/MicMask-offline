package com.taocrypt.micmask

/**
 * Pairing rule for a foreground service that "stops soon after it was started" (round5; pure logic, JVM unit tests in FgStopGateTest).
 *
 * Measured on 12-15, vivo V2329A: when MeanVC2 was downloaded without an enabled repository the download code threw at once, and the stopService in finally came before the service's onStartCommand /
 * startForeground; the system then threw ForegroundServiceDidNotStartInTimeException ("startForeground wasn't called after startForegroundService")
 * and the main thread crashed. Every download that failed / ended soon after its start did this.
 * Now: no stopService before the service has called startForeground, only a note "to be stopped"; onStartCommand calls startForeground first and then stopSelf if it finds the note.
 */
class FgStopGate {
    @Volatile private var fg = false
    @Volatile private var pendingStop = false

    /** Call before startForegroundService: a new round */
    @Synchronized fun onStartRequested() { pendingStop = false; fg = false }

    /** Call in the service's onStartCommand after startForeground succeeded: returns true = a stop was already requested, call stopSelf now */
    @Synchronized fun onForeground(): Boolean { fg = true; return pendingStop }

    /** Stop: returns true = the service has called startForeground, stopService may be called directly; false = noted, onStartCommand will stop it */
    @Synchronized fun onStopRequested(): Boolean { pendingStop = true; return fg }

    /** The service was destroyed */
    @Synchronized fun onDestroyed() { fg = false; pendingStop = false }
}
