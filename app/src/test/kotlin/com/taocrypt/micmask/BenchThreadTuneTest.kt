package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchThreadTuneTest {
    @Test fun candidatesRespectLimitAndSkipCurrent() {
        assertEquals(listOf(1 to 2, 2 to 2, 1 to 3), BenchThreadTune.candidates(4, 3, 4))
        // current 2/2 is within the limit: the baseline itself is not tried again
        assertEquals(listOf(1 to 2, 1 to 3), BenchThreadTune.candidates(4, 2, 2))
        // 8 cores without big-core binding: all 9 groups, minus the current default 3/4
        assertEquals(8, BenchThreadTune.candidates(8, 3, 4).size)
        assertFalse(BenchThreadTune.candidates(8, 3, 4).contains(3 to 4))
        // limit too small: no candidates (does not enter background tuning)
        assertTrue(BenchThreadTune.candidates(2, 3, 4).isEmpty())
    }

    @Test fun normalRunNoPendingStart() {
        val t = BenchThreadTune()
        assertTrue(t.begin())
        assertTrue(t.isActive)
        assertFalse(t.begin())   // only one round at a time
        assertFalse(t.shouldStop())
        assertFalse(t.finish())
        assertFalse(t.isActive)
        assertTrue(t.begin())    // can be measured again after it ends
        t.finish()
    }

    @Test fun startDuringTuningIsDeferredAndReplayedOnce() {
        val t = BenchThreadTune()
        t.begin()
        assertTrue(t.deferStart())
        assertTrue(t.shouldStop())
        assertTrue(t.deferStart())   // two quick taps still defer only once
        assertTrue(t.finish())
        assertFalse(t.isActive)
        assertFalse(t.deferStart())  // tapping start after tuning ends = start directly
    }

    @Test fun cancelStopsWithoutStart() {
        val t = BenchThreadTune()
        assertFalse(t.deferStart())
        t.cancel()                   // not running: no effect
        assertFalse(t.shouldStop())
        t.begin(); t.cancel()
        assertTrue(t.shouldStop())
        assertFalse(t.finish())
        t.begin()
        assertFalse(t.shouldStop())  // a new round does not carry the previous round's cancellation
        t.finish()
    }

    @Test fun userChangedThreads() {
        assertFalse(BenchThreadTune.userChanged(3, 4, 3, 4))
        assertTrue(BenchThreadTune.userChanged(3, 4, 2, 4))
        assertTrue(BenchThreadTune.userChanged(3, 4, 3, 3))
    }
}
