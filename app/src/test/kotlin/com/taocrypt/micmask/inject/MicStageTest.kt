package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

class MicStageTest {
    private val sr = 48000
    private fun tone(hz: Float, amp: Float, sec: Float = 1f) = ShortArray((sr * sec).toInt()) { (amp * 32767 * sin(2 * PI * hz * it / sr)).toInt().toShort() }
    /** Level of the middle: a tone that starts or stops at once is a click with every frequency in it */
    private fun db(x: FloatArray): Double { var e = 0.0; val r = x.size / 2 until x.size * 4 / 5; for (i in r) e += x[i].toDouble() * x[i]; return 10 * log10(e / r.count() + 1e-20) }
    private fun db(x: ShortArray) = db(FloatArray(x.size) { x[it] / 32768f })
    private fun stage(c: MicIn) = MicStage(sr).also { it.set(FxChain.neutral().also { p -> c.put(p) }) }
    private fun sim(c: MicSim, x: FloatArray) = OutFilter(sr).also { it.set(FxChain.neutral().also { p -> c.put(p) }) }.let { f -> x.copyOf().also { y -> for (i in 0..y.size - 480 step 480) { val b = y.copyOfRange(i, i + 480); f.process(b, 480); b.copyInto(y, i) } } }

    @Test fun settingsSurviveTheParameterArrayAndSaving() {
        assertTrue("TX_LIVE_FX carries at most 256 values", FxChain.N <= 256)
        val a = MicIn(6f, -50f, 300f, 3400f, true, true, -6f, 2, 0.4f, listOf(1000f to 1200f, 2000f to 2000f))
        assertEquals(a, MicIn.inside(FxChain.neutral().also { a.put(it) })); assertEquals(a, MicIn.of(a.toArray().joinToString(",")))
        val b = MicSim(true, List(12) { it - 6f }, 100f, 8000f, -60f, 0.5f, 0.25f, 3, 0.75f)
        assertEquals(b, MicSim.inside(FxChain.neutral().also { b.put(it) })); assertEquals(b, MicSim.of(b.toArray().joinToString(",")))
        assertEquals(MicIn(), MicIn.of(null)); assertEquals(MicSim(), MicSim.of("")); assertEquals(MicSim(), MicSim.of("x,y")); assertTrue(MicIn.inside(FloatArray(5)).off)
    }

    @Test fun nothingSetChangesNothing() { val x = tone(440f, 0.3f); assertSame(x, stage(MicIn()).process(x)); assertSame(x, stage(MicIn()).offline(x)) }

    @Test fun pushToTalkLetsNothingPastUnlessHeld() {
        fun set(s: MicStage, shut: Boolean, c: MicIn) = s.set(FxChain.neutral().also { c.put(it); it[FxChain.P_SHUT] = if (shut) 1f else 0f })
        // also with a filter that still holds sound from before the button was pressed
        for (c in listOf(MicIn(), MicIn(hp = 500f, lp = 4000f, cut = true))) {
            val x = tone(1000f, 0.5f, 0.01f); val s = MicStage(sr); val hiss = if (c.off) 0 else 12   // a brick wall makes its own hiss (1.5 on average) instead of pure silence
            set(s, true, c); s.reset()
            fun loud() = s.process(x, 480).take(480).maxOf { abs(it.toInt()) }
            repeat(30) { assertTrue("closed", loud() <= hiss) }
            set(s, false, c); val first = s.process(x, 480).copyOf(480); assertTrue("opens without a click", abs(first[0].toInt()) < 300)
            repeat(20) { loud() }; assertEquals("open; behind a brick wall at 70 %", 0.5 * 32767 * (if (c.off) 1.0 else 0.7), loud().toDouble(), 300.0)
            set(s, true, c); repeat(20) { loud() }; repeat(10) { assertTrue("closed again", loud() <= hiss) }
        }
        val x = tone(440f, 0.3f, 0.01f); val s = MicStage(sr); set(s, true, MicIn()); s.reset(); s.process(x, 480); set(s, false, MicIn()); s.process(x, 480)
        assertSame("open = untouched", x, s.process(x, 480))
    }

    @Test fun rangeAndGainAndGate() {
        val band = MicIn(hp = 500f, lp = 4000f, cut = true)
        assertTrue(db(stage(band).offline(tone(200f, 0.3f))) < -75); assertTrue(db(stage(band).offline(tone(8000f, 0.3f))) < -75)
        assertEquals(db(tone(1000f, 0.3f)), db(stage(band).offline(tone(1000f, 0.3f))), 0.5)
        assertEquals(db(tone(1000f, 0.1f)) + 6, db(stage(MicIn(gain = 6f)).offline(tone(1000f, 0.1f))), 0.3)
        val gate = MicIn(gate = -40f)
        assertTrue(db(stage(gate).offline(tone(300f, 0.002f))) < -80); assertEquals(db(tone(300f, 0.2f)), db(stage(gate).offline(tone(300f, 0.2f))), 0.3)
        assertEquals("live = offline", db(stage(gate).offline(tone(300f, 0.2f))), tone(300f, 0.2f).let { x -> val s = stage(gate); val y = ShortArray(x.size); for (i in x.indices step 480) s.process(x.copyOfRange(i, i + 480), 480).copyInto(y, i, 0, 480); db(y) }, 0.3)
    }

    @Test fun curveIsFollowedWithoutDelayAndLoudnessStays() {
        val c = MicSim(true, listOf(-12f, -6f, 0f, 0f, 0f, 4f, 6f, 8f, 10f, 12f, 6f, 0f))
        fun gain(hz: Float) = db(sim(c, FloatArray(sr) { 0.05f * sin(2 * PI * hz * it / sr).toFloat() })) - db(FloatArray(sr) { 0.05f * sin(2 * PI * hz * it / sr).toFloat() })
        val ref = gain(1000f)
        for ((i, hz) in MicSim.BANDS.withIndex()) if (hz >= 120f) assertEquals("$hz Hz", c.curve[i].toDouble(), gain(hz) - ref, 1.5)
        assertEquals("average speech stays as loud", 0f, MicSim.loudness(c.curve.map { it + ref.toFloat() }), 0.5f)
        val click = sim(c, FloatArray(4800).also { it[0] = 0.5f }); assertTrue("delay ${click.indices.maxBy { abs(click[it]) }}", click.indices.maxBy { abs(click[it]) } < 24)
    }

    @Test fun lowRateHasNoHighsAndABoostNeverClips() {
        val old = MicSim(true, rate = 5)   // 8000 Hz
        assertTrue(db(sim(old, FloatArray(sr) { 0.3f * sin(2 * PI * 5000 * it / sr).toFloat() })) < -60)
        val wild = sim(MicSim(true, List(12) { if (it > 6) 24f else -24f }, drive = 1f, comp = 1f, far = 1f), FloatArray(sr) { if (it / 4800 % 2 == 0) sin(2 * PI * 7000 * it / sr).toFloat() else 0f })
        assertTrue(wild.all { abs(it) <= 1f && !it.isNaN() })
        val hiss = sim(MicSim(true, noise = -50f), FloatArray(sr)); assertEquals(-50.0, db(hiss), 3.0)
    }

    @Test fun offMeansUntouched() { val x = FloatArray(4800) { sin(it * 0.1).toFloat() * 0.5f }; assertTrue(sim(MicSim(false, List(12) { 10f }), x).contentEquals(x)); assertFalse(MicSim().on) }

    @Test fun matchFindsTheMicrophoneOfARecording() {
        // noise with the spectrum of average speech, in syllables, recorded with a known microphone
        val speech = listOf(38f, 57.4f, 60.3f, 62.1f, 53.7f, 48.7f, 47.1f, 45.6f, 44.4f, 43.7f, 42.5f, 40.8f).mapIndexed { i, l -> (l - 52f - 10 * log10(MicSim.BANDS[i] / 1000f)).coerceIn(-24f, 24f) }
        val rnd = java.util.Random(3); val noise = FloatArray(sr * 20) { (rnd.nextGaussian() * 0.03).toFloat() }
        val voice = sim(MicSim(true, speech), noise); for (i in voice.indices) voice[i] *= if (i / 9600 % 3 == 2) 0.001f else 1f
        val mic = MicSim(true, listOf(-6f, -5f, -3f, 0f, 0f, 1f, 3f, 4f, 8f, 10f, 4f, 2f))
        val found = MicSim.match(sim(mic, voice), sr); val even = (3..7).map { found.curve[it] - mic.curve[it] }.average()
        for (i in 2..9) assertEquals("${MicSim.BANDS[i]} Hz: ${found.curve}", mic.curve[i].toDouble(), found.curve[i] - even, 3.0)
        assertEquals(20000f, found.lp, 0f)
        val phone = MicSim.match(sim(mic.copy(rate = 5), voice), sr); assertTrue("ends at ${phone.lp}", phone.lp in 3400f..4600f)
        assertTrue(runCatching { MicSim.match(FloatArray(sr * 2), sr) }.isFailure)
    }

    @Test fun phonePresetsAreValid() {
        assertEquals(PhoneMics.ALL.size, PhoneMics.ALL.map { it.name }.toSet().size)
        for (p in PhoneMics.ALL) assertEquals(p.name, p.sim, MicSim.of(p.sim.toArray().joinToString(",")))
        for (b in listOf("Samsung", "Blackview", "Huawei", "Tecno", "Oppo", "Xiaomi")) assertTrue(b, PhoneMics.ALL.count { it.name.startsWith(b) } >= 2)
        assertTrue(PhoneMics.ALL.filter { it.measured }.all { it.name.startsWith("Huawei") || it.name.startsWith("Xiaomi") })
    }
}
