package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain
import kotlin.math.abs

/**
 * Mixer "Reverb" = voice echo (delayed echo), not reverberation.
 *
 * test20: Reverb became a separate echo unit in the injected process ([com.taocrypt.micmask.inject.EchoUnit] / EchoRack) and no longer writes FxChain echo parameters;
 * the FxChain echo the user tunes on the sound card / normal page (P_ECHO / P_ECHO_MS / P_ECHO_FB) and Reverb do not overwrite each other.
 * Switch / amount / position / "Monitor too" are all mixer parameters (ConsoleMix.P_ECHO_*, Prefs mix_cfg), delivered with the mixer.
 *
 * The mapping curve follows test19: "Echo amount" 0..1 (0–100 % in the UI, default [DEFAULT]) → wet [WET_MIN]..[WET_MAX], feedback [FB_MIN]..[FB_MAX];
 * since test20 the delay is mapped from the amount too: linear [MS_MIN]..[MS_MAX] (test19 reused the effects page delay, 180 ms when out of range; the separate unit has no effects page delay to reuse, judgment).
 * Pure rules, no Android API and no tr() calls (JVM unit test ConsoleEchoTest).
 */
object ConsoleEcho {
    /** test19 stored the amount here; since test20 the amount is in ConsoleMix.P_ECHO_AMT and this key is read only once during migration */
    const val AMT_KEY = "cm_echo_amt"
    /** marker that the test20 migration has been done */
    const val MIG_KEY = "cm_echo_mig20"
    const val DEFAULT = 0.5f
    const val MS_MIN = 120f
    const val MS_MAX = 250f
    const val WET_MIN = 0.08f
    const val WET_MAX = 0.6f
    const val FB_MIN = 0.1f
    const val FB_MAX = 0.65f
    /** wet below this counts as off (used by migration to identify the test19 state) */
    const val ON_EPS = 0.005f

    fun amt(raw: Float): Float = if (raw.isNaN()) DEFAULT else raw.coerceIn(0f, 1f)
    /** amount → wet (a little remains even at amount 0, so it is audible when on; none only when off) */
    fun wet(a: Float): Float = WET_MIN + (WET_MAX - WET_MIN) * amt(a)
    fun fb(a: Float): Float = (FB_MIN + (FB_MAX - FB_MIN) * amt(a)).coerceAtMost(0.85f)
    /** amount → delay ms (120..250) */
    fun ms(a: Float): Float = MS_MIN + (MS_MAX - MS_MIN) * amt(a)
    fun pct(a: Float): Int = Math.round(amt(a) * 100f)
    /** − / + steps of 5 % */
    fun step(a: Float, k: Int): Float = amt(Math.round(amt(a) * 20f + k) / 20f)

    /**
     * test20 migration result: [echoOn] whether to turn on the new Reverb unit; [fx] / [fxCard] effect parameters after restoring (null = this page was not changed by test19 Reverb, leave it).
     */
    class Mig(val echoOn: Boolean, val amt: Float, val fx: List<Float>?, val fxCard: List<Float>?)

    /**
     * Whether this page's FxChain echo was written by test19 Reverb: wet = wet(amount) and feedback = fb(amount) (test19 rewrote both from the current amount on every amount change),
     * delay within 120–250 ms. If the user later changed the echo on the effects page (values no longer match) → treat as the user's own echo, leave it, and do not count Reverb as on (inferred criterion).
     */
    fun byT19(fx: List<Float>, a: Float): Boolean {
        val e = fx.getOrNull(FxChain.P_ECHO) ?: return false
        val f = fx.getOrNull(FxChain.P_ECHO_FB) ?: return false
        val m = fx.getOrNull(FxChain.P_ECHO_MS) ?: return false
        return e > ON_EPS && abs(e - wet(a)) < 1e-4f && abs(f - fb(a)) < 1e-4f && m in MS_MIN..MS_MAX
    }

    /**
     * Restore the echo parameters test19 wrote into FxChain: if there is a record ([prev] = wet / feedback / delay before Reverb was turned on) use it, otherwise set wet and feedback to 0.
     * test19 kept no record from before enabling, so in practice they are always set to 0; delay cannot be 0 (FxChain range 60–600 ms), and it is inaudible at wet 0, so the old value is kept.
     */
    fun restore(fx: List<Float>, prev: Triple<Float, Float, Float>? = null): List<Float> = fx.toMutableList().also {
        if (prev != null) { it[FxChain.P_ECHO] = prev.first; it[FxChain.P_ECHO_FB] = prev.second; it[FxChain.P_ECHO_MS] = prev.third }
        else { it[FxChain.P_ECHO] = 0f; it[FxChain.P_ECHO_FB] = 0f }
    }

    /** old settings migration (once only): if the echo on either of the two pages was written by test19 Reverb → new unit on, amount unchanged, and restore that page */
    fun migrate(rawAmt: Float, fx: List<Float>, fxCard: List<Float>): Mig {
        val a = amt(rawAmt)
        val n = byT19(fx, a); val c = byT19(fxCard, a)
        return Mig(n || c, a, if (n) restore(fx) else null, if (c) restore(fxCard) else null)
    }
}
