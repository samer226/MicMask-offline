package com.taocrypt.micmask.inject

/**
 * Single-producer single-consumer float ring buffer (lock-free, no allocation): written by the capture thread, read by the injector thread.
 * The reader keeps a small target backlog: when less than a block, the missing part is filled with 0 (returns the number actually read); when the backlog exceeds [maxFill], drop the oldest back to [keepFill].
 */
class FloatSpsc(cap: Int) {
    private val buf = FloatArray(cap)
    private val size = cap
    @Volatile private var w = 0L
    @Volatile private var r = 0L
    /** Writer: drop new data when full (the reader catches up); returns the number written */
    fun write(src: FloatArray, n: Int): Int {
        val wr = w; val free = size - (wr - r).toInt()
        val m = minOf(n, free)
        var p = (wr % size).toInt()
        for (i in 0 until m) { buf[p] = src[i]; p++; if (p == size) p = 0 }
        w = wr + m
        return m
    }
    fun available(): Int = (w - r).toInt()
    /** Reader: read [n] into [dst], fill with 0 if short; returns the number actually read */
    fun read(dst: FloatArray, n: Int, maxFill: Int, keepFill: Int): Int {
        var rd = r
        val av = (w - rd).toInt()
        if (av > maxFill) { rd += (av - keepFill).toLong(); r = rd }
        val m = minOf(n, (w - rd).toInt())
        var p = (rd % size).toInt()
        for (i in 0 until m) { dst[i] = buf[p]; p++; if (p == size) p = 0 }
        for (i in m until n) dst[i] = 0f
        r = rd + m
        return m
    }
    fun clear() { r = w }
}
