package com.taocrypt.micmask.inject

import com.taocrypt.micmask.ConsoleEcho
import kotlin.math.abs

/**
 * test20: separate echo unit for the console's "Reverb" (injector thread). No longer borrows FxChain's echo parameters; has its own delay line:
 *   d = delay line output; out = x + wet · d; delay line input = inGain · x + fb · d.
 * Wet / feedback / delay (120–250 ms) are all mapped from the "Echo amount" by [ConsoleEcho]'s curves.
 *
 * On / off is not a hard switch:
 *  - off = only the input into the delay line (inGain) fades to 0 within [FADE_S]; echoes already in the delay line keep coming out by feedback,
 *    until the output peak stays below [TAIL_LIN] (-60 dBFS) for one whole delay period, or it has been off for [TAIL_MAX_S]; then the wet fades out within [FADE_S], the delay line is cleared and truly bypassed.
 *  - turned on again before the tail ends: inGain fades back in and the tail simply adds to new echoes (line not cleared, seamless).
 *  - amount change: wet / feedback ramp linearly within the block; on delay change, cross-fade from old to new read point within the block (like ConsoleMix's backing delay line), no clicks.
 * The audio thread neither allocates nor locks; parameters are given each block by the caller ([EchoRack.set], same audio thread).
 */
class EchoUnit(private val sr: Int, maxBlock: Int) {
    companion object {
        /** -60 dBFS */
        const val TAIL_LIN = 0.001f
        const val TAIL_MAX_S = 3f
        const val FADE_S = 0.02f
    }

    private val len = (sr * ConsoleEcho.MS_MAX / 1000f).toInt() + maxBlock + 4
    private val dl = FloatArray(len)
    private var w = 0
    private var curD = 0
    private var curWet = 0f
    private var curFb = 0f
    private var inG = 0f
    private var outG = 1f
    private val fadeStep = 1f / (FADE_S * sr)

    /** Target: on (feeding input into the delay line) */
    var enabled = false
    /** Echo amount 0..1 */
    var amt = ConsoleEcho.DEFAULT
    /** Processing (on, or off with the tail not finished); false = fully bypassed, delay line all 0 */
    var live = false; private set
    private var ending = false
    private var offS = 0
    private var quietS = 0
    /** Delay line output peak of the last block (diagnostics / tests) */
    var lastTail = 0f; private set

    fun reset() { java.util.Arrays.fill(dl, 0f); w = 0; live = false; ending = false; inG = 0f; outG = 1f; offS = 0; quietS = 0; lastTail = 0f }

    /** Process [n] samples of [x] in place */
    fun process(x: FloatArray, n: Int) {
        if (n <= 0) return
        if (!live) {
            if (!enabled) return
            live = true; ending = false; inG = 0f; outG = 1f; offS = 0; quietS = 0
            curD = delayS(); curWet = ConsoleEcho.wet(amt); curFb = ConsoleEcho.fb(amt)
        }
        if (enabled) { offS = 0; quietS = 0; ending = false }
        val tIn = if (enabled) 1f else 0f
        val tOut = if (ending) 0f else 1f
        val d0 = curD; val d1 = delayS()
        val wet0 = curWet; val wet1 = ConsoleEcho.wet(amt)
        val fb0 = curFb; val fb1 = ConsoleEcho.fb(amt)
        var r0 = w - d0; if (r0 < 0) r0 += len
        var r1 = w - d1; if (r1 < 0) r1 += len
        val inv = 1f / n
        var pk = 0f
        var g = inG; var og = outG
        var wi = w
        for (i in 0 until n) {
            val a = (i + 1) * inv
            val d = if (d0 == d1) dl[r0] else dl[r0] * (1f - a) + dl[r1] * a
            if (g < tIn) { g += fadeStep; if (g > tIn) g = tIn } else if (g > tIn) { g -= fadeStep; if (g < tIn) g = tIn }
            if (og < tOut) { og += fadeStep; if (og > tOut) og = tOut } else if (og > tOut) { og -= fadeStep; if (og < tOut) og = tOut }
            val wet = wet0 + (wet1 - wet0) * a
            val fb = fb0 + (fb1 - fb0) * a
            val xi = x[i]
            dl[wi] = g * xi + fb * d
            val y = xi + wet * og * d
            x[i] = ConsoleMix.soft(y)
            val ad = abs(d); if (ad > pk) pk = ad
            wi++; if (wi == len) wi = 0
            r0++; if (r0 == len) r0 = 0
            r1++; if (r1 == len) r1 = 0
        }
        w = wi; inG = g; outG = og
        curD = d1; curWet = wet1; curFb = fb1
        lastTail = pk
        if (!enabled && g == 0f) {
            offS += n
            if (pk < TAIL_LIN) quietS += n else quietS = 0
            // quiet for one whole delay period (avoids the gap between two repeats) or off for more than 3 s → fade out the wet, then bypass
            if (!ending && (quietS >= curD + n || offS >= (TAIL_MAX_S * sr).toInt())) ending = true
            if (ending && og == 0f) { java.util.Arrays.fill(dl, 0f); live = false; ending = false; outG = 1f; lastTail = 0f }
        }
    }

    private fun delayS(): Int = (ConsoleEcho.ms(amt) * sr / 1000f).toInt().coerceIn(1, len - 2)
}

/**
 * test20: four insert positions of the reverb unit (in the injector process's chainAndMix):
 *  [POS_FX] after the sound card effect chain (FxChain), before kX; [POS_KX] after kX; [POS_JDSP] after JamesDSP (last voice stage, before mixing, default);
 *  [POS_BUS] after mixing (the whole send bus including backing and SFX; the monitor bus is decided separately by "Echo in monitor too").
 * One [EchoUnit] per position (post-mix has one each for send / monitor); changing position = unit at the old position off (bypasses itself after the tail), unit at the new position on (input fades in),
 * so switching doesn't pop and the old tail finishes naturally.
 */
class EchoRack(sr: Int, maxBlock: Int) {
    companion object {
        const val POS_FX = 0; const val POS_KX = 1; const val POS_JDSP = 2; const val POS_BUS = 3
        const val POS_DEFAULT = POS_JDSP
        fun pos(raw: Float): Int = if (raw.isNaN()) POS_DEFAULT else Math.round(raw).coerceIn(POS_FX, POS_BUS)
    }
    /** 0..2 = voice positions, 3 = post-mix send, 4 = post-mix monitor */
    val units = Array(5) { EchoUnit(sr, maxBlock) }

    fun set(on: Boolean, amt: Float, pos: Int, mon: Boolean) {
        val a = ConsoleEcho.amt(amt)
        for (i in 0 until 5) {
            val u = units[i]
            u.amt = a
            u.enabled = on && when (i) { 4 -> pos == POS_BUS && mon; else -> pos == i }
        }
    }

    /** Process in place at voice position [pos] (0..2) */
    fun stage(pos: Int, buf: FloatArray, n: Int) { if (pos in 0..2) units[pos].process(buf, n) }
    /** Post-mix: send bus and monitor bus */
    fun bus(send: FloatArray, mon: FloatArray, n: Int) { units[3].process(send, n); units[4].process(mon, n) }
    fun reset() { for (u in units) u.reset() }
}
