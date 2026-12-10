package com.taocrypt.micmask.link

import com.taocrypt.micmask.link.LinkFgGate.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** alpha.31: Link foreground service start/stop gate (fixes ForegroundServiceDidNotStartInTimeException) */
class LinkFgGateTest {
    /** Timing from the user log crash-1104: start → 7 ms later the connection fails and stop → only then does the service onCreate. stopService must not be sent; the service stops itself once in the foreground */
    @Test fun stopBeforeForegroundNeverCallsStopService() {
        val g = LinkFgGate()
        assertEquals(Action.START_FG, g.onStartRequest(1000))
        assertEquals(Action.NONE, g.onStopRequest(1007))          // the old code did stopService here → the system judged a timeout crash
        assertEquals(Action.STOP_SELF, g.onForegroundUp(1040))    // startForeground already done, then stop
        assertEquals(Action.NONE, g.onDestroyed(1100))
    }

    @Test fun repeatedStartWhilePendingOrUp() {
        val g = LinkFgGate()
        assertEquals(Action.START_FG, g.onStartRequest(0))
        assertEquals(Action.NONE, g.onStartRequest(10))           // not up yet: do not call startForegroundService again
        assertEquals(Action.NONE, g.onForegroundUp(30))
        assertEquals(Action.REFRESH, g.onStartRequest(40))        // already in the foreground: only refresh
        // the request was lost (not up after 15 s): only then is a resend allowed
        val h = LinkFgGate()
        assertEquals(Action.START_FG, h.onStartRequest(0))
        assertEquals(Action.NONE, h.onStartRequest(14_000))
        assertEquals(Action.START_FG, h.onStartRequest(15_000))
    }

    @Test fun stopGraceAbsorbsFlap() {
        val g = LinkFgGate()
        g.onStartRequest(0); g.onForegroundUp(50)
        assertEquals(Action.SCHEDULE, g.onStopRequest(100))       // just reached the foreground: postpone to 50 + 1500
        assertEquals(1550L, g.timerAt)
        assertEquals(Action.NONE, g.onTimer(1000))                // not due yet
        assertEquals(Action.REFRESH, g.onStartRequest(1200))      // wanted again: cancel the stop
        assertEquals(Action.NONE, g.onTimer(1600))
        assertEquals(Action.STOP, g.onStopRequest(5000))          // already 1.5 s: stop directly
        // nobody asks again during the postponement: stop when due
        val h = LinkFgGate()
        h.onStartRequest(0); h.onForegroundUp(10)
        assertEquals(Action.SCHEDULE, h.onStopRequest(20))
        assertEquals(Action.STOP, h.onTimer(1510))
    }

    @Test fun shortLivedBackoff() {
        val g = LinkFgGate()
        var t = 0L
        // stop on two consecutive foreground stays shorter than 3 s
        repeat(2) {
            assertEquals(Action.START_FG, g.onStartRequest(t)); g.onForegroundUp(t + 10)
            g.onStopRequest(t + 2000); g.onDestroyed(t + 2010); t += 2100
        }
        assertEquals(2, g.shortLived)
        assertEquals(1000L, g.backoffMs())
        assertEquals(Action.SCHEDULE, g.onStartRequest(t))        // back off 1 s
        assertTrue(g.timerAt > t)
        assertEquals(Action.START_FG, g.onTimer(g.timerAt))
        g.onForegroundUp(g.timerAt + 5)
        // after running a full 3 s or more and then stopping: the count resets to zero
        g.onStopRequest(g.timerAt + 10_000); g.onDestroyed(g.timerAt + 10_001)
        assertEquals(0, g.shortLived)
        // back-off has an upper limit
        val h = LinkFgGate(); repeat(20) { h.onForegroundFailed(it.toLong()) }
        assertEquals(LinkFgGate.MAX_BACKOFF_MS, h.backoffMs())
    }

    @Test fun foregroundFailureAndSystemKill() {
        val g = LinkFgGate()
        g.onStartRequest(0)
        g.onForegroundFailed(20)                                  // all types rejected: the service stopSelf, no crash
        assertEquals(Action.SCHEDULE, g.onDestroyed(30))          // still wanted: start again after back-off (the first failure does not back off, immediate)
        assertEquals(Action.START_FG, g.onTimer(g.timerAt))
        g.onForegroundUp(100)
        assertEquals(Action.SCHEDULE, g.onDestroyed(10_000))      // stopped by the system but send/receive still active: pull it up again
        assertEquals(Action.START_FG, g.onTimer(g.timerAt))
    }
}
