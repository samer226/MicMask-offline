package micmask.core

/**
 * Unvoiced-segment protection (RVC's protect), for realtime voice changing; same convention as step 6 of [RvcPipeline]:
 *   w = (f0 > 0) ? 1 : protect; feat = retrieved feature · w + original feature · (1 - w)
 * Only meaningful when retrieval is on (index_rate > 0) and protect < 0.5: for unvoiced / consonant / breathy frames the retrieved features are used less,
 * reducing articulation being "smeared" by retrieval and breath sounds being sung as pitch. protect = 0.5 means off (RVC's original convention).
 */
object Protect {
    /**
     * Modifies [phone] in place ([t] frames × [ed] dims; frame i takes frame fOff+i of [feats0], the same way phone does).
     * [f0] corresponds to phone frame by frame (in realtime it is f0All[i+1]). Returns the number of protected (mixed) frames.
     */
    fun apply(phone: FloatArray, ed: Int, t: Int, feats0: Array<FloatArray>, fOff: Int, f0: FloatArray, protect: Float): Int {
        if (feats0.isEmpty()) return 0
        val w = protect.coerceIn(0f, 0.5f)
        var n = 0
        for (i in 0 until t) {
            if (f0[i] > 0f) continue
            val b = feats0[minOf(fOff + i, feats0.size - 1)]
            val o = i * ed
            val m = minOf(ed, b.size)
            for (j in 0 until m) phone[o + j] = phone[o + j] * w + b[j] * (1f - w)
            n++
        }
        return n
    }

    /**
     * Same as [apply], but the original features [raw] are, like [phone], a flat array of [t] frames × [ed] dims (since PR #3 realtime HuBERT outputs aligned flat features directly).
     * Returns the number of protected (mixed) frames.
     */
    fun applyFlat(phone: FloatArray, raw: FloatArray, ed: Int, t: Int, f0: FloatArray, protect: Float): Int {
        val w = protect.coerceIn(0f, 0.5f)
        var n = 0
        for (i in 0 until minOf(t, f0.size)) {
            if (f0[i] > 0f) continue
            val o = i * ed
            if (o + ed > phone.size || o + ed > raw.size) break
            for (j in 0 until ed) phone[o + j] = phone[o + j] * w + raw[o + j] * (1f - w)
            n++
        }
        return n
    }
}
