package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F
import micmask.core.PitchTracker
import kotlin.math.pow

/**
 * Find my best mask (Basic page): plays the last recording through [TRIES] variations of the current basic voice and keeps the
 * one the speaker recogniser links least to the real voice. Each try counts at its worse of two: the changed voice as it is, and
 * after an informed attacker ran the exact inverse settings over it ([undo]); so a mask that only works until someone reverses it loses.
 * Irreversible is on in every try. The scoring itself (CAM++ embeddings) is the caller's: this file needs no model.
 */
object MaskFinder {
    const val TRIES = 24
    const val SR = 48000
    /** Recording length used: bounds the time a search takes */
    const val MAX_S = 20

    /**
     * Basic voice changing of [dry] (48 kHz) with the settings [p] and pitch shift [semis], the way the live loop does it:
     * voice shaper, pitch shifter, effects. [shape] = other settings for the voice shaper. [own] = the seed of the contact whose voice it is. [onBlock] gets, per 10 ms block, where F1–F4 are to be expected and how far it got (0..1).
     */
    fun render(dry: FloatArray, p: FloatArray, semis: Float, seed: Long, shape: FloatArray = p, own: Long? = null, onBlock: (FloatArray, Float) -> Unit = { _, _ -> }): FloatArray {
        val shaper = VoiceShaper(SR, seed).also { it.set(shape, own) }
        val ratio = 2.0.pow(semis / 12.0).toFloat()
        val fx = FxChain(SR).also { it.set(p) }
        val out = FloatArray(dry.size); val hop = SR / 100; val buf = FloatArray(hop)
        var sh: PitchShifter? = null
        var i = 0
        while (i < dry.size) {
            val n = minOf(hop, dry.size - i)
            for (k in 0 until hop) buf[k] = if (k < n) dry[i + k] else 0f
            shaper.begin(buf, hop, semis)
            if (sh == null) sh = PitchShifter(SR, shaper.grainMs)
            if (shaper.shifts(ratio)) for (k in 0 until hop) buf[k] = sh.process(buf[k], shaper.ratio(ratio))
            shaper.process(buf, hop)
            fx.process(buf, hop)
            System.arraycopy(buf, 0, out, i, n)
            i += n
            onBlock(shaper.formantHz, i.toFloat() / dry.size)
        }
        fx.release()
        return out
    }

    /** Inverse settings an informed attacker would use; [srcHz] = the suspect's real average pitch. What it cannot know
     *  (per-session random draws, the irreversible mode's secret per-phrase changes, whisper) stays as it is */
    fun undo(p: FloatArray, semis: Float, srcHz: Float): Pair<FloatArray, Float> {
        val q = FxChain.neutral()
        q[F.P_FMT_KEEP] = p[F.P_FMT_KEEP]
        q[F.P_FORMANT] = -p[F.P_FORMANT]
        for (i in listOf(F.P_F1, F.P_F2, F.P_F3, F.P_F4)) q[i] = -p[i]
        q[F.P_MCADAMS] = 1f / p[F.P_MCADAMS]
        // pitch back: a mapped average goes back to the suspect's own; a plain shift is undone (the emotion pitch too)
        if (p[F.P_F0_MAP] > 0f || p[F.P_VOICE_SLOTS] >= 0.5f) { q[F.P_F0_MAP] = 1f; q[F.P_F0_TGT] = srcHz; return q to 0f }
        return q to -(semis + p[F.P_EXPR_PITCH])
    }

    /** Median pitch of the voiced parts of [x] (48 kHz), 0 = too little voice */
    fun medianHz(x: FloatArray): Float {
        val t = PitchTracker(SR); val f = ArrayList<Float>(); val hop = SR / 100; var i = 0
        while (i + hop <= x.size) { t.push(x, i, hop); if (t.voiced) f.add(t.f0); i += hop }
        return if (f.size < 5) 0f else f.sorted()[f.size / 2]
    }

    /**
     * [TRIES] masks around [p]: the first is [p] itself, the others move the average pitch (within 5 semitones of [srcHz]),
     * the resonances (biased down: lower resonances hid voices best in tools/anoneval) and the McAdams warp. Irreversible is on in all.
     */
    fun variations(p: FloatArray, srcHz: Float, rnd: java.util.Random): List<FloatArray> = List(TRIES) { k ->
        val q = FxSpec.sanitize(p)
        q[F.P_IRREV] = maxOf(q[F.P_IRREV], 1f)
        if (k > 0) {
            q[F.P_F0_MAP] = 1f
            q[F.P_F0_TGT] = (if (srcHz > 0f) srcHz else q[F.P_F0_TGT]) * 2f.pow((rnd.nextFloat() * 10f - 5f) / 12f)
            q[F.P_FORMANT] = p[F.P_FORMANT] + rnd.nextFloat() * 4f - 2.5f
            q[F.P_MCADAMS] = p[F.P_MCADAMS] + rnd.nextFloat() * 0.3f - 0.1f
        }
        FxSpec.sanitize(q)
    }

    /** The try with the lowest [score] (similarity to the real voice; null = not measurable) and that score; null when [cancelled] or none counted */
    fun best(n: Int, cancelled: () -> Boolean, score: (Int) -> Float?): Pair<Int, Float>? {
        var bi = -1; var bs = Float.MAX_VALUE
        for (i in 0 until n) {
            if (cancelled()) return null
            val s = score(i) ?: continue
            if (s < bs) { bs = s; bi = i }
        }
        return if (bi < 0) null else bi to bs
    }
}
