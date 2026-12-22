package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain

/**
 * after-211: "post effects" for AI real-time voice changing: one more effect chain applied after the AI output (injection thread ext → fxBuf → FxChain).
 * No parameters of its own: borrows basic mode's voice parameters directly (st.fx, FxChain only, no pitch / PitchShifter) or the virtual sound card's rack parameters (st.fxCard).
 * Pure functions, no Android dependency, easy to unit test.
 */
object AiPostFx {
    const val NONE = 0
    /** Basic mode's voice (FxChain part, no pitch) */
    const val NORMAL = 1
    /** Virtual sound card */
    const val CARD = 2

    const val KEY = "ai_postfx"
    /** Source to return to when the floating window's "post" toggle is switched on (the last non-"none" source chosen) */
    const val KEY_LAST = "ai_postfx_last"

    fun sanitize(v: Int): Int = if (v in NONE..CARD) v else NONE
    fun sanitizeLast(v: Int): Int = if (v == NORMAL || v == CARD) v else NORMAL

    /**
     * Effect parameters sent to the injection thread in AI mode.
     * - None: neutral effect chain, P_OUT = AI volume gain (exactly the same as before this change)
     * - Basic voice: all FxChain parameters of st.fx, P_OUT = preset output + AI volume gain (basic mode's volume gain pitchGain is not added:
     *   that is the volume the basic mode page tunes for dry voice + PitchShifter output; AI output loudness is handled by the AI page's own volume gain, stacking both would compensate twice)
     * - Sound card: st.fxCard, P_OUT = rack output + AI volume gain
     * A wrong array length (should not happen in theory) is treated as "none". FxChain clamps P_OUT to ±24 dB internally.
     */
    fun compose(src: Int, aiGain: Float, fx: FloatArray, fxCard: FloatArray): FloatArray {
        val base = when (src) {
            NORMAL -> fx
            CARD -> fxCard
            else -> null
        }
        if (base == null || base.size != FxChain.N) return FxChain.neutral().also { it[FxChain.P_OUT] = aiGain }
        return base.copyOf().also { it[FxChain.P_OUT] += aiGain }
    }

    /** When the basic mode / sound card page changes parameters (editedMode = 1 / 2), whether the running AI voice changer should follow with an immediate setFx */
    fun follows(liveOn: Boolean, liveMode: Int, src: Int, editedMode: Int): Boolean =
        liveOn && liveMode == 0 && src != NONE && src == editedMode

    /** Whether the selected source's noise gate is on (same as FxChain: on only when threshold > -79 dB, -80 = off); "none" returns null */
    fun gateDb(src: Int, fx: FloatArray, fxCard: FloatArray): Float? {
        val p = when (src) { NORMAL -> fx; CARD -> fxCard; else -> return null }
        if (p.size != FxChain.N) return null
        val g = p[FxChain.P_GATE]
        return if (g > -79f) g else null
    }

    /** Floating window toggle: on → off; off → the last chosen source. Returns (new source, new last) */
    fun toggle(cur: Int, last: Int): Pair<Int, Int> =
        if (sanitize(cur) != NONE) NONE to sanitizeLast(cur) else sanitizeLast(last) to sanitizeLast(last)

    /** Floating window button: none → basic mode → virtual sound card → none, cycling */
    fun cycle(cur: Int): Int = when (sanitize(cur)) { NONE -> NORMAL; NORMAL -> CARD; else -> NONE }

    /** last after choosing a source: a non-"none" choice is remembered, choosing "none" keeps the old last */
    fun nextLast(src: Int, last: Int): Int = if (src == NORMAL || src == CARD) src else sanitizeLast(last)

    /** Labels for logs (not translated, logs are always Chinese) */
    fun logLabel(src: Int): String = when (src) { NORMAL -> "basic voice"; CARD -> "sound card"; NONE -> "none"; else -> "—" }
}
