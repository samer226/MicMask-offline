package com.taocrypt.micmask.inject

import java.nio.ShortBuffer

/**
 * test13: player for the imported backing track (injector thread). The material is 48k mono s16le decoded by the app, mmapped on the shell side as a [ShortBuffer] (no copy, no heap use).
 * Each block [read] outputs the 'undelayed' backing track: the monitor bus plays it at once, the send bus is delayed by [ConsoleMix]'s delay line, so both are sample aligned.
 *
 * Control (Binder thread): [load] switches material (the audio thread picks it up on the next block), [play] / [pause], [seek], [loop], [volume].
 * Play / pause / seek all have a 5 ms ramp, no clicks. The audio thread neither allocates nor locks. Pure Kotlin, run directly by JVM unit tests.
 */
class AccPlayer(private val sr: Int = 48000) {
    @Volatile private var pending: ShortBuffer? = null
    @Volatile private var pendingSet = false
    private var buf: ShortBuffer? = null
    /** Material length (samples), written on load by the Binder side */
    @Volatile var length = 0; private set
    /** Current playback position (samples), written by the audio thread */
    @Volatile var position = 0; private set
    @Volatile var playing = false; private set
    @Volatile var looping = false
    @Volatile var vol = 1f
    @Volatile private var seekTo = -1
    private var fade = 0f
    private val step = 1f / (sr / 200)
    /** Seek: fade out to 0, move the position, fade in */
    private var seekPending = -1

    fun load(b: ShortBuffer?) { length = b?.limit() ?: 0; playing = false; pending = b; pendingSet = true; seekTo = 0 }
    fun play() { if (length > 0) { if (position >= length) seekTo = 0; playing = true } }
    fun pause() { playing = false }
    fun seek(sample: Int) { seekTo = sample.coerceIn(0, maxOf(0, length - 1)) }
    val loaded: Boolean get() = length > 0

    /** Audio thread: read [n] samples into [dst] (-1..1, volume applied). Returns true = this block has backing track */
    fun read(dst: FloatArray, n: Int): Boolean {
        if (pendingSet) { pendingSet = false; buf = pending; pending = null; position = 0; fade = 0f; seekPending = -1 }
        val b = buf
        val sk = seekTo
        if (sk >= 0) { seekTo = -1; if (fade <= 0f || !playing) { position = sk; seekPending = -1 } else seekPending = sk }
        val want = playing && seekPending < 0
        if (b == null || (!want && fade <= 0f)) {
            if (seekPending >= 0) { position = seekPending; seekPending = -1 }
            return false
        }
        val len = b.limit()
        var pos = position
        var f = fade
        val g = vol / 32768f
        for (i in 0 until n) {
            f = if (want) (if (f < 1f) minOf(1f, f + step) else 1f) else maxOf(0f, f - step)
            if (pos >= len) { if (looping && len > 0) pos = 0 else { dst[i] = 0f; if (want) { playing = false }; continue } }
            dst[i] = if (f > 0f) b.get(pos) * g * f else 0f
            pos++
        }
        fade = f
        if (seekPending >= 0 && f <= 0f) { pos = seekPending; seekPending = -1 }
        position = pos
        return true
    }
}
