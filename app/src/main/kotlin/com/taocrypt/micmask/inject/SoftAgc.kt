/*
 * MicMask — GPL-3.0-or-later
 *
 * Software AGC (2.1.1-alpha.18): when switching to a recording source with low gain (on a vivo V2329A source 6 is about 25 dB below source 7; measured block level -59~-64 dB vs -34~-37 dB),
 * bring speech back to the pre-change level; otherwise the AI's silence gate (-60 dB) skips the whole block as silence and the target records silence.
 *  - Target: keep the speech-frame (10 ms RMS) peak at [targetDb] (the speech peak measured before the change, limited to -45 ~ -20 dB)
 *  - Gain 0 ~ [maxGainDb] (30 dB); gain drops fast (1 dB/frame) and rises slowly (0.1 dB/frame ≈ 10 dB/s)
 *  - Noise gate: when the frame level is below "noise floor + 10 dB" and more than [gateDb] below the speech criterion, total gain is pressed to <= 6 dB (gate opens at 3 dB/frame, closes at 0.3 dB/frame)
 *  - Output soft limiting (compression above 0.9) to avoid clipping at high gain
 * When disabled it only measures levels ([lastRawDb] / [secPeak]), for the source-switch decision.
 */
package com.taocrypt.micmask.inject

import kotlin.math.log10
import kotlin.math.pow

class SoftAgc {
    @Volatile var enabled = false; private set
    var targetDb = -32f; private set
    var maxGainDb = 30f
    var gateDb = -80f
    private var peakDb = -90f
    private var floorDb = -90f
    private var gainDb = 0f
    private var gateAttDb = 0f
    private var lastLin = 1f
    /** Latest frame's raw (pre-gain) level */
    var lastRawDb = -120f; private set
    /** Maximum raw level within this second (reset to zero after takeSecPeak takes it) */
    private var secPeak = -200f

    fun start(refDb: Float, initGainDb: Float) {
        targetDb = refDb.coerceIn(-45f, -20f)
        gainDb = initGainDb.coerceIn(0f, maxGainDb)
        peakDb = targetDb - gainDb
        floorDb = -90f; gateAttDb = 0f
        lastLin = dbToLin(gainDb)
        enabled = true
    }

    fun stop() { enabled = false; gainDb = 0f; gateAttDb = 0f; lastLin = 1f }

    /** Current total gain (dB, including the noise gate) */
    fun gainNowDb(): Float = if (enabled) gainDb + gateAttDb else 0f

    /** Take this second's raw level peak (-200 when there are no frames) */
    fun takeSecPeak(): Float { val p = secPeak; secPeak = -200f; return p }

    /** Process one frame in place */
    fun process(buf: ShortArray, n: Int) {
        if (n <= 0) return
        var e = 0.0
        for (i in 0 until n) { val x = buf[i] / 32768.0; e += x * x }
        val db = (10 * log10(e / n + 1e-12)).toFloat()
        lastRawDb = db
        if (db > secPeak) secPeak = db
        if (!enabled) return
        // Noise floor: follows immediately when it drops; when it rises, goes up only 0.02 dB per frame (2 dB/s)
        floorDb = if (db < floorDb) db else minOf(floorDb + 0.02f, db)
        val voiced = db > maxOf(gateDb, floorDb + 10f)
        if (voiced) {
            peakDb = if (db > peakDb) peakDb + (db - peakDb) * 0.3f else maxOf(db, peakDb - 0.03f)
        }
        val want = (targetDb - peakDb).coerceIn(0f, maxGainDb)
        gainDb = if (want < gainDb) maxOf(want, gainDb - 1f) else minOf(want, gainDb + 0.1f)
        val attWant = if (voiced) 0f else -(gainDb - 6f).coerceAtLeast(0f)
        gateAttDb = if (attWant > gateAttDb) minOf(attWant, gateAttDb + 3f) else maxOf(attWant, gateAttDb - 0.3f)
        val lin = dbToLin(gainDb + gateAttDb)
        val l0 = lastLin
        for (i in 0 until n) {
            val g = l0 + (lin - l0) * (i + 1) / n
            var y = buf[i] / 32768f * g
            val a = kotlin.math.abs(y)
            if (a > 0.9f) y = (if (y > 0) 1f else -1f) * (0.9f + 0.1f * kotlin.math.tanh(((a - 0.9f) / 0.1f).toDouble()).toFloat())
            buf[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        lastLin = lin
    }

    private fun dbToLin(db: Float): Float = 10.0.pow(db / 20.0).toFloat()
}
