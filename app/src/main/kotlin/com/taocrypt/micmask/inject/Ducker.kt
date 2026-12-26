package com.taocrypt.micmask.inject

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/**
 * test17: mixing console "Talk-over ducking" —— lowers the backing automatically while talking (sidechain ducking), called per block in the injector process's [ConsoleMix.mix].
 *
 * Sidechain = peak of this block's processed voice (voice channel fader / mute applied: no ducking when the voice is muted). The test is a simple level VAD:
 * a peak above [thresholdDb] counts as talking and is held for [holdMs] (so short pauses between words don't make the backing jump up and down).
 * Target gain: talking = [depthDb] (negative dB), else 0 dB; the actual gain moves to the target with first-order smoothing, using [attackMs] when lowering and [releaseMs] when recovering.
 * Each block returns the 'end-of-block gain'; the caller ramps linearly within the block from the previous block's gain to it (no clicks).
 * Pure Kotlin, no allocation, run directly by JVM unit tests (DuckerTest).
 */
class Ducker(private val sr: Int = 48000) {
    companion object {
        /** Ducking depth range (dB) and default */
        const val DEPTH_MIN = -30f
        const val DEPTH_MAX = -3f
        const val DEPTH_DEFAULT = -12f
        fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
    }

    var thresholdDb = -38f
    var holdMs = 180
    var attackMs = 20f
    var releaseMs = 400f

    /** Current (end of previous block) gain, linear 0..1 */
    var gain = 1f; private set
    private var holdLeft = 0

    /** Whether this block counts as talking (including hold) */
    var speaking = false; private set

    fun reset() { gain = 1f; holdLeft = 0; speaking = false }

    /**
     * One block: [peak] = this block's sidechain peak (linear), [n] = sample count, [on] = switch, [depthDb] = depth ([DEPTH_MIN]..[DEPTH_MAX]).
     * Returns the end-of-block gain. When off it also returns smoothly to 1 (no jump on switching).
     */
    fun step(peak: Float, n: Int, on: Boolean, depthDb: Float): Float {
        val lvl = if (peak <= 1e-9f) -200f else 20f * log10(peak)
        if (on && lvl > thresholdDb) holdLeft = holdMs * sr / 1000
        else if (holdLeft > 0) holdLeft -= n
        speaking = on && holdLeft > 0
        val target = if (speaking) dbToLin(depthDb.coerceIn(DEPTH_MIN, DEPTH_MAX)) else 1f
        val tau = (if (target < gain) attackMs else releaseMs).coerceAtLeast(0.1f) / 1000f
        val k = exp(-n / (tau * sr))
        var g = target + (gain - target) * k
        if (kotlin.math.abs(g - target) < 1e-4f) g = target
        gain = g
        return g
    }
}
