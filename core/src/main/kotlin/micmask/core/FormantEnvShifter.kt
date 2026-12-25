package micmask.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming formant shifter (true-envelope warp, experimental): moves only the formants, leaving pitch and duration alone.
 *
 * Approach (follows the algorithm description and parameters of the RVC enhancement pack's "independent formant control"; independent Kotlin implementation):
 *  - STFT: Hann window, frame shift hop, window length nFft, the window applied once each for analysis and synthesis; the overlap-add denominator is accumulated exactly per phase as the squared window,
 *    so reconstruction is perfect for any (nFft, hop) and does not rely on a COLA constant (a constant denominator leaves a 1/hop periodic ripple = "electric voice" when the ratio is not an integer).
 *  - True envelope: cepstral low-pass of log|X| (keep cepstral orders 0..lifter); iterate [iters] rounds, each round first raising the spectral valleys to the previous round's envelope
 *    (max(log|X|, env)) and then low-passing, so the curve climbs round by round onto the envelope of the harmonic peaks. A single cepstrum lands in the harmonic valleys and jitters with pitch.
 *  - Shift: env'(f) = env(f/α), α = 2^(semitones/12); each bin is multiplied by exp(env' − env), and the phase and excitation (harmonic structure) are kept as is → the fundamental is unchanged.
 *    Each frame is then scaled back to its original energy (raised by at most [MAKEUP]), so a formant change never sounds like a volume change and never clips.
 *  - Per-formant shifts ([setShape]): [FormantTracker] finds where F1–F4 really are in each frame, and the warp moves exactly those points.
 *  - When shifting down (α<1), f/α crosses the Nyquist: only in the segment that would go out of range (0.7·α·Nyquist ~ α·Nyquist) a raised cosine brings the offset to 0,
 *    and above that it is left untouched, so the highs (sibilants, unvoiced consonants) are not frozen into a flat line. Shifting up never goes out of range and matches the plain f/α.
 *  - Inter-frame envelope smoothing [smooth] (first-order recursion) suppresses single-frame estimation jitter.
 *
 * 48 kHz default parameters: hop = 480 (10 ms, equal to RVC's UPP; LiveRvc block lengths are all integer multiples of it → no extra frame-shift buffering delay),
 * nFft = 1920 (4×hop, 40 ms window, the same 40 ms and overlap ratio 4 as the reference pack's 1600/400 @40k), lifter = 48 (cepstrum 1 ms,
 * the same cepstral time as the reference pack's 40 @40k), 20 iterations, smoothing 0.6. Algorithmic delay = nFft − hop = 1440 samples = 30 ms.
 * 1920 is not a power of 2, so [MixedFft] (radix 4/2/3/5) is used. With 2048/512: pure radix-2 would work, but the 10.67 ms frame shift does not align with the block length
 * (multiples of 480), so one more frame shift of padding is needed to guarantee enough output per block, the delay becomes 2048 = 42.7 ms, and each frame costs more at the same frame rate;
 * with 2048/480 the overlap ratio 4.27 is not an integer (exact denominators still reconstruct perfectly), the delay is 32.7 ms and each FFT costs about 7% more, for no clear benefit.
 *
 * State machine:
 *  - Bypass (initial / after [reset]): with semitones ≈ 0 the output equals the input sample for sample, no transform is done (the input is only recorded into a ring history, in preparation for switching in).
 *  - Switch in: when semitones leave 0, the history is used to recompute the first overlapping frames, and within one frame shift the output cross-fades from passthrough to the "processed signal delayed by 30 ms".
 *  - Semitones return to 0 while running: first pass through as a pure delay (no FFT); once this block and the pending delayed segment are both quiet (< −60 dBFS), switch straight back to bypass;
 *    if it never gets quiet, cross-fade back after 1 s.
 * Not thread-safe: call [process] / [reset] from the same thread; [setSemitones] may be called from any thread (takes effect on the next block).
 */
class FormantEnvShifter(
    val sampleRate: Int = 48000,
    val hop: Int = sampleRate / 100,
    val nFft: Int = hop * 4,
    val lifter: Int = (sampleRate / 1000.0).roundToInt().coerceAtLeast(8),
    val iters: Int = 20,
    val smooth: Double = 0.6,
    /** Above [lifter]: envelope detail follows the pitch, up to this cepstral order (see [pitchLifter]) */
    val lifterMax: Int = lifter,
) {
    init {
        require(hop in 1..nFft && nFft % 4 == 0) { "nFft must be a multiple of 4 and ≥ hop" }
        require(lifter in 1 until nFft / 4 && lifterMax in lifter until nFft / 4)
    }

    companion object {
        /** |semitones| below this counts as 0 (bypass) */
        const val BYPASS_EPS = 0.05f
        /** The background-noise tracker sits at a low quantile of the smoothed power; this brings it up to the noise's mean */
        private const val NZ_BIAS = 3.0
        const val MAX_SEMIS = 12f
        const val MAX_DB = 18f
        /** Average frequency of an unchanged voice's hiss: above it is an "s", below it a "sh" */
        const val SIB_HZ = 5000f
        /** Where [evenConsonants] puts voiceless consonants, dB below the loudest moment, and voiced ones, dB below the vowel beside them */
        private const val STOP_DB = 16.0
        private const val SOFT_DB = 7.0
        /** Default formant anchors (Hz): F1, F2, F3, F4+ */
        val DEF_HZ = floatArrayOf(500f, 1500f, 2600f, 3800f)
        /** Per-bin gain limit ±24 dB (prevents blow-ups when the envelope estimate is abnormal) */
        private const val GAIN_LIM = 24.0 / 20.0 * 2.302585092994046
        private const val QUIET = 1e-3f
        /** Most a frame is raised to restore its energy: +6 dB (a consonant whose energy was moved away must not lift the rumble) */
        private const val MAKEUP = 2.0
        private val NO_VOWEL = FloatArray(10)
        /** a, e, i, o, u as (F1, F2) in the normalised vowel space of [vowelShift]: average adult formants (a 730/1090, e 500/2000, i 270/2290,
         *  o 520/880, u 300/870 Hz) in log Hz minus their mean, over their spread */
        private val VOWEL_Z = doubleArrayOf(1.41, -0.44, 0.38, 1.03, -1.28, 1.36, 0.49, -0.96, -1.0, -0.99)
        /** How far around its point a vowel still counts (same units); neighbours a and o are 1.06 apart */
        private const val VOWEL_SD = 0.45
        private const val LN2_12 = 0.057762265046662105
        /** [evenNose]: the usual strength of the resonances near 250 and 950 Hz next to F1 (ln amplitude), average of 26 speakers */
        private val NOSE_LN = doubleArrayOf(0.06, -2.07)
        /** [dry]: a room that leaves less than this (dB) is no room, and how much louder than the least of its band a single bin's echo gets */
        private const val ECHO_MIN = -60.0; private const val ECHO_BIAS = 6.0
    }

    private val m = nFft / 2
    private val nb = m + 1
    /** Fixed delay while running (samples); equals this when the block length is an integer multiple of hop */
    val latencySamples: Int get() = nFft - hop + extraDelay
    val latencyMs: Float get() = latencySamples * 1000f / sampleRate

    private val win = DoubleArray(nFft) { 0.5 - 0.5 * cos(2.0 * PI * it / nFft) }
    private val win2 = DoubleArray(nFft) { win[it] * win[it] }
    private val den = DoubleArray(hop).also { d ->
        var i = 0
        while (i < nFft) { for (k in 0 until minOf(hop, nFft - i)) d[k] += win2[i + k]; i += hop }
        for (k in d.indices) if (d[k] < 1e-8) d[k] = 1e-8
    }
    /** Number of history frames to recompute on switch-in: past frames overlapping the "not yet committed output segment" */
    private val primeFrames = (nFft - hop + hop - 1) / hop

    private val rfft = RealFft(nFft)
    private val dct = Dct1(m)

    // Input ring history (also written during bypass, used for recomputation on switch-in)
    private val ringSize = Integer.highestOneBit(nFft + primeFrames * hop + hop) shl 1
    private val ring = FloatArray(ringSize)
    private val mask = ringSize - 1
    private var total = 0L

    // Running state
    private enum class Mode { BYPASS, ACTIVE }
    private var mode = Mode.BYPASS
    private var nextEnd = 0L
    private val acc = DoubleArray(nFft)
    private var outQ = FloatArray(Integer.highestOneBit(nFft) shl 2)
    private var qHead = 0
    private var qLen = 0
    private var extraDelay = 0
    private var identityHeld = 0L

    // Per-frame workspace (not allocated inside a frame)
    private val fr = DoubleArray(nFft)
    private val sRe = DoubleArray(nb)
    private val sIm = DoubleArray(nb)
    private val lm = DoubleArray(nb)
    private val env = DoubleArray(nb)
    private val tmp = DoubleArray(nb)
    private val cep = DoubleArray(nb)
    private val envPrev = DoubleArray(nb)
    private var envPrevOk = false
    private val nenv = DoubleArray(nb)
    private val wI0 = IntArray(nb)
    private val wFr = DoubleArray(nb)
    private val gainLn = DoubleArray(nb)
    private val envS = DoubleArray(nb)
    private var rng = 0x9E3779B97F4A7C15uL.toLong()
    private val xf = FloatArray(hop) { (0.5 - 0.5 * cos(PI * (it + 0.5) / hop)).toFloat() }

    /**
     * Shaping settings, swapped atomically between blocks.
     * [st]/[db]: per-formant-anchor shift (semitones) and level (dB) at the anchor frequencies [hz] (ascending);
     * [sharp]: formant definition (1 = unchanged); [whisper]: 0..1 share of envelope-shaped noise replacing the voicing;
     * [mcadams]: McAdams coefficient α (1 = off), a non-linear frequency warp of the envelope (voice anonymization);
     * [morph]: 0..1, replaces the speaker's long-term average envelope with a generic one.
     */
    private class Cfg(val st: FloatArray, val db: FloatArray, val hz: FloatArray, val sharp: Float, val whisper: Float,
                      val mcadams: Float = 1f, val morph: Float = 0f, val scramble: Float = 0f, val denoise: Float = 0f, val vnorm: Float = 0f,
                      val sib: Float = 0f, val sibHz: Float = SIB_HZ, val rebuild: Boolean = false, val stops: Float = 0f,
                      val vowel: FloatArray = NO_VOWEL, val echo: Float = 0f, val cords: Boolean = false, val nasal: Float = 0f, val soft: Float = 0f, val lisp: Float = 0f, val slush: Float = 0f) {
        val uniform = st.all { it == st[0] }
        val vowelOn = vowel.any { abs(it) >= 0.05f }
        val noGain = db.all { abs(it) < 0.05f }
        /** The sound itself is made anew, on shared shapes ([rebuild]) or on the speaker's own ([cords]) */
        val fresh = rebuild || cords
        /** Nothing but a shift */
        val plain = noGain && abs(sharp - 1f) < 0.01f && whisper < 0.005f && abs(mcadams - 1f) < 0.005f && morph < 0.005f && scramble < 0.005f && denoise < 0.005f &&
            vnorm < 0.005f && sib < 0.005f && !fresh && stops < 0.005f && !vowelOn && echo < 0.005f && nasal < 0.005f && soft < 0.005f && lisp + slush < 0.005f
        val identity = plain && st.all { abs(it) < BYPASS_EPS }
        /** The formants differ from each other (or are pulled to their averages, or measured against), so it matters where they are */
        val tracked = !uniform || !noGain || vnorm >= 0.005f || vowelOn || nasal >= 0.005f
        /** How far the pitch shifter has moved the sound before it gets here */
        val up = (sibHz / SIB_HZ).toDouble()
        fun sameWarp(o: Cfg) = st.contentEquals(o.st) && db.contentEquals(o.db) && hz.contentEquals(o.hz) && mcadams == o.mcadams && vnorm == o.vnorm &&
            vowel.contentEquals(o.vowel)
    }
    @Volatile private var cfg = uniformCfg(0f)
    /** Settings of the block being processed (frames use the same ones the warp was prepared for) */
    private var cur = cfg
    private var warpCfg: Cfg? = null
    private val tracker = FormantTracker(sampleRate.toDouble() / nFft)
    /** Formant positions the current warp was built for / where they end up */
    private val warpHz = DoubleArray(4); private val warpTo = DoubleArray(4)
    /** Semitones actually used while running (taken from the setting at block start; for segmented shaping, the value of the F1 anchor) */
    var semitones = 0f; private set
    /** Whether not in bypass (output carries a delay of [latencySamples]) */
    val active: Boolean get() = mode == Mode.ACTIVE
    /** Total frames computed (including pure-delay frames) / number of output shortfalls (can happen when the block length is not an integer multiple of hop; the delay grows accordingly) */
    var frames = 0L; private set
    var underflows = 0L; private set

    private fun uniformCfg(st: Float) = Cfg(FloatArray(4) { st }, FloatArray(4), DEF_HZ.copyOf(), 1f, 0f)
    private fun clean(v: Float, lo: Float, hi: Float, def: Float) = if (v.isNaN()) def else v.coerceIn(lo, hi)

    fun setSemitones(st: Float) {
        val v = clean(st, -MAX_SEMIS, MAX_SEMIS, 0f)
        val c = cfg
        if (!(c.uniform && c.st[0] == v && c.plain && c.hz.contentEquals(DEF_HZ))) cfg = uniformCfg(v)
    }

    /**
     * Per-formant shaping (basic voice changer). [st]: 4 anchor shifts in semitones; [db]: 4 anchor levels in dB;
     * [hz]: 4 expected formant positions (sorted and spaced here), the starting point and range centre of the tracking; [sharp]: 0..2 formant definition; [whisper]: 0..1;
     * [mcadams]: 0.5..1.5 (1 = off); [morph]: 0..1 generic-speaker morph;
     * [scramble]: 0..1 share of the fine structure above ~1.5 kHz replaced by envelope-shaped noise (see [scramble]);
     * [denoise]: 0..1 background-sound removal (see [denoise]); [vnorm]: 0..1 pulls F1–F3 toward their running averages (vowel space);
     * [sib]: 0..1 gives every "s" and "sh" the same shape ([sibilant]), [sibHz] = the line between the two; [rebuild]: new sound from [VoiceRebuilder], needs [source];
     * [stops] / [soft]: 0..1 makes voiceless / voiced consonants equally strong ([evenConsonants]), needs [source].
     * [vowel]: F1, F2 shift in semitones of each of a, e, i, o, u (10 values), applied to the frames that sound like that vowel ([vowelShift]).
     * [echo]: 0..1 takes the room's echo away ([dry]); [cords]: the same new vocal cords for everybody, on the speaker's own resonances ([VoiceRebuilder.own]), needs [source];
     * [nasal]: 0..1 moves how nasal the voice is to one level for everybody ([evenNose]).
     * [lisp]: 0..1 turns "s" and "z" into "th"; [slush]: 0..1 lets the air of every hiss go past the sides of the tongue ([sibilant]).
     * Any thread; takes effect on the next block. setSemitones(x) equals setShape(all x, all 0 dB, DEF_HZ, 1, 0).
     */
    fun setShape(st: FloatArray, db: FloatArray, hz: FloatArray = DEF_HZ, sharp: Float = 1f, whisper: Float = 0f,
                 mcadams: Float = 1f, morph: Float = 0f, scramble: Float = 0f, denoise: Float = 0f, vnorm: Float = 0f,
                 sib: Float = 0f, sibHz: Float = SIB_HZ, rebuild: Boolean = false, stops: Float = 0f, vowel: FloatArray = NO_VOWEL,
                 echo: Float = 0f, cords: Boolean = false, nasal: Float = 0f, soft: Float = 0f, lisp: Float = 0f, slush: Float = 0f) {
        val s = FloatArray(4) { clean(st.getOrElse(it) { 0f }, -MAX_SEMIS, MAX_SEMIS, 0f) }
        val d = FloatArray(4) { clean(db.getOrElse(it) { 0f }, -MAX_DB, MAX_DB, 0f) }
        val h = FloatArray(4) { clean(hz.getOrElse(it) { DEF_HZ[it] }, 100f, sampleRate * 0.4f, DEF_HZ[it]) }.also { it.sort() }
        for (i in 1 until 4) if (h[i] < h[i - 1] * 1.1f) h[i] = h[i - 1] * 1.1f   // keep anchors distinct (interpolation divides by their log ratio)
        cfg = Cfg(s, d, h, clean(sharp, 0f, 2f, 1f), clean(whisper, 0f, 1f, 0f), clean(mcadams, 0.5f, 1.5f, 1f), clean(morph, 0f, 1f, 0f),
            clean(scramble, 0f, 1f, 0f), clean(denoise, 0f, 1f, 0f), clean(vnorm, 0f, 1f, 0f),
            clean(sib, 0f, 1f, 0f), clean(sibHz, 2500f, 9000f, SIB_HZ), rebuild, clean(stops, 0f, 1f, 0f),
            if (vowel.all { it == 0f }) NO_VOWEL else FloatArray(10) { clean(vowel.getOrElse(it) { 0f }, -MAX_SEMIS, MAX_SEMIS, 0f) },
            clean(echo, 0f, 1f, 0f), cords, clean(nasal, 0f, 1f, 0f), clean(soft, 0f, 1f, 0f), clean(lisp, 0f, 1f, 0f), clean(slush, 0f, 1f, 0f))
    }

    /** Pitch of the voice in the next block, Hz (0 = none): for rebuild, cords, stops, soft and nasal. [was]: the pitch it still has, if a new tone is only made here. Audio thread */
    fun source(f0: Float, was: Float = f0) { srcF0 = f0; wasF0 = was }
    private var srcF0 = 0f; private var wasF0 = 0f
    /** Made when first needed: most voices never use it */
    private var made: VoiceRebuilder? = null
    val rebuilder: VoiceRebuilder get() = made ?: VoiceRebuilder(sampleRate, nFft, hop).also { it.seed(rng); made = it }

    /** Return to bypass and clear all state (called on stop / when voice changing restarts) */
    fun reset() {
        mode = Mode.BYPASS; total = 0L; nextEnd = 0L
        ring.fill(0f); acc.fill(0.0); qHead = 0; qLen = 0; extraDelay = 0; identityHeld = 0L
        envPrevOk = false; semitones = 0f; ltaN = 0; tracker.reset(); nzOk = false; fmN = 0; sibTop = -200.0; stopTop = -200.0; srcF0 = 0f; wasF0 = 0f; made?.reset()
        vowelTop = -200.0; vowelMid = -200.0; heldF0 = 0f; heldWas = 0f; held = 0; usual = 0.0; nose.fill(0.0); noseN.fill(0)
        for (b in recent + built) b.fill(0.0); for (l in least) l.fill(ECHO_MIN); echoP.fill(0.0); echoG.fill(1.0); echoTop.fill(-200.0); heard = 0
    }

    /** Process buf[off, off+len) in place; output has the same length as the input */
    fun process(buf: FloatArray, off: Int = 0, len: Int = buf.size - off) {
        if (len <= 0) return
        val c = cfg
        cur = c
        val identity = c.identity
        val st = c.st[0]
        if (mode == Mode.BYPASS) {
            if (identity) { record(buf, off, len); return }
            semitones = st
            activate()
            val y = runActive(buf, off, len, false)
            // fade from passthrough to the processed signal within one frame shift
            val n = minOf(hop, len)
            for (i in 0 until len) buf[off + i] = if (i < n) fin(buf[off + i]) * (1f - xf[i * hop / n]) + y[i] * xf[i * hop / n] else y[i]
            return
        }
        // ACTIVE
        semitones = if (identity) 0f else st
        if (!identity) { identityHeld = 0L; val y = runActive(buf, off, len, false); System.arraycopy(y, 0, buf, off, len); return }
        // semitones back to 0: find a quiet point to switch back to bypass
        if (quiet(buf, off, len)) { record(buf, off, len); toBypass(); return }
        val y = runActive(buf, off, len, true)
        identityHeld += len
        if (identityHeld >= sampleRate) {
            val n = minOf(hop, len)
            for (i in 0 until len) buf[off + i] = if (i < n) y[i] * (1f - xf[i * hop / n]) + fin(buf[off + i]) * xf[i * hop / n] else buf[off + i]
            toBypass()
        } else System.arraycopy(y, 0, buf, off, len)
    }

    // ---------------------------------------------------------------- internals

    private fun fin(v: Float) = if (v.isNaN() || v.isInfinite()) 0f else v

    private fun record(buf: FloatArray, off: Int, len: Int) {
        var p = (total and mask.toLong()).toInt()
        for (i in 0 until len) { val v = buf[off + i]; ring[p] = fin(v); p = (p + 1) and mask }
        total += len
    }

    private fun toBypass() {
        mode = Mode.BYPASS; acc.fill(0.0); qHead = 0; qLen = 0; extraDelay = 0; identityHeld = 0L; envPrevOk = false
    }

    /** Switch-in: recompute from the history the past frames overlapping the uncommitted output segment (their own commits are discarded, since that part was already played as passthrough) */
    private fun activate() {
        mode = Mode.ACTIVE; acc.fill(0.0); qHead = 0; qLen = 0; extraDelay = 0; identityHeld = 0L; envPrevOk = false
        for (j in primeFrames - 1 downTo 0) {
            val e = total - j.toLong() * hop
            computeFrame(e, false)
            shiftAcc(null)
        }
        nextEnd = total + hop
    }

    /** Only in the block right after the bypass → processing switch, the output segment starts latency earlier than now */
    private var yBuf = FloatArray(0)

    private fun runActive(buf: FloatArray, off: Int, len: Int, identity: Boolean): FloatArray {
        var i = 0
        while (i < len) {
            val need = (nextEnd - total).toInt()
            val take = minOf(need, len - i)
            record(buf, off + i, take)
            i += take
            if (total == nextEnd) {
                computeFrame(nextEnd, identity)
                shiftAcc(this)
                nextEnd += hop
            }
        }
        if (yBuf.size < len) yBuf = FloatArray(len)
        if (qLen < len) {
            // shortfall: block length is not an integer multiple of the frame shift. Pad zeros in front; the delay permanently grows by this much (no more shortfall afterwards)
            val miss = len - qLen
            underflows++; extraDelay += miss
            for (k in 0 until miss) yBuf[k] = 0f
            pop(yBuf, miss, qLen)
        } else pop(yBuf, 0, len)
        return yBuf
    }

    private fun pop(dst: FloatArray, at: Int, n: Int) {
        val cap = outQ.size
        for (k in 0 until n) { dst[at + k] = outQ[qHead]; qHead = (qHead + 1) % cap }
        qLen -= n
    }

    /** Commit the first frame shift of acc and shift left; discarded when sink is null (recomputing history frames) */
    private fun shiftAcc(sink: FormantEnvShifter?) {
        if (sink != null) {
            if (qLen + hop > outQ.size) growQ(qLen + hop)
            val cap = outQ.size
            var p = (qHead + qLen) % cap
            for (k in 0 until hop) {
                val v = (acc[k] / den[k]).toFloat()
                outQ[p] = if (v.isNaN()) 0f else v
                p = (p + 1) % cap
            }
            qLen += hop
        }
        System.arraycopy(acc, hop, acc, 0, nFft - hop)
        java.util.Arrays.fill(acc, nFft - hop, nFft, 0.0)
    }

    private fun growQ(need: Int) {
        var c = outQ.size; while (c < need) c = c shl 1
        val q = FloatArray(c)
        for (k in 0 until qLen) q[k] = outQ[(qHead + k) % outQ.size]
        outQ = q; qHead = 0
    }

    private fun quiet(buf: FloatArray, off: Int, len: Int): Boolean {
        for (i in 0 until len) if (abs(buf[off + i]) > QUIET) return false
        // the pending delayed segment (the latest latency samples of the input history) and the OLA accumulation must also be quiet
        val d = minOf(latencySamples.toLong(), total).toInt()
        var p = ((total - d) and mask.toLong()).toInt()
        for (k in 0 until d) { if (abs(ring[p]) > QUIET) return false; p = (p + 1) and mask }
        for (k in 0 until qLen) if (abs(outQ[(qHead + k) % outQ.size]) > QUIET) return false
        return true
    }

    /**
     * Settings (and tracked formants) → per-bin envelope sampling position; recomputed only when one of them changes.
     * Uniform shift: one ratio for all bins. Per-formant shifts: formant i at h_i is to appear at d_i = h_i·2^(st_i/12), so in
     * log-frequency the position is the straight line between the points (d_i, h_i), with constant ratios below F1 and above F4;
     * as both are ascending the envelope never folds.
     */
    private fun prepareWarp(c: Cfg) {
        if (c.tracked) tracker.hz.let { h ->
            if (warpCfg?.sameWarp(c) == true && (0..3).all { abs(h[it] / warpHz[it] - 1) < 0.01 }) return
            System.arraycopy(h, 0, warpHz, 0, 4)
        } else if (warpCfg?.sameWarp(c) == true) return
        warpCfg = c
        val lnS = DoubleArray(4) { ln(2.0.pow(c.st[it] / 12.0)) }
        if (c.tracked) for (i in 0 until 4) {
            warpTo[i] = warpHz[i] * exp(lnS[i])
            // vowel space: F1–F3 move toward where they usually are, so how far you open and front your vowels stops showing
            if (c.vnorm > 0f && i < 3 && fmN > 20) warpTo[i] *= exp(c.vnorm * (fmLn[i] - ln(warpHz[i])))
            if (c.vowelOn && i < 2 && fmN > 20) warpTo[i] *= exp(vowelShift(c.vowel, i) * LN2_12)
            if (i > 0) warpTo[i] = maxOf(warpTo[i], warpTo[i - 1] * 1.1)   // a formant pushed past its neighbour pushes it along
            lnS[i] = ln(warpTo[i] / warpHz[i])
        }
        val alpha = 2.0.pow(c.st[3] / 12.0)     // top formant governs the Nyquist taper
        val binHz = sampleRate.toDouble() / nFft
        val gLn = DoubleArray(4) { c.db[it] / 20.0 * 2.302585092994046 }
        for (k in 0 until nb) {
            // in bins: fmax = α·Nyquist = α·m
            val f = k * binHz
            // single vowels move F1 and F2 by their own amounts even when the sliders are all equal. shortcut: the vowel-space pull alone still
            // moves everything by F1's pull, as when it was measured (tools/anoneval); give it the per-formant path too once it is re-measured
            var shift = if (c.uniform && !c.vowelOn) lnS[0] else between(warpTo, lnS, f, false)
            if (alpha < 1.0) {
                val fmax = alpha * m; val lo = 0.7 * fmax
                if (k >= fmax) shift = 0.0
                else if (k > lo) shift = shift * (0.5 + 0.5 * cos(PI * (k - lo) / (fmax - lo)))
            }
            var pos = (k / exp(shift)).coerceIn(0.0, m.toDouble())
            // McAdams over 0..8 kHz (its usual 16 kHz definition, so α means the same as in the literature):
            // f_out = 8k·(f_src/8k)^α, i.e. the envelope is read at kRef·(pos/kRef)^(1/α); continuous and monotonic, 8 kHz up untouched
            if (c.mcadams != 1f && pos < mcRef) pos = mcRef * (pos / mcRef).pow(1.0 / c.mcadams)
            val i0 = minOf(pos.toInt(), m - 1)
            wI0[k] = i0; wFr[k] = pos - i0
            gainLn[k] = if (c.noGain) 0.0 else between(warpTo, gLn, f, true)
        }
    }

    /** Value at frequency [f]: [v] at [hz], flat outside, in between linear in log-frequency or ([round]) a raised cosine */
    private fun between(hz: DoubleArray, v: DoubleArray, f: Double, round: Boolean): Double {
        if (f <= hz[0]) return v[0]
        if (f >= hz[3]) return v[3]
        var i = 0
        while (f >= hz[i + 1]) i++
        val t = ln(f / hz[i]) / ln(hz[i + 1] / hz[i])
        return v[i] + (v[i + 1] - v[i]) * (if (round) 0.5 - 0.5 * cos(PI * t) else t)
    }

    /** Cepstral low-pass: keep orders 0..lifter (src → dst, may be the same array) */
    private fun lowpass(src: DoubleArray, dst: DoubleArray, lift: Int = lifter) {
        dct.transform(src, cep)
        java.util.Arrays.fill(cep, lift + 1, nb, 0.0)
        dct.transform(cep, dst)
        val g = 2.0 / m
        for (k in 0 until nb) dst[k] *= g
    }

    /**
     * Envelope detail for this frame: a true envelope can resolve formants up to cepstral order ≈ half the pitch period without
     * following the single harmonics, so low voices get more than [lifter] (which is safe up to 500 Hz). The period is the cepstral peak.
     */
    private fun pitchLifter(): Int {
        dct.transform(lm, cep)
        var best = 2 * lifter
        for (q in 2 * lifter..minOf(sampleRate / 60, m - 1)) if (cep[q] > cep[best]) best = q
        return (best / 2).coerceIn(lifter, lifterMax)
    }

    /** One frame ending at input position end, accumulated into acc (acc[0] aligned to end − nFft) */
    private fun computeFrame(end: Long, identity: Boolean) {
        val c = cur
        frames++
        var p = ((end - nFft) and mask.toLong()).toInt()
        if (identity) {
            for (i in 0 until nFft) { acc[i] += ring[p] * win2[i]; p = (p + 1) and mask }
            envPrevOk = false
            return
        }
        for (i in 0 until nFft) { fr[i] = ring[p] * win[i]; p = (p + 1) and mask }
        var ms = 0.0
        if (c.morph >= 0.005f) { for (i in 0 until nFft) ms += fr[i] * fr[i]; ms /= winPow }
        rfft.forward(fr, sRe, sIm)
        if (c.denoise >= 0.005f) denoise(c.denoise.toDouble())
        if (c.echo >= 0.005f) dry(c.echo.toDouble())
        if (c.fresh || c.nasal >= 0.005f || c.stops >= 0.005f || c.soft >= 0.005f) evenConsonants(c.stops.toDouble(), c.soft.toDouble(), c.up)
        if (c.tracked) {
            tracker.setExpected(c.hz); tracker.update(sRe, sIm, 1e-5 * winPow * m)   // about −50 dBFS
            if (c.vnorm > 0f || c.vowelOn || c.nasal > 0f) learnFormants()
        }
        prepareWarp(c)
        for (k in 0 until nb) lm[k] = ln(sqrt(sRe[k] * sRe[k] + sIm[k] * sIm[k]) + 1e-8)
        // below the pitch there is nothing, and that nothing would pull the envelope down at the first harmonic, which gets its strength from there
        if (c.cords && !c.rebuild && voiced) { val h = (heldWas / binHz0).roundToInt().coerceIn(1, m - 1); val v = maxOf(lm[h - 1], lm[h], lm[h + 1]); for (k in 0..h) lm[k] = maxOf(lm[k], v) }
        // true envelope
        val lift = if (lifterMax > lifter) pitchLifter() else lifter
        lowpass(lm, env, lift)
        repeat(iters) {
            for (k in 0 until nb) tmp[k] = if (lm[k] > env[k]) lm[k] else env[k]
            lowpass(tmp, env, lift)
        }
        if (smooth > 0.0) {
            if (envPrevOk) for (k in 0 until nb) env[k] = smooth * envPrev[k] + (1.0 - smooth) * env[k]
            System.arraycopy(env, 0, envPrev, 0, nb); envPrevOk = true
        }
        // rebuild: a shared sound shape takes the place of the speaker's own before anything is moved, so all that follows works on what isn't theirs
        if (c.rebuild) rebuilder.snap(env) else if (c.cords) rebuilder.own(env, if (voiced) heldWas else 0f, srcF0 > 0f)
        // Formant definition: scale the envelope's deviation from a smoother envelope (β > 1 sharper peaks, < 1 broader)
        var src = if (abs(c.sharp - 1f) < 0.01f) env else {
            lowpass(env, envS, maxOf(2, lifter / 4))
            val b = c.sharp.toDouble()
            for (k in 0 until nb) envS[k] += b * (env[k] - envS[k])
            envS
        }
        if (c.nasal >= 0.005f) { if (src === env) System.arraycopy(env, 0, envS, 0, nb); src = envS; evenNose(c.nasal.toDouble(), c.up) }
        val mw = if (c.morph >= 0.005f) morphWeight(c.morph, ms) else 0.0
        var mean = 0.0
        for (k in 0 until nb) {
            val i0 = wI0[k]; val f = wFr[k]
            var v = src[i0] + (src[i0 + 1] - src[i0]) * f
            if (!c.noGain) v += gainLn[k]
            // generic speaker: swap the speaker's average envelope (read at the same warped position) for the generic one
            if (mw > 0.0) v += mw * genW[k] * (genLn[k] - (lta[i0] + (lta[i0 + 1] - lta[i0]) * f))
            nenv[k] = v; mean += v - env[k]
        }
        mean /= nb   // centres the gain limit; the level itself is set by the energy below
        var ex = 0.0; var ey = 0.0
        for (k in 0 until nb) {
            val g = exp((nenv[k] - env[k] - mean).coerceIn(-GAIN_LIM, GAIN_LIM))
            val p2 = sRe[k] * sRe[k] + sIm[k] * sIm[k]
            ex += p2; ey += p2 * g * g
            tmp[k] = g
        }
        val fit = if (ey > 0.0) minOf(sqrt(ex / ey), MAKEUP * exp(maxOf(mean, 0.0))) else 1.0   // undoing the centring is not a boost
        for (k in 0 until nb) { val g = tmp[k] * fit; sRe[k] *= g; sIm[k] *= g }
        if (c.fresh) rebuilder.frame(nenv, if (c.cords && voiced) heldF0 else srcF0, c.whisper.toDouble(), winPow * m / 2, sRe, sIm) else {
            if (c.whisper >= 0.005f) whisper(c.whisper.toDouble(), mean)
            if (c.scramble >= 0.005f) scramble(c.scramble.toDouble(), mean)
        }
        // new noise in every frame, without a window: the overlapping frames add up to half of what the same wave would. What was rebuilt is noise already
        val up = if (c.fresh) 2 / VoiceRebuilder.NOISE_UP else 2.0
        if (c.sib >= 0.005f || c.soft >= 0.005f) sibilant(c.sib.toDouble(), c.soft.toDouble(), c.sibHz.toDouble(), up)
        val lisp = minOf(1f, c.lisp + c.slush).toDouble(); if (lisp >= 0.005) sibilant(lisp, lisp, c.sibHz.toDouble(), up, c.slush / (c.lisp + c.slush).toDouble())
        // the imaginary parts of DC and Nyquist must be 0
        sIm[0] = 0.0; sIm[m] = 0.0
        rfft.inverse(sRe, sIm, fr)
        for (i in 0 until nFft) acc[i] += fr[i] * win[i]
    }

    // ---------------------------------------------------------------- generic-speaker morph
    private val winPow = win2.sum()
    private val lta = DoubleArray(nb)
    private val envL = DoubleArray(nb)
    private var ltaN = 0
    private val binHz0 = sampleRate.toDouble() / nFft
    /** Generic long-term speech envelope (ln amplitude): −12 dB/oct below 150 Hz, flat to 500 Hz, −7.5 dB/oct above (≈ LTASS) */
    /** McAdams reference band edge in bins (8 kHz) */
    private val mcRef = minOf(8000.0 / binHz0, m.toDouble())
    private val genLn = DoubleArray(nb) { k ->
        val f = maxOf(k * binHz0, 20.0)
        val db = when { f < 150.0 -> -12.0 * ln(150.0 / f) / ln(2.0); f <= 500.0 -> 0.0; else -> -7.5 * ln(f / 500.0) / ln(2.0) }
        maxOf(db, -40.0) / 20.0 * 2.302585092994046
    }
    /** Morph only where speaker identity lives: full to 6 kHz, raised-cosine fade to 0 at 9 kHz (no hiss boost above) */
    private val genW = DoubleArray(nb) { k ->
        val f = k * binHz0
        when { f <= 6000.0 -> 1.0; f >= 9000.0 -> 0.0; else -> 0.5 + 0.5 * cos(PI * (f - 6000.0) / 3000.0) }
    }

    /** Update the speaker's long-term average envelope from voiced-level frames; returns the morph weight for this frame */
    private fun morphWeight(morph: Float, ms: Double): Double {
        if (ms > 1e-5) {   // above about −50 dBFS
            lowpass(env, envL, maxOf(4, lifter / 2))
            val a = if (ltaN < 200) 1.0 / (ltaN + 1) else 1.0 / 200   // running mean, then ~2 s memory
            if (ltaN == 0) System.arraycopy(envL, 0, lta, 0, nb) else for (k in 0 until nb) lta[k] += (envL[k] - lta[k]) * a
            ltaN++
        }
        return morph * minOf(1.0, ltaN / 100.0)   // fade in while the average is still forming
    }

    // ---------------------------------------------------------------- background sound and vowel space
    private val nz = DoubleArray(nb); private val psm = DoubleArray(nb); private val gPrev = DoubleArray(nb); private var nzOk = false

    /**
     * Background-sound removal: each bin's power is smoothed over ~3 frames, and the noise floor follows its low end (falls
     * within ~0.2 s, rises in ~5 s, so speech never becomes the floor; ×[NZ_BIAS] because that low end sits under the average
     * noise). Each bin keeps 1 − floor/power of its level, never less than −20·[a] dB, smoothed over frames. Takes away
     * steady sounds (fans, traffic, hum, room tone): they tell where you are and link recordings made in the same place.
     */
    private fun denoise(a: Double) {
        val gMin = Math.pow(10.0, -20.0 * a / 20.0)
        for (k in 0 until nb) {
            val p = sRe[k] * sRe[k] + sIm[k] * sIm[k] + 1e-20
            if (!nzOk) { psm[k] = p; nz[k] = p; gPrev[k] = 1.0 }
            psm[k] += (p - psm[k]) * 0.35
            nz[k] += (psm[k] - nz[k]) * (if (psm[k] < nz[k]) 0.05 else 0.002)
            val g = 0.6 * gPrev[k] + 0.4 * maxOf(gMin, 1.0 - NZ_BIAS * nz[k] / psm[k])
            gPrev[k] = g; sRe[k] *= g; sIm[k] *= g
        }
        nzOk = true
    }

    // ---------------------------------------------------------------- room echo
    /** What is left of a sound one frame later in rooms that need 0.2 to 1.7 s to fall silent (60 dB) */
    private val keep = doubleArrayOf(0.2, 0.35, 0.6, 1.0, 1.7).map { 10.0.pow(-6.0 * hop / sampleRate / it) }.toDoubleArray()
    /** Bands in which the room is learned (edges in Hz): soft furniture swallows high notes faster than low ones */
    private val echoEdge = doubleArrayOf(80.0, 450.0, 900.0, 1500.0, 2400.0, 3800.0, 6000.0, 11000.0).map { minOf(m, (it / binHz0).roundToInt()) }
    /** Power of the last 50 ms (they belong to the sound itself), what all before that has added up to in each of the rooms, and the smoothed power now */
    private val recent = Array(maxOf(1, sampleRate / 20 / hop)) { DoubleArray(nb) }; private var recentAt = 0
    private val built = Array(keep.size) { DoubleArray(nb) }; private val echoP = DoubleArray(nb); private val echoG = DoubleArray(nb) { 1.0 }
    /** Per room and band: the least there ever was next to [built], dB; per band: its loudest recent moment */
    private val least = Array(keep.size) { DoubleArray(echoEdge.size - 1) { ECHO_MIN } }; private val echoTop = DoubleArray(echoEdge.size - 1) { -200.0 }; private var heard = 0

    /**
     * Takes the room's echo away. However abruptly a voice stops, a room lets the sound fall only so fast: what is left then is what the past has built up. So the least
     * that is ever left, next to that build-up, is the room's own share. It is learned per band (falls quickly, rises slowly after the first seconds) for five speeds of falling; each gives
     * a lower limit of the echo, and the highest one counts. Whatever a bin holds beyond it is the voice; the rest is turned down, by up to 20·[a] dB.
     * In a dry place next to nothing is ever left, and nothing changes. The first 50 ms of reflections stay.
     */
    private fun dry(a: Double) {
        val old = recent[recentAt]; for (j in built.indices) { val b = built[j]; val r = keep[j]; for (k in 0 until nb) b[k] = b[k] * r + old[k] }
        for (k in 0 until nb) { val p = sRe[k] * sRe[k] + sIm[k] * sIm[k]; old[k] = p; echoP[k] += (p - echoP[k]) * 0.5 }
        recentAt = (recentAt + 1) % recent.size
        val gMin = 10.0.pow(-a); val rise = maxOf(1.0 / (20 + heard), 0.002)
        for (b in echoTop.indices) {
            val from = echoEdge[b]; val to = echoEdge[b + 1]
            var e = 1e-20; for (k in from until to) e += old[k]
            val db = 10 * kotlin.math.log10(e); echoTop[b] = maxOf(db, echoTop[b] - 0.05); if (b == 0 && db > echoTop[b] - 20) heard++
            java.util.Arrays.fill(tmp, from, to, 0.0)
            for (j in built.indices) {
                val r = built[j]; var s = 1e-20; for (k in from until to) s += r[k]
                val past = 10 * kotlin.math.log10(s)
                if (past + 10 * kotlin.math.log10(1 - keep[j]) > echoTop[b] - 20) { val d = (db - past).coerceAtLeast(ECHO_MIN) - least[j][b]; least[j][b] += d * (if (d < 0) 0.2 else rise) }
                // a held note is no echo: at most half of it is taken for one
                val c = minOf(10.0.pow((least[j][b] + ECHO_BIAS) / 10), 0.5 * (1 - keep[j])); for (k in from until to) tmp[k] = maxOf(tmp[k], c * r[k])
            }
            for (k in from until to) {
                val g = maxOf(gMin, sqrt(maxOf(0.0, 1.0 - tmp[k] / (echoP[k] + 1e-20))))
                echoG[k] += (g - echoG[k]) * (if (g > echoG[k]) 0.7 else 0.4); sRe[k] *= echoG[k]; sIm[k] *= echoG[k]
            }
        }
    }

    /** Running average and variance of F1–F3 (log Hz, ~2 s) from frames loud enough to be speech */
    private val fmLn = DoubleArray(3); private val fmVar = DoubleArray(3) { 0.1 }; private var fmN = 0; private var loud = false
    private fun learnFormants() {
        var e = 0.0; for (k in 0 until nb) e += sRe[k] * sRe[k] + sIm[k] * sIm[k]
        loud = e >= 1e-4 * winPow * m
        if (!loud) return   // ~−40 dBFS: pauses and consonants would drag the averages
        val a = if (fmN < 50) 1.0 / (fmN + 1) else 0.005
        for (i in 0 until 3) {
            val v = ln(tracker.hz[i]); val d = v - fmLn[i]
            if (fmN == 0) fmLn[i] = v else { fmLn[i] += d * a; fmVar[i] += (d * d - fmVar[i]) * a }
        }
        fmN++
    }

    /**
     * Single vowels: semitones for formant [f] (0 = F1, 1 = F2) in this frame, from the settings of the vowels it sounds like. The frame's
     * F1 / F2 are compared in the speaker's own vowel space (log Hz minus their average, divided by their spread, as in Lobanov's
     * normalisation), so a high or low voice finds its vowels in the same place. Between two vowels both count; far from all (a
     * consonant, a "schwa") almost nothing moves. Quiet frames are left alone.
     */
    private fun vowelShift(v: FloatArray, f: Int): Double {
        if (!loud) return 0.0
        val z1 = (ln(warpHz[0]) - fmLn[0]) / sqrt(maxOf(fmVar[0], 0.004)); val z2 = (ln(warpHz[1]) - fmLn[1]) / sqrt(maxOf(fmVar[1], 0.004))
        var sw = 0.0; var s = 0.0
        for (k in 0 until 5) {
            val d1 = z1 - VOWEL_Z[2 * k]; val d2 = z2 - VOWEL_Z[2 * k + 1]
            val w = exp(-(d1 * d1 + d2 * d2) / (2 * VOWEL_SD * VOWEL_SD)); sw += w; s += w * v[2 * k + f]
        }
        return s / (sw + 0.25)
    }

    /** Scramble band weight: 0 below 2 kHz, raised cosine to 1 at 3 kHz (speech stays intelligible below, the speaker-specific fine structure above goes) */
    private val scrW = DoubleArray(nb) { k ->
        val f = k * binHz0
        when { f <= 1000.0 -> 0.0; f >= 1800.0 -> 1.0; else -> 0.5 - 0.5 * cos(PI * (f - 1000.0) / 800.0) }
    }

    /**
     * Irreversible mode: above ~3 kHz, an equal-power share [w] of each bin is swapped for random-phase noise with the shaped
     * envelope's magnitude, band by band energy-matched. The original harmonics and phases there are gone, so no inverse
     * transform can bring them back; the envelope (what makes it sound like speech) stays.
     */
    private fun scramble(w: Double, mean: Double) {
        var es = 0.0; var en = 0.0
        for (k in 0 until nb) {
            if (scrW[k] == 0.0) { tmp[k] = 0.0; continue }
            es += (sRe[k] * sRe[k] + sIm[k] * sIm[k]) * scrW[k]
            val a = exp((nenv[k] - mean).coerceIn(-50.0, 50.0)); tmp[k] = a; en += a * a * scrW[k]
        }
        if (en <= 0.0 || es <= 0.0) return
        val g = sqrt(es / en)
        for (k in 0 until nb) {
            val b = scrW[k] * w; if (b == 0.0) continue
            rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
            val ph = (rng ushr 11) * (2.0 * PI / (1L shl 53))
            val dry = cos(b * PI / 2); val wet = sin(b * PI / 2) * g * tmp[k]
            sRe[k] = sRe[k] * dry + wet * cos(ph)
            sIm[k] = sIm[k] * dry + wet * sin(ph)
        }
    }

    // ---------------------------------------------------------------- standard s-sounds
    private var sibTop = -200.0
    private val sibW = DoubleArray(nb) { k -> val f = k * binHz0; when { f <= 1500.0 -> 0.0; f >= 2500.0 -> 1.0; else -> 0.5 - 0.5 * cos(PI * (f - 1500.0) / 1000.0) } }
    private fun hissShape(lo: Double, hi: Double, up: Double, down: Double) = DoubleArray(nb) { k ->
        val f = maxOf(k * binHz0, 20.0); val db = if (f < lo) -up * ln(lo / f) / ln(2.0) else if (f > hi) -down * ln(f / hi) / ln(2.0) else 0.0
        exp(maxOf(db, -40.0) / 20.0 * 2.302585092994046) }
    /** "s": full from 5 to 8.5 kHz; "sh": from 2.6 to 4.8 kHz; dB per octave beside that */
    private val sShape = hissShape(5000.0, 8500.0, 24.0, 12.0); private val shShape = hissShape(2600.0, 4800.0, 24.0, 10.0)
    /** "th": nearly flat; a sideways "s": from 2 to 4.2 kHz */
    private val thShape = hissShape(1400.0, 9000.0, 12.0, 12.0); private val sideShape = hissShape(2000.0, 4200.0, 24.0, 12.0)

    /**
     * Standard s-sounds: where your "s" has its energy is set by your teeth and tongue, and other voice changes leave it alone. In a loud frame whose energy is
     * mostly hiss above 3 kHz, the part above 1.5 kHz becomes new noise in the one shape all get, "s" or "sh" by the average frequency of the hiss. Same energy;
     * weak hisses (f, th) stay, they would turn into an "s". [z]: the same for the hiss of a voiced "z", where most of the energy is the voice underneath.
     * [side] >= 0: a lisp instead. 0 = tongue between the teeth, an "s" becomes a "th", 10 dB weaker, while "sh" stays as it is; 1 = the air goes past the sides of the tongue, wet and bubbling, in "sh" too.
     */
    private fun sibilant(a: Double, z: Double, split: Double, up: Double, side: Double = -1.0) {
        var all = 1e-20; var high = 0.0; var hf = 0.0; var part = 0.0
        for (k in 1 until nb) {
            val p = sRe[k] * sRe[k] + sIm[k] * sIm[k]; val f = k * binHz0; all += p; part += p * sibW[k]
            if (f in 3000.0..12000.0) high += p; if (f in 2000.0..12000.0) hf += p * f
        }
        val db = 10 * kotlin.math.log10(all / (winPow * m / 2)); sibTop = maxOf(db, sibTop - 0.05)
        val wz = if (voiced) z * ((high / (part + 1e-20) - 0.7) / 0.15).coerceIn(0.0, 1.0) * ((10 * kotlin.math.log10(high / all + 1e-20) + db - sibTop + 30) / 6).coerceIn(0.0, 1.0) else 0.0
        val w = maxOf(wz, a * ((high / all - 0.4) / 0.2).coerceIn(0.0, 1.0) * ((db - sibTop + 30) / 6).coerceIn(0.0, 1.0))
        if (w <= 0.0 || part <= 0.0) return
        var band = 1e-20; for (k in 1 until nb) { val f = k * binHz0; if (f in 2000.0..12000.0) band += sRe[k] * sRe[k] + sIm[k] * sIm[k] }
        val isS = hf / band >= split * if (side >= 0) 0.9 else 1.0
        if (side == 0.0 && !isS) return
        val t = if (side >= 0.5) sideShape else if (side >= 0) thShape else if (isS) sShape else shShape
        var en = 1e-20; for (k in 0 until nb) en += t[k] * t[k] * sibW[k]
        rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
        val g = up * sqrt(part / en) * if (side < 0) 1.0 else if (side < 0.5) 0.32 else 0.35 + 0.9 * ((rng ushr 11) * (1.0 / (1L shl 53)))
        for (k in 0 until nb) {
            val b = sibW[k] * w; if (b == 0.0) continue
            rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
            val ph = (rng ushr 11) * (2.0 * PI / (1L shl 53)); val dry = cos(b * PI / 2); val wet = sin(b * PI / 2) * g * t[k]
            sRe[k] = sRe[k] * dry + wet * cos(ph); sIm[k] = sIm[k] * dry + wet * sin(ph)
        }
    }

    // ---------------------------------------------------------------- standard consonants
    private var stopTop = -200.0; private var vowelTop = -200.0; private var vowelMid = -200.0
    /** Whether the frame has voice in it, and the last pitch of the full voice, for creak and for frames whose pitch the tracker lost ([held] = how many in a row) */
    private var voiced = false; private var heldF0 = 0f; private var heldWas = 0f; private var held = 0
    /** Upper part of the speaker's usual pitch (70 % lie below, ln Hz): what is 40 % lower is creak, slow and uneven pulses, not a low note */
    private var usual = 0.0
    /** How far the frame's level between 640 and 2800 Hz lies under the vowel beside it, dB: a vowel stays under 8 */
    private var dip = 0.0

    /**
     * How hard you say your consonants is a habit no change of pitch or resonances touches: their level moves 70 % of the way to one place for everybody.
     * Voiceless ones ([stops]: p, t, k, s, f) to [STOP_DB] below the loudest recent moment; all of them, because a "t" can't be told from the start of an "s" while it is spoken.
     * Voiced ones ([soft]: m, n, l, r, v, z) to [SOFT_DB] below the vowel beside them; they are voice whose level between 640 and 2800 Hz, where every vowel is strong,
     * has dropped by more than 8 dB. What is far quieter than either is background and stays.
     * Voice = the tracker's word, or, where it lost the pitch (creak, quick changes: one vowel frame in six), loud and dark for at most 0.4 s.
     */
    private fun evenConsonants(stops: Double, soft: Double, up: Double) {
        var e = 1e-20; var low = 0.0; var mid = 1e-20
        for (k in 1 until nb) { val p = sRe[k] * sRe[k] + sIm[k] * sIm[k]; val f = k * binHz0 / up; e += p; if (f < 1000) low += p; if (f > 640 && f < 2800) mid += p }
        val full = winPow * m / 2; val db = 10 * kotlin.math.log10(e / full); val mdb = 10 * kotlin.math.log10(mid / full)
        stopTop = maxOf(db, stopTop - 0.05); vowelTop = maxOf(db, vowelTop - 0.3); vowelMid = maxOf(mdb, vowelMid - 0.3)
        val dark = low > 0.7 * e && db > stopTop - 25
        if (srcF0 > 0f) { val l = ln(wasF0.toDouble()); if (usual == 0.0) usual = l; usual += if (l > usual) 0.007 else -0.003 }
        if (srcF0 > 0f && ln(wasF0 / 0.6) > usual) { heldF0 = srcF0; heldWas = wasF0; held = 0 } else if (dark) held++ else held = 0
        voiced = srcF0 > 0f || dark && held <= 40; dip = vowelMid - mdb
        val move = if (!voiced) stops * 0.7 * (stopTop - STOP_DB - db) else soft * ((dip - 8) / 6).coerceIn(0.0, 1.0) * 0.7 * (vowelTop - SOFT_DB - db)
        if (move == 0.0) return
        val g = exp(((db - stopTop + 34) / 6).coerceIn(0.0, 1.0) * move.coerceIn(-12.0, 6.0) / 20 * 2.302585092994046)
        for (k in 0 until nb) { sRe[k] *= g; sIm[k] *= g }
    }

    // ---------------------------------------------------------------- even nasality
    private val nose = DoubleArray(2); private val noseN = IntArray(2)
    /** 1 from [lo] to [hi], falling to 0 at two thirds of [lo] and at one and a half times [hi] */
    private fun hump(f: Double, lo: Double, hi: Double) = 0.5 + 0.5 * cos(PI * (ln(maxOf(lo / maxOf(f, 1.0), f / hi, 1.0)) / ln(1.5)).coerceAtMost(1.0))

    /**
     * How much of your voice goes through your nose shows in two places (the measures of Chen, 1997): the nose's own resonances near 250 and 950 Hz, next to the strength of F1.
     * Both are averaged over the vowels where no formant lies on them (~2 s of them), and the difference to the average of 26 speakers is taken off the envelope [envS].
     */
    private fun evenNose(a: Double, up: Double) {
        val f1 = tracker.hz[0]; val f2 = tracker.hz[1]
        fun at(hz: Double) = env[(hz / binHz0).roundToInt().coerceIn(0, m)]
        fun peak(lo: Double, hi: Double): Double { var v = -1e9; for (k in (lo * up / binHz0).roundToInt()..minOf(m, (hi * up / binHz0).roundToInt())) v = maxOf(v, env[k]); return v }
        fun learn(i: Int, v: Double) { nose[i] += (v - nose[i]) * maxOf(1.0 / ++noseN[i], 0.005) }
        if (loud && srcF0 > 0f && dip < 8) {
            if (f1 > 450 * up) learn(0, peak(200.0, 300.0) - at(f1))
            if (f2 > 1500 * up && f1 < 700 * up) learn(1, peak(850.0, 1100.0) - at(f1))
        }
        fun off(i: Int) = a * minOf(1.0, noseN[i] / 25.0) * (NOSE_LN[i] - nose[i]).coerceIn(-1.15, 1.15)   // at most 10 dB
        val lo = off(0); val hi = off(1) * ((f2 / up - 1200) / 300).coerceIn(0.0, 1.0)   // an "oh" has its F2 there
        for (k in 0 until minOf(nb, (1700 * up / binHz0).toInt())) { val f = k * binHz0 / up; envS[k] += lo * hump(f, 200.0, 300.0) + hi * hump(f, 850.0, 1100.0) }
    }

    /** Seeds the noise of [whisper] / [scramble] (irreversible mode passes a secret, so the noise can't be replayed) */
    fun seed(s: Long) { rng = if (s == 0L) 0x9E3779B97F4A7C15uL.toLong() else s; made?.seed(rng) }

    /**
     * Whisper: equal-power mix of the shaped frame with random-phase noise whose magnitude is the shaped envelope,
     * energy-matched to the frame (so loudness and formants stay, the voicing/pitch goes away).
     */
    private fun whisper(w: Double, mean: Double) {
        var es = 0.0; var en = 0.0
        for (k in 0 until nb) {
            es += sRe[k] * sRe[k] + sIm[k] * sIm[k]
            val a = exp((nenv[k] - mean).coerceIn(-50.0, 50.0)); tmp[k] = a; en += a * a
        }
        if (en <= 0.0 || es <= 0.0) return
        val g = sqrt(es / en)
        val dry = cos(w * PI / 2); val wet = sin(w * PI / 2) * g
        for (k in 0 until nb) {
            rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
            val ph = (rng ushr 11) * (2.0 * PI / (1L shl 53))
            sRe[k] = sRe[k] * dry + tmp[k] * wet * cos(ph)
            sIm[k] = sIm[k] * dry + tmp[k] * wet * sin(ph)
        }
    }
}
