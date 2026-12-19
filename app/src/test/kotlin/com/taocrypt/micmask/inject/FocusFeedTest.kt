package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class FocusFeedTest {
    private val hop = 480
    private val prime = 1440
    private fun tone(block: Int) = ShortArray(hop) { (8000 * sin(2 * PI * 200 * (block * hop + it) / 48000)).toInt().toShort() }
    /** Like voice focus: 16 ms portions, [late] blocks behind; nothing at all while [stall] */
    private class Portions(val late: Int) : (ShortArray) -> ShortArray {
        var stall = false; private var q = ShortArray(0)
        override fun invoke(x: ShortArray): ShortArray {
            q += x
            val n = if (stall) 0 else maxOf(0, q.size - late * 480) / 768 * 768
            return q.copyOf(n).also { q = q.copyOfRange(n, q.size) }
        }
    }
    private fun step(y: ShortArray) = (1 until y.size).maxOf { abs(y[it] - y[it - 1]) }

    @Test fun unevenPortionsComeOutWhole() {
        val f = FocusFeed(prime, Portions(1)); val x = ArrayList<Short>(); val y = ArrayList<Short>(); val rnd = java.util.Random(1)
        repeat(300) { val t = ShortArray(hop) { (rnd.nextInt(16000) - 8000).toShort() }; x += t.toList(); y += f.process(t).toList() }
        val lag = (0 until 6000).first { d -> (20000 until 20200).all { y[it] == x[it - d] } }
        assertTrue("delay $lag", lag < 48 * 65)
        for (i in 10000 until y.size) assertEquals(x[i - lag], y[i])   // nothing lost, repeated or patched
    }

    @Test fun dryMeansSilenceWithoutAClickAndTheDelayComesBack() {
        val p = Portions(1); val f = FocusFeed(prime, p); val y = ArrayList<Short>(); var b = 0
        fun run(n: Int, quiet: Boolean = false) = repeat(n) { y += f.process(if (quiet) ShortArray(hop) else tone(b)).toList(); b++ }
        run(50); p.stall = true; run(15)
        assertTrue("silence, not the microphone", y.takeLast(hop).all { it.toInt() == 0 })
        p.stall = false; run(50)
        assertTrue("no click: ${step(y.toShortArray())}", step(y.toShortArray()) < 900)
        run(60, quiet = true)
        val at = y.size; run(30)
        val delay = (at until y.size).first { abs(y[it].toInt()) > 500 } - at
        assertTrue("delay after the pause $delay", delay < 48 * 75)
    }

    @Test fun aLongBacklogIsCutAndResetForgetsIt() {
        val p = Portions(0); val f = FocusFeed(prime, p)
        repeat(20) { f.process(tone(it)) }; p.stall = true; repeat(60) { f.process(tone(it)) }; p.stall = false
        repeat(3) { f.process(tone(it)) }
        assertTrue(f.on); f.reset(); assertTrue(!f.on)
        p.stall = true
        assertTrue(f.process(tone(0)).all { it.toInt() == 0 })
    }
}
