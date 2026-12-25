package com.taocrypt.micmask.inject

import kotlin.math.*

/** Compressor, [amount] 0..1: threshold −6 → −30 dB, ratio 1 → 8, make-up gain up to 2.5× */
class Compressor(private val sr: Int) {
    var amount = 0f
    private var env = 0f; private var atk = 0f; private var rel = 0f
    fun times(atkMs: Float, relMs: Float) { atk = exp(-1f / (atkMs / 1000f * sr)); rel = exp(-1f / (relMs / 1000f * sr)) }
    init { times(3f, 120f) }
    fun reset() { env = 0f }
    fun run(x: Float): Float {
        val a = abs(x); env = if (a > env) atk * env + (1 - atk) * a else rel * env + (1 - rel) * a
        val th = 10f.pow((-6f - 24f * amount) / 20f); var s = x
        if (env > th) s *= (th * (env / th).pow(1f / (1f + 7f * amount))) / env
        return s * (1f + amount * 1.5f)
    }
}

/**
 * Lightweight effect chain (48k mono, per sample; about 0.1 ms per 10 ms block on a phone).
 * Order: noise gate → low cut → 3-band EQ → exciter/distortion → compressor/limiter → chorus/stack → echo → reverb → output gain/limiter.
 * Parameters are passed as one FloatArray (simple for Binder), see P_* for indices. All values are "UI values", converted here.
 */
class FxChain(private val sr: Int = 48000) {
    companion object {
        const val P_GATE = 0      // noise gate threshold dB, -80 (off)..-30
        const val P_LOWCUT = 1    // low cut Hz, 20 (off)..400
        const val P_LOW = 2       // low dB ±12 (120 Hz shelf)
        const val P_MID = 3       // mid dB ±12 (1.5 kHz peak)
        const val P_HIGH = 4      // high dB ±12 (6 kHz shelf)
        const val P_DRIVE = 5     // exciter/distortion 0..1
        const val P_COMP = 6      // compression 0..1
        const val P_CHORUS = 7    // chorus/stack 0..1
        const val P_ECHO = 8      // echo mix 0..1
        const val P_ECHO_MS = 9   // echo time 60..600 ms
        const val P_ECHO_FB = 10  // echo feedback 0..0.85
        const val P_REVERB = 11   // reverb mix 0..1
        const val P_ROOM = 12     // room size 0..1
        const val P_OUT = 13      // output gain dB -24..+24 (preset + user gain)
        const val P_DUCK = 14     // subwoofer/bass boost 0..1 (club)
        const val P_CRUSH = 15    // lo-fi: downsampling + bit-depth reduction 0..1
        const val P_PREAMP = 16   // blown-out: preamp gain dB 0..36, then hard clipping
        // ---- Voice characteristics (basic mode only, processed by VoiceShaper; ranges/defaults in FxSpec) ----
        const val P_INTONATION = 17; const val P_VIB_DEPTH = 18; const val P_VIB_RATE = 19; const val P_JITTER = 20
        const val P_BREATH = 21; const val P_WHISPER = 22; const val P_RASP = 23; const val P_FRY = 24
        const val P_TILT = 25; const val P_HARMONICS = 26
        const val P_FORMANT = 27; const val P_FMT_KEEP = 28
        const val P_F1 = 29; const val P_F2 = 30; const val P_F3 = 31; const val P_F4 = 32
        const val P_F1_DB = 33; const val P_F2_DB = 34; const val P_F3_DB = 35; const val P_F4_DB = 36
        const val P_FMT_SHARP = 37; const val P_NASAL = 38; const val P_RING = 39
        const val P_TREMOLO = 40; const val P_SIBILANCE = 41
        const val P_RATE = 42; const val P_PAUSE = 43          // record-then-play only
        const val P_RINGMOD = 44; const val P_RINGMOD_HZ = 45; const val P_HICUT = 46
        // ---- Granular controls of the effects above (processed here, so the sound card gets them too) ----
        const val P_LOW_HZ = 47; const val P_MID_HZ = 48; const val P_MID_Q = 49; const val P_HIGH_HZ = 50
        const val P_GATE_REL = 51; const val P_COMP_ATK = 52; const val P_COMP_REL = 53
        const val P_CHORUS_RATE = 54; const val P_CHORUS_DEPTH = 55; const val P_REV_PRE = 56; const val P_REV_TONE = 57
        const val P_SUB_HZ = 58
        // ---- Granular controls of the voice characteristics (VoiceShaper) ----
        const val P_TRK_MIN = 59; const val P_TRK_MAX = 60; const val P_INTON_SPEED = 61; const val P_JIT_RATE = 62
        const val P_GRAIN = 63; const val P_BREATH_HZ = 64; const val P_RASP_HZ = 65; const val P_TILT_HZ = 66
        const val P_HARM_HZ = 67; const val P_F1_HZ = 68; const val P_F2_HZ = 69; const val P_F3_HZ = 70; const val P_F4_HZ = 71
        const val P_NASAL_HZ = 72; const val P_RING_HZ = 73; const val P_TREM_RATE = 74; const val P_SIB_HZ = 75
        const val P_PAUSE_MIN = 76
        // ---- Prosody / expression (VoiceShaper) ----
        const val P_INFLECT = 77; const val P_EMPHASIS = 78; const val P_DYN_EXPR = 79; const val P_CRACK = 80
        /** Pitch offset set only by the emotion / style / condition layers (formants stay natural) */
        const val P_EXPR_PITCH = 81
        // ---- Voiceprint protection (VoiceShaper) ----
        const val P_MCADAMS = 82; const val P_MORPH = 83; const val P_F0_MAP = 84; const val P_F0_TGT = 85; const val P_F0_SPREAD = 86
        const val P_RANDOM = 87
        // ---- Music effects (VoiceShaper / Harmonizer / Vocoder) ----
        const val P_TUNE = 88; const val P_TUNE_KEY = 89; const val P_TUNE_SCALE = 90; const val P_TUNE_SPEED = 91
        const val P_HARMONY = 92; const val P_HARM_V1 = 93; const val P_HARM_V2 = 94; const val P_HARM_V3 = 95
        const val P_VOCODER = 96; const val P_VOC_NOTE = 97; const val P_VOC_CHORD = 98
        /** Walkie-talkie beep at the end of each message (VoiceShaper) */
        const val P_ROGER = 99
        /** Touch pad bends: not saved, set live by the pad (VoiceShaper) */
        const val P_BEND_PITCH = 100; const val P_BEND_FMT = 101
        const val P_EMO_MASK = 102
        /** Global output filter: the app writes it into every mode's array, the shell's OutFilter runs it last */
        const val P_OUT_HP = 103; const val P_OUT_LP = 104
        const val P_VOICE_SLOTS = 105
        /** Irreversible: secret per-phrase variation + replaced fine structure above ~3 kHz, so no inverse transform recovers the real voice */
        const val P_IRREV = 106
        /** Mains hum remover (HumNotch): set from Settings like the output filter, rides along in every mode */
        const val P_HUM = 107
        /** More voiceprint protection (VoiceShaper / formant engine): secret random microphone colouring per session, background-sound
         *  removal, breath & mouth-noise gate, articulation (vowel space) normalising */
        const val P_MICFP = 108; const val P_DENOISE = 109; const val P_BREATH_GATE = 110; const val P_VNORM = 111
        /** Pause shuffle (VoiceShaper, basic mode): a Settings switch the app writes into the basic mode's array */
        const val P_PAUSE_SHUF = 112
        /** Output filter: remove everything outside the band instead of attenuating it (BrickWall) */
        const val P_OUT_CUT = 113
        /** Microphone off: only phrases and sounds go out (InjectorService), never saved */
        const val P_MIC_OFF = 114
        /** What still gives a masked voice away (VoiceShaper): sound and pause lengths, melody and stress, glottal pulse shape */
        const val P_TIMING = 115; const val P_PROSODY = 116; const val P_PHASE = 117
        /** The same soft noise instead of your background, muted "um" / "uh" */
        const val P_ROOM_TONE = 118; const val P_NO_UM = 119
        /** Pitch compression (VoiceShaper): every pitch movement, sudden jumps too, shrinks toward the speaker's own average */
        const val P_PITCH_COMP = 120
        /** Output filter: up to [NOTCHES] holes the user sets, as pairs lowest, highest Hz (0 = unused, equal = one frequency), see OutFilter */
        const val P_NOTCH = 121; const val NOTCHES = 4
        /** After the Roland E-4: fixed pitch, harmony that follows the key, vocoder carrier, tempo and echo in time with it */
        const val P_ROBOT = P_NOTCH + 2 * NOTCHES; const val P_HARM_TYPE = P_ROBOT + 1; const val P_VOC_WAVE = P_ROBOT + 2
        const val P_BPM = P_ROBOT + 3; const val P_ECHO_SYNC = P_ROBOT + 4
        /** Loudness of everything that goes out (OutFilter): no sample above this many dB (0 = off), normalizer 0 off / 1 gentle / 2 strong, compressor 0..1 */
        const val P_OUT_MAX = P_ROBOT + 5; const val P_OUT_NORM = P_ROBOT + 6; const val P_OUT_COMP = P_ROBOT + 7
        /** Output filter: which formants go through and the user's own range for each, see OutFilter.Formants */
        const val P_FMT = P_ROBOT + 8
        /** The microphone itself, before the voice change ([MicIn]), and the microphone others seem to hear, after it ([MicSim]); set from Settings, in every mode */
        const val P_IN = P_FMT + 9; const val P_SIM = P_IN + MicIn.SIZE
        /** Rhythm, talk time and cover recordings ([FlowCfg]); set from Settings, in every mode */
        const val P_FLOW = P_SIM + MicSim.SIZE
        /** Bits of everything that goes out live: 16 or 8 (OutFilter) */
        const val P_OUT_BITS = P_FLOW + FlowCfg.SIZE
        /** Push to talk: 1 while the button is not held, the microphone is closed (MicStage); never saved */
        const val P_SHUT = P_OUT_BITS + 1
        /** What still gives a masked voice away, part two (formant engine): one "s" and "sh" and equally strong p, t, k for everybody; a new voice from pitch, loudness and shared sound shapes */
        const val P_SIB_STD = P_SHUT + 1; const val P_REBUILD = P_SHUT + 2; const val P_STOP_STD = P_SHUT + 3
        /** Vocal features, part three (VoiceShaper / formant engine): natural vibrato and when it starts, falsetto and its jump, how sounds start
         *  and end plus one standard start and end for everybody, vowel and consonant lengths, and F1 / F2 of each vowel in [VOWELS] */
        const val P_VIB_NAT = P_STOP_STD + 1; const val P_VIB_DELAY = P_VIB_NAT + 1; const val P_FALSETTO = P_VIB_NAT + 2; const val P_FALS_ST = P_VIB_NAT + 3
        const val P_ONSET = P_VIB_NAT + 4; const val P_OFFSET = P_VIB_NAT + 5; const val P_EDGE_STD = P_VIB_NAT + 6
        const val P_VOWEL_LEN = P_VIB_NAT + 7; const val P_CONS_LEN = P_VIB_NAT + 8
        /** F1 of vowel v at P_VOWEL + 2v, its F2 at P_VOWEL + 2v + 1 (semitones) */
        const val P_VOWEL = P_VIB_NAT + 9; const val VOWELS = "aeiou"
        /** What still gives a masked voice away, part three (formant engine): the room's echo; the same vocal cords (breath, creak), nasality and strength of m, n, l, r, v, z for everybody */
        const val P_DEREVERB = P_VOWEL + 2 * 5; const val P_CORDS_STD = P_DEREVERB + 1; const val P_NASAL_STD = P_DEREVERB + 2; const val P_SOFT_STD = P_DEREVERB + 3
        /** Speech impediments, set by the conditions and heard on AI voices too: how often the start of a word sticks ([Rhythm]), "s" as "th" and as a wet, sideways "s" (formant engine) */
        const val P_STUTTER = P_SOFT_STD + 1; const val P_LISP = P_STUTTER + 1; const val P_SLUSH = P_STUTTER + 2
        /** Speed of live speech, breaths before sentences (how often, how loud): the rest of [FlowCfg] */
        const val P_SPEED = P_STUTTER + 3; const val P_AIR = P_SPEED + 1; const val P_AIR_DB = P_SPEED + 2
        const val N = P_STUTTER + 6
        /** Indices this chain itself processes (the rest belong to VoiceShaper / recordings) */
        private val OWN = (0..16) + (P_LOW_HZ..P_SUB_HZ)
        /** Values that only shape an effect whose amount is 0 don't make the chain active */
        private val SHAPE_ONLY = setOf(P_ECHO_MS, P_ECHO_FB, P_ROOM, P_LOW_HZ, P_MID_HZ, P_MID_Q, P_HIGH_HZ, P_GATE_REL,
            P_COMP_ATK, P_COMP_REL, P_CHORUS_RATE, P_CHORUS_DEPTH, P_REV_PRE, P_REV_TONE, P_SUB_HZ)
        fun neutral() = FxSpec.neutral()
        /** Pad / trim / clamp any saved or received array to the current layout (see [FxSpec.sanitize]) */
        fun pad(p: FloatArray) = FxSpec.sanitize(p)
        fun pad(p: List<Float>) = FxSpec.sanitize(p)
        fun isNeutral(p: FloatArray): Boolean {
            val n = neutral()
            for (i in OWN) if (i < p.size && abs(p[i] - n[i]) > 1e-3f && i !in SHAPE_ONLY) return false
            return true
        }
    }

    @Volatile private var pending: FloatArray? = null
    private var p = neutral()
    fun set(params: FloatArray) { pending = FxSpec.sanitize(params) }

    // ---- biquad ----
    private class Bq { var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y } }
    private val hpf = Bq(); private val lo = Bq(); private val mid = Bq(); private val hi = Bq(); private val sub = Bq()

    private fun setHp(q: Bq, f: Float) { val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * 0.707)
        norm(q, (1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun setLp(q: Bq, f: Float) { val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * 0.707)
        norm(q, (1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun setPeak(q: Bq, f: Float, db: Float, Q: Double) { val A = 10.0.pow(db / 40.0); val w = 2 * PI * f / sr; val a = sin(w) / (2 * Q); val c = cos(w)
        norm(q, 1 + a * A, -2 * c, 1 - a * A, 1 + a / A, -2 * c, 1 - a / A) }
    private fun setShelf(q: Bq, f: Float, db: Float, high: Boolean) {
        val A = 10.0.pow(db / 40.0); val w = 2 * PI * f / sr; val c = cos(w); val s = sin(w); val al = s / 2 * sqrt(2.0); val sa = 2 * sqrt(A) * al
        if (!high) norm(q, A * ((A + 1) - (A - 1) * c + sa), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - sa),
            (A + 1) + (A - 1) * c + sa, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - sa)
        else norm(q, A * ((A + 1) + (A - 1) * c + sa), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - sa),
            (A + 1) - (A - 1) * c + sa, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - sa)
    }
    private fun norm(q: Bq, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        q.b0 = (b0 / a0).toFloat(); q.b1 = (b1 / a0).toFloat(); q.b2 = (b2 / a0).toFloat(); q.a1 = (a1 / a0).toFloat(); q.a2 = (a2 / a0).toFloat()
    }

    // ---- dynamics ----
    private var gateEnv = 0f; private var gateG = 1f; private val comp = Compressor(sr)
    private var gateRel = 0.0008f

    // ---- chorus ----
    private val chBuf = FloatArray(sr / 20); private var chW = 0; private var chPh = 0f
    // ---- echo ----
    private val ecBuf = FloatArray(sr * 2 + 1); private var ecW = 0
    // ---- reverb (simplified Freeverb: 4 combs + 2 all-passes) ----
    private val combL = intArrayOf(1557, 1617, 1491, 1422).map { it * sr / 44100 }
    private val combs = combL.map { FloatArray(it) }; private val combI = IntArray(4); private val combLp = FloatArray(4)
    private val apL = intArrayOf(556, 341).map { it * sr / 44100 }
    private val aps = apL.map { FloatArray(it) }; private val apI = IntArray(2)
    private val preBuf = FloatArray(sr / 10 + 1); private var preW = 0; private var preD = sr / 50 - 1
    private var chRate = 0.8f; private var chDepth = 1f

    // converted coefficients
    private var gateTh = 0f; private var gateOn = false; private var lcOn = false; private var drive = 0f
    private var chorus = 0f; private var echo = 0f; private var ecLen = 1; private var ecFb = 0f; private var rev = 0f; private var fb = 0.84f; private var damp = 0.2f
    private var outG = 1f; private var subAmt = 0f; private var active = false
    private var preG = 1f; private var crush = 0f; private var crHold = 0f; private var crCnt = 0f; private var crStep = 1f; private var crQ = 0f
    private val bandLp = Bq()

    private fun apply(n: FloatArray) {
        p = n
        gateOn = n[P_GATE] > -79f; gateTh = 10f.pow(n[P_GATE] / 20f); gateRel = 0.0008f * (26f / n[P_GATE_REL])
        lcOn = n[P_LOWCUT] > 25f; if (lcOn) setHp(hpf, n[P_LOWCUT])
        setShelf(lo, n[P_LOW_HZ], n[P_LOW], false); setPeak(mid, n[P_MID_HZ], n[P_MID], n[P_MID_Q].toDouble()); setShelf(hi, n[P_HIGH_HZ], n[P_HIGH], true)
        comp.times(n[P_COMP_ATK], n[P_COMP_REL]); comp.amount = n[P_COMP].coerceIn(0f, 1f)
        chRate = n[P_CHORUS_RATE]; chDepth = n[P_CHORUS_DEPTH]
        preD = (n[P_REV_PRE] * sr / 1000).toInt() - 1
        drive = n[P_DRIVE].coerceIn(0f, 1f); chorus = n[P_CHORUS].coerceIn(0f, 1f)
        echo = n[P_ECHO].coerceIn(0f, 1f); val beats = FxSpec.BEATS[n[P_ECHO_SYNC].toInt()]
        ecLen = (if (beats > 0f) beats * 60f / n[P_BPM] * sr else n[P_ECHO_MS] * sr / 1000).toInt().coerceAtMost(ecBuf.size - 1); ecFb = n[P_ECHO_FB].coerceIn(0f, 0.85f)
        rev = n[P_REVERB].coerceIn(0f, 1f); val room = n[P_ROOM].coerceIn(0f, 1f); fb = 0.70f + 0.28f * room
        damp = (0.4f - 0.3f * room - 0.3f * n[P_REV_TONE]).coerceIn(0f, 0.95f)
        outG = 10f.pow(n[P_OUT].coerceIn(-24f, 24f) / 20f); subAmt = n[P_DUCK].coerceIn(0f, 1f); setLp(sub, n[P_SUB_HZ])
        preG = 10f.pow(n[P_PREAMP].coerceIn(0f, 36f) / 20f)
        crush = n[P_CRUSH].coerceIn(0f, 1f)
        crStep = 1f + crush * 7f                       // 48k → down to about 6k at minimum
        crQ = 2f.pow(16f - crush * 12f)                // 16bit → 4bit
        setLp(bandLp, 7000f - 4000f * crush)           // also narrows the band in lo-fi mode (cheap mic / phone speaker feel)
        active = !isNeutral(n)
    }

    init { apply(p) }

    /** Process one block of float in place (-1..1) */
    fun process(x: FloatArray, n: Int) {
        pending?.let { pending = null; apply(it) }
        if (!active) return
        for (i in 0 until n) {
            var s = x[i]
            if (gateOn) {
                val a = abs(s); gateEnv = if (a > gateEnv) a else gateEnv * 0.9995f
                val tgt = if (gateEnv > gateTh) 1f else 0f
                gateG += (tgt - gateG) * (if (tgt > gateG) 0.02f else gateRel); s *= gateG
            }
            if (lcOn) s = hpf.run(s)
            if (p[P_LOW] != 0f) s = lo.run(s)
            if (p[P_MID] != 0f) s = mid.run(s)
            if (p[P_HIGH] != 0f) s = hi.run(s)
            if (subAmt > 0f) s += sub.run(s) * subAmt * 2.5f
            if (preG > 1.01f) {                       // blown-out: hard clipping
                s *= preG; s = if (s > 0.9f) 0.9f else if (s < -0.9f) -0.9f else s
            }
            if (crush > 0f) {
                crCnt += 1f; if (crCnt >= crStep) { crCnt -= crStep; crHold = Math.round(s * crQ) / crQ }
                s = bandLp.run(crHold)
            }
            if (drive > 0f) { val k = 1f + drive * 20f; s = (tanh(s * k) / tanh(k).coerceAtLeast(0.3f)) * (1f - drive * 0.3f) }
            if (comp.amount > 0f) s = comp.run(s)
            if (chorus > 0f) {
                chBuf[chW] = s
                chPh += (chRate * 2f * PI.toFloat() / sr); if (chPh > 2 * PI) chPh -= (2 * PI).toFloat()
                val d1 = sr * (0.012f + 0.004f * chDepth * sin(chPh)); val d2 = sr * (0.019f + 0.005f * chDepth * sin(chPh + 2.1f))
                s = s * (1f - chorus * 0.4f) + (tap(chBuf, chW, d1) + tap(chBuf, chW, d2)) * chorus * 0.45f
                chW = (chW + 1) % chBuf.size
            }
            if (echo > 0f) {
                var r = ecW - ecLen; if (r < 0) r += ecBuf.size
                val d = ecBuf[r]; ecBuf[ecW] = s + d * ecFb; ecW = (ecW + 1) % ecBuf.size
                s += d * echo
            }
            if (rev > 0f) {
                preBuf[preW] = s; val pr = preBuf[(preW - preD.coerceAtLeast(0) + preBuf.size) % preBuf.size]; preW = (preW + 1) % preBuf.size
                val inp = pr * 0.3f; var acc = 0f
                for (c in 0 until 4) {
                    val b = combs[c]; val y = b[combI[c]]
                    combLp[c] = y * (1 - damp) + combLp[c] * damp
                    b[combI[c]] = inp + combLp[c] * fb; combI[c] = (combI[c] + 1) % b.size; acc += y
                }
                for (a in 0 until 2) { val b = aps[a]; val bo = b[apI[a]]; val y = -acc + bo; b[apI[a]] = acc + bo * 0.5f; apI[a] = (apI[a] + 1) % b.size; acc = y }
                s = s * (1f - rev * 0.35f) + acc * rev * 0.9f
            }
            s *= outG
            // Fast-attack peak limiter (about 0.5 ms attack / 80 ms release, ceiling 0.9): with large gain, first hold the envelope down,
            // then pass through a smooth soft limiter; no longer jumping from linear to tanh at 0.98 (the old 0.98→0.75 jump caused clicks)
            val a = abs(s)
            limEnv = if (a > limEnv) a + (limEnv - a) * limAtk else a + (limEnv - a) * limRel
            val tg = if (limEnv > LIM_CEIL) LIM_CEIL / limEnv else 1f
            limG = if (tg < limG) tg + (limG - tg) * limAtk else tg + (limG - tg) * limRel
            x[i] = softClip(s * limG)
        }
    }

    // ---- output limiter ----
    private var limEnv = 0f; private var limG = 1f
    private val limAtk = exp(-1f / (0.0005f * sr)); private val limRel = exp(-1f / (0.08f * sr))
    private val LIM_CEIL = 0.9f
    /** Smooth soft limiter: linear for |s|≤0.8; above that tanh gives a continuous transition (value and slope both continuous at the knee), asymptotic to 1.0 */
    private fun softClip(s: Float): Float {
        val a = abs(s); if (a <= 0.8f) return s
        val y = 0.8f + 0.2f * tanh((a - 0.8f) / 0.2f)
        return if (s < 0f) -y else y
    }

    private fun tap(b: FloatArray, w: Int, d: Float): Float {
        var pp = w - d; while (pp < 0) pp += b.size
        val i = pp.toInt(); val f = pp - i; return b[i % b.size] * (1 - f) + b[(i + 1) % b.size] * f
    }
}
