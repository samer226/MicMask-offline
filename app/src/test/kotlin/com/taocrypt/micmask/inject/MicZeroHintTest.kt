package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.MicZeroHint.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicZeroHintTest {
    /** fb1840, iQOO Pad5 Pro: a pause of 3 s with all zeros, no mute reported, target not recording → no notice */
    @Test fun pauseWithoutSystemSilenceNoHint() {
        assertEquals(Why.NONE, MicZeroHint.decide(3000, ownSil = false, tgtSil = false, tgtRecZeroMs = 0))
        assertEquals(Why.NONE, MicZeroHint.decide(60_000, ownSil = false, tgtSil = false, tgtRecZeroMs = 0))
    }

    @Test fun systemSilencedHintsAfter3s() {
        assertEquals(Why.NONE, MicZeroHint.decide(2900, ownSil = true, tgtSil = false, tgtRecZeroMs = 0))
        assertEquals(Why.SYS_SILENCED, MicZeroHint.decide(3000, ownSil = true, tgtSil = false, tgtRecZeroMs = 0))
        assertEquals(Why.SYS_SILENCED, MicZeroHint.decide(3000, ownSil = false, tgtSil = true, tgtRecZeroMs = 3000))
    }

    @Test fun targetRecordingNeedsLongZero() {
        assertEquals(Why.NONE, MicZeroHint.decide(7000, ownSil = false, tgtSil = false, tgtRecZeroMs = 7000))
        assertEquals(Why.TGT_REC_LONG, MicZeroHint.decide(8000, ownSil = false, tgtSil = false, tgtRecZeroMs = 8000))
        // zeros for a long time, but the target has only just started recording → not enough yet
        assertEquals(Why.NONE, MicZeroHint.decide(20_000, ownSil = false, tgtSil = false, tgtRecZeroMs = 2000))
    }

    @Test fun textsHaveNoOccupiedOrSymbols() {
        for (t in listOf(MicZeroHint.TEXT_SYS, MicZeroHint.TEXT_TGT)) {
            assertFalse(t.contains("占用"))
            assertFalse(t.contains("⚠"))
            assertFalse(t.contains("→"))
            assertFalse(t.any { it in '\u2460'..'\u24FF' })   // circled numbers
            assertTrue(MicZeroHint.isZeroHint(t))
        }
        assertEquals("", MicZeroHint.text(Why.NONE))
        assertFalse(MicZeroHint.isZeroHint("麦克风只录到静音，正在换录音方式"))
        assertFalse(MicZeroHint.noWarn("麦克风只录到静音，正在换录音方式"))
    }

    @Test fun mutedHintPlain() {
        val t = MicZeroHint.TEXT_MUTED
        assertEquals("麦克风被系统静音", t)
        assertFalse(t.contains("占用"))
        assertFalse(t.contains("（"))
        assertFalse(t.contains("⚠"))
        assertTrue(MicZeroHint.noWarn(t))
        assertFalse(MicZeroHint.isZeroHint(t))
        for (z in listOf(MicZeroHint.TEXT_SYS, MicZeroHint.TEXT_TGT)) assertTrue(MicZeroHint.noWarn(z))
        // the other checks with startsWith on the "microphone muted by the system" text still recognize the new wording
        assertTrue(t.startsWith("麦克风被系统静音"))
    }

    @Test fun ownDeadSwitchTightened() {
        // target muted by the system: as before (5 s for source 7, 2 s for others)
        assertEquals(2, MicZeroHint.ownDeadNeedSec(v7 = false, tgtSil = true))
        assertEquals(5, MicZeroHint.ownDeadNeedSec(v7 = true, tgtSil = true))
        // no mute reported: at least 8 s
        assertEquals(8, MicZeroHint.ownDeadNeedSec(v7 = false, tgtSil = false))
        assertEquals(8, MicZeroHint.ownDeadNeedSec(v7 = true, tgtSil = false))
    }
}
