package com.taocrypt.micmask

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Foreground service for downloads: even if it fails right after the start (for example without an enabled repository) stopService must not come before startForeground; detecting an empty list of repositories */
class FgStopGateTest {
    @Test fun stopBeforeForegroundIsDeferred() {
        val g = FgStopGate()
        g.onStartRequested()
        assertFalse(g.onStopRequested())   // startForeground not called yet: stopService must not be called directly
        assertTrue(g.onForeground())       // onStartCommand: first startForeground, then stopSelf
    }

    @Test fun normalStop() {
        val g = FgStopGate()
        g.onStartRequested()
        assertFalse(g.onForeground())
        assertTrue(g.onStopRequested())
        g.onDestroyed()
        g.onStartRequested()
        assertFalse(g.onForeground())      // a new round isn't affected by the "to be stopped" of the last one
    }
}
