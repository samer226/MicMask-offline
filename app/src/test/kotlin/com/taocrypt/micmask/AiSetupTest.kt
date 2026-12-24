package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AiSetupTest {
    private val now = AiSetup(0, false, 0, false, false, 3, 4)
    /** Times per 0.3 s piece; [light] = listening with FCPE */
    private fun suggest(listen: Long, speak: Long, light: Long? = null, npu: Boolean = false, now: AiSetup = this.now) =
        AiSetup.suggest(SpeedReport("NEON", npu, true, listen, speak, 300, false, emptyList(), light?.let { it to speak }), 2, now)

    @Test fun aSuggestionSurvivesBeingStored() {
        val s = AiSetup(4, true, 3, true, false, 2, 3); assertEquals(s, AiSetup.parse(s.pack()))
        assertNull(AiSetup.parse(null)); assertNull(AiSetup.parse("")); assertNull("from another version", AiSetup.parse("1,0,2"))
        assertEquals("every setting is shown", 6, s.rows().size)
    }

    @Test fun theBlockLengthFollowsTheSpeed() {
        assertEquals("a fast phone", listOf(5, 4, 3), listOf(90L, 120L, 150L).map { suggest(it, 60).tier })
        assertEquals("0.2 s would leave a quarter free: too little for something that runs in a game", 0, suggest(155, 60).tier)
        assertEquals("0.3 s is full, 0.5 s is not", 2, suggest(250, 200).tier); assertEquals("too slow for all: the lightest", 2, suggest(600, 700).tier)
        assertEquals(listOf(2, false, true, 3, 4), suggest(90, 60).let { listOf(it.vocoder, it.hubNpu, it.beside, it.feat, it.syn) })
    }

    @Test fun theLighterPitchMethodOnlyWhereItHelps() {
        assertEquals("0.5 s with RMVPE, 0.3 s with FCPE", true to 0, suggest(260, 200, light = 160).let { it.fcpe to it.tier })
        assertFalse("fast enough without it", suggest(200, 100, light = 90).fcpe)
        assertFalse("not there to try", suggest(260, 200).fcpe)
        assertFalse("making the voice is what takes long", suggest(260, 350, light = 160).fcpe)
        assertFalse("the NPU measures the pitch", suggest(260, 200, light = 160, npu = true).fcpe)
        val chosen = suggest(260, 200, light = 160, now = now.copy(fcpe = true)); assertEquals("the user's own choice stays, and is what counts", true to 0, chosen.fcpe to chosen.tier)
    }

    @Test fun clonedVoicesAreJudgedByTheirCheapestStep() {
        assertEquals(listOf(Fit.SMOOTH, Fit.SMOOTH, Fit.TIGHT, Fit.NO), listOf(longArrayOf(90, 60, 40), longArrayOf(200, 140, 96), longArrayOf(200, 150, 120), longArrayOf(400, 300, 200)).map { AiSetup.fit(it) })
    }
}
