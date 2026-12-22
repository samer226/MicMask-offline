package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit tests of the plain DSP of high-frequency restoration (BweDsp / BweStream), JVM only */
class BweDspTest {
    private fun noise(n: Int, seed: Long = 1): FloatArray { val r = java.util.Random(seed); return FloatArray(n) { (r.nextGaussian() * 0.2).toFloat() } }

    @Test fun stftIstftRoundTrip() {
        val x = noise(512 * 40)
        val (re, im, t) = BweDsp.stft(x)
        assertEquals(40, t)
        val y = BweDsp.istft(re, im, t)
        assertEquals(x.size, y.size)
        var e = 0.0
        for (i in x.indices) e = maxOf(e, abs((x[i] - y[i]).toDouble()))
        assertTrue("largest round-trip error $e", e < 1e-5)
    }

    @Test fun melShape() {
        val x = FloatArray(512 * 37) { (0.3 * sin(2 * PI * 440 * it / 48000)).toFloat() }
        val m = BweDsp.mel(x)
        assertEquals(80 * 37, m.size)
        assertEquals(37, BweDsp.frames(x.size))
        assertTrue(m.all { it.isFinite() && it >= kotlin.math.ln(1e-5f) - 1e-4f })
        // 440 Hz falls into the low mel bands: far more energy there than in the high ones
        val t = 37
        val lo = (0 until t).map { m[5 * t + it] }.average(); val hi = (0 until t).map { m[75 * t + it] }.average()
        assertTrue("lo=$lo hi=$hi", lo > hi + 3)
        // filters: bins above fmax 8000 have weight 0 (built for 44100, bin spacing 22050/1024)
        val maxBin = BweDsp.MEL_FB.maxOf { it.lo + it.w.size }
        assertTrue("highest non-zero bin $maxBin", maxBin * 22050.0 / 1024 <= 8000.0 + 22050.0 / 1024)
    }

    @Test fun lrSumIsAllPass() {
        val lr = LinkwitzRiley4()
        val n = 8192
        val imp = FloatArray(n).also { it[0] = 1f }
        val h = lr.merge(imp, imp)
        val f = Fft(n); val re = DoubleArray(n) { h[it].toDouble() }; val im = DoubleArray(n)
        f.transform(re, im, false)
        var worst = 0.0
        for (b in 1 until n / 2) { val db = 20 * log10(sqrt(re[b] * re[b] + im[b] * im[b])); worst = maxOf(worst, abs(db)) }
        assertTrue("LR4 low-pass + high-pass, magnitude deviation $worst dB", worst < 0.01)
        // each path alone: -6 dB at the cutoff frequency
        val lr2 = LinkwitzRiley4(); val lp = FloatArray(n) { lr2.low(imp[it]) }
        val r2 = DoubleArray(n) { lp[it].toDouble() }; val i2 = DoubleArray(n); f.transform(r2, i2, false)
        val b8 = (8000.0 / 48000 * n).toInt()
        val db8 = 20 * log10(sqrt(r2[b8] * r2[b8] + i2[b8] * i2[b8]))
        assertEquals(-6.02, db8, 0.1)
    }

    @Test fun crossFadeNoJump() {
        val xf = 480                                            // 10 ms
        val j = OverlapJoin(xf)
        val out = ArrayList<Float>()
        // Every block has the same sine but with a different DC offset (as if neighboring windows gave different results); blocks of different length (blocks as they come)
        var pos = 0
        for ((k, len) in listOf(5632, 6144, 5632, 6144, 5632, 6144).withIndex()) {
            val off = if (k % 2 == 0) 0.05f else -0.05f
            val p0 = pos
            val seg = FloatArray(len + xf) { i -> (0.5 * sin(2 * PI * 300 * (p0 + i) / 48000)).toFloat() + off }
            val o = j.add(seg); assertEquals(len, o.size); out += o.toList(); pos += len
        }
        var maxStep = 0f
        for (i in 1 until out.size) maxStep = maxOf(maxStep, abs(out[i] - out[i - 1]))
        // the sine itself changes by at most 0.5·2π·300/48000 ≈ 0.0196 per sample; the DC jump of 0.1 is faded to about 0.1/480
        assertTrue("largest difference between neighbors $maxStep", maxStep < 0.0196f + 0.1f / xf * 2)
        // with the same content (no offset) the joined result equals the original signal
        val j2 = OverlapJoin(xf); val sig = { i: Int -> (0.3 * sin(i * 0.01)).toFloat() }
        val o2 = ArrayList<Float>(); var q = 0
        for (len in listOf(1536, 2048, 1024, 3072)) { val q0 = q; o2 += j2.add(FloatArray(len + xf) { sig(q0 + it) }).toList(); q += len }
        for (i in o2.indices) assertEquals(sig(i), o2[i], 1e-6f)
        // missing block: hands out the tail of the previous block (covers the first xf samples of the next), then no crossfade any more
        val j3 = OverlapJoin(xf)
        j3.add(FloatArray(1000 + xf) { 1f })
        assertEquals(xf, j3.miss()!!.size)
        assertNull(j3.miss())
    }

    @Test fun geoLagAndCut() {
        val g = BweGeo(512, 512 * 12, 4608 - 480, 480)
        assertEquals(4608 + 511, g.lag)                         // 106.6 ms
        assertEquals(0L, g.cut(4608 + 511))
        assertEquals(512L, g.cut(4608 + 512))
        val n = BweGeo(3, 960, 0, 240)
        assertEquals(242, n.lag)                                // 5 ms
        assertEquals(5760L - 240, n.cut(5760))
        // only has to be a multiple of grid
        assertTrue(runCatching { BweGeo(512, 1000, 32, 480) }.isFailure)
    }

    @Test fun guardDegrades() {
        val g = BweGuard(listOf(BweLevel.LAVASR, BweLevel.NOVASR, BweLevel.PLAIN), 3)
        assertNull(g.onBlock(400.0, 320.0)); assertNull(g.onBlock(400.0, 320.0))
        assertNull(g.onBlock(100.0, 320.0))                    // not continuous, cleared
        assertNull(g.onBlock(400.0, 320.0)); assertNull(g.onBlock(400.0, 320.0))
        assertEquals(BweLevel.NOVASR, g.onBlock(400.0, 320.0))
        assertEquals(BweLevel.PLAIN, g.onError())
        assertNull(g.onError()); assertNull(g.onBlock(999.0, 1.0))
        assertEquals(BweLevel.PLAIN, g.level)
    }

    private val lavaGeo = BweGeo(512, 1024, 32, 480)            // 512 on the right, delay 1023
    private val novaGeo = BweGeo(3, 960, 0, 240)                // delay 242
    private fun feed(s: BweStream, x16: FloatArray, chunk: Int = 1920): FloatArray {
        val out = ArrayList<Float>(); var i = 0
        while (i < x16.size) { val n = minOf(chunk, x16.size - i); out += s.process(x16.copyOfRange(i, i + n)).toList(); i += n }
        return out.toFloatArray()
    }

    @Test fun streamDegradesAndKeepsAudio() {
        var lavaCalls = 0
        val slow = BweModel { w48, _ -> lavaCalls++; Thread.sleep(45); w48.copyOf() }
        val nova = BweModel { _, _ -> throw IllegalStateException("error of the fake model") }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slow, BweLevel.NOVASR to nova), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo),
            degradeN = 3, async = false, waitMax = 30.0, log = { logs += it })
        assertEquals(1023, s.delay)
        val x16 = FloatArray(16000) { (0.3 * sin(2 * PI * 200 * it / 16000)).toFloat() }
        val out = feed(s, x16, 640)
        assertEquals(x16.size * 3, out.size)
        assertEquals(BweLevel.PLAIN, s.level)
        assertEquals(2, s.degrades)
        assertEquals(3, lavaCalls)
        assertEquals("no extra delay any more after stepping down to plain resampling", 0, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("LAVASR → NOVASR") } && logs.any { it.contains("NOVASR → PLAIN") })
        assertTrue(logs.joinToString(), logs.any { it.contains("switched to NOVASR (automatic") } && logs.any { it.contains("switched to PLAIN (automatic") })
        // Output after stepping down ≈ plain resampling: there is sound, no pop, and no click at the jump (the difference between neighbors stays about that of the sine itself)
        val tail = out.copyOfRange(out.size / 2, out.size)
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size)
        assertTrue("rms $rms", rms in 0.15..0.25)
        assertTrue(out.all { abs(it) < 0.45f })
        var step = 0f
        for (i in 1 until out.size) step = maxOf(step, abs(out[i] - out[i - 1]))
        assertTrue("largest difference between neighbors $step", step < 0.02f)            // 0.3·2π·200/48000 ≈ 0.008, plus ≤ 0.6/480 for the fade at the jump
    }

    @Test fun streamIdentityModelIsTransparent() {
        // The model returns its input unchanged → restored path = plain path, so the output should equal "plain resampling, delayed, through the all-pass"
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.LAVASR to id), mapOf(BweLevel.LAVASR to lavaGeo), async = false)
        val ref = BweStream(emptyMap(), emptyMap(), async = false)   // only PLAIN, delay 0
        assertEquals(0, ref.delay)
        val x16 = FloatArray(24000) { (0.3 * sin(2 * PI * 330 * it / 16000)).toFloat() }
        val a = feed(s, x16); val b = feed(ref, x16)
        val d = s.delay
        var e = 0.0
        for (t in d until a.size) e = maxOf(e, abs((a[t] - b[t - d]).toDouble()))
        for (t in 0 until d) e = maxOf(e, abs(a[t].toDouble()))
        assertTrue("identity model and plain path differ by at most $e", e < 1e-4)
        assertEquals(0L, s.misses)
    }

    /** The restored path has a 12 kHz component (phase by the index in the window; all windows start at multiples of 512, so the blocks agree) */
    private fun hfModel(slowOn: Int = -1, slowMs: Long = 0): BweModel {
        var real = 0
        return BweModel { w48, _ ->
            if (w48.any { it != 0f }) { real++; if (real == slowOn) Thread.sleep(slowMs) }
            FloatArray(w48.size) { i -> w48[i] + 0.1f * (if (i % 4 < 2) 1f else -1f) }
        }
    }
    private fun maxEnvStep(x: FloatArray, from: Int): Float {
        // peak of every 4 samples, looking at the change between neighbors (a hard cut of the 12 kHz component would jump by ~0.1 at once)
        var prev = -1f; var worst = 0f; var i = from
        while (i + 4 <= x.size) { var m = 0f; for (k in i until i + 4) m = maxOf(m, abs(x[k])); if (prev >= 0) worst = maxOf(worst, abs(m - prev)); prev = m; i += 4 }
        return worst
    }

    @Test fun missFadesOutInsteadOfCutting() {
        // asynchronous: block 3 takes 300 ms, longer than the waiting limit → dropout; the high tones should fade out within the tail and fade in later, without a hard cut
        val s = BweStream(mapOf(BweLevel.LAVASR to hfModel(3, 300)), mapOf(BweLevel.LAVASR to lavaGeo), async = true, waitMin = 5.0, waitMax = 40.0)
        val x16 = FloatArray(16000 * 2) { 1e-4f }               // nearly silent input: only the restored high tones are left in the output
        val out = feed(s, x16)
        s.close()
        assertTrue("断流 ${s.misses}", s.misses >= 1)
        val st = maxEnvStep(out, s.delay)
        assertTrue("largest jump of the high-frequency envelope $st", st < 0.02f)
    }

    @Test fun levelSwitchDropsDelayWithoutClick() {
        // LavaSR too slow, steps down to NovaSR: the delay goes from 1023 to 242, crossfade at the jump
        val slowLava = BweModel { w48, _ -> Thread.sleep(35); w48.copyOf() }
        val nova = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slowLava, BweLevel.NOVASR to nova), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo),
            degradeN = 2, async = false, waitMax = 20.0, log = { logs += it })
        val x16 = FloatArray(16000 * 2) { (0.3 * sin(2 * PI * 330 * it / 16000)).toFloat() }
        val out = feed(s, x16)
        assertEquals(x16.size * 3, out.size)
        assertEquals(BweLevel.NOVASR, s.level)
        assertEquals(242, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("extra delay 21 → 5ms") })
        var step = 0f
        for (i in 1 until out.size) step = maxOf(step, abs(out[i] - out[i - 1]))
        assertTrue("largest difference between neighbors $step", step < 0.02f)
        // after the switch the same as the plain path (delay 242)
        val ref = feed(BweStream(emptyMap(), emptyMap(), async = false), x16)
        var e = 0.0
        for (t in out.size / 2 until out.size) e = maxOf(e, abs((out[t] - ref[t - 242]).toDouble()))
        assertTrue("differs from the plain path after the switch by $e", e < 1e-3)
    }

    @Test fun resetKeepsLevelDelay() {
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.NOVASR to id), mapOf(BweLevel.NOVASR to novaGeo), async = false)
        assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        feed(s, FloatArray(4000) { 0.1f }); s.reset()
        val o = s.process(FloatArray(1920) { 0.2f })
        assertEquals(5760, o.size)
        for (t in 0 until 242) assertEquals(0f, o[t], 0f)      // the first delay samples are silent
    }

    private fun feedQ(s: BweStream, x16: FloatArray, quiet: Boolean, chunk: Int = 1920): FloatArray {
        val out = ArrayList<Float>(); var i = 0
        while (i < x16.size) { val n = minOf(chunk, x16.size - i); out += s.process(x16.copyOfRange(i, i + n), quiet).toList(); i += n }
        return out.toFloatArray()
    }
    private fun maxStep(x: FloatArray): Float { var m = 0f; for (i in 1 until x.size) m = maxOf(m, abs(x[i] - x[i - 1])); return m }
    private fun sine(n: Int, f: Double = 330.0) = FloatArray(n) { (0.3 * sin(2 * PI * f * it / 16000)).toFloat() }

    @Test fun userOffOnSwitchNoJump() {
        // on → off: plain resampling at once, delay 0; off → on: the delay goes back to 1023; both jumps are crossfaded, no click
        val id = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to id), mapOf(BweLevel.LAVASR to lavaGeo), async = false, log = { logs += it })
        val x = sine(48000)
        val a = feed(s, x.copyOfRange(0, 16000))
        s.select(BweChoice.OFF)
        val b = feed(s, x.copyOfRange(16000, 32000))
        assertEquals(BweLevel.PLAIN, s.level); assertEquals(0, s.delay)
        assertEquals("high-frequency restoration off", s.stats())
        assertEquals(0L, s.waitP50())
        assertTrue(logs.joinToString(), logs.any { it.contains("user chose AUTO → OFF") } && logs.any { it.contains("(user, LAVASR → off), extra delay 21 → 0ms") })
        s.select(BweChoice.AUTO)
        val c = feed(s, x.copyOfRange(32000, 48000))
        assertEquals(BweLevel.LAVASR, s.level); assertEquals(1023, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("(user, off → LAVASR), extra delay 0 → 21ms") })
        assertTrue(s.stats().startsWith("high-frequency restoration LAVASR"))
        val all = a + b + c
        assertEquals(16000 * 3 * 3, all.size)
        assertTrue("largest difference between neighbors ${maxStep(all)}", maxStep(all) < 0.02f)
        // after switching on again the same as the plain path (delay 1023)
        val ref = feed(BweStream(emptyMap(), emptyMap(), async = false), sine(48000))
        var e = 0.0
        for (t in all.size - 12000 until all.size) e = maxOf(e, abs((all[t] - ref[t - 1023]).toDouble()))
        assertTrue("differs from the plain path after switching on again by $e", e < 1e-3)
    }

    @Test fun userSwitchHfEnvelopeSmooth() {
        // the restored path has a 12 kHz component: when switching off / on / to another engine the high-frequency envelope should change gradually, without a hard cut
        val hf = hfModel()
        val s = BweStream(mapOf(BweLevel.LAVASR to hf, BweLevel.NOVASR to hfModel()), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo), async = false)
        val q = FloatArray(16000) { 1e-4f }
        val parts = ArrayList<FloatArray>()
        parts += feed(s, q)
        s.select(BweChoice.NOVASR); parts += feed(s, q); assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        s.select(BweChoice.OFF); parts += feed(s, q); assertEquals(BweLevel.PLAIN, s.level)
        s.select(BweChoice.LAVASR); parts += feed(s, q); assertEquals(BweLevel.LAVASR, s.level); assertEquals(1023, s.delay)
        val all = parts.reduce { x, y -> x + y }
        val st = maxEnvStep(all, 1023)
        assertTrue("largest jump of the high-frequency envelope $st", st < 0.02f)
    }

    @Test fun realignWaitsForQuiet() {
        // off → on makes the delay longer: while somebody speaks (realignOk=false) it waits for silence before realigning; it also realigns after waiting realignMaxMs
        val id = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to id), mapOf(BweLevel.LAVASR to lavaGeo), async = false, choice = BweChoice.OFF, realignMaxMs = 500, log = { logs += it })
        assertEquals(BweLevel.PLAIN, s.level); assertEquals(0, s.delay); assertEquals("high-frequency restoration off", s.stats())
        feedQ(s, sine(3200), quiet = false)
        s.select(BweChoice.AUTO)
        feedQ(s, sine(1920 * 3), quiet = false)                // 360 ms < 500 ms: still waiting
        assertEquals(BweLevel.PLAIN, s.level)
        assertTrue(logs.joinToString(), logs.any { it.contains("realigning in the next silence") })
        feedQ(s, sine(1920), quiet = true)                     // silence is there: realign
        assertEquals(BweLevel.LAVASR, s.level)
        // timeout path
        s.select(BweChoice.OFF); feedQ(s, sine(1920 * 2), quiet = false); assertEquals(BweLevel.PLAIN, s.level)
        s.select(BweChoice.LAVASR)
        feedQ(s, sine(1920 * 6), quiet = false)                // 720 ms > 500 ms
        assertEquals(BweLevel.LAVASR, s.level)
        assertTrue(logs.joinToString(), logs.any { it.contains("realigning now") })
    }

    @Test fun manualOverridesAutoDegrade() {
        // Automatic: LavaSR too slow, steps down to NovaSR; choosing LavaSR by hand overrides automatic (the ladder is only LavaSR → plain), if too slow it goes to plain without NovaSR;
        // choosing automatic again: the state machine starts from LavaSR and steps down to NovaSR again
        val slowLava = BweModel { w48, _ -> Thread.sleep(35); w48.copyOf() }
        val nova = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slowLava, BweLevel.NOVASR to nova), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo),
            degradeN = 2, async = false, waitMax = 20.0, log = { logs += it })
        val x = sine(16000 * 4)                                  // one continuous sine, fed in pieces
        var pos = 0
        fun next(n: Int) = x.copyOfRange(pos, pos + n).also { pos += n }
        val out = ArrayList<FloatArray>()
        out += feed(s, next(16000)); assertEquals(BweLevel.NOVASR, s.level)
        s.select(BweChoice.LAVASR)
        out += feed(s, next(1920 * 2)); assertEquals("choosing by hand overrides an automatic step at once", BweLevel.LAVASR, s.level)
        val iUser = logs.indexOfFirst { it.contains("user chose AUTO → LAVASR") }
        out += feed(s, next(16000)); assertEquals(BweLevel.PLAIN, s.level); assertEquals(0, s.delay)
        assertTrue(logs.joinToString(), logs.drop(iUser).any { it.contains("stepped down automatically LAVASR → PLAIN") })
        assertTrue("with LavaSR chosen by hand it doesn't step down to NovaSR", logs.drop(iUser).none { it.contains("stepped down automatically LAVASR → NOVASR") })
        assertTrue("stepping down to plain by itself isn't the user switching it off: the statistics line stays", s.stats().startsWith("high-frequency restoration PLAIN"))
        s.select(BweChoice.AUTO)
        out += feed(s, next(16000)); assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("(user, PLAIN → LAVASR)") } && logs.count { it.contains("stepped down automatically LAVASR → NOVASR") } == 2)
        val all = out.reduce { a, b -> a + b }
        assertTrue("largest difference between neighbors ${maxStep(all)}", maxStep(all) < 0.02f)
        // choosing automatic while on automatic: nothing happens
        val n = logs.size; s.select(BweChoice.AUTO); feed(s, next(1920))
        assertEquals(n, logs.size); assertEquals(BweLevel.NOVASR, s.level)
    }

    @Test fun resetAppliesPendingChoice() {
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.NOVASR to id), mapOf(BweLevel.NOVASR to novaGeo), async = false, choice = BweChoice.OFF)
        feed(s, FloatArray(4000) { 0.1f })
        s.select(BweChoice.NOVASR); s.reset()
        assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        val o = s.process(FloatArray(1920) { 0.2f })
        for (t in 0 until 242) assertEquals(0f, o[t], 0f)
        // an engine that isn't loaded was chosen: plain resampling
        s.select(BweChoice.LAVASR); feed(s, FloatArray(1920 * 2))
        assertEquals(BweLevel.PLAIN, s.level)
    }

    @Test fun offlineLengthAndIdentity() {
        val x16 = FloatArray(16000 * 3 + 123) { (0.3 * sin(2 * PI * 250 * it / 16000)).toFloat() }
        val plain = BweOffline.process(x16, null)
        assertEquals(x16.size * 3, plain.size)
        // identity "model": high frequencies = plain path → output = plain path through the LR4 all-pass, same energy
        val y = BweOffline.process(x16, BweModel { w48, _ -> w48.copyOf() })
        assertEquals(x16.size * 3, y.size)
        val e0 = plain.sumOf { (it * it).toDouble() }; val e1 = y.sumOf { (it * it).toDouble() }
        assertEquals(1.0, e1 / e0, 0.01)
    }
}
