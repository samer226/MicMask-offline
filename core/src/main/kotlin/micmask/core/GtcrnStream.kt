package micmask.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * GTCRN streaming speech enhancement (16 kHz). Model: stream/onnx_models/gtcrn.onnx from Xiaobin-Rong/gtcrn (MIT, 352 KB,
 * SHA-256 f648b02f…ad17); the streaming wiring follows the approach of sk2andy/android-realtime-voice-isolation (MIT), with our own code.
 *
 * STFT: 512-point sqrt-Hann (periodic), hop 256, one inference per hop, three cache tensors (conv / tra / inter) are carried across hops.
 * Output is **aligned with the input by sample index**: output i is the denoised value of input i, it just has to wait until the frame containing it has been overlap-added:
 * after N samples are fed in, the finalized output is the first floor(N / 256) × 256 − 256 samples, so finalization lags the input by 256 + (N mod 256) samples
 * (16–32 ms). [dry] = proportion of the original sound mixed back (original at the same index as the output, 0..1).
 *
 * No memory allocation while processing (inference uses preallocated direct buffers + pinned outputs, with alternating double-buffered caches). Not thread-safe: one instance per thread.
 */
class GtcrnStream(private val model: Model) : AutoCloseable {
    /** One frame of inference: [mix] / [enh] are both 257 frequency bins interleaved as (re, im); the model keeps and advances its own streaming caches internally */
    interface Model : AutoCloseable {
        fun step(mix: FloatArray, enh: FloatArray)
        fun reset()
    }

    companion object {
        const val SR = 16_000
        const val N_FFT = 512
        const val HOP = 256
        const val BINS = N_FFT / 2 + 1
        /** Lower bound of the finalization lag (samples): overlap-add waits for the second half of the window; plus the wait to fill one hop (0..255) */
        const val OLA_DELAY = N_FFT - HOP
        const val RESOURCE = "/micmask/gtcrn.onnx"

        fun readModel(): ByteArray = checkNotNull(GtcrnStream::class.java.getResourceAsStream(RESOURCE)) { "$RESOURCE is missing" }
            .use { it.readBytes() }
    }

    @Volatile var dry = 0.25f
    /** Number of frames bypassed because of non-finite values (NaN / Inf) */
    var badFrames = 0L; private set
    /** Number of frames done */
    var frames = 0L; private set

    private val win = FloatArray(N_FFT) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }
    private val cosT = DoubleArray(N_FFT / 2) { cos(-2 * PI * it / N_FFT) }
    private val sinT = DoubleArray(N_FFT / 2) { sin(-2 * PI * it / N_FFT) }
    private val rev = IntArray(N_FFT).also { r ->
        val bits = Integer.numberOfTrailingZeros(N_FFT)
        for (i in 0 until N_FFT) r[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val buf = FloatArray(N_FFT)          // the last 512 input samples
    private var fill = 0                         // samples received in the current hop (written at buf[256 + fill])
    private val ola = FloatArray(N_FFT)
    private val re = DoubleArray(N_FFT)
    private val im = DoubleArray(N_FFT)
    private val mix = FloatArray(BINS * 2)
    private val enh = FloatArray(BINS * 2)

    fun reset() {
        buf.fill(0f); fill = 0; ola.fill(0f); frames = 0; model.reset()
    }

    /**
     * Feed x[off until off+len], write the newly finalized output to out[outOff..], and return the count written (≤ len + 255, the caller reserves len + HOP).
     * The finalized part of the first frame corresponds to before the input began (all zeros) and is discarded, so the output stream is index-aligned with the input stream.
     */
    fun process(x: FloatArray, off: Int, len: Int, out: FloatArray, outOff: Int): Int {
        var i = off; val end = off + len; var o = outOff
        while (i < end) {
            val m = minOf(HOP - fill, end - i)
            System.arraycopy(x, i, buf, HOP + fill, m)
            fill += m; i += m
            if (fill == HOP) {
                fill = 0
                val first = frames == 0L
                frame()
                if (!first) {
                    val d = dry; val w = 1f - d
                    for (k in 0 until HOP) out[o + k] = w * ola[k] + d * buf[k]   // first half of buf = the original sound at the same index as the finalized output
                    o += HOP
                }
                // Shift: the first half of the OLA has been output; slide the input window by one hop
                System.arraycopy(ola, HOP, ola, 0, HOP); java.util.Arrays.fill(ola, HOP, N_FFT, 0f)
                System.arraycopy(buf, HOP, buf, 0, HOP)
            }
        }
        return o - outOff
    }

    private fun frame() {
        for (k in 0 until N_FFT) { re[k] = (buf[k] * win[k]).toDouble(); im[k] = 0.0 }
        fft(false)
        for (b in 0 until BINS) { mix[2 * b] = re[b].toFloat(); mix[2 * b + 1] = im[b].toFloat() }
        model.step(mix, enh)
        frames++
        var finite = true
        for (v in enh) if (!v.isFinite()) { finite = false; break }
        if (!finite) {
            // Model diverged: clear the caches, output this frame unchanged (mask = 1)
            badFrames++; model.reset(); System.arraycopy(mix, 0, enh, 0, mix.size)
        }
        for (b in 0 until BINS) { re[b] = enh[2 * b].toDouble(); im[b] = enh[2 * b + 1].toDouble() }
        im[0] = 0.0; im[N_FFT / 2] = 0.0
        for (b in 1 until N_FFT / 2) { re[N_FFT - b] = re[b]; im[N_FFT - b] = -im[b] }
        fft(true)
        for (k in 0 until N_FFT) ola[k] += (re[k] / N_FFT).toFloat() * win[k]
    }

    private fun fft(inv: Boolean) {
        val n = N_FFT
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        var len = 2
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

    override fun close() = model.close()
}

/**
 * ORT session of GTCRN (CPU, single thread, no NNAPI / QNN). Inputs and outputs are all preallocated direct buffers: one each for mix / enh,
 * two copies of each of the three caches used alternately (this frame reads A and writes B, the next reads B and writes A), with pinned outputs so ORT writes straight into them.
 */
class GtcrnOrt(private val env: OrtEnvironment, model: ByteArray, options: OrtSession.SessionOptions? = null) : GtcrnStream.Model {
    private val ownOpts = options == null
    private val opts = options ?: OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1); setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val session: OrtSession = env.createSession(model, opts)

    private class T(env: OrtEnvironment, shape: LongArray) : AutoCloseable {
        val n = shape.fold(1L) { a, b -> a * b }.toInt()
        val buf: FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val t: OnnxTensor = OnnxTensor.createTensor(env, buf, shape)
        fun zero() { for (i in 0 until n) buf.put(i, 0f) }
        override fun close() = t.close()
    }
    private val sMix = longArrayOf(1, 257, 1, 2)
    private val sConv = longArrayOf(2, 1, 16, 16, 33)
    private val sTra = longArrayOf(2, 3, 1, 1, 16)
    private val sInter = longArrayOf(2, 1, 33, 16)
    private val mixT = T(env, sMix)
    private val enhT = T(env, sMix)
    private val conv = arrayOf(T(env, sConv), T(env, sConv))
    private val tra = arrayOf(T(env, sTra), T(env, sTra))
    private val inter = arrayOf(T(env, sInter), T(env, sInter))
    private val ins = Array(2) { p -> mapOf("mix" to mixT.t, "conv_cache" to conv[p].t, "tra_cache" to tra[p].t, "inter_cache" to inter[p].t) }
    private val outs = Array(2) { p -> val q = 1 - p
        mapOf("enh" to enhT.t, "conv_cache_out" to conv[q].t, "tra_cache_out" to tra[q].t, "inter_cache_out" to inter[q].t) }
    private var cur = 0

    init { reset() }

    override fun step(mix: FloatArray, enh: FloatArray) {
        val mb = mixT.buf; for (i in mix.indices) mb.put(i, mix[i])
        // Pinned outputs belong to the caller; closing Result does not release them
        session.run(ins[cur], outs[cur]).close()
        cur = 1 - cur
        val eb = enhT.buf; for (i in enh.indices) enh[i] = eb.get(i)
    }

    override fun reset() {
        for (p in 0..1) { conv[p].zero(); tra[p].zero(); inter[p].zero() }
        cur = 0
    }

    override fun close() {
        runCatching { session.close() }
        listOf(mixT, enhT, *conv, *tra, *inter).forEach { runCatching { it.close() } }
        if (ownOpts) runCatching { opts.close() }
    }
}
