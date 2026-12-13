package com.taocrypt.micmask.inject

import kotlin.math.pow

/**
 * Up to three extra voices at fixed intervals (P_HARMONY mix, P_HARM_V1..V3 semitones, 0 = that voice off).
 * Each voice is its own [PitchShifter]; a few cents of detune and different grain sizes keep them from phase-cancelling.
 */
class Harmonizer(private val sr: Int) {
    private val sh = arrayOfNulls<PitchShifter>(3)
    private val ratio = FloatArray(3)
    private var mix = 0f

    val active get() = mix > 0f && ratio.any { it != 0f }

    fun set(mix: Float, v1: Float, v2: Float, v3: Float) {
        this.mix = mix
        floatArrayOf(v1, v2, v3).forEachIndexed { i, st ->
            ratio[i] = if (st == 0f) 0f else 2f.pow((st + DETUNE[i]) / 12f)
            if (ratio[i] != 0f && sh[i] == null) sh[i] = PitchShifter(sr, GRAIN_MS[i])
        }
    }

    fun reset() { for (i in sh.indices) if (sh[i] != null) sh[i] = PitchShifter(sr, GRAIN_MS[i]) }

    fun process(x: FloatArray, n: Int) {
        if (!active) return
        val dry = 1f - 0.3f * mix; val wet = 0.5f * mix
        for (k in 0 until n) {
            val s = x[k]; var h = 0f
            for (i in 0 until 3) { val r = ratio[i]; if (r != 0f) h += sh[i]!!.process(s, r) }
            x[k] = s * dry + h * wet
        }
    }

    private companion object {
        /** Semitones; ±6 cents so a voice an octave away does not lock to the lead */
        val DETUNE = floatArrayOf(0.06f, -0.05f, 0.04f)
        val GRAIN_MS = intArrayOf(37, 43, 47)
    }
}
