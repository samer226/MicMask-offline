package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import micmask.core.Resample3
import java.nio.FloatBuffer

/**
 * ORT wrappers for the high-frequency models (no Android, also run with desktop ORT; the caller builds the sessions, passes them in and closes them).
 *
 * LavaSR v2: mel [1,80,T] → real, imag [1,1025,T] (the graph already contains exp, the limit 1e3 and cos / sin); mel and ISTFT are done here ([BweDsp]).
 * NovaSR: 16 kHz wave [1,1,N] → 48 kHz [1,1,3N−4], 4 points are added at the end to make 3N. Input and output names: the first input and the first output of the session.
 */
class LavaModel(private val env: OrtEnvironment, private val s: OrtSession) : BweModel {
    private val inName = s.inputNames.first()
    override fun run(win48: FloatArray, win16: FloatArray): FloatArray {
        require(win48.size % BweDsp.HOP == 0) { "the window length must be a multiple of 512" }
        val t = win48.size / BweDsp.HOP
        val mel = BweDsp.mel(win48)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), longArrayOf(1, BweDsp.N_MELS.toLong(), t.toLong())).use { x ->
            s.run(mapOf(inName to x)).use { r ->
                val re = (r.get(0) as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
                val im = (r.get(1) as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
                return BweDsp.istft(re, im, t)
            }
        }
    }
}

class NovaModel(private val env: OrtEnvironment, private val s: OrtSession) : BweModel {
    private val inName = s.inputNames.first()
    companion object {
        /** Points NovaSR's output is short of 3N (measured 3N−4, the same in upstream's PyTorch) */
        const val SHORT = 4
        /**
         * How far NovaSR's output is ahead of Resample3.Up (48 kHz samples, positive = NovaSR is early).
         * Sandbox measurement (first 4 s of src_male16, peak of the cross-correlation in the lows), see BweSr's commit message; only when aligned do the phases of both match around 8 kHz.
         */
        const val LEAD = 35
    }
    override fun run(win48: FloatArray, win16: FloatArray): FloatArray {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(win16), longArrayOf(1, 1, win16.size.toLong())).use { x ->
            s.run(mapOf(inName to x)).use { r ->
                val b = (r.get(0) as OnnxTensor).floatBuffer
                val y = FloatArray(b.remaining()).also { b.get(it) }
                // Fill up to 3N and align to Resample3.Up using LEAD
                return FloatArray(win48.size) { i -> val j = i - LEAD; if (j in y.indices) y[j] else 0f }
            }
        }
    }
}

/** Whole recordings (recording conversion, preview after extracting): 16 kHz → 48 kHz, lows = Resample3.Up, highs = [model], joined with LR4 at 8 kHz */
object BweOffline {
    /** Block length for recordings ≈ 9.98 s (a multiple of 1536): a very long recording in one run makes T huge and needs a lot of memory, so it runs in blocks with context on both sides and crossfades */
    const val BLOCK = 1536 * 312
    const val CTX = 1536 * 10       // 320 ms
    const val XFADE = 1536          // 32 ms

    /** [model] null = plain resampling. Returns 3 × the input samples */
    fun process(pcm16k: FloatArray, model: BweModel?, progress: (Float) -> Unit = {}): FloatArray {
        val up = Resample3.Up().process(pcm16k)
        if (model == null) return up
        val geo = BweBlocks(BLOCK, CTX, XFADE)
        val hf = geo.runAll(up, { s0, w48 ->
            val w16 = FloatArray(w48.size / 3) { i -> val j = s0 / 3 + i; if (j in 0 until pcm16k.size) pcm16k[j.toInt()] else 0f }
            model.run(w48, w16)
        }, progress)
        return LinkwitzRiley4().merge(up, hf)
    }
}
