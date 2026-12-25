package com.taocrypt.micmask

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Spectral-gate noise reduction, modelled on the "stationary + noise sample" mode of TorchGate (MIT, the input/output noise reduction of RVC realtime_gui):
 * STFT → per-bin noise dB mean + nStd (2.5; synthetic harmonics + white noise test: noise floor -17 dB, voiced-segment SNR 17.4→12.2) times the standard deviation as threshold → keep what is above the threshold → mask attenuated by prop
 * → triangular-kernel smoothing over frequency and time → multiply back onto the spectrum → iSTFT.
 * Without a noise sample the original uses the mean and standard deviation of "this segment itself": when speech takes up over 40% of the segment the threshold rises above the speech and suppresses it too
 * (synthetic harmonics test SNR 15→3 dB). Here it is replaced by a noise spectrum tracked across calls: follows quickly when below the estimate, rises slowly when above (about 5 s); the variance is tracked the same way.
 * In frames with a tone (spectral flatness < 0.2) bins above the threshold aren't learned, so that steady speech or singing doesn't slowly become "noise";
 * but a bin whose energy stays steady for about [STEADY_SEC] seconds (within [STEADY_DB] of its own short-term mean) counts as a steady tone
 * (mains hum, fan or device whine), is learned after all and rises faster, so such noise is still pressed down within seconds.
 * Differences from the original: n_fft is 2048 (original RVC realtime uses 4×480=1920; a power of 2 here avoids Bluestein), hop 512;
 * the smoothing kernel is separable, applied as two 1-D convolutions over rows and columns.
 * Not thread-safe: each processing thread uses its own instance.
 */
class TorchGate(
    private val sr: Int = 48000,
    private val nFft: Int = 2048,
    private val prop: Float = 0.9f,
    private val nStd: Float = 2.5f,
    freqSmoothHz: Float = 100f,
    timeSmoothMs: Float = 50f,
) {
    private val hop = nFft / 4
    private val nBin = nFft / 2 + 1
    private val win = FloatArray(nFft) { (0.5 - 0.5 * cos(2 * PI * it / nFft)).toFloat() }   // periodic Hann, same as torch.hann_window
    private val kF = tri((freqSmoothHz / (sr / (nFft / 2f))).toInt())
    private val kT = tri((timeSmoothMs / (hop * 1000f / sr)).toInt())
    private val cosT = DoubleArray(nFft / 2) { cos(-2 * PI * it / nFft) }
    private val sinT = DoubleArray(nFft / 2) { sin(-2 * PI * it / nFft) }
    /** Noise spectrum: per-bin dB mean and mean square (tracked continuously); null = no estimate yet */
    private var nMean: FloatArray? = null
    private val nVar = FloatArray(nBin) { 30f }
    /** Per bin: short-term dB mean (about 0.2 s) and number of steady frames, to recognize steady tones */
    private val steadyRef = FloatArray(nBin)
    private val steadyRun = IntArray(nBin)
    private var steadyInit = false
    private val steadyFrames = (STEADY_SEC * sr / hop).toInt()
    private val rev = IntArray(nFft / 2).also { r ->
        val bits = Integer.numberOfTrailingZeros(nFft)
        for (i in r.indices) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    /** torch: cat(linspace(0,1,n+1), linspace(1,0,n+2))[1:-1], the 1-D triangular kernel before normalisation (outer product then normalised as a whole = each 1-D kernel normalised separately) */
    private fun tri(n: Int): FloatArray {
        if (n < 1) return floatArrayOf(1f)
        val a = FloatArray(n + 1) { it.toFloat() / n } + FloatArray(n + 2) { 1f - it.toFloat() / (n + 1) }
        val k = a.copyOfRange(1, a.size - 1)
        val s = k.sum(); for (i in k.indices) k[i] /= s
        return k
    }

    // The two samples half a transform apart land at adjacent bit-reversed
    // indices. Callers perform the length-2 butterfly while loading this pair.
    private fun fft(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        val n = nFft
        var len = 4
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]; val wi = if (inv) -sinT[k * step] else sinT[k * step]
                    val a = i + k; val b = a + half
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }

    private inner class Workspace(val length: Int) {
        val frames = 1 + length / hop
        val padded = FloatArray(length + nFft)
        val spectrumRe = Array(frames) { FloatArray(nBin) }
        val spectrumIm = Array(frames) { FloatArray(nBin) }
        val mask = Array(frames) { FloatArray(nBin) }
        val noiseLike = BooleanArray(frames)
        val re = DoubleArray(nFft)
        val im = DoubleArray(nFft)
        val row = FloatArray(nBin)
        val output = DoubleArray(padded.size)
        // For a fixed input length every block overlaps the exact same windows.
        val windowSum = DoubleArray(padded.size).also { sum ->
            for (f in 0 until frames) for (i in win.indices) sum[f * hop + i] += (win[i] * win[i]).toDouble()
        }
    }
    private var workspace: Workspace? = null

    fun reset() { nMean = null; nVar.fill(30f); steadyRun.fill(0); steadyInit = false }

    /** Returns the denoised new array, same length as x. learnFrom: only frames from this sample position on update the noise spectrum (earlier ones are context already learned last time) */
    fun process(x: FloatArray, learnFrom: Int = 0): FloatArray = process(x, learnFrom, FloatArray(x.size))

    /** All reads of x finish before reconstruction writes output, so the live synth can filter its owned wave in place. */
    fun process(x: FloatArray, learnFrom: Int = 0, output: FloatArray): FloatArray {
        require(output.size == x.size)
        return processRange(x, 0, learnFrom, output, 0)
    }

    /** Update the denoised window in place. The FFT context is bounded by the
     * actual overlap; a skipped block can leave fewer than nFft samples or none. */
    internal fun appendWindow(x: FloatArray, history: FloatArray, advance: Int, fresh: Boolean): FloatArray {
        require(x !== history && x.size == history.size && x.size >= nFft && advance > 0)
        val count = if (fresh) x.size else minOf(advance, x.size)
        val overlap = x.size - count
        val context = minOf(nFft, overlap)
        if (overlap > 0) history.copyInto(history, 0, count, x.size)
        return processRange(x, overlap - context, if (fresh) nFft else context, history, context)
    }

    private fun processRange(x: FloatArray, start: Int, learnFrom: Int, output: FloatArray, skip: Int): FloatArray {
        val n = x.size - start
        if (n < nFft / 2 + 1) {
            if (x !== output) x.copyInto(output, start + skip, start + skip)
            return output
        }
        val pad = nFft / 2
        val work = workspace?.takeIf { it.length == n } ?: Workspace(n).also { workspace = it }
        // center=True, reflect padding
        val xp = work.padded
        x.copyInto(xp, pad, start)
        for (i in 0 until pad) {
            xp[i] = x[start + pad - i]
            xp[pad + n + i] = x[x.size - 2 - i]
        }
        val nFr = work.frames
        val sRe = work.spectrumRe; val sIm = work.spectrumIm
        val mask = work.mask   // Each dB row is consumed once, then overwritten with its mask.
        val re = work.re; val im = work.im
        for (f in 0 until nFr) {
            val o = f * hop
            for (i in 0 until pad) {
                val a = (xp[o + i] * win[i]).toDouble()
                val b = (xp[o + i + pad] * win[i + pad]).toDouble()
                val j = rev[i]
                re[j] = a + b
                re[j + 1] = a - b
            }
            im.fill(0.0)
            fft(re, im, false)
            var powerSum = 0.0
            var logPowerSum = 0.0
            for (k in 0 until nBin) {
                sRe[f][k] = re[k].toFloat(); sIm[f][k] = im[k].toFloat()
                val a = sqrt(re[k] * re[k] + im[k] * im[k])
                val d = (20 * log10(a + 1.1920929e-7)).toFloat()
                mask[f][k] = d
                powerSum += a * a
                logPowerSum += mask[f][k] / 10.0
            }
            // Broadband frames can still update the estimate after silence.
            work.noiseLike[f] = powerSum > 1e-16 &&
                10.0.pow(logPowerSum / nBin) / (powerSum / nBin) >= .2
        }
        // Noise spectrum: first initialised from the lowest 20% of frames per bin in this segment; afterwards frame by frame (new frames only), fast follow below the mean, slow rise above it
        val mean = nMean ?: run {
            val sorted = FloatArray(nFr)
            FloatArray(nBin) { k ->
                for (f in 0 until nFr) sorted[f] = mask[f][k]
                sorted.sort()
                sorted[nFr / 5]
            }.also { nMean = it }
        }
        val f0 = ((learnFrom + pad - nFft / 2) / hop).coerceIn(0, nFr)
        if (!steadyInit && f0 < nFr) { mask[minOf(maxOf(f0, pad / hop), nFr - 1)].copyInto(steadyRef); steadyRun.fill(0); steadyInit = true }
        for (f in 0 until nFr) {
            val row = mask[f]
            val interior = f * hop >= pad && f * hop + nFft <= pad + n
            for (k in 0 until nBin) {
                val d = row[k]
                val th = mean[k] + nStd * sqrt(nVar[k])
                row[k] = prop * ((if (d > th) 1f else 0f) - 1f) + 1f
                if (f < f0) continue
                // Count steadiness on new frames only (context frames were counted last time); frames whose window touches the mirrored ends are distorted: neither count nor reset
                if (interior) {
                    val dev = d - steadyRef[k]
                    steadyRun[k] = if (dev <= STEADY_DB && dev >= -STEADY_DB) steadyRun[k] + 1 else 0
                    steadyRef[k] += 0.05f * dev
                }
                val steady = steadyRun[k] >= steadyFrames
                if (d <= th || work.noiseLike[f] || steady) {
                    val e = d - mean[k]
                    // A frame is about 10.7 ms: down in about 0.1 s, up in about 5 s; bins known to be steady tones rise in about 0.5 s (the steady time was the waiting)
                    val a = if (e < 0) 0.1f else if (steady && d > th) 0.02f else 0.002f
                    mean[k] += a * e
                    if (e < 12f) nVar[k] += 0.02f * (e * e - nVar[k]).coerceIn(-50f, 50f)
                }
            }
        }
        // Smoothing: along frequency first, then time. The original conv2d zero padding lowers the mask at segment start/end and at the high/low frequency edges; with streaming per-segment processing those ends are block boundaries, so edge replication is used instead
        val tmp = work.row; val hf = kF.size / 2
        for (f in 0 until nFr) {
            val row = mask[f]
            tmp.fill(0f)
            for (j in kF.indices) {
                val offset = j - hf
                val first = (-offset).coerceIn(0, nBin)
                val end = (nBin - offset).coerceIn(0, nBin)
                val w = kF[j]
                for (k in 0 until first) tmp[k] += row[0] * w
                for (k in first until end) tmp[k] += row[k + offset] * w
                for (k in end until nBin) tmp[k] += row[nBin - 1] * w
            }
            tmp.copyInto(row)
        }
        // iSTFT: windowed overlap-add, divided by the sum of squared windows
        val out = work.output; out.fill(0.0)
        val wsum = work.windowSum
        val ht = kT.size / 2
        // Context spectra still contribute to smoothing. Only skip inverse
        // transforms whose entire overlap-add support precedes the new data.
        val firstFrame = maxOf(0, Math.floorDiv(pad + skip - nFft, hop) + 1)
        for (f in firstFrame until nFr) {
            tmp.fill(0f)
            for (j in kT.indices) {
                val row = mask[(f + j - ht).coerceIn(0, nFr - 1)]
                val w = kT[j]
                for (k in 0 until nBin) tmp[k] += row[k] * w
            }
            // Second member of (k, k + pad) is the conjugate of pad - k.
            // DC and Nyquist are both real. Preserve Float rounding before adding.
            val real = sRe[f]
            val imag = sIm[f]
            val dc = (real[0] * tmp[0]).toDouble()
            val nyquist = (real[pad] * tmp[pad]).toDouble()
            re[0] = dc + nyquist
            re[1] = dc - nyquist
            im[0] = 0.0
            im[1] = 0.0
            for (k in 1 until pad) {
                val other = pad - k
                val a = (real[k] * tmp[k]).toDouble()
                val b = (real[other] * tmp[other]).toDouble()
                val c = (imag[k] * tmp[k]).toDouble()
                val d = (imag[other] * tmp[other]).toDouble()
                val j = rev[k]
                re[j] = a + b
                re[j + 1] = a - b
                im[j] = c - d
                im[j + 1] = c + d
            }
            fft(re, im, true)
            val o = f * hop
            for (i in 0 until nFft) out[o + i] += re[i] / nFft * win[i]
        }
        for (i in skip until n) {
            val j = i + pad
            output[start + i] = if (wsum[j] > 1e-8) (out[j] / wsum[j]).toFloat() else 0f
        }
        return output
    }

    companion object {
        /** Seconds a bin's energy has to stay steady to be learned as steady noise */
        const val STEADY_SEC = 5f
        /** "Steady": at most this many dB away from its own mean over about 0.2 s */
        const val STEADY_DB = 2f
    }
}
