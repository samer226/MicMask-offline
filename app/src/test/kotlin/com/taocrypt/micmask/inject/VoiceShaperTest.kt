package com.taocrypt.micmask.inject

import micmask.core.PitchTracker
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Basic-mode voice characteristics: bypass, expression layers, prosody, robustness (measured, not listened to) */
class VoiceShaperTest {
    private val SR = 48000; private val HOP = 480

    /** Synthetic voiced sound: 20 harmonics with 1/k amplitude */
    private fun vowel(f0: Float, sec: Float, amp: Float = 0.3f) = FloatArray((SR * sec).toInt()) { i ->
        var s = 0.0; for (k in 1..20) s += sin(2 * PI * f0 * k * i / SR) / k; (amp * s / 2).toFloat()
    }

    private fun params(vararg kv: Pair<Int, Float>) = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

    /** Same order as InjectorService's basic branch; [ratios] gets the shifter ratio of each block's last sample */
    private fun run(p: FloatArray, x: FloatArray, semis: Float = 0f, ratios: MutableList<Float>? = null, seed: Long = 1L): FloatArray {
        val sh = VoiceShaper(SR, seed).also { it.set(p) }
        var grain = -1; var ps = PitchShifter(SR, 40)
        val base = 2f.pow(semis / 12f); val out = FloatArray(x.size); val buf = FloatArray(HOP)
        var i = 0
        while (i + HOP <= x.size) {
            System.arraycopy(x, i, buf, 0, HOP)
            sh.begin(buf, HOP, semis)
            if (sh.grainMs != grain) { grain = sh.grainMs; ps = PitchShifter(SR, grain) }
            var r = base
            if (base != 1f || sh.movesPitch) for (k in 0 until HOP) { r = sh.ratio(base); buf[k] = ps.process(buf[k], r) }
            ratios?.add(r)
            sh.process(buf, HOP)
            System.arraycopy(buf, 0, out, i, HOP); i += HOP
        }
        return out
    }

    private fun f0Of(y: FloatArray, from: Int, to: Int): Float {
        val t = PitchTracker(SR); val f = ArrayList<Float>()
        var i = from
        while (i + HOP <= to) { t.push(y, i, HOP); if (t.voiced) f.add(t.f0); i += HOP }
        assertTrue("no voiced frames", f.size > 5)
        return f.sorted()[f.size / 2]
    }

    private fun rms(y: FloatArray, from: Int, to: Int): Double { var e = 0.0; for (i in from until to) e += y[i] * y[i]; return sqrt(e / (to - from)) }

    @Test fun neutralIsBitExactBypass() {
        val x = vowel(150f, 0.5f)
        assertArrayEquals(x, run(FxChain.neutral(), x), 0f)
    }

    @Test fun expressionPitchRaisesF0() {
        val x = vowel(150f, 1.2f)
        val y = run(params(FxChain.P_EXPR_PITCH to 5f), x)
        val f = f0Of(y, SR / 2, x.size)
        assertEquals(150f * 2f.pow(5f / 12f), f, 150f * 0.04f)
    }

    @Test fun emotionAddsNoFormantLatencyUnlessKeepTimbreIsOn() {
        val x = vowel(150f, 0.3f)
        fun latency(p: FloatArray): Float {
            val sh = VoiceShaper(SR).also { it.set(p) }; val b = FloatArray(HOP)
            var i = 0; while (i + HOP <= x.size) { System.arraycopy(x, i, b, 0, HOP); sh.begin(b, HOP, 0f); sh.process(b, HOP); i += HOP }
            return sh.latencyMs
        }
        val happy = Expression.apply(FxChain.neutral(), ExprSel(emo = "开心"))
        assertEquals(0f, latency(happy), 0f)
        assertTrue(latency(happy.also { it[FxChain.P_FMT_KEEP] = 1f }) > 0f)
    }

    @Test fun inflectionGlidesOverAPhraseAndResetsAfterAPause() {
        val x = vowel(150f, 1.6f) + FloatArray((SR * 0.5f).toInt()) + vowel(150f, 0.4f)
        val r = ArrayList<Float>()
        run(params(FxChain.P_INFLECT to 1f), x, ratios = r)
        fun at(sec: Float) = r[(sec * SR / HOP).toInt()]
        assertTrue("early ${at(0.3f)}", at(0.3f) < 1.12f)
        assertTrue("late ${at(1.5f)}", at(1.5f) > 1.2f)
        assertTrue("pause ${at(1.95f)}", at(1.95f) < 1.03f)
        assertTrue("new phrase ${at(2.2f)}", at(2.2f) < 1.12f)
    }

    @Test fun loudnessExpressivenessWidensOrFlattensDynamics() {
        val seg = (SR * 0.4f).toInt()
        val v = vowel(150f, 4.8f, 1f)
        val x = FloatArray(v.size) { i -> v[i] * (if ((i / seg) % 2 == 0) 0.3f else 0.1f) }
        fun contrast(y: FloatArray): Double {
            var loud = 0.0; var soft = 0.0
            for (s in 4 until x.size / seg) { val e = rms(y, s * seg + seg / 2, (s + 1) * seg); if (s % 2 == 0) loud += e else soft += e }
            return loud / soft
        }
        val dry = contrast(x)
        assertTrue("exaggerated", contrast(run(params(FxChain.P_DYN_EXPR to 2f), x)) > dry * 1.3)
        assertTrue("flat", contrast(run(params(FxChain.P_DYN_EXPR to 0f), x)) < dry / 1.3)
    }

    @Test fun voiceCracksAreBriefUpwardBreaks() {
        val r = ArrayList<Float>()
        run(params(FxChain.P_CRACK to 1f), vowel(150f, 6f), ratios = r)
        var events = 0; var inCrack = false
        for (v in r) { val c = v > 1.26f; if (c && !inCrack) events++; inCrack = c }
        assertTrue("events $events", events in 3..40)
        assertTrue("mostly normal", r.count { it < 1.03f } > r.size / 2)
    }

    @Test fun extremesStayFinite() {
        val noise = java.util.Random(1).let { g -> FloatArray(SR) { (g.nextGaussian() * 0.5).toFloat() } }
        val x = vowel(120f, 1f, 0.9f).also { for (i in it.indices) it[i] += noise[i] }
        for (pick in listOf<(Spec) -> Float>({ it.max }, { it.min })) {
            val p = FloatArray(FxChain.N) { i -> pick(FxSpec.ALL[i]) }
            for (y in run(p, x, semis = 12f)) assertTrue(y.isFinite() && abs(y) < 100f)
        }
    }

    @Test fun everyExpressionAtFullIntensityIsInRangeAndFinite() {
        val x = vowel(160f, 0.3f)
        for (e in Expression.EMOTIONS + Expression.STYLES + Expression.CONDITIONS) {
            assertTrue(e.key, e.delta.keys.all { it in 0 until FxChain.N })
            val sel = when (e) {
                in Expression.EMOTIONS -> ExprSel(emo = e.key, emoAmt = Expression.MAX_AMT)
                in Expression.STYLES -> ExprSel(style = e.key, styleAmt = Expression.MAX_AMT)
                else -> ExprSel(cond = setOf(e.key), condAmt = Expression.MAX_AMT)
            }
            val p = Expression.apply(FxChain.neutral(), sel)
            FxSpec.ALL.forEach { s -> assertTrue("${e.key} ${s.label}", p[s.idx] in s.min..s.max) }
            for (y in run(p, x)) assertTrue(e.key, y.isFinite())
        }
    }

    @Test fun expressionLayersAddScaleClampAndLeaveSlidersAlone() {
        val base = params(FxChain.P_EXPR_PITCH to 7f, FxChain.P_LOW to 3f)
        val copy = base.copyOf()
        assertArrayEquals(base, Expression.apply(base, ExprSel()), 0f)
        val half = Expression.apply(base, ExprSel(emo = "开心", emoAmt = 0.5f))
        assertEquals(8f, half[FxChain.P_EXPR_PITCH], 1e-5f)                 // 7 + 2×0.5 = 8 (the maximum)
        assertEquals(3f, half[FxChain.P_LOW], 0f)
        val sad = Expression.apply(base, ExprSel(emo = "悲伤"))
        assertEquals(5f, sad[FxChain.P_EXPR_PITCH], 1e-5f)
        val two = Expression.apply(FxChain.neutral(), ExprSel(cond = setOf("感冒鼻塞", "戴口罩")))
        assertTrue(two[FxChain.P_NASAL] < -0.8f && two[FxChain.P_HICUT] < 7000f)
        assertArrayEquals(copy, base, 0f)
    }

    @Test fun selectionSurvivesSavingAndRejectsJunk() {
        val s = ExprSel("开心", 0.7f, "耳语", 1.2f, setOf("醉酒", "烟嗓"), 0.4f)
        assertEquals(s, ExprSel.decode(s.encode()))
        assertEquals(ExprSel(), ExprSel.decode(null))
        assertEquals(ExprSel(), ExprSel.decode("garbage"))
        val d = ExprSel.decode("不存在|9|耳语|x|醉酒,???|0.5")
        assertEquals("", d.emo); assertEquals(Expression.MAX_AMT, d.emoAmt, 0f); assertEquals("耳语", d.style)
        assertEquals(1f, d.styleAmt, 0f); assertEquals(setOf("醉酒"), d.cond)
        assertFalse(ExprSel().active)
    }

    @Test fun keysAreUnique() {
        for (l in listOf(Expression.EMOTIONS, Expression.STYLES, Expression.CONDITIONS)) assertEquals(l.size, l.map { it.key }.toSet().size)
    }

    @Test fun padKeepsOldSettingsAndCleansJunk() {
        val old = List(17) { i -> FxSpec.ALL[i].def }.toMutableList().also { it[FxChain.P_LOW] = 5f }
        val p = FxChain.pad(old)
        assertEquals(FxChain.N, p.size); assertEquals(5f, p[FxChain.P_LOW], 0f)
        assertEquals(FxSpec.ALL[FxChain.P_INTONATION].def, p[FxChain.P_INTONATION], 0f)
        val junk = FxChain.pad(List(FxChain.N + 10) { if (it == FxChain.P_LOW) Float.NaN else if (it == FxChain.P_MID) 1e9f else FxSpec.ALL.getOrNull(it)?.def ?: 0f })
        assertEquals(FxChain.N, junk.size)
        assertEquals(0f, junk[FxChain.P_LOW], 0f); assertEquals(12f, junk[FxChain.P_MID], 0f)
    }

    @Test fun randomVoiceIsStableWithinASessionAndDiffersBetweenSessions() {
        val x = vowel(150f, 1f)
        val p = params(FxChain.P_RANDOM to 1f)
        val a1 = run(p, x, seed = 7); val a2 = run(p, x, seed = 7); val b = run(p, x, seed = 8)
        assertArrayEquals("same session seed → same voice", a1, a2, 0f)
        assertTrue("another session → another voice", a1.indices.any { abs(a1[it] - b[it]) > 1e-3f })
        assertTrue(a1.all { it.isFinite() } && b.all { it.isFinite() })
        // amount 0 keeps the neutral bypass whatever the seed
        assertArrayEquals(x, run(FxChain.neutral(), x, seed = 99), 0f)
    }

    @Test fun pitchHabitsMoveTheAverageToTheTarget() {
        val x = vowel(120f, 2f)
        val y = run(params(FxChain.P_F0_MAP to 1f, FxChain.P_F0_TGT to 200f), x, semis = 3f)   // the pitch slider is overridden
        val f = f0Of(y, SR, x.size)
        println("pitch habits: 120 Hz → $f Hz (target 200)")
        assertEquals(200f, f, 200f * 0.05f)
        val half = f0Of(run(params(FxChain.P_F0_MAP to 0.5f, FxChain.P_F0_TGT to 200f), x), SR, x.size)
        assertTrue("half amount lands in between: $half", half in 130f..190f)
    }

    @Test fun mcAdamsAndMorphRunThroughTheFormantStage() {
        val x = vowel(150f, 1.5f)
        val y = run(params(FxChain.P_MCADAMS to 0.8f, FxChain.P_MORPH to 1f), x)
        assertTrue(y.all { it.isFinite() })
        assertTrue("output differs from input", x.indices.any { abs(x[it] - y[it]) > 1e-3f })
    }

    @Test fun blendMixesWeightsAndRejectsMismatch() {
        val m = com.taocrypt.micmask.PthConvert.mix(listOf(mapOf("a" to floatArrayOf(0f, 2f)), mapOf("a" to floatArrayOf(2f, 4f))), listOf(0.75f, 0.25f))
        assertArrayEquals(floatArrayOf(0.5f, 2.5f), m["a"], 1e-6f)
        assertTrue(runCatching { com.taocrypt.micmask.PthConvert.mix(listOf(mapOf("a" to FloatArray(2)), mapOf("a" to FloatArray(3))), listOf(0.5f, 0.5f)) }
            .exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun anonMeterWithoutModelStaysQuiet() {
        val m = com.taocrypt.micmask.AnonMeter { null }
        val d = ShortArray(HOP) { (sin(it * 0.05) * 8000).toInt().toShort() }; val w = FloatArray(HOP) { d[it] / 32768f }
        repeat(SR * 10 / HOP) { m.feed(d, w, HOP) }
        Thread.sleep(200)
        assertTrue(m.score.isNaN())
        assertEquals(com.taocrypt.micmask.tr("认不出是你"), com.taocrypt.micmask.AnonMeter.verdict(0.1f))
        assertEquals(com.taocrypt.micmask.tr("仍能认出是你"), com.taocrypt.micmask.AnonMeter.verdict(0.5f))
    }

    @Test fun specTableIsConsistent() {
        FxSpec.ALL.forEachIndexed { i, s -> assertEquals(i, s.idx); assertTrue(s.label, s.def in s.min..s.max && s.min < s.max) }
    }

    /** Prints a cost figure for the real-time thread (JVM on a PC, only a proxy for a phone) */
    @Test fun timingEverythingOn() {
        val p = Expression.apply(params(FxChain.P_FMT_KEEP to 1f, FxChain.P_F2 to 3f, FxChain.P_WHISPER to 0.3f, FxChain.P_BREATH to 0.5f,
            FxChain.P_RASP to 0.5f, FxChain.P_FRY to 0.3f, FxChain.P_RINGMOD to 0.2f, FxChain.P_HICUT to 8000f, FxChain.P_SIBILANCE to 0.5f),
            ExprSel(emo = "害怕", style = "讲故事", cond = setOf("感冒鼻塞")))
        val x = vowel(150f, 3f)
        run(p, x, semis = 4f)                                   // warm-up
        val t0 = System.nanoTime(); run(p, x, semis = 4f); val us = (System.nanoTime() - t0) / 1000.0 / (x.size / HOP)
        println("VoiceShaper everything-on: %.1f µs per 10 ms block".format(us))
        assertTrue(us < 10000)
    }
}
