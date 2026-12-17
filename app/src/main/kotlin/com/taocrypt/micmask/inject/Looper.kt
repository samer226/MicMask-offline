package com.taocrypt.micmask.inject

import kotlin.math.abs

/** Sum of two sounds without hard clipping: linear up to ±0.95, then rounded off */
internal fun softSum(y: Float): Float =
    if (y > 0.95f) 0.95f + (y - 0.95f) / (1f + (y - 0.95f) * 20f) else if (y < -0.95f) -0.95f + (y + 0.95f) / (1f - (y + 0.95f) * 20f) else y

/**
 * Looper and scatter after the Roland E-4: records the changed voice (up to [MAX_S] s), plays it round and round under the live voice, takes
 * overdubs with one step of undo / redo. Scatter cuts the loop into [STEPS] steps and plays them in another order, backwards, repeated or cut short.
 * [command] may come from any thread, [process] runs on the audio thread.
 */
class Looper(private val sr: Int) {
    companion object {
        const val MAX_S = 24
        const val EMPTY = 0; const val REC = 1; const val PLAY = 2; const val DUB = 3; const val STOPPED = 4
        /** [command]: record → play → overdub → play; stop; delete; undo or redo the last overdub; from the beginning; -1 = only ask */
        const val OP_ASK = -1; const val OP_REC = 0; const val OP_STOP = 1; const val OP_CLEAR = 2; const val OP_UNDO = 3; const val OP_RESTART = 4
        const val STEPS = 16
        /** Scatter depth: in this many phases from "no step" to "every step of the pattern" */
        const val DEPTHS = 10

        /**
         * One scatter type, a character per step: which step is heard ([src], hex), backwards ('1' in [rev]), how often it repeats within the step
         * ([rep]) and how much of it sounds, in eighths ([gate]). The manual does not print Roland's own patterns, so these are ours.
         */
        private class Pat(val src: String = "0123456789abcdef", val rev: String = "0000000000000000", val rep: String = "1111111111111111", val gate: String = "8888888888888888")
        private const val ALL = "1111111111111111"
        private val PATS = listOf(
            Pat(src = "0022446688aaccee"), Pat(src = "000044448888cccc"), Pat(src = "0101010189898989"), Pat(src = "0123012389ab89ab"),       // repeats
            Pat(rev = ALL), Pat(rev = "0101010101010101"), Pat(src = "32107654ba98fedc", rev = ALL), Pat(src = "fedcba9876543210", rev = ALL), // backwards
            Pat(gate = "4444444444444444"), Pat(gate = "2222222222222222"), Pat(gate = "8080808080808080"), Pat(gate = "8228228282282282"),    // cut short
            Pat(src = "45670123cdef89ab"), Pat(src = "89abcdef01234567"), Pat(src = "0b26d4819f3e5a7c"),                                       // swapped
            Pat(rep = "2222222222222222"), Pat(rep = "1111222233334444"), Pat(src = "0123456789abcccc", rep = "1111111111112244"),             // rolls
            Pat(src = "00224466dcba9ecc", rev = "0001000111110000", rep = "1112111211112244", gate = "8848884888488888"))                      // everything
        val TYPES = PATS.size
        /** No sample is heard; not next to any real position */
        private const val OFF = -10

        /** Per type: the 1-based order in which its steps change as the depth grows, spread over the loop; 0 = plays as recorded */
        private val RANK = PATS.map { p ->
            val changed = (0 until STEPS).filter { k -> p.src[k].digitToInt(16) != k || p.rev[k] != '0' || p.rep[k] != '1' || p.gate[k] != '8' }
                .sortedBy { Integer.reverse(it) ushr 28 }
            IntArray(STEPS) { changed.indexOf(it) + 1 } to changed.size
        }

        /** Tempo of a loop, between 80 and 160 beats a minute. shortcut: takes the loop for 1, 2, 4, 8 … beats, so one of 3 bars gets a wrong tempo; ask for the number of beats when that matters */
        fun bpm(ms: Int): Float {
            var b = 60000f / ms.coerceAtLeast(100)
            while (b < 80f) b *= 2; while (b >= 160f) b /= 2
            return b
        }
    }

    @Volatile var state = EMPTY; private set
    @Volatile var len = 0; private set
    @Volatile var pos = 0; private set
    /** The last overdub can be taken back ([undone] = it was, and can be put back) */
    @Volatile var canUndo = false; private set
    @Volatile var undone = false; private set
    /** 0 = off, 1..[TYPES] */
    @Volatile var scatter = 0
    @Volatile var depth = DEPTHS

    /** The loop, and how it was before the last overdub (9 MB, only once the looper is used) */
    private val takes = lazy { Array(2) { FloatArray(MAX_S * sr) } }
    private var cur = 0
    private val ops = java.util.concurrent.ConcurrentLinkedQueue<Int>()
    /** Overdub level, ramped over 5 ms so punching in and out leaves no click in the loop */
    private var dub = 0f; private val ramp = 1f / (0.005f * sr)
    /** Every jump in the loop (its seam, scatter, stop, undo) is bridged by letting the old value die away within a few ms */
    private var prev = 0f; private var bridge = 0f; private var lastIdx = OFF; private val fade = kotlin.math.exp(-1f / (0.002f * sr))

    fun command(op: Int) {
        if (op == OP_REC) takes.value   // allocated here, not on the audio thread
        if (op in OP_REC..OP_RESTART) ops.add(op)
    }

    /** New session: the loop holds a (changed) voice, nothing of it stays in memory */
    fun reset() { ops.clear(); exec(OP_CLEAR); prev = 0f; bridge = 0f }

    private fun exec(op: Int) {
        val before = state
        when (op) {
            OP_REC -> when (before) {
                EMPTY -> { pos = 0; state = REC }
                REC -> close(PLAY)
                PLAY -> { takes.value[cur].copyInto(takes.value[1 - cur], 0, 0, len); canUndo = true; undone = false; state = DUB }
                else -> state = PLAY
            }
            OP_STOP -> if (before == REC) close(STOPPED) else if (before != EMPTY) { state = STOPPED; pos = 0 }
            OP_CLEAR -> { if (takes.isInitialized()) takes.value.forEach { it.fill(0f, 0, if (before == REC) pos else len) }; len = 0; pos = 0; state = EMPTY; canUndo = false; undone = false }
            OP_UNDO -> if (canUndo) { cur = 1 - cur; undone = !undone; lastIdx = OFF; dub = 0f; if (before == DUB) state = PLAY }
            OP_RESTART -> if (len > 0) { pos = 0; if (before == STOPPED) state = PLAY }
        }
        if (state != DUB && state != PLAY) dub = 0f
    }

    /** End of the first recording; under 0.1 s it was a slip of the finger */
    private fun close(next: Int) { if (pos < sr / 10) { pos = 0; state = EMPTY } else { len = pos; pos = 0; state = next } }

    private fun start(k: Int) = ((k.toLong() * len + STEPS - 1) / STEPS).toInt()

    /** Which sample of the loop is heard at [pos], [OFF] = silence */
    private fun heard(): Int {
        val t = scatter; if (t !in 1..TYPES) return pos
        val k = (pos.toLong() * STEPS / len).toInt(); val (rank, changed) = RANK[t - 1]
        if (rank[k] == 0 || rank[k] > (changed * depth + DEPTHS - 1) / DEPTHS) return pos
        val p = PATS[t - 1]; val piece = len / STEPS / p.rep[k].digitToInt()
        var o = (pos - start(k)) % piece
        if (o >= piece * p.gate[k].digitToInt() / 8) return OFF
        if (p.rev[k] == '1') o = piece - 1 - o
        return start(p.src[k].digitToInt(16)) + o
    }

    /** Adds the loop to the voice, in place */
    fun process(x: FloatArray, n: Int) {
        while (true) exec(ops.poll() ?: break)
        if (!takes.isInitialized() || (state == EMPTY || state == STOPPED) && prev == 0f) return
        val store = takes.value
        for (i in 0 until n) {
            val s = x[i]; var y = 0f; var idx = OFF
            if (state == REC) {
                store[cur][pos++] = s
                if (pos == MAX_S * sr) close(PLAY)
            } else if (state == PLAY || state == DUB) {
                val a = store[cur]
                idx = heard(); if (idx >= 0) y = a[idx]
                dub = (dub + if (state == DUB) ramp else -ramp).coerceIn(0f, 1f)
                if (dub > 0f) a[pos] += s * dub
                if (++pos == len) pos = 0
            }
            if (abs(idx - lastIdx) != 1 && (idx >= 0 || lastIdx >= 0)) bridge = prev - y
            lastIdx = idx
            bridge = if (abs(bridge) < 1e-5f) 0f else bridge * fade
            prev = y + bridge
            if (prev != 0f) x[i] = softSum(s + prev)
        }
    }
}
