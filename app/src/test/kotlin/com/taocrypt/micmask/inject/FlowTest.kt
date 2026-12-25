package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class FlowTest {
    private val sr = 48000; private val n = 480
    private val rnd = Random(3)

    /** Like speech: words of 250 ms with 80 ms between them, a sentence end of [gap] s after every 6th, over quiet noise */
    private fun talk(sec: Double, f0: Double = 130.0, gap: Double = 0.9, amp: Float = 0.1f): FloatArray {
        val x = FloatArray((sec * sr).toInt()); val word = 0.33; val sentence = 6 * word + gap
        for (i in x.indices) {
            val t = i / sr.toDouble() % sentence; val w = t % word
            val e = if (t < 6 * word && w < 0.25) sin(PI * w / 0.25) else 0.0
            x[i] = (amp * e * (sin(2 * PI * f0 * i / sr) + 0.5 * sin(4 * PI * f0 * i / sr) + 0.3 * sin(10 * PI * f0 * i / sr))).toFloat() + rnd.nextGaussian().toFloat() * 0.0004f
        }
        return x
    }
    private inline fun run(x: FloatArray, f: (FloatArray, Int) -> Unit): FloatArray {
        val out = x.copyOf(); val b = FloatArray(n)
        for (k in 0 until x.size / n) { System.arraycopy(x, k * n, b, 0, n); f(b, k); System.arraycopy(b, 0, out, k * n, n) }
        return out
    }
    private fun step(x: FloatArray) = (1 until x.size).maxOf { abs(x[it] - x[it - 1]) }
    private fun blocks(x: FloatArray) = FloatArray(x.size / n) { rms(x, n, it * n) }
    private fun words(x: FloatArray): Int { var c = 0; var up = false; for (r in blocks(x)) { if (!up && r > 0.03f) { up = true; c++ } else if (up && r < 0.01f) up = false }; return c }
    private fun clip(x: FloatArray) = Clip(ShortArray(x.size) { (x[it] * 32767).toInt().toShort() })

    @Test fun rhythmOffChangesNothing() {
        val x = talk(3.0); val r = Rhythm(sr, 1); r.set(0f, 1.5f)
        assertArrayEquals(x, run(x) { b, _ -> r.process(b, n) }, 0f)
    }

    @Test fun rhythmDelaysButLosesNothing() {
        val x = talk(62.0)
        for (max in floatArrayOf(0.5f, 1.5f)) {
            val r = Rhythm(sr, 7); r.set(1f, max); var top = 0; val lags = ArrayList<Int>()
            val y = run(x) { b, _ -> r.process(b, n); assertTrue(r.delay >= 0); top = maxOf(top, r.delay); lags += r.delay }
            println("rhythm max $max: longest ${top / 48} ms, average ${lags.average().toInt() / 48} ms, step in ${step(x)} out ${step(y)}, words ${words(x)} -> ${words(y)}")
            assertTrue("delay ${top / 48.0} ms", top <= max * sr + sr * 0.04); assertTrue(top > max * sr * 0.4)
            assertTrue("click ${step(y)} / ${step(x)}", step(y) < step(x) * 1.6f)
            assertTrue("${words(x)} / ${words(y)}", words(y) in words(x) - 6..words(x))   // the last ones may still be on their way
            // the gaps between words are no longer all the same
            val on = blocks(y).toList().zipWithNext().mapIndexedNotNull { i, (a, b) -> if (a <= 0.02f && b > 0.02f) i else null }.zipWithNext { a, b -> b - a }
            assertTrue("$on", on.filter { it < 60 }.toSet().size >= 6)
        }
    }

    @Test fun rhythmSwitchedOffCatchesUp() {
        val x = talk(12.0); val r = Rhythm(sr, 5); r.set(1f, 1.5f)
        val y = run(x) { b, k -> if (k == 900) r.set(0f, 1.5f); r.process(b, n) }
        assertArrayEquals(x.copyOfRange(901 * n, x.size), y.copyOfRange(901 * n, x.size), 0f)
        assertTrue(step(y) < step(x) * 1.6f)
    }

    /** From the first to the last word of each sentence, s */
    private fun sentences(x: FloatArray): List<Double> {
        val l = ArrayList<Double>(); var from = -1; var last = -1
        blocks(x).forEachIndexed { i, r -> if (r > 0.02f) { if (from < 0) from = i; last = i } else if (from >= 0 && i - last > 40) { l += (last - from + 1) / 100.0; from = -1 } }
        return l
    }

    @Test fun liveSpeedChangesTheSentencesAndCatchesUpInThePauses() {
        fun middle(l: List<Double>) = l.sorted()[l.size / 2]
        val x = talk(40.0, gap = 1.4); val plain = middle(sentences(x))
        for (v in floatArrayOf(0.8f, 1.2f)) {
            val r = Rhythm(sr, 3); r.set(0f, 1.5f, v); var top = 0
            val y = run(x) { b, _ -> r.process(b, n); top = maxOf(top, r.delay) }; val now = middle(sentences(y))
            println("speed $v: a sentence of $plain s takes $now s, longest delay ${top / 48} ms, words ${words(x)} -> ${words(y)}, step ${step(x)} -> ${step(y)}")
            assertEquals(plain / v, now, plain * 0.06); assertTrue("delay ${top / 48} ms", top <= sr * 0.55); assertTrue(step(y) < step(x) * 1.6f)
            assertTrue("${words(x)} / ${words(y)}", words(y) in words(x) - 6..words(x))
        }
    }

    @Test fun stutterSticksAtWordsAndCatchesUpInThePauses() {
        val x = talk(60.0, gap = 3.0); val r = Rhythm(sr, 11); r.set(0f, 1.5f, stutter = 0.6f); var top = 0; var near = 0
        val y = run(x) { b, _ -> r.process(b, n); top = maxOf(top, r.delay); if (r.delay < sr / 20) near++ }
        println("stutter: longest delay ${top / 48} ms, within 50 ms ${near / 60} % of the time, words ${words(x)} -> ${words(y)}, step ${step(x)} -> ${step(y)}")
        assertTrue("delay ${top / 48} ms", top <= sr * 1.54); assertTrue("repeats", words(y) > words(x) * 1.2); assertTrue(step(y) < step(x) * 1.6f); assertTrue("$near", near > 600)
        val s = ShortArray(x.size) { (x[it] * 32767).toInt().toShort() }; assertTrue(Rhythm(sr, 11).also { it.set(0f, 1.5f, stutter = 0.6f) }.offline(s).size > s.size)
    }

    @Test fun breathsAreSoftAndGiveWayToTheVoice() {
        val x = talk(40.0, gap = 0.5)
        fun go(often: Float) = Rhythm(sr, 5).let { r -> r.set(0f, 1.5f, breaths = often, breathDb = -24f); run(x) { b, _ -> r.process(b, n) } }
        assertArrayEquals(x, go(0f), 0f)
        val y = go(1f); val b = blocks(FloatArray(x.size) { y[it] - x[it] }); val v = blocks(x); val said = v.filter { it > 0.03f }.average()
        val starts = (1 until b.size).filter { b[it] > 0f && b[it - 1] == 0f }; val db = 20 * kotlin.math.log10(b.maxOrNull()!! / said)
        println("breaths: ${starts.size} in 40 s after ${sentences(x).size} sentences, loudest $db dB against the voice")
        assertTrue("one in 1.5 s of voice: ${starts.size}", starts.size in sentences(x).size / 2 - 1..sentences(x).size); assertEquals(-24.0, db, 4.0)
        assertTrue("none over a word", (4 until b.size).none { b[it] > 0f && (0..4).all { k -> v[it - k] > 0.02f } })
        val s = ShortArray(x.size) { (x[it] * 32767).toInt().toShort() }; assertEquals(s.size, Rhythm(sr, 5).also { it.set(0f, 1.5f, breaths = 1f) }.offline(s).size)
    }

    @Test fun coverFillsTheGapAndEndsAtAPause() {
        val c = Cover(sr, 2); val none = talk(1.0); assertFalse(c.request())
        assertArrayEquals(none, run(none) { b, _ -> c.process(b, n, missing = true, ready = false) }, 0f)
        val a = clip(talk(6.0, 150.0, amp = 0.3f)); val b2 = clip(talk(6.0, 90.0, amp = 0.02f)); assertTrue(a.pauses.isNotEmpty())
        c.load(listOf(a, b2)); c.after = 400
        // 6 s of voice, then nothing for 5 s although the user speaks, then the voice is back
        val x = talk(16.0); for (i in 6 * sr until 11 * sr) x[i] = 0f
        var from = -1; var to = -1
        val y = run(x) { b, k -> val gap = k in 600 until 1100; c.process(b, n, gap, !gap); if (c.active && from < 0) from = k; if (c.active) to = k }
        println("cover from ${from * 10} ms to ${to * 10} ms, step ${step(x)} -> ${step(y)}")
        assertTrue("$from", from in 635..650); assertTrue("$to", to in 1100..1360)
        assertArrayEquals(x.copyOfRange((to + 2) * n, x.size), y.copyOfRange((to + 2) * n, x.size), 0f)   // the block after the last active one still fades
        assertTrue(step(y) < step(x) * 2.5f)
        val mid = blocks(y).toList().subList(from + 10, 1090).sortedDescending().take(150).average(); val own = blocks(x).toList().subList(0, 600).sortedDescending().take(200).average()
        assertTrue("level $mid against $own", mid / own in 0.5..2.0)
    }

    @Test fun coverOnRequestStopsOnRequestAndDoesNotRepeat() {
        val c = Cover(sr, 4); val a = clip(talk(3.0, 200.0)); val b = clip(talk(3.0, 90.0)); c.load(listOf(a, b)); val z = FloatArray(n)
        fun pitch(x: FloatArray): Int { var k = 0; for (i in 1 until x.size) if (x[i - 1] < 0 && x[i] >= 0) k++; return k }
        fun rate(x: FloatArray) = (0 until x.size / n).map { x.copyOfRange(it * n, it * n + n) }.filter { rms(it, n) > 0.03f }.let { l -> l.sumOf { pitch(it) } / (l.size * n.toFloat()) }
        val middle = (rate(talk(3.0, 200.0)) + rate(talk(3.0, 90.0))) / 2; val seen = ArrayList<Boolean>()
        repeat(6) {
            assertTrue(c.request()); val heard = ArrayList<Float>(); var k = 0
            do { z.fill(0f); c.process(z, n, false, true); if (rms(z, n) > 0.03f) heard += z.toList(); k++ } while (c.active && k < 600)
            assertTrue("ends by itself", k < 500); assertTrue(heard.size > sr / 4); seen += rate(heard.toFloatArray()) > middle
        }
        assertTrue("$seen", seen.zipWithNext().all { (p, q) -> p != q })
        c.request(); repeat(50) { z.fill(0f); c.process(z, n, false, false) }; c.request(); var k = 0
        while (c.active) { z.fill(0f); c.process(z, n, false, false); k++; assertTrue(k < 260) }
    }

    @Test fun recordingsGetTheRhythmToo() {
        val x = talk(20.0); val s = ShortArray(x.size) { (x[it] * 32767).toInt().toShort() }
        assertTrue(s === Rhythm(sr, 1).also { it.set(0f, 1.5f) }.offline(s))
        val y = Rhythm(sr, 1).also { it.set(0.6f, 1.5f) }.offline(s); val f = FloatArray(y.size) { y[it] / 32767f }
        assertEquals("every word is still there", words(x), words(f)); assertTrue("${x.size} -> ${y.size}", y.size > x.size && y.size < x.size + 2 * sr)
    }

    @Test fun settingsTravelWithTheParameters() {
        val c = FlowCfg(0.35f, 2.2f, 3, -18f, 1.5f, 12f, 800f, 1.1f, 0.6f, -30f); val p = FxChain.neutral().also { c.put(it) }
        assertEquals("saved by an older version", c.copy(speed = 1f, air = 0f, airDb = -24f), FlowCfg.of("0.35,2.2,3,-18,1.5,12,800"))
        assertEquals(c, FlowCfg.inside(p)); assertEquals(c, FlowCfg.of(c.toArray().joinToString(",")))
        assertEquals(FlowCfg(), FlowCfg.inside(FxChain.neutral())); assertEquals(FlowCfg(), FlowCfg.of(null)); assertEquals(FlowCfg(), FlowCfg.of("x,,NaN"))
        // the analytics switch turns up, never down
        VoicePresets.protect(p, false, false, true); assertEquals(0.5f, FlowCfg.inside(p).rhythm, 0f); assertEquals(1f, p[FxChain.P_NO_UM], 0f); assertEquals(2f, p[FxChain.P_OUT_NORM], 0f)
        c.copy(rhythm = 0.9f).put(p); VoicePresets.protect(p, true, true, true); assertEquals(0.9f, FlowCfg.inside(p).rhythm, 0f)
    }

    @Test fun talkTimeFillsOnlyThePauses() {
        val x = talk(5.0).copyOf(20 * sr); for (i in 5 * sr until 20 * sr) x[i] = rnd.nextGaussian().toFloat() * 0.0004f
        val again = talk(3.0); System.arraycopy(again, 0, x, 17 * sr, again.size)
        val off = TalkTime(sr, 1); off.set(0, -20f, 1f, 6f); assertArrayEquals(x, run(x) { b, _ -> off.process(b, n) }, 0f)
        val t = TalkTime(sr, 1); t.set(1, -20f, 1.5f, 6f); val y = run(x) { b, _ -> t.process(b, n) }
        val add = blocks(FloatArray(x.size) { y[it] - x[it] }); val own = blocks(x).toList().subList(0, 450).max()
        val busy = add.indices.filter { add[it] > own * 0.005f }
        println("talk time: ${busy.size * 10} ms filled from ${busy.first() * 10} ms, level ${add.max() / own}")
        assertTrue("starts in the pause", busy.first() in 560..700); assertTrue("at most 6 s", busy.size in 200..620)
        assertTrue("quiet", add.max() < own * 0.35f); assertTrue("gives way", busy.none { it > 17 * 100 + 12 }); assertTrue(step(y) < step(x) * 1.3f)
        val c = TalkTime(sr, 1); c.set(2, -20f, 1f, 6f); assertArrayEquals("no recordings, nothing to add", x, run(x) { b, _ -> c.process(b, n) }, 0f)
    }
}
