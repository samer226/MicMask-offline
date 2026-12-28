package com.taocrypt.micmask

import org.junit.Assert.*
import org.junit.Test

class VoiceKeyTest {
    private val log = ArrayList<String>()
    private val keys = VoiceKey.Buttons({ log += if (it) "talk" else "quiet" }, { log += "switch" })
    private val down = 25; private val up = 24   // KEYCODE_VOLUME_DOWN / UP

    @Test fun oneSwitchPerPressHoweverLongItIsHeld() {
        repeat(5) { assertTrue(keys.press(down, true, 0, false, 1, true)) }
        assertTrue(keys.press(down, false, 0, false, 1, true))
        assertEquals(listOf("switch"), log)
    }

    @Test fun otherwiseTheButtonWorksNormally() {
        assertFalse(keys.press(down, true, 0, false, 1, false))
        assertFalse(keys.press(down, false, 0, false, 1, false))
        assertFalse(keys.press(up, true, 0, false, 1, true))
        assertTrue(log.isEmpty())
    }

    @Test fun releaseStaysOursAfterSwitchingOff() {
        keys.press(down, true, 0, false, 1, true)
        assertTrue(keys.press(down, false, 0, false, 0, false))
        keys.press(down, true, 0, false, 1, true)
        keys.letGo()
        assertFalse(keys.press(down, false, 0, false, 1, true))
    }

    @Test fun bothFeaturesOn() {
        assertTrue(keys.press(up, true, 2, true, 1, true))
        assertTrue(keys.press(down, true, 2, true, 1, true))
        assertTrue(keys.press(down, false, 2, true, 1, true))
        assertTrue(keys.press(up, false, 2, true, 1, true))
        assertEquals(listOf("talk", "switch", "quiet"), log)
        // the same button chosen twice: push to talk wins
        log.clear(); keys.press(up, true, 2, true, 2, true); keys.press(up, false, 2, true, 2, true)
        assertEquals(listOf("talk", "quiet"), log)
    }

    @Test fun choices() {
        assertEquals(listOf(1, 3), VoiceKey.free(2, true))
        assertEquals(listOf(1, 2, 3), VoiceKey.free(2, false))
        assertEquals(1, VoiceKey.next("a", "a", "b"))
        assertEquals(0, VoiceKey.next("b", "a", "b"))
        assertEquals(0, VoiceKey.next("other", "a", "b"))
        assertNull(VoiceKey.next("a", "a", ""))
    }
}
