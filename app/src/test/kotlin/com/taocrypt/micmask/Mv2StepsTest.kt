package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mv2StepsTest {
    /** [n] pieces that take [ms] each */
    private fun Mv2Steps.run(ms: Long, n: Int): Int { repeat(n) { done(ms, 1) }; return now }

    @Test fun aStepIsDroppedBeforeTheBufferRunsDry() {
        val s = Mv2Steps()
        assertEquals("one late piece alone", 3, s.done(240, 1))
        assertEquals("300 ms are buffered, 240 of them are gone now", 2, s.done(240, 1))
        assertEquals("still twice too slow", 1, s.run(240, 2))
        assertEquals("a little over budget: the delay adds up", 2, Mv2Steps().run(126, 21))
    }

    @Test fun oneHangChangesNothing() {
        val s = Mv2Steps(); s.done(884, 1)
        assertEquals(3, s.run(60, 40)); assertFalse(s.slow)
        assertEquals("three pieces at once have three times the time", 3, Mv2Steps().also { repeat(20) { _ -> it.done(330, 3) } }.now)
    }

    @Test fun itClimbsAfterACalmMinuteButOnlyOnce() {
        val s = Mv2Steps(); s.begin(2)
        assertEquals(2, s.run(50, Mv2Steps.CALM - 1)); assertEquals("50 ms with 2 steps are about 75 with 3", 3, s.done(50, 1))
        assertEquals("the climb was a mistake", 2, s.run(200, 2)); s.run(50, 1)
        assertEquals("not tried again in this session", 2, s.run(50, 3 * Mv2Steps.CALM))
        s.begin(); assertEquals("but in the next one", 3, s.run(50, Mv2Steps.CALM))
        assertEquals("no room for another step", 2, Mv2Steps().apply { begin(2) }.run(61, 3 * Mv2Steps.CALM))
    }

    @Test fun tooSlowIsSaidOnlyWhenNoStepIsLeft() {
        val s = Mv2Steps(); s.run(200, 4); assertEquals(1, s.now); assertFalse(s.slow)
        s.run(200, 6); assertTrue(s.slow); assertEquals(1, s.now)
        s.run(60, Mv2Steps.CALM); assertFalse("a calm minute takes it back", s.slow)
    }

    @Test fun aFixedNumberStays() {
        val s = Mv2Steps(); s.choice = 3
        assertEquals(3, s.run(200, 8)); assertTrue("the user is told instead", s.slow)
        s.choice = 1; assertEquals(1, s.done(60, 1)); assertFalse("a new choice starts afresh", s.slow)
        assertEquals("never raised either", 1, s.run(20, 2 * Mv2Steps.CALM))
    }

    @Test fun theStartFollowsTheMeasuredTimes() {
        assertEquals(3, Mv2Steps.fitting(longArrayOf(96, 70, 45))); assertEquals(2, Mv2Steps.fitting(longArrayOf(97, 70, 45)))
        assertEquals(1, Mv2Steps.fitting(longArrayOf(200, 150, 90))); assertEquals("too slow for everything", 1, Mv2Steps.fitting(longArrayOf(400, 300, 200)))
    }
}
