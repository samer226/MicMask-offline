package com.taocrypt.micmask.inject

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LooperTest {
    private val sr = 48000; private val hop = 480
    /** Runs [x] (or silence) through the looper; the sound the others hear */
    private fun Looper.feed(x: FloatArray) = x.copyOf().also { y ->
        for (o in 0..y.size - hop step hop) { val b = y.copyOfRange(o, o + hop); process(b, hop); b.copyInto(y, o) } }
    private fun Looper.silence(n: Int) = feed(FloatArray(n))
    private fun sine(n: Int, hz: Double, amp: Float = 0.3f) = FloatArray(n) { amp * sin(2 * PI * hz * it / sr).toFloat() }
    private fun level(y: FloatArray, hz: Double, a: Int = 0, b: Int = y.size): Double {
        var re = 0.0; var im = 0.0; for (i in a until b) { re += y[i] * kotlin.math.cos(2 * PI * hz * i / sr); im += y[i] * sin(2 * PI * hz * i / sr) }
        return 2 * kotlin.math.hypot(re, im) / (b - a)
    }

    @Test fun recordsLoopsOverdubsAndUndoes() {
        val l = Looper(sr); val n = sr
        val x = sine(n, 200.0)
        assertArrayEquals("nothing before the first recording", x, l.feed(x), 0f)
        l.command(Looper.OP_REC); assertArrayEquals("recording does not change the voice", x, l.feed(x), 0f); assertEquals(Looper.REC, l.state)
        l.command(Looper.OP_REC)
        val one = l.silence(2 * n)
        assertEquals(Looper.PLAY, l.state); assertEquals(n, l.len)
        for (i in 500 until 2 * n) if (i !in n until n + 500) assertEquals("sample $i", x[i % n], one[i], 1e-4f)
        l.command(Looper.OP_REC); l.feed(sine(n, 500.0)); l.command(Looper.OP_REC)
        val two = l.silence(n)
        assertTrue(abs(level(two, 200.0) - 0.3) < 0.01 && abs(level(two, 500.0) - 0.3) < 0.01)
        assertTrue(l.canUndo && !l.undone)
        l.command(Looper.OP_UNDO); val undone = l.silence(n)
        assertTrue("undo: ${level(undone, 500.0)}", level(undone, 500.0) < 0.005 && level(undone, 200.0) > 0.29 && l.undone)
        l.command(Looper.OP_UNDO); assertTrue("redo", level(l.silence(n), 500.0) > 0.29)
        l.command(Looper.OP_STOP); l.silence(hop * 4); assertTrue(l.silence(n).all { it == 0f }); assertEquals(Looper.STOPPED, l.state)
        l.command(Looper.OP_RESTART); assertEquals(x[2400], l.silence(n)[2400] - sine(n, 500.0)[2400], 1e-3f)
        l.command(Looper.OP_CLEAR); l.silence(hop * 4); assertTrue(l.silence(n).all { it == 0f }); assertEquals(Looper.EMPTY, l.state)
    }

    @Test fun nothingOfTheVoiceIsLeftAfterClearOrANewSession() {
        for (wipe in listOf<(Looper) -> Unit>({ it.command(Looper.OP_CLEAR); it.silence(hop) }, { it.reset() })) {
            val l = Looper(sr); l.command(Looper.OP_REC); l.feed(sine(sr, 200.0)); wipe(l)
            val f = Looper::class.java.getDeclaredField("takes").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") assertTrue((f.get(l) as Lazy<Array<FloatArray>>).value.all { a -> a.all { it == 0f } })
        }
    }

    @Test fun recordingEndsByItselfAndASlipOfTheFingerIsNoLoop() {
        val l = Looper(sr); l.command(Looper.OP_REC); l.silence(hop * 5); l.command(Looper.OP_REC); l.silence(hop); assertEquals(Looper.EMPTY, l.state)
        l.command(Looper.OP_REC); l.feed(FloatArray((Looper.MAX_S + 1) * sr) { 0.1f })
        assertEquals(Looper.PLAY, l.state); assertEquals(Looper.MAX_S * sr, l.len)
    }

    @Test fun jumpsDoNotClickAndLoudOverdubsDoNotClip() {
        // 190.3 Hz does not fit the loop: its seam, and every scatter step, would be a jump
        val l = Looper(sr); val x = sine(sr, 190.3); val own = (1 until sr).maxOf { abs(x[it] - x[it - 1]) }
        l.command(Looper.OP_REC); l.feed(x); l.command(Looper.OP_REC)
        for (t in 0..Looper.TYPES) {
            l.scatter = t; val y = l.silence(2 * sr)
            val jump = (1 until y.size).maxOf { abs(y[it] - y[it - 1]) }
            assertTrue("type $t: step $jump, the tone itself $own", jump < own * 2 && y.all { it.isFinite() && abs(it) < 0.7f })
        }
        l.scatter = 0; repeat(6) { l.command(Looper.OP_REC); l.feed(sine(sr, 190.3, 0.9f)); l.command(Looper.OP_REC) }
        assertTrue(l.silence(sr).all { abs(it) <= 1f })
    }

    @Test fun scatterPlaysTheStepsItNamesAndDepthSetsHowMany() {
        // step k of the loop holds the value (k + 1) / 100
        val l = Looper(sr); val step = sr / Looper.STEPS
        l.command(Looper.OP_REC); l.feed(FloatArray(sr) { (it / step + 1) / 100f }); l.command(Looper.OP_REC); l.silence(sr)
        fun heard() = l.silence(sr).let { y -> (0 until Looper.STEPS).map { Math.round(y[it * step + step - 100] * 100) - 1 } }
        val asRecorded = (0..15).toList()
        assertEquals(asRecorded, heard())
        l.scatter = 1; assertEquals(asRecorded.map { it / 2 * 2 }, heard())
        l.scatter = 8; assertEquals(asRecorded.reversed(), heard())
        l.scatter = 9; assertTrue("half of every step is silent", heard().all { it == -1 })
        l.scatter = 8
        val changed = (0..Looper.DEPTHS).map { d -> l.depth = d; heard().filterIndexed { k, v -> v != k }.size }
        assertTrue("depth $changed", changed.first() == 0 && changed.last() == 16 && changed == changed.sorted())
        assertEquals(19, Looper.TYPES)
    }

    @Test fun loopLengthGivesTheTempo() {
        assertEquals(120f, Looper.bpm(2000), 0.01f); assertEquals(120f, Looper.bpm(4000), 0.01f); assertEquals(100f, Looper.bpm(600), 0.01f)
        for (ms in 100..24000 step 37) assertTrue(Looper.bpm(ms) in 80f..160f)
    }
}
