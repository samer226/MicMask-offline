package com.taocrypt.micmask

/**
 * Merges and queues "advanced settings changed, load the model again" (plain logic, tested in A16LiveFixTest).
 *
 * Before, every change started an engine-retune thread waiting for engineLock; when the first one hung, all the others hung behind it.
 * Now at most one is running and one is waiting. A waiting request is replaced by a later one (its id / start number becomes the latest),
 * no further threads; the running one isn't interrupted (interrupting an ORT session that is loading isn't safe).
 */
class RetuneQueue {
    /** [spawn] = the caller has to start a worker thread; [superseded] = id of the waiting request it replaces; [busy] = id of the running one */
    data class Request(val id: Long, val spawn: Boolean, val superseded: Long?, val busy: Long?)
    /** What the worker gets once it holds the lock: [id] / [seq] of the latest request, [merged] = requests merged into it (itself included), [queuedNs] = when the first one was queued */
    data class Job(val id: Long, val seq: Long, val merged: Int, val queuedNs: Long)

    private var nextId = 0L
    private var waitId = 0L
    private var waitSeq = 0L
    private var waitCount = 0
    private var waitSinceNs = 0L
    private var runningId = 0L

    @Synchronized fun request(seq: Long, nowNs: Long): Request {
        val id = ++nextId
        val prev = waitId.takeIf { it != 0L }
        if (prev == null) { waitCount = 0; waitSinceNs = nowNs }
        waitId = id; waitSeq = seq; waitCount++
        return Request(id, spawn = prev == null, superseded = prev, busy = runningId.takeIf { it != 0L })
    }

    /** Called by the worker holding the lock: takes the latest waiting request; null if another worker already took it */
    @Synchronized fun begin(): Job? {
        if (waitId == 0L) return null
        val j = Job(waitId, waitSeq, waitCount, waitSinceNs)
        waitId = 0L; waitCount = 0
        runningId = j.id
        return j
    }

    @Synchronized fun end(id: Long) { if (runningId == id) runningId = 0L }

    @Synchronized fun pending(): Boolean = waitId != 0L
    @Synchronized fun running(): Long? = runningId.takeIf { it != 0L }
}
