package com.taocrypt.micmask

import kotlin.math.log10

internal fun vocoderSamples(frames: Int, perFrame: Int): Int {
    require(frames > 0 && perFrame > 0)
    return Math.multiplyExact(frames, perFrame)
}

/**
 * Checks a vocoder's whole waveform (only when a vocoder is set up, never per block):
 * not shorter than [expected]; up to [slack] extra (samples of one frame) are cut off; every value finite.
 * Too short (padding with zeros would hide it) or too long (frames / samples per frame don't match) throws IllegalArgumentException with the reason.
 */
internal fun fitVocoderWave(wave: FloatArray, expected: Int, slack: Int, what: String = "waveform"): FloatArray {
    require(expected > 0 && slack >= 0)
    require(wave.size >= expected) { "$what length ${wave.size} is ${expected - wave.size} samples shorter than the expected $expected" }
    require(wave.size - expected <= slack) {
        "$what length ${wave.size} is ${wave.size - expected} samples longer than the expected $expected, more than one frame ($slack)"
    }
    for (i in wave.indices) require(wave[i].isFinite()) { "$what sample $i isn't a finite value (${wave[i]})" }
    return if (wave.size == expected) wave else wave.copyOf(expected)
}

/** Full-wave energy for initialization checks, before applying the backend's SNR threshold. */
internal class VocoderWaveEnergy {
    private var signal = 0.0
    private var error = 0.0
    /** How often extra samples were cut off and the most at once, for the caller's log */
    var trimmed = 0; private set
    var maxExcess = 0; private set

    fun add(reference: FloatArray, candidate: FloatArray, expected: Int, slack: Int): Double {
        val r = fitVocoderWave(reference, expected, slack, "reference waveform")
        val c = fitVocoderWave(candidate, expected, slack, "tested waveform")
        for (excess in intArrayOf(reference.size - expected, candidate.size - expected)) if (excess > 0) {
            trimmed++; maxExcess = maxOf(maxExcess, excess)
        }
        var referenceEnergy = 0.0
        var errorEnergy = 0.0
        for (i in 0 until expected) {
            referenceEnergy += r[i].toDouble() * r[i]
            val delta = (r[i] - c[i]).toDouble()
            errorEnergy += delta * delta
        }
        val sampleSnr = ratio(referenceEnergy, errorEnergy)
        signal += referenceEnergy
        error += errorEnergy
        return sampleSnr
    }

    fun snr(): Double = ratio(signal, error)

    /** One sentence about samples cut off, "" if there were none */
    fun trimNote(): String = if (trimmed == 0) "" else "$trimmed waveforms had extra samples, at most $maxExcess, cut off"

    private fun ratio(signal: Double, error: Double): Double {
        require(signal.isFinite() && signal > 0.0) { "the reference waveform's energy is invalid ($signal)" }
        require(error.isFinite()) { "the error's energy is invalid ($error)" }
        return 10 * log10(signal / maxOf(error, 1e-30))
    }
}
