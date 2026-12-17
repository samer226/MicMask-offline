package micmask.core

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pitch habits (anonymity): learns the speaker's running average pitch and spread, then remaps pitch to a target average
 * and spread, so the pitch level and melody stop giving the speaker away. Pitches are semitones re 100 Hz ([st]).
 * [rate] = learning step of the spread per 10 ms of voiced pitch (0.004 → about 2.5 s memory); [step] = settled step of the median (st);
 * [seeds] = how many first values the median is exact for: a slow [step] needs many, it hardly recovers from a bad start. Not thread-safe.
 */
class F0Habits(private val rate: Float = 0.004f, private val step: Float = MED_STEP, private val seeds: Int = SEED) {
    private var mu = Float.NaN
    private var v = 0f
    private var n = 0

    fun reset() { mu = Float.NaN; v = 0f; n = 0 }

    /** The running median learned so far (st re 100 Hz), NaN before the first value */
    val median: Float get() = mu

    /**
     * Learns from one voiced pitch. The "average" is a running median: a pitch tracker's octave errors (±12 st) dragged a
     * running mean 2–5 st off on real speech (LibriSpeech, the basic-mode tracker), a median does not move. It starts as the
     * exact median of the first [seeds] values, then moves in steps that shrink to [MED_STEP].
     * The spread is the mean square distance with each distance capped at [OUTLIER] st, for the same reason.
     */
    fun learn(st: Float) {
        // the first [seeds] values: the plain median of what came so far (one octave error at the start no longer sets it)
        if (n < seeds) { seed[n++] = st; mu = seed.copyOf(n).also { it.sort() }[n / 2]; if (n == 1) v = 4f; return }
        val d = st - mu
        mu += kotlin.math.sign(d) * minOf(kotlin.math.abs(d), maxOf(step, 2f / ++n))
        val c = d.coerceIn(-OUTLIER, OUTLIER); v += (c * c - v) * rate
    }
    private val seed = FloatArray(seeds)

    /** Offset (st) that moves the average to [tgtSt]; [shift] = the pitch shift the caller applies afterwards.
     *  ±18 st: a deep male voice (~90 Hz) has to travel 15–17 st to reach a female 210–240 Hz */
    fun mean(amount: Float, tgtSt: Float, shift: Float): Float =
        if (mu.isNaN()) 0f else amount * (tgtSt - mu - shift).coerceIn(-18f, 18f)

    /** Offset (st) that rescales [st]'s distance from the average to the target [spread] (st) */
    fun spread(st: Float, amount: Float, spread: Float): Float {
        if (mu.isNaN()) return 0f
        val sd = sqrt(v).coerceAtLeast(0.3f)
        return (amount * ((spread / sd).coerceIn(0.25f, 4f) - 1f) * (st - mu)).coerceIn(-12f, 12f)
    }

    /**
     * Remaps the voiced frames of [f0] (Hz, 0 = unvoiced) in place. Learns only from the last [fresh] frames:
     * the earlier ones were already seen in the previous, overlapping block.
     */
    fun map(f0: FloatArray, fresh: Int, amount: Float, tgtHz: Float, spread: Float, shift: Float) {
        if (amount <= 0f) return
        for (i in maxOf(0, f0.size - fresh) until f0.size) if (f0[i] > 0f) learn(st(f0[i]))
        if (mu.isNaN()) return
        val m = mean(amount, st(tgtHz), shift)
        for (i in f0.indices) if (f0[i] > 0f) f0[i] *= 2f.pow((m + spread(st(f0[i]), amount, spread)) / 12f)
    }

    companion object {
        const val OUTLIER = 6f
        const val SEED = 15
        /** Median step per voiced value once settled (st): follows a real 9 st change of voice (an excited start of a call) in ~1.5 s of voice */
        const val MED_STEP = 0.06f
        fun st(hz: Float): Float = (12.0 * ln(hz / 100.0) / ln(2.0)).toFloat()
    }
}
