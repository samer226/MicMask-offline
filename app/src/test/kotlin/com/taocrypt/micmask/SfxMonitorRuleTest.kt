package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** While voice changing runs, sound effects are heard through the mixer (ear return on = its ear bus and no second copy; off = the app plays it × the mixer's ear gain for effects); otherwise as before */
class SfxMonitorRuleTest {
    @Test fun monitorCarriesSfx() = assertTrue(SfxMonitorRule.MONITOR_HAS_SFX)

    @Test fun earMonitorOnUsesMixerNotLocal() {
        // voice changing + ear return on: no second copy from SpeakerSfx, and the ear fader controls it
        for (m in listOf(true, false)) {
            assertFalse(SfxMonitorRule.playLocal(monSwitch = m, earMonitor = true, injLive = true))
            assertTrue(SfxMonitorRule.localPath(m, true, true).startsWith("ear bus of the mixer"))
        }
    }

    @Test fun earOffLocalScaledByMixer() {
        assertTrue(SfxMonitorRule.playLocal(true, false, true))
        assertEquals("the app's media stream on the speaker (× the mixer's ear gain for effects)", SfxMonitorRule.localPath(true, false, true))
        assertEquals(0f, SfxMonitorRule.localGain(0.8f, true, 0f), 0f)       // monitor fader pulled to 0 / muted → no speaker playback
        assertEquals(0.4f, SfxMonitorRule.localGain(0.8f, true, 0.5f), 1e-6f)
    }

    @Test fun notLiveUnchanged() {
        assertTrue(SfxMonitorRule.playLocal(true, true, false))
        assertTrue(SfxMonitorRule.playLocal(true, false, false))
        assertEquals("the app's media stream on the speaker", SfxMonitorRule.localPath(true, true, false))
        assertEquals(0.8f, SfxMonitorRule.localGain(0.8f, false, 0f), 0f)   // voice changer off: not affected by the mixer
        for (e in listOf(true, false)) {
            assertFalse("switched off = not played", SfxMonitorRule.playLocal(false, e, false))
            assertEquals("none (no sound on the speaker while feeding the microphone)", SfxMonitorRule.localPath(false, e, false))
        }
        assertFalse(SfxMonitorRule.playLocal(false, false, true))
    }
}
