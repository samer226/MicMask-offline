package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F
import micmask.core.FormantEnvShifter
import micmask.core.PitchTracker
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Voice characteristics for the basic voice changer (parameters 17..46 and 59..76 of the shared array, see [FxSpec]).
 *
 * Per 10 ms block, in this order:
 *  1. [begin] with the dry mic block: pitch tracking (intonation range, vocal fry), formant settings.
 *  2. [ratio] per sample → PitchShifter: base pitch × intonation offset × vibrato × jitter × pitch correction × touch-pad bend.
 *  3. [process] on the shifted block: formants (overall, F1–F4 position/strength, definition, natural-timbre
 *     compensation) and whisper via FormantEnvShifter (+30 ms latency only while active) → harmonizer → vocoder →
 *     breath, roughness, fry, tremolo → harmonic exciter → effort tilt, nasality, ring, sibilance → emotion-mask
 *     effort leveling → ring modulation, high cut → walkie-talkie beep.
 * Then FxChain runs as before. Neutral settings cost (almost) nothing.
 * Voiceprint protection: McAdams warp and generic-speaker morph (formant engine), pitch-habit replacement (running
 * mean/spread of f0 mapped to a target) and a random voice drawn per session ([reset] / constructor [seed]).
 * [set] may be called from any thread (applied at the next [begin]); everything else on the audio thread.
 */
class VoiceShaper(private val sr: Int = 48000, seed: Long = System.nanoTime()) {
    @Volatile private var pending: FloatArray? = null
    /** Settings as given (before the per-session randomisation) */
    private var raw = FxSpec.neutral()
    private var p = raw
    fun set(params: FloatArray) { pending = FxSpec.sanitize(params) }

    // Random voice per session: fixed draws in −1..1, scaled by P_RANDOM whenever settings change; new draws on reset
    private val rv = FloatArray(10)
    private var rndSt = 0f
    private fun draw(seed: Long) {
        var r = seed xor 0x5DEECE66DL; if (r == 0L) r = 1L
        for (i in rv.indices) { r = r xor (r shl 13); r = r xor (r ushr 7); r = r xor (r shl 17); rv[i] = ((r ushr 40).toInt() / 8388608f) - 1f }
    }
    private fun randomized(n: FloatArray): FloatArray {
        val slots = n[F.P_VOICE_SLOTS] >= 0.5f
        val a = if (slots) maxOf(n[F.P_RANDOM], 0.5f) else n[F.P_RANDOM]
        if (a <= 0f) { rndSt = 0f; return n }
        val q = n.copyOf()
        if (slots) {
            // Unlinkable: each session becomes one of a few clearly different voices (plus the jitter below), so two sessions
            // usually don't share a voice at all. Measured (tools/anoneval): sessions linked 12–15 % vs 38 % with jitter alone.
            val (f0, mc, fm) = SLOTS[((rv[8] + 1f) * 0.5f * SLOTS.size).toInt().coerceIn(0, SLOTS.lastIndex)]
            q[F.P_F0_MAP] = 1f; q[F.P_F0_TGT] = f0; q[F.P_MCADAMS] = mc; q[F.P_FORMANT] = fm; q[F.P_F0_SPREAD] = 2.5f + rv[9]
        }
        q[F.P_FORMANT] += rv[0] * 2.5f * a
        q[F.P_F1] += rv[1] * 1.5f * a; q[F.P_F2] += rv[2] * 1.5f * a; q[F.P_F3] += rv[3] * 1.5f * a
        q[F.P_MCADAMS] += rv[4] * 0.1f * a
        q[F.P_TILT] += rv[5] * 0.3f * a; q[F.P_NASAL] += rv[6] * 0.25f * a
        rndSt = rv[7] * 2f * a
        return FxSpec.sanitize(q)
    }

    // Pitch habits: running mean / variance of the speaker's f0 (semitones re 100 Hz), ~2.5 s memory
    private val hab = micmask.core.F0Habits(); private var mapOff = 0f

    // 6 true-envelope iterations instead of 20: 2.4× cheaper on the real-time thread, harmonics within ~0.7 dB of the
    // 20-iteration result (measured on a synthetic vowel). AI mode keeps its own instance at 20.
    // lifterMax 2.5 ms: without it F1 and F2 blur into one hump for low voices and can't be moved separately; smooth 0.3: 0.6 lags behind the vowels.
    private val fenv = FormantEnvShifter(sr, iters = 6, smooth = 0.3, lifterMax = sr / 400)
    private val trk = PitchTracker(sr)

    /** Pitch-shifter grain the caller should use (ms) */
    var grainMs = 40; private set
    /** True when the pitch shifter must run this block even at base ratio 1 (vibrato, jitter, intonation) */
    var movesPitch = false; private set
    /** Algorithmic latency added by the formant stage right now */
    val latencyMs: Float get() = if (fenv.active) fenv.latencyMs else 0f

    private var semis = 0f
    private var shapeDirty = true; private var shapeSemis = Float.NaN
    private var trackOn = false; private var postOn = false

    // Music effects and emotion masking
    private val harm = Harmonizer(sr); private val voc = Vocoder(sr)
    private var tuneNote = Float.NaN; private var tuneTarget = 0f; private var tuneOff = 0f; private var tuneA = 1f
    private var shakeSm = Float.NaN; private var shakeTarget = 0f; private var shakeOff = 0f; private val shakeA = 1f - exp(-1f / (0.005f * sr))
    private var vocFollow = false; private var vocRoot = 0f
    private var dynK = 1f
    private var emoLp = 0f; private var tiltAvg = Float.NaN; private val emoLo = Bq(); private val emoHi = Bq()
    private var rogSpeak = 0; private var rogQuiet = 0; private var rogPos = -1

    fun reset(seed: Long = System.nanoTime()) {
        draw(seed); apply(raw)
        hab.reset(); mapOff = 0f
        harm.reset(); voc.reset()
        tuneNote = Float.NaN; tuneTarget = 0f; tuneOff = 0f; shakeSm = Float.NaN; shakeTarget = 0f; shakeOff = 0f
        emoLp = 0f; tiltAvg = Float.NaN; emoLo.clear(); emoHi.clear(); rogSpeak = 0; rogQuiet = 0; rogPos = -1
        fenv.reset(); trk.reset()
        intOff = 0f; intTarget = 0f; centre = Float.NaN; vibPh = 0.0; jit = 0f; jitTarget = 0f; jitCnt = 0
        envF = 0f; raspM = 0f; raspT = 0f; raspCnt = 0; fryPh = 0.0; tremPh = 0.0; rmPh = 0.0
        sibEnv = 0f; fullEnv = 0f; lvlAvg = Float.NaN; phraseT = 0f; gapBlocks = 0; crackLeft = 0; crack = 0f
        dynFast = 0f; dynSlow = 0f; dynG = 1f
        for (b in listOf(brBp, exHp, tiltLo, tiltHi, nasal, ring, sibHp, hc1, hc2)) b.clear()
    }

    // ------------------------------------------------------------------ block start

    /** Call once per block with the dry mic signal and the current base pitch shift in semitones */
    fun begin(mic: FloatArray, n: Int, semitones: Float) {
        pending?.let { pending = null; apply(it) }
        semis = semitones
        if (trackOn) trk.push(mic, 0, n)
        val voiced = trk.voiced
        var target = p[F.P_EXPR_PITCH] + p[F.P_BEND_PITCH]
        // intonation: deviation from a running centre, scaled by (k − 1); decays to 0 when unvoiced. Emotion masking flattens it too.
        val mask = p[F.P_EMO_MASK]
        val k = p[F.P_INTONATION] * (1f - 0.75f * mask)
        if (abs(k - 1f) > 0.005f && voiced) {
            val st = trk.semis(trk.f0)
            if (centre.isNaN()) centre = st else centre += (st - centre) * 0.005f   // ~2 s memory
            target += ((k - 1f) * (st - centre)).coerceIn(-12f, 12f)
        }
        // emotion masking, shaky voice: cancel the fast wobble around a ~120 ms smoothed contour (own fast path, not the intonation smoothing)
        if (mask > 0f && voiced) {
            val st = trk.semis(trk.f0)
            shakeSm = if (shakeSm.isNaN()) st else shakeSm + (st - shakeSm) * 0.08f
            shakeTarget = (-mask * (st - shakeSm)).coerceIn(-1.5f, 1.5f)
        } else { shakeTarget = 0f; if (!voiced) shakeSm = Float.NaN }
        // inflection: pitch glides up (questioning / uptalk) or down (declarative / tired) over each phrase;
        // a phrase restarts after 250 ms without voice, so the end of a phrase carries the most glide
        if (voiced) { phraseT += n.toFloat() / sr; gapBlocks = 0 } else if (++gapBlocks > 25) phraseT = 0f
        val infl = p[F.P_INFLECT]
        if (infl != 0f && voiced) target += (infl * 3f * minOf(phraseT, 2.5f)).coerceIn(-6f, 6f)
        // emphasis: louder syllables go higher (stress), up to ±4 st for ±10 dB around the running average
        val emph = p[F.P_EMPHASIS]
        if (emph > 0f && voiced) {
            var e = 0.0; for (i in 0 until n) e += mic[i] * mic[i]
            val db = (10 * kotlin.math.log10(e / n + 1e-12)).toFloat()
            if (lvlAvg.isNaN()) lvlAvg = db else lvlAvg += (db - lvlAvg) * 0.007f
            target += (emph * 4f * (db - lvlAvg) / 10f).coerceIn(-4f, 4f)
        }
        // pitch habits: move the running average to the target and rescale the spread; the offset is held between syllables
        val map = p[F.P_F0_MAP]
        if (map > 0f && voiced) {
            val st = trk.semis(trk.f0)
            hab.learn(st)
            mapOff = hab.mean(map, trk.semis(p[F.P_F0_TGT]), semis)
            target += hab.spread(st, map, p[F.P_F0_SPREAD])
        }
        if (map > 0f) target += mapOff
        target += rndSt
        intTarget = target
        // pitch correction: snap the expected output note to the chosen key/scale; the correction is held through unvoiced gaps
        if (p[F.P_TUNE] > 0f && voiced) {
            val out = 69f + 12f * log2(trk.f0 / 440f) + semis + target + shakeTarget
            val near = nearestNote(out)
            if (tuneNote.isNaN() || (near != tuneNote && abs(out - near) + 0.3f < abs(out - tuneNote))) tuneNote = near
            tuneTarget = (tuneNote - out) * p[F.P_TUNE]
        }
        if (vocFollow) vocRoot = if (voiced) trk.f0 * lastRatio else 0f
        // voice cracks: brief random upward breaks while voiced
        val ck = p[F.P_CRACK]
        if (ck > 0f && voiced && crackLeft <= 0 && (rand() + 1f) * 0.5f < ck * 0.025f) {
            crackLeft = (sr * (0.06f + 0.09f * (rand() + 1f) * 0.5f)).toInt(); crackSt = 5f + 5f * (rand() + 1f) * 0.5f
        }
        // formants: overall + per-formant, minus the natural-timbre share of the pitch shift (slider + emotion pitch;
        // at keep = 0 an emotion costs no formant stage, so no extra latency). Only rebuilt on change.
        if (!shapeDirty && semitones == shapeSemis) return
        shapeDirty = false; shapeSemis = semitones
        val base = p[F.P_FORMANT] + p[F.P_BEND_FMT] - p[F.P_FMT_KEEP] * (semis + p[F.P_EXPR_PITCH])
        val shifted = 2f.pow((semis + p[F.P_EXPR_PITCH]) / 12f)   // the pitch shifter has already moved the formants along
        fenv.setShape(
            floatArrayOf(base + p[F.P_F1], base + p[F.P_F2], base + p[F.P_F3], base + p[F.P_F4]),
            floatArrayOf(p[F.P_F1_DB], p[F.P_F2_DB], p[F.P_F3_DB], p[F.P_F4_DB]),
            floatArrayOf(p[F.P_F1_HZ] * shifted, p[F.P_F2_HZ] * shifted, p[F.P_F3_HZ] * shifted, p[F.P_F4_HZ] * shifted),
            p[F.P_FMT_SHARP], p[F.P_WHISPER], p[F.P_MCADAMS], p[F.P_MORPH])
    }

    // ------------------------------------------------------------------ pitch modulation

    private var intOff = 0f; private var intTarget = 0f; private var centre = Float.NaN; private var intA = 0f
    private var vibPh = 0.0; private var vibStep = 0.0
    private var jit = 0f; private var jitTarget = 0f; private var jitCnt = 0; private var jitPeriod = 1; private var jitA = 0f
    private var lastRatio = 1f
    private var lvlAvg = Float.NaN; private var phraseT = 0f; private var gapBlocks = 0
    private var crackLeft = 0; private var crackSt = 0f; private var crack = 0f; private val crackA = 1f - exp(-1f / (0.006f * sr))
    private var rnd = 0x2545F4914F6CDD1DL
    private fun rand(): Float { rnd = rnd xor (rnd shl 13); rnd = rnd xor (rnd ushr 7); rnd = rnd xor (rnd shl 17); return ((rnd ushr 40).toInt() / 8388608f) - 1f }

    /** Per-sample pitch ratio for the shifter, given the base ratio from the pitch slider */
    fun ratio(base: Float): Float {
        if (!movesPitch) { lastRatio = base; return base }
        intOff += (intTarget - intOff) * intA
        tuneOff += (tuneTarget - tuneOff) * tuneA
        shakeOff += (shakeTarget - shakeOff) * shakeA
        var st = intOff + tuneOff + shakeOff
        val depth = p[F.P_VIB_DEPTH]
        if (depth > 0f) { vibPh += vibStep; if (vibPh > 2 * PI) vibPh -= 2 * PI; st += depth * sin(vibPh).toFloat() }
        val ja = p[F.P_JITTER]
        if (ja > 0f) {
            if (--jitCnt <= 0) { jitCnt = jitPeriod; jitTarget = rand() * 0.5f * ja }
            jit += (jitTarget - jit) * jitA; st += jit
        }
        if (crackLeft > 0 || crack > 0.01f) { crack += ((if (crackLeft > 0) crackSt else 0f) - crack) * crackA; if (crackLeft > 0) crackLeft--; st += crack }
        lastRatio = base * 2f.pow(st / 12f)
        return lastRatio
    }

    // ------------------------------------------------------------------ post-shift processing

    private class Bq {
        var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun clear() { z1 = 0f; z2 = 0f }
    }
    private fun norm(q: Bq, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        q.b0 = (b0 / a0).toFloat(); q.b1 = (b1 / a0).toFloat(); q.b2 = (b2 / a0).toFloat(); q.a1 = (a1 / a0).toFloat(); q.a2 = (a2 / a0).toFloat()
    }
    private fun w(f: Float) = 2 * PI * f.coerceIn(10f, sr * 0.45f) / sr
    private fun setHp(q: Bq, f: Float, Q: Double = 0.707) { val w = w(f); val c = cos(w); val a = sin(w) / (2 * Q); norm(q, (1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun setLp(q: Bq, f: Float, Q: Double = 0.707) { val w = w(f); val c = cos(w); val a = sin(w) / (2 * Q); norm(q, (1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun setBp(q: Bq, f: Float, Q: Double) { val w = w(f); val c = cos(w); val a = sin(w) / (2 * Q); norm(q, a, 0.0, -a, 1 + a, -2 * c, 1 - a) }
    private fun setPeak(q: Bq, f: Float, db: Float, Q: Double) { val A = 10.0.pow(db / 40.0); val w = w(f); val a = sin(w) / (2 * Q); val c = cos(w)
        norm(q, 1 + a * A, -2 * c, 1 - a * A, 1 + a / A, -2 * c, 1 - a / A) }
    private fun setShelf(q: Bq, f: Float, db: Float, high: Boolean) {
        val A = 10.0.pow(db / 40.0); val w = w(f); val c = cos(w); val s = sin(w); val sa = 2 * sqrt(A) * (s / 2 * sqrt(2.0))
        if (!high) norm(q, A * ((A + 1) - (A - 1) * c + sa), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - sa),
            (A + 1) + (A - 1) * c + sa, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - sa)
        else norm(q, A * ((A + 1) + (A - 1) * c + sa), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - sa),
            (A + 1) - (A - 1) * c + sa, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - sa)
    }

    private val brBp = Bq(); private val exHp = Bq(); private val tiltLo = Bq(); private val tiltHi = Bq()
    private val nasal = Bq(); private val ring = Bq(); private val sibHp = Bq(); private val hc1 = Bq(); private val hc2 = Bq()
    private var envF = 0f; private val envAtk = 1f - exp(-1f / (0.002f * sr)); private val envRel = 1f - exp(-1f / (0.015f * sr))
    private var raspM = 0f; private var raspT = 0f; private var raspCnt = 0; private var raspPeriod = 1; private var raspA = 0f
    private var fryPh = 0.0; private var tremPh = 0.0; private var tremStep = 0.0; private var rmPh = 0.0; private var rmStep = 0.0
    private var sibEnv = 0f; private var fullEnv = 0f
    private var eqOn = false; private var hcOn = false; private var dynOn = false
    private var dynFast = 0f; private var dynSlow = 0f; private var dynG = 1f
    private val fastA = 1f - exp(-1f / (0.02f * sr)); private val slowA = 1f - exp(-1f / (1.5f * sr)); private val gA = 1f - exp(-1f / (0.01f * sr))

    private fun apply(given: FloatArray) {
        raw = given
        val n = randomized(given)
        p = n
        shapeDirty = true
        grainMs = n[F.P_GRAIN].toInt()
        val mask = n[F.P_EMO_MASK]
        vocFollow = n[F.P_VOCODER] > 0f && n[F.P_VOC_NOTE] < 36f
        trackOn = abs(n[F.P_INTONATION] - 1f) > 0.005f || n[F.P_FRY] > 0f || n[F.P_INFLECT] != 0f || n[F.P_EMPHASIS] > 0f || n[F.P_CRACK] > 0f ||
            n[F.P_F0_MAP] > 0f || n[F.P_TUNE] > 0f || mask > 0f || vocFollow
        movesPitch = n[F.P_VIB_DEPTH] > 0f || n[F.P_JITTER] > 0f || n[F.P_EXPR_PITCH] != 0f ||
            abs(n[F.P_INTONATION] - 1f) > 0.005f || n[F.P_INFLECT] != 0f || n[F.P_EMPHASIS] > 0f || n[F.P_CRACK] > 0f ||
            n[F.P_F0_MAP] > 0f || rndSt != 0f || n[F.P_TUNE] > 0f || mask > 0f || n[F.P_BEND_PITCH] != 0f
        if (n[F.P_TUNE] <= 0f) { tuneTarget = 0f; tuneNote = Float.NaN }
        tuneA = if (n[F.P_TUNE_SPEED] < 0.5f) 1f else 1f - exp(-1f / (n[F.P_TUNE_SPEED] / 1000f * sr))
        harm.set(n[F.P_HARMONY], n[F.P_HARM_V1], n[F.P_HARM_V2], n[F.P_HARM_V3])
        voc.set(n[F.P_VOCODER], FxSpec.CHORDS[n[F.P_VOC_CHORD].toInt().coerceIn(0, FxSpec.CHORDS.lastIndex)])
        if (!vocFollow) vocRoot = 440f * 2f.pow((n[F.P_VOC_NOTE] - 69f) / 12f)
        dynK = n[F.P_DYN_EXPR] * (1f - 0.6f * mask)
        if (trackOn) trk.setRange(n[F.P_TRK_MIN], n[F.P_TRK_MAX])
        intA = 1f - exp(-1f / (n[F.P_INTON_SPEED] / 1000f * sr))
        vibStep = 2 * PI * n[F.P_VIB_RATE] / sr
        jitPeriod = (sr / n[F.P_JIT_RATE]).toInt().coerceAtLeast(1); jitA = 1f - exp(-2f * PI.toFloat() * n[F.P_JIT_RATE] / sr)
        raspPeriod = (sr / n[F.P_RASP_HZ]).toInt().coerceAtLeast(1); raspA = 1f - exp(-2f * PI.toFloat() * n[F.P_RASP_HZ] / sr)
        tremStep = 2 * PI * n[F.P_TREM_RATE] / sr
        rmStep = 2 * PI * n[F.P_RINGMOD_HZ] / sr
        setBp(brBp, n[F.P_BREATH_HZ], 0.6)
        setHp(exHp, n[F.P_HARM_HZ])
        val tilt = n[F.P_TILT]; setShelf(tiltLo, n[F.P_TILT_HZ], -6f * tilt, false); setShelf(tiltHi, n[F.P_TILT_HZ], 6f * tilt, true)
        val ns = n[F.P_NASAL]
        if (ns >= 0f) setPeak(nasal, n[F.P_NASAL_HZ], 10f * ns, 3.0) else setPeak(nasal, n[F.P_NASAL_HZ] * 1.3f, 10f * ns, 0.8)
        setPeak(ring, n[F.P_RING_HZ], 9f * n[F.P_RING], 1.4)
        setHp(sibHp, n[F.P_SIB_HZ])
        hcOn = n[F.P_HICUT] < 19900f
        if (hcOn) { setLp(hc1, n[F.P_HICUT], 0.5412); setLp(hc2, n[F.P_HICUT], 1.3066) }
        eqOn = tilt != 0f || ns != 0f || n[F.P_RING] != 0f || n[F.P_SIBILANCE] != 0f
        dynOn = abs(dynK - 1f) > 0.005f
        postOn = dynOn || n[F.P_BREATH] > 0f || n[F.P_RASP] > 0f || n[F.P_FRY] > 0f || n[F.P_TREMOLO] > 0f || n[F.P_HARMONICS] > 0f ||
            eqOn || n[F.P_RINGMOD] > 0f || hcOn || mask > 0f || n[F.P_ROGER] > 0f
        if (n[F.P_ROGER] <= 0f) rogPos = -1
    }

    private fun log2(v: Float) = (kotlin.math.ln(v.toDouble()) / kotlin.math.ln(2.0)).toFloat()

    /** Nearest MIDI note of the chosen key and scale */
    private fun nearestNote(m: Float): Float {
        val key = p[F.P_TUNE_KEY].toInt().coerceIn(0, 11)
        val scale = FxSpec.SCALES[p[F.P_TUNE_SCALE].toInt().coerceIn(0, FxSpec.SCALES.lastIndex)]
        var best = m.roundToInt().toFloat(); var d = Float.MAX_VALUE
        for (c in m.toInt() - 3..m.toInt() + 4) if (Math.floorMod(c - key, 12) in scale && abs(c - m) < d) { d = abs(c - m); best = c.toFloat() }
        return best
    }

    /** Emotion masking, vocal effort: measure this block's brightness (energy above / below ~1 kHz) and counter its deviation from the ~5 s average */
    private fun effortLevel(x: FloatArray, n: Int) {
        var lo = 1e-9; var hi = 1e-9
        for (i in 0 until n) { emoLp += (x[i] - emoLp) * EMO_LP_A; lo += emoLp * emoLp; val h = x[i] - emoLp; hi += h * h }
        if (lo + hi < n * 1e-6) return   // silence: keep the current correction
        val t = (10 * kotlin.math.log10(hi / lo)).toFloat()
        tiltAvg = if (tiltAvg.isNaN()) t else tiltAvg + (t - tiltAvg) * 0.002f
        val db = (-p[F.P_EMO_MASK] * (t - tiltAvg)).coerceIn(-6f, 6f)
        setShelf(emoLo, 1000f, -db, false); setShelf(emoHi, 1000f, db, true)
    }

    /** In place, after the pitch shifter */
    fun process(x: FloatArray, n: Int) {
        fenv.process(x, 0, n)
        harm.process(x, n)
        voc.process(x, n, vocRoot)
        if (!postOn) return
        val mask = p[F.P_EMO_MASK]; val roger = p[F.P_ROGER]
        if (mask > 0f) effortLevel(x, n)
        val breath = p[F.P_BREATH]; val rasp = p[F.P_RASP]; val fry = p[F.P_FRY]; val trem = p[F.P_TREMOLO]
        val harm = p[F.P_HARMONICS]; val sib = p[F.P_SIBILANCE]; val rm = p[F.P_RINGMOD]
        val fryStep = if (fry > 0f && trk.voiced) PI * trk.f0 * lastRatio / sr else 0.0   // f0/2 of the output voice
        for (i in 0 until n) {
            var s = x[i]
            val a = abs(s); envF += (a - envF) * (if (a > envF) envAtk else envRel)
            if (dynOn) {
                // loudness expressiveness: scale each moment's level relative to the ~1.5 s average ((fast/slow)^(k−1))
                dynFast += (a - dynFast) * fastA; dynSlow += (a - dynSlow) * slowA
                val tg = if (dynSlow > 1e-4f) ((dynFast + 1e-5f) / dynSlow).pow(dynK - 1f).coerceIn(0.25f, 4f) else 1f
                dynG += (tg - dynG) * gA; s *= dynG
            }
            if (breath > 0f) s += brBp.run(rand()) * envF * breath * 3f
            if (rasp > 0f) {
                if (--raspCnt <= 0) { raspCnt = raspPeriod; raspT = rand() }
                raspM += (raspT - raspM) * raspA
                s *= 1f - rasp * 0.7f * (0.5f + 0.5f * raspM)
            }
            if (fryStep > 0.0) { fryPh += fryStep; if (fryPh > 2 * PI) fryPh -= 2 * PI; s *= 1f - fry * 0.8f * (0.5f + 0.5f * cos(fryPh).toFloat()) }
            if (trem > 0f) { tremPh += tremStep; if (tremPh > 2 * PI) tremPh -= 2 * PI; s *= 1f - trem * 0.7f * (0.5f + 0.5f * sin(tremPh).toFloat()) }
            if (harm > 0f) s += tanh(exHp.run(s) * (1f + 9f * harm)) * harm * 0.4f
            if (eqOn) {
                if (p[F.P_TILT] != 0f) s = tiltHi.run(tiltLo.run(s))
                if (p[F.P_NASAL] != 0f) s = nasal.run(s)
                if (p[F.P_RING] != 0f) s = ring.run(s)
                if (sib != 0f) {
                    val b = sibHp.run(s); val ab = abs(b); val af = abs(s)
                    sibEnv += (ab - sibEnv) * (if (ab > sibEnv) envAtk else envRel)
                    fullEnv += (af - fullEnv) * (if (af > fullEnv) envAtk else envRel)
                    // sibilant-dominant moments: high band carries most of the level
                    val k = ((sibEnv / (fullEnv + 1e-6f) - 0.3f) / 0.4f).coerceIn(0f, 1f)
                    s += b * k * (if (sib < 0f) sib * 0.9f else sib * 1.5f)
                }
            }
            if (mask > 0f) s = emoHi.run(emoLo.run(s))
            if (rm > 0f) { rmPh += rmStep; if (rmPh > 2 * PI) rmPh -= 2 * PI; s *= (1f - rm) + rm * sin(rmPh).toFloat() }
            if (hcOn) s = hc2.run(hc1.run(s))
            if (roger > 0f) s += rogerSample(roger)
            x[i] = if (s.isNaN()) 0f else s
        }
    }

    /**
     * Walkie-talkie beep: after ≥ 0.4 s of speech followed by 0.5 s of quiet (end of a message, not a pause between words),
     * 60 ms at 1.2 kHz, 60 ms at 1.6 kHz, then a 60 ms fading noise burst (the squelch tail). Uses the output envelope [envF].
     */
    private fun rogerSample(level: Float): Float {
        if (rogPos >= 0) {
            val t = rogPos++; val len = sr * 6 / 100
            if (rogPos >= len * 3) { rogPos = -1; rogSpeak = 0; rogQuiet = 0 }
            val a = level * 0.25f
            return when {
                t < len -> a * sin(2 * PI * 1200 * t / sr).toFloat()
                t < 2 * len -> a * sin(2 * PI * 1600 * t / sr).toFloat()
                else -> a * 0.6f * rand() * (1f - (t - 2 * len).toFloat() / len)
            }
        }
        if (envF > ROGER_TH) { rogSpeak++; rogQuiet = 0 } else rogQuiet++
        if (rogQuiet >= sr / 2) { if (rogSpeak >= sr * 4 / 10) rogPos = 0 else rogSpeak = 0 }   // short bursts (a cough) are not a message
        return 0f
    }

    private companion object {
        /** Voice slots: target pitch Hz, McAdams, formant st; spread over low/high pitch and dark/bright resonance */
        val SLOTS = listOf(Triple(100f, 1.32f, -3f), Triple(125f, 1.2f, -2f), Triple(160f, 1.12f, -1f), Triple(195f, 0.82f, 2f), Triple(240f, 0.68f, 4f))
        const val ROGER_TH = 0.015f
        /** ~1 kHz one-pole split for the effort measurement at 48 kHz */
        const val EMO_LP_A = 0.12f
    }

    init { draw(seed); apply(raw) }
}
