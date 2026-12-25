package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SaidTest {
    private val hop = 480
    private val mic = ShortArray(hop) { 1000 }
    private fun Said.run(blocks: Int) = (0 until blocks).flatMap { process(mic, hop).take(hop) }.map { it.toInt() }

    @Test fun theExpressionReplacesTheMicrophoneAndHandsItBack() {
        val s = Said(48000)
        assertSame("nothing to say: the microphone itself", mic, s.process(mic, hop))
        s.play(ShortArray(3 * hop) { 8000 }, 1f, false); assertTrue(s.busy)
        val x = s.run(5); val g = Said.match(1000 / 32768f)
        assertTrue("no jump at the start", x[0] in 1000..1100)
        x.subList(hop, 3 * hop).forEach { assertEquals(8000 * g, it.toFloat(), 2f) }
        assertEquals("the microphone is back 10 ms after the end", 1000, x[4 * hop])
        assertTrue(!s.busy); assertSame(mic, s.process(mic, hop))
    }

    @Test fun stoppingFadesOutAndANewOneTakesOver() {
        val s = Said(48000)
        s.play(ShortArray(48000) { 8000 }, 1f, true); s.run(150)   // repeats: still there after its end
        assertTrue(s.busy); s.stop()
        val x = s.run(2); assertTrue(x[0] > 1000); assertTrue("no click", x.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) < 40 }); assertEquals(1000, x.last())
        s.play(ShortArray(9 * hop) { 8000 }, 1f, false); val first = s.run(2); s.play(ShortArray(9 * hop) { -8000 }, 1f, false)
        val y = first + s.run(4); assertTrue("no click between the two", y.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) < 40 }); assertTrue(y.last() < 0)
        s.play(ShortArray(0), 1f, false); s.run(2); assertTrue("an empty recording is none", !s.busy)
    }

    @Test fun whatTheAiCantDoMovesToTheHeightOfTheAiVoice() {
        val x = ShortArray(48000) { i -> val t = i / 48000.0; ((1..12).sumOf { kotlin.math.sin(2 * Math.PI * 180 * it * t) / it } * 6000).toInt().toShort() }
        fun hz(a: ShortArray) = MaskFinder.medianHz(FloatArray(a.size) { a[it] / 32768f })
        val man = 2.9f; val woman = 12.4f
        assertSame("already the same voice", x, Said.toVoice(x, true, woman)); assertSame("AI voice not heard yet", x, Said.toVoice(x, true, Float.NaN))
        assertEquals("a woman's sound for a man's AI voice", 180 * Math.pow(2.0, (man - woman) / 12.0), hz(Said.toVoice(x, true, man)).toDouble(), 3.0)
        val up = Said.toVoice(x, false, woman); assertEquals(180 * Math.pow(2.0, (woman - man) / 12.0), hz(up).toDouble(), 5.0)
        assertTrue("nothing cut off at the end", up.size > x.size && up.takeLast(480).all { kotlin.math.abs(it.toInt()) < 50 })
    }

    @Test fun itIsAsLoudAsTheUserTalks() {
        assertEquals(1f, Said.match(0f)); assertEquals(1f, Said.match(Said.SPEECH)); assertEquals(0.5f, Said.match(Said.SPEECH / 2))
        assertEquals("a broken level can't blow it up", 3f, Said.match(1f)); assertEquals("nor can background noise taken for speech make it vanish", 0.25f, Said.match(1e-5f))
        val s = Said(48000); s.play(ShortArray(48000) { 30000 }, 2f, false)
        assertTrue("no wrap-around", s.run(20).all { it > 0 })
    }
}
