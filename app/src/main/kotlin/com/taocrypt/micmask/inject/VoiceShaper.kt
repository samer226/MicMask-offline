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
 * Irreversible mode (P_IRREV): secret per-phrase offsets from a SecureRandom stream, the fine structure above ~1.5 kHz
 * replaced by envelope-shaped noise, the long-term spectrum swapped for a generic one and the formant detail blurred (formant
 * engine), pitch wobble removed: knowing the settings is not enough to undo them.
 * Vocal features, part three: natural vibrato (only on held sounds, after a delay, wandering rate and depth), falsetto (pitch jump with the
 * resonances left where they were, darker and breathier), how sounds start and end ([edge], on the output) and vowel / consonant lengths
 * (the pause-shuffle delay line, [lengthen]); each vowel's F1 / F2 run in the formant engine.
 * [set] may be called from any thread (applied at the next [begin]); everything else on the audio thread.
 */
private fun secureSeed(): Long = java.security.SecureRandom().nextLong()

class VoiceShaper(private val sr: Int = 48000, seed: Long = secureSeed()) {
    private class Pending(val p: FloatArray, val own: Long?)
    @Volatile private var pending: Pending? = null
    /** Settings as given (before the per-session randomisation) */
    private var raw = FxSpec.neutral()
    private var p = raw
    /** [own] = a contact's secret seed: what is random per session comes out the same every time; null = drawn anew */
    fun set(params: FloatArray, own: Long? = null) { pending = Pending(FxSpec.sanitize(params), own) }

    // Random voice per session: fixed draws in −1..1, scaled by P_RANDOM whenever settings change; new draws on reset
    private var own: Long? = null
    private var rv = draws(seed)
    private var rndSt = 0f
    private fun randomized(n: FloatArray): FloatArray = personal(n, rv).let { (q, st) -> rndSt = st; q }

    // Irreversible: every phrase (voice after ≥ 250 ms of pause) draws new secret offsets of the formants, McAdams and pitch
    // from a SecureRandom stream that is never stored or logged, so no single inverse transform fits a recording.
    private var sec = secureSeed()
    private fun secRand(): Float { sec = sec xor (sec shl 13); sec = sec xor (sec ushr 7); sec = sec xor (sec shl 17); return ((sec ushr 40).toInt() / 8388608f) - 1f }
    /** formant, F1, F2, F3 offsets (st), McAdams offset */
    private val phraseFmt = FloatArray(5); private var phraseSt = 0f; private var phraseTgt = 0f
    private fun phraseNew() { if (gapBlocks > 25 && p[F.P_IRREV] > 0f) redraw(p[F.P_IRREV]) }
    private fun redraw(a: Float) {
        phraseFmt[0] = secRand() * 4f * a; phraseFmt[1] = secRand() * 2.5f * a; phraseFmt[2] = secRand() * 2.5f * a
        phraseFmt[3] = secRand() * 2.5f * a; phraseFmt[4] = secRand() * 0.2f * a
        // with pitch habits on, the target moves (the mapping then hides the real level); otherwise the pitch itself
        if (p[F.P_F0_MAP] > 0f) { phraseTgt = secRand() * 3f * a; phraseSt = 0f } else { phraseSt = secRand() * 2.5f * a; phraseTgt = 0f }
        shapeDirty = true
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
    val latencyMs: Float get() = (if (fenv.active) fenv.latencyMs else 0f) + shufD * 1000f / sr

    /** Where the current settings put an average voice's F1–F4, Hz: OutFilter looks for them there */
    var formantHz = FormantEnvShifter.DEF_HZ; private set

    /** The tracker's pitch in semitones, NaN = no voice, for what the formant engine needs it for; [rebuild] = the sound is made anew (P_REBUILD, P_CORDS_STD) */
    private var srcSt = Float.NaN; private var needsF0 = false; private var rebuild = false; private var shapeSib = 0f
    private var semis = 0f
    private var shapeDirty = true; private var shapeSemis = Float.NaN; private var shapeMap = 0f
    private var trackOn = false; private var postOn = false

    // Music effects and emotion masking
    private val harm = Harmonizer(sr); private val voc = Vocoder(sr)
    private var tuneNote = Float.NaN; private var tuneTarget = 0f; private var tuneOff = 0f; private var tuneA = 1f
    private var shakeSm = Float.NaN; private var shakeTarget = 0f; private var shakeOff = 0f; private var shakeStep = 0f; private var shakeLeft = 0
    private var vocFollow = false; private var vocRoot = 0f
    private var dynK = 1f
    private var emoLp = 0f; private var tiltAvg = Float.NaN; private var tiltSm = Float.NaN; private var emoDbTgt = 0f; private var emoDb = 0f
    private val emoLo = Bq(); private val emoHi = Bq()
    private val hum = HumNotch(sr); private var humOn = false
    // Microphone colouring: five random peaks (200 Hz–6 kHz, ±5 dB × amount) from SecureRandom, new each session, never stored:
    // your phone's and microphone's own frequency response (which links recordings to one device) gets buried under it. A contact's own seed: always the same
    private val micEq = Array(5) { Bq() }; private var micOn = false; private var micAmt = 0f
    private fun drawMic(a: Float) {
        val g = own?.let { java.util.Random(it) } ?: java.security.SecureRandom()
        for (q in micEq) { setPeak(q, 200f * 30f.pow(g.nextFloat()), (g.nextFloat() * 2f - 1f) * 5f * a, 0.7 + 1.3 * g.nextDouble()); q.clear() }
        micAmt = a
    }
    // Breath & mouth-noise gate: after 120 ms without voice, anything more than 18 dB under your speaking level (breaths, smacks,
    // sighs) is turned down by up to 20 dB × amount; voice opens it again within 5 ms
    private var spkLvl = Float.NaN; private var unvoiced = 0; private var gateTgt = 1f; private var gateG = 1f
    private val gateAtk = 1f - exp(-1f / (0.03f * sr)); private val gateRel = 1f - exp(-1f / (0.005f * sr))
    // Pause shuffle: the whole output runs through a delay line whose length changes only while you are silent, toward a new secret
    // target (0–250 ms) at every pause, so each pause gets longer or shorter unpredictably and your rhythm stops matching. Speech
    // itself is never touched: the change starts 150 ms into a pause and stops the moment you speak (the delayed output is then
    // still in the pause). Changes at half speed, so the room tone in the pause is stretched or squeezed, nothing is cut.
    private val shufBuf = FloatArray(16384); private var shufW = 0; private var shufD = 0f; private var shufTgt = 0f
    private var shufOn = false; private var shufQuiet = 0; private var shufArmed = true; private var shufMove = false
    private var shufMax = 0.25f * sr
    // Sound timing: in speech the delay also jumps. Every 40–80 ms one stretch of 2.5–15 ms (a whole number of pitch periods where
    // there is a pitch) is played twice or left out, toward a secret delay redrawn every 1–3 jumps: each sound gets a little longer
    // or shorter, the pitch stays. Alone it adds 0–100 ms × amount (pauses change within the same limit).
    private var timing = 0f; private var spTgt = 0f; private var spHold = 0; private var spWait = 0
    private var spD = 0f; private var spLeft = 0; private var spR = 0f; private val spXf = sr / 200; private val spCmp = sr / 125
    // Neutral melody: a secret generic contour (slow fall over a phrase, accents of 0.5–3 st every 250–600 ms) replaces the speaker's
    private var melA = 0f; private var melB = 0f; private var melT = 0f; private var melLen = 0.2f; private var melHigh = false
    private fun melody(dt: Float): Float {
        melT += dt
        if (melT >= melLen) {
            melT = 0f; melA = melB; melHigh = !melHigh; melLen = 0.2125f + 0.0875f * secRand()
            melB = if (melHigh) 1.75f + 1.25f * secRand() else -1f + 0.5f * secRand()
        }
        return 1.5f - 1.2f * minOf(phraseT, 2.5f) - 0.4f + melA + (melB - melA) * (0.5f - 0.5f * cos(PI * melT / melLen).toFloat())
    }
    // Vocal cords: eight all-pass filters change the phase (the shape of each glottal pulse) and not the sound colour; new secret
    // ones are drawn only in pauses, so a change is never heard
    private val cords = Array(8) { Bq() }; private var cordsOn = false
    private fun drawCords() {
        for ((i, q) in cords.withIndex()) {
            val w = w(120f * 2f.pow((i + 0.5f + 0.5f * secRand()) * 0.65f)); val c = cos(w); val a = sin(w) / (2.0 + secRand())
            norm(q, 1 - a, -2 * c, 1 + a, 1 + a, -2 * c, 1 - a)
        }
    }
    // Artificial silence: the gate closes completely between words, over one constant soft noise (about −60 dBFS)
    private var toneOn = false; private var toneLp = 0f; private val toneRnd = kotlin.random.Random(secureSeed())
    // "um" / "uh": voice that starts after ≥ 150 ms without any and then stays at one pitch, level and brightness for 180 ms.
    // Muted until it gets louder, brighter or jumps in pitch (a word) or ends; the closing "m" is darker and stays muted.
    private var umCut = false; private var umN = 0; private var umOn = false; private var umSt = 0f; private var umDb = 0f; private var umHi = 0f; private var umLp = 0f
    private fun hesitation(mic: FloatArray, n: Int, voiced: Boolean, gap: Int, st: Float, db: Float) {
        var lo = 1e-9; var hi = 1e-9
        for (i in 0 until n) { umLp += (mic[i] - umLp) * EMO_LP_A; lo += umLp * umLp; val h = mic[i] - umLp; hi += h * h }
        val b = (10 * kotlin.math.log10(hi / lo)).toFloat()
        if (!voiced || st.isNaN()) { if (unvoiced > 2) { umN = 0; umOn = false }; return }
        if (gap >= 15) { umN = 1; umOn = false } else if (umN > 0) umN++
        if (umN == 0) return
        if (umN <= 6) { umSt = st; umDb = db; umHi = b; return }   // the attack
        val dSt = abs(st - umSt); val dDb = db - umDb; val dHi = b - umHi
        if (if (umOn) dSt > 2f || dDb > 5f || dHi > 6f else dSt > 0.8f || abs(dDb) > 3f || abs(dHi) > 3f) { umN = 0; umOn = false; return }
        umSt += (st - umSt) * 0.1f; umDb += (db - umDb) * 0.1f; umHi += (b - umHi) * 0.1f
        if (umN >= 24) umOn = true
    }
    private var rogSpeak = 0; private var rogQuiet = 0; private var rogPos = -1
    // Natural vibrato: how long the current voiced sound has lasted, the envelope the vibrato fades in with, and slowly wandering rate and depth
    private var noteT = 0f; private var noteGap = 0; private var vibEnv = 0f; private var vibEnvTgt = 1f; private val vibEnvA = 1f - exp(-1f / (0.03f * sr))
    private var vibRm = 1f; private var vibRmTgt = 1f; private var vibDm = 1f; private var vibDmTgt = 1f; private var vibWander = 0
    // Falsetto: pitch jump in semitones (0 = off)
    private var falSt = 0f
    // Starts and ends of sounds, on the output: envelope, speaking level, this sound's peak, samples since it started, brightness (energy
    // under / over ~1 kHz), the standard's cut, the end-of-sound weight and the creak's irregular pulses
    private var edOn = false; private var eEnv = 0f; private var eLvl = 0f; private var ePeak = 0f; private var eQuiet = 0; private var eT = Int.MAX_VALUE
    private var eLp = 0f; private var eLo = 0f; private var eHi = 0f; private var eCut = false; private var eG = 1f; private var eTail = 0f; private var eNz = 0f
    private var crPh = 0f; private var crStep = 0f
    private val eAtk = 1f - exp(-1f / (0.001f * sr)); private val eRel = 1f - exp(-1f / (0.02f * sr)); private val eLvlA = 1f - exp(-1f / (2f * sr))
    private val ePkA = 1f - exp(-1f / (0.3f * sr)); private val eBrA = 1f - exp(-1f / (0.01f * sr))
    private val eDown = 1f - exp(-1f / (0.008f * sr)); private val eUp = 1f - exp(-1f / (0.004f * sr))
    // Sound lengths: each block of the output is marked quiet (0), vowel (1) or consonant (2) in [clsBuf], beside the delay line; where the
    // read point is, the length setting of that kind of sound runs up a debt in samples, which jumps of the delay ([jump]) pay off
    private var lenV = 1f; private var lenC = 1f; private var lenOn = false; private var lenDebt = 0f; private var lenWait = 0; private var lenLvl = Float.NaN
    private val clsBuf = ByteArray(16384); private var blkCls: Byte = 0

    fun reset(seed: Long = own ?: secureSeed()) {
        rv = draws(seed); sec = secureSeed(); fenv.seed(secureSeed()); phraseFmt.fill(0f); phraseSt = 0f; phraseTgt = 0f; micAmt = 0f; apply(raw)
        spkLvl = Float.NaN; unvoiced = 0; gateTgt = 1f; gateG = 1f
        shufBuf.fill(0f); shufW = 0; shufD = 0f; shufTgt = 0f; shufQuiet = 0; shufArmed = true; shufMove = false
        spTgt = 0f; spHold = 0; spWait = 0; spLeft = 0; melA = 0f; melB = 0f; melT = 0f; umN = 0; umOn = false
        if (cordsOn) drawCords(); for (q in cords) q.clear()
        hab.reset(); mapOff = 0f; stHist.fill(Float.NaN); stClean = Float.NaN
        harm.reset(); voc.reset()
        tuneNote = Float.NaN; tuneTarget = 0f; tuneOff = 0f; shakeSm = Float.NaN; shakeTarget = 0f; shakeOff = 0f; shakeStep = 0f; shakeLeft = 0
        emoLp = 0f; tiltAvg = Float.NaN; tiltSm = Float.NaN; emoDbTgt = 0f; emoDb = 0f; setShelf(emoLo, 1000f, 0f, false); setShelf(emoHi, 1000f, 0f, true)
        emoLo.clear(); emoHi.clear(); rogSpeak = 0; rogQuiet = 0; rogPos = -1
        fenv.reset(); trk.reset()
        intOff = 0f; intTarget = 0f; centre.reset(); vibPh = 0.0; jit = 0f; jitTarget = 0f; jitCnt = 0
        envF = 0f; raspM = 0f; raspT = 0f; raspCnt = 0; fryPh = 0.0; tremPh = 0.0; rmPh = 0.0
        sibEnv = 0f; fullEnv = 0f; lvlAvg = Float.NaN; phraseT = 0f; gapBlocks = 0; crackLeft = 0; crack = 0f
        dynFast = 0f; dynSlow = 0f; dynG = 1f
        noteT = 0f; noteGap = 0; vibEnv = 0f; vibRm = 1f; vibRmTgt = 1f; vibDm = 1f; vibDmTgt = 1f; vibWander = 0
        eEnv = 0f; eLvl = 0f; ePeak = 0f; eQuiet = 0; eT = Int.MAX_VALUE; eLp = 0f; eLo = 0f; eHi = 0f; eCut = false; eG = 1f; eTail = 0f; eNz = 0f; crPh = 0f
        lenDebt = 0f; lenWait = 0; lenLvl = Float.NaN; clsBuf.fill(0); blkCls = 0
        for (b in listOf(brBp, exHp, tiltLo, tiltHi, nasal, ring, sibHp, hc1, hc2)) b.clear()
    }

    // ------------------------------------------------------------------ block start

    /**
     * The tracker's pitch in semitones, cleaned for use as a control signal: median of the last 3 estimates (drops single
     * octave errors) then a light smoothing. Raw block-to-block estimation noise fed into the pitch shifter is heard as buzz /
     * static (measured on LibriSpeech: 24 cents RMS above 20 Hz with emotion masking before this).
     */
    private val stHist = FloatArray(3) { Float.NaN }; private var stClean = Float.NaN
    private fun cleanSemis(voiced: Boolean): Float {
        stHist[2] = stHist[1]; stHist[1] = stHist[0]; stHist[0] = if (voiced) trk.semis(trk.f0) else Float.NaN
        if (!voiced) { if (stHist[1].isNaN()) stClean = Float.NaN; return stClean }
        val a = stHist[0]; val b = stHist[1]; val c = stHist[2]
        val med = if (b.isNaN() || c.isNaN()) a else maxOf(minOf(a, b), minOf(maxOf(a, b), c))
        stClean = if (stClean.isNaN()) med else stClean + (med - stClean) * 0.5f
        return stClean
    }

    /** Call once per block with the dry mic signal and the current base pitch shift in semitones */
    fun begin(mic: FloatArray, n: Int, semitones: Float) {
        pending?.let { pending = null; if (it.own != own) { own = it.own; rv = draws(it.own ?: secureSeed()); micAmt = 0f }; apply(it.p) }
        // mains hum out before anything else: the pitch shifter would move it where the output notches can't find it
        if (humOn) hum.process(mic, n)
        semis = semitones
        if (trackOn) trk.push(mic, 0, n)
        val voiced = trackOn && trk.voiced   // not tracking: the tracker's last estimate is stale
        val stC = if (trackOn) cleanSemis(voiced) else Float.NaN
        // control pitch: the raw estimate, except where it jumps > 2 st off the cleaned one (an octave error). The cleaned one
        // itself lags too much to flatten or rescale fast movements; the paths below smooth on their own.
        val stNow = if (!voiced) Float.NaN else trk.semis(trk.f0).let { if (abs(it - stC) > 2f) stC else it }
        srcSt = stNow
        if (voiced) phraseNew()
        if (p[F.P_BREATH_GATE] > 0f || toneOn || umCut || cordsOn || shufOn || timing > 0f || lenOn || shufD > 0f) {   // shuffle switched off: keep watching until the delay has drained
            var e = 0.0; for (i in 0 until n) e += mic[i] * mic[i]
            val db = (10 * kotlin.math.log10(e / n + 1e-12)).toFloat()
            val gap = unvoiced
            if (voiced) { unvoiced = 0; spkLvl = if (spkLvl.isNaN()) db else spkLvl + (db - spkLvl) * 0.01f } else unvoiced++
            val quiet = !voiced && !spkLvl.isNaN() && db < spkLvl - 15f
            gateTgt = if (quiet && unvoiced >= 12 && db < spkLvl - 18f) { if (toneOn) 0f else 10f.pow(-p[F.P_BREATH_GATE]) } else 1f
            if (umCut) { hesitation(mic, n, voiced, gap, stC, db); if (umOn) gateTgt = 0f }
            if (quiet) shufQuiet++ else { shufQuiet = 0; shufArmed = true }
            // a new pause (150 ms of quiet after speech): a new secret length; off = drain back to no delay in the next pauses
            if (shufQuiet == 15 && shufArmed) {
                // lengths alone: a pause gives back what longer sounds took, or stores up what shorter ones will skip
                shufTgt = if (shufOn || timing > 0f) (secRand() + 1f) * 0.5f * shufMax
                    else if (lenOn && minOf(lenV, lenC) < 1f) (if (maxOf(lenV, lenC) > 1f) 0.5f else 0.8f) * shufMax else 0f
                shufArmed = false
                if (cordsOn) drawCords()
            }
            shufMove = shufQuiet >= 15
        }
        var target = p[F.P_EXPR_PITCH] + p[F.P_BEND_PITCH] + phraseSt + falSt
        if (p[F.P_VIB_DEPTH] > 0f) vibrato(voiced, n)
        // intonation: deviation from a running centre, scaled by (k − 1); decays to 0 when unvoiced. Emotion masking flattens it too.
        val mask = p[F.P_EMO_MASK]; val pro = p[F.P_PROSODY]
        // pitch compression and neutral melody both flatten; only the second one puts another melody in its place
        val flat = 1f - (1f - pro) * (1f - p[F.P_PITCH_COMP])
        val k = p[F.P_INTONATION] * (1f - 0.75f * mask) * (1f - flat)
        if (abs(k - 1f) > 0.005f && voiced) {
            val st = stNow
            // the centre is a running median of the cleaned pitch (a mean was dragged by the tracker's octave errors, which
            // with a wide range pulled the whole voice down by up to 3 st on LibriSpeech)
            centre.learn(stC)
            // flattened, with pitch habits: around the average those use, so the two cancel exactly
            val mid = if (flat > 0f && p[F.P_F0_MAP] > 0f && !hab.median.isNaN()) hab.median else centre.median
            target += ((k - 1f) * (st - mid)).coerceIn(-12f, 12f)
        }
        // emotion masking (and irreversible mode: the wobble is personal too), shaky voice: cancel the wobble around a ~120 ms
        // smoothed contour. Deviations under 0.06 st are the tracker's own noise, over 4 st octave errors or jumps (the contour
        // catches up instead): neither is "shake".
        // Raw estimate here (the cleaned one lags too much to cancel a 6 Hz wobble); the 4 st gate drops its octave errors.
        val shake = maxOf(mask, p[F.P_IRREV]) * (1f - flat)   // what is flattened above has no wobble left to cancel
        if (shake > 0f && voiced) {
            val st = trk.semis(trk.f0)
            if (shakeSm.isNaN()) shakeSm = st
            val dev = st - shakeSm
            if (abs(dev) > 4f) { shakeSm += dev * 0.5f; shakeTarget = 0f }
            else {
                shakeSm += dev * 0.08f
                val d = if (abs(dev) < 0.06f) 0f else dev - 0.06f * kotlin.math.sign(dev)
                shakeTarget = (-shake * d).coerceIn(-1.5f, 1.5f)
            }
        } else { shakeTarget = 0f; if (!voiced) shakeSm = Float.NaN }
        // ramp linearly to the new value over this block: no 10 ms steps (heard as a 100 Hz buzz), no extra lag
        shakeStep = (shakeTarget - shakeOff) / n; shakeLeft = n
        // inflection: pitch glides up (questioning / uptalk) or down (declarative / tired) over each phrase;
        // a phrase restarts after 250 ms without voice, so the end of a phrase carries the most glide
        if (voiced) { phraseT += n.toFloat() / sr; gapBlocks = 0 } else if (++gapBlocks > 25) phraseT = 0f
        if (pro > 0f) target += pro * melody(n.toFloat() / sr)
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
            val st = stNow
            hab.learn(stC)   // the cleaned pitch: single octave errors never reach the average
            mapOff = hab.mean(map, trk.semis(p[F.P_F0_TGT] * 2f.pow(phraseTgt / 12f)), semis)
            // the contour is already flattened: rescale only what is left of it, or the two add up and turn it upside down
            target += hab.spread(st, map, p[F.P_F0_SPREAD]) * (if (flat > 0f) k else 1f)
        }
        if (map > 0f) target += mapOff
        target += rndSt
        intTarget = target
        // pitch correction: snap the expected output note to the chosen key/scale; the correction is held through unvoiced gaps
        // (the robot: always the same note); the harmony voices follow the note in the key
        if ((p[F.P_TUNE] > 0f || robot > 0 || harmType > 0) && voiced) {
            val out = 69f + 12f * log2(trk.f0 / 440f) + semis + target + shakeTarget
            val near = if (robot > 0) robotNote else nearestNote(out)
            if (near != tuneNote && (robot > 0 || tuneNote.isNaN() || abs(out - near) + 0.3f < abs(out - tuneNote))) { tuneNote = near; chord() }
            tuneTarget = (tuneNote - out) * (if (robot > 0) 1f else p[F.P_TUNE])
        }
        if (vocFollow) vocRoot = if (!voiced) 0f else if (robot > 0) hz(robotNote) else trk.f0 * lastRatio
        // voice cracks: brief random upward breaks while voiced
        val ck = p[F.P_CRACK]
        if (ck > 0f && voiced && crackLeft <= 0 && (rand() + 1f) * 0.5f < ck * 0.025f) {
            crackLeft = (sr * (0.06f + 0.09f * (rand() + 1f) * 0.5f)).toInt(); crackSt = 5f + 5f * (rand() + 1f) * 0.5f
        }
        // formants: overall + per-formant, minus the natural-timbre share of the pitch shift (slider + emotion pitch + the
        // pitch-habit offset, in 0.25 st steps; at keep = 0 an emotion costs no formant stage, so no extra latency), plus this
        // phrase's secret offsets. Only rebuilt on change.
        val keepMap = if ((p[F.P_FMT_KEEP] > 0f || rebuild) && map > 0f) (mapOff * 4f).roundToInt() / 4f else 0f
        // the pitch shifter has moved the hiss of an "s" as well, so the line between "s" and "sh" moves along, and with it all other places the engine listens at
        val sibMap = if (map > 0f && !rebuild) mapOff.roundToInt().toFloat() else 0f
        if (!shapeDirty && semitones == shapeSemis && keepMap == shapeMap && sibMap == shapeSib) return
        shapeDirty = false; shapeSemis = semitones; shapeMap = keepMap; shapeSib = sibMap
        val moved = semis + p[F.P_EXPR_PITCH] + keepMap
        // the pitch shifter has already moved the formants along; a rebuilt voice doesn't go through it, so here they are moved as far
        // falsetto changes the vocal cords, not the throat: what the shifter moved for it is moved back in full
        val fal = if (rebuild) 0f else falSt
        val shifted = if (rebuild) 1f else 2f.pow((moved + fal) / 12f)
        val base = p[F.P_FORMANT] + p[F.P_BEND_FMT] + (if (rebuild) moved else 0f) - p[F.P_FMT_KEEP] * moved - fal + phraseFmt[0]
        val st = floatArrayOf(base + p[F.P_F1] + phraseFmt[1], base + p[F.P_F2] + phraseFmt[2], base + p[F.P_F3] + phraseFmt[3], base + p[F.P_F4])
        val hz = floatArrayOf(p[F.P_F1_HZ] * shifted, p[F.P_F2_HZ] * shifted, p[F.P_F3_HZ] * shifted, p[F.P_F4_HZ] * shifted)
        // moved by the shift, then by the McAdams warp (below 8 kHz); kept apart like the formant engine does
        formantHz = FloatArray(4) { i -> (hz[i] * 2f.pow(st[i].coerceIn(-12f, 12f) / 12f)).let { if (it < 8000f) 8000f * (it / 8000f).pow(p[F.P_MCADAMS] + phraseFmt[4]) else it }.coerceIn(100f, sr * 0.3f) }
            .also { for (i in 1..3) it[i] = maxOf(it[i], it[i - 1] * 1.1f) }
        fenv.setShape(st,
            floatArrayOf(p[F.P_F1_DB], p[F.P_F2_DB], p[F.P_F3_DB], p[F.P_F4_DB]),
            hz,
            // irreversible also swaps your long-term spectrum for a generic one and blurs the formant detail: neither can be
            // run backwards (measured: undo attack 23–31 % → 19 % at Medium, ~20 % → 8 % at Strong)
            (p[F.P_FMT_SHARP] - 0.4f * p[F.P_IRREV]).coerceAtLeast(0f), p[F.P_WHISPER], p[F.P_MCADAMS] + phraseFmt[4],
            maxOf(p[F.P_MORPH], p[F.P_IRREV]), p[F.P_IRREV], p[F.P_DENOISE], p[F.P_VNORM],
            p[F.P_SIB_STD], FormantEnvShifter.SIB_HZ * (if (rebuild) 1f else 2f.pow((semis + p[F.P_EXPR_PITCH] + sibMap + fal) / 12f)), p[F.P_REBUILD] >= 0.5f, p[F.P_STOP_STD],
            FloatArray(10) { p[F.P_VOWEL + it] }, p[F.P_DEREVERB], p[F.P_CORDS_STD] >= 0.5f, p[F.P_NASAL_STD], p[F.P_SOFT_STD], p[F.P_LISP], p[F.P_SLUSH])
    }

    // ------------------------------------------------------------------ pitch modulation

    /**
     * Natural vibrato, once per block: a singer's vibrato starts only on a held note, some time after it began, fades in, and its speed and
     * depth wander a little. [P_VIB_NAT] = how much of that: at 0 the wave runs all the time at a fixed speed, as before.
     */
    private fun vibrato(voiced: Boolean, n: Int) {
        val nat = p[F.P_VIB_NAT]
        if (nat <= 0f) { vibEnvTgt = 1f; vibEnv = 1f; vibRm = 1f; vibDm = 1f; return }
        // a single unvoiced block inside a vowel (a tracker dropout) doesn't end the note
        if (voiced) { noteT += n.toFloat() / sr; noteGap = 0 } else if (++noteGap > 1) noteT = 0f
        val t = ((noteT - p[F.P_VIB_DELAY] / 1000f) / 0.2f).coerceIn(0f, 1f)
        vibEnvTgt = 1f - nat + nat * (if (noteT > 0f) t * t * (3f - 2f * t) else 0f)
        if (--vibWander <= 0) {   // a new direction every 0.2–0.4 s
            vibWander = ((0.3f + 0.1f * rand()) * sr / n).toInt()
            vibRmTgt = 1f + 0.15f * nat * rand(); vibDmTgt = 1f + 0.3f * nat * rand()
        }
        vibRm += (vibRmTgt - vibRm) * 0.05f; vibDm += (vibDmTgt - vibDm) * 0.05f
    }

    private var intOff = 0f; private var intTarget = 0f
    // slow: the centre must not follow the melody it scales. 3 s of voice to start with: with 0.15 s, a high first syllable or an octave
    // error stuck, and flattening the melody moved 26 LibriSpeech voices 1.9 st off their own pitch on average, one by an octave (now 0.2 st)
    private val centre = micmask.core.F0Habits(0.005f, step = 0.01f, seeds = 300)
    private var intA = 0f
    private var vibPh = 0.0; private var vibStep = 0.0
    private var jit = 0f; private var jitTarget = 0f; private var jitCnt = 0; private var jitPeriod = 1; private var jitA = 0f
    private var lastRatio = 1f
    private var lvlAvg = Float.NaN; private var phraseT = 0f; private var gapBlocks = 0
    private var crackLeft = 0; private var crackSt = 0f; private var crack = 0f; private val crackA = 1f - exp(-1f / (0.006f * sr))
    private var rnd = 0x2545F4914F6CDD1DL
    private fun rand(): Float { rnd = rnd xor (rnd shl 13); rnd = rnd xor (rnd ushr 7); rnd = rnd xor (rnd shl 17); return ((rnd ushr 40).toInt() / 8388608f) - 1f }

    /** Whether this block goes through the pitch shifter. A rebuilt voice doesn't: its tone is made at the new pitch, and the shifter would only blur the words */
    fun shifts(base: Float) = !rebuild && (base != 1f || movesPitch)

    /** Per-sample pitch ratio for the shifter, given the base ratio from the pitch slider */
    fun ratio(base: Float): Float {
        if (!movesPitch) { lastRatio = base; return base }
        intOff += (intTarget - intOff) * intA
        tuneOff += (tuneTarget - tuneOff) * tuneA
        if (shakeLeft > 0) { shakeOff += shakeStep; shakeLeft-- }
        var st = intOff + tuneOff + shakeOff
        val depth = p[F.P_VIB_DEPTH]
        if (depth > 0f) {
            vibEnv += (vibEnvTgt - vibEnv) * vibEnvA
            vibPh += vibStep * vibRm; if (vibPh > 2 * PI) vibPh -= 2 * PI; st += depth * vibDm * vibEnv * sin(vibPh).toFloat()
        }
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
        val n = falsetto(randomized(given))
        p = n
        shapeDirty = true
        grainMs = n[F.P_GRAIN].toInt()
        val mask = n[F.P_EMO_MASK]; val irrev = n[F.P_IRREV]
        (n[F.P_HUM] >= 0.5f).let { if (it && !humOn) hum.reset(); humOn = it }
        rebuild = n[F.P_REBUILD] >= 0.5f || n[F.P_CORDS_STD] >= 0.5f
        needsF0 = rebuild || n[F.P_STOP_STD] > 0f || n[F.P_SOFT_STD] > 0f || n[F.P_NASAL_STD] > 0f
        micOn = n[F.P_MICFP] > 0f; if (micOn && n[F.P_MICFP] != micAmt) drawMic(n[F.P_MICFP])
        shufOn = n[F.P_PAUSE_SHUF] >= 0.5f; timing = n[F.P_TIMING]
        lenV = n[F.P_VOWEL_LEN]; lenC = n[F.P_CONS_LEN]; lenOn = abs(lenV - 1f) > 0.01f || abs(lenC - 1f) > 0.01f
        if (!lenOn) lenDebt = 0f
        // lengths: up to 0.3 s that a phrase can grow before a pause gives it back (the delay line holds 0.34 s)
        shufMax = maxOf(if (shufOn) 0.25f * sr else 0.1f * sr * timing, if (lenOn) 0.3f * sr else 0f)
        edOn = n[F.P_EDGE_STD] > 0f || n[F.P_ONSET] != 0f || n[F.P_OFFSET] != 0f
        (n[F.P_PHASE] >= 0.5f).let { if (it && !cordsOn) { drawCords(); for (q in cords) q.clear() }; cordsOn = it }
        toneOn = n[F.P_ROOM_TONE] >= 0.5f; umCut = n[F.P_NO_UM] >= 0.5f; if (!umCut) { umN = 0; umOn = false }
        if (n[F.P_BREATH_GATE] <= 0f && !toneOn && !umCut) { gateTgt = 1f; gateG = 1f }
        val pro = n[F.P_PROSODY]; val flatten = pro > 0f || n[F.P_PITCH_COMP] > 0f
        robot = n[F.P_ROBOT].toInt(); harmType = if (n[F.P_HARMONY] > 0f) n[F.P_HARM_TYPE].toInt() else 0
        vocFollow = n[F.P_VOCODER] > 0f && n[F.P_VOC_NOTE] < 36f
        trackOn = abs(n[F.P_INTONATION] - 1f) > 0.005f || n[F.P_FRY] > 0f || n[F.P_INFLECT] != 0f || n[F.P_EMPHASIS] > 0f || n[F.P_CRACK] > 0f ||
            n[F.P_F0_MAP] > 0f || n[F.P_TUNE] > 0f || mask > 0f || vocFollow || irrev > 0f || n[F.P_BREATH_GATE] > 0f ||
            shufOn || timing > 0f || flatten || cordsOn || toneOn || umCut || robot > 0 || harmType > 0 || needsF0 ||
            lenOn || n[F.P_VIB_DEPTH] > 0f && n[F.P_VIB_NAT] > 0f
        movesPitch = n[F.P_VIB_DEPTH] > 0f || n[F.P_JITTER] > 0f || n[F.P_EXPR_PITCH] != 0f ||
            abs(n[F.P_INTONATION] - 1f) > 0.005f || n[F.P_INFLECT] != 0f || n[F.P_EMPHASIS] > 0f || n[F.P_CRACK] > 0f ||
            n[F.P_F0_MAP] > 0f || rndSt != 0f || n[F.P_TUNE] > 0f || mask > 0f || n[F.P_BEND_PITCH] != 0f || irrev > 0f || flatten || robot > 0 || falSt != 0f
        if (irrev <= 0f) { phraseFmt.fill(0f); phraseSt = 0f; phraseTgt = 0f }
        else if (phraseFmt.all { it == 0f }) redraw(irrev)   // just switched on: the first phrase needs its secret too
        if (n[F.P_TUNE] <= 0f && robot == 0) tuneTarget = 0f
        if (n[F.P_TUNE] <= 0f && robot == 0 && harmType == 0) tuneNote = Float.NaN
        tuneA = if (n[F.P_TUNE_SPEED] < 0.5f || robot > 0) 1f else 1f - exp(-1f / (n[F.P_TUNE_SPEED] / 1000f * sr))
        if (harmType == 0) harm.set(n[F.P_HARMONY], n[F.P_HARM_V1], n[F.P_HARM_V2], n[F.P_HARM_V3]) else harm.set(0f, 0f, 0f, 0f)
        voc.set(n[F.P_VOCODER], FxSpec.CHORDS[n[F.P_VOC_CHORD].toInt().coerceIn(0, FxSpec.CHORDS.lastIndex)], n[F.P_VOC_WAVE])
        if (!tuneNote.isNaN()) chord()   // a harmony type: its voices depend on the note, none before the first one
        if (!vocFollow) vocRoot = hz(n[F.P_VOC_NOTE])
        dynK = n[F.P_DYN_EXPR] * (1f - 0.6f * mask) * (1f - 0.8f * pro)
        if (trackOn) trk.setRange(n[F.P_TRK_MIN], n[F.P_TRK_MAX])
        // flattening: follow as fast as the 10 ms pitch estimates allow, what lags behind is the speaker's own melody
        intA = 1f - exp(-1f / ((if (flatten) 5f else n[F.P_INTON_SPEED]) / 1000f * sr))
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
            eqOn || n[F.P_RINGMOD] > 0f || hcOn || mask > 0f || n[F.P_ROGER] > 0f || micOn || n[F.P_BREATH_GATE] > 0f ||
            cordsOn || toneOn || umCut || edOn
        if (n[F.P_ROGER] <= 0f) rogPos = -1
    }

    private fun log2(v: Float) = (kotlin.math.ln(v.toDouble()) / kotlin.math.ln(2.0)).toFloat()

    /** Falsetto: the pitch jump (see [begin]), plus a thinner, darker and breathier sound, on top of the sliders */
    private fun falsetto(n: FloatArray): FloatArray {
        val a = n[F.P_FALSETTO]; falSt = a * n[F.P_FALS_ST]
        if (a <= 0f) return n
        val q = n.copyOf()
        q[F.P_TILT] -= 0.7f * a; q[F.P_BREATH] += 0.3f * a; q[F.P_HARMONICS] *= 1f - a
        return FxSpec.sanitize(q)
    }

    /** Fixed pitch (P_ROBOT: off, −2, −1, ±0, +1 octaves): the key's note in the octave from C3 */
    private var robot = 0; private val robotNote get() = 48f + 12 * (robot - 3) + p[F.P_TUNE_KEY].toInt()
    private var harmType = 0
    private fun hz(note: Float) = 440f * 2f.pow((note - 69f) / 12f)
    /** The harmony type's voices for the note being sung: for the vocoder they are part of its chord, as on the E-4 */
    private fun chord() {
        if (harmType == 0) return
        val iv = FxSpec.harmony(harmType, tuneNote.toInt(), p[F.P_TUNE_KEY].toInt(), p[F.P_TUNE_SCALE].toInt())
        if (voc.active) voc.set(p[F.P_VOCODER], intArrayOf(0) + iv, p[F.P_VOC_WAVE])
        else harm.set(p[F.P_HARMONY], iv[0].toFloat(), iv.getOrElse(1) { 0 }.toFloat(), iv.getOrElse(2) { 0 }.toFloat())
    }

    /** Nearest MIDI note of the chosen key and scale */
    private fun nearestNote(m: Float): Float {
        val key = p[F.P_TUNE_KEY].toInt().coerceIn(0, 11)
        val scale = FxSpec.SCALES[p[F.P_TUNE_SCALE].toInt().coerceIn(0, FxSpec.SCALES.lastIndex)]
        var best = m.roundToInt().toFloat(); var d = Float.MAX_VALUE
        for (c in m.toInt() - 3..m.toInt() + 4) if (Math.floorMod(c - key, 12) in scale && abs(c - m) < d) { d = abs(c - m); best = c.toFloat() }
        return best
    }

    /**
     * Emotion masking, vocal effort: measure the brightness (energy above / below ~1 kHz) of voiced blocks, smoothed over
     * ~150 ms, and counter its deviation from the ~5 s average. Only voiced blocks: consonants and the noise between words
     * are not vocal effort, and following them pumped the shelf every 10 ms. The shelf glides ≤ 0.25 dB per block, so its
     * coefficients never jump (a jump in a running biquad clicks: the "static" this replaced).
     */
    private fun effortLevel(x: FloatArray, n: Int) {
        var lo = 1e-9; var hi = 1e-9
        for (i in 0 until n) { emoLp += (x[i] - emoLp) * EMO_LP_A; lo += emoLp * emoLp; val h = x[i] - emoLp; hi += h * h }
        if (trk.voiced && lo + hi > n * 1e-6) {
            val t = (10 * kotlin.math.log10(hi / lo)).toFloat()
            tiltSm = if (tiltSm.isNaN()) t else tiltSm + (t - tiltSm) * 0.07f
            tiltAvg = if (tiltAvg.isNaN()) tiltSm else tiltAvg + (tiltSm - tiltAvg) * 0.002f
            emoDbTgt = (-p[F.P_EMO_MASK] * (tiltSm - tiltAvg)).coerceIn(-6f, 6f)
        }
        val step = (emoDbTgt - emoDb).coerceIn(-0.25f, 0.25f)
        if (abs(step) > 0.01f) { emoDb += step; setShelf(emoLo, 1000f, -emoDb, false); setShelf(emoHi, 1000f, emoDb, true) }
    }

    /** In place, after the pitch shifter */
    fun process(x: FloatArray, n: Int) {
        if (rebuild) { val base = 2f.pow(semis / 12f); repeat(n) { ratio(base) } }
        if (needsF0) (if (srcSt.isNaN()) 0f else 100f * 2f.pow(srcSt / 12f)).let { fenv.source(it * lastRatio, if (rebuild) it else it * lastRatio) }
        fenv.process(x, 0, n)
        harm.process(x, n)
        voc.process(x, n, vocRoot)
        if (harm.active || voc.active) for (i in 0 until n) x[i] = softSum(x[i])   // loud syllables reached 4× full scale and clipped
        if (postOn) post(x, n)
        if (lenOn) blkCls = classify(x, n)
        if (shufOn || timing > 0f || lenOn || shufD > 0f || shufTgt > 0f) shuffle(x, n)
    }

    /** The delay line [d] samples back */
    private fun tap(d: Float): Float {
        val mask = shufBuf.size - 1
        val pos = shufW - d; val i0 = kotlin.math.floor(pos).toInt(); val fr = pos - i0
        val a = shufBuf[i0 and mask]; val b = shufBuf[(i0 + 1) and mask]
        return a + (b - a) * fr
    }

    /** Pause shuffle and sound timing: write the block into the delay line, read it [shufD] samples back; [shufD] glides (half speed)
     *  only in pauses and jumps ([splice], 5 ms crossfade) only in speech */
    private fun shuffle(x: FloatArray, n: Int) {
        for (i in 0 until n) {
            shufBuf[shufW] = x[i]; clsBuf[shufW] = blkCls
            if (spLeft == 0) {
                // with lengths on, the delay can be longer than the 150 ms after which a pause counts: wait until what is read out is quiet too,
                // or the end of the last sound would be stretched or squeezed (without lengths every mark is 0)
                if (shufMove && clsBuf[(shufW - shufD.toInt()) and (clsBuf.size - 1)].toInt() == 0) { if (shufD != shufTgt) shufD += (shufTgt - shufD).coerceIn(-0.5f, 0.5f) }
                else {
                    if (timing > 0f && --spWait <= 0) splice()
                    if (lenOn && spLeft == 0) lengthen()
                }
            }
            var y = tap(shufD)
            if (spLeft > 0) {
                val u = spLeft.toFloat() / spXf; val t = 1f - u
                y = (y * u + tap(spD) * t) / sqrt(u * u + t * t + 2f * spR * u * t)   // constant power whatever the two have in common
                if (--spLeft == 0) shufD = spD
            }
            x[i] = y
            shufW = (shufW + 1) and (shufBuf.size - 1)
        }
    }

    /** Starts one jump of the delay toward [spTgt], by the distance at which the last 8 ms fit best (like TimeStretch) */
    private fun splice() {
        spWait = (sr * (0.06f + 0.02f * secRand())).toInt()
        if (--spHold <= 0) {
            spHold = 2 + (secRand() * 1.5f).roundToInt()
            val lo = maxOf(0f, shufD - 0.1f * sr * timing); val hi = minOf(shufMax, shufD + 0.1f * sr * timing)
            spTgt = lo + (hi - lo) * 0.5f * (secRand() + 1f)
        }
        if (abs(spTgt - shufD) < sr / 400) return
        // a burst or an onset on one side only: never play it twice or swallow it, try again in 10 ms
        if (jump(spTgt > shufD, sr * 3 / 200) < 0) { spWait = sr / 100; spHold++ }
    }

    /**
     * Sound lengths, once per sample in speech: the kind of sound at the read point runs up the debt by (its length setting − 1), and a debt
     * of at least 7.5 ms (so that the jump can be a whole vibration of the voice) is paid by one [jump] (at most one every 10 ms). The debt is capped at ±30 ms: once the delay has no room left, a
     * sound simply keeps its length until a pause.
     */
    private fun lengthen() {
        val r = when (clsBuf[(shufW - shufD.toInt()) and (clsBuf.size - 1)].toInt()) { 1 -> lenV; 2 -> lenC; else -> 1f }
        lenDebt = (lenDebt + r - 1f).coerceIn(-0.03f * sr, 0.03f * sr)
        if (lenWait > 0) { lenWait--; return }
        if (abs(lenDebt) < sr * 3 / 400) return
        val lag = jump(lenDebt > 0f, minOf(abs(lenDebt).toInt(), sr * 3 / 200))
        lenWait = sr / 100
        if (lag > 0) lenDebt -= kotlin.math.sign(lenDebt) * lag
    }

    /**
     * One jump of the delay, longer (play a stretch again) or shorter (leave one out), by the lag of 2.5 ms..[most] samples at which the last
     * 8 ms fit best (like TimeStretch). Returns the lag, 0 = no room for it, −1 = refused (a burst or an onset on one side only).
     */
    private fun jump(longer: Boolean, most: Int): Int {
        val room = (if (longer) shufMax - shufD else shufD).toInt()
        val top = minOf(most, room)
        if (top < sr / 400) return 0
        val mask = shufBuf.size - 1; val at = shufW - shufD.toInt()
        var e0 = 1e-9f; for (k in 0 until spCmp) { val a = shufBuf[(at - k) and mask]; e0 += a * a }
        var best = 0; var bestR = -1f; var bestE = 0f
        for (lag in sr / 400..top) {
            val o = if (longer) at - lag else at + lag
            var c = 0f; var e = 1e-9f
            for (k in 0 until spCmp) { val b = shufBuf[(o - k) and mask]; c += shufBuf[(at - k) and mask] * b; e += b * b }
            val r = c / sqrt(e * e0); if (r > bestR) { bestR = r; best = lag; bestE = e }
        }
        if (bestE > 4f * e0 || bestE < e0 / 4f) return -1
        spD = if (longer) shufD + best else shufD - best; spR = bestR.coerceIn(0f, 1f); spLeft = spXf
        return best
    }

    /** Sound lengths: what this output block is. Vowels are loud and dark (few zero crossings), quiet is 30 dB under the speaking level */
    private fun classify(x: FloatArray, n: Int): Byte {
        var e = 0.0; var z = 0
        for (i in 0 until n) { e += x[i] * x[i]; if (i > 0 && (x[i] >= 0f) != (x[i - 1] >= 0f)) z++ }
        val db = (10 * kotlin.math.log10(e / n + 1e-12)).toFloat(); val zcr = z.toFloat() / n
        if (lenLvl.isNaN()) { if (db > -50f) lenLvl = db } else if (db > lenLvl - 10f && zcr < 0.12f) lenLvl += (db - lenLvl) * 0.02f
        return when { lenLvl.isNaN() || db < lenLvl - 30f -> 0; zcr < 0.12f && db > lenLvl - 18f -> 1; else -> 2 }
    }

    private fun post(x: FloatArray, n: Int) {
        val mask = p[F.P_EMO_MASK]; val roger = p[F.P_ROGER]
        if (mask > 0f) effortLevel(x, n)
        val breath = p[F.P_BREATH]; val rasp = p[F.P_RASP]; val fry = p[F.P_FRY]; val trem = p[F.P_TREMOLO]
        val harm = p[F.P_HARMONICS]; val sib = p[F.P_SIBILANCE]; val rm = p[F.P_RINGMOD]
        val fryStep = if (fry > 0f && trk.voiced) PI * trk.f0 * lastRatio / sr else 0.0   // f0/2 of the output voice
        for (i in 0 until n) {
            var s = x[i]
            if (edOn) s = edge(s)
            val a = abs(s); envF += (a - envF) * (if (a > envF) envAtk else envRel)
            if (dynOn) {
                // loudness expressiveness: scale each moment's level relative to the ~1.5 s average ((fast/slow)^(k−1))
                dynFast += (a - dynFast) * fastA; dynSlow += (a - dynSlow) * slowA
                var tg = if (dynSlow > 1e-4f) ((dynFast + 1e-5f) / dynSlow).pow(dynK - 1f).coerceIn(0.25f, 4f) else 1f
                // flattening lifts quiet moments, but not the pauses: the room noise between words (more than ~20 dB under the
                // running level, or under about −54 dBFS) is left alone instead of being pumped up by up to 12 dB
                if (tg > 1f) tg = 1f + (tg - 1f) * minOf(((dynFast / (dynSlow + 1e-9f) - 0.06f) / 0.14f).coerceIn(0f, 1f),
                    ((dynFast - 0.001f) / 0.002f).coerceIn(0f, 1f))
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
            if (cordsOn) for (q in cords) s = q.run(s)
            if (micOn) for (q in micEq) s = q.run(s)
            if (gateTgt < 1f || gateG < 0.999f) { gateG += (gateTgt - gateG) * (if (gateTgt < gateG) gateAtk else gateRel); s *= gateG }
            if (toneOn) { toneLp += (toneRnd.nextFloat() * 2f - 1f - toneLp) * EMO_LP_A; s += toneLp * TONE }
            if (rm > 0f) { rmPh += rmStep; if (rmPh > 2 * PI) rmPh -= 2 * PI; s *= (1f - rm) + rm * sin(rmPh).toFloat() }
            if (hcOn) s = hc2.run(hc1.run(s))
            if (roger > 0f) s += rogerSample(roger)
            x[i] = if (s.isNaN()) 0f else s
        }
    }

    /**
     * How sounds start and end, per output sample. A sound starts when the level rises above −30 dB (re the speaking level) after ≥ 60 ms
     * under it; it is ending when it has fallen more than 6 dB under its own peak after 0.1 s. Standard (P_EDGE_STD): every sound fades in
     * over the same 20 ms, so a hard or soft start no longer shows, and what trails more than 15 dB under the peak (creak, breath, a sigh) is
     * faded out over 8 ms, unless it is bright (an "s" or "f" at the end of a word) or the voice comes back. P_ONSET: hard = the first 15 ms
     * up to 6 dB louder; breathy = slower start with breath noise. P_OFFSET: creaky = irregular 35–70 Hz pulses; breathy = breath noise.
     */
    private fun edge(x: Float): Float {
        val a = abs(x)
        eEnv += (a - eEnv) * (if (a > eEnv) eAtk else eRel)
        eLp += (x - eLp) * EMO_LP_A; val h = x - eLp
        eLo += (eLp * eLp - eLo) * eBrA; eHi += (h * h - eHi) * eBrA
        if (eLvl == 0f) { if (eEnv > 0.003f) eLvl = eEnv } else if (eEnv > eLvl * 0.25f) eLvl += (eEnv - eLvl) * eLvlA
        val quiet = eLvl == 0f || eEnv < eLvl * 0.03f
        if (quiet) eQuiet++ else { if (eQuiet >= sr * 6 / 100) { eT = 0; ePeak = eEnv; eCut = false }; eQuiet = 0 }
        if (eT < Int.MAX_VALUE) eT++
        // the peak follows the syllables, not the trailing part of a sound
        if (eEnv > ePeak) ePeak = eEnv else if (eEnv > ePeak * 0.5f) ePeak += (eEnv - ePeak) * ePkA
        val t = eT.toFloat() / sr
        val ending = !quiet && t > 0.1f && eEnv < ePeak * 0.5f
        eTail += ((if (ending) 1f else 0f) - eTail) * eBrA
        var s = x; var g = 1f
        val std = p[F.P_EDGE_STD]
        if (std > 0f) {
            if (!quiet && t > 0.06f && eEnv < ePeak * 0.18f && eHi < 2f * eLo) eCut = true
            if (eEnv > ePeak * 0.35f) eCut = false
            eG += ((if (eCut) 0f else 1f) - eG) * (if (eCut) eDown else eUp)
            val on = if (t < 0.02f) 0.5f - 0.5f * cos(PI.toFloat() * t / 0.02f) else 1f
            g *= 1f - std * (1f - on * eG)
        }
        val ons = p[F.P_ONSET]; val off = p[F.P_OFFSET]
        if (ons > 0f && t < 0.015f) g *= 1f + ons * (1f - t / 0.015f)
        var noise = 0f
        if (ons < 0f) {
            val len = 0.02f - 0.06f * ons
            if (t < len) g *= 0.5f - 0.5f * cos(PI.toFloat() * t / len)
            if (t < 0.15f) noise -= ons * 0.8f * (1f - t / 0.15f)
        }
        if (off > 0f && eTail > 0.01f) {
            crPh += crStep
            if (crPh >= 1f || crStep == 0f) { crPh = 0f; crStep = (52.5f + 17.5f * rand()) / sr }
            g *= 1f - off * 0.85f * eTail * (1f - exp(-8f * crPh))
        }
        if (off < 0f) noise -= off * eTail
        s *= g
        if (noise > 0f) { val r = rand(); eNz += (r - eNz) * 0.3f; s += (r - eNz) * eEnv * noise }
        return s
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

    companion object {
        /** Ten numbers in −1..1 from a seed: what makes a session's (or a contact's) voice different from the others */
        fun draws(seed: Long): FloatArray {
            var r = seed xor 0x5DEECE66DL; if (r == 0L) r = 1L
            return FloatArray(10) { r = r xor (r shl 13); r = r xor (r ushr 7); r = r xor (r shl 17); ((r ushr 40).toInt() / 8388608f) - 1f }
        }
        /** The settings [n] as the voice the draws [rv] make of them, and the pitch offset in semitones that belongs to it */
        fun personal(n: FloatArray, rv: FloatArray): Pair<FloatArray, Float> {
            val slots = n[F.P_VOICE_SLOTS] >= 0.5f
            val a = if (slots) maxOf(n[F.P_RANDOM], 0.5f) else n[F.P_RANDOM]
            if (a <= 0f) return n to 0f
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
            return FxSpec.sanitize(q) to rv[7] * 2f * a
        }
        /** Voice slots: target pitch Hz, McAdams, formant st; spread over low/high pitch and dark/bright resonance */
        val SLOTS = listOf(Triple(100f, 1.32f, -3f), Triple(125f, 1.2f, -2f), Triple(160f, 1.12f, -1f), Triple(195f, 0.82f, 2f), Triple(240f, 0.68f, 4f))
        const val ROGER_TH = 0.015f
        /** ~1 kHz one-pole split for the effort measurement at 48 kHz */
        const val EMO_LP_A = 0.12f
        /** Artificial silence: level of the low-passed noise → about −60 dBFS RMS */
        const val TONE = 0.0068f
    }

    init { fenv.seed(secureSeed()); apply(raw) }
}
