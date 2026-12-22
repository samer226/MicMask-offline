package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import micmask.core.Resampler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Recording quality chosen by the user (Settings → Recording quality). [source] indexes [SOURCES]; [bits] also applies to saved AI results, [m4aKbps] to M4A exports */
data class RecFormat(val rate: Int = 48000, val bits: Int = 16, val source: Int = 0, val m4aKbps: Int = 128) {
    fun save(p: SharedPreferences) = p.edit().putInt("rec_rate", rate).putInt("rec_bits", bits).putInt("rec_source", source).putInt("m4a_kbps", m4aKbps).apply()

    companion object {
        // shortcut: no 96 kHz, everything after the recording runs at 48 kHz or less
        val RATES = listOf(16000, 24000, 32000, 44100, 48000)
        val BITS = listOf(8, 16, 24, 32)
        /** AAC-LC allows at most 288 kbps for mono at 48 kHz */
        val KBPS = listOf(64, 96, 128, 192, 256)
        val SOURCES = listOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.UNPROCESSED)

        /** Values that aren't on offer (an edited backup) become the default */
        fun load(p: SharedPreferences) = RecFormat().let { d ->
            fun pick(key: String, all: List<Int>, def: Int) = p.getInt(key, def).takeIf { it in all } ?: def
            RecFormat(pick("rec_rate", RATES, d.rate), pick("rec_bits", BITS, d.bits), pick("rec_source", SOURCES.indices.toList(), d.source), pick("m4a_kbps", KBPS, d.m4aKbps))
        }
    }
}

/**
 * Microphone recording.
 *
 * Sample rate, bit depth and microphone source are the user's choice ([RecFormat]). The defaults are 48 kHz (the basic voice
 * changer works at 48 kHz; a 16 kHz recording has nothing above 8 kHz) and the standard microphone, which live voice changing
 * uses too: the raw sources skip the phone's noise reduction, and normalizing their low level turned the hiss up with it.
 * The AI models' 16 kHz input is resampled from that.
 *
 * Preprocessing is identical to file input ([AudioIo.preprocess16k] DC removal + peak normalization),
 * otherwise the same person "recorded in" and "picked as a file" would give features of different amplitude, and results wouldn't match.
 *
 * Threading model: the read loop runs on its own thread; [state] is the only outlet to the UI (duration / level).
 */
class Recorder(private val ctx: Context) {
    private var bits = 16

    data class State(
        val recording: Boolean = false,
        val elapsedMs: Long = 0L,
        /** 0..1 current volume, mapped to a dB scale, fed straight to the level bar */
        val level: Float = 0f,
        /** 0..1 maximum volume seen over the whole recording, used to warn about clipping */
        val peakLevel: Float = 0f,
        val sampleRate: Int = 0,
    )

    class Result(
        /** 16k mono, DC removed + peak normalized, usable directly as voice-changing input */
        val samples16k: FloatArray,
        /** Saved wav (original sample rate, normalized), usable for playback or as a TTS reference audio */
        val file: File,
        val seconds: Float,
        val originRate: Int,
        /** Peak touches 0 dBFS, meaning clipping may have occurred during recording */
        val clipped: Boolean,
        /** Raw peak below -40dBFS, meaning almost no sound was received, most likely no speech or the microphone was blocked */
        val tooQuiet: Boolean,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var record: AudioRecord? = null
    private var worker: Thread? = null

    @Volatile private var running = false

    private val chunks = ArrayList<FloatArray>()
    private var collected = 0
    private var srcRate = 0
    private var peakAbs = 0f

    val isRecording: Boolean get() = running

    /** Sample rate actually in effect on the device (0 before recording starts) */
    val activeSampleRate: Int get() = srcRate

    /**
     * Start recording with the user's settings [fmt]; what the device can't do falls back to the nearest thing that works. Returns null on success; non-null is an error reason for the user.
     * The caller must ensure the RECORD_AUDIO permission has already been granted.
     */
    @SuppressLint("MissingPermission")
    fun start(fmt: RecFormat): String? {
        if (running) return tr("已经在录音了")
        chunks.clear()
        collected = 0
        peakAbs = 0f

        var created: AudioRecord? = null
        var chosenRate = 0

        val sources = listOf(RecFormat.SOURCES[fmt.source], MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC).distinct()
        val rates = listOf(fmt.rate, 48000, 44100, 16000).distinct()
        // more than 16 bits are captured as float, 8 as 16
        val encodings = if (fmt.bits > 16) listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT) else listOf(AudioFormat.ENCODING_PCM_16BIT)

        outer@ for (src in sources) {
            for (rate in rates) for (enc in encodings) {
                val minSz = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, enc)
                if (minSz <= 0) continue
                val bufBytes = max(minSz * 2, rate / 5 * (if (enc == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2))   // at least 200ms, to avoid underrun clicks
                val r = try {
                    AudioRecord.Builder()
                        .setAudioSource(src)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(enc)
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(bufBytes)
                        .build()
                } catch (_: Throwable) {
                    null
                }
                if (r != null && r.state == AudioRecord.STATE_INITIALIZED) {
                    created = r
                    chosenRate = rate
                    L.i("Recording ready: source=$src rate=$rate encoding=${if (enc == AudioFormat.ENCODING_PCM_FLOAT) "float" else "16-bit"} buf=${bufBytes}B (wanted $fmt)")
                    break@outer
                }
                try { r?.release() } catch (_: Exception) {}
            }
        }

        val rec = created ?: return tr("麦克风不可用（设备不支持所选采样率，或被其它应用占用）")

        try {
            rec.startRecording()
        } catch (t: Throwable) {
            try { rec.release() } catch (_: Exception) {}
            L.e("startRecording failed", t)
            return tr("无法开始录音：{0}", t.message)
        }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            try { rec.release() } catch (_: Exception) {}
            return tr("麦克风没有真正启动，请检查是否被其它应用占用")
        }

        record = rec
        srcRate = chosenRate
        bits = if (rec.audioFormat == AudioFormat.ENCODING_PCM_FLOAT) fmt.bits else minOf(fmt.bits, 16)
        running = true
        _state.value = State(recording = true, sampleRate = chosenRate)

        worker = Thread({ readLoop(rec) }, "micmask-recorder").also {
            it.priority = Thread.MAX_PRIORITY
            it.start()
        }
        return null
    }

    private fun readLoop(rec: AudioRecord) {
        val float = rec.audioFormat == AudioFormat.ENCODING_PCM_FLOAT
        val frame = ShortArray(if (float) 0 else 1024); val frameF = FloatArray(if (float) 1024 else 0)
        val rate = srcRate
        while (running) {
            val n = if (float) rec.read(frameF, 0, frameF.size, AudioRecord.READ_BLOCKING) else rec.read(frame, 0, frame.size)
            if (n <= 0) {
                if (n < 0) {
                    L.e("AudioRecord.read returned $n, recording thread exits")
                    break
                }
                continue
            }
            val out = FloatArray(n)
            var peak = 0f
            var sum2 = 0.0
            for (i in 0 until n) {
                val v = if (float) frameF[i] else frame[i] / 32768f
                out[i] = v
                val a = abs(v)
                if (a > peak) peak = a
                sum2 += v.toDouble() * v
            }
            synchronized(chunks) {
                chunks.add(out)
                collected += n
            }
            if (peak > peakAbs) peakAbs = peak
            val rms = sqrt(sum2 / n).toFloat()
            val lvl = rmsToLevel(rms)
            val prev = _state.value
            _state.value = prev.copy(
                elapsedMs = collected * 1000L / rate,
                level = lvl,
                peakLevel = max(prev.peakLevel, lvl),
            )
        }
    }

    /** Stop and fetch the result. Recordings shorter than 0.3 seconds are discarded outright (most likely an accidental touch). */
    fun stop(): Result? {
        if (!running) return null
        running = false
        try { worker?.join(800) } catch (_: InterruptedException) {}
        worker = null
        try { record?.stop() } catch (_: Exception) {}
        try { record?.release() } catch (_: Exception) {}
        record = null

        val rate = srcRate
        val total = collected
        _state.value = State(recording = false, sampleRate = rate)

        if (total < max(1, rate * 3 / 10)) {
            synchronized(chunks) { chunks.clear() }
            return null
        }

        val all = FloatArray(total)
        var p = 0
        synchronized(chunks) {
            for (i in chunks.indices) {
                val c = chunks[i]
                System.arraycopy(c, 0, all, p, c.size)
                p += c.size
                chunks[i] = NONE   // free as we go: 48 kHz recordings are three times the size of 16 kHz ones
            }
            chunks.clear()
        }

        val at16k = if (rate == 16000) all.copyOf() else Resampler.convert(all, rate, 16000)
        AudioIo.preprocess16k(at16k, maxGain = GAIN_CAP)

        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        AudioIo.preprocess16k(all, maxGain = GAIN_CAP)
        val file = AudioIo.saveLocalWav(ctx, all, rate, "recordings", "rec_$stamp", normalize = false, bits = bits)

        val clipped = peakAbs >= 0.985f
        val tooQuiet = peakAbs < QUIET_THRESHOLD
        L.i(
            "Recording ended: %.2f s @%dHz -> %s, peak=%.5f%s%s".format(
                total.toFloat() / rate, rate, "${file.name} ($bits-bit)", peakAbs,
                if (clipped) " (possibly clipped)" else "",
                if (tooQuiet) " (hardly any sound received)" else "",
            )
        )
        return Result(at16k, file, total.toFloat() / rate, rate, clipped, tooQuiet)
    }

    /** Discard this recording (not saved to disk) */
    fun cancel() {
        if (!running) return
        running = false
        try { worker?.join(500) } catch (_: InterruptedException) {}
        worker = null
        try { record?.stop() } catch (_: Exception) {}
        try { record?.release() } catch (_: Exception) {}
        record = null
        synchronized(chunks) { chunks.clear() }
        collected = 0
        _state.value = State()
    }

    fun release() = cancel()

    private fun rmsToLevel(rms: Float): Float {
        if (rms <= 1e-7f) return 0f
        // -60dB..0dB linearly mapped to 0..1; below -60dB counts as silence
        val db = 20f * log10(rms)
        return ((db + 60f) / 60f).coerceIn(0f, 1f)
    }

    companion object {
        private val NONE = FloatArray(0)
        /** Normalized gain cap (about +30dB). Prevents a "no sound" recording from amplifying the noise floor into full-scale noise. */
        private const val GAIN_CAP = 32f

        /** Raw peak below this counts as almost no sound received (about -40dBFS) */
        private const val QUIET_THRESHOLD = 0.01f
    }
}
