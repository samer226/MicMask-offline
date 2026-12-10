package com.taocrypt.micmask

/**
 * Decision state machine for the voiceprint gate (2.1.1-alpha.6, pure Kotlin, no Android dependency, unit-testable on the JVM).
 *
 *  - Score smoothing: the mean of the latest [smoothN] valid similarities (no further than [staleSamples] from this block);
 *  - Dual threshold + hysteresis: smoothed score ≥ [passThr] → judged as the owner (pass); smoothed score < [blockThr] → judged as someone else (attenuate);
 *    in between, the previous decision is kept. A single score ≥ passThr + [FAST_MARGIN] passes immediately (don't let smoothing slow the owner down as soon as they speak);
 *  - Hangover: within [holdSamples] (in audio time) after the last window judged as the owner, always pass, so sentence endings / breaths aren't attenuated;
 *  - Evidence expiry (no new score for a while, e.g. speaking again after a pause): clear the smoothing window and revert the decision to "pass"; better to let a bit of someone else's onset through than to eat the owner's words.
 * Positions are in samples (absolute positions in SpeakerGate's ring buffer). Threading: called only on the feature thread.
 */
class VpDecision(
    @Volatile var passThr: Float,
    @Volatile var blockThr: Float,
    private val holdSamples: Long,
    private val staleSamples: Long,
    private val smoothN: Int = 2,
) {
    companion object {
        /** When a single score exceeds the pass threshold by this much, skip smoothing and pass immediately */
        const val FAST_MARGIN = 0.05f
        /** Difference between the user threshold (pass) and the block threshold */
        const val HYST = 0.07f
        /** User slider value → (pass, block) */
        fun thresholds(user: Float): Pair<Float, Float> {
            val p = user.coerceIn(0.05f, 0.95f)
            return p to (p - HYST).coerceAtLeast(0.02f)
        }
    }

    enum class Verdict { PASS, HOLD, NO_EVIDENCE, BLOCK }

    private val posH = LongArray(smoothN.coerceAtLeast(1))
    private val simH = FloatArray(smoothN.coerceAtLeast(1))
    private var nH = 0
    /** true = currently judged as the owner (pass) */
    var passing = true; private set
    var holdUntil = -1L; private set
    /** Most recent smoothed score (NaN if none) */
    var smoothed = Float.NaN; private set
    private var lastPos = -1L

    fun reset() { nH = 0; passing = true; holdUntil = -1L; smoothed = Float.NaN; lastPos = -1L }

    /** Add one valid score ([end] = end position of that window); returns the smoothed score for this time */
    fun add(end: Long, sim: Float): Float {
        if (lastPos >= 0 && end - lastPos > staleSamples) { nH = 0; passing = true }
        // Drop expired history
        var k = 0
        for (i in 0 until nH) if (end - posH[i] <= staleSamples) { posH[k] = posH[i]; simH[k] = simH[i]; k++ }
        nH = k
        if (nH == posH.size) { System.arraycopy(posH, 1, posH, 0, nH - 1); System.arraycopy(simH, 1, simH, 0, nH - 1); nH-- }
        posH[nH] = end; simH[nH] = sim; nH++
        lastPos = end
        var s = 0f; for (i in 0 until nH) s += simH[i]
        smoothed = s / nH
        val pass = passThr; val block = blockThr
        if (smoothed >= pass || sim >= pass + FAST_MARGIN) passing = true
        else if (smoothed < block) passing = false
        // Windows still judged as the owner (including those held in the hysteresis zone) all extend the hangover: pass for holdSamples more, counted from the last owner window
        if (passing) holdUntil = maxOf(holdUntil, end + holdSamples)
        return smoothed
    }

    /** Decision for the block ending at [end] */
    fun decide(end: Long): Verdict {
        val fresh = lastPos >= 0 && end - lastPos <= staleSamples
        return when {
            !fresh -> if (end <= holdUntil) Verdict.HOLD else Verdict.NO_EVIDENCE
            passing -> Verdict.PASS
            end <= holdUntil -> Verdict.HOLD
            else -> Verdict.BLOCK
        }
    }
}

/**
 * Suggested pass threshold for the voiceprint gate (after-211, pure Kotlin, unit-testable).
 *
 * Background (kadun-0000): the user set the pass threshold to 0.7 while the owner's similarity on the real-time chain was only 0.4–0.6, so the owner's voice was attenuated for 165 blocks in one night.
 * So a suggested value is given from "the similarity measured while the owner speaks after enrollment" (collected by [VpCalib]):
 *   suggested pass threshold = the [PCT_PERMILLE]‰ percentile (P10) of the owner's similarity − margin [MARGIN], rounded down to the slider step [STEP], clamped to [LO]–[HI].
 *  - A low percentile rather than the mean: the owner's occasional low scores must also pass; the decision is two-step smoothing + block threshold (pass − 0.07), so at P10 − 0.05
 *    the owner is attenuated only when two consecutive scores are both below P10 − 0.12;
 *  - Lower limit [LO]=0.25 (block 0.18): any lower basically can't stop other people (on MT6896 others reach up to 0.46); at the limit the UI suggests re-enrolling;
 *  - Upper limit [HI]=0.70: the slider maximum;
 *  - At least [MIN_SAMPLES] valid scores are needed before giving a suggestion. Suggest only; never automatically change the user's threshold (one-tap adopt in the UI).
 */
object VpSuggest {
    const val MIN_SAMPLES = 20
    const val MAX_SAMPLES = 120
    const val PCT_PERMILLE = 100
    const val MARGIN = 0.05f
    const val LO = 0.25f
    const val HI = 0.70f
    const val STEP = 0.05f

    /** [clamp]: -1 hit the lower limit, 1 hit the upper limit, 0 not clamped */
    data class Result(val thr: Float, val low: Float, val median: Float, val n: Int, val clamp: Int)

    fun percentile(sorted: List<Float>, permille: Int): Float {
        require(sorted.isNotEmpty())
        val i = ((sorted.size - 1) * permille.toLong() / 1000).toInt().coerceIn(0, sorted.size - 1)
        return sorted[i]
    }

    fun suggest(sims: List<Float>): Result? {
        val v = sims.filter { it.isFinite() }.sorted()
        if (v.size < MIN_SAMPLES) return null
        val low = percentile(v, PCT_PERMILLE)
        val med = percentile(v, 500)
        val raw = low - MARGIN
        // Round down to the slider step (0.05): better slightly low than higher than computed; +1e-4 keeps floating point from turning 0.35 into 0.3499
        val stepped = Math.floor((raw + 1e-4) / STEP).toFloat() * STEP
        val clamp = when { stepped < LO -> -1; stepped > HI -> 1; else -> 0 }
        val thr = (Math.round(stepped.coerceIn(LO, HI) * 100f) / 100f)
        return Result(thr, low, med, v.size, clamp)
    }
}

/**
 * Collects the measured similarity of the current voiceprint (one copy in the shell process, kept across engine rebuilds; after-211). [key] = fingerprint of the voiceprint embedding; if the voiceprint changes (re-enrolled), clear and start over;
 * keep only the first [cap] valid scores after the voiceprint change (the period right after enrollment is assumed to be the owner speaking). Thread-safe.
 */
class VpCalib(private val cap: Int = VpSuggest.MAX_SAMPLES) {
    private var key = 0
    private var have = false
    private val sims = ArrayList<Float>()

    /** Record one score; returns the count after recording (returns 0 if not recorded, also 0 when full) */
    @Synchronized fun note(k: Int, sim: Float): Int {
        if (!have || k != key) { key = k; have = true; sims.clear() }
        if (!sim.isFinite() || sims.size >= cap) return 0
        sims += sim
        return sims.size
    }

    @Synchronized fun snapshot(k: Int): List<Float> = if (have && k == key) sims.toList() else emptyList()

    companion object {
        /** Voiceprint fingerprint: hash of the embedding quantized at 1e-4 (the app and the shell each normalize it separately, so the last digit may differ) */
        fun keyOf(emb: FloatArray): Int {
            var h = 17
            for (x in emb) h = h * 31 + Math.round(x * 10000f)
            return h
        }
    }
}
