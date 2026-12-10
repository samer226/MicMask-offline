package com.taocrypt.micmask.link

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import com.taocrypt.micmask.L
import com.taocrypt.micmask.tr

/**
 * Monitoring for Link / inference nodes (round 6). In remote mode this device has no voice changer engine output, so the injection service's monitoring (local engine only) is silent:
 *  - "Ask the peer to voice-change for me": play the voice-changed result sent back by the node ([SRC_VC]; it was already sent back, just injected and never monitored);
 *  - Link sending with no local voice changing: ask the receiver to send back a low-bitrate monitor stream (CAP_MON_REQ / CAP_MON, [SRC_MON]); you hear what the peer actually received;
 *  - Neither of the above (old peer version / PC not on / disconnected): fall back to "local raw voice monitoring" ([SRC_RAW], the UI explicitly says "raw");
 *  - This device is voice changing itself (sending takes the voice changer output): the injection service's own monitoring is working ([SRC_SHELL]); silent here.
 *  - alpha.25 rule "monitoring = the stream finally fed into the target app": when receive-injecting, play the received and injected stream ([SRC_RX], e.g. audio sent back by third-party voice changer software on the PC),
 *    not the local voice-changed / raw voice (the injection service's monitoring is off during injection, sending takes the real mic).
 * One low-latency AudioTrack (media stream) in the app process; the buffer only covers network jitter (30–100 ms, adapts to jitter), no extra latency added.
 */
object LinkMonitor {
    const val SRC_NONE = 0; const val SRC_VC = 1; const val SRC_MON = 2; const val SRC_RAW = 3; const val SRC_SHELL = 4
    /** alpha.25: the stream received and injected into the target app during receive-injection (monitoring = the audio finally fed into the target app, e.g. sent back by third-party voice changer software on the PC) */
    const val SRC_RX = 5
    /** Mode: 0 off; 1 auto (remote send-back preferred, local raw voice when absent); 2 remote send-back only */
    const val MODE_OFF = 0; const val MODE_AUTO = 1; const val MODE_REMOTE = 2

    @Volatile var mode = MODE_OFF
    /** after-212a2: monitoring volume gain (dB, 0/6/12/18); soft-limited after amplification, never hard-clips. Affects monitoring only, not the audio fed into the target app / sent to the peer */
    @Volatile var gainDb = 0
    @Volatile var src = SRC_NONE; private set
    /** Current monitoring latency estimate (ms): remote = measured round trip (ping / monitor stream) + local monitoring buffer; raw = capture 10 + buffer; −1 = not playing */
    @Volatile var latencyMs = -1; private set
    @Volatile private var pathMs = 0
    @Volatile private var lastRemoteMs = 0L
    @Volatile private var lastAnyMs = 0L
    private val buf = MmPlayout(40, 300)
    private val target = MmBufTarget(udpMin = 30, udpMax = 100, tcpMin = 60, tcpMax = 160)
    @Volatile private var th: Thread? = null

    fun label(s: Int = src): String = when (s) {
        SRC_VC -> tr("远端回传（对方变声后）")
        SRC_MON -> tr("远端回传（对方收到的声音）")
        SRC_RAW -> tr("本地原声（不是变声后的声音）")
        SRC_SHELL -> tr("本机变声（注入服务耳返）")
        SRC_RX -> tr("接收注入（送进目标应用的声音）")
        else -> tr("无")
    }

    /** One frame of remote send-back: [kind] = SRC_VC / SRC_MON; [netMs] = measured latency up to here (−1 = unknown); [jitterMs]/[tcp] set the buffer */
    fun remote(pcm: ShortArray, kind: Int, netMs: Int, jitterMs: Float, tcp: Boolean) {
        if (mode == MODE_OFF) return
        val now = System.currentTimeMillis()
        lastRemoteMs = now
        feed(pcm, kind, netMs, jitterMs, tcp, now)
    }

    /** Local raw voice (sending thread): used only in auto mode when there has been no remote send-back for 0.6 s */
    fun local(pcm: ShortArray, off: Int = 0, len: Int = pcm.size) {
        if (mode != MODE_AUTO) return
        val now = System.currentTimeMillis()
        if (now - lastRemoteMs < 600) return
        feed(if (off == 0 && len == pcm.size) pcm else pcm.copyOfRange(off, off + len), SRC_RAW, 10, 0f, false, now)
    }

    /** Local voice changer is running: the injection service's monitoring handles it, stop our own here */
    fun shellActive(on: Boolean) {
        if (on && src != SRC_SHELL) { stopTrack(); src = SRC_SHELL; latencyMs = -1 }
        else if (!on && src == SRC_SHELL) src = SRC_NONE
    }

    @Synchronized private fun feed(pcm: ShortArray, kind: Int, netMs: Int, jitterMs: Float, tcp: Boolean, now: Long) {
        if (src != kind) {
            if (src != SRC_NONE && src != SRC_SHELL) L.i("Link: monitoring source ${label(src)} → ${label(kind)}")
            else L.i("Link: monitoring started, source ${label(kind)}")
            src = kind; buf.clear()
        }
        val t = if (kind == SRC_RAW) 30 else target.update(jitterMs, tcp, 0, buf.underruns, now)
        buf.targetMs = t
        pathMs = netMs
        buf.write(pcm)
        lastAnyMs = now
        if (th == null) startTrack()
        latencyMs = (if (netMs >= 0) netMs else 0) + buf.sizeMs()
    }

    private fun startTrack() {
        val t = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val min = AudioTrack.getMinBufferSize(MmLink.SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val at = runCatching {
                val b = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(MmLink.SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(min, MmLink.SR / 25 * 2)).setTransferMode(AudioTrack.MODE_STREAM)
                if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                b.build()
            }.getOrNull()
            if (at == null) { L.w("Link: monitoring AudioTrack failed to open"); th = null; return@Thread }
            at.play()
            val f = ShortArray(MmLink.FRAME)
            try {
                while (th === Thread.currentThread() && mode != MODE_OFF && System.currentTimeMillis() - lastAnyMs < 2000) {
                    buf.read(f, f.size)
                    val g = gainDb
                    if (g > 0) {
                        val k = Math.pow(10.0, g / 20.0).toFloat()
                        for (i in f.indices) {
                            val x = f[i] / 32768f * k
                            // Soft limit: linear for |x| ≤ 0.7, smoothly compressed to within 1.0 above that
                            val a = kotlin.math.abs(x)
                            val y = if (a <= 0.7f) x else kotlin.math.sign(x) * (0.7f + 0.3f * kotlin.math.tanh((a - 0.7f) / 0.3f))
                            f[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                        }
                    }
                    if (at.write(f, 0, f.size) < 0) break
                }
            } finally {
                runCatching { at.stop() }; runCatching { at.release() }
                if (th === Thread.currentThread()) { th = null; if (src != SRC_SHELL) { src = SRC_NONE; latencyMs = -1 } }
            }
        }, "link-monitor")
        th = t; t.start()
    }

    private fun stopTrack() { th = null; buf.clear() }

    fun stop() { stopTrack(); if (src != SRC_SHELL) src = SRC_NONE; latencyMs = -1 }
}
