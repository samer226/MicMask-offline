package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Headset loopback self-test.
 *
 * ## Why this is needed
 *
 * The premise of the "Bluetooth earphone as virtual microphone" approach is:
 * **the sound played by the earphone speaker can be picked up again by the earphone mic.**
 *
 * Before, we only verified that "our playback is output to the earphones" (`getRoutedDevice() == earphone name`),
 * but **never verified whether the earphone mic can pick up what the earphone speaker plays** -- these are completely different things.
 * Testing showed no sound in the QQ recording, so this link must be measured separately first.
 *
 * ## How the test works
 *
 * Two phases, comparing energy:
 *
 * ```
 * Phase A (silence baseline): no playback, record only for 2 seconds  -> record energySilent
 * Phase B (loopback): play the audio and record at the same time for 3 seconds  -> record energyLoop
 * ```
 *
 * Criteria:
 * - `energyLoop` clearly higher than `energySilent` (difference > 6 dB) -> **the earphone mic picked up the sound played by the earphones, the approach works**
 * - The two are close -> the sound did not enter the earphone mic (maybe it went over A2DP rather than SCO, or the SCO input is not enabled)
 * - Both are high -> ambient noise is too loud to measure accurately, retest in a quiet environment
 *
 * ## Also output device info
 *
 * Besides the conclusion, it also reports "the actual output device during playback" and "the actual input device during recording",
 * to help tell which link is broken.
 */
object HeadsetLoopTest {

    data class Result(
        /** Silence baseline energy (dBFS) */
        val silentDb: Double,
        /** Energy during loopback (dBFS) */
        val loopDb: Double,
        /** Loopback - silence (dB); the larger, the more surely the earphone mic did pick up the sound */
        val gainDb: Double,
        /** Actual output device during playback */
        val outputDevice: String,
        /** Actual input device during recording */
        val inputDevice: String,
        /** Source actually used for recording */
        val audioSource: Int,
        /** Recording sample rate */
        val sampleRate: Int,
        /** Conclusion text */
        val verdict: String,
        /** Whether it is judged "the approach works" */
        val ok: Boolean,
        /** Whether actively calling startBluetoothSco succeeded */
        val scoStarted: Boolean = false,
        /** Loopback gain (dB) re-measured after enabling SCO; null if not measured */
        val scoGainDb: Double? = null,
        /** Actual output device after enabling SCO */
        val scoOutputDevice: String = "",
        /** Speaker group: silence baseline (dBFS) */
        val speakerSilentDb: Double = 0.0,
        /** Speaker group: energy during playback (dBFS) */
        val speakerLoopDb: Double = 0.0,
        /** Speaker group: gain (dB) = loop - silent */
        val speakerGainDb: Double = 0.0,
        /** Speaker group: actual output device name */
        val speakerOutputDevice: String = "",
        /** Speaker group conclusion */
        val speakerVerdict: String = tr("未测"),
    )

    private fun dbOf(rms: Double): Double =
        if (rms <= 1e-7) -140.0 else 20.0 * log10(rms)

    /**
     * Run one loopback self-test (blocking, about 6 seconds). **Do not call on the UI thread.**
     *
     * @param wav the wav file to play
     */
    @SuppressLint("MissingPermission")
    fun run(ctx: Context, wav: File): Result {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // ---------- 1. Create AudioRecord (prefer VOICE_COMMUNICATION, closest to the QQ call scenario) ----------
        var rec: AudioRecord? = null
        var usedSource = -1
        var usedRate = 0
        // QQ voice uses VOICE_COMMUNICATION, so it is preferred here too --
        // only with the same source is the measured input device the one QQ will really use.
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        val rates = intArrayOf(16000, 48000, 44100)

        outer@ for (src in sources) {
            for (rate in rates) {
                val minSz = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                if (minSz <= 0) continue
                val buf = max(minSz * 2, rate / 5 * 2)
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
                        .setBufferSizeInBytes(buf)
                        .build()
                } catch (_: Throwable) {
                    null
                }
                if (r != null && r.state == AudioRecord.STATE_INITIALIZED) {
                    rec = r; usedSource = src; usedRate = rate
                    break@outer
                }
                try { r?.release() } catch (_: Exception) {}
            }
        }

        val recorder = rec
            ?: return Result(
                0.0, 0.0, 0.0, "", "", -1, 0,
                tr("无法创建 AudioRecord（麦克风被占用？）"), false
            )

        L.i("HeadsetLoopTest recording ready source=$usedSource rate=$usedRate")

        // ---------- 2. Phase A: silence baseline ----------
        val silent = measure(recorder, playFile = null, seconds = 2.0, loop = false)
        L.i("HeadsetLoopTest silence baseline: ${"%.1f".format(silent)} dBFS")

        // ---------- 3. Phase B: playback + recording ----------
        val (loopDb, outDev) = measureWithPlayback(ctx, recorder, wav)

        try { recorder.stop() } catch (_: Exception) {}
        try { recorder.release() } catch (_: Exception) {}

        // ---------- 4. Input device name ----------
        val inDev = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }?.productName?.toString()
        }.getOrNull() ?: tr("手机麦")

        val gain = loopDb - silent

        // ---------- 3.5 SCO control experiment ----------
        // Actively set up the SCO link and see whether the loopback can work.
        // This is the last chance for "is the earphone approach salvageable".
        var scoStarted = false
        var scoGain: Double? = null
        var scoOutDev = ""
        runCatching {
            @Suppress("DEPRECATION")
            am.startBluetoothSco()
            scoStarted = am.isBluetoothScoOn
            Thread.sleep(1200)   // wait for the SCO link to come up
            L.i("HeadsetLoopTest SCO started=$scoStarted isScoOn=${am.isBluetoothScoOn}")

            // API 31+ can also pin the communication device to the earphones
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val bt = am.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
                if (bt != null) {
                    val r = am.setCommunicationDevice(bt)
                    L.i("HeadsetLoopTest setCommunicationDevice(${bt.productName}) = $r")
                }
            }
            Thread.sleep(400)

            val silent2 = measureSilent(recorder)
            val (loop2, out2) = measureWithPlayback(ctx, recorder, wav)
            scoGain = loop2 - silent2
            scoOutDev = out2
            L.i("HeadsetLoopTest SCO control: silence=${"%.1f".format(silent2)} loop=${"%.1f".format(loop2)} gain=${"%.1f".format(loop2 - silent2)}dB")
        }.onFailure { L.w("HeadsetLoopTest SCO experiment failed: ${it.message}") }

        runCatching {
            @Suppress("DEPRECATION")
            am.stopBluetoothSco()
        }

        // ---------- 3.7 Speaker path control (the main route after the earphones were disproved) ----------
        var spSilent = 0.0
        var spLoop = 0.0
        var spGain = 0.0
        var spVerdict = tr("未测")
        var spOut = ""
        runCatching {
            val (s0, s1, o1) = measureSpeakerLoop(ctx, wav)
            spSilent = s0; spLoop = s1; spOut = o1; spGain = s1 - s0
            spVerdict = when {
                s0 > -20.0 -> tr("环境太吵（{0} dBFS），测不准", "%.0f".format(s0))
                spGain >= 10.0 -> tr("✅ 外放通路成立（+{0} dB）—— 手机麦能收到扬声器", "%.1f".format(spGain))
                spGain >= 5.0 -> tr("⚠️ 外放能收到但偏弱（+{0} dB），需调大音量", "%.1f".format(spGain))
                else -> tr("❌ 外放也收不到（{0} dB）", "%.1f".format(spGain))
            }
            L.i("SpeakerLoop verdict=$spVerdict output=$spOut")
        }.onFailure { L.w("SpeakerLoop experiment failed: ${it.message}") }

        // Look at the SCO control group first: that is the real criterion for "can the approach work"
        val bestGain = maxOf(gain, scoGain ?: -999.0)
        val earOk = bestGain >= 6.0
        // The overall verdict looks at "earphone group or speaker group", whichever works -- the speaker group is the main route
        val (verdict, ok) = when {
            silent > -20.0 ->
                tr("环境太吵（静音基线 {0} dBFS），测不准，请在安静处重测", "%.0f".format(silent)) to false
            bestGain >= 6.0 ->
                tr("✅ 回环成立（+{0} dB）", "%.1f".format(bestGain)) +
                    (if ((scoGain ?: -999.0) > gain) tr("，且是**开了 SCO 之后**才有的") else "") +
                    tr(" —— 方案可用") to true
            bestGain >= 3.0 ->
                tr("⚠️ 有微弱回环（+{0} dB），可能音量太低", "%.1f".format(bestGain)) to false
            spGain >= 5.0 ->
                // The earphone group does not work but the speaker group does -- this is the approach currently adopted
                tr("耳机组不通（{0} dB），但**外放组成立**", "%.1f".format(bestGain)) +
                    tr("（+{0} dB，输出={1}）—— 走外放方案", "%.1f".format(spGain), spOut) to true
            else ->
                tr("❌ 耳机组与外放组都没测到回环（耳机组 {0} dB / ", "%.1f".format(gain)) +
                    tr("外放组 {0} dB）", "%.1f".format(spGain)) to false
        }

        L.i(
            "HeadsetLoopTest verdict=$verdict output=$outDev input=$inDev " +
                "gain=${"%.1f".format(gain)}dB"
        )

        return Result(
            silentDb = silent,
            loopDb = loopDb,
            gainDb = gain,
            outputDevice = outDev,
            inputDevice = inDev,
            audioSource = usedSource,
            sampleRate = usedRate,
            verdict = verdict,
            ok = ok,
            scoStarted = scoStarted,
            scoGainDb = scoGain,
            scoOutputDevice = scoOutDev,
            speakerSilentDb = spSilent,
            speakerLoopDb = spLoop,
            speakerGainDb = spGain,
            speakerOutputDevice = spOut,
            speakerVerdict = spVerdict,
        )
    }

    /**
     * Speaker path measurement: use the **phone's built-in microphone** to pick up the sound played by the **speaker**.
     *
     * This is the route that no-root voice changers like "Orange Sherry Voice Box" actually take, and also
     * the only remaining non-root path after the earphone route was disproved. The criterion is the same as the earphone version: the playback energy must be clearly higher than the silence baseline.
     *
     * Key design: **use a difference rather than an absolute value**. First record 1.2 seconds of silence for a baseline, then record 3 seconds while playing,
     * and subtract the two, which cancels ambient noise floor and AGC drift.
     *
     * @return Triple(silence dBFS, playback dBFS, actual output device name)
     */
    private fun measureSpeakerLoop(ctx: Context, wav: File): Triple<Double, Double, String> {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Speaker group: use the MEDIA path (avoids the call link of VOICE_COMMUNICATION),
        // use MIC/VOICE_RECOGNITION as the source -- close to the path QQ recording actually uses.
        var rec: AudioRecord? = null
        val srcTry = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        val rateTry = intArrayOf(48000, 16000)
        outer2@ for (s in srcTry) {
            for (r in rateTry) {
                val minSz = AudioRecord.getMinBufferSize(
                    r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                if (minSz <= 0) continue
                val a = try {
                    AudioRecord.Builder()
                        .setAudioSource(s)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(r)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(max(minSz * 2, r / 5 * 2))
                        .build()
                } catch (_: Throwable) { null }
                if (a != null && a.state == AudioRecord.STATE_INITIALIZED) {
                    rec = a; break@outer2
                }
                try { a?.release() } catch (_: Exception) {}
            }
        }
        val recorder = rec ?: return Triple(-140.0, -140.0, tr("无法建 AudioRecord"))

        var mp: MediaPlayer? = null
        var outName = tr("未知")
        try {
            // --- silence baseline ---
            recorder.startRecording()
            val silent = readEnergy(recorder, 2.0)

            // --- start playback (speaker: USAGE_MEDIA + volume maxed) ---
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val oldVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(wav.absolutePath)
                isLooping = true
                prepare()
                start()
            }
            Thread.sleep(400)
            outName = (if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { mp.getRoutedDevice()?.productName?.toString() }.getOrNull() else null)
                ?: tr("未知")

            val loop = readEnergy(recorder, 3.0)
            L.i("SpeakerLoop silence=${"%.1f".format(silent)} playback=${"%.1f".format(loop)} " +
                "output=$outName volume=$maxVol/$maxVol")

            am.setStreamVolume(AudioManager.STREAM_MUSIC, oldVol, 0)
            return Triple(silent, loop, outName)
        } catch (t: Throwable) {
            L.e("SpeakerLoop failed", t)
            return Triple(-140.0, -140.0, tr("失败：{0}", t.message))
        } finally {
            try { recorder.stop() } catch (_: Exception) {}
            try { recorder.release() } catch (_: Exception) {}
            try { mp?.stop() } catch (_: Exception) {}
            try { mp?.release() } catch (_: Exception) {}
        }
    }

    /** Record only, return the RMS in dBFS */
    private fun measure(rec: AudioRecord, playFile: File?, seconds: Double, loop: Boolean): Double {
        rec.startRecording()
        return readEnergy(rec, seconds.toDouble())
    }

    /** Re-measure the silence baseline (for the SCO control) */
    private fun measureSilent(rec: AudioRecord): Double {
        rec.startRecording()
        return readEnergy(rec, 2.0)
    }

    /** Record while playing a wav, return (energy dBFS, actual output device name) */
    private fun measureWithPlayback(
        ctx: Context,
        rec: AudioRecord,
        wav: File,
    ): Pair<Double, String> {
        var mp: MediaPlayer? = null
        var outName = tr("未知")

        try {
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(wav.absolutePath)
                isLooping = true
                prepare()
                start()
            }
            // Wait for the path to be established before reading the device name
            Thread.sleep(300)
            outName = (if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { mp.getRoutedDevice()?.productName?.toString() }.getOrNull() else null)
                ?: tr("未知")

            rec.startRecording()
            val e = readEnergy(rec, 3.0)
            return e to outName
        } catch (t: Throwable) {
            L.e("HeadsetLoopTest playback failed", t)
            return -140.0 to tr("播放失败：{0}", t.message)
        } finally {
            try { mp?.stop() } catch (_: Exception) {}
            try { mp?.release() } catch (_: Exception) {}
        }
    }

    /** Read `seconds` seconds, return the RMS in dBFS */
    private fun readEnergy(rec: AudioRecord, seconds: Double): Double {
        val rate = rec.sampleRate
        val total = (rate * seconds).toInt()
        val buf = ShortArray(1024)
        var sum2 = 0.0
        var got = 0
        while (got < total) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) {
                if (n < 0) break
                continue
            }
            for (i in 0 until n) {
                val v = buf[i] / 32768.0
                sum2 += v * v
            }
            got += n
        }
        if (got == 0) return -140.0
        L.i("HeadsetLoopTest read $got samples, peak=${"%.3f".format(sqrt(sum2 / got) * 3.3)}")
        return dbOf(sqrt(sum2 / got))
    }
}
