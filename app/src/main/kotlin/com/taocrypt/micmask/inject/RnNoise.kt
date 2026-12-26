package com.taocrypt.micmask.inject

/**
 * JNI wrapper of RNNoise v0.1.1 (Xiph, BSD-3-Clause, source and license in app/src/main/cpp/rnnoise/).
 * 48 kHz mono, 480 samples (10 ms) per frame; the algorithm's output is one frame (10 ms) behind the input.
 * When the native library fails to load (very few devices / processes), [available] = false and the caller skips noise reduction.
 */
class RnNoise {
    companion object {
        const val FRAME = 480
        val available: Boolean by lazy { runCatching { System.loadLibrary("micmask_vocoder"); nCreate().also { if (it != 0L) nDestroy(it) } != 0L }.getOrDefault(false) }
        @JvmStatic private external fun nCreate(): Long
        @JvmStatic private external fun nDestroy(h: Long)
        @JvmStatic private external fun nProcess(h: Long, buf: FloatArray): Float
    }

    private var h = if (available) nCreate() else 0L
    val ok get() = h != 0L

    /** Process one frame of 480 floats (-1..1) in place, returns the voice probability 0..1 */
    fun process(frame: FloatArray): Float = if (h != 0L) nProcess(h, frame) else 1f

    fun release() { if (h != 0L) { nDestroy(h); h = 0L } }
}
