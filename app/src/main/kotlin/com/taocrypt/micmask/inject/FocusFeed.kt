package com.taocrypt.micmask.inject

/**
 * Voice focus for Basic, sound card and Speech mode: [filter] (AlkoveFocus) answers in uneven portions from its own thread, the live loop needs exactly one block
 * every 10 ms. Hands out blocks once [prime] samples are ready; when they run dry it sends silence and waits again, never the unfiltered microphone.
 * Every dry spell adds delay, which is taken back in the next quiet moment.
 */
class FocusFeed(private val prime: Int, private val filter: (ShortArray) -> ShortArray) {
    private val ring = ShortRing(48000)
    private var primed = false
    private var last = 0
    private var out = ShortArray(0)
    /** In use since the last [reset] */
    var on = false; private set

    fun reset() { ring.clear(); primed = false; last = 0; on = false }

    /** One block in, one block of the same size out (reused by the next call) */
    fun process(x: ShortArray): ShortArray {
        on = true
        val n = x.size
        if (out.size != n) out = ShortArray(n)
        val y = filter(x); ring.write(y, 0, y.size)
        if (ring.size() > prime + SLACK) ring.trimQuietPrefix(prime, ring.size(), n, QUIET)
        if (ring.size() > MAX) ring.trimTo(prime)
        val start = !primed && ring.size() >= maxOf(prime, n)
        if (start) primed = true
        val k = if (primed) ring.read(out, 0, n) else 0
        if (start) for (i in 0 until minOf(FADE, k)) out[i] = (out[i] * i / FADE).toShort()
        if (k > 0) last = out[k - 1].toInt()
        if (k < n) {   // ran dry: ramp to silence instead of a click
            primed = false
            for (i in k until n) out[i] = (last * maxOf(0, FADE - 1 - (i - k)) / FADE).toShort()
            last = 0
        }
        return out
    }

    private companion object {
        const val FADE = 96
        /** The filter delivers 16 ms at a time: only a backlog well above that is worth trimming */
        const val SLACK = 1440
        /** 200 ms of backlog: cut even without a quiet moment */
        const val MAX = 9600
        /** About −60 dBFS */
        const val QUIET = 33
    }
}
