package com.taocrypt.micmask

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Pure computation parts used by software echo cancellation (SoftAec); no Android dependency, unit-testable on the JVM:
 *  - [AecBandBridge]: 48 kHz ⇄ 16 kHz band splitting. The JNI of webrtc-aec3-kmp 1.0.3 does not call
 *    SplitIntoFrequencyBands/MergeFrequencyBands at 32/48 kHz (upstream only added them in commit b493670 of 2026-09-16, and Maven still has 1.0.3),
 *    so AEC3 always sees an empty reference, never converges and returns the output unchanged (measured, consistent with the vivo V2329A log: ERL=-30.0 ERLE=0.2 estimated delay=12 ms).
 *    16 kHz is a single band and unaffected, so AEC3 is run at 16 kHz instead: the low band (< ~7 kHz) is processed by AEC3,
 *    and the high band = original signal − low band (also passed through downsampling/upsampling), attenuated in step with the low band's attenuation ratio.
 *  - [PlayoutAligner]: aligns the reference, by the position where the monitor AudioTrack actually plays out (getTimestamp preferred, falling back to playbackHeadPosition), to "the 10 ms that had just played out when this microphone frame was recorded";
 *    [CaptureClock] estimates the recording time of a microphone frame, [TrackClock] extrapolates the timestamp to that time.
 *  - [MonQueue]: monitor queue stabilizer (pre-fills silence to the target queue at start / after an underrun, and writes a bit less when the backlog stays too large).
 *  - [AecDuck]: fallback attenuation (when AEC stays ineffective, attenuates the microphone by up to 8 dB only on echo-dominated frames; near-end speech is not attenuated).
 */

/** Kaiser-window low-pass FIR (odd length, linear phase, group delay (n-1)/2, DC gain 1) */
internal object AecFir {
    fun lowpass(n: Int, cutoffHz: Double, sr: Double, beta: Double): FloatArray {
        require(n % 2 == 1)
        val m = (n - 1) / 2
        val fc = cutoffHz / sr
        val h = DoubleArray(n)
        val i0b = besselI0(beta)
        for (i in 0 until n) {
            val k = i - m
            val sinc = if (k == 0) 2 * fc else sin(2 * PI * fc * k) / (PI * k)
            val r = k.toDouble() / m
            val w = besselI0(beta * sqrt(max(0.0, 1 - r * r))) / i0b
            h[i] = sinc * w
        }
        val s = h.sum()
        return FloatArray(n) { (h[it] / s).toFloat() }
    }

    private fun besselI0(x: Double): Double {
        var sum = 1.0; var term = 1.0; var k = 1
        while (k < 50) { term *= (x / (2 * k)) * (x / (2 * k)); sum += term; if (term < sum * 1e-12) break; k++ }
        return sum
    }
}

/** Streaming 3:1 decimation (causal FIR, group delay (h.size-1)/2 samples at 48k) */
internal class Decim3(private val h: FloatArray) {
    private val hist = FloatArray(h.size - 1 + 480 * 2)

    /** [x] length is a multiple of 3 (fixed at 480 here) → [y] length x.size/3 */
    fun process(x: FloatArray, y: FloatArray) {
        val l = h.size - 1
        System.arraycopy(x, 0, hist, l, x.size)
        for (m in 0 until x.size / 3) {
            // y[m] = Σ h[k]·x[3m-k] (aligned with the zero-stuffing positions of the upsampler; decimation + interpolation together delay exactly 2G)
            val c = l + 3 * m
            var acc = 0f
            for (k in h.indices) acc += h[k] * hist[c - k]
            y[m] = acc
        }
        // Keep the last l samples as history for the next frame
        System.arraycopy(hist, x.size, hist, 0, l)
    }

    fun reset() { java.util.Arrays.fill(hist, 0f) }
}

/** Streaming 1:3 interpolation (zero-stuffing + the same low-pass ×3, group delay (h.size-1)/2 samples at 48k) */
internal class Interp3(h: FloatArray) {
    // Polyphase decomposition: phase p uses h[p], h[p+3], …
    private val nTap = (h.size + 2) / 3
    private val ph = Array(3) { p -> FloatArray(nTap) { j -> val k = p + 3 * j; if (k < h.size) 3f * h[k] else 0f } }
    private val hist = FloatArray(nTap - 1 + 160 * 2)

    /** [x] one 16k frame (160) → [y] 48k (480) */
    fun process(x: FloatArray, y: FloatArray) {
        val l = nTap - 1
        System.arraycopy(x, 0, hist, l, x.size)
        for (m in x.indices) {
            val c = l + m
            for (p in 0 until 3) {
                val f = ph[p]; var acc = 0f
                for (j in 0 until nTap) acc += f[j] * hist[c - j]
                y[3 * m + p] = acc
            }
        }
        System.arraycopy(hist, x.size, hist, 0, l)
    }

    fun reset() { java.util.Arrays.fill(hist, 0f) }
}

/** Fixed delay line (float) */
internal class FDelay(private val d: Int) {
    private val buf = FloatArray(max(1, d))
    private var p = 0
    fun process(x: FloatArray, y: FloatArray) {
        if (d == 0) { System.arraycopy(x, 0, y, 0, x.size); return }
        for (i in x.indices) { val v = buf[p]; buf[p] = x[i]; y[i] = v; p++; if (p == d) p = 0 }
    }
    fun reset() { java.util.Arrays.fill(buf, 0f); p = 0 }
}

/**
 * Band bridge between one 48 kHz frame (480) ⇄ one 16 kHz frame (160). Usage (once every 10 ms, fixed order):
 *  1. [render48]: reference 48k → 16k (fed to AEC3's analyzeRender)
 *  2. [capture48]: microphone 48k → 16k (fed to AEC3's analyzeCapture/processCapture, processed in place)
 *  3. [merge]: AEC3-processed 16k + the high band left over from step 2 → 48k output
 * Delay: low band = decimation G + AEC3's own [aecLat16]×3 + interpolation G; the high band and the "low band without AEC" are both aligned to the same delay,
 *  so when AEC3 leaves the signal unchanged, output = input delayed by [latency48] samples (sample-exact, no aliasing error).
 */
internal class AecBandBridge(private val aecLat16: Int = AEC3_LAT16) {
    companion object {
        const val N48 = 480
        const val N16 = 160
        /** Measured (webrtc-aec3-kmp 1.0.3, 16 kHz): processCapture output lags the input by 128 samples (8 ms) */
        const val AEC3_LAT16 = 128
        const val TAPS = 97
        const val CUTOFF_HZ = 7600.0
    }

    private val h = AecFir.lowpass(TAPS, CUTOFF_HZ, 48000.0, 6.0)
    private val g = (TAPS - 1) / 2
    /** Delay of the whole chain relative to the input (48k samples) */
    val latency48 = 2 * g + 3 * aecLat16

    private val decR = Decim3(h)
    private val decC = Decim3(h)
    private val upA = Interp3(h)   // low band after AEC
    private val upD = Interp3(h)   // low band without AEC (same delay), used to derive the high band
    private val dly16 = FDelay(aecLat16)
    private val dly48 = FDelay(latency48)

    val r16 = FloatArray(N16)
    val c16 = FloatArray(N16)
    private val c16d = FloatArray(N16)
    private val xd = FloatArray(N48)
    private val lowA = FloatArray(N48)
    private val lowD = FloatArray(N48)
    private var eD = 0.0; private var eA = 0.0
    /** High-band gain (follows the low band's attenuation ratio, smoothed) */
    var hiGain = 1f; private set

    fun render48(x: FloatArray): FloatArray { decR.process(x, r16); return r16 }

    /** Microphone 48k → [c16] (returns the same array, processed in place by AEC3) */
    fun capture48(x: FloatArray): FloatArray {
        decC.process(x, c16)
        dly16.process(c16, c16d)          // 16k without AEC, delayed to align with AEC3's output
        dly48.process(x, xd)              // original 48k, delayed to align with the output
        return c16
    }

    /** [a16] = 16k processed by AEC3 (usually just [c16]) → [out] 48k */
    fun merge(a16: FloatArray, out: FloatArray) {
        upA.process(a16, lowA)
        upD.process(c16d, lowD)
        var ed = 0.0; var ea = 0.0
        for (i in 0 until N16) { ed += c16d[i].toDouble() * c16d[i]; ea += a16[i].toDouble() * a16[i] }
        // Low band's attenuation ratio → high-band gain: attenuate fast (follow immediately), release slowly (at most +1.5 dB per frame)
        eD = 0.5 * eD + 0.5 * ed; eA = 0.5 * eA + 0.5 * ea
        val tgt = if (eD <= 1e-3) 1f else min(1.0, sqrt(eA / eD)).toFloat()
        val prev = hiGain
        hiGain = if (tgt < hiGain) tgt else min(tgt, hiGain * 1.19f)
        for (i in 0 until N48) {
            val gg = prev + (hiGain - prev) * (i + 1) / N48
            out[i] = lowA[i] + gg * (xd[i] - lowD[i])
        }
    }

    fun reset() {
        decR.reset(); decC.reset(); upA.reset(); upD.reset(); dly16.reset(); dly48.reset()
        eD = 0.0; eA = 0.0; hiGain = 1f
    }
}

/**
 * Aligns the AEC reference by where the monitor actually plays out.
 * - [write]: every sample written to the monitor AudioTrack (including pre-filled silence) is recorded in write order; the absolute index starting from 0 = this AudioTrack's frame number.
 * - [read]: for every microphone frame processed, one frame of reference is taken: "the last hop samples before the playout position" = the sound that had just come out of the speaker when this microphone frame was recorded.
 *   The playout position is supplied by the caller: since alpha.7, AudioTrack.getTimestamp() is preferred (framePosition + nanoTime, including HAL/DSP playout delay),
 *   extrapolated to the recording time of this microphone frame ([CaptureClock]); if unavailable it falls back to playbackHeadPosition (only up to the mixer, no DSP delay).
 *   Jitter in the playout position is absorbed with exponential smoothing, and it shifts once only when the deviation exceeds [nudgeMs] (counted in [nudges]):
 *   reference lagging → skip a few milliseconds; reference ahead (on underrun the speaker plays silence and the playout position stalls) → insert the same length of silence, keeping the reference and the actual playback on one timeline,
 *   instead of slowly chasing with 3 ms jumps one at a time (each jump makes AEC3 think the echo path changed). When the deviation exceeds [resyncMs]: if ahead and within [maxZeroMs], the silence is inserted in one go,
 *   otherwise it resyncs directly (both counted in [resyncs]).
 * - playedFrames < 0 (playout position unavailable) falls back to "treat what was just written as the reference" (same as before alpha.6).
 */
class PlayoutAligner(capacity: Int, private val sr: Int = 48000,
                     private val nudgeMs: Int = 3, private val resyncMs: Int = 50, private val maxZeroMs: Int = 250,
                     private val fastSteps: Int = 3) {
    private val buf = ShortArray(capacity)
    /** Total samples written (absolute index of the next sample to be written) */
    var written = 0L; private set
    private var feed = Long.MIN_VALUE
    /** Silence samples still to be output first (inserted when the reference is ahead; [feed] does not advance meanwhile) */
    private var zeroPending = 0L
    private var errS = 0.0
    /** Deviations of the last few frames (used when [fastSteps] > 0): [fastSteps] consecutive frames in the same direction all above the threshold → shift into place in one go (timestamp extrapolation is smooth, so a step is a real underrun / jump) */
    private val lastD = DoubleArray(max(1, fastSteps))
    private var nD = 0
    var nudges = 0; private set
    var resyncs = 0; private set
    /** Silence samples inserted because the reference was ahead */
    var zeroed = 0L; private set
    /** Zero-filled samples because the reference fell in the "not yet written" or "already overwritten" range */
    var missing = 0L; private set
    /** Last frame: distance of the reference start relative to the written end (samples) = estimated time from write to playout */
    var lastQueue = 0L; private set

    fun reset() { written = 0; feed = Long.MIN_VALUE; errS = 0.0; zeroPending = 0; nD = 0 }
    fun clearCounters() { nudges = 0; resyncs = 0; missing = 0; zeroed = 0 }

    fun write(src: ShortArray, off: Int, n: Int) {
        for (i in 0 until n) { buf[(written % buf.size).toInt()] = src[off + i]; written++ }
    }

    fun writeZeros(n: Int) {
        for (i in 0 until n) { buf[(written % buf.size).toInt()] = 0; written++ }
    }

    /**
     * Fetch [hop] reference samples into [dst]; [playedFrames] = number of frames already played out of the speaker when this microphone frame was recorded (this AudioTrack's frame number), pass -1 if unknown.
     * [smooth] = the playout position comes from timestamp extrapolation (smooth): if the deviation exceeds the threshold in the same direction for [fastSteps] consecutive frames, shift into place in one go;
     * false (playback head, jumping 20~40 ms at a time) uses only exponential smoothing, so as not to chase the jumps
     */
    fun read(dst: ShortArray, hop: Int, playedFrames: Long, smooth: Boolean = false) {
        val p = if (playedFrames in 0..written) playedFrames else written
        val ideal = p - hop
        if (feed == Long.MIN_VALUE) { feed = ideal; errS = 0.0; zeroPending = 0 }
        else {
            // effective read position = feed − silence not yet output
            val d = (ideal - (feed - zeroPending)).toDouble()
            if (abs(d) > sr * resyncMs / 1000.0) {
                if (d < 0 && -d <= sr * maxZeroMs / 1000.0) zeroPending += (-d).toLong() else { feed = ideal; zeroPending = 0 }
                errS = 0.0; resyncs++; nD = 0
            } else {
                errS = 0.95 * errS + 0.05 * d
                val th = sr * nudgeMs / 1000.0
                if (fastSteps > 0 && smooth) {
                    lastD[nD % fastSteps] = d; nD++
                    if (nD >= fastSteps) {
                        // Look only at the last fastSteps
                        var mn = Double.MAX_VALUE; var pos = 0; var neg = 0
                        for (v in lastD) { if (v >= th) pos++ else if (v <= -th) neg++; mn = min(mn, abs(v)) }
                        if (pos == fastSteps || neg == fastSteps) errS = if (pos > 0) mn else -mn
                    }
                }
                if (abs(errS) >= th) {
                    val s = errS.roundToLong()
                    if (s > 0) { val z = min(s, zeroPending); zeroPending -= z; feed += s - z } else zeroPending += -s
                    errS -= s; nudges++; nD = 0
                }
            }
        }
        val lo = written - buf.size
        val z = min(zeroPending, hop.toLong()).toInt()
        for (i in 0 until z) dst[i] = 0
        zeroPending -= z; zeroed += z
        for (i in z until hop) {
            val k = feed + (i - z)
            dst[i] = if (k < 0 || k >= written || k < lo) { if (k >= 0) missing++; 0 } else buf[(k % buf.size).toInt()]
        }
        lastQueue = written - feed - (hop - z) + zeroPending
        feed += hop - z
    }
}

/**
 * Microphone recording time estimate: liveLoop reads the microphone in bursts (the HAL delivers data periodically, occasionally stalls tens of ms and then reads several frames in a row),
 * so "when this frame is processed" is irregularly later than "when this frame was recorded". Recording time of frame n ≈ t0 + n·10 ms,
 * t0 is the minimum of (processing time − n·10 ms) over the last [winFrames] frames (processing can only be late, never early), so the reference is taken by recording time and doesn't jitter with reads.
 * After dropped frames / recording reopen, it catches up automatically within 1 s (as the window slides past).
 */
class CaptureClock(private val hopNs: Long = 10_000_000L, private val winFrames: Int = 100) {
    private var n = 0L
    private val qv = LongArray(winFrames + 1)
    private val qi = LongArray(winFrames + 1)
    private var qh = 0; private var qt = 0; private var qs = 0
    fun reset() { n = 0; qh = 0; qt = 0; qs = 0 }

    /** Called once per processed frame, [nowNs] = current monotonic clock; returns the estimated recording time of this frame (its end time) */
    fun frame(nowNs: Long): Long {
        val v = nowNs - n * hopNs
        // Monotonic queue for the window minimum
        while (qs > 0 && qv[(qt - 1 + qv.size) % qv.size] >= v) { qt = (qt - 1 + qv.size) % qv.size; qs-- }
        qv[qt] = v; qi[qt] = n; qt = (qt + 1) % qv.size; qs++
        while (qi[qh] <= n - winFrames) { qh = (qh + 1) % qv.size; qs-- }
        val t = qv[qh] + n * hopNs
        n++
        return t
    }
}

/**
 * AudioTrack.getTimestamp() extrapolation: the timestamp (framePosition, nanoTime) means that at that instant the speaker was playing exactly frame framePosition,
 * extrapolated linearly by the sample rate to [atNs]. [written] is the upper bound (it can't play what hasn't been written). Returns -1 if the timestamp is invalid / too old (> [maxAgeMs]).
 */
object TrackClock {
    fun framesAt(tsFrame: Long, tsNs: Long, atNs: Long, sr: Int, written: Long, maxAgeMs: Int = 1000): Long {
        if (tsFrame < 0 || tsNs <= 0) return -1
        val age = atNs - tsNs
        if (age > maxAgeMs * 1_000_000L) return -1
        val f = tsFrame + Math.floorDiv(age * sr, 1_000_000_000L)
        return f.coerceIn(0L, written)
    }
}

/**
 * Monitor queue stabilizer (pure logic). Call [plan] before writing each frame to the monitor:
 * - First write of a newly created AudioTrack, or right after an underrun with the queue below half the target: pad silence up to [targetMs] first;
 * - Once a second the queue minimum is counted; if the whole second stayed above the target by more than [excessMs], the next few frames write less (dropping the oldest few milliseconds) to pull the queue back to the target.
 * The return values are written to [prefill] (silence samples to write first) and [skip] (samples to drop at the start of this frame).
 */
class MonQueue(private val sr: Int = 48000, val targetMs: Int = 40, private val excessMs: Int = 25, private val statSkipMs: Int = 300) {
    var prefill = 0; private set
    var skip = 0; private set
    private var started = false
    private var winMin = Long.MAX_VALUE
    private var winN = 0
    private var pendingSkip = 0L
    /** round16: frames elapsed since start (playback head moving, first pre-fill); within the first [statSkipMs] the queue is not counted in statistics and no backlog is judged */
    private var sinceStart = 0
    /** Statistics (the caller zeroes them after reading) */
    var prefills = 0
    var prefillSamples = 0L
    var trimmedSamples = 0L
    /** round16: samples written less, to avoid accumulation, while the playback head isn't moving yet */
    var waitTrimmed = 0L
    var qSum = 0L; var qN = 0; var qMin = Long.MAX_VALUE; var qMax = 0L

    fun reset() { started = false; winMin = Long.MAX_VALUE; winN = 0; pendingSkip = 0; sinceStart = 0 }
    fun clearStats() { prefills = 0; prefillSamples = 0; trimmedSamples = 0; waitTrimmed = 0; qSum = 0; qN = 0; qMin = Long.MAX_VALUE; qMax = 0 }

    /**
     * [queued] = samples in the monitor not yet played before this write (written − playback head, pass -1 if unknown); [underran] = whether the underrun count increased since the last write; [n] = samples in this frame;
     * [headMoving] = the playback head has started moving (round16: a newly created AudioTrack's playback head takes tens of ms to move; silence pre-filled before that just piles up in the buffer,
     * so once the head moves the queue looks too high and gets trimmed as backlog. Now nothing is pre-filled while the head isn't moving, writes are limited once the queue reaches the target; pre-fill and timing begin only once it moves,
     * and the queue within [statSkipMs] after the start isn't counted in statistics or judged as backlog)
     */
    fun plan(queued: Long, underran: Boolean, n: Int, hopsPerSec: Int = 100, headMoving: Boolean = true) {
        prefill = 0; skip = 0
        val target = sr.toLong() * targetMs / 1000
        if (queued < 0) { if (!started) started = true; return }
        if (!started) {
            if (!headMoving) {
                val over = queued + n - target
                if (over > 0) { skip = minOf(n.toLong(), over).toInt(); waitTrimmed += skip }
                return
            }
            started = true; sinceStart = 0
            prefill = max(0L, target - queued).toInt()
        } else if (underran && queued < target / 2) {
            prefill = (target - queued).toInt()
        }
        val counting = sinceStart >= statSkipMs * hopsPerSec / 1000
        if (sinceStart < Int.MAX_VALUE) sinceStart++
        if (counting) { qSum += queued; qN++; qMin = min(qMin, queued); qMax = max(qMax, queued) }
        if (prefill > 0) { prefills++; prefillSamples += prefill; winMin = Long.MAX_VALUE; winN = 0; pendingSkip = 0; return }
        if (!counting) return
        winMin = min(winMin, queued); winN++
        if (winN >= hopsPerSec) {
            val ex = winMin - target
            if (ex > sr.toLong() * excessMs / 1000) pendingSkip = ex
            winMin = Long.MAX_VALUE; winN = 0
        }
        if (pendingSkip > 0) {
            // Drop at most 1/4 frame per frame, spread over several frames, to avoid skipping a large chunk at once
            val s = min(pendingSkip, (n / 4).toLong()).toInt()
            skip = s; pendingSkip -= s; trimmedSamples += s
        }
    }
}

/**
 * Reference pre-delay (round16, pure logic): on vivo V2329A with speaker output the speaker chain has about 200 ms of delay that getTimestamp() doesn't report,
 * AEC3's estimated delay stays at 200~250 ms and ERLE < 2 dB never converges (alpha.8 real device). Here the reference is pushed back further by AEC3's own estimated delay,
 * so the residual delay AEC3 sees returns to about [residualMs].
 * - Counted only when [step]'s allowed (AEC on + speaker) and the reference is voiced;
 * - Trigger: [needReads] consecutive readings (about once per 100 ms → 3 s) with ERLE < [trigErleDb], estimated delays all > [trigDelayMs] and within [spreadMs] of each other
 *   → pre-delay += median − [residualMs] (capped at [maxMs]);
 * - Overshoot (pre-delay > 0, estimated delay ≤ [lowMs] and ERLE still low, again [needReads] consecutive times) → pre-delay −= [backMs];
 * - After each adjustment, no further adjustment within [holdReads] readings (wait for AEC3 to re-estimate); when ERLE reaches the threshold the counter is cleared (converged, keep as is).
 * If the estimated delay is small to begin with (models whose timestamp alignment is normal) it never triggers, and behavior is the same as before.
 */
class AecPreDelay(val maxMs: Int = 300, private val trigDelayMs: Int = 100, private val trigErleDb: Float = 3f,
                  private val needReads: Int = 30, private val spreadMs: Int = 30, private val residualMs: Int = 20,
                  private val lowMs: Int = 4, private val backMs: Int = 40, private val holdReads: Int = 50) {
    var preMs = 0; private set
    var changes = 0; private set
    /** Description of the last adjustment (for logs) */
    var lastWhy = ""; private set
    private val hist = IntArray(needReads)
    private var n = 0
    private var low = 0
    private var hold = 0

    fun reset() { preMs = 0; n = 0; low = 0; hold = 0; lastWhy = "" }
    fun clearCounters() { changes = 0 }

    /** Called once for each new AEC3 metric reading. Returns true = [preMs] changed (the caller logs it) */
    fun step(delayMs: Int, erleDb: Float, refActive: Boolean, allowed: Boolean): Boolean {
        if (!allowed) {
            val changed = preMs != 0
            reset()
            if (changed) { changes++; lastWhy = "no longer on speaker" }
            return changed
        }
        if (hold > 0) { hold--; return false }
        if (!refActive || delayMs < 0 || !erleDb.isFinite()) { n = 0; low = 0; return false }
        if (erleDb >= trigErleDb) { n = 0; low = 0; return false }
        if (preMs > 0 && delayMs <= lowMs) {
            n = 0
            if (++low >= needReads) {
                val old = preMs; preMs = max(0, preMs - backMs); low = 0; hold = holdReads; changes++
                lastWhy = "estimated delay ${delayMs} ms is at the bottom and ERLE ${"%.1f".format(erleDb)} dB is still low, back $old → $preMs ms"
                return preMs != old
            }
            return false
        }
        low = 0
        if (delayMs <= trigDelayMs) { n = 0; return false }
        hist[n % needReads] = delayMs; n++
        if (n < needReads) return false
        val a = hist.copyOf(); a.sort()
        if (a.last() - a.first() > spreadMs) return false   // estimate still jumping: keep waiting (window slides)
        val med = a[a.size / 2]
        val old = preMs
        preMs = min(maxMs, preMs + med - residualMs)
        n = 0; hold = holdReads
        if (preMs == old) return false
        changes++
        lastWhy = "median AEC delay estimate $med ms ($needReads times in a row > $trigDelayMs ms), ERLE ${"%.1f".format(erleDb)} dB, $old → $preMs ms"
        return true
    }
}

/**
 * Fallback attenuation (pure logic, made gentler after alpha.7): works only when [allowed] (AEC on + speaker).
 * - Trigger (same as alpha.7): while the reference is voiced, AEC3's ERLE stays < [trigErleDb] for an accumulated [trigMs];
 *   release: while the reference is voiced, ERLE ≥ [relErleDb] for an accumulated [relMs], or no longer allowed.
 * - After triggering, instead of "attenuate 15~25 dB as soon as the reference sounds", each frame is judged for being echo-dominated, and only echo-dominated frames are attenuated, by at most [maxDuckDb] (default 8 dB):
 *   1) levels are first averaged over a sliding window of [smoothFrames] frames in the power domain (flattening frame-to-frame ripple);
 *   2) echo delay: correlation between the microphone level and the "reference level delayed by L frames" (L = 0~[maxLagFrames], smoothed over about 2 s), take the L with the highest correlation;
 *   3) coupling = the [couplingQ] quantile of (microphone − reference delayed by L) (quantile tracking; near-end speech only makes the difference larger, so a low quantile is taken);
 *      expected echo = max(reference delayed by L, max of the reference over L±2 frames − 3 dB) + coupling (tolerates 10~20 ms of alignment jitter);
 *   4) near-end speech = microphone > expected echo + [nearMarginDb] → release immediately, then no attenuation for [nearHoldMs] (to keep word tails), counted in [nearCount];
 *   5) echo-dominated = the delayed reference is voiced and correlation ≥ [minCorr] (the microphone really follows the reference) and not near-end;
 *   6) attenuate slowly (each frame [attackDb]); after echo domination ends, hold for [holdMs] and then release at [releaseDb] per frame.
 * [step] is called every 10 ms and returns this frame's target gain (dB, ≤ 0); the caller ramps linearly from the previous frame's gain within the frame.
 */
class AecDuck(
    private val hopMs: Int = 10,
    private val activeDb: Float = -50f,
    private val trigErleDb: Float = 3f,
    private val relErleDb: Float = 6f,
    private val trigMs: Int = 2000,
    private val relMs: Int = 1500,
    val maxDuckDb: Float = 8f,
    private val nearMarginDb: Float = 5f,
    private val nearHoldMs: Int = 400,
    private val holdMs: Int = 60,
    private val minCorr: Float = 0.4f,
    val maxLagFrames: Int = 50,
    private val attackDb: Float = 2f,
    private val releaseDb: Float = 2f,
    private val smoothFrames: Int = 3,
    private val couplingQ: Float = 0.3f,
) {
    var engaged = false; private set
    var gainDb = 0f; private set
    private var lowMs = 0
    private var okMs = 0
    private var holdLeft = 0
    private var nearLeft = 0
    private var nearPrev = false
    // Raw power used for smoothing
    private val rawR = DoubleArray(smoothFrames)
    private val rawM = DoubleArray(smoothFrames)
    private var rp = 0
    // Smoothed level history (dB, floor FLOOR) and correlation statistics
    private val refHist = FloatArray(maxLagFrames + 4)
    private var hp = 0
    private var mMean = 0.0; private var mVar = 1.0
    private var rMean = 0.0; private var rVar = 1.0
    private val cxy = DoubleArray(maxLagFrames + 1)
    private var nStat = 0
    /** Current estimates: echo delay (frames), correlation, coupling (microphone − reference, dB; NaN = not yet estimated) */
    var lag = 0; private set
    var corr = 0f; private set
    var couplingDb = Float.NaN; private set
    /** This frame's microphone − delayed reference (dB; NaN when the delayed reference is silent), for unit tests / diagnostics */
    var lastDiff = Float.NaN; private set
    var lastAlignedRefDb = FLOOR; private set
    /** Whether this frame was judged near-end speech / echo-dominated (diagnostics) */
    var lastNear = false; private set
    var lastEchoDom = false; private set
    /** Statistics (the caller zeroes them after reading) */
    var engages = 0
    var duckFrames = 0
    var duckDbSum = 0.0
    var maxDuck = 0f
    /** Number of times judged near-end speech during triggering (counted once per change from "not near-end" to "near-end") */
    var nearCount = 0
    /** Frames during triggering where the delayed reference was voiced but was judged near-end / correlation insufficient and so not attenuated */
    var spareFrames = 0

    fun clearStats() { engages = 0; duckFrames = 0; duckDbSum = 0.0; maxDuck = 0f; nearCount = 0; spareFrames = 0 }
    fun reset() {
        engaged = false; gainDb = 0f; lowMs = 0; okMs = 0; holdLeft = 0; nearLeft = 0; nearPrev = false
        java.util.Arrays.fill(rawR, 0.0); java.util.Arrays.fill(rawM, 0.0); rp = 0
        java.util.Arrays.fill(refHist, FLOOR); hp = 0; mMean = 0.0; mVar = 1.0; rMean = 0.0; rVar = 1.0
        java.util.Arrays.fill(cxy, 0.0); nStat = 0; lag = 0; corr = 0f; couplingDb = Float.NaN; lastDiff = Float.NaN
        lastNear = false; lastEchoDom = false; lastAlignedRefDb = FLOOR
    }
    init { reset() }

    private fun refAt(l: Int): Float = refHist[((hp - 1 - l) % refHist.size + refHist.size) % refHist.size]
    private fun toDb(p: Double) = max(FLOOR, (10 * log10(p + 1e-12)).toFloat())

    /**
     * [refDb] = reference level sent to AEC this frame, [micDb] = raw microphone level this frame (before AEC), [erleDb] = AEC3's current ERLE.
     * Returns true = the trigger / release state changed in this step, and the caller logs it
     */
    fun step(refDb: Float, micDb: Float, erleDb: Float, allowed: Boolean): Boolean {
        var changed = false
        rawR[rp] = 10.0.pow(max(refDb, FLOOR) / 10.0); rawM[rp] = 10.0.pow(max(micDb, FLOOR) / 10.0); rp = (rp + 1) % smoothFrames
        val r = toDb(rawR.average()); val m = toDb(rawM.average())
        refHist[hp] = r; hp = (hp + 1) % refHist.size
        // ---- Correlation (updated only when the reference or microphone is voiced, smoothed over about 2 s)
        if (r > activeDb || m > activeDb) {
            val a = if (nStat < 200) 1.0 / (nStat + 1) else 0.005
            nStat++
            mMean += a * (m - mMean); mVar += a * ((m - mMean) * (m - mMean) - mVar)
            // The reference's mean/variance use the current frame (the statistics for each delay are approximately the same)
            rMean += a * (r - rMean); rVar += a * ((r - rMean) * (r - rMean) - rVar)
            for (l in 0..maxLagFrames) cxy[l] += a * ((m - mMean) * (refAt(l) - rMean) - cxy[l])
            var best = 0; var bv = -2.0
            val den = sqrt(max(1e-6, rVar * mVar))
            for (l in 0..maxLagFrames) { val c = cxy[l] / den; if (c > bv) { bv = c; best = l } }
            lag = best; corr = bv.toFloat()
        }
        // Delayed reference: coupling is computed by the estimated delay L; expected echo takes the max over L±2 frames (an upper bound, tolerating 20 ms-level alignment jitter, which only makes the near-end decision more conservative)
        val r0 = refAt(lag)
        var rl = FLOOR
        for (l in max(0, lag - 2)..min(maxLagFrames + 2, lag + 2)) rl = max(rl, refAt(l))
        val refActive = rl >= activeDb
        lastAlignedRefDb = rl
        lastDiff = if (r0 >= activeDb) m - r0 else Float.NaN
        // ---- Coupling: the couplingQ quantile of the difference (updated only when the reference is clearly voiced, on the order of ±0.5 dB per frame)
        if (r0 >= activeDb + 10f) {
            val d = m - r0
            couplingDb = if (couplingDb.isNaN()) d else if (d < couplingDb) couplingDb - 1f * (1 - couplingQ) else couplingDb + 1f * couplingQ
        }
        // ---- Trigger / release (ERLE, depending on whether the delayed reference is voiced)
        if (!allowed) {
            if (engaged) { engaged = false; changed = true }
            lowMs = 0; okMs = 0
        } else if (refActive) {
            if (!engaged) {
                lowMs = if (erleDb < trigErleDb) lowMs + hopMs else 0
                if (lowMs >= trigMs) { engaged = true; engages++; okMs = 0; changed = true }
            } else {
                okMs = if (erleDb >= relErleDb) okMs + hopMs else 0
                if (okMs >= relMs) { engaged = false; lowMs = 0; changed = true }
            }
        }
        // ---- Near-end / echo-dominated
        val expected = if (couplingDb.isNaN()) Float.NaN else max(r0, rl - 3f) + couplingDb
        // The raw (unsmoothed) microphone also takes part in the near-end decision: release faster at the start of speech
        val near = refActive && !expected.isNaN() && max(m, micDb) > expected + nearMarginDb
        if (near) { nearLeft = nearHoldMs; if (engaged && !nearPrev) nearCount++ } else if (nearLeft > 0) nearLeft -= hopMs
        nearPrev = near
        val echoDom = engaged && refActive && !expected.isNaN() && corr >= minCorr && !near && nearLeft <= 0
        lastNear = near; lastEchoDom = echoDom
        if (echoDom) holdLeft = holdMs else if (holdLeft > 0) holdLeft -= hopMs
        if (engaged && refActive && !echoDom) spareFrames++
        val target = if (engaged && nearLeft <= 0 && (echoDom || holdLeft > 0)) -maxDuckDb else 0f
        gainDb = when {
            nearLeft > 0 -> 0f                                   // near-end speech: release immediately
            target < gainDb -> max(target, gainDb - attackDb)
            else -> min(target, gainDb + releaseDb)
        }
        if (gainDb < -0.5f) { duckFrames++; duckDbSum += -gainDb; maxDuck = max(maxDuck, -gainDb) }
        return changed
    }

    companion object {
        const val FLOOR = -90f
        fun levelDb(x: ShortArray, n: Int): Float {
            var e = 0.0
            for (i in 0 until n) e += x[i].toDouble() * x[i]
            return (10 * log10(e / max(1, n) / (32768.0 * 32768.0) + 1e-12)).toFloat()
        }
    }
}
