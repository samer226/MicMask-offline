package com.taocrypt.micmask

import com.taocrypt.micmask.ui2.mv2HintShown
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When "Try MeanVC2" is shown in "Latency too high?": an RVC voice and a shown latency of ≥ 2500 ms */
class LatencyMv2HintTest {
    @Test fun shownOnlyForRvcAtOrAbove2500() {
        assertTrue(mv2HintShown(true, 2500))
        assertTrue(mv2HintShown(true, 4100))
        assertFalse(mv2HintShown(true, 2499))
        assertFalse(mv2HintShown(true, null))      // voice changing isn't running: the page has no latency value
        assertFalse(mv2HintShown(false, 3000))     // the current voice is a MeanVC2 voiceprint voice
    }
}
