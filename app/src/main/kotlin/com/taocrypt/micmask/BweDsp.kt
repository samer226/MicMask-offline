package com.taocrypt.micmask

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The pure DSP part of high-frequency restoration (BWE), without Android / ORT, tested directly on the JVM (BweDspTest).
 *
 * Pre- and post-processing for LavaSR v2, after upstream's vocos-matcha + LavaSR enhancer_v2/config.yaml:
 *  - Mel: torchaudio MelSpectrogram(sample_rate=44100 (as upstream, applied to a 48 kHz wave), n_fft=2048, hop=512, win=2048 periodic hann,
 *    80 mel, fmin 0, fmax 8000, slaney scale + slaney norm, power=1, center=False), 768 samples of reflection padding on both sides, ln(max(x, 1e-5)).
 *    The output is laid out like the model input [1,80,T]: mel[c*T + t], T = input length / 512 (the input length has to be a multiple of 512).
 *  - The model gives real / imag (exp, the limit 1e3 and cos / sin were put into the graph at export, see sr-models/UPLOAD.md), used directly as a complex spectrum.
 *  - ISTFT: vocos "same" padding: irfft(2048) per frame, times hann, overlap-add, cut 768 at both ends, divide by the envelope of the squared window; output length T*512.
 */
object BweDsp {
    const val SR = 48000
    const val N_FFT = 2048
    const val HOP = 512
    const val N_MELS = 80
    const val N_BINS = N_FFT / 2 + 1
    /** (win - hop) / 2: the reflection padding of the mel on each side, and what the ISTFT cuts off at each end */
    const val PAD = (N_FFT - HOP) / 2
    /** The mel filters are built for this sample rate (44100 in upstream's config.yaml) and applied at 48 kHz */
    const val MEL_FB_SR = 44100
    const val F_MIN = 0.0
    const val F_MAX = 8000.0
    const val LOG_FLOOR = 1e-5f

    /** Periodic hann (torch.hann_window has periodic=True by default) */
    val WINDOW: FloatArray = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }

    private val fft = Fft(N_FFT)

    // ---------------------------------------------------------------- mel filters (torchaudio.functional.melscale_fbanks, slaney)
    private fun hzToMel(f: Double): Double {
        val fSp = 200.0 / 3; val minLogHz = 1000.0; val minLogMel = minLogHz / fSp; val logStep = ln(6.4) / 27.0
        return if (f >= minLogHz) minLogMel + ln(f / minLogHz) / logStep else f / fSp
    }
    private fun melToHz(m: Double): Double {
        val fSp = 200.0 / 3; val minLogHz = 1000.0; val minLogMel = minLogHz / fSp; val logStep = ln(6.4) / 27.0
        return if (m >= minLogMel) minLogHz * exp(logStep * (m - minLogMel)) else fSp * m
    }

    /** Non-zero range [lo, hi) of every mel band and its weights (stored sparse, faster) */
    class MelBand(val lo: Int, val w: FloatArray)

    val MEL_FB: Array<MelBand> = run {
        // all_freqs = linspace(0, sample_rate // 2, n_freqs)
        val nyq = (MEL_FB_SR / 2).toDouble()
        val freqs = DoubleArray(N_BINS) { nyq * it / (N_BINS - 1) }
        val mMin = hzToMel(F_MIN); val mMax = hzToMel(F_MAX)
        val fPts = DoubleArray(N_MELS + 2) { melToHz(mMin + (mMax - mMin) * it / (N_MELS + 1)) }
        Array(N_MELS) { m ->
            val row = DoubleArray(N_BINS) { b ->
                val down = (freqs[b] - fPts[m]) / (fPts[m + 1] - fPts[m])
                val up = (fPts[m + 2] - freqs[b]) / (fPts[m + 2] - fPts[m + 1])
                max(0.0, min(down, up)) * (2.0 / (fPts[m + 2] - fPts[m]))   // Slaney norm (equal areas)
            }
            var lo = row.indexOfFirst { it > 0 }; var hi = row.indexOfLast { it > 0 } + 1
            if (lo < 0) { lo = 0; hi = 0 }
            MelBand(lo, FloatArray(hi - lo) { row[lo + it].toFloat() })
        }
    }

    /** Reflection padding (torch reflect: the edge sample is not repeated) */
    fun reflectPad(x: FloatArray, p: Int): FloatArray {
        require(x.size > p) { "reflection padding needs a length > $p, got ${x.size}" }
        val out = FloatArray(x.size + 2 * p)
        System.arraycopy(x, 0, out, p, x.size)
        for (i in 0 until p) { out[p - 1 - i] = x[i + 1]; out[p + x.size + i] = x[x.size - 2 - i] }
        return out
    }

    /** Number of frames (center=False, 768 added on each side): (L + 1536 - 2048) / 512 + 1 = L / 512 */
    fun frames(len: Int) = (len + 2 * PAD - N_FFT) / HOP + 1

    /**
     * "same" STFT: 768 samples of reflection padding, frames with hop 512, times hann, rfft. Returns re / im laid out as [bin*T + t] (like the model output [1,1025,T]).
     * Shared by the mel and by the round-trip test STFT→ISTFT.
     */
    fun stft(x48: FloatArray): Triple<FloatArray, FloatArray, Int> {
        val xp = reflectPad(x48, PAD)
        val t = frames(x48.size)
        val re = FloatArray(N_BINS * t); val im = FloatArray(N_BINS * t)
        val br = DoubleArray(N_FFT); val bi = DoubleArray(N_FFT)
        for (f in 0 until t) {
            val o = f * HOP
            for (i in 0 until N_FFT) { br[i] = (xp[o + i] * WINDOW[i]).toDouble(); bi[i] = 0.0 }
            fft.transform(br, bi, false)
            for (b in 0 until N_BINS) { re[b * t + f] = br[b].toFloat(); im[b * t + f] = bi[b].toFloat() }
        }
        return Triple(re, im, t)
    }

    /** Log mel [80*T] (laid out as c*T + t), T = x48.size / 512 */
    fun mel(x48: FloatArray): FloatArray {
        val xp = reflectPad(x48, PAD)
        val t = frames(x48.size)
        val out = FloatArray(N_MELS * t)
        val br = DoubleArray(N_FFT); val bi = DoubleArray(N_FFT); val mag = FloatArray(N_BINS)
        for (f in 0 until t) {
            val o = f * HOP
            for (i in 0 until N_FFT) { br[i] = (xp[o + i] * WINDOW[i]).toDouble(); bi[i] = 0.0 }
            fft.transform(br, bi, false)
            for (b in 0 until N_BINS) mag[b] = sqrt(br[b] * br[b] + bi[b] * bi[b]).toFloat()
            for (m in 0 until N_MELS) {
                val band = MEL_FB[m]; var acc = 0f
                for (k in band.w.indices) acc += band.w[k] * mag[band.lo + k]
                out[m * t + f] = ln(max(acc, LOG_FLOOR))
            }
        }
        return out
    }

    /** vocos ISTFT (same padding). [re]/[im] are laid out as [bin*T + t]; returns T*512 samples */
    fun istft(re: FloatArray, im: FloatArray, t: Int): FloatArray {
        require(re.size == N_BINS * t && im.size == N_BINS * t) { "the spectrum should have 1025×$t values" }
        val full = (t - 1) * HOP + N_FFT
        val y = DoubleArray(full); val env = DoubleArray(full)
        val br = DoubleArray(N_FFT); val bi = DoubleArray(N_FFT)
        for (f in 0 until t) {
            // Fill in the Hermitian half, then the inverse transform (torch.fft.irfft: the imaginary parts of DC and Nyquist are ignored)
            for (b in 0 until N_BINS) { br[b] = re[b * t + f].toDouble(); bi[b] = im[b * t + f].toDouble() }
            bi[0] = 0.0; bi[N_BINS - 1] = 0.0
            for (b in 1 until N_FFT / 2) { br[N_FFT - b] = br[b]; bi[N_FFT - b] = -bi[b] }
            fft.transform(br, bi, true)
            val o = f * HOP
            for (i in 0 until N_FFT) { val w = WINDOW[i].toDouble(); y[o + i] += br[i] / N_FFT * w; env[o + i] += w * w }
        }
        val n = full - 2 * PAD
        return FloatArray(n) { i -> val e = env[PAD + i]; if (e > 1e-11) (y[PAD + i] / e).toFloat() else 0f }
    }
}

/** Radix-2 complex FFT (in place, double). [inverse] doesn't apply 1/n */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { sin(2 * PI * it / n) }
    private val rev = IntArray(n)
    init {
        require(n > 1 && n and (n - 1) == 0) { "the FFT length must be a power of 2" }
        var bits = 0; while ((1 shl bits) < n) bits++
        for (i in 0 until n) { var r = 0; var v = i; repeat(bits) { r = (r shl 1) or (v and 1); v = v shr 1 }; rev[i] = r }
    }
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        val sgn = if (inverse) 1.0 else -1.0
        var size = 2
        while (size <= n) {
            val half = size / 2; val step = n / size
            var s = 0
            while (s < n) {
                var k = 0
                for (j in s until s + half) {
                    val wr = cosT[k]; val wi = sgn * sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                s += size
            }
            size *= 2
        }
    }
}

/**
 * 4th-order Linkwitz-Riley crossover (two 2nd-order Butterworth with Q=1/√2 in a row, RBJ bilinear), streaming, keeps its state between calls.
 * Low-pass and high-pass are in phase and their sum is an all-pass (flat level), so taking the lows from the original and the highs from the restored output needs no phase correction.
 */
class LinkwitzRiley4(fs: Int = BweDsp.SR, fc: Double = 8000.0) {
    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        var z1 = 0.0; var z2 = 0.0
        fun step(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun reset() { z1 = 0.0; z2 = 0.0 }
    }
    private fun bq(lp: Boolean, fs: Int, fc: Double): Biquad {
        val w = 2 * PI * fc / fs; val cw = cos(w); val al = sin(w) / (2 * (1 / sqrt(2.0)))
        val a0 = 1 + al
        return if (lp) Biquad((1 - cw) / 2 / a0, (1 - cw) / a0, (1 - cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0)
        else Biquad((1 + cw) / 2 / a0, -(1 + cw) / a0, (1 + cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0)
    }
    private val lp = arrayOf(bq(true, fs, fc), bq(true, fs, fc))
    private val hp = arrayOf(bq(false, fs, fc), bq(false, fs, fc))

    fun low(x: Float): Float = lp[1].step(lp[0].step(x.toDouble())).toFloat()
    fun high(x: Float): Float = hp[1].step(hp[0].step(x.toDouble())).toFloat()
    /** Lows from [low], highs from [high], added sample by sample (both have to be aligned already) */
    fun merge(low: FloatArray, high: FloatArray): FloatArray {
        require(low.size == high.size)
        return FloatArray(low.size) { low(low[it]) + high(high[it]) }
    }
    fun reset() { lp.forEach { it.reset() }; hp.forEach { it.reset() } }
}

/**
 * Joining blocks: every block brings len + xfade samples (covering [a, a+len+xfade), len may differ from block to block); the first xfade of them are crossfaded linearly with the tail left by the previous block
 * (the two are highly correlated, so linear gains that add up to 1 don't bulge), len samples come out, and the tail stays for the next block. If the previous block is missing this one is used as it is.
 */
class OverlapJoin(val xfade: Int) {
    private var tail: FloatArray? = null
    fun add(seg: FloatArray): FloatArray {
        require(seg.size > xfade) { "a block must be longer than the crossfade $xfade, got ${seg.size}" }
        val n = seg.size - xfade
        val out = seg.copyOf(n)
        tail?.let { t -> for (i in 0 until minOf(xfade, n)) { val w = (i + 0.5f) / xfade; out[i] = t[i] * (1 - w) + seg[i] * w } }
        tail = seg.copyOfRange(n, seg.size)
        return out
    }
    /**
     * This block is missing (not finished / failed): hand over the tail left by the previous block (it covers the first xfade samples of this one), so the caller can fade the highs out within xfade
     * instead of cutting them at the block edge. Returns null without a tail. Afterwards there is no tail (the next block isn't crossfaded; the gain ramp joins it).
     */
    fun miss(): FloatArray? { val t = tail; tail = null; return t }
    /** Call it when the next block doesn't follow the previous one: no crossfade */
    fun drop() { tail = null }
}

/**
 * Step-down state machine: the levels in the order of [levels] (e.g. LavaSR → NovaSR → plain resampling); [n] blocks in a row that take longer than their length (or an error) step one level down;
 * the last level is final; it only goes down, never up (no jumping back and forth within a session). Returns the new level, or null if nothing changed.
 */
class BweGuard<T>(private val levels: List<T>, private val n: Int = 3) {
    init { require(levels.isNotEmpty() && n >= 1) }
    private var idx = 0
    private var slow = 0
    val level: T get() = levels[idx]
    val last: Boolean get() = idx == levels.size - 1
    /** A block took [ms], the budget is [budgetMs] (block length) */
    fun onBlock(ms: Double, budgetMs: Double): T? {
        if (last) return null
        slow = if (ms > budgetMs) slow + 1 else 0
        return if (slow >= n) down() else null
    }
    /** An error steps down at once */
    fun onError(): T? = if (last) null else down()
    private fun down(): T { idx++; slow = 0; return levels[idx] }
    fun reset() { idx = 0; slow = 0 }
}

/**
 * Fixed block geometry for whole recordings (48 kHz samples). For the block [s, s+block) the model sees the window [s-ctx, s+block+xfade+ctx),
 * and [ctx, ctx+block+xfade) of the result goes to [OverlapJoin]. block, xfade and ctx are all multiples of 1536 (= 512 frame hop × factor 3 of the sample rates),
 * so the 48 kHz windows, the 16 kHz windows (NovaSR input) and the mel frames all line up. Live use has [BweGeo] (blocks as they come).
 */
class BweBlocks(val block: Int, val ctx: Int, val xfade: Int) {
    init { require(block % 1536 == 0 && ctx % 1536 == 0 && xfade % 1536 == 0 && block >= xfade) { "block / context / crossfade must be multiples of 1536" } }
    val window get() = block + xfade + 2 * ctx
    fun winStart(k: Long) = k * block - ctx
    /** The part of a window's result that is needed */
    fun keep(win: FloatArray) = win.copyOfRange(ctx, ctx + block + xfade)

    /** Whole recording: 0 outside of x; [model] takes a 48 kHz window and returns 48 kHz of the same length (only its highs are used). Returns x.size samples */
    fun runAll(x: FloatArray, model: (start: Long, win: FloatArray) -> FloatArray, progress: (Float) -> Unit = {}): FloatArray {
        val out = FloatArray(x.size)
        val join = OverlapJoin(xfade)
        val nb = ((x.size + block - 1) / block).toLong()
        for (k in 0 until nb) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val s0 = winStart(k)
            val win = FloatArray(window) { i -> val j = s0 + i; if (j in 0 until x.size) x[j.toInt()] else 0f }
            val seg = join.add(keep(model(s0, win)))
            val o = (k * block).toInt()
            System.arraycopy(seg, 0, out, o, minOf(block, out.size - o))
            progress((k + 1).toFloat() / nb)
        }
        return out
    }
}

/**
 * Block geometry for live use (48 kHz samples, one per level). Live use has no fixed block length: each [BweStream.process] brings a batch (MeanVC2: one per 120 ms),
 * and what has arrived, minus [right] on the right, rounded to [grid], becomes the block [a, b); the model sees [a-ctxL, b+xf+ctxR),
 * and [ctxL, ctxL+(b-a)+xf) of the result goes to [OverlapJoin]. The block length doesn't count towards the delay; that is only [lag] = right extension + rounding (plus the real time spent waiting for the block).
 *  - LavaSR: grid 512 (mel hop). All windows have to lie on the same frame grid: in a sandbox test, windows shifted by anything but multiples of 512 gave highs that hardly correlate with those of the whole recording
 *    (fp16 LSD 3.4 dB, SNR −3 dB), so ctxL and xf+ctxR both have to be multiples of 512.
 *  - NovaSR: grid 3 (16 kHz alignment); a wave convolution with a very small receptive field that needs no frame grid.
 */
class BweGeo(val grid: Int, val ctxL: Int, val ctxR: Int, val xf: Int) {
    init {
        require(grid >= 1 && ctxL >= 0 && ctxR >= 0 && xf > 0) { "the values must not be negative, and the crossfade must be > 0" }
        require(ctxL % grid == 0 && (xf + ctxR) % grid == 0) { "the left context and crossfade+right context must be multiples of $grid" }
    }
    /** Input still needed to the right of a block: crossfade + right context */
    val right get() = xf + ctxR
    /** How many samples the output lags behind the input: right extension + at most grid-1 from rounding */
    val lag get() = right + grid - 1
    /** How far a block can reach when the input goes up to [end] (a multiple of grid) */
    fun cut(end: Long) = Math.floorDiv(end - right, grid.toLong()) * grid
    /** The needed part of a window */
    fun keep(win: FloatArray, len: Int) = win.copyOfRange(ctxL, ctxL + len + xf)
    val ms get() = "left ${ctxL * 1000 / BweDsp.SR}ms / right ${ctxR * 1000 / BweDsp.SR}ms / crossfade ${xf * 1000 / BweDsp.SR}ms"
}
