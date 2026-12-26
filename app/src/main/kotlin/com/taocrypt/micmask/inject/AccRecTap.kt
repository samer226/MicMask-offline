package com.taocrypt.micmask.inject

/**
 * test15: tap that returns audio for the overlay recording's "Mix in backing track" (injector process, written once per block by the live voice main loop; the app starts, pulls and stops it via TX_MIX op 6/7/8).
 *
 * Write (audio thread): this block's real mic (when [withMic]; raw mic before the effect chain, already zeroed by mic mute) + this block's backing track (console backing channel fader / mute × backing send level,
 * without the bus fader). Both are written block by block into their own ring buffers with always equal sample counts, so the two segments the app pulls at once are naturally aligned sample by sample.
 *
 * Alignment: the backing track first goes through a delay line, written [delayS] samples late —— the user sings when they 'hear the backing', and the voice then passes capture block + mic backlog + capture hardware before reaching the main loop,
 * imported backing also adds the monitor queue (time from main loop to earphones). The delay is estimated by the Binder-side control thread (inferred, not calibrated on a real device), followed only on changes ≥ 20 ms (1-block cross-fade at the jump).
 * When only the backing is wanted (real mic not recorded) and the app records the voice itself, the two have no common clock, so the delay is fixed at 0.
 *
 * Leak guard: while on, after [maxMs] (requested by the app, ≤ 6 min) or if nobody pulls within [IDLE_MS] → turn off automatically and record the reason; while off [write] returns at once.
 * Pure Kotlin (clock passed in by the caller), run directly by JVM unit tests.
 */
class AccRecTap(private val sr: Int = 48000, capMs: Int = 2000, maxDelayMs: Int = 1000, private val maxBlock: Int = 4800) {
    companion object {
        const val IDLE_MS = 3000L
        const val MAX_MS = 6 * 60_000L
        /** Delay changes smaller than this (ms) are not followed */
        const val FOLLOW_MS = 20
        const val STOP_NONE = 0; const val STOP_APP = 1; const val STOP_DEADLINE = 2; const val STOP_IDLE = 3
    }

    private val cap = sr * capMs / 1000
    private val micRing = ShortRing(cap)
    private val accRing = ShortRing(cap)
    private val dlen = sr * maxDelayMs / 1000 + maxBlock
    private val dl = FloatArray(dlen)
    private var dw = 0
    private var curD = 0
    private val micBlk = ShortArray(maxBlock)
    private val accBlk = ShortArray(maxBlock)

    @Volatile var on = false; private set
    @Volatile var withMic = false; private set
    @Volatile var stopReason = STOP_NONE; private set
    @Volatile private var deadline = 0L
    @Volatile private var lastPull = 0L
    /** Backing delay actually in use (samples) */
    @Volatile var appliedDelay = 0; private set

    @Synchronized fun start(maxMs: Long, mic: Boolean, nowMs: Long) {
        micRing.clear(); accRing.clear()
        java.util.Arrays.fill(dl, 0f); dw = 0; curD = -1
        withMic = mic
        deadline = nowMs + maxMs.coerceIn(1000L, MAX_MS)
        lastPull = nowMs
        stopReason = STOP_NONE
        on = true
    }

    @Synchronized fun stop(reason: Int = STOP_APP) {
        if (!on) return
        on = false; stopReason = reason
        micRing.clear(); accRing.clear()
    }

    /** Expired / nobody pulling: turn off automatically. Returns true = turned off this time */
    fun checkExpire(nowMs: Long): Boolean {
        if (!on) return false
        val r = when { nowMs >= deadline -> STOP_DEADLINE; nowMs - lastPull > IDLE_MS -> STOP_IDLE; else -> STOP_NONE }
        if (r == STOP_NONE) return false
        stop(r); return true
    }

    /**
     * Audio thread, per block: [mic] this block's raw mic (needed when [withMic]; null counts as 0), [acc] this block's backing as is ([accOn] = present), [gain] backing gain,
     * [delayS] desired backing delay (samples; callers pass 0 when recording only the backing).
     */
    fun write(mic: ShortArray?, acc: FloatArray?, accOn: Boolean, gain: Float, delayS: Int, n: Int, nowMs: Long) {
        if (!on) return
        if (checkExpire(nowMs)) return
        val k = minOf(n, maxBlock)
        val want = if (withMic) delayS.coerceIn(0, dlen - maxBlock - 1) else 0
        val d0 = if (curD < 0) want else curD
        val d1 = if (curD < 0 || kotlin.math.abs(want - curD) * 1000 >= FOLLOW_MS * sr) want else curD
        // write the delay line
        var w = dw
        for (i in 0 until k) { dl[w] = if (accOn && acc != null) acc[i] * gain else 0f; w++; if (w == dlen) w = 0 }
        var r0 = dw - d0; if (r0 < 0) r0 += dlen
        var r1 = dw - d1; if (r1 < 0) r1 += dlen
        val inv = 1f / k
        for (i in 0 until k) {
            val y = if (d0 == d1) dl[r1] else { val a = (i + 1) * inv; dl[r0] * (1f - a) + dl[r1] * a }
            accBlk[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            r0++; if (r0 == dlen) r0 = 0; r1++; if (r1 == dlen) r1 = 0
        }
        dw = w; curD = d1; appliedDelay = d1
        synchronized(this) {
            if (!on) return
            if (withMic) {
                if (mic != null) System.arraycopy(mic, 0, micBlk, 0, k) else java.util.Arrays.fill(micBlk, 0, k, 0)
                micRing.write(micBlk, 0, k)
            }
            accRing.write(accBlk, 0, k)
        }
    }

    /** Pull (Binder thread): at most [max] samples; returns (real mic or null, backing), both of equal length */
    @Synchronized fun pull(max: Int, nowMs: Long): Pair<ShortArray?, ShortArray> {
        lastPull = nowMs
        if (!on) return null to ShortArray(0)
        val k = minOf(max.coerceAtLeast(0), accRing.size(), if (withMic) micRing.size() else Int.MAX_VALUE)
        val a = ShortArray(k); accRing.read(a, 0, k)
        val m = if (withMic) ShortArray(k).also { micRing.read(it, 0, k) } else null
        return m to a
    }
}

/** test15: mix for quick recording with backing (app process, pure function, unit testable): voice + backing, soft limit beyond ±0.95 (same curve as the console) */
object AccRecMix {
    /** Add [voice] and [acc] sample by sample into [out] (may be the same array as [voice]); where [acc] is shorter than [n] it counts as 0. Returns this block's peak (|s16|) */
    fun mix(voice: ShortArray, acc: ShortArray?, accN: Int, out: ShortArray, n: Int): Int {
        var pk = 0
        for (i in 0 until n) {
            val v = voice[i] / 32768f
            val a = if (acc != null && i < accN) acc[i] / 32768f else 0f
            val y = if (a == 0f) v else ConsoleMix.soft(v + a)
            val s = (y * 32768f).toInt().coerceIn(-32768, 32767)
            out[i] = s.toShort()
            val ab = kotlin.math.abs(s); if (ab > pk) pk = ab
        }
        return pk
    }
}
