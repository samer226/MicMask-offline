package com.taocrypt.micmask.inject

import java.util.concurrent.atomic.AtomicInteger

/**
 * Lock-free triple buffer for fixed-length FloatArray parameters (writer thread → audio thread, the newest value overwrites older ones).
 *
 * Three preallocated arrays: the writer owns back, the reader owns front, and the middle one is swapped through an atomic integer (index + 'new data' bit).
 * The writer writes the whole new parameter set into back, then atomically swaps back with middle and sets the bit; the reader checks the bit at the start of a block and swaps middle with front if there is new data.
 * Neither side allocates and the reader takes no lock; what is read is always one complete write (never half new, half old), old values overwritten in between are dropped (only the latest matters).
 *
 * Multiple writer threads (Binder thread pool) exclude each other with synchronized on [publish] — only between writers, the audio thread never touches this lock.
 */
class ParamTripleBuffer(val size: Int) {
    private val bufs = Array(3) { FloatArray(size) }
    /** Low 2 bits = middle index, bit 2 = new data available */
    private val mid = AtomicInteger(1)
    private var back = 0     // only the writer reads and writes it (inside the lock)
    private var front = 2    // only the reader reads and writes it

    /** Writer: publish [src] (remaining items filled with [fill] when shorter than [size]) as the newest parameters */
    @Synchronized fun publish(src: FloatArray, fill: FloatArray? = null) {
        val b = bufs[back]
        val n = minOf(src.size, size)
        System.arraycopy(src, 0, b, 0, n)
        if (n < size) { if (fill != null) System.arraycopy(fill, n, b, n, size - n) else java.util.Arrays.fill(b, n, size, 0f) }
        back = mid.getAndSet(back or DIRTY) and IDX
    }

    /** Reader: copy new parameters into [dst] and return true if there are any; otherwise return false (dst untouched) */
    fun poll(dst: FloatArray): Boolean {
        if (mid.get() and DIRTY == 0) return false
        front = mid.getAndSet(front) and IDX
        System.arraycopy(bufs[front], 0, dst, 0, minOf(size, dst.size))
        return true
    }

    private companion object { const val IDX = 3; const val DIRTY = 4 }
}
