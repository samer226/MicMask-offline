package micmask.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.abs

/**
 * Minimal WAV read/write.
 * Read: supports PCM 8/16/24/32-bit integer and IEEE float32, mono/multichannel (automatically downmixed to mono).
 * Write: 8 / 16 / 24-bit PCM or 32-bit float.
 */
object Wav {

    class Data(val samples: FloatArray, val sampleRate: Int)

    fun read(file: File): Data = read(file.readBytes())

    fun read(bytes: ByteArray): Data {
        var pos = 0
        require(bytes.size >= 12) { "the file is too small, not a WAV" }
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") { "the RIFF header is missing" }
        require(String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "the WAVE header is missing" }
        pos = 12

        var fmtCode = 1
        var channels = 1
        var sampleRate = 16000
        var bitsPerSample = 16
        var dataOffset = -1
        var dataLen = 0

        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = leInt(bytes, pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    fmtCode = leShort(bytes, body).toInt()
                    channels = leShort(bytes, body + 2).toInt()
                    sampleRate = leInt(bytes, body + 4)
                    bitsPerSample = leShort(bytes, body + 14).toInt()
                }
                "data" -> {
                    dataOffset = body
                    dataLen = size
                    if (dataLen <= 0 || body + dataLen > bytes.size) dataLen = bytes.size - body
                }
            }
            // chunks are aligned to even byte boundaries
            pos = body + size + (size and 1)
        }
        require(dataOffset >= 0) { "no data chunk found" }
        require(sampleRate > 0 && channels > 0) { "invalid fmt information" }

        val bytesPerSample = bitsPerSample / 8
        val frameCount = dataLen / (bytesPerSample * channels)
        val out = FloatArray(frameCount)
        val bb = ByteBuffer.wrap(bytes, dataOffset, dataLen).order(ByteOrder.LITTLE_ENDIAN)

        for (f in 0 until frameCount) {
            var acc = 0f
            for (c in 0 until channels) {
                acc += when {
                    fmtCode == 3 && bitsPerSample == 32 -> bb.getFloat()
                    bitsPerSample == 16 -> bb.getShort().toFloat() / 32768f
                    bitsPerSample == 24 -> {
                        val b0 = bb.get().toInt() and 0xFF
                        val b1 = bb.get().toInt() and 0xFF
                        val b2 = bb.get().toInt()
                        ((b2 shl 16) or (b1 shl 8) or b0).toFloat() / 8388608f
                    }
                    bitsPerSample == 32 -> bb.getInt().toFloat() / 2147483648f
                    bitsPerSample == 8 -> ((bb.get().toInt() and 0xFF) - 128).toFloat() / 128f
                    else -> throw IllegalArgumentException("unsupported bit depth: $bitsPerSample")
                }
            }
            out[f] = acc / channels
        }
        return Data(out, sampleRate)
    }

    /** Write a mono WAV scaled to [peak]; [bits] = 8, 16 or 24 (PCM) or 32 (float) */
    fun write(file: File, samples: FloatArray, sampleRate: Int, peak: Float = 0.95f, bits: Int = 16) {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes(samples, sampleRate, peak, bits))
    }

    fun bytes(samples: FloatArray, sampleRate: Int, peak: Float = 0.95f, bits: Int = 16): ByteArray {
        require(bits == 8 || bits == 16 || bits == 24 || bits == 32) { "bits $bits" }
        var maxAbs = 1e-12f
        for (s in samples) if (abs(s) > maxAbs) maxAbs = abs(s)
        val gain = peak / maxAbs

        val bytesPer = bits / 8
        val dataLen = samples.size * bytesPer
        val pad = dataLen and 1   // chunks are aligned to even byte boundaries
        val bb = ByteBuffer.allocate(44 + dataLen + pad).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataLen + pad)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(if (bits == 32) 3 else 1)   // IEEE float / PCM
        bb.putShort(1)            // mono
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * bytesPer)
        bb.putShort(bytesPer.toShort())
        bb.putShort(bits.toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataLen)
        for (s in samples) {
            val v = (s * gain).coerceIn(-1f, 1f)
            when (bits) {
                8 -> bb.put((Math.round(v * 128f).coerceAtMost(127) + 128).toByte())   // unsigned, unlike the others
                16 -> bb.putShort((v * 32767f).toInt().toShort())
                24 -> { val i = (v * 8388607f).toInt(); bb.put(i.toByte()); bb.put((i shr 8).toByte()); bb.put((i shr 16).toByte()) }
                else -> bb.putFloat(v)
            }
        }
        return bb.array()
    }

    // ---- raw binary helpers (for aligning with baselines exported from Python) ----

    fun readF32(file: File, count: Int): FloatArray {
        val bytes = file.readBytes()
        require(bytes.size >= count * 4) { "${file.name}: expected $count f32 values, found only ${bytes.size / 4}" }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fb = bb.asFloatBuffer()
        val out = FloatArray(count)
        fb.get(out)
        return out
    }

    fun writeF32(file: File, arr: FloatArray) {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(arr)
        file.parentFile?.mkdirs()
        file.writeBytes(bb.array())
    }

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leShort(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    @Suppress("unused")
    private fun unusedFloatBuffer(fb: FloatBuffer, sb: ShortBuffer) = Unit
}
