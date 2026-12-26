package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ConsoleMix
import com.taocrypt.micmask.inject.EchoRack
import com.taocrypt.micmask.inject.FxChain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** mixer "Reverb": amount mapping (test19 curve), test20 separate unit parameters and migration of old settings */
class ConsoleEchoTest {
    private fun fx(echo: Float = 0f, ms: Float = 250f, fb: Float = 0.35f, rev: Float = 0.3f) =
        FxChain.neutral().toMutableList().also { it[FxChain.P_ECHO] = echo; it[FxChain.P_ECHO_MS] = ms; it[FxChain.P_ECHO_FB] = fb; it[FxChain.P_REVERB] = rev }

    @Test fun mapping() {
        assertEquals(0.5f, ConsoleEcho.amt(Float.NaN), 0f)
        assertEquals(1f, ConsoleEcho.amt(3f), 0f); assertEquals(0f, ConsoleEcho.amt(-1f), 0f)
        assertTrue(ConsoleEcho.wet(0f) > 0f)
        assertTrue(ConsoleEcho.wet(1f) > ConsoleEcho.wet(0.5f) && ConsoleEcho.wet(0.5f) > ConsoleEcho.wet(0f))
        assertTrue(ConsoleEcho.fb(1f) > ConsoleEcho.fb(0f))
        assertTrue(ConsoleEcho.fb(1f) <= 0.85f && ConsoleEcho.wet(1f) <= 1f)
        assertEquals(50, ConsoleEcho.pct(ConsoleEcho.DEFAULT))
        assertEquals(0.55f, ConsoleEcho.step(0.5f, 1), 1e-6f); assertEquals(0.45f, ConsoleEcho.step(0.5f, -1), 1e-6f)
        assertEquals(1f, ConsoleEcho.step(1f, 1), 0f); assertEquals(0f, ConsoleEcho.step(0f, -1), 0f)
    }

    @Test fun delayRange() {
        assertEquals(120f, ConsoleEcho.ms(0f), 0f); assertEquals(250f, ConsoleEcho.ms(1f), 0f)
        for (k in 0..20) assertTrue(ConsoleEcho.ms(k / 20f) in 120f..250f)
    }

    @Test fun mixParamsDefaults() {
        val d = ConsoleMix.defaults()
        assertEquals(0f, d[ConsoleMix.P_ECHO_ON], 0f)                 // off by default
        assertEquals(ConsoleEcho.DEFAULT, d[ConsoleMix.P_ECHO_AMT], 0f)
        assertEquals(EchoRack.POS_JDSP.toFloat(), d[ConsoleMix.P_ECHO_POS], 0f)   // default after JamesDSP
        assertEquals(1f, d[ConsoleMix.P_ECHO_MON], 0f)                // monitor too: on by default
        // old (test19, 19 items) mixer parameters, after padding reverb is off
        val old = ConsoleMix.pad(FloatArray(19) { ConsoleMix.defaults()[it] })
        assertEquals(0f, old[ConsoleMix.P_ECHO_ON], 0f)
        assertEquals(EchoRack.POS_JDSP, EchoRack.pos(Float.NaN)); assertEquals(EchoRack.POS_BUS, EchoRack.pos(9f)); assertEquals(EchoRack.POS_FX, EchoRack.pos(-2f))
    }

    @Test fun presetAndResetKeepEcho() {
        val cur = ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_AMT] = 0.8f; it[ConsoleMix.P_ECHO_POS] = 3f; it[ConsoleMix.P_ECHO_MON] = 0f }
        val next = ConsoleMix.defaults().also { it[ConsoleMix.P_SEND_MASTER] = -6f }
        val k = ConsoleMix.keepEcho(next, cur)
        assertEquals(-6f, k[ConsoleMix.P_SEND_MASTER], 0f)
        for (i in ConsoleMix.ECHO_KEYS) assertEquals(cur[i], k[i], 0f)
    }

    @Test fun migrateT19On() {
        val a = 0.7f
        // test19 on: sound card page echo = wet / feedback written according to the amount, delay within 120–250
        val card = fx(echo = ConsoleEcho.wet(a), fb = ConsoleEcho.fb(a), ms = 200f)
        val norm = fx(echo = 0f)
        val g = ConsoleEcho.migrate(a, norm, card)
        assertTrue(g.echoOn); assertEquals(a, g.amt, 0f)
        assertNull(g.fx)
        val c = g.fxCard!!
        assertEquals(0f, c[FxChain.P_ECHO], 0f); assertEquals(0f, c[FxChain.P_ECHO_FB], 0f)   // no record → set 0
        assertEquals(200f, c[FxChain.P_ECHO_MS], 0f)                                            // delay cannot be 0, kept
        assertEquals(0.3f, c[FxChain.P_REVERB], 0f)                                             // other parameters unchanged
        for (i in c.indices) if (i != FxChain.P_ECHO && i != FxChain.P_ECHO_FB) assertEquals(card[i], c[i], 0f)
    }

    @Test fun migrateUserOwnEchoUntouched() {
        val a = 0.5f
        // echo the user tuned on the effects page (values do not match the test19 mapping / delay outside 120–250) → unchanged, reverb not counted as on
        val own = fx(echo = 0.4f, fb = 0.5f, ms = 400f)
        val g = ConsoleEcho.migrate(a, own, own)
        assertFalse(g.echoOn); assertNull(g.fx); assertNull(g.fxCard)
        val own2 = fx(echo = ConsoleEcho.wet(a), fb = ConsoleEcho.fb(a), ms = 400f)
        assertFalse(ConsoleEcho.migrate(a, own2, fx()).echoOn)
        // reverb off (wet 0)
        assertFalse(ConsoleEcho.migrate(a, fx(), fx()).echoOn)
        // with a record, restore to the recorded values
        val r = ConsoleEcho.restore(fx(echo = 0.3f), Triple(0.1f, 0.2f, 300f))
        assertEquals(0.1f, r[FxChain.P_ECHO], 0f); assertEquals(0.2f, r[FxChain.P_ECHO_FB], 0f); assertEquals(300f, r[FxChain.P_ECHO_MS], 0f)
    }
}
