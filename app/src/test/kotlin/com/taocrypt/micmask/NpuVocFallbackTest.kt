package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An NPU vocoder that can't be used (MT8796): another try with a new app version, NEON first, picking native errors, buffer before the start, order of the advice (plain logic) */
class NpuVocFallbackTest {

    // ---------------------------------------------------------------- verdict "trial run failed"

    @Test fun oldTrialVerdictWithoutVersionRetries() {
        // As older versions wrote it: {"ok":false,"why":"trial run failed","soc":…}, no appVer
        assertTrue(NpuTrialVerdict.retry(false, "trial run failed", null, false, -1L, 209))
    }

    @Test fun trialVerdictSameVersionDoesNotRetry() {
        assertFalse(NpuTrialVerdict.retry(false, "trial run failed", NpuTrialVerdict.KIND_TRIAL, false, 209, 209))
        assertTrue(NpuTrialVerdict.retry(false, "trial run failed", NpuTrialVerdict.KIND_TRIAL, false, 208, 209))   // once more after an update
    }

    @Test fun otherVerdictsStayPermanent() {
        assertFalse(NpuTrialVerdict.retry(false, "SNR against the fp32 native vocoder 9.0 dB (…)", null, false, -1, 209))   // failed the comparison
        assertFalse(NpuTrialVerdict.retry(false, "writing the graph failed: x", null, false, -1, 209))
        assertFalse(NpuTrialVerdict.retry(false, "the process ended 2 times in a row while compiling …", null, true, -1, 209))   // crash protection
        assertFalse(NpuTrialVerdict.retry(true, "SNR against the fp32 native vocoder 30 dB", null, false, -1, 209))         // passed: left alone
        assertFalse(NpuTrialVerdict.retry(null, null, null, false, -1, 209))
    }

    // ---------------------------------------------------------------- NEON first

    @Test fun fallbackOnlyForNonSnrFailures() {
        assertTrue(NpuVocFallback.failed("trial"))
        assertTrue(NpuVocFallback.failed("build"))
        assertTrue(NpuVocFallback.failed("verdict"))
        assertTrue(NpuVocFallback.failed("error"))
        assertFalse(NpuVocFallback.failed(NpuVocFallback.SNR))   // failed the comparison: gray zone rules as before
        assertFalse(NpuVocFallback.failed(null))                 // worked / not tried
    }

    @Test fun neonFirstThenOrt() {
        assertEquals(NpuVocFallback.Choice.NEON, NpuVocFallback.choose(110, 151))   // NEON faster than ORT int8
        assertEquals(NpuVocFallback.Choice.ORT, NpuVocFallback.choose(150, 151))    // less than 5% faster: ORT
        assertEquals(NpuVocFallback.Choice.ORT, NpuVocFallback.choose(null, 151))   // NEON couldn't be built
        assertEquals(NpuVocFallback.Choice.ORT, NpuVocFallback.choose(0, 151))
        assertEquals(NpuVocFallback.Choice.NEON, NpuVocFallback.choose(200, -1))    // ORT not measured
    }

    // ---------------------------------------------------------------- native errors

    @Test fun pickNativeLines() {
        val lines = listOf(
            "I/MicMask( 123): live Dimensity NPU HuBERT ready: 48ms",                     // the app's own line, left out
            "E/tflite  ( 123): Node number 12 (TRANSPOSE_CONV) failed to invoke.",
            "W/AudioTrack( 123): underrun",
            "E/litert  ( 123): ERROR: [neuron] NeuronExecution_compute returned 4",
            "E/apusys  ( 123): " + "x".repeat(400),
        )
        val got = LiteRtDiag.pick(lines, "MicMask", 2)
        assertEquals(2, got.size)
        assertTrue(got[0].contains("NeuronExecution_compute"))
        assertEquals(LiteRtDiag.LINE_MAX, got[1].length)
        assertEquals(3, LiteRtDiag.pick(lines, "MicMask", 12).size)
    }

    @Test fun chainWithStatus() {
        val e = RuntimeException("outer", IllegalStateException("Failed to invoke the compiled model"))
        val s = LiteRtDiag.chain(e) { if (it is IllegalStateException) "ErrorRuntimeFailure" else null }
        assertEquals("RuntimeException: outer; caused by IllegalStateException[ErrorRuntimeFailure]: Failed to invoke the compiled model", s)
        assertEquals("RuntimeException: outer", LiteRtDiag.chain(e, max = 1))
    }

    // ---------------------------------------------------------------- buffer before the start

    @Test fun primeByTier() {
        assertEquals(330, LivePrime.forTier(3))
        assertEquals(380, LivePrime.forTier(1))
        assertEquals(580, LivePrime.forTier(2))
        assertEquals(380, LivePrime.forTier(0))
    }

    @Test fun hotStartUsesTierPrime() {
        // From a report: a warm start used 380 ms although the 0.25 s tier's value is 330
        assertEquals(330, LivePrime.start(linkRx = false, rvcHere = true, requestMs = 380, tierPrimeMs = 330))
        assertEquals(380, LivePrime.start(false, true, 380, 0))       // no tier yet: as asked
        assertEquals(200, LivePrime.start(true, false, 200, 330))     // receiving over Link: as asked
        assertEquals(380, LivePrime.start(false, false, 100, 380))    // AI in the app: the larger one, as before
    }

    // ---------------------------------------------------------------- advice

    private fun mt8796(npuFailed: Boolean) = LatencySnapshot(socModel = "MT8796", live = true, rtf = 0.63f, latencyMs = 1193, tierSetting = 3, blockMs = 250,
        powerSave = false, batteryPct = 80, charging = false, ignoringBatteryOpt = true, availMemMb = 6000, totalMemMb = 12000,
        thermalStatus = 0, batteryTempC = 33f, freqCapRatio = 1f, output = LatOutput.SPEAKER, npuVocFailed = npuFailed)

    @Test fun npuVocoderTipBeforeChipUpgrade() {
        val before = LatencyAdvisor.evaluate(mt8796(false))
        assertFalse(LatTip.NPU_VOCODER in before.tips)                  // only when the NPU vocoder really failed
        val after = LatencyAdvisor.evaluate(mt8796(true))
        assertEquals(LatTip.NPU_VOCODER, after.tips.first())
        assertTrue(LatTip.CHIP_UPGRADE in after.tips)
        assertTrue(after.tips.indexOf(LatTip.CHIP_UPGRADE) > 0)
    }

    @Test fun npuVocoderTipNotFirstEvenWhenComputeBound() {
        val r = LatencyAdvisor.evaluate(mt8796(true).copy(rtf = 0.95f, recentDrops = 2))
        assertEquals(LatTip.NPU_VOCODER, r.tips.first())
        assertTrue(LatTip.CHIP_UPGRADE in r.tips)
    }

    @Test fun npuVocMissingReadsMarker() {
        val bench = "Pro: 250 ms steps · features 65ms · synthesis 151ms · estimated load 60%${NpuVocFallback.NOTE} · HuBERT Dimensity NPU 48ms"
        assertTrue(LatencyAdvisor.npuVocMissing(3, true, bench))
        assertFalse(LatencyAdvisor.npuVocMissing(0, true, bench))      // vocoder not set to NPU
        assertFalse(LatencyAdvisor.npuVocMissing(3, false, bench))     // voice changing is off
        assertFalse(LatencyAdvisor.npuVocMissing(3, true, "Pro: 250 ms steps · NPU vocoder"))
        assertFalse(LatencyAdvisor.npuVocMissing(3, true, "Standard (automatic, Pro couldn't keep up): 300 ms steps"))   // doesn't name the vocoder after stepping down: no false alarm
        assertTrue(LiveRvc.NPU_VOC_FAIL_NOTE == NpuVocFallback.NOTE)
    }
}
