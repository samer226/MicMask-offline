package com.taocrypt.micmask.inject

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Global output band limit, the very last stage of every mode (voice, AI, sound card, speech, soundboard):
 * 4th-order Butterworth high-pass ([FxChain.P_OUT_HP], ≤ 25 Hz = off) and 8th-order Butterworth low-pass
 * ([FxChain.P_OUT_LP], ≥ 19900 Hz = off), steep enough for a real phone-line band (300–3400 Hz), or with
 * [FxChain.P_OUT_CUT] a [BrickWall] that leaves nothing outside the band; the user's own notches ([FxChain.P_NOTCH]), removed
 * completely by the finer [BrickWall], which then also leaves nothing outside the band, whatever P_OUT_CUT says; and the mains hum
 * notches ([FxChain.P_HUM], see [HumNotch]; the basic voice changer also removes hum before its pitch shifter, which would move it).
 */
class OutFilter(private val sr: Int) {
    private class Bq { var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y } }
    private fun set(q: Bq, f: Float, Q: Double, high: Boolean) {
        val w = 2 * PI * f.coerceIn(10f, sr * 0.45f) / sr; val c = cos(w); val a = sin(w) / (2 * Q); val a0 = 1 + a
        val k = if (high) (1 + c) / 2 else (1 - c) / 2
        q.b0 = (k / a0).toFloat(); q.b1 = ((if (high) -(1 + c) else 1 - c) / a0).toFloat(); q.b2 = q.b0
        q.a1 = (-2 * c / a0).toFloat(); q.a2 = ((1 - a) / a0).toFloat()
    }

    private val hp = Array(2) { Bq() }
    private val lp = Array(4) { Bq() }
    @Volatile private var pending: FloatArray? = null
    private var hpOn = false; private var lpOn = false
    private var hpHz = 0f; private var lpHz = 0f

    /** Any thread; applied at the next [process] */
    fun set(params: FloatArray) { if (params.size > FxChain.P_OUT_LP) pending = floatArrayOf(params[FxChain.P_OUT_HP], params[FxChain.P_OUT_LP],
        params.getOrElse(FxChain.P_HUM) { 0f }, params.getOrElse(FxChain.P_OUT_CUT) { 0f }) + FloatArray(2 * FxChain.NOTCHES) { params.getOrElse(FxChain.P_NOTCH + it) { 0f } } }
    private val hum = HumNotch(sr); private var humOn = false
    private val coarse by lazy { BrickWall(sr) }; private val fine by lazy { BrickWall(sr, fine = true) }
    /** The brick wall in use, null = the Butterworth filters do the band; [cutOn] = there is a band whose edges it makes */
    private var wall: BrickWall? = null; private var cutOn = false; private var holes = emptyList<Pair<Float, Float>>()
    private val rnd = java.util.Random(); private var noise = 0f
    // Limiter in front of the brick wall: caps the band's level (mean square over 5 ms) at [LOUD], with 5 ms of look-ahead, held for 20 ms (no
    // ripple on steady tones) and released over 0.2 s. It may be as abrupt as it likes, the filter comes after it; but it must not hear what
    // lies outside the band: loud rumble there would shake the voice inside.
    private val ahead = FloatArray(AHEAD); private val sq = FloatArray(AHEAD); private var at = 0; private var sum = 0.0; private var ms = 0.0; private var hold = 0
    private val msRel = kotlin.math.exp(-1.0 / (0.2 * sr))
    private fun limit(x: Float): Float {
        val s = if (x.isNaN()) 0f else x.coerceIn(-1f, 1f); val y = ahead[at]; val e = band(s).let { it * it }
        sum = maxOf(0.0, sum + e - sq[at]); ahead[at] = s; sq[at] = e
        if (sum / AHEAD >= ms * 0.9999) { ms = maxOf(ms, sum / AHEAD); hold = 4 * AHEAD } else if (hold > 0) hold-- else ms *= msRel
        at = (at + 1) % AHEAD
        return if (ms > LOUD * LOUD) (y * LOUD / sqrt(ms)).toFloat() else y
    }

    private fun apply(hz: FloatArray) {
        val h = hz[0]; val l = hz[1]
        val newHp = h > 25f; val newLp = l < 19900f
        if (newHp && h != hpHz) { for (i in 0..1) set(hp[i], h, HP_Q[i], true) }
        if (newLp && l != lpHz) { for (i in 0..3) set(lp[i], l, LP_Q[i], false) }
        if (newHp && !hpOn) hp.forEach { it.z1 = 0f; it.z2 = 0f }
        if (newLp && !lpOn) lp.forEach { it.z1 = 0f; it.z2 = 0f }
        val newHoles = notches(hz.copyOfRange(4, hz.size)); val newCut = (hz[3] >= 0.5f || newHoles.isNotEmpty()) && (newHp || newLp)
        val w = if (newHoles.isNotEmpty()) fine else if (newCut) coarse else null
        if (w != null && (w !== wall || newCut != cutOn || newHoles != holes || h != hpHz || l != lpHz)) {
            val left = w.set(if (newCut && newHp) h else 0f, if (newCut && newLp) l else sr / 2f, fresh = w !== wall, newHoles)
            // uniform noise that comes out of what is left at 1.5 LSB RMS, see pcm16
            noise = if (left > 0) 1.5f / 32768f / HEADROOM * sqrt(12f * sr / 2 / left.toFloat()) else 0f
        }
        wall = w; cutOn = newCut; holes = newHoles
        hpOn = newHp; lpOn = newLp; hpHz = h; lpHz = l
        val newHum = hz[2] >= 0.5f; if (newHum && !humOn) hum.reset(); humOn = newHum
    }

    /** New session: the brick wall still holds the last moment of the previous one */
    fun reset() { wall?.reset(); ahead.fill(0f); sq.fill(0f); sum = 0.0; ms = 0.0 }

    /** The band's Butterworth filters */
    private fun band(x: Float): Float {
        var s = x
        if (hpOn) { s = hp[0].run(s); s = hp[1].run(s) }
        if (lpOn) { s = lp[0].run(s); s = lp[1].run(s); s = lp[2].run(s); s = lp[3].run(s) }
        return s
    }

    fun process(x: FloatArray, n: Int) {
        pending?.let { pending = null; apply(it) }
        if (humOn) hum.process(x, n)
        val w = wall
        if (w == null) { if (hpOn || lpOn) for (k in 0 until n) x[k] = band(x[k]); return }
        for (k in 0 until n) x[k] = limit(x[k]) + (rnd.nextFloat() - 0.5f) * noise
        w.process(x, n)
    }

    /**
     * Live output to 16 bit, after [process]. Never whole stretches of pure 0 (WeChat judges it as a recording anomaly): normally ±2 LSB of
     * random values stand in for 0, but those cover all frequencies, so with a brick wall on [process] adds noise in what is left instead.
     * Clipping here would put sound back outside the band and into the notches: hence [HEADROOM] and the limiter in front of the brick wall,
     * which only overdriven sound reaches (26 voices up to 100× too loud, five bands with notches: peak 0.98).
     */
    fun pcm16(y: Float): Int {
        if (wall != null) return Math.round(y * HEADROOM * 32767f).coerceIn(-32768, 32767)
        val v = (y * 32767f).toInt().coerceIn(-32768, 32767)
        return if (v == 0) rnd.nextInt(5) - 2 else v
    }

    /** A whole recording: same length, the filter's delay taken out, turned down as a whole only if it would clip */
    fun offline(x: FloatArray): FloatArray {
        pending?.let { pending = null; apply(it) }
        if (!humOn && !hpOn && !lpOn && wall == null) return x
        val d = wall?.let { it.delay + AHEAD } ?: 0
        val y = x.copyOf(x.size + d); process(y, y.size)
        var pk = 1f; for (v in y) pk = maxOf(pk, kotlin.math.abs(v))
        return FloatArray(x.size) { y[it + d] / pk }
    }

    companion object {
        private const val HEADROOM = 0.7f
        private const val LOUD = 0.42
        private const val AHEAD = 240
        private val HP_Q = doubleArrayOf(0.5412, 1.3066)
        private val LP_Q = doubleArrayOf(0.5098, 0.6013, 0.9000, 2.5629)
        /** name (tr key) → (high-pass Hz, low-pass Hz); first entry = off */
        val PROFILES = listOf("关" to (20f to 20000f), "电话（300–3400 Hz）" to (300f to 3400f),
            "窄带电话（300–3000 Hz）" to (300f to 3000f), "最窄（250–2600 Hz）" to (250f to 2600f),
            "700–1900 Hz" to (700f to 1900f), "800–1900 Hz" to (800f to 1900f), "700–1500 Hz" to (700f to 1500f),
            "1000–2000 Hz" to (1000f to 2000f), "1000–1800 Hz" to (1000f to 1800f), "1200–1800 Hz" to (1200f to 1800f),
            "800–1500 Hz" to (800f to 1500f), "800–1300 Hz" to (800f to 1300f), "850–1500 Hz" to (850f to 1500f), "850–1850 Hz" to (850f to 1850f))
        /** lowest, highest, lowest, highest … → the notches in use */
        fun notches(a: FloatArray): List<Pair<Float, Float>> = a.toList().chunked(2).filter { it.size == 2 && it[0] >= NOTCH_MIN && it[1] >= it[0] }.map { it[0] to it[1] }
        const val NOTCH_MIN = 20f
        /** As saved in Settings ("1100,1200,1400,1400"), damaged entries dropped */
        fun notches(saved: String?): List<Pair<Float, Float>> = notches(saved.orEmpty().split(',').mapNotNull { it.toFloatOrNull() }.toFloatArray()).take(FxChain.NOTCHES)
        /** Roughly how many Hz of the band the notches leave at full level */
        fun left(hp: Float, lp: Float, notches: List<Pair<Float, Float>>): Float =
            BrickWall.keep(if (hp > 25f) hp else 0f, if (lp < 19900f) lp else 24000f, notches, BrickWall.FINE_HZ / 2, 24000.0).sumOf { (a, b) -> maxOf(0.0, b - a - BrickWall.FINE_HZ) }.toFloat()
        /** Settings → the parameters of this filter, in any mode's array */
        fun put(a: FloatArray, hp: Float, lp: Float, hum: Boolean, cut: Boolean, notches: List<Pair<Float, Float>> = emptyList()) {
            a[FxChain.P_OUT_HP] = hp; a[FxChain.P_OUT_LP] = lp; a[FxChain.P_HUM] = if (hum) 1f else 0f; a[FxChain.P_OUT_CUT] = if (cut) 1f else 0f
            for (i in 0 until FxChain.NOTCHES) { val (lo, hi) = notches.getOrElse(i) { 0f to 0f }; a[FxChain.P_NOTCH + 2 * i] = lo; a[FxChain.P_NOTCH + 2 * i + 1] = hi } }
        /** As set in Settings, everything else neutral */
        fun saved(sp: android.content.SharedPreferences): FloatArray = FxChain.neutral().also {
            put(it, sp.getFloat("out_hp", 20f), sp.getFloat("out_lp", 20000f), sp.getBoolean("out_hum", false) || sp.getBoolean("max_priv", false), sp.getBoolean("out_cut", false), notches(sp.getString("out_notch", null))) }
    }
}
