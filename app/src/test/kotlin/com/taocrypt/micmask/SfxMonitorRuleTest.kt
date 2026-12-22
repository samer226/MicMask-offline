package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.1.4-alpha.4: with speaker playback + ear return both on while sending mic, sound effects still play on this device's speaker (the ear return does not contain effects) */
class SfxMonitorRuleTest {
    @Test fun monitorDoesNotCarrySfx() = assertFalse(SfxMonitorRule.MONITOR_HAS_SFX)

    @Test fun earMonitorOnStillPlaysLocal() {
        // 12-08 real device: ear return on + sending mic, the old logic skipped speaker playback → neither end could hear it
        assertTrue(SfxMonitorRule.playLocal(monSwitch = true, earMonitor = true, injLive = true))
        assertEquals("the app's media stream on the speaker", SfxMonitorRule.localPath(true, true, true))
    }

    @Test fun otherCombos() {
        assertTrue(SfxMonitorRule.playLocal(true, false, true))
        assertTrue(SfxMonitorRule.playLocal(true, true, false))
        assertTrue(SfxMonitorRule.playLocal(true, false, false))
        for (e in listOf(true, false)) for (l in listOf(true, false)) {
            assertFalse("开关关就不外放", SfxMonitorRule.playLocal(false, e, l))
            assertEquals("none (no sound on the speaker while feeding the microphone)", SfxMonitorRule.localPath(false, e, l))
        }
    }
}
