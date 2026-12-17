package com.taocrypt.micmask.inject

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Classic 16-band channel vocoder: the voice's band envelopes shape a chord of synthesizer waves (the robot singer).
 * The voice's band above 5 kHz passes through so consonants stay understandable.
 * [process] takes the carrier root in Hz (the caller decides: the speaker's own output pitch or a fixed note).
 */
class Vocoder(private val sr: Int) {
    private class Bp { var b0 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = -a1 * y + z2; z2 = b2 * x - a2 * y; return y } }
    private fun bp(f: Double, q: Double) = Bp().apply {
        val w = 2 * PI * f / sr; val a = sin(w) / (2 * q); val a0 = 1 + a
        b0 = (a / a0).toFloat(); b2 = (-a / a0).toFloat(); a1 = (-2 * cos(w) / a0).toFloat(); a2 = ((1 - a) / a0).toFloat()
    }

    private val freqs = DoubleArray(BANDS) { 120.0 * (7000.0 / 120.0).pow(it / (BANDS - 1.0)) }
    private val mod = Array(BANDS) { bp(freqs[it], Q) }
    private val car = Array(BANDS) { bp(freqs[it], Q) }
    private val env = FloatArray(BANDS)
    /** Carrier band envelopes: each band is normalised, so the level follows the voice whatever the chord or root */
    private val cenv = FloatArray(BANDS)
    private val envA = 1f - exp(-1f / (0.015f * sr))
    private val hiPass = bp(6500.0, 0.7)
    private val ph = DoubleArray(4)
    private var chord = intArrayOf(0)
    private var mix = 0f
    /** Carrier: 0 saw with a weak fundamental, 1 saw, 2 square, 3 narrow pulse, 4 noise, and everything in between */
    private var wave = 1f
    private var rnd = 22222
    private var root = 110.0

    val active get() = mix > 0f

    fun set(mix: Float, chord: IntArray, wave: Float = 1f) { this.mix = mix; this.chord = chord; this.wave = wave }

    private fun carrier(p: Double): Float {
        val saw = (2 * p - 1).toFloat()
        if (wave < 1f) return saw + (1f - wave) * 0.55f * sin(2 * PI * p).toFloat()
        if (wave == 1f) return saw
        // width 50 % → 10 %, without the offset a narrow pulse would have
        val w = 0.5 - 0.4 * (wave - 2f).coerceIn(0f, 1f); val pulse = ((if (p < w) 1 else -1) - (2 * w - 1)).toFloat()
        if (wave < 2f) return saw + (wave - 1f) * (pulse - saw)
        if (wave <= 3f) return pulse
        rnd = rnd * 1664525 + 1013904223
        return pulse + (wave - 3f) * (rnd / 2147483648f - pulse)
    }

    fun reset() { env.fill(0f); cenv.fill(0f); ph.fill(0.0); for (b in mod + car + hiPass) { b.z1 = 0f; b.z2 = 0f } }

    /** In place; [rootHz] ≤ 0 keeps the previous root (unvoiced moments) */
    fun process(x: FloatArray, n: Int, rootHz: Float) {
        if (!active) return
        if (rootHz > 30f) root = rootHz.toDouble()
        val steps = DoubleArray(chord.size) { root * 2.0.pow(chord[it] / 12.0) / sr }
        val norm = 1f / chord.size
        for (k in 0 until n) {
            val s = x[k]
            var c = 0f
            for (i in chord.indices) { ph[i] += steps[i]; if (ph[i] >= 1.0) ph[i] -= 1.0; c += carrier(ph[i]) }
            c *= norm
            var y = 0f
            for (b in 0 until BANDS) {
                val e = abs(mod[b].run(s)); env[b] += (e - env[b]) * envA
                val cb = car[b].run(c); cenv[b] += (abs(cb) - cenv[b]) * envA
                y += cb * env[b] / (cenv[b] + 0.01f)
            }
            y = y * GAIN + hiPass.run(s) * 0.6f
            x[k] = s * (1f - mix) + y * mix
        }
    }

    private companion object { const val BANDS = 16; const val Q = 6.0; const val GAIN = 1.2f }
}
