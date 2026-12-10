package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoGuardTest {
    @Test fun outputKinds() {
        assertEquals(EchoPolicy.Out.SPEAKER, EchoPolicy.outKind(EchoPolicy.T_SPEAKER))
        assertEquals(EchoPolicy.Out.SPEAKER, EchoPolicy.outKind(EchoPolicy.T_SPEAKER_SAFE))
        assertEquals(EchoPolicy.Out.EARPIECE, EchoPolicy.outKind(EchoPolicy.T_EARPIECE))
        assertEquals(EchoPolicy.Out.WIRED, EchoPolicy.outKind(EchoPolicy.T_WIRED_HEADPHONES))
        assertEquals(EchoPolicy.Out.BT, EchoPolicy.outKind(EchoPolicy.T_BT_A2DP))
        assertEquals(EchoPolicy.Out.BT, EchoPolicy.outKind(EchoPolicy.T_BLE_HEADSET))
        assertEquals(EchoPolicy.Out.USB, EchoPolicy.outKind(EchoPolicy.T_USB_HEADSET))
        assertEquals(EchoPolicy.Out.OTHER, EchoPolicy.outKind(25))   // remote submix
        // body only: speaker; plugging in headphones / connecting Bluetooth takes priority
        assertEquals(EchoPolicy.Out.SPEAKER, EchoPolicy.guessFromConnected(listOf(1, 2, 25)))
        assertEquals(EchoPolicy.Out.WIRED, EchoPolicy.guessFromConnected(listOf(1, 2, 3)))
        assertEquals(EchoPolicy.Out.BT, EchoPolicy.guessFromConnected(listOf(1, 2, 22, 8)))
        assertEquals(EchoPolicy.Out.UNKNOWN, EchoPolicy.guessFromConnected(emptyList()))
    }

    @Test fun sysAecBypassOnlyWhenReallyOn() {
        assertTrue(EchoPolicy.sysAecBypass(7, true))
        assertFalse(EchoPolicy.sysAecBypass(7, false))   // vivo A16: creation failed / already on = null → software AEC3 as usual
        assertFalse(EchoPolicy.sysAecBypass(6, true))
        assertFalse(EchoPolicy.sysAecBypass(1, false))
    }

    @Test fun agcCapOnlyOnSpeaker() {
        assertEquals(6f, EchoPolicy.agcMaxDb(EchoPolicy.Out.SPEAKER), 0f)
        for (o in listOf(EchoPolicy.Out.WIRED, EchoPolicy.Out.BT, EchoPolicy.Out.USB, EchoPolicy.Out.EARPIECE, EchoPolicy.Out.UNKNOWN))
            assertEquals(30f, EchoPolicy.agcMaxDb(o), 0f)
        // SoftAgc: after the cap is pressed to 6 dB the gain drops at most 1 dB per frame, quickly falling to ≤ 6
        val agc = SoftAgc()
        agc.start(-26f, 20f)
        assertEquals(20f, agc.gainNowDb(), 0.01f)
        agc.maxGainDb = 6f
        val buf = ShortArray(480) { i -> (3000 * Math.sin(i * 0.2)).toInt().toShort() }
        repeat(30) { agc.process(buf.copyOf(), 480) }
        assertTrue(agc.gainNowDb() <= 6.01f)
        // on a fresh start the initial gain is also bounded by the cap
        agc.start(-26f, 20f)
        assertTrue(agc.gainNowDb() <= 6.01f)
    }

    @Test fun otherPlayers() {
        val mine = setOf(2000, 10111)
        assertTrue(EchoPolicy.isOtherPlayer(10283, 2, mine))
        assertFalse(EchoPolicy.isOtherPlayer(10283, 1, mine))   // idle
        assertFalse(EchoPolicy.isOtherPlayer(2000, 2, mine))    // our injection / ear return
        assertFalse(EchoPolicy.isOtherPlayer(10111, 2, mine))   // MicMask App
        assertFalse(EchoPolicy.isOtherPlayer(1000, 2, mine))    // system
        assertFalse(EchoPolicy.isOtherPlayer(-1, 2, mine))      // the system hid the uid
    }

    @Test fun hintOncePerSessionAfterSustain() {
        val h = EchoHint(8)
        repeat(7) { assertFalse(h.step(true, true, true)) }
        assertFalse(h.step(true, false, true))                  // an interruption restarts the timing
        repeat(7) { assertFalse(h.step(true, true, true)) }
        assertTrue(h.step(true, true, true))
        repeat(20) { assertFalse(h.step(true, true, true)) }    // hint only once per voice-changing session
        h.reset()
        repeat(30) { assertFalse(h.step(false, true, true)) }   // headphones: no hint
        repeat(30) { assertFalse(h.step(true, true, false)) }   // no other app is playing: no hint
    }

    @Test fun focusFallsBackToGateOnlyOnSpeakerWithPrint() {
        val f = FocusGateFallback(2)
        assertEquals(FocusGateFallback.Act.NONE, f.step(false, true, 5, true))   // headphones
        assertEquals(FocusGateFallback.Act.NONE, f.step(true, true, 1, true))    // lowered only once
        assertEquals(FocusGateFallback.Act.NONE, f.step(true, false, 5, true))   // focus not on
        assertEquals(FocusGateFallback.Act.TO_GATE, f.step(true, true, 2, true))
        assertTrue(f.active)
        assertEquals(FocusGateFallback.Act.NONE, f.step(true, true, 3, true))
        assertEquals(FocusGateFallback.Act.RESTORE, f.step(false, true, 3, true)) // headphones put on → restore
        assertFalse(f.active)
        val n = FocusGateFallback(2)
        assertEquals(FocusGateFallback.Act.NO_PRINT, n.step(true, true, 2, false)) // no voiceprint enrolled: log only once, no change
        assertEquals(FocusGateFallback.Act.NONE, n.step(true, true, 4, false))
        assertFalse(n.active)
    }
}
