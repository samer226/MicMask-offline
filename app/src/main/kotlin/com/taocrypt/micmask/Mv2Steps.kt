package com.taocrypt.micmask

/**
 * How many refinement steps a cloned voice (MeanVC2) gets for every 120 ms piece: 3 sound best, each step less saves computing time. [choice] 1–3 = fixed by the user, 0 = automatic: one step less before
 * the sound breaks up, one more after a calm minute with room for it. [done] is called by the inference thread only.
 */
internal class Mv2Steps {
    companion object {
        const val MAX = 3
        private const val PIECE = MeanVc2Live.BLOCK_MS
        /** A calm minute, counted in pieces */
        const val CALM = 60_000 / PIECE

        /** The most steps that leave a fifth of the time free. [cost] = ms per piece with 3, 2 and 1 steps */
        fun fitting(cost: LongArray) = cost.indexOfFirst { it * 10 <= PIECE * 8 }.let { if (it < 0) 1 else MAX - it }
    }

    @Volatile var choice = 0
    /** Falls behind again and again although no step is left to save */
    @Volatile var slow = false; private set
    @Volatile private var auto = MAX
    val now get() = choice.takeIf { it in 1..MAX } ?: auto

    private var last = 0; private var cap = MAX; private var sinceClimb = CALM
    /** How far the sound is behind (ms), and the pieces that made it so: one slow piece alone changes nothing */
    private var late = 0L; private var overs = 0
    private var hits = 0; private var work = 0L; private var pieces = 0

    private fun clear() { last = choice; late = 0; overs = 0; hits = 0; work = 0; pieces = 0; slow = false }

    /** A new session: starts with what the last one ended with, or with [level] */
    fun begin(level: Int = auto) { auto = level; cap = MAX; sinceClimb = CALM; clear() }

    /** [made] pieces took [ms]. Returns the steps for the next one */
    fun done(ms: Long, made: Int): Int {
        if (choice != last) clear()
        late = (late + ms - PIECE * made).coerceAtLeast(0)
        if (late == 0L) overs = 0 else if (ms > PIECE * made) overs++
        work += ms; pieces += made; sinceClimb += made
        if (late > PIECE && overs >= 2) {
            overs = 0; work = 0; pieces = 0
            if (choice == 0 && auto > 1) { if (sinceClimb < CALM) cap = auto - 1; auto-- }   // a climb that failed isn't tried again in this session
            else { late = 0; if (++hits >= 3) slow = true }
        } else if (pieces >= CALM) {
            if (choice == 0 && auto < cap && work * (auto + 1) * 100 < PIECE * 75L * pieces * auto) { auto++; sinceClimb = 0 }
            work = 0; pieces = 0; hits = 0; slow = false
        }
        return now
    }
}
