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
            if (sh.shifts(base)) for (k in 0 until HOP) { r = sh.ratio(base); buf[k] = ps.process(buf[k], r) }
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
        fun blend(vararg sets: FloatArray, k: List<Float>) = com.taocrypt.micmask.PthConvert.Mix(sets.map { micmask.core.PthImport.MemWeights(mapOf("a" to it)) }, k)
        assertArrayEquals(floatArrayOf(0.5f, 2.5f), blend(floatArrayOf(0f, 2f), floatArrayOf(2f, 4f), k = listOf(0.75f, 0.25f))["a"], 1e-6f)
        assertTrue(runCatching { blend(FloatArray(2), FloatArray(3), k = listOf(0.5f, 0.5f))["a"] }.exceptionOrNull() is IllegalArgumentException)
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

    @Test fun harmonyTypesFollowTheKey() {
        fun h(type: Int, note: Int, key: Int, scale: Int) = FxSpec.harmony(type, note, key, scale).toList()
        // on the root: the table in the Roland E-4 manual, major and (minor)
        val major = listOf(listOf(12, -12, 7), listOf(12, -12), listOf(-12), listOf(12), listOf(7), listOf(4), listOf(4, 7), listOf(4, -5), listOf(4, 7, 11), listOf(4, 7, -1))
        val minor = major.map { l -> l.map { when (it) { 4 -> 3; 11 -> 10; -1 -> -2; else -> it } } }
        for (key in 0..11) for (t in 1..10) {
            assertEquals(major[t - 1], h(t, 48 + key, key, 1)); assertEquals(minor[t - 1], h(t, 48 + key, key, 2)); assertEquals(major[t - 1], h(t, 50, key, 0)) }
        for (key in 0..11) for (scale in 1..2) for (t in 1..10) for (note in 40..70) if (Math.floorMod(note - key, 12) in FxSpec.SCALES[scale])
            assertTrue("every voice is in the key", h(t, note, key, scale).all { Math.floorMod(note + it - key, 12) in FxSpec.SCALES[scale] })
        for (scale in 3..4) for (note in 40..70) h(9, note, 5, scale)
        // sung: D in C major gets F above it (a minor third), E gets G, F gets A (a major third)
        for ((note, third) in listOf(62 to 3, 64 to 3, 65 to 4)) {
            val f = 440 * 2.0.pow((note - 69) / 12.0)
            val y = run(params(FxChain.P_HARMONY to 1f, FxChain.P_HARM_TYPE to 6f), tone(1.5f) { f })
            fun dft(hz: Double): Double { var re = 0.0; var im = 0.0; for (i in SR / 2 until SR * 3 / 2) { re += y[i] * kotlin.math.cos(2 * PI * hz * i / SR); im += y[i] * sin(2 * PI * hz * i / SR) }; return kotlin.math.hypot(re, im) }
            val heard = (200..600).map { it / 100.0 }.maxByOrNull { dft(f * 2.0.pow(it / 12)) }!!
            assertEquals("third above $note", third.toDouble(), heard, 0.4)
        }
    }

    @Test fun theRobotHoldsOneNote() {
        val x = tone(3f) { i -> 170.0 * 2.0.pow(3 * sin(2 * PI * 0.8 * i / SR) / 12) }
        for ((mode, note) in listOf(1 to 33, 2 to 45, 3 to 57, 4 to 69)) {   // key A: A1, A2, A3, A4
            val y = run(params(FxChain.P_ROBOT to mode.toFloat(), FxChain.P_TUNE_KEY to 9f, FxChain.P_TRK_MIN to 70f), x)
            val f = 440 * 2.0.pow((note - 69) / 12.0)
            assertTrue("mode $mode", y.all { it.isFinite() })
            if (mode in 2..3) { val off = f0List(y, SR / 2).map { abs(midi(it) - note) }.sorted()
                assertTrue("mode $mode: half of the blocks within ${off[off.size / 2]} st, 90 % within ${off[off.size * 9 / 10]} of $f Hz", off[off.size / 2] < 0.3 && off[off.size * 9 / 10] < 0.8) }
        }
        val voc = run(params(FxChain.P_ROBOT to 3f, FxChain.P_TUNE_KEY to 9f, FxChain.P_VOCODER to 1f), x)
        assertTrue("the vocoder sings the same note", f0List(voc, SR / 2).map { abs(midi(it) - 57) }.sorted().let { it[it.size / 2] } < 0.1)
    }

    @Test fun vocoderWavesAndHarmonyVoices() {
        val x = tone(1.5f) { 200.0 }
        for (w in 0..8) { val y = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 45f, FxChain.P_VOC_WAVE to w / 2f), x)
            val ratio = rms(y, SR / 2, x.size) / rms(x, SR / 2, x.size); assertTrue("wave ${w / 2f} level ×$ratio", y.all { it.isFinite() } && ratio in 0.4..4.0) }
        val burst = FloatArray(x.size) { if (it % 24000 < 4800) x[it] * 3f else x[it] * 0.02f }.let { b -> val m = b.maxOf { abs(it) }; FloatArray(b.size) { b[it] / m } }
        for (p in listOf(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 45f), params(FxChain.P_HARMONY to 1f, FxChain.P_HARM_TYPE to 9f)))
            assertTrue("loud syllables do not clip: ${run(p, burst).maxOf { abs(it) }}", run(p, burst).all { abs(it) <= 1f })
        fun l(y: FloatArray, f: Double) = bandLevel(y, f, SR / 2, SR * 3 / 2)
        val sq = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 45f, FxChain.P_VOC_WAVE to 2f), x); val saw = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 45f), x)
        assertTrue("a square has no even harmonics", l(sq, 440.0) < 0.1 * l(saw, 440.0))
        val chord = run(params(FxChain.P_VOCODER to 1f, FxChain.P_VOC_NOTE to 45f, FxChain.P_HARMONY to 1f, FxChain.P_HARM_TYPE to 5f, FxChain.P_TUNE_SCALE to 0f), x)
        assertTrue("the fifth is part of the carrier", l(chord, 110 * 2.0.pow(7 / 12.0)) > 5 * l(saw, 110 * 2.0.pow(7 / 12.0)))
    }

    @Test fun echoInTimeWithTheTempo() {
        for ((sync, bpm, ms) in listOf(Triple(4f, 120f, 500), Triple(2f, 120f, 250), Triple(5f, 60f, 2000), Triple(3f, 90f, 500), Triple(0f, 120f, 250))) {
            val x = FloatArray(3 * SR).also { it[100] = 0.5f }
            FxChain(SR).apply { set(params(FxChain.P_ECHO to 1f, FxChain.P_ECHO_FB to 0f, FxChain.P_ECHO_SYNC to sync, FxChain.P_BPM to bpm)) }.process(x, x.size)
            val at = (200 until x.size).maxByOrNull { abs(x[it]) }!!
            assertEquals("$sync at $bpm", ms, (at - 100) / 48)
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

    /** Bursts of voice with a quiet room-noise floor (band-limited, nothing above 4 kHz) in between */
    private fun burstsWithRoomNoise(): FloatArray {
        val g = java.util.Random(3); var l1 = 0.0; var l2 = 0.0
        val x = (tone(0.6f) { 150.0 } + FloatArray(SR * 6 / 10)).let { b -> b + b + b + b }
        for (i in x.indices) { l1 += (g.nextGaussian() - l1) * 0.25; l2 += (l1 - l2) * 0.25; x[i] += (l2 * 0.0035).toFloat() }
        return x
    }
    private fun hfLevel(y: FloatArray): Double {   // energy above ~9 kHz relative to all (dB): clicks and zipper noise
        var a = 0.0; var b = 0.0; var p1 = 0f; var p2 = 0f
        for (i in SR / 2 until y.size) { val d2 = y[i] - 2 * p1 + p2; p2 = p1; p1 = y[i]; a += d2 * d2; b += y[i] * y[i] }   // 2nd difference ≈ +12 dB/oct
        return 10 * kotlin.math.log10(a / b)
    }

    @Test fun emotionMaskingAddsNoStaticAndLeavesThePausesAlone() {
        val x = burstsWithRoomNoise(); val seg = SR * 6 / 10
        fun pauseDb(y: FloatArray) = (1..3).map { k -> val c = (2 * k + 1) * seg + seg / 4; 20 * kotlin.math.log10(rms(y, c, c + seg / 2) / rms(x, c, c + seg / 2)) }.average()
        val base = run(params(FxChain.P_EXPR_PITCH to 0.01f), x)          // the pitch shifter alone
        val masked = run(params(FxChain.P_EMO_MASK to 1f), x)
        println("emotion masking: pause level %+.1f dB (shifter alone %+.1f), clicks %.1f dB (shifter alone %.1f)".format(pauseDb(masked), pauseDb(base), hfLevel(masked), hfLevel(base)))
        assertTrue("room noise pumped up between words", pauseDb(masked) < pauseDb(base) + 2.0)
        assertTrue("clicks", hfLevel(masked) < hfLevel(base) + 2.0)
    }

    @Test fun irreversibleChangesEachPhraseWithASecretNoSeedRepeats() {
        val x = (tone(0.8f) { 150.0 } + FloatArray(SR * 4 / 10)).let { b -> b + b + b + b }
        val p = params(FxChain.P_IRREV to 1f)
        val r1 = ArrayList<Float>(); val a = run(p, x, ratios = r1, seed = 1); val b = run(p, x, seed = 1)
        assertTrue(a.all { it.isFinite() })
        assertTrue("the same seed must not give the same output (the secret is not the seed)", a.indices.any { abs(a[it] - b[it]) > 1e-3f })
        val seg = SR * 12 / 10
        val perPhrase = (0..3).map { k -> r1[(k * seg + SR / 2) / HOP] }
        assertTrue("pitch moves per phrase: $perPhrase", perPhrase.toSet().size == 4 && perPhrase.maxOf { it } / perPhrase.minOf { it } > 1.03f)
    }

    @Test fun irreversibleReplacesTheFineStructureAboveTwoKilohertz() {
        val x = FloatArray(SR) { i -> var s = 0.0; for (k in 1..40) s += sin(2 * PI * 150 * k * i / SR) / k; (0.2 * s).toFloat() }   // harmonics up to 6 kHz
        fun peakiness(y: FloatArray, lo: Int, hi: Int): Double {   // max / median of a 5 Hz spectrum over [lo, hi] Hz, dB
            val a = SR / 2; val n = SR / 2
            val m = (lo..hi step 5).map { f -> var re = 0.0; var im = 0.0
                for (i in a until a + n) { val w = 2 * PI * f * i / SR; re += y[i] * kotlin.math.cos(w); im += y[i] * sin(w) }; re * re + im * im }.sorted()
            return 10 * kotlin.math.log10(m.last() / m[m.size / 2])
        }
        val y = run(params(FxChain.P_IRREV to 1f), x)
        val dryHi = peakiness(x, 3000, 4500); val wetHi = peakiness(y, 3000, 4500); val wetLo = peakiness(y, 300, 900)
        println("irreversible: harmonic peaks 3–4.5 kHz %.0f → %.0f dB, below 1 kHz still %.0f dB".format(dryHi, wetHi, wetLo))
        assertTrue(dryHi > 30 && wetHi < dryHi - 15 && wetLo > 25)
    }

    @Test fun microphoneColouringIsSecretGentleAndOffIsBypass() {
        val x = burstsWithRoomNoise()
        val p = params(FxChain.P_MICFP to 1f)
        val a = run(p, x, seed = 1); val b = run(p, x, seed = 1)
        assertTrue("a new colouring every session, whatever the seed", a.indices.any { abs(a[it] - b[it]) > 1e-3f })
        val seg = SR * 6 / 10
        val db = 20 * kotlin.math.log10(rms(a, seg / 4, seg) / rms(x, seg / 4, seg))
        assertTrue("gentle: level within ±6 dB ($db)", abs(db) < 6)
        assertArrayEquals(x, run(params(FxChain.P_MICFP to 0f), x), 0f)
    }

    @Test fun backgroundRemovalLowersSteadyNoiseAndKeepsTheVoice() {
        val x = burstsWithRoomNoise(); val seg = SR * 6 / 10
        val y = run(params(FxChain.P_DENOISE to 1f), x)
        val lat = (0.03 * SR).toInt()   // the formant engine's delay
        fun lvl(z: FloatArray, from: Int, shift: Int) = 20 * kotlin.math.log10(rms(z, from + shift, from + shift + seg / 2))
        val pause = (1..3).map { k -> lvl(y, (2 * k + 1) * seg + seg / 4, lat) - lvl(x, (2 * k + 1) * seg + seg / 4, 0) }.average()
        val voice = (1..3).map { k -> lvl(y, 2 * k * seg + seg / 4, lat) - lvl(x, 2 * k * seg + seg / 4, 0) }.average()
        println("background removal: pauses %+.1f dB, voice %+.1f dB".format(pause, voice))
        assertTrue(pause < -8 && abs(voice) < 2)
    }

    /** Share of the energy between [lo] and [hi] Hz, and the average frequency of what is there */
    private fun band(y: FloatArray, from: Int, lo: Float, hi: Float): Pair<Double, Double> {
        val n = 4096; val pw = DoubleArray(n / 2)
        for (b in 0 until 8) { val re = DoubleArray(n) { y[from + b * n / 2 + it] * (0.5 - 0.5 * kotlin.math.cos(2 * PI * it / n)) }; val im = DoubleArray(n)
            micmask.core.Fft.fft(re, im); for (k in pw.indices) pw[k] += re[k] * re[k] + im[k] * im[k] }
        var s = 0.0; var f = 0.0; for (k in pw.indices) { val hz = k * SR.toDouble() / n; if (hz >= lo && hz < hi) { s += pw[k]; f += pw[k] * hz } }
        return s / pw.sum() to f / s
    }
    /** A hiss between [lo] and [hi] Hz */
    private fun hiss(lo: Float, hi: Float, amp: Float, sec: Float = 1f): FloatArray {
        val r = java.util.Random(3); val k = 60; val ph = FloatArray(k) { r.nextFloat() * 6.28f }; val fr = FloatArray(k) { lo + (hi - lo) * (it + r.nextFloat()) / k }
        return FloatArray((SR * sec).toInt()) { i -> var s = 0.0; for (j in 0 until k) s += sin(2 * PI * fr[j] * i / SR + ph[j]); (s * amp / sqrt(k / 2.0)).toFloat() }
    }

    @Test fun standardSibilantsMakeEveryoneHissTheSame() {
        val p = params(FxChain.P_SIB_STD to 1f); val from = SR / 2
        fun mid(x: FloatArray, q: FloatArray) = band(run(q, x), from, 1500f, 14000f).second
        val low = hiss(5200f, 6200f, 0.1f); val high = hiss(8500f, 10000f, 0.1f); val sh = hiss(2800f, 3900f, 0.1f)
        assertTrue(abs(mid(low, FxChain.neutral()) - mid(high, FxChain.neutral())) > 3000)
        assertTrue("two different s", abs(mid(low, p) - mid(high, p)) < 300)
        assertTrue("sh stays sh", mid(sh, p) < mid(low, p) - 1500)
        val v = vowel(150f, 1.2f); val y = run(p, v); val lat = (0.03 * SR).toInt()
        assertTrue("vowels stay", (from until from + SR / 4).all { abs(y[it + lat] - v[it]) < 0.02f })
        assertEquals("as loud as before", rms(low, from, from + SR / 4), rms(run(p, low), from, from + SR / 4), 0.02)
        assertArrayEquals(low, run(params(FxChain.P_SIB_STD to 0f), low), 0f)
        for (q in listOf(params(FxChain.P_REBUILD to 1f), params(FxChain.P_REBUILD to 1f, FxChain.P_SIB_STD to 1f)))
            assertEquals("rebuilt, as loud as before", rms(low, from, from + SR / 4), rms(run(q, low), from, from + SR / 4), 0.02)
    }

    @Test fun lispTurnsSIntoThOrWetAndLeavesTheRest() {
        val th = params(FxChain.P_LISP to 1f); val wet = params(FxChain.P_SLUSH to 1f); val from = SR / 2; val lat = (0.03 * SR).toInt()
        val s = hiss(5200f, 8000f, 0.1f); val sh = hiss(2800f, 3900f, 0.1f); val v = vowel(150f, 1.2f); fun loud(x: FloatArray) = rms(x, from, from + SR / 4)
        val a = run(th, s); val b = run(wet, s)
        println("lisp: s %.3f -> th %.3f, wet %.3f; below 4.5 kHz %.2f -> %.2f, %.2f".format(loud(s), loud(a), loud(b), band(s, from, 1500f, 4500f).first, band(a, from, 1500f, 4500f).first, band(b, from, 1500f, 4500f).first))
        assertTrue("th is weaker", loud(a) / loud(s) in 0.2..0.5); assertTrue("and flat", band(a, from, 1500f, 4500f).first > 0.2)
        assertTrue("wet is low", band(b, from, 1500f, 4500f).first > 0.6); assertTrue(loud(b) / loud(s) in 0.4..1.2)
        assertEquals("sh stays with th", loud(sh), loud(run(th, sh)), 0.01)
        for (p in listOf(th, wet)) { val y = run(p, v); assertTrue("vowels stay", (from until from + SR / 4).all { abs(y[it + lat] - v[it]) < 0.02f }) }
        // an AI voice gets the lisp and the stutter of the chosen conditions, but none of their other changes
        val ai = FxChain.neutral(); Expression.applyAi(ai, ExprSel(emo = "开心", cond = setOf("咬舌", "口吃", "醉酒"))); val want = params(FxChain.P_LISP to 0.9f, FxChain.P_STUTTER to 0.6f)
        assertArrayEquals(want, ai, 1e-6f); assertEquals(0.9f, VoicePresets.privacyOnly(ai)[FxChain.P_LISP], 1e-6f); assertEquals(3, Expression.AI_CONDITIONS.size)
    }

    @Test fun voicelessConsonantsComeOutEquallyStrongAndVowelsStay() {
        val p = params(FxChain.P_STOP_STD to 1f); val v = vowel(150f, 0.3f); val gap = FloatArray(SR * 6 / 100); val n = SR * 5 / 100; val lat = (0.03 * SR).toInt()
        /** vowel, closure, burst, closure, three times */
        fun word(amp: Float) = (v + gap + hiss(1500f, 4500f, amp, 0.05f) + gap).let { it + it + it }
        val len = word(0.1f).size / 3; val at = 2 * len + v.size + gap.size
        fun burst(x: FloatArray, q: FloatArray, l: Int) = run(q, x).let { 20 * kotlin.math.log10(rms(it, at + l, at + l + n)) }
        val soft = word(0.02f); val hard = word(0.12f); val off = FxChain.neutral()
        val before = burst(hard, off, 0) - burst(soft, off, 0); val after = burst(hard, p, lat) - burst(soft, p, lat)
        println("voiceless consonants: %.1f dB apart, %.1f dB after".format(before, after))
        assertTrue(before > 14 && after < before * 0.6)
        val y = run(p, hard); val mid = 2 * len + SR / 10
        assertTrue("vowels stay", (mid until mid + SR / 10).all { abs(y[it + lat] - hard[it]) < 0.02f })
    }

    @Test fun rebuiltVoiceHasTheNewPitchTheSameLoudnessAndNothingOfTheOldWave() {
        val p = params(FxChain.P_REBUILD to 1f); val v = vowel(120f, 1.5f); val from = SR / 2; val to = SR * 5 / 4
        for (st in listOf(0f, 5f, -3f)) {
            val y = run(p, v, st); val want = 120f * 2f.pow(st / 12f)
            assertEquals("pitch at $st st", want, f0Of(y, from, to), want * 0.02f)
            assertEquals("level at $st st", 20 * kotlin.math.log10(rms(v, from, to)), 20 * kotlin.math.log10(rms(y, from, to)), 2.0)
        }
        // the same sound with other phases is another wave, but the rebuilt one can't tell them apart
        val r = java.util.Random(1); val ph = DoubleArray(21) { r.nextDouble() * 6.28 }
        val w = FloatArray(v.size) { i -> var s = 0.0; for (k in 1..20) s += sin(2 * PI * 120 * k * i / SR + ph[k]) / k; (0.3 * s).toFloat() }
        fun shape(x: FloatArray) = listOf(0f to 500f, 500f to 1500f, 1500f to 4000f).map { (a, b) -> 10 * kotlin.math.log10(band(run(p, x), from, a, b).first) }
        shape(v).zip(shape(w)).forEach { (a, b) -> assertEquals(a, b, 2.5) }
        assertTrue("silence stays silence", run(p, FloatArray(SR)).all { abs(it) < 1e-4f })
        val x = burstsWithRoomNoise(); val seg = SR * 6 / 10; val y = run(p, x)
        assertTrue("the room is gone once it has been heard", rms(y, 3 * seg + seg / 3, 4 * seg - seg / 10) < 1e-4)
        val late = FloatArray(SR * 2) + x   // digital silence first, like before push to talk is pressed
        assertTrue("also after a closed microphone", run(p, late).let { z -> rms(z, 2 * SR + 5 * seg + seg / 3, 2 * SR + 6 * seg - seg / 10) } < 1e-4)
    }

    /** A simple room: four echoes that feed themselves (Schroeder), silent (60 dB down) after [t60] s */
    private fun room(x: FloatArray, t60: Float): FloatArray { val out = x.copyOf()
        for (d in intArrayOf(1613, 1777, 1949, 2131)) { val g = 10f.pow(-3f * d / (SR * t60)); val b = FloatArray(d); for (i in x.indices) { val e = b[i % d]; b[i % d] = x[i] + e * g; out[i] += 0.07f * e } }
        return out }

    @Test fun roomEchoGoesAndTheDryVoiceStays() {
        val on = SR * 4 / 10; val len = SR; val x = (vowel(150f, 0.4f) + FloatArray(SR * 6 / 10)).let { it + it + it + it + it + it }; val lat = (0.03 * SR).toInt()
        val p = params(FxChain.P_DEREVERB to 1f); val wet = room(x, 0.6f); val y = run(p, wet)
        fun db(z: FloatArray, from: Int, to: Int) = 20 * kotlin.math.log10(rms(z, from, to))
        val tail = (3..5).map { val a = it * len + on; db(y, a + SR / 8 + lat, a + SR / 3 + lat) - db(wet, a + SR / 8, a + SR / 3) }.average()
        val voice = (3..5).map { val a = it * len; db(y, a + SR / 10 + lat, a + on + lat) - db(wet, a + SR / 10, a + on) }.average()
        println("room echo: tail %+.1f dB, voice %+.1f dB".format(tail, voice))
        assertTrue("tail $tail", tail < -8); assertEquals(0.0, voice, 2.0)
        val z = run(p, x); assertTrue("a dry voice stays", (3 * len + SR / 10 until 3 * len + on).all { abs(z[it + lat] - x[it]) < 0.02f })
        val held = room(vowel(150f, 4f), 1f); assertEquals("a held note stays, at most half of it is taken for echo", 0.0, db(run(p, held), SR * 3, SR * 7 / 2) - db(held, SR * 3, SR * 7 / 2), 3.1)
    }

    /** Pulses at the samples [at] says, through resonances side by side: frequency, bandwidth, strength */
    private fun throat(sec: Float, at: (Int) -> Boolean, vararg res: Triple<Double, Double, Double>): FloatArray { val out = FloatArray((SR * sec).toInt())
        for ((f, bw, g) in res) { val r = kotlin.math.exp(-PI * bw / SR); val c = 2 * r * kotlin.math.cos(2 * PI * f / SR); var y1 = 0.0; var y2 = 0.0
            for (i in out.indices) { val y = (if (at(i)) 1.0 else 0.0) + c * y1 - r * r * y2; y2 = y1; y1 = y; out[i] += (0.15 * g * y * sin(2 * PI * f / SR)).toFloat() } }
        return out }
    private val AH = arrayOf(Triple(650.0, 90.0, 1.0), Triple(1700.0, 120.0, 0.4), Triple(2600.0, 150.0, 0.2))

    @Test fun standardVocalCordsAreTheSameForBreathyAndCreakyVoices() {
        val p = params(FxChain.P_CORDS_STD to 1f); val from = SR; val to = SR * 7 / 4
        /** a vowel whose first harmonic is [k] times as strong as usual */
        fun voice(k: Double) = vowel(150f, 2f).also { v -> for (i in v.indices) v[i] += ((k - 1) * 0.15 * sin(2 * PI * 150 * i / SR)).toFloat() }
        for (st in listOf(0f, 5f)) { val f = 150.0 * 2.0.pow(st / 12.0)
            fun h12(x: FloatArray, q: FloatArray) = run(q, x, st).let { 20 * kotlin.math.log10(bandLevel(it, f, from, to) / bandLevel(it, 2 * f, from, to)) }
            val before = h12(voice(0.7), FxChain.neutral()) - h12(voice(0.2), FxChain.neutral()); val after = h12(voice(0.7), p) - h12(voice(0.2), p)
            println("vocal cords at %+.0f st: first harmonics %.1f dB apart, %.1f dB after".format(st, before, after))
            assertTrue(before > 9 && abs(after) < before / 3)
            assertEquals("pitch", f.toFloat(), f0Of(run(p, voice(1.0), st), from, to), f.toFloat() * 0.02f)
        }
    }

    /** "ah" whose voice breaks into creak for 0.3 s: slow, irregular pulses with no pitch or a far too low one */
    private val creaky: FloatArray by lazy { val r = java.util.Random(5); val on = HashSet<Int>(); var i = 0
        while (i < SR * 2) { on += i; i += if (i in SR until SR * 13 / 10) (SR / 50.0 * (0.7 + 0.6 * r.nextDouble())).toInt() else SR / 120 }
        throat(2f, { it in on }, *AH) }

    @Test fun creakBecomesVoiceAndIsNoVoicelessConsonant() {
        val a = SR * 21 / 20; val b = SR * 5 / 4; val lat = (0.03 * SR).toInt()
        fun found(y: FloatArray, l: Int): List<Float> { val t = PitchTracker(SR); val f = ArrayList<Float>(); var i = a + l; while (i + HOP <= b + l) { t.push(y, i, HOP); if (t.voiced) f += t.f0; i += HOP }; return f }
        val none = found(creaky, 0).count { it > 100 }; val now = found(run(params(FxChain.P_CORDS_STD to 1f), creaky), lat)
        println("creak: pitch in $none of 20 blocks, ${now.size} after, ${now.sorted()[now.size / 2]} Hz")
        assertTrue(none < 5 && now.size > 15); assertEquals(120f, now.sorted()[now.size / 2], 4f)
        val y = run(params(FxChain.P_STOP_STD to 1f), creaky)
        assertEquals("Standard consonants leaves it alone", 0.0, 20 * kotlin.math.log10(rms(y, a + lat, b + lat) / rms(creaky, a, b)), 1.0)
    }

    @Test fun nasalAndClearVoicesBecomeEquallyNasal() {
        /** "ah" with the nose's resonance [k] times as strong as the mouth's */
        fun voice(k: Double) = throat(3f, { it % (SR / 130) == 0 }, *AH, Triple(250.0, 80.0, k))
        val clear = voice(0.1); val nasal = voice(1.4); val from = SR * 2; val to = SR * 11 / 4; val p = params(FxChain.P_NASAL_STD to 1f)
        for (st in listOf(0f, 7f)) { val f = SR / (SR / 130) * 2.0.pow(st / 12.0)
            fun nose(x: FloatArray, q: FloatArray) = run(q, x, st).let { 20 * kotlin.math.log10(bandLevel(it, 2 * f, from, to) / bandLevel(it, 5 * f, from, to)) }
            val before = nose(nasal, FxChain.neutral()) - nose(clear, FxChain.neutral()); val after = nose(nasal, p) - nose(clear, p)
            println("nasality at %+.0f st: %.1f dB apart, %.1f dB after".format(st, before, after))
            assertTrue(before > 10 && after < before * 0.6)
        }
    }

    @Test fun voicedConsonantsComeOutEquallyStrongAndVowelsStay() {
        val p = params(FxChain.P_SOFT_STD to 1f); val v = vowel(150f, 0.3f); val n = SR / 10; val lat = (0.03 * SR).toInt(); val off = FxChain.neutral()
        /** what is left of a voice behind closed lips: its two lowest harmonics */
        fun hum(amp: Float) = FloatArray(n) { i -> (amp * (sin(2 * PI * 150 * i / SR) + 0.4 * sin(2 * PI * 300 * i / SR))).toFloat() }
        fun word(c: FloatArray) = (v + c).let { it + it + it + it }
        val at = 2 * (v.size + n) + v.size + n / 4
        fun lvl(x: FloatArray, q: FloatArray, l: Int) = 20 * kotlin.math.log10(rms(run(q, x), at + l, at + l + n / 2))
        val soft = word(hum(0.02f)); val hard = word(hum(0.16f))
        val before = lvl(hard, off, 0) - lvl(soft, off, 0); val after = lvl(hard, p, lat) - lvl(soft, p, lat)
        println("voiced consonants: %.1f dB apart, %.1f dB after".format(before, after))
        assertTrue(before > 14 && after < before * 0.6)
        val y = run(p, hard); val mid = 2 * (v.size + n) + SR / 10
        assertTrue("vowels stay", (mid until mid + SR / 10).all { abs(y[it + lat] - hard[it]) < 0.02f })
        // "z": the same hum under a hiss that sits elsewhere in every mouth
        fun z(lo: Float, hi: Float) = word(hum(0.1f).also { h -> hiss(lo, hi, 0.03f, 0.1f).forEachIndexed { i, s -> h[i] += s } })
        fun mid(x: FloatArray, q: FloatArray, l: Int) = centroid(run(q, x), at + l, at + l + n / 2, 3000.0, 12000.0)
        val low = z(5600f, 6400f); val high = z(8500f, 9500f)
        assertTrue(mid(high, off, 0) - mid(low, off, 0) > 2500); assertTrue("one z for all", abs(mid(high, p, lat) - mid(low, p, lat)) < 800)
    }

    @Test fun breathGateTurnsDownQuietSoundsBetweenWords() {
        val g = java.util.Random(4); val seg = SR * 6 / 10
        // voice, then a "breath" (soft noise, ~25 dB under the voice) in each gap
        val x = (tone(0.6f) { 150.0 } + FloatArray(seg) { (g.nextGaussian() * 0.006).toFloat() }).let { b -> b + b + b + b }
        val y = run(params(FxChain.P_BREATH_GATE to 1f), x)
        fun ratioDb(from: Int, to: Int) = 20 * kotlin.math.log10(rms(y, from, to) / rms(x, from, to))
        val breath = (1..3).map { k -> ratioDb((2 * k + 1) * seg + seg / 3, (2 * k + 2) * seg) }.average()
        val voice = (1..3).map { k -> ratioDb(2 * k * seg + seg / 4, (2 * k + 1) * seg) }.average()
        println("breath gate: breaths %+.1f dB, voice %+.1f dB".format(breath, voice))
        assertTrue(breath < -12 && abs(voice) < 1)
    }

    @Test fun articulationNormalisingShrinksTheVowelContrast() {
        // a 120 Hz pulse through two resonators, switching every 0.3 s between "ah" (700 / 1200 Hz) and "ee" (300 / 2300 Hz)
        fun res(f: Double, bw: Double): DoubleArray { val r = kotlin.math.exp(-PI * bw / SR); return doubleArrayOf(2 * r * kotlin.math.cos(2 * PI * f / SR), -r * r) }
        val seg = SR * 3 / 10; val n = seg * 12
        val x = FloatArray(n); var a1 = 0.0; var a2 = 0.0; var b1 = 0.0; var b2 = 0.0
        for (i in 0 until n) {
            val ee = (i / seg) % 2 == 1
            val r1 = res(if (ee) 300.0 else 700.0, 90.0); val r2 = res(if (ee) 2300.0 else 1200.0, 120.0)
            val src = if (i % (SR / 120) == 0) 1.0 else 0.0
            val y1 = src + r1[0] * a1 + r1[1] * a2; a2 = a1; a1 = y1
            val y2 = y1 + r2[0] * b1 + r2[1] * b2; b2 = b1; b1 = y2
            x[i] = (y2 * 0.02).toFloat()
        }
        fun contrast(y: FloatArray): Double {   // (2.3 kHz vs 1.2 kHz band) in "ee" minus in "ah", dB, last 8 segments
            fun tilt(s: Int) = 20 * kotlin.math.log10(bandLevel(y, 2280.0, s * seg + seg / 3, (s + 1) * seg, 60.0) / bandLevel(y, 1200.0, s * seg + seg / 3, (s + 1) * seg, 60.0))
            return (4 until 12).sumOf { s -> if (s % 2 == 1) tilt(s) else -tilt(s) } / 4
        }
        val dry = contrast(run(params(FxChain.P_FMT_SHARP to 0.99f), x)); val wet = contrast(run(params(FxChain.P_VNORM to 1f), x))
        println("articulation normalising: vowel contrast %.1f → %.1f dB".format(dry, wet))
        assertTrue(wet < dry * 0.7)
    }

    @Test fun pauseShuffleChangesPausesNeverSpeech() {
        val seg = SR * 6 / 10
        val x = burstsWithRoomNoise()
        fun onsets(y: FloatArray): List<Int> {   // where each burst starts in the output (first 10 ms block above −30 dBFS after quiet)
            val l = ArrayList<Int>(); var quiet = true; var i = 0
            while (i + HOP <= y.size) { val loud = rms(y, i, i + HOP) > 0.03; if (loud && quiet) l += i; quiet = !loud; i += HOP }
            return l
        }
        val dry = onsets(x)
        val a = run(params(FxChain.P_PAUSE_SHUF to 1f), x); val b = run(params(FxChain.P_PAUSE_SHUF to 1f), x)
        val da = onsets(a).zip(dry).map { (o, d) -> (o - d) * 1000 / SR }; val db = onsets(b).zip(dry).map { (o, d) -> (o - d) * 1000 / SR }
        println("pause shuffle: extra delay per phrase $da ms / $db ms")
        assertEquals(dry.size, onsets(a).size)
        assertTrue("0–250 ms (+ one block)", (da + db).all { it in 0..260 })
        assertTrue("a secret per pause: the two runs differ", da != db)
        // inside a phrase the output is the input, only later (found to the sample: the onsets above are 10 ms blocks)
        val s1 = dry[1] + seg / 4
        val e = (da[1] * SR / 1000 - HOP..da[1] * SR / 1000 + HOP).filter { it >= 0 }.minOf { d ->
            (0 until seg / 2).sumOf { k -> (a[s1 + d + k] - x[s1 + k]).toDouble().let { it * it } } }
        val ref = (0 until seg / 2).sumOf { k -> x[s1 + k].toDouble().let { it * it } }
        assertTrue("speech unchanged: residual ${10 * kotlin.math.log10(e / ref)} dB", e / ref < 0.01)
        assertArrayEquals(x, run(params(FxChain.P_PAUSE_SHUF to 0f), x), 0f)
    }

    @Test fun soundTimingChangesLengthsWithinItsDelayAndKeepsThePitch() {
        val x = burstsWithRoomNoise(); val seg = SR * 6 / 10; val p = params(FxChain.P_TIMING to 1f)
        val sh = VoiceShaper(SR, 1L).also { it.set(p) }; val buf = FloatArray(HOP); var lo = 1e9f; var hi = 0f; var moves = 0; var last = 0f
        val a = FloatArray(x.size)
        for (i in 0 until x.size / HOP) {
            System.arraycopy(x, i * HOP, buf, 0, HOP); sh.begin(buf, HOP, 0f); sh.process(buf, HOP); System.arraycopy(buf, 0, a, i * HOP, HOP)
            val d = sh.latencyMs; lo = minOf(lo, d); hi = maxOf(hi, d); if (d != last && (i * HOP) % (2 * seg) < seg) moves++; last = d
        }
        println("sound timing: delay %.0f–%.0f ms, %d jumps inside 4 bursts of 0.6 s, clicks %.1f dB (input %.1f)".format(lo, hi, moves, hfLevel(a), hfLevel(x)))
        assertTrue("0–100 ms", lo >= 0f && hi <= 100.5f && hi > 20f)
        assertTrue("lengths change inside the sounds", moves >= 8)
        assertEquals(150f, f0Of(a, 0, a.size), 1f)
        assertTrue("clicks", hfLevel(a) < hfLevel(x) + 2.0)
        val b = run(p, x); assertTrue("a secret: the two runs differ", a.indices.any { abs(a[it] - b[it]) > 1e-2f })
        assertArrayEquals(x, run(params(FxChain.P_TIMING to 0f), x), 0f)
    }

    @Test fun neutralMelodyHidesTheContourAndTheStress() {
        val x0 = tone(8f) { i -> 160.0 * 2.0.pow(3 * sin(2 * PI * 0.8 * i / SR) / 12) }
        val x = FloatArray(x0.size) { x0[it] * (0.6f + 0.4f * sin(2 * PI * 0.5 * it / SR).toFloat()) }
        fun corr(a: List<Float>, b: List<Float>): Double { val ma = a.average(); val mb = b.average()
            return a.indices.sumOf { (a[it] - ma) * (b[it] - mb) } / (sd(a) * sd(b) * a.size) }
        fun contour(y: FloatArray): List<Float> { val t = PitchTracker(SR); var l = 0f; val f = ArrayList<Float>(); var i = 0
            while (i + HOP <= y.size) { t.push(y, i, HOP); if (t.voiced) l = midi(t.f0); if (i >= 2 * SR) f.add(l); i += HOP }; return f }
        fun loud(y: FloatArray) = (2 * SR until x.size - HOP step HOP).map { (20 * kotlin.math.log10(rms(y, it, it + HOP) + 1e-9)).toFloat() }
        val p = params(FxChain.P_PROSODY to 1f)
        val dry = contour(x); val a = run(p, x); val b = run(p, x); val ca = contour(a); val cb = contour(b)
        // the same with pitch habits on: both together must not turn the melody upside down
        val cm = contour(run(params(FxChain.P_PROSODY to 1f, FxChain.P_F0_MAP to 1f, FxChain.P_F0_SPREAD to 1f), x))
        println("neutral melody: follows the input %.2f / %.2f (with pitch habits %.2f), two runs alike %.2f, spread %.1f → %.1f st, loudness %.1f → %.1f dB"
            .format(corr(dry, ca), corr(dry, cb), corr(dry, cm), corr(ca, cb), sd(dry), sd(ca), sd(loud(x)), sd(loud(a))))
        assertTrue(abs(corr(dry, ca)) < 0.4 && abs(corr(dry, cb)) < 0.4 && abs(corr(dry, cm)) < 0.4)
        assertTrue("a secret melody", corr(ca, cb) < 0.9)
        assertTrue("still has a melody", sd(ca) > 0.5)
        assertTrue(sd(loud(a)) < sd(loud(x)) * 0.5)
    }

    @Test fun pitchCompressionShrinksJumpsAndKeepsTheSpeakersOwnPitch() {
        // the first 0.3 s an octave high (an excited start, or a tracker error), then 140 Hz with a sudden 7 st jump every 0.4 s
        val x = tone(8f) { i -> if (i < SR * 3 / 10) 280.0 else if (i / (SR * 4 / 10) % 4 == 1) 140.0 * 2.0.pow(7.0 / 12) else 140.0 }
        fun contour(y: FloatArray): List<Float> { val t = PitchTracker(SR); val f = ArrayList<Float>(); var i = 0
            while (i + HOP <= y.size) { t.push(y, i, HOP); if (t.voiced && i >= 3 * SR) f.add(midi(t.f0)); i += HOP }; return f }
        val dry = contour(x); val y = contour(run(params(FxChain.P_PITCH_COMP to 0.8f), x)); val own = midi(140f)
        println("pitch compression: spread %.1f → %.1f st, median %.1f st off".format(sd(dry), sd(y), y.sorted()[y.size / 2] - own))
        assertTrue(sd(y) < sd(dry) * 0.4f)
        assertEquals("stays at the speaker's own pitch", own, y.sorted()[y.size / 2], 0.7f)
        assertArrayEquals(x, run(params(FxChain.P_PITCH_COMP to 0f), x), 0f)
    }

    @Test fun vocalCordScrambleChangesTheWaveformNotTheSpectrum() {
        val x = tone(1f) { 150.0 }; val p = params(FxChain.P_PHASE to 1f)
        val a = run(p, x, seed = 1); val b = run(p, x, seed = 1)
        val d = (1..20).map { k -> 20 * kotlin.math.log10(bandLevel(a, 150.0 * k, SR / 2, SR, 2.0) / bandLevel(x, 150.0 * k, SR / 2, SR, 2.0)) }
        // how well one pitch period of [y] fits the input's, at the best shift
        fun fit(y: FloatArray) = (0 until SR / 150).maxOf { s -> (0 until SR / 10).sumOf { (x[SR / 2 + it] * y[SR / 2 + it + s]).toDouble() } } / (rms(x, SR / 2, SR) * rms(y, SR / 2, SR) * SR / 10)
        println("vocal cords: harmonics within %.2f dB, pulse shape alike %.2f / %.2f (input %.2f)".format(d.maxOf { abs(it) }, fit(a), fit(b), fit(x)))
        assertTrue(d.all { abs(it) < 1.0 })
        assertTrue("pulse shape changed", fit(a) < 0.95 && fit(b) < 0.95)
        assertTrue("secret", a.indices.any { abs(a[it] - b[it]) > 1e-2f })
        // redrawn in a pause without a click
        val y = burstsWithRoomNoise(); assertTrue("clicks", hfLevel(run(p, y)) < hfLevel(y) + 1.0)
        assertArrayEquals(x, run(params(FxChain.P_PHASE to 0f), x), 0f)
    }

    @Test fun artificialSilenceReplacesTheBackgroundBetweenWords() {
        val g = java.util.Random(4); val seg = SR * 6 / 10
        val x = (tone(0.6f) { 150.0 } + FloatArray(seg) { (g.nextGaussian() * 0.006).toFloat() }).let { b -> b + b + b + b }
        val y = run(params(FxChain.P_ROOM_TONE to 1f), x)
        // how much of the input is still in the output during the second half of the gaps, and how loud the new noise is
        val left = (0..3).map { k -> val a = (2 * k + 1) * seg + seg / 2; var c = 0.0; var e = 0.0
            for (i in a until a + seg / 2) { c += x[i] * y[i]; e += x[i] * x[i] }; 20 * kotlin.math.log10(abs(c / e) + 1e-9) }
        val tone = (0..3).map { k -> 20 * kotlin.math.log10(rms(y, (2 * k + 1) * seg + seg / 2, (2 * k + 2) * seg)) }
        val voice = (0..3).map { k -> 20 * kotlin.math.log10(rms(y, 2 * k * seg + seg / 4, (2 * k + 1) * seg) / rms(x, 2 * k * seg + seg / 4, (2 * k + 1) * seg)) }
        println("artificial silence: background left $left dB, new noise $tone dBFS, voice $voice dB")
        assertTrue(left.all { it < -30 } && tone.all { it in -63.0..-57.0 } && voice.all { abs(it) < 0.5 })
        assertTrue("clicks", hfLevel(y) < hfLevel(x) + 1.0)
    }

    @Test fun umIsMutedAndWordsAreNot() {
        val gap = FloatArray(SR * 3 / 10)
        val um = tone(0.6f) { 120.0 }
        // a word: pitch and loudness move the way they do in speech
        val w = tone(0.6f) { i -> 120.0 * 2.0.pow(3 * sin(2 * PI * 1.5 * i / SR) / 12) }.let { t -> FloatArray(t.size) { t[it] * (0.6f + 0.4f * sin(2 * PI * 3 * it / SR).toFloat()) } }
        val x = w + gap + um + gap + w + gap
        val y = run(params(FxChain.P_NO_UM to 1f), x)
        fun db(from: Float, to: Float) = 20 * kotlin.math.log10(rms(y, (from * SR).toInt(), (to * SR).toInt()) / rms(x, (from * SR).toInt(), (to * SR).toInt()) + 1e-9)
        println("um: first word %.1f dB, um start %.1f dB, um rest %.1f dB, next word %.1f dB".format(db(0f, 0.6f), db(0.9f, 1.1f), db(1.35f, 1.5f), db(1.8f, 2.4f)))
        assertTrue(abs(db(0f, 0.6f)) < 0.5 && abs(db(1.8f, 2.4f)) < 0.5 && db(1.35f, 1.5f) < -20)
    }

    @Test fun touchPadBendsPitch() {
        val x = tone(1.2f) { 200.0 }
        assertEquals(200f * 2f.pow(5f / 12f), f0Of(run(params(FxChain.P_BEND_PITCH to 5f), x), SR / 2, x.size), 3f)
        assertTrue(run(params(FxChain.P_BEND_FMT to -6f), x).all { it.isFinite() })
    }

    // ------------------------------------------------------------------ vocal features, part three

    /** Shifter ratio of every sample (no audio processing), for pitch-modulation tests */
    private fun sampleRatios(p: FloatArray, x: FloatArray): FloatArray {
        val sh = VoiceShaper(SR, 1L).also { it.set(p) }; val buf = FloatArray(HOP); val r = FloatArray(x.size / HOP * HOP)
        for (b in 0 until x.size / HOP) { System.arraycopy(x, b * HOP, buf, 0, HOP); sh.begin(buf, HOP, 0f); for (k in 0 until HOP) r[b * HOP + k] = sh.ratio(1f) }
        return r
    }

    @Test fun naturalVibratoWaitsForAHeldSoundAndItsSpeedDrifts() {
        val x = vowel(150f, 3f)
        fun st(r: FloatArray, i: Int) = 12f * kotlin.math.log2(r[i])
        fun swing(r: FloatArray, a: Int, b: Int) = (a until b).maxOf { abs(st(r, it)) }
        fun periods(r: FloatArray) = (SR + 1 until r.size).filter { st(r, it - 1) < 0f && st(r, it) >= 0f }.zipWithNext { a, b -> (b - a) * 1000f / SR }
        val nat = sampleRatios(params(FxChain.P_VIB_DEPTH to 0.5f, FxChain.P_VIB_NAT to 1f, FxChain.P_VIB_DELAY to 400f), x)
        val plain = sampleRatios(params(FxChain.P_VIB_DEPTH to 0.5f), x)
        val pn = periods(nat); val pp = periods(plain)
        println("natural vibrato: first 0.3 s %.3f st (plain %.3f), later %.2f st; periods %.0f–%.0f ms (plain %.0f–%.0f)".format(
            swing(nat, 0, SR * 3 / 10), swing(plain, 0, SR * 3 / 10), swing(nat, SR, x.size), pn.min(), pn.max(), pp.min(), pp.max()))
        assertTrue("nothing before the delay", swing(nat, 0, SR * 3 / 10) < 0.02f)
        assertTrue("the plain vibrato starts at once", swing(plain, 0, SR * 3 / 10) > 0.45f)
        assertEquals("then the full depth, ± its drift", 0.5f, swing(nat, SR, x.size), 0.2f)
        assertTrue("its speed drifts", pn.max() - pn.min() > 6f && pp.max() - pp.min() < 1f)
    }

    /** A 120 Hz pulse through four resonators, [f] = (F1, F2) per segment of [seg] samples, cycling; F3 2800 and F4 3800 Hz always (without them the
     *  tracker takes the F2 of "e" and "i" for an F3, as it would never happen in speech) */
    private fun formantVowels(f: List<Pair<Double, Double>>, seg: Int, cycles: Int): FloatArray {
        fun res(fr: Double, bw: Double): DoubleArray { val r = kotlin.math.exp(-PI * bw / SR); return doubleArrayOf(2 * r * kotlin.math.cos(2 * PI * fr / SR), -r * r) }
        val n = seg * f.size * cycles; val x = FloatArray(n); val z = DoubleArray(8); val r3 = res(2800.0, 160.0); val r4 = res(3800.0, 200.0)
        for (i in 0 until n) {
            val (f1, f2) = f[(i / seg) % f.size]
            var y = if (i % (SR / 120) == 0) 1.0 else 0.0
            for ((k, r) in listOf(res(f1, 90.0), res(f2, 120.0), r3, r4).withIndex()) { val o = y + r[0] * z[2 * k] + r[1] * z[2 * k + 1]; z[2 * k + 1] = z[2 * k]; z[2 * k] = o; y = o }
            x[i] = (y * 0.005).toFloat()
        }
        return x
    }
    /** Centroid of the harmonics of [f0] between [lo] and [hi] Hz over samples [a, b) */
    private fun centroid(y: FloatArray, a: Int, b: Int, lo: Double, hi: Double, f0: Double = 120.0): Double {
        var s = 0.0; var w = 0.0; var h = kotlin.math.ceil(lo / f0) * f0
        while (h <= hi) { val l = bandLevel(y, h, a, b, 4.0); s += l * l; w += l * l * h; h += f0 }
        return w / s
    }

    @Test fun falsettoJumpsUpAndLeavesTheResonancesWhereTheyWere() {
        val x = formantVowels(listOf(700.0 to 1200.0), SR, 2)
        val fal = run(params(FxChain.P_FALSETTO to 1f, FxChain.P_FALS_ST to 9f), x); val shifted = run(params(), x, semis = 9f)
        val f0 = 120.0 * 2.0.pow(9.0 / 12.0)
        val c0 = centroid(x, SR, 2 * SR, 300.0, 4000.0); val cf = centroid(fal, SR, 2 * SR, 300.0, 4000.0, f0); val cs = centroid(shifted, SR, 2 * SR, 300.0, 4000.0, f0)
        println("falsetto: f0 %.0f Hz, resonance centroid %.0f Hz (voice %.0f, plain pitch shift %.0f)".format(f0Of(fal, SR / 2, x.size), cf, c0, cs))
        assertEquals(f0.toFloat(), f0Of(fal, SR / 2, x.size), 6f)
        assertTrue("resonances stay", abs(cf - c0) < 0.35 * abs(cs - c0))
        assertArrayEquals(x, run(params(FxChain.P_FALS_ST to 12f), x), 0f)
    }

    /** Silence, a vowel that starts at once, a quiet dark creak (45 Hz pulses, −20 dB), silence, the vowel, a quiet bright hiss, silence */
    private fun edges(): Triple<FloatArray, IntArray, Int> {
        val q = FloatArray(SR * 3 / 10); val v = vowel(150f, 0.4f); val t = SR * 2 / 10
        var lp = 0.0
        val creak = FloatArray(t) { i -> val ph = i % (SR / 45); val s = if (ph < SR / 400) 0.6 else 0.0; lp += (s - lp) * 0.05; (lp * 0.1).toFloat() }
        val x = q + v + creak + q + v + hiss(4000f, 8000f, 0.03f, 0.2f) + q
        val vowel1 = q.size; val tail1 = vowel1 + v.size; val vowel2 = tail1 + t + q.size
        return Triple(x, intArrayOf(vowel1, tail1, vowel2, vowel2 + v.size), t)
    }

    @Test fun standardStartsAndEndsSoftenAttacksAndCutCreakButKeepAFinalHiss() {
        val (x, at, t) = edges(); val y = run(params(FxChain.P_EDGE_STD to 1f), x)
        fun db(a: Int, b: Int) = 20 * kotlin.math.log10(rms(y, a, b) / rms(x, a, b))
        val attack = db(at[0], at[0] + SR / 200); val body = db(at[0] + SR / 20, at[1]); val creak = db(at[1] + SR / 25, at[1] + t); val hiss = db(at[3] + SR / 25, at[3] + t)
        println("standard edges: first 5 ms %.1f dB, vowel %.2f dB, creaky tail %.1f dB, final hiss %.1f dB".format(attack, body, creak, hiss))
        assertTrue("the hard start is softened", attack < -10.0)
        assertEquals("the vowel itself stays", 0.0, body, 0.5)
        assertTrue("the creak is gone", creak < -15.0)
        assertEquals("an \"s\" at the end stays", 0.0, hiss, 2.0)
    }

    @Test fun startAndEndStylesShapeOnlyTheEdges() {
        // a vowel that stops gently: 0.3 s steady, then 0.3 s fade
        val v = vowel(150f, 0.6f).also { for (i in it.indices) if (i > SR * 3 / 10) it[i] *= 1f - (i - SR * 3 / 10f) / (SR * 3 / 10f) }
        val q = FloatArray(SR * 3 / 10); val x = q + v + q; val on = q.size; val tail = on + SR * 47 / 100
        fun db(y: FloatArray, a: Int, b: Int) = 20 * kotlin.math.log10(rms(y, a, b) / rms(x, a, b))
        val hard = run(params(FxChain.P_ONSET to 1f), x); val soft = run(params(FxChain.P_ONSET to -1f), x)
        val creaky = run(params(FxChain.P_OFFSET to 1f), x); val breathy = run(params(FxChain.P_OFFSET to -1f), x)
        // creak: the level inside each 150 Hz period (one window) jumps around, a smooth fade doesn't
        fun wobble(y: FloatArray): Double { val l = (tail until tail + SR / 20 step SR / 150).map { rms(y, it, it + SR / 150) }; return sd(l.map { it.toFloat() }) / l.average() }
        println("edge styles: hard start %+.1f dB, breathy start %+.1f dB in the first 10 ms; middle %+.2f / %+.2f dB; tail wobble %.2f (dry %.2f), breathy tail noise share %.3f (dry %.3f)".format(
            db(hard, on, on + SR / 100), db(soft, on, on + SR / 100), db(hard, on + SR / 5, on + SR * 3 / 10), db(creaky, on + SR / 5, on + SR * 3 / 10),
            wobble(creaky), wobble(x), hiShare(breathy, tail, tail + SR / 10), hiShare(x, tail, tail + SR / 10)))
        assertTrue("hard: louder start", db(hard, on, on + SR / 100) > 2.0)
        assertTrue("breathy: slower start", db(soft, on, on + SR / 100) < -3.0)
        assertTrue("breathy: a puff of breath", hiShare(soft, on, on + SR / 10) > 3 * hiShare(x, on, on + SR / 10))
        for (y in listOf(hard, soft, creaky, breathy)) assertEquals("the middle stays", 0.0, db(y, on + SR / 5, on + SR * 3 / 10), 0.3)
        assertTrue("creaky end", wobble(creaky) > 3 * wobble(x))
        assertTrue("breathy end", hiShare(breathy, tail, tail + SR / 10) > 3 * hiShare(x, tail, tail + SR / 10))
    }
    /** Energy above 3 kHz over all, samples [a, b) (first difference ≈ +6 dB/oct, enough to tell hiss from a 1/k vowel) */
    private fun hiShare(y: FloatArray, a: Int, b: Int): Double {
        var hp = 0.0; var all = 0.0; var l1 = 0.0; var l2 = 0.0
        for (i in a until b) { l1 += (y[i] - l1) * 0.33; l2 += (l1 - l2) * 0.33; val h = y[i] - l2; hp += h * h; all += y[i] * y[i] }
        return hp / all
    }

    /** Lengths of the bursts in [y] (10 ms blocks above −30 dBFS), ms, and where each starts */
    private fun bursts(y: FloatArray): List<Pair<Int, Int>> {
        val l = ArrayList<Pair<Int, Int>>(); var start = -1; var i = 0
        while (i + HOP <= y.size) { val loud = rms(y, i, i + HOP) > 0.03
            if (loud && start < 0) start = i
            if (!loud && start >= 0) { l += start to (i - start) * 1000 / SR; start = -1 }; i += HOP }
        return l
    }

    @Test fun vowelAndConsonantLengthsLiveAndPausesGiveTheTimeBack() {
        val g = FloatArray(SR * 6 / 10)
        // consonants: a short vowel first, as in speech (a pause is only noticed after something voiced)
        val vow = (tone(0.3f) { 150.0 } + g).let { it + it + it + it }; val cons = (tone(0.1f) { 150.0 } + hiss(3000f, 7000f, 0.15f, 0.3f) + g).let { it + it + it + it }
        val dry = bursts(vow)
        val longV = run(params(FxChain.P_VOWEL_LEN to 1.5f), vow); val shortV = run(params(FxChain.P_VOWEL_LEN to 0.7f), vow)
        val longC = run(params(FxChain.P_CONS_LEN to 1.5f), cons); val sameC = run(params(FxChain.P_VOWEL_LEN to 1.5f), cons)
        println("lengths: dry ${dry.map { it.second }} ms; vowels ×1.5 ${bursts(longV)}, ×0.7 ${bursts(shortV)}; hiss ×1.5 ${bursts(longC).map { it.second }}, with vowel length only ${bursts(sameC).map { it.second }}")
        assertEquals(4, bursts(longV).size); assertEquals(4, bursts(shortV).size)
        // ±30 ms around the target: lengths are counted in 10 ms blocks, with a part block at each edge
        assertTrue("vowels 50 % longer", bursts(longV).all { it.second in 420..490 })
        assertTrue("shorter once a pause has stored up time", bursts(shortV).drop(1).all { it.second in 180..250 })
        assertTrue("the pauses give it back", bursts(longV).zip(dry).all { (w, d) -> (w.first - d.first) * 1000 / SR < 60 })
        assertTrue("hiss 50 % longer", bursts(longC).all { it.second in 520..590 })
        assertTrue("vowel length leaves hiss alone", bursts(sameC).all { it.second in 420..480 })
        assertEquals("the pitch stays", 150f, f0Of(longV, 0, longV.size), 1f)
        assertTrue("clicks", hfLevel(longV) < hfLevel(vow) + 2.0)
        assertArrayEquals(vow, run(params(FxChain.P_VOWEL_LEN to 1f, FxChain.P_CONS_LEN to 1f), vow), 0f)
    }

    @Test fun eachVowelMovesOnItsOwn() {
        // a, e, i, o, u (average adult formants), 0.3 s each, three times
        val seg = SR * 3 / 10; val v = listOf(730.0 to 1090.0, 500.0 to 2000.0, 270.0 to 2290.0, 520.0 to 880.0, 300.0 to 870.0)
        val x = formantVowels(v, seg, 3)
        val y = run(params(FxChain.P_VOWEL to 5f), x)   // "a" opens by 5 semitones
        fun f1(z: FloatArray, k: Int): Double { val s = (10 + k) * seg; return centroid(z, s + seg / 3, s + seg, 150.0, 1400.0) }
        val moved = (0 until 5).map { 12 * kotlin.math.log2(f1(y, it) / f1(x, it)) }
        println("single vowels, \"a\" F1 +5 st: F1 centroid moved a %.2f, e %.2f, i %.2f, o %.2f, u %.2f st".format(*moved.toTypedArray()))
        assertTrue("a moves", moved[0] > 1.5)
        assertTrue("i and u stay", abs(moved[2]) < 0.5 && abs(moved[4]) < 0.5)
        assertTrue("a moves most", moved.drop(1).all { it < moved[0] * 0.6 })
    }
}
