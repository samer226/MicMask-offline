package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallWaitTest {
    @Test fun defaultWait() {
        val n = CallWait.need(selfOpener = false, recent = false)
        assertEquals(InjectorService.CALL_WAIT_S, n.sec)
        assertEquals("default", n.why)
    }

    @Test fun selfOpenerOnlyUnchanged() {
        assertEquals(InjectorService.CALL_WAIT_SELF_S, CallWait.need(selfOpener = true, recent = false).sec)
    }

    @Test fun recentOnlyUnchanged() {
        assertEquals(InjectorService.CALL_WAIT_RECENT_S, CallWait.need(selfOpener = false, recent = true).sec)
    }

    /** fb1840: QQ is on the list of apps that open the mic themselves and has just recorded; it used to wait only 5 s, now at least 8 s */
    @Test fun selfOpenerAndRecentTakesMax() {
        val n = CallWait.need(selfOpener = true, recent = true)
        assertEquals(8, n.sec)
        assertTrue(n.why.contains("the larger value"))
    }

    @Test fun maxAlsoWhenSelfLonger() {
        // the larger value also counts if the constant for opening the mic itself becomes longer one day
        assertEquals(9, CallWait.need(selfOpener = true, recent = true, base = 2, self = 9, rec = 8).sec)
        assertEquals(2, CallWait.need(selfOpener = false, recent = false, base = 2, self = 9, rec = 8).sec)
    }
}
