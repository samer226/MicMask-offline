package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.taocrypt.micmask.OrtLoad.closeOwned
import java.io.File
import java.nio.FloatBuffer

/**
 * MeanVC2's speaker encoder ("Extract voice").
 *
 * Model: sets.speaker_int8 of meanvc2/hashes.json in the official repository = speaker/speaker.int8.onnx (about 387 MB, CC BY-SA 3.0),
 * which is the WavLM-Large + ECAPA-TDNN speaker verification model of Microsoft UniSpeech (wavlm_large_finetune.pth),
 * exported with tool/export_speaker.py of kiarina/MeanVC2-ONNX (HF @ 2db97430c6e315a819daa30e255e14615205a3d1) and quantized to int8.
 *
 * Input and output (meanvc2/manifest.json and export_speaker.py): input `wav` [1, samples], 16 kHz mono float (-1..1), any length;
 * output `embedding` [1, 256]. The layer norm over the whole wave (s3prl normalize=True) is part of the graph, so neither fbank / features nor amplitude normalisation are needed;
 * the output is the raw voiceprint (no L2 normalisation) and goes straight to spks of gtm / DiT (upstream stream_vc.py set_target: vc_spk_emb = speaker(wav);
 * the test voiceprint emb_female.txt, once bundled and removed with the speed test, has a norm of about 2.18, which also shows it isn't normalised).
 * The preprocessing follows load() in upstream's make_check_fixture.py line by line: read as float, average the channels, resample to 16 kHz, nothing else;
 * cutting silence at both ends is MicMask's addition ([trim]): it only removes parts without a voice and doesn't change the wave of the rest.
 * Upstream's Dart version (lib/src/speaker.dart SpeakerEncoder.embed) likewise only wraps the Float32List as [1, n] for `wav` and takes `embedding`.
 *
 * Loaded only while extracting and [close]d right after (the model is big and would keep more than 400 MB in memory); no .ort cache (it would write another file of several hundred MB).
 */
class MeanVc2Speaker private constructor(private val env: OrtEnvironment, private val s: OrtSession, val loadMs: Long) : AutoCloseable {
    companion object {
        const val SR = 16000
        const val DIM = 256
        /** Recording length: can be stopped after 5 s, stops by itself after 10 s */
        const val REC_MIN_S = 5
        const val REC_MAX_S = 10
        /** With less speech than this (non-silent frames together) the user has to record again */
        const val MIN_VOICED_MS = 3000
        /** Longest audio given to the encoder (after cutting silence); WavLM's self-attention grows with the square of the length, long input is slow and needs a lot of memory, and upstream only asks for a few seconds of clean speech too */
        const val MAX_INPUT_S = 20

        fun load(f: File, threads: Int): MeanVc2Speaker {
            val env = OrtEnvironment.getEnvironment()
            val t0 = System.nanoTime()
            val s = OrtLoad.create(env, f.absolutePath) {
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(threads); setInterOpNumThreads(1)
                    setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
            }
            return MeanVc2Speaker(env, s, (System.nanoTime() - t0) / 1_000_000)
        }

        /**
         * Cut silence at both ends (16 kHz): energy per 20 ms frame, threshold = max(loudest frame − 35 dB, −55 dBFS), above it counts as voice;
         * keeps everything from 150 ms before the first voiced frame to 150 ms after the last one. Pauses in between stay (the sentence itself isn't changed).
         */
        fun trim(x: FloatArray): Trimmed {
            val fr = SR / 50
            val n = x.size / fr
            if (n == 0) return Trimmed(FloatArray(0), 0, 0, 0)
            val db = FloatArray(n) { f ->
                var e = 0.0
                for (i in f * fr until (f + 1) * fr) e += x[i].toDouble() * x[i]
                (10 * kotlin.math.log10(e / fr + 1e-12)).toFloat()
            }
            val top = db.maxOrNull() ?: -120f
            val th = maxOf(top - 35f, -55f)
            val first = db.indexOfFirst { it > th }
            val last = db.indexOfLast { it > th }
            if (first < 0) return Trimmed(FloatArray(0), 0, x.size * 1000 / SR, 0)
            val pad = 150 / 20
            val a = maxOf(0, first - pad) * fr
            val b = minOf(x.size, (last + 1 + pad) * fr)
            val voiced = (first..last).count { db[it] > th } * 20
            return Trimmed(x.copyOfRange(a, b), voiced, a * 1000 / SR, (x.size - b) * 1000 / SR)
        }

        /**
         * Records the phone's microphone with AudioRecord in the app process (16 kHz mono, not through the injection process); blocks.
         * Ends when [stop] returns true (the caller allows stopping only after [REC_MIN_S] seconds) or after [REC_MAX_S] seconds;
         * [tick] gets the recorded milliseconds and the level of the last 100 ms in dBFS. The caller must already hold RECORD_AUDIO.
         */
        @SuppressLint("MissingPermission")
        fun record(stop: () -> Boolean, maxS: Int = REC_MAX_S, tick: (Int, Float) -> Unit): FloatArray {
            val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SR / 5 * 2))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException(tr("无法创建 AudioRecord（麦克风被占用？）")) }
            val total = SR * maxS
            val out = FloatArray(total); var n = 0
            val buf = ShortArray(SR / 10)
            try {
                rec.startRecording()
                while (n < total && !stop()) {
                    val k = rec.read(buf, 0, minOf(buf.size, total - n))
                    if (k < 0) throw IllegalStateException(tr("麦克风读取失败（{0}）", k))
                    var e = 0.0
                    for (i in 0 until k) { val v = buf[i] / 32768f; out[n + i] = v; e += v.toDouble() * v }
                    n += k
                    if (k > 0) tick(n * 1000 / SR, (10 * kotlin.math.log10(e / k + 1e-12)).toFloat())
                }
            } finally { runCatching { rec.stop() }; rec.release() }
            return out.copyOf(n)
        }

        /** Content of a voiceprint file: one number per line, same format as the test voiceprints (read by [MeanVc2Live.readEmb]) */
        fun embText(v: FloatArray): String = v.joinToString("\n") { "%.8f".format(java.util.Locale.ROOT, it) } + "\n"
    }

    /** Result of the cut: [wav] audio without silence at both ends; [voicedMs] total length of its voiced frames */
    class Trimmed(val wav: FloatArray, val voicedMs: Int, val headMs: Int, val tailMs: Int)

    /** [wav]: 16 kHz mono float. Returns the voiceprint with 256 dimensions (raw values, not normalised) */
    fun embed(wav: FloatArray): FloatArray {
        require(wav.size >= SR) { "the reference audio is too short" }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(wav), longArrayOf(1, wav.size.toLong())).use { t ->
            s.run(mapOf("wav" to t)).use { r ->
                val o = r.get("embedding").get() as OnnxTensor
                val b = o.floatBuffer
                val v = FloatArray(b.remaining()).also { b.get(it) }
                require(v.size == DIM) { "the encoder output should have $DIM dimensions, got ${v.size}" }
                require(v.all { it.isFinite() }) { "the encoder output contains invalid numbers" }
                v
            }
        }
    }

    override fun close() { runCatching { s.closeOwned() } }
}
