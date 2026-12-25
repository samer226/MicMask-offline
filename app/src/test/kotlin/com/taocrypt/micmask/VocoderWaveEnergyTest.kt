package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VocoderWaveEnergyTest {
    @Test fun equalLengthIsKept() {
        val w = floatArrayOf(1f, .5f, -.25f, 0f)
        assertSame(w, fitVocoderWave(w, 4, 2))
        val e = VocoderWaveEnergy()
        assertEquals(10 * kotlin.math.log10(4.0), e.add(floatArrayOf(1f, 1f), floatArrayOf(.5f, .5f), 2, 1), 1e-8)
        assertEquals(0, e.trimmed)
        assertEquals("", e.trimNote())
    }

    @Test fun smallSlackIsTrimmed() {
        // Two frames of 3 samples; up to one frame (3) extra is cut off
        val ref = floatArrayOf(1f, 1f, 1f, 1f, 1f, 1f, 9f, 9f)
        val fit = fitVocoderWave(ref, 6, 3)
        assertEquals(6, fit.size)
        assertTrue(fit.all { it == 1f })
        assertEquals(6, fitVocoderWave(FloatArray(9) { 1f }, 6, 3).size)   // exactly one frame extra
        val e = VocoderWaveEnergy()
        // The tail cut off (9f) doesn't count: the first 6 match → error 0
        val snr = e.add(ref, FloatArray(6) { 1f }, 6, 3)
        assertTrue(snr > 200)
        assertEquals(1, e.trimmed)
        assertEquals(2, e.maxExcess)
        assertTrue(e.trimNote().contains("cut off"))
    }

    @Test fun shortOrTooLongIsRejected() {
        val short = assertThrows(IllegalArgumentException::class.java) { fitVocoderWave(FloatArray(5) { 1f }, 6, 3) }
        assertTrue(short.message!!.contains("shorter"))
        val long = assertThrows(IllegalArgumentException::class.java) { fitVocoderWave(FloatArray(10) { 1f }, 6, 3) }
        assertTrue(long.message!!.contains("more than one frame"))
        assertThrows(IllegalArgumentException::class.java) { VocoderWaveEnergy().add(floatArrayOf(1f, .5f), floatArrayOf(1f), 2, 1) }
    }

    @Test fun nanOrSilentIsRejected() {
        val nan = assertThrows(IllegalArgumentException::class.java) { fitVocoderWave(floatArrayOf(1f, Float.NaN), 2, 1) }
        assertTrue(nan.message!!.contains("isn't a finite value"))
        // NaN in the part to be cut off is refused too: NaN in the output means the graph itself is wrong
        assertThrows(IllegalArgumentException::class.java) { fitVocoderWave(floatArrayOf(1f, 1f, Float.NaN), 2, 1) }
        assertThrows(IllegalArgumentException::class.java) {
            VocoderWaveEnergy().add(floatArrayOf(1f, .5f), floatArrayOf(1f, Float.POSITIVE_INFINITY), 2, 1)
        }
        val silent = assertThrows(IllegalArgumentException::class.java) { VocoderWaveEnergy().add(FloatArray(2), floatArrayOf(1f, .5f), 2, 1) }
        assertTrue(silent.message!!.contains("energy"))
    }

    @Test fun usesTheEnergyOfAllSamples() {
        val energy = VocoderWaveEnergy()
        val reference = floatArrayOf(1f, 1f)
        assertEquals(10 * kotlin.math.log10(4.0), energy.add(reference, floatArrayOf(.5f, .5f), 2, 0), 1e-8)
        energy.add(reference, floatArrayOf(0f, 0f), 2, 0)
        assertEquals(10 * kotlin.math.log10(4.0 / 2.5), energy.snr(), 1e-8)
    }
}
