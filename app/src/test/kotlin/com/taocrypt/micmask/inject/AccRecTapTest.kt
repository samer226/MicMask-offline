package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** test15: tap point for returning the floating window recording with mixed-in backing: delay alignment, real mic and backing same length, auto close on time limit / nobody pulling, no writes after close; mix soft limiting */
class AccRecTapTest {
    private val sr = 48000
    private val hop = sr / 100

    private fun acc(n: Int, start: Int) = FloatArray(n) { ((start + it) % 1000) / 1000f * 0.5f }

    @Test fun offWritesNothing() {
        val t = AccRecTap(sr)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 0, hop, 0)
        val (m, a) = t.pull(sr, 0)
        assertNull(m); assertEquals(0, a.size)
    }

    @Test fun micAndAccSameLengthAndDelayed() {
        val t = AccRecTap(sr)
        t.start(60_000, true, 0)
        val d = 3 * hop   // 30 ms
        var pos = 0
        for (b in 0 until 10) {
            val mic = ShortArray(hop) { (b * 100 + 1).toShort() }
            t.write(mic, acc(hop, pos), true, 1f, d, hop, b * 10L)
            pos += hop
        }
        val (m, a) = t.pull(sr, 100)
        assertEquals(10 * hop, a.size); assertEquals(a.size, m!!.size)
        assertEquals(d, t.appliedDelay)
        // the first d samples are the 0s in the delay line, then the backing from the start
        for (i in 0 until d) assertEquals(0, a[i].toInt())
        for (i in 0 until 200) assertEquals((acc(1, i)[0] * 32767f).toInt(), a[d + i].toInt())
        // the real mic is not delayed
        assertEquals(1, m[0].toInt()); assertEquals(901, m[9 * hop].toInt())
    }

    @Test fun gainAppliedAndAccOnlyIgnoresDelay() {
        val t = AccRecTap(sr)
        t.start(60_000, false, 0)
        val x = FloatArray(hop) { 0.5f }
        t.write(null, x, true, 0.5f, 5 * hop, hop, 0)
        val (m, a) = t.pull(sr, 0)
        assertNull(m)
        assertEquals(hop, a.size)
        assertEquals((0.25f * 32767f).toInt(), a[0].toInt())
        assertEquals(0, t.appliedDelay)
    }

    @Test fun accOffWritesSilence() {
        val t = AccRecTap(sr)
        t.start(60_000, true, 0)
        t.write(ShortArray(hop) { 7 }, acc(hop, 0), false, 1f, 0, hop, 0)
        val (m, a) = t.pull(sr, 0)
        assertEquals(hop, a.size); assertTrue(a.all { it.toInt() == 0 }); assertEquals(7, m!![0].toInt())
    }

    @Test fun smallDelayChangeNotFollowedLargeIs() {
        val t = AccRecTap(sr)
        t.start(60_000, true, 0)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 4800, hop, 0)
        assertEquals(4800, t.appliedDelay)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 4800 + sr * 10 / 1000, hop, 10)   // +10 ms: do not follow
        assertEquals(4800, t.appliedDelay)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 4800 + sr * 50 / 1000, hop, 20)   // +50 ms: follow
        assertEquals(4800 + sr * 50 / 1000, t.appliedDelay)
    }

    @Test fun idleAutoStop() {
        val t = AccRecTap(sr)
        t.start(60_000, true, 0)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 0, hop, 1000)
        assertTrue(t.on)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 0, hop, AccRecTap.IDLE_MS + 1)
        assertFalse(t.on); assertEquals(AccRecTap.STOP_IDLE, t.stopReason)
        assertEquals(0, t.pull(sr, AccRecTap.IDLE_MS + 2).second.size)
    }

    @Test fun deadlineAutoStopAndCap() {
        val t = AccRecTap(sr)
        t.start(Long.MAX_VALUE, true, 0)   // upper limit MAX_MS
        var now = 0L
        while (now < AccRecTap.MAX_MS + 1000) { t.pull(1, now); now += 1000; if (!t.on) break; t.checkExpire(now) }
        assertFalse(t.on); assertEquals(AccRecTap.STOP_DEADLINE, t.stopReason)
    }

    @Test fun stopByApp() {
        val t = AccRecTap(sr)
        t.start(60_000, true, 0)
        t.stop()
        assertFalse(t.on); assertEquals(AccRecTap.STOP_APP, t.stopReason)
        t.write(ShortArray(hop), acc(hop, 0), true, 1f, 0, hop, 0)
        assertEquals(0, t.pull(sr, 0).second.size)
    }

    @Test fun mixSoftClipAndShortAcc() {
        val v = ShortArray(4) { 10000 }
        val a = shortArrayOf(5000, 30000)
        val out = ShortArray(4)
        val pk = AccRecMix.mix(v, a, 2, out, 4)
        assertEquals(15000f, out[0].toFloat(), 1f)
        assertTrue(out[1] < 32767 && out[1] > 31000)   // soft limit
        assertEquals(10000, out[2].toInt()); assertEquals(10000, out[3].toInt())
        assertEquals(out[1].toInt(), pk)
        // no backing = as is
        val o2 = ShortArray(4); AccRecMix.mix(v, null, 0, o2, 4); assertEquals(10000, o2[0].toInt())
    }
}
