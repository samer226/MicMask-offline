package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.content.Context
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

/**
 * Microphone recording.
 *
 * The goal is not "record nice-sounding audio" but "record material that can be fed straight into the RVC pipeline",
 * so there are three hard constraints:
 *
 * 1. **Capture 16 kHz directly**. The pipeline front end is 16k anyway (input sample rate of HuBERT / RMVPE);
 *    getting 16k straight from the hardware saves one resampling and avoids the anti-aliasing loss of 48k→16k.
 *    If the device doesn't support it, fall back in the order 44100 → 48000, then resample back to 16k uniformly.
 * 2. **Use the UNPROCESSED / VOICE_RECOGNITION source**, bypassing system AGC, noise reduction and echo cancellation.
 *    `MIC` has AGC on many devices, which flattens the volume and destroys the dynamics RVC needs.
 * 3. **Preprocessing identical to file input** ([AudioIo.preprocess16k] DC removal + peak normalization),
 *    otherwise the same person "recorded in" and "picked as a file" would give features of different amplitude, and results wouldn't match.
 *
 * Threading model: the read loop runs on its own thread; [state] is the only outlet to the UI (duration / level).
 */
class Recorder(private val ctx: Context) {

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
     * Start recording. Returns null on success; non-null is an error reason for the user.
     * The caller must ensure the RECORD_AUDIO permission has already been granted.
     */
    @SuppressLint("MissingPermission")
    fun start(): String? {
        if (running) return tr("已经在录音了")
        chunks.clear()
        collected = 0
        peakAbs = 0f

        var created: AudioRecord? = null
        var chosenRate = 0

        // UNPROCESSED is cleanest but few devices support it; VOICE_RECOGNITION is widely available and usually has no AGC; MIC is the fallback.
        val sources = intArrayOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        val rates = intArrayOf(16000, 44100, 48000)

        outer@ for (src in sources) {
            for (rate in rates) {
                val minSz = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                if (minSz <= 0) continue
                val bufBytes = max(minSz * 2, rate / 5 * 2)   // at least 200ms, to avoid underrun clicks
                val r = try {
                    AudioRecord.Builder()
                        .setAudioSource(src)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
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
                    L.i("Recording ready: source=$src rate=$rate buf=${bufBytes}B")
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
        running = true
        _state.value = State(recording = true, sampleRate = chosenRate)

        worker = Thread({ readLoop(rec) }, "micmask-recorder").also {
            it.priority = Thread.MAX_PRIORITY
            it.start()
        }
        return null
    }

    private fun readLoop(rec: AudioRecord) {
        val frame = ShortArray(1024)
        val rate = srcRate
        while (running) {
            val n = rec.read(frame, 0, frame.size)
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
                val v = frame[i] / 32768f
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
            for (c in chunks) {
                System.arraycopy(c, 0, all, p, c.size)
                p += c.size
            }
            chunks.clear()
        }

        val at16k = if (rate == 16000) all.copyOf() else Resampler.convert(all, rate, 16000)
        AudioIo.preprocess16k(at16k, maxGain = GAIN_CAP)

        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        val file = AudioIo.saveLocalWav(
            ctx, all, rate, "recordings", "rec_$stamp", maxGain = GAIN_CAP
        )

        val clipped = peakAbs >= 0.985f
        val tooQuiet = peakAbs < QUIET_THRESHOLD
        L.i(
            "Recording ended: %.2f s @%dHz -> %s, peak=%.5f%s%s".format(
                total.toFloat() / rate, rate, file.name, peakAbs,
                if (clipped) "（可能削波）" else "",
                if (tooQuiet) "（几乎没收到声音）" else "",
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
        /** Normalized gain cap (about +30dB). Prevents a "no sound" recording from amplifying the noise floor into full-scale noise. */
        private const val GAIN_CAP = 32f

        /** Raw peak below this counts as almost no sound received (about -40dBFS) */
        private const val QUIET_THRESHOLD = 0.01f
    }
}
