package com.taocrypt.micmask

/**
 * Judges the end of a recorded preview when the play head stopped short of written (plain logic, tested in A16LiveFixTest).
 *
 * In stream mode the last samples below one mixing period aren't necessarily mixed before stop() (AudioFlinger waits for a full frame),
 * so the head stops a little before written; the stop() in finally then plays them. One report was 672 samples (14 ms) short like this.
 * Only a larger gap (or not everything written) is a real problem.
 */
object PreviewDrain {
    /** Tail allowed: at most one mixing period, [TAIL_MS] */
    const val TAIL_MS = 40

    enum class Verdict { OK, TAIL, SHORT }

    fun judge(head: Long, written: Int, captured: Int, sampleRate: Int): Verdict {
        if (written != captured) return Verdict.SHORT   // not everything written: a real problem
        if (head < 0L) return Verdict.TAIL                // play head unreadable: only note it
        val gap = written - head
        return when {
            gap <= 0L -> Verdict.OK
            gap <= sampleRate.toLong() * TAIL_MS / 1000 -> Verdict.TAIL
            else -> Verdict.SHORT
        }
    }
}
