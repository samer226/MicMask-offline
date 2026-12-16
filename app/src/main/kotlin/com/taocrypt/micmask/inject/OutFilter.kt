package com.taocrypt.micmask.inject

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Global output band limit, the very last stage of every mode (voice, AI, sound card, speech, soundboard):
 * 4th-order Butterworth high-pass ([FxChain.P_OUT_HP], ≤ 25 Hz = off) and 8th-order Butterworth low-pass
 * ([FxChain.P_OUT_LP], ≥ 19900 Hz = off), steep enough for a real phone-line band (300–3400 Hz), or with
 * [FxChain.P_OUT_CUT] a [BrickWall] that leaves nothing outside the band; and the mains hum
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
        params.getOrElse(FxChain.P_HUM) { 0f }, params.getOrElse(FxChain.P_OUT_CUT) { 0f }) }
    private val hum = HumNotch(sr); private var humOn = false
    private val wall by lazy { BrickWall(sr) }; private var cutOn = false
    private val rnd = java.util.Random(); private var noise = 0f

    private fun apply(hz: FloatArray) {
        val h = hz[0]; val l = hz[1]
        val newHp = h > 25f; val newLp = l < 19900f
        if (newHp && h != hpHz) { for (i in 0..1) set(hp[i], h, HP_Q[i], true) }
        if (newLp && l != lpHz) { for (i in 0..3) set(lp[i], l, LP_Q[i], false) }
        if (newHp && !hpOn) hp.forEach { it.z1 = 0f; it.z2 = 0f }
        if (newLp && !lpOn) lp.forEach { it.z1 = 0f; it.z2 = 0f }
        val newCut = hz[3] >= 0.5f && (newHp || newLp)
        if (newCut && (!cutOn || h != hpHz || l != lpHz)) {
            val lo = if (newHp) h else 0f; val hi = if (newLp) l else sr / 2f
            wall.set(lo, hi, fresh = !cutOn)
            // uniform noise that comes out of the band at 1.5 LSB RMS, see pcm16
            noise = 1.5f / 32768f / HEADROOM * sqrt(12f * sr / 2 / (hi - lo))
        }
        cutOn = newCut
        hpOn = newHp; lpOn = newLp; hpHz = h; lpHz = l
        val newHum = hz[2] >= 0.5f; if (newHum && !humOn) hum.reset(); humOn = newHum
    }

    /** New session: the brick wall still holds the last 37 ms of the previous one */
    fun reset() { if (cutOn) wall.reset() }

    fun process(x: FloatArray, n: Int) {
        pending?.let { pending = null; apply(it) }
        if (humOn) hum.process(x, n)
        if (cutOn) { for (k in 0 until n) x[k] = x[k].coerceIn(-1f, 1f) + (rnd.nextFloat() - 0.5f) * noise; wall.process(x, n); return }
        if (!hpOn && !lpOn) return
        for (k in 0 until n) {
            var s = x[k]
            if (hpOn) { s = hp[0].run(s); s = hp[1].run(s) }
            if (lpOn) { s = lp[0].run(s); s = lp[1].run(s); s = lp[2].run(s); s = lp[3].run(s) }
            x[k] = s
        }
    }

    /**
     * Live output to 16 bit, after [process]. Never whole stretches of pure 0 (WeChat judges it as a recording anomaly): normally ±2 LSB of
     * random values stand in for 0, but those cover all frequencies, so with everything outside the band removed [process] adds in-band noise instead.
     * shortcut: fixed headroom, as clipping would put sound outside the band again (a clipped tone rises by 4/π); a limiter in front of the filter if 3 dB ever matters.
     */
    fun pcm16(y: Float): Int {
        if (cutOn) return Math.round(y * HEADROOM * 32767f).coerceIn(-32768, 32767)
        val v = (y * 32767f).toInt().coerceIn(-32768, 32767)
        return if (v == 0) rnd.nextInt(5) - 2 else v
    }

    /** A whole recording: same length, the filter's delay taken out, turned down as a whole only if it would clip */
    fun offline(x: FloatArray): FloatArray {
        pending?.let { pending = null; apply(it) }
        if (!humOn && !hpOn && !lpOn) return x
        val d = if (cutOn) BrickWall.DELAY else 0
        val y = x.copyOf(x.size + d); process(y, y.size)
        var pk = 1f; for (v in y) pk = maxOf(pk, kotlin.math.abs(v))
        return FloatArray(x.size) { y[it + d] / pk }
    }

    companion object {
        private const val HEADROOM = 0.7f
        private val HP_Q = doubleArrayOf(0.5412, 1.3066)
        private val LP_Q = doubleArrayOf(0.5098, 0.6013, 0.9000, 2.5629)
        /** name (tr key) → (high-pass Hz, low-pass Hz); first entry = off */
        val PROFILES = listOf("关" to (20f to 20000f), "电话（300–3400 Hz）" to (300f to 3400f),
            "窄带电话（300–3000 Hz）" to (300f to 3000f), "最窄（250–2600 Hz）" to (250f to 2600f),
            "700–1900 Hz" to (700f to 1900f), "800–1900 Hz" to (800f to 1900f), "700–1500 Hz" to (700f to 1500f),
            "1000–2000 Hz" to (1000f to 2000f), "1000–1800 Hz" to (1000f to 1800f), "1200–1800 Hz" to (1200f to 1800f))
        /** Settings → the parameters of this filter, in any mode's array */
        fun put(a: FloatArray, hp: Float, lp: Float, hum: Boolean, cut: Boolean) {
            a[FxChain.P_OUT_HP] = hp; a[FxChain.P_OUT_LP] = lp; a[FxChain.P_HUM] = if (hum) 1f else 0f; a[FxChain.P_OUT_CUT] = if (cut) 1f else 0f }
        /** As set in Settings, everything else neutral */
        fun saved(sp: android.content.SharedPreferences): FloatArray = FxChain.neutral().also {
            put(it, sp.getFloat("out_hp", 20f), sp.getFloat("out_lp", 20000f), sp.getBoolean("out_hum", false) || sp.getBoolean("max_priv", false), sp.getBoolean("out_cut", false)) }
    }
}
