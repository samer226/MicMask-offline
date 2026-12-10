package com.taocrypt.micmask

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import micmask.core.Resampler
import micmask.core.Wav
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.max

/**
 * Audio input and output.
 *
 * Input: WAV is parsed directly; mp3/m4a/aac/flac/ogg are decoded to PCM via MediaExtractor + MediaCodec.
 *       After decoding, everything is downmixed to mono and resampled to 16k (the input sample rate of HuBERT / RMVPE).
 * Output: 40k mono WAV; saved to the system "Music/MicMask" first, falling back to the app's external private directory on failure.
 */
object AudioIo {

    const val TARGET_SR = 16000

    class Decoded(val samples: FloatArray, val sampleRate: Int, val originRate: Int, val sourceName: String)

    fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) return c.getString(idx) ?: "audio"
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "audio"
    }

    /** Decode any audio the system can decode; returns 16k mono float */
    fun decodeTo16k(ctx: Context, uri: Uri): Decoded {
        val name = displayName(ctx, uri)
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException(tr("无法读取所选文件"))

        // 1) WAV is parsed by ourselves, the sample rate is kept as is
        val isWav = bytes.size > 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE"

        val raw: FloatArray
        val sr: Int
        if (isWav) {
            val d = Wav.read(bytes)
            raw = d.samples
            sr = d.sampleRate
        } else {
            val tmp = File(ctx.cacheDir, "in_${System.currentTimeMillis()}")
            tmp.writeBytes(bytes)
            try {
                val d = decodeWithCodec(tmp)
                raw = d.first
                sr = d.second
            } finally {
                tmp.delete()
            }
        }

        val mono16k = if (sr == TARGET_SR) raw else Resampler.convert(raw, sr, TARGET_SR)
        return Decoded(preprocess16k(mono16k), TARGET_SR, sr, name)
    }

    /**
     * Unified preprocessing at the front of the pipeline: DC removal + peak normalization to 0.95.
     *
     * Recording and file decoding must go through the same processing; otherwise the same person "recorded in" and "picked from a file"
     * would get features of different amplitude, and the voice-changing results would not match.
     *
     * @param inPlace when true, rewrites the passed array directly (saves a copy when the audio comes from a local variable)
     * @param maxGain gain cap. Normalization itself blindly amplifies to 0.95; a recording that is "almost all noise floor"
     *   (the user said nothing, the mic was muted) would get its noise pushed to full scale, and feeding that to RVC yields pure noise.
     *   The recording path passes a cap (about +30dB) to hold this in check; the file path has no limit.
     */
    fun preprocess16k(
        samples: FloatArray,
        inPlace: Boolean = true,
        maxGain: Float = Float.MAX_VALUE,
    ): FloatArray {
        val out = if (inPlace) samples else samples.copyOf()
        var mean = 0.0
        for (v in out) mean += v
        mean /= max(1, out.size)
        var peak = 1e-6f
        for (v in out) {
            val a = abs(v - mean).toFloat()
            if (a > peak) peak = a
        }
        val gain = (0.95f / peak).coerceAtMost(maxGain)
        val meanF = mean.toFloat()
        for (i in out.indices) out[i] = (out[i] - meanF) * gain
        return out
    }

    /** After MediaExtractor + MediaCodec decodes PCM16, convert to mono float */
    private fun decodeWithCodec(file: File): Pair<FloatArray, Int> {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                trackIndex = i; format = f; break
            }
        }
        require(trackIndex >= 0 && format != null) { tr("文件里没有音频轨道") }
        extractor.selectTrack(trackIndex)

        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val out = ArrayList<Short>(1 shl 18)
        val info = MediaCodec.BufferInfo()
        var sawInputEos = false
        var sawOutputEos = false
        var srcBuf: ByteBuffer? = null

        while (!sawOutputEos) {
            if (!sawInputEos) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)!!
                    val sz = extractor.readSampleData(inBuf, 0)
                    if (sz < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        sawInputEos = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val nf = codec.outputFormat
                sampleRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else if (outIdx >= 0) {
                if (info.size > 0) {
                    val buf = codec.getOutputBuffer(outIdx)!!
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    srcBuf = buf
                    val sb: ShortBuffer = buf.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (sb.hasRemaining()) out.add(sb.get())
                }
                codec.releaseOutputBuffer(outIdx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawOutputEos = true
            }
        }
        srcBuf?.clear()
        codec.stop(); codec.release(); extractor.release()

        val ch = max(1, channels)
        val frames = out.size / ch
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var acc = 0f
            for (c in 0 until ch) acc += out[f * ch + c] / 32768f
            mono[f] = acc / ch
        }
        return mono to sampleRate
    }

    /** Recording directory: external private directory/recordings (falls back to internal when external is unavailable) */
    fun recordingsDir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "recordings").also { it.mkdirs() }

    /**
     * Writes a WAV only into the app's private directory (not into the system media library).
     *
     * For "intermediate material" such as recordings: the user does not need to see dozens of test recording clips in the system music app,
     * but must be able to play them back in the app and use them as input again.
     */
    fun saveLocalWav(
        ctx: Context,
        samples: FloatArray,
        sampleRate: Int,
        subDir: String,
        baseName: String,
        normalize: Boolean = true,
        maxGain: Float = Float.MAX_VALUE,
    ): File {
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, subDir).also { it.mkdirs() }
        val f = File(dir, "$baseName.wav")
        val data = if (normalize) preprocess16k(samples.copyOf(), inPlace = true, maxGain = maxGain) else samples
        // Pass peak = the actual peak, so that Wav.write does not normalize again internally and erase the maxGain limit
        var mx = 1e-9f
        for (s in data) if (abs(s) > mx) mx = abs(s)
        Wav.write(f, data, sampleRate, peak = minOf(0.95f, mx))
        return f
    }

    /** List the wavs in an app subdirectory, sorted by modified time descending (newest recordings first) */
    fun listWavs(ctx: Context, subDir: String): List<File> {
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, subDir)
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("wav", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    class SaveResult(val file: File, val displayPath: String, val mediaUri: Uri?)

    /** Save a 40k mono WAV. Always saved to a local file first (for playback/sharing), then try copying it into the system "Music/MicMask". */
    fun saveWav(ctx: Context, samples: FloatArray, sampleRate: Int, baseName: String): SaveResult {
        val bytes = buildWav(samples, sampleRate, 0.95f)
        val fileName = "$baseName.wav"

        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "output").also { it.mkdirs() }
        val f = File(dir, fileName)
        f.writeBytes(bytes)

        var uri: Uri? = null
        var display = f.absolutePath
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/MicMask")
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                }
                val u = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                if (u != null) {
                    ctx.contentResolver.openOutputStream(u)?.use { it.write(bytes) }
                    uri = u
                    display = tr("音乐/MicMask/{0}", fileName)
                }
            } catch (_: Exception) {
            }
        }
        return SaveResult(f, display, uri)
    }

    private fun buildWav(samples: FloatArray, sampleRate: Int, peak: Float): ByteArray {
        var maxAbs = 1e-9f
        for (s in samples) if (abs(s) > maxAbs) maxAbs = abs(s)
        val gain = peak / maxAbs
        val dataLen = samples.size * 2
        val bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII)); bb.putInt(36 + dataLen)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII)); bb.putInt(16)
        bb.putShort(1); bb.putShort(1)
        bb.putInt(sampleRate); bb.putInt(sampleRate * 2)
        bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray(Charsets.US_ASCII)); bb.putInt(dataLen)
        for (s in samples) {
            val v = (s * gain).coerceIn(-1f, 1f)
            bb.putShort((v * 32767f).toInt().toShort())
        }
        return bb.array()
    }

    // ---------------------------------------------------------------- file voice-changing experience (P3)

    /** Read the duration (seconds) without decoding; returns null if unreadable. Used to block overlong audio before decoding */
    fun probeDurationSec(ctx: Context, uri: Uri): Float? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000f }
        } finally { runCatching { r.release() } }
    }.getOrNull()

    /** Input waveform thumbnail: take the peak of each of [bins] segments (0..1) */
    fun waveOf(x: FloatArray, bins: Int = 160): FloatArray {
        if (x.isEmpty()) return FloatArray(0)
        val out = FloatArray(bins); var mx = 1e-6f
        for (b in 0 until bins) {
            val a = (x.size.toLong() * b / bins).toInt(); val e = maxOf(a + 1, (x.size.toLong() * (b + 1) / bins).toInt())
            var p = 0f; var i = a; while (i < e && i < x.size) { val v = abs(x[i]); if (v > p) p = v; i++ }
            out[b] = p; if (p > mx) mx = p
        }
        for (b in 0 until bins) out[b] /= mx
        return out
    }

    fun outputDir(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "output").also { it.mkdirs() }

    /** Result history: wav/m4a in output/, new -> old */
    fun listOutputs(ctx: Context): List<File> = outputDir(ctx).listFiles()
        ?.filter { it.isFile && it.extension.lowercase() in setOf("wav", "m4a") && !it.name.startsWith("autorun") }
        ?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** LRU: keep only the latest [keep] entries (in-app copies; those already saved into "Music/MicMask" are left alone) */
    fun pruneOutputs(ctx: Context, keep: Int = 30): Int {
        val old = listOutputs(ctx).drop(keep)
        old.forEach { it.delete() }
        return old.size
    }

    /**
     * WAV -> M4A (AAC-LC mono 128 kbps), using the system MediaCodec + MediaMuxer, no third-party encoder library.
     * AAC does not support 40 kHz, so resample to 48 kHz first.
     */
    fun encodeM4a(src: File, dst: File, bitRate: Int = 128_000) {
        val w = Wav.read(src)
        val sr = 48000
        val pcm = if (w.sampleRate == sr) w.samples else micmask.core.Resampler.convert(w.samples, w.sampleRate, sr)
        val fmt = android.media.MediaFormat.createAudioFormat(android.media.MediaFormat.MIMETYPE_AUDIO_AAC, sr, 1).apply {
            setInteger(android.media.MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(android.media.MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val enc = android.media.MediaCodec.createEncoderByType(android.media.MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(fmt, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        val mux = android.media.MediaMuxer(dst.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1; var muxing = false
        val info = android.media.MediaCodec.BufferInfo()
        var pos = 0; var inDone = false; var outDone = false
        try {
            while (!outDone) {
                if (!inDone) {
                    val ii = enc.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = enc.getInputBuffer(ii)!!; buf.clear()
                        val n = minOf(buf.remaining() / 2, pcm.size - pos)
                        val bb = buf.order(ByteOrder.LITTLE_ENDIAN)
                        for (k in 0 until n) bb.putShort((pcm[pos + k].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                        val ptsUs = pos * 1_000_000L / sr
                        pos += n
                        if (pos >= pcm.size) { enc.queueInputBuffer(ii, 0, n * 2, ptsUs, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else enc.queueInputBuffer(ii, 0, n * 2, ptsUs, 0)
                    }
                }
                val oi = enc.dequeueOutputBuffer(info, 10_000)
                when {
                    oi == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = mux.addTrack(enc.outputFormat); mux.start(); muxing = true }
                    oi >= 0 -> {
                        val ob = enc.getOutputBuffer(oi)!!
                        if (info.flags and android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing) { ob.position(info.offset); ob.limit(info.offset + info.size); mux.writeSampleData(track, ob, info) }
                        enc.releaseOutputBuffer(oi, false)
                        if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            }
        } finally {
            runCatching { enc.stop() }; runCatching { enc.release() }
            runCatching { if (muxing) mux.stop() }; runCatching { mux.release() }
        }
    }

    /** Copy an in-app file into the system "Music/MicMask", returning the display path (returns null below Android 10) */
    fun copyToMusic(ctx: Context, f: File, mime: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, f.name)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/MicMask")
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
            }
            val u = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            ctx.contentResolver.openOutputStream(u)?.use { o -> f.inputStream().use { it.copyTo(o) } }
            tr("音乐/MicMask/{0}", f.name)
        }.getOrNull()
    }
}
