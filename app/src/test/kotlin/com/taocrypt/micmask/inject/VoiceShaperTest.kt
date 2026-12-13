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

    // ------------------------------------------------------------------ music effects, emotion masking, touch pad

    /** Harmonic tone whose f0 follows [f0At] (Hz at sample i) */
    private fun tone(sec: Float, f0At: (Int) -> Double): FloatArray { var ph = 0.0
        return FloatArray((SR * sec).toInt()) { i -> ph += f0At(i) / SR; var s = 0.0; for (k in 1..20) s += sin(2 * PI * k * ph) / k; (0.15 * s).toFloat() } }
    private fun f0List(y: FloatArray, from: Int): List<Float> { val t = PitchTracker(SR); val f = ArrayList<Float>(); var i = from
        while (i + HOP <= y.size) { t.push(y, i, HOP); if (t.voiced) f.add(t.f0); i += HOP }; return f }
    private fun midi(f: Float) = 69f + 12f * kotlin.math.ln(f / 440f) / kotlin.math.ln(2f)
    private fun sd(l: List<Float>): Double { val m = l.average(); return sqrt(l.sumOf { (it - m) * (it - m) } / l.size) }
    /** Energy within ±[bw] Hz of [f] (grain pitch shifting spreads a tone into a few close sidebands) */
    private fun bandLevel(y: FloatArray, f: Double, a: Int, b: Int, bw: Double = 12.0): Double {
        var e = 0.0; var g = f - bw
        while (g <= f + bw) { var re = 0.0; var im = 0.0
            for (i in a until b) { re += y[i] * kotlin.math.cos(2 * PI * g * i / SR); im += y[i] * sin(2 * PI * g * i / SR) }
            e += (re * re + im * im); g += 1.0 }
        return sqrt(e) * 2 / (b - a)
    }

    @Test fun pitchCorrectionSnapsToTheScaleAndSpeedSetsHowHard() {
        val glide = tone(3f) { i -> 200.0 * 2.0.pow(i / (SR * 3.0) * 4.5 / 12) }      // slides through notes and the gaps between them
        fun offNote(p: FloatArray) = f0List(run(p, glide), SR / 4).map { midi(it) }.map { abs(it - Math.round(it)) }.average()
        val dry = offNote(FxChain.neutral())
        val hard = offNote(params(FxChain.P_TUNE to 1f, FxChain.P_TUNE_SPEED to 0f))
        val soft = offNote(params(FxChain.P_TUNE to 1f, FxChain.P_TUNE_SPEED to 200f))
        println("pitch correction: off-note dry %.3f hard %.3f soft %.3f st".format(dry, hard, soft))
        assertTrue(dry > 0.2 && hard < 0.03 && soft > hard * 3)
        val major = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        val notes = f0List(run(params(FxChain.P_TUNE to 1f, FxChain.P_TUNE_SPEED to 0f), glide), SR / 4).map { Math.round(midi(it)) }
        assertTrue("C major only", notes.count { Math.floorMod(it, 12) in major } >= notes.size * 0.97)
    }

    @Test fun harmonizerAddsTheIntervalsAndVoiceZeroIsOff() {
        val x = tone(1.5f) { 200.0 }
        val y = run(params(FxChain.P_HARMONY to 1f, FxChain.P_HARM_V1 to 4f, FxChain.P_HARM_V2 to 7f, FxChain.P_HARM_V3 to 0f), x)
        val a = SR / 2; val b = SR * 3 / 2
        for (st in listOf(4.0, 7.0)) {
            val f = 200 * 2.0.pow(st / 12)
            assertTrue("+$st st: ${bandLevel(y, f, a, b)} vs dry ${bandLevel(x, f, a, b)}", bandLevel(y, f, a, b) > 0.03 && bandLevel(x, f, a, b) < 0.005)
        }
        assertTrue(y.all { it.isFinite() })
        assertArrayEquals(x, run(params(FxChain.P_HARMONY to 1f, FxChain.P_HARM_V1 to 0f, FxChain.P_HARM_V2 to 0f), x), 0f)
    }

    @Test fun vocoderSingsOnItsNoteOrFollowsTheVoice() {
        val x = tone(1.5f) { 200.0 }
        val fixed = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 45f), x)       // A2 = 110 Hz
        assertEquals(110f, f0List(fixed, SR / 2).sorted().let { it[it.size / 2] }, 2f)
        val follow = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 0f), x)
        assertEquals(200f, f0List(follow, SR / 2).sorted().let { it[it.size / 2] }, 4f)
        for (c in 0..4) {
            val y = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 57f, FxChain.P_VOC_CHORD to c.toFloat()), x)
            val ratio = rms(y, SR / 2, x.size) / rms(x, SR / 2, x.size)
            assertTrue("chord $c level ×$ratio", y.all { it.isFinite() } && ratio in 0.5..3.0)
        }
    }

    @Test fun rogerBeepComesAfterAMessageAndNeverDuringSpeech() {
        val x = tone(1f) { 150.0 } + FloatArray(SR) + tone(0.2f) { 150.0 } + FloatArray(SR)
        val y = run(params(FxChain.P_ROGER to 1f), x)
        for (i in 0 until SR) assertEquals(x[i], y[i], 0f)
        val loud = (SR until 2 * SR step HOP).filter { rms(y, it, it + HOP) > 0.01 }
        assertTrue("beep 0.5 s after the message, ~180 ms long: $loud", loud.size in 15..20 && loud.first() - SR in SR / 2..SR * 6 / 10)
        // a 0.2 s burst is too short to be a message
        val tail = (SR * 2 + SR / 5 + HOP until x.size - HOP step HOP).filter { rms(y, it, it + HOP) > 0.01 }
        assertTrue("short burst: $tail", tail.isEmpty())
    }

    @Test fun emotionMaskingFlattensMelodyShakeAndLoudness() {
        val x0 = tone(6f) { i -> 160.0 * 2.0.pow((4 * sin(2 * PI * 0.7 * i / SR) + 0.6 * sin(2 * PI * 6.0 * i / SR)) / 12) }
        val x = FloatArray(x0.size) { x0[it] * (0.6f + 0.4f * sin(2 * PI * 0.5 * it / SR).toFloat()) }
        fun stats(m: Float): Triple<Double, Double, Double> {
            val y = run(params(FxChain.P_EMO_MASK to m), x)
            val st = f0List(y, 2 * SR).map { midi(it) }
            val shake = st.indices.drop(5).dropLast(5).map { st[it] - st.subList(it - 5, it + 6).average().toFloat() }
            val lv = (2 * SR until x.size - HOP step HOP).map { (20 * kotlin.math.log10(rms(y, it, it + HOP) + 1e-9)).toFloat() }
            return Triple(sd(st), sd(shake), sd(lv))
        }
        val off = stats(0f); val on = stats(1f)
        println("emotion masking: pitch sd ${off.first}→${on.first} st, shake ${off.second}→${on.second}, loudness ${off.third}→${on.third} dB")
        assertTrue(on.first < off.first * 0.5 && on.second < off.second * 0.8 && on.third < off.third * 0.7)
    }

    @Test fun touchPadBendsPitch() {
        val x = tone(1.2f) { 200.0 }
        assertEquals(200f * 2f.pow(5f / 12f), f0Of(run(params(FxChain.P_BEND_PITCH to 5f), x), SR / 2, x.size), 3f)
        assertTrue(run(params(FxChain.P_BEND_FMT to -6f), x).all { it.isFinite() })
    }
}
