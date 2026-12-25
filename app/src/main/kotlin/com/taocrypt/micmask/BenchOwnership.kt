package com.taocrypt.micmask

/**
 * Who may write a speed test's result (from the original's #29): a late test or calibration never overwrites what the user has chosen since.
 * The selection counter goes up only when the voice changes, the session counter only when voice changing starts or stops; other settings don't make a test stale.
 * Check and write happen under one lock, and changing the voice or starting / stopping takes the same lock, so nothing can slip in between check and write.
 * Only short writes (prefs, state) belong inside the lock, never the test itself.
 */
internal class BenchOwnership {
    data class Stamp(val selection: Long, val session: Long)
    data class Ticket(val stamp: Stamp, val number: Long)

    private val lock = Any()
    private var selection = 0L
    private var session = 0L
    private var number = 0L
    private var active: Ticket? = null

    fun snapshot() = synchronized(lock) { Stamp(selection, session) }
    fun selectionChanged() { synchronized(lock) { selection++ } }
    fun sessionChanged() { synchronized(lock) { session++ } }
    /** Runs under the lock (keeps "voice changed → counter up" together with the screen state) */
    fun <T> locked(block: () -> T): T = synchronized(lock) { block() }

    /** Starts a test: a new ticket, all earlier ones expire */
    fun begin(): Ticket = synchronized(lock) { Ticket(Stamp(selection, session), ++number).also { active = it } }
    fun current(ticket: Ticket): Boolean = synchronized(lock) {
        active == ticket && ticket.number == number && ticket.stamp == Stamp(selection, session)
    }

    /** Runs [write] under the lock and returns true if the ticket is still valid; expired (other voice, other session, newer test) = false, nothing written */
    fun publish(ticket: Ticket, write: () -> Unit): Boolean = synchronized(lock) {
        if (!current(ticket)) return false
        write()
        true
    }

    /** Test summary of live voice changing: written as long as it is the same session (the final summary after switching the voice live belongs to it too) */
    fun publishSession(stamp: Stamp, write: () -> Unit): Boolean = synchronized(lock) {
        if (stamp.session != session) return false
        write()
        true
    }

    /** At the end: clears only its own busy state; false = a newer test has taken over, leave the busy state alone */
    fun finish(ticket: Ticket): Boolean = synchronized(lock) {
        if (active != ticket) return false
        active = null
        true
    }
}
