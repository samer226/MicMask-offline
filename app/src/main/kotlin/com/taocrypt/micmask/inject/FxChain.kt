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
        return s * (1f + amount * 1.5f * ((env - 0.0032f) / 0.0068f).coerceIn(0f, 1f))   // quiet sound (below -50 dBFS, mostly noise) isn't lifted
    }
}

/**
 * Lightweight effect chain (48k mono, per sample; about 0.1 ms per 10 ms block on a phone).
 * Order: noise removal (RNNoise) → hum → noise gate (expander) → low cut → 3-band EQ → 15-band EQ → de-esser → automatic gain → bass boost → dynamic bass → blown-out → lo-fi →
 * exciter → tube → compressor → chorus/stack → echo → reverb → output gain/limiter.
 * Values are smoothed at control rate (turning a knob doesn't click); exciter and tube use first-order ADAA against aliasing. The ideas for tube, dynamic bass and the limiter's
 * threshold and release come from JamesDSP (RootlessJamesDSP, GPL-3.0), the code is our own.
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
        /** Sound card of 3.0 (this chain). The original app has them right behind the first 17, see [fromOriginal]; its P_DENOISE and P_HUM are [P_RN] and [P_DEHUM] here */
        const val P_CARD = P_STUTTER + 6
        const val P_RN = P_CARD            // noise removal (RNNoise), strength 0 (off)..1
        const val P_DEHUM = P_CARD + 1     // hum removal: 0 off / 1 = 50 Hz / 2 = 60 Hz (the tone and 3 overtones)
        const val P_TUBE = P_CARD + 2      // tube 0..1 (warm even harmonics)
        const val P_BASS = P_CARD + 3      // dynamic bass 0..1 (only adds when there is too little, never lifts noise)
        const val P_LIM_TH = P_CARD + 4    // limiter threshold dBFS -24..-0.5
        const val P_LIM_REL = P_CARD + 5   // limiter release ms 10..500
        const val P_DES_AMT = P_CARD + 6   // de-esser amount 0 (off)..1
        const val P_DES_TH = P_CARD + 7    // de-esser threshold dBFS -50..0
        const val P_DES_F = P_CARD + 8     // de-esser frequency Hz 3000..10000 (lower edge of what is turned down)
        const val P_AGC = P_CARD + 9       // automatic gain 0 / 1
        const val P_AGC_TGT = P_CARD + 10  // its target level dBFS (RMS) -30..-6
        const val P_AGC_MAX = P_CARD + 11  // its highest gain dB 0..30
        const val P_AGC_SPD = P_CARD + 12  // its speed 0..1
        const val P_GATE_HP = P_CARD + 13  // the noise gate listens above this many Hz, 20 (off)..500 (ignores hum and wind)
        const val P_GATE_VAD = P_CARD + 14 // the noise gate opens only above this speech probability, 0 (off)..1
        const val P_EQ0 = P_CARD + 15      // 15-band EQ, dB ±12 each
        const val P_SOFTCLIP = P_CARD + 30 // soft clipping 0 (off)..1 (before the limiter)
        val EQ_F = floatArrayOf(25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f)
        const val EQ_N = 15
        const val N = P_CARD + 31
        /** Values from the original app (3.0: 48 of them) in our order */
        fun fromOriginal(a: List<Float>): List<Float> = neutral().also { q -> a.take(48).forEachIndexed { i, v -> q[if (i < 17) i else P_CARD + i - 17] = v } }.toList()
        fun toOriginal(a: List<Float>): List<Float> = List(48) { i -> a[if (i < 17) i else P_CARD + i - 17] }
        /** Indices this chain itself processes (the rest belong to VoiceShaper / recordings) */
        private val OWN = (0..16) + (P_LOW_HZ..P_SUB_HZ) + (P_CARD until N)
        /** Values that only shape an effect whose amount is 0 don't make the chain active */
        private val SHAPE_ONLY = setOf(P_ECHO_MS, P_ECHO_FB, P_ROOM, P_LOW_HZ, P_MID_HZ, P_MID_Q, P_HIGH_HZ, P_GATE_REL,
            P_COMP_ATK, P_COMP_REL, P_CHORUS_RATE, P_CHORUS_DEPTH, P_REV_PRE, P_REV_TONE, P_SUB_HZ,
            P_LIM_TH, P_LIM_REL, P_DES_TH, P_DES_F, P_AGC_TGT, P_AGC_MAX, P_AGC_SPD, P_GATE_HP, P_GATE_VAD)
        fun neutral() = FxSpec.neutral()
        /** Pad / trim / clamp any saved or received array to the current layout (see [FxSpec.sanitize]) */
        fun pad(p: FloatArray) = FxSpec.sanitize(p)
        fun pad(p: List<Float>) = FxSpec.sanitize(p)
        fun isNeutral(p: FloatArray): Boolean {
            val n = neutral()
            for (i in OWN) if (i < p.size && abs(p[i] - n[i]) > 1e-3f && i !in SHAPE_ONLY) return false
            return true
        }
        private val NEUTRAL = neutral()
        private val SKIP = BooleanArray(N) { it !in OWN || it in SHAPE_ONLY }
        /** Same as [isNeutral], but requires [N] items already and does not allocate (for the audio thread) */
        private fun isNeutralN(q: FloatArray): Boolean {
            for (i in 0 until N) if (!SKIP[i] && abs(q[i] - NEUTRAL[i]) > 1e-3f) return false
            return true
        }
        private fun wantDn(q: FloatArray, sr: Int) = sr == 48000 && q[P_RN] > 0f
        private fun wantVad(q: FloatArray, sr: Int) = sr == 48000 && q[P_RN] <= 0f && (q[P_AGC] > 0.5f || (q[P_GATE] > -79f && q[P_GATE_VAD] > 0f))
        private fun eqOn(q: FloatArray): Boolean { for (k in 0 until EQ_N) if (q[P_EQ0 + k] != 0f) return true; return false }
    }

    /**
     * Parameter delivery (feat/soundcard-dsp test4): the Binder thread [set] writes into a triple buffer ([ParamTripleBuffer]), the audio thread takes the latest at the start of the next block,
     * neither side allocates and the audio thread takes no lock. It used to be a @Volatile reference 'read then set to null', and a new value written by Binder between the two steps was lost (the last move of a knob drag did not apply).
     * RNNoise native instances are also created on the Binder thread first and put into [rnSpare] / [rnVadSpare]; the audio thread only takes them and no longer mallocs on the audio thread.
     */
    private val box = ParamTripleBuffer(N)
    private val pIn = FloatArray(N)
    private val p = neutral()
    private val rnSpare = java.util.concurrent.atomic.AtomicReference<RnNoise?>(null)
    private val rnVadSpare = java.util.concurrent.atomic.AtomicReference<RnNoise?>(null)
    @Volatile private var rnHeld = false
    @Volatile private var rnVadHeld = false
    // Read and written only by the writer (set, already mutually exclusive): detects 'module off to on' → clear that module's timeout bypass
    private var lastDn = false; private var lastVadW = false; private var lastEqOn = false
    /** Automatic timeout bypass: one watchdog each for RNNoise (denoise / VAD only) and the 15-band EQ, see [OverrunGuard] */
    val guardRn = OverrunGuard.card("RNNoise")
    val guardEq = OverrunGuard.card("15-band EQ")
    /** Bits of the modules currently bypassed automatically (OverrunGuard.BIT_*) */
    fun autoOffBits(): Int = (if (guardRn.bypassed) OverrunGuard.BIT_RNNOISE else 0) or (if (guardEq.bypassed) OverrunGuard.BIT_EQ15 else 0)

    @Synchronized fun set(params: FloatArray) {
        if (params.size < 17) return
        val q = pad(params)
        val dnW = wantDn(q, sr); val vadW = wantVad(q, sr)
        if (dnW && !rnHeld && rnSpare.get() == null && RnNoise.available) RnNoise().takeIf { it.ok }?.let { if (!rnSpare.compareAndSet(null, it)) it.release() }
        if (vadW && !rnVadHeld && rnVadSpare.get() == null && RnNoise.available) RnNoise().takeIf { it.ok }?.let { if (!rnVadSpare.compareAndSet(null, it)) it.release() }
        val eo = eqOn(q)
        if ((dnW && !lastDn) || (vadW && !lastVadW)) guardRn.rearm()
        if (eo && !lastEqOn) guardEq.rearm()
        lastDn = dnW; lastVadW = vadW; lastEqOn = eo
        box.publish(q)
    }

    // ---- biquad ----
    private class Bq { var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun reset() { z1 = 0f; z2 = 0f } }
    private val hpf = Bq(); private val lo = Bq(); private val mid = Bq(); private val hi = Bq(); private val sub = Bq()
    private val hum = Array(4) { Bq() }; private var humN = 0
    private val bassLp = Bq(); private val bassLp2 = Bq()
    private fun setNotch(q: Bq, f: Float, Q: Double) { val w = 2 * PI * f / sr; val a = sin(w) / (2 * Q); val c = cos(w)
        norm(q, 1.0, -2 * c, 1.0, 1 + a, -2 * c, 1 - a) }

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
    // expander: opens at the threshold, closes 6 dB below it, stays open for 80 ms, then falls to -40 dB (no hard mute, so it neither clicks nor "breathes")
    private var gateOpen = false; private var gateHold = 0; private val gateHoldN = (0.08f * sr).toInt()
    private val gateAtk = 1f - exp(-1f / (0.001f * sr)); private var gateRelC = 0.0008f
    private val GATE_FLOOR = 0.01f
    private var gateThClose = 0f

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
    // ---- Smoothing (control rate 32 samples): EQ / low cut / gain parameters move toward target, coefficients recomputed with them ----
    private val CTRL = 32; private var ctrlCnt = 0
    private var curLow = 0f; private var curMid = 0f; private var curHigh = 0f; private var curLc = 20f
    private var curOut = 1f; private var curPre = 1f
    private var lowHz = 0f; private var midHz = 0f; private var midQ = 0f; private var highHz = 0f
    private var tube = 0f; private var tubeA = 1f; private var tubeB = 0f; private var tubeX1 = 0f; private var tubeF1 = 0f
    private var drvX1 = 0f; private var drvF1 = 0f; private var drvK = 1f; private var drvEnv = 0f
    private var bass = 0f; private var bassEnv = 0f; private var fullEnv = 0f; private var bassG = 0f
    private var limCeil = 0.9f; private var limRel = 0f
    // ---- Noise reduction ----
    private var dn = 0f; private var rn: RnNoise? = null
    private val dnIn = FloatArray(RnNoise.FRAME * 2); private var dnInN = 0
    private val dnOut = FloatArray(RnNoise.FRAME * 3); private var dnOutN = 0
    private val dnFrame = FloatArray(RnNoise.FRAME); private val dnDry = FloatArray(RnNoise.FRAME); private val dnDryPrev = FloatArray(RnNoise.FRAME)
    private var dnPrimed = false
    @Volatile var lastVad = -1f; private set

    // ---- De-esser (split-band): high-pass takes out the high band, watch only its envelope and compress only it; s - hi·(1-g), with g=1 sample-identical to the original.
    // Idea from the LSP / Calf split-band de-esser, own code. Latency 0.
    private val desHp = Bq(); private var desAmt = 0f; private var desTh = 0.03f; private var desEnv = 0f; private var desG = 1f
    private val desAtk = 1f - exp(-1f / (0.0005f * sr)); private val desRel = 1f - exp(-1f / (0.06f * sr)); private val desGs = 1f - exp(-1f / (0.002f * sr))
    // ---- AGC: adjust gain only during speech (hold otherwise, so the noise floor is not slowly raised); gain has a cap and a dB/s rate limit.
    // Idea from WebRTC AGC2 adaptive digital (speech level estimate + max gain + rate limit), own code. Latency 0.
    private var agcOn = false; private var agcTgt = -18f; private var agcMax = 12f; private var agcUp = 6f; private var agcDown = 12f
    private var agcPow = 0f; private var agcNf = 1e-4f; private var agcDb = 0f; private var agcG = 1f
    private val agcPc = 1f - exp(-1f / (0.05f * sr))
    // ---- Noise gate sidechain high-pass / VAD ----
    private val gateHp = Bq(); private var gateHpOn = false; private var gateVadTh = 0f
    // ---- 15-band EQ (peaking filters, Q≈1.8 about 2/3 octave; same frequencies as JamesDSP's 15-band graphic EQ, to import its presets) ----
    private val eq = Array(EQ_N) { Bq() }; private val curEq = FloatArray(EQ_N)
    // ---- Soft clipping ----
    private var sclip = 0f
    // ---- VAD only (when denoise is off but AGC / gate VAD need speech probability): analyze one frame once 480 samples are collected, no signal change, no latency ----
    private var rnVad: RnNoise? = null; private val vaBuf = FloatArray(RnNoise.FRAME); private val vaTmp = FloatArray(RnNoise.FRAME); private var vaN = 0
    /** Current speech probability 0..1; -1 when unavailable (RNNoise unavailable / not running), caller falls back to energy detection */
    private var vad = -1f
    /** Release native denoise state (call when done with FxChain; if not called it is only a little in-process memory) */
    fun release() { rn?.release(); rn = null; rnVad?.release(); rnVad = null; rnSpare.getAndSet(null)?.release(); rnVadSpare.getAndSet(null)?.release(); rnHeld = false; rnVadHeld = false }

    private fun apply(n: FloatArray) {
        if (n !== p) System.arraycopy(n, 0, p, 0, N)
        gateOn = n[P_GATE] > -79f; gateTh = 10f.pow(n[P_GATE] / 20f); gateRelC = 1f - exp(-1f / (n[P_GATE_REL] / 1000f * sr))
        gateThClose = gateTh * 0.5f
        humN = when (n[P_DEHUM].roundToInt()) { 1 -> 4; 2 -> 4; else -> 0 }
        if (humN > 0) { val f0 = if (n[P_DEHUM].roundToInt() == 2) 60f else 50f; for (k in 0 until 4) setNotch(hum[k], f0 * (k + 1), 25.0 + 5.0 * k) }
        tube = n[P_TUBE].coerceIn(0f, 1f); tubeA = 1f + tube * 6f; tubeB = 0.15f + 0.2f * tube
        bass = n[P_BASS].coerceIn(0f, 1f); setLp(bassLp, 100f); setLp(bassLp2, 100f)
        limCeil = 10f.pow(n[P_LIM_TH].coerceIn(-24f, -0.5f) / 20f)
        limRel = exp(-1f / (n[P_LIM_REL].coerceIn(10f, 500f) / 1000f * sr))
        dn = if (sr == 48000) n[P_RN].coerceIn(0f, 1f) else 0f   // RNNoise only does 48 kHz
        if (dn > 0f && rn == null) { rn = rnSpare.getAndSet(null); rnHeld = rn != null }
        comp.times(n[P_COMP_ATK], n[P_COMP_REL]); comp.amount = n[P_COMP].coerceIn(0f, 1f)
        chRate = n[P_CHORUS_RATE]; chDepth = n[P_CHORUS_DEPTH]
        preD = (n[P_REV_PRE] * sr / 1000).toInt() - 1
        drive = n[P_DRIVE].coerceIn(0f, 1f); drvK = 1f + drive * 20f; chorus = n[P_CHORUS].coerceIn(0f, 1f)
        echo = n[P_ECHO].coerceIn(0f, 1f); val beats = FxSpec.BEATS[n[P_ECHO_SYNC].toInt()]
        ecLen = (if (beats > 0f) beats * 60f / n[P_BPM] * sr else n[P_ECHO_MS] * sr / 1000).toInt().coerceAtMost(ecBuf.size - 1); ecFb = n[P_ECHO_FB].coerceIn(0f, 0.85f)
        rev = n[P_REVERB].coerceIn(0f, 1f); val room = n[P_ROOM].coerceIn(0f, 1f); fb = 0.70f + 0.28f * room
        damp = (0.4f - 0.3f * room - 0.3f * n[P_REV_TONE]).coerceIn(0f, 0.95f)
        outG = 10f.pow(n[P_OUT].coerceIn(-24f, 24f) / 20f); subAmt = n[P_DUCK].coerceIn(0f, 1f); setLp(sub, n[P_SUB_HZ])
        preG = 10f.pow(n[P_PREAMP].coerceIn(0f, 36f) / 20f)
        crush = n[P_CRUSH].coerceIn(0f, 1f)
        crStep = 1f + crush * 7f                       // 48k → down to about 6k at minimum
        crQ = 2f.pow(16f - crush * 12f)                // 16bit → 4bit
        setLp(bandLp, 7000f - 4000f * crush)           // also narrow the band at full destruction (cheap mic / phone speaker feel)
        desAmt = n[P_DES_AMT].coerceIn(0f, 1f); desTh = 10f.pow(n[P_DES_TH].coerceIn(-50f, 0f) / 20f); setHp(desHp, n[P_DES_F].coerceIn(3000f, 10000f))
        if (desAmt == 0f) { desHp.reset(); desEnv = 0f; desG = 1f }
        val ao = n[P_AGC] > 0.5f; if (ao && !agcOn) { agcDb = 0f; agcG = 1f }; agcOn = ao
        agcTgt = n[P_AGC_TGT].coerceIn(-30f, -6f); agcMax = n[P_AGC_MAX].coerceIn(0f, 30f)
        val sp = n[P_AGC_SPD].coerceIn(0f, 1f); agcUp = 2f + 18f * sp; agcDown = 2f * agcUp
        val gh = n[P_GATE_HP] > 25f; if (gh) setHp(gateHp, n[P_GATE_HP].coerceIn(25f, 500f)) else gateHp.reset(); gateHpOn = gh
        gateVadTh = n[P_GATE_VAD].coerceIn(0f, 1f)
        sclip = n[P_SOFTCLIP].coerceIn(0f, 1f)
        val needVad = sr == 48000 && dn == 0f && (agcOn || (gateOn && gateVadTh > 0f))
        if (needVad && rnVad == null) { rnVad = rnVadSpare.getAndSet(null); rnVadHeld = rnVad != null }
        if (!needVad) vaN = 0
        if (dn == 0f && !needVad) vad = -1f
        active = !isNeutralN(p)
    }

    /** Control rate: EQ / low cut / gain smooth toward target (about 63% in 20 ms), coefficients recomputed with them */
    private fun ap(c: Float, t: Float, eps: Float) = if (abs(t - c) < eps) t else c + (t - c) * 0.08f
    private fun ctrl(force: Boolean) { ctrlA(force); ctrlEq(force); ctrlC() }
    /** Smoothing of stage 1 (de-hum / gate / low cut / three-band) */
    private fun ctrlA(force: Boolean) {
        val nl = ap(curLow, p[P_LOW], 0.01f); val nm = ap(curMid, p[P_MID], 0.01f); val nh = ap(curHigh, p[P_HIGH], 0.01f); val nc = ap(curLc, p[P_LOWCUT], 0.2f)
        // When gain returns to 0 stop running the filter (saves CPU) and clear z1/z2: otherwise the next enable carries old state and clicks
        if (force || nl != curLow || lowHz != p[P_LOW_HZ]) { curLow = nl; lowHz = p[P_LOW_HZ]; setShelf(lo, lowHz, curLow, false); if (curLow == 0f) lo.reset() }
        if (force || nm != curMid || midHz != p[P_MID_HZ] || midQ != p[P_MID_Q]) { curMid = nm; midHz = p[P_MID_HZ]; midQ = p[P_MID_Q]; setPeak(mid, midHz, curMid, midQ.toDouble()); if (curMid == 0f) mid.reset() }
        if (force || nh != curHigh || highHz != p[P_HIGH_HZ]) { curHigh = nh; highHz = p[P_HIGH_HZ]; setShelf(hi, highHz, curHigh, true); if (curHigh == 0f) hi.reset() }
        if (force || nc != curLc) { curLc = nc; if (curLc > 25f) setHp(hpf, curLc) }
        val lc = curLc > 25f; if (!lc && lcOn) hpf.reset(); lcOn = lc   // lcOn is computed only here (computing it in apply would switch wrongly on / off mid-smoothing)
    }
    /** Smoothing of stage 2 (15-band EQ) */
    private fun ctrlEq(force: Boolean) {
        for (k in 0 until EQ_N) { val t = p[P_EQ0 + k]; val c = ap(curEq[k], t, 0.01f)
            if (force || c != curEq[k]) { curEq[k] = c; setPeak(eq[k], EQ_F[k], c, 1.8); if (c == 0f) eq[k].reset() } }
    }
    /** Smoothing of stage 3 (output / pre gain) */
    private fun ctrlC() { curOut = ap(curOut, outG, 1e-4f); curPre = ap(curPre, preG, 1e-4f) }
    /** Whether the 15-band EQ is all zero and no longer changing (this stage can be skipped entirely) */
    private fun eqIdle(): Boolean { for (k in 0 until EQ_N) if (curEq[k] != 0f || p[P_EQ0 + k] != 0f) return false; return true }

    private fun settled(): Boolean {
        if (!(curOut == outG && curPre == preG && curLow == p[P_LOW] && curMid == p[P_MID] && curHigh == p[P_HIGH] && curLc == p[P_LOWCUT])) return false
        if (!guardEq.bypassed) for (k in 0 until EQ_N) if (curEq[k] != p[P_EQ0 + k]) return false
        return true
    }

    /** Analyze only, no signal change: collect 480 samples for RNNoise to compute one speech probability */
    private fun vadAnalyze(x: FloatArray, n: Int) {
        val r = rnVad ?: return
        var i = 0
        while (i < n) {
            val m = minOf(n - i, RnNoise.FRAME - vaN); System.arraycopy(x, i, vaBuf, vaN, m); vaN += m; i += m
            if (vaN == RnNoise.FRAME) { System.arraycopy(vaBuf, 0, vaTmp, 0, vaN); vad = r.process(vaTmp); vaN = 0 }
        }
    }

    /** AGC control-rate update (every CTRL samples): during speech move toward 'target - current speech level', rate limited; hold when silent */
    private fun agcCtrl() {
        val rms = sqrt(agcPow) + 1e-9f
        agcNf = if (rms < agcNf) rms else agcNf * 1.0004f              // noise floor estimate: fast down, slow up (about 0.4 dB/s)
        val speech = if (vad >= 0f) vad > 0.6f else (rms > agcNf * 3.2f && rms > 0.001f)
        if (speech) {
            val want = (agcTgt - 20f * log10(rms)).coerceIn(-12f, agcMax)
            val st = CTRL.toFloat() / sr
            agcDb = if (want > agcDb) minOf(want, agcDb + agcUp * st) else maxOf(want, agcDb - agcDown * st)
        }
    }

    /** Denoise: one frame per 480 samples (10 ms); no extra buffering when the call block is exactly 480, else via FIFO (first frame padded with 480 zeros) */
    private fun denoise(x: FloatArray, n: Int) {
        val r = rn ?: return
        if (n == RnNoise.FRAME && dnInN == 0 && dnOutN == 0) {
            System.arraycopy(x, 0, dnFrame, 0, n); System.arraycopy(x, 0, dnDry, 0, n)
            lastVad = r.process(dnFrame)
            // RNNoise output is one frame later than input: delay the dry signal one frame before mixing, no combing at strength < 1
            for (i in 0 until n) x[i] = dnFrame[i] * dn + dnDryPrev[i] * (1f - dn)
            System.arraycopy(dnDry, 0, dnDryPrev, 0, n)
            return
        }
        if (!dnPrimed) { dnPrimed = true; dnOutN = RnNoise.FRAME }   // pad one frame of 0
        var i = 0
        while (i < n) {
            val m = minOf(n - i, RnNoise.FRAME - dnInN)
            System.arraycopy(x, i, dnIn, dnInN, m); dnInN += m; i += m
            if (dnInN == RnNoise.FRAME) {
                System.arraycopy(dnIn, 0, dnFrame, 0, RnNoise.FRAME); System.arraycopy(dnIn, 0, dnDry, 0, RnNoise.FRAME)
                lastVad = r.process(dnFrame)
                if (dnOutN + RnNoise.FRAME <= dnOut.size) {
                    for (j in 0 until RnNoise.FRAME) dnOut[dnOutN + j] = dnFrame[j] * dn + dnDryPrev[j] * (1f - dn)
                    dnOutN += RnNoise.FRAME
                }
                System.arraycopy(dnDry, 0, dnDryPrev, 0, RnNoise.FRAME)
                dnInN = 0
            }
        }
        val take = minOf(n, dnOutN)
        System.arraycopy(dnOut, 0, x, 0, take); for (j in take until n) x[j] = 0f
        System.arraycopy(dnOut, take, dnOut, 0, dnOutN - take); dnOutN -= take
    }

    /** First-order ADAA: y = (F(x) - F(x1)) / (x - x1), falls back to f((x + x1) / 2) when close. Used for exciter tanh(kx)/k */
    private fun lcosh(v: Float): Float { val a = abs(v); return a + ln1p(exp(-2f * a)) - 0.6931472f }

    /** Process one block of float in place (-1..1) */
    fun process(x: FloatArray, n: Int) {
        if (box.poll(pIn)) apply(pIn)
        guardRn.rearmIfAsked()
        if (guardEq.rearmIfAsked()) for (k in 0 until EQ_N) eq[k].reset()
        // Return at once when all neutral, but only after smoothing has finished (otherwise switching from 'effects' back to "Original" gets stuck at half-way coefficients)
        if (!active && settled()) return
        val audioNs = n * 1_000_000_000L / sr
        // Denoise / VAD (RNNoise): timed, bypass if over budget several times in a row (sound continues, gate / AGC fall back to energy detection)
        val rnBy = guardRn.bypassed
        if (!rnBy && (dn > 0f || rnVad != null)) {
            val t0 = System.nanoTime()
            if (dn > 0f) { denoise(x, n); vad = lastVad } else vadAnalyze(x, n)
            if ((dn > 0f && rn != null) || rnVad != null) guardRn.feed(System.nanoTime() - t0, audioNs)
        } else if (rnBy) vad = -1f
        if (dn > 0f && !rnBy) Unit else if (rn != null) { dnInN = 0; dnOutN = 0; dnPrimed = false; java.util.Arrays.fill(dnDryPrev, 0f) }
        // Three stages of per-sample processing (control-rate count starts at the same point, coefficient updates land on the same samples as before, output identical sample by sample)
        val c0 = ctrlCnt
        var c = c0
        for (i in 0 until n) {
            if (++c >= CTRL) { c = 0; ctrlA(false) }
            var s = x[i]
            for (k in 0 until humN) s = hum[k].run(s)
            if (gateOn) {
                val a = abs(if (gateHpOn) gateHp.run(s) else s); gateEnv = if (a > gateEnv) a else gateEnv * 0.9995f
                val vOn = gateVadTh <= 0f || vad < 0f || vad >= gateVadTh
                val vOff = gateVadTh > 0f && vad >= 0f && vad < gateVadTh * 0.5f
                if (gateEnv > gateTh && vOn) { gateOpen = true; gateHold = gateHoldN }
                else if (gateEnv < gateThClose || vOff) { if (gateHold > 0) gateHold-- else gateOpen = false }
                val tgt = if (gateOpen) 1f else GATE_FLOOR
                gateG += (tgt - gateG) * (if (tgt > gateG) gateAtk else gateRelC); s *= gateG
            }
            if (lcOn) s = hpf.run(s)
            if (curLow != 0f) s = lo.run(s)
            if (curMid != 0f) s = mid.run(s)
            if (curHigh != 0f) s = hi.run(s)
            x[i] = s
        }
        // 15-band EQ: separate stage, timed separately
        if (!guardEq.bypassed && !eqIdle()) {
            val t0 = System.nanoTime()
            c = c0
            for (i in 0 until n) {
                if (++c >= CTRL) { c = 0; ctrlEq(false) }
                var s = x[i]
                for (k in 0 until EQ_N) if (curEq[k] != 0f) s = eq[k].run(s)
                x[i] = s
            }
            if (guardEq.feed(System.nanoTime() - t0, audioNs)) for (k in 0 until EQ_N) eq[k].reset()
        }
        c = c0
        for (i in 0 until n) {
            if (++c >= CTRL) { c = 0; ctrlC(); if (agcOn) agcCtrl() }
            var s = x[i]
            if (desAmt > 0f) {
                val h = desHp.run(s); val ah = abs(h)
                desEnv += (ah - desEnv) * (if (ah > desEnv) desAtk else desRel)
                var tg = 1f
                if (desEnv > desTh) { val over = 20f * log10(desEnv / desTh); tg = 10f.pow(-minOf(over * (0.5f + 0.4f * desAmt), 24f * desAmt) / 20f) }
                desG += (tg - desG) * desGs
                s -= h * (1f - desG)
            }
            if (agcOn) {
                agcPow += (s * s - agcPow) * agcPc
                agcG += (10f.pow(agcDb / 20f) - agcG) * 0.002f
                s *= agcG
            }
            if (subAmt > 0f) s += sub.run(s) * subAmt * 2.5f
            if (bass > 0f) {
                // Dynamic bass: add up to +12 dB when the low-frequency envelope is short; none when bass is already enough / overall too quiet (noise floor)
                val b = bassLp2.run(bassLp.run(s))
                val ab = abs(b); bassEnv += (ab - bassEnv) * (if (ab > bassEnv) 0.01f else 0.0005f)
                val af = abs(s); fullEnv += (af - fullEnv) * (if (af > fullEnv) 0.01f else 0.0005f)
                val want = if (fullEnv < 0.003f) 0f else (bass * 3f * (1f - (bassEnv / 0.25f).coerceIn(0f, 1f)))
                bassG += (want - bassG) * 0.0005f
                s += b * bassG
            }
            if (curPre > 1.01f) {                       // mic blast: hard clipping
                s *= curPre; s = if (s > 0.9f) 0.9f else if (s < -0.9f) -0.9f else s
            }
            if (crush > 0f) {
                crCnt += 1f; if (crCnt >= crStep) { crCnt -= crStep; crHold = Math.round(s * crQ) / crQ }
                s = bandLp.run(crHold)
            }
            if (drive > 0f) {
                // tanh(kx)/tanh(k) with first-order ADAA against aliasing. Quiet sound (envelope below -50 dBFS, mostly noise) only gets a gentle gain of
                // 1 + 2·drive, with a smooth change in between: the full curve used to lift noise by up to 21 times
                val k = drvK; val nk = 1f / tanh(k).coerceAtLeast(0.3f)
                val f = lcosh(k * s) / k * nk
                val sat = if (abs(s - drvX1) > 1e-5f) (f - drvF1) / (s - drvX1) else tanh(k * 0.5f * (s + drvX1)) * nk
                drvX1 = s; drvF1 = f
                val ae = abs(s); drvEnv += (ae - drvEnv) * (if (ae > drvEnv) 0.02f else 0.0004f)
                val w = ((drvEnv - 0.0032f) / 0.0068f).coerceIn(0f, 1f)
                s = (s * (1f + 2f * drive) * (1f - w) + sat * w) * (1f - drive * 0.3f)
            }
            if (tube > 0f) {
                // biased tanh, which makes even harmonics; the DC offset is taken out; ADAA
                val a = tubeA; val b = tubeB; val u = s
                val F = lcosh(a * (u + b)) / (a * a) - tanh(a * b) / a * u
                val y = if (abs(u - tubeX1) > 1e-5f) (F - tubeF1) / (u - tubeX1) else (tanh(a * (0.5f * (u + tubeX1) + b)) - tanh(a * b)) / a
                tubeX1 = u; tubeF1 = F
                s = u * (1f - tube) + y * tube * (1f + 0.6f * tube)
            }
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
            s *= curOut
            if (sclip > 0f) {
                // Soft clipping: linear below t, tanh transition between t and the limiter threshold (value and slope continuous), asymptotic to the threshold, so the limiter after it rarely needs to act
                val c = limCeil; val t = c * (1f - 0.6f * sclip); val w = c - t; val a0 = abs(s)
                if (a0 > t) { val y = t + w * tanh((a0 - t) / w); s = if (s < 0f) -y else y }
            }
            // Fast-attack peak limiter (about 0.5 ms attack / 80 ms release, ceiling 0.9): at large gain first hold down the envelope,
            // then the smooth soft limit; no more jump from linear to tanh at 0.98 (the old 0.98→0.75 jump caused clicks)
            val a = abs(s)
            limEnv = if (a > limEnv) a + (limEnv - a) * limAtk else a + (limEnv - a) * limRel
            val tg = if (limEnv > limCeil) limCeil / limEnv else 1f
            limG = if (tg < limG) tg + (limG - tg) * limAtk else tg + (limG - tg) * limRel
            x[i] = softClip(s * limG)
        }
        ctrlCnt = c
    }

    // ---- output limiter ----
    private var limEnv = 0f; private var limG = 1f
    private val limAtk = exp(-1f / (0.0005f * sr))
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

    // At the end of the class: compute coefficients once more after all fields (including the limiter state above) are initialized
    init { apply(p); for (k in 0 until EQ_N) curEq[k] = p[P_EQ0 + k]; curOut = outG; curPre = preG; curLow = p[P_LOW]; curMid = p[P_MID]; curHigh = p[P_HIGH]; curLc = p[P_LOWCUT]; ctrl(true) }
}
