package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickStartTest {
    @Test fun aTapOnTheTileCountsOnceAndNotForever() {
        assertFalse(QuickStart.take(1000))
        QuickStart.ask(1000); assertTrue(QuickStart.take(5000)); assertFalse("used up", QuickStart.take(5001))
        QuickStart.ask(1000); assertFalse("too long ago", QuickStart.take(20_000)); assertFalse(QuickStart.take(2000))
    }

    private val log = ArrayList<Boolean>(); private val keys = KeyTalk { log += it }

    @Test fun onlyTheChosenButtonTalksAndItsPressIsKeptFromTheSystem() {
        assertFalse("other button", keys.press(24, true, 1, true)); assertFalse(keys.press(24, false, 1, true))
        assertFalse("not changing the voice", keys.press(25, true, 1, false)); assertFalse(keys.press(25, false, 1, false))
        assertFalse("no button chosen", keys.press(25, true, 0, true))
        assertTrue(log.isEmpty())
        assertTrue(keys.press(25, true, 1, true)); assertTrue("repeats", keys.press(25, true, 1, true)); assertTrue(keys.press(25, false, 1, true))
        assertEquals(listOf(true, false), log)
        assertTrue("headset", keys.press(79, true, 3, true)); assertTrue(keys.press(79, false, 3, true))
    }

    @Test fun theMicrophoneClosesEvenWhenTheReleaseIsLost() {
        keys.press(25, true, 1, true); keys.letGo(); keys.letGo()
        assertEquals(listOf(true, false), log)
        keys.press(25, true, 1, true); assertFalse("another button meanwhile", keys.press(24, true, 1, true))
        assertTrue("switched off while held", keys.press(25, false, 0, false)); assertEquals(listOf(true, false, true, false), log)
    }
}
