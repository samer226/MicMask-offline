package com.taocrypt.micmask

import android.content.Context
import java.io.File

/**
 * Preview sample and WAV output for MeanVC2 (used by the preview on the "Extract voice" page).
 * Input: built-in CC0 male voice (assets/meanvc2/src_male16.pcm, 16 kHz mono int16 LE).
 * The former MeanVC2 speed test (MeanVc2Bench) was removed together with its entry in the settings; only the two functions the preview still uses are left.
 */
object MeanVc2Clip {
    internal fun source(ctx: Context): FloatArray {
        val b = ctx.assets.open("meanvc2/src_male16.pcm").use { it.readBytes() }
        return FloatArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() / 32768f }
    }

    internal fun writeWav(f: File, pcm: ByteArray, sr: Int = MeanVc2Stream.SR) {
        val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + pcm.size); h.put("WAVEfmt ".toByteArray()); h.putInt(16)
        h.putShort(1); h.putShort(1); h.putInt(sr); h.putInt(sr * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(pcm.size)
        f.outputStream().use { it.write(h.array()); it.write(pcm) }
    }
}
