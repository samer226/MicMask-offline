package com.taocrypt.micmask.inject

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import com.taocrypt.micmask.MonQueue
import kotlin.math.pow

/**
 * The changed voice on a cable: out of this phone's headphone socket (or a USB adapter) into the microphone input of another phone, which makes the call. Works for every call,
 * ordinary phone calls too, and needs neither Shizuku nor root, because nothing is injected on this phone.
 *
 * Only ever plays into a cable. With none plugged in, or pulled out in the middle, there is silence, never the loudspeaker. While its plug is in, the other phone listens to nothing else,
 * so whatever fails here, it hears silence and not the real voice; pulled out over there, it switches to its own microphone, which nothing here can prevent.
 * One thread writes; [close] comes after it has ended.
 */
class CableOut(private val am: AudioManager, private val sr: Int, private val log: (Char, String) -> Unit, private val newTrack: () -> AudioTrack) {
    companion object {
        /** Best first: a socket made for it, the headphone socket, then USB adapters. A headset with a microphone counts too: some cables look like one */
        private val ORDER = listOf(AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        /** Which of the connected outputs is the cable, by type; -1 = none */
        fun pick(types: List<Int>): Int = types.indices.filter { types[it] in ORDER }.minByOrNull { ORDER.indexOf(types[it]) } ?: -1
        fun find(am: AudioManager): AudioDeviceInfo? = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).let { l -> l.getOrNull(pick(l.map { it.type })) }

        /** A microphone input wants a hundredth of what a headphone socket gives. Set in the app, which is the same process in this mode */
        @Volatile var gainDb = -20f
        const val MIN_DB = -50f

        /** What a call carries, Hz: 1 = ordinary (narrowband AMR of 2G and 3G), 2 = HD voice (wideband AMR; above 6.4 kHz the receiver makes sound up) */
        fun band(call: Int): Pair<Float, Float>? = when (call) { 1 -> 100f to 3400f; 2 -> 80f to 6400f; else -> null }
        /**
         * Fits the output filter's settings in [a] to a call: nothing leaves outside [band], and a narrower band of the user's stays as narrow as it is. Pitch, resonances and timing are not
         * touched. Loud peaks are held 6 dB down, in front of the band limit, so that neither they nor an overloaded microphone input make sound outside the band.
         */
        fun fit(a: FloatArray, call: Int) {
            val (lo, hi) = band(call) ?: return
            a[FxChain.P_OUT_HP] = maxOf(a[FxChain.P_OUT_HP], lo); a[FxChain.P_OUT_LP] = minOf(a[FxChain.P_OUT_LP], hi); a[FxChain.P_OUT_CUT] = 1f
            a[FxChain.P_OUT_MAX] = if (a[FxChain.P_OUT_MAX] == 0f) -6f else minOf(a[FxChain.P_OUT_MAX], -6f)
        }
    }

    /** on / unplugged / off */
    @Volatile var state = "off"; private set
    private var track: AudioTrack? = null
    private val queue = MonQueue(sr, 40); private var written = 0L; private var under = -1
    private var checked = false; private var ticks = 0
    private var out = ShortArray(0); private val zeros = ShortArray(sr / 10)
    /** Keeps other apps' sound and notifications out of the call */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()

    /** Null = playing into the cable, else why not */
    fun open(): String? {
        if (!plug()) return "没有插上线：请先用音频线连接另一部手机"
        runCatching { am.requestAudioFocus(focus) }
        return null
    }

    private fun plug(): Boolean {
        val d = find(am) ?: return false
        val t = runCatching { newTrack() }.getOrElse { log('E', "cable: no audio track: ${it.message}"); return false }
        if (!t.setPreferredDevice(d)) { t.release(); log('W', "cable: the system refused output ${d.type}"); return false }
        runCatching { t.play() }.onFailure { t.release(); return false }
        queue.reset(); written = 0; under = -1; checked = false; ticks = 0; track = t; state = "on"
        log('I', "cable: playing into output ${d.type}")
        return true
    }

    private fun unplug(why: String) {
        val t = track ?: return; track = null; state = "unplugged"
        runCatching { t.pause(); t.flush() }; runCatching { t.release() }
        log('W', "cable: $why, silent until it is back")
    }

    /** Audio thread, never waits */
    fun write(x: ShortArray, n: Int) {
        ticks++
        val t = track ?: run { if (ticks % 50 == 0) plug(); return }
        // where the sound really goes: right after the start and then 20 times a second. Until that is known to be the cable, only silence is played
        if (!checked || ticks % 5 == 0) {
            val type = runCatching { t.routedDevice?.type }.getOrNull()
            if (type != null && type !in ORDER) { unplug("output went to $type"); ticks = 0; return }
            if (type != null) checked = true else if (ticks > 100 && !checked) { unplug("no output after a second"); ticks = 0; return }
        }
        if (out.size < n) out = ShortArray(n)
        val g = if (checked) 10f.pow(gainDb / 20f) else 0f
        for (i in 0 until n) out[i] = (x[i] * g).toInt().toShort()
        val head = t.playbackHeadPosition.toLong() and 0xffffffffL; val u = t.underrunCount
        queue.plan((written - head).coerceAtLeast(0), under in 0 until u, n, headMoving = head > 0); under = u
        var pre = queue.prefill
        while (pre > 0) { val w = t.write(zeros, 0, minOf(pre, zeros.size), AudioTrack.WRITE_NON_BLOCKING); if (w <= 0) break; written += w; pre -= w }
        val skip = queue.skip.coerceIn(0, n); val w = t.write(out, skip, n - skip, AudioTrack.WRITE_NON_BLOCKING)
        if (w < 0) { unplug("write=$w"); ticks = 0 } else written += w
    }

    fun close() { track?.let { t -> runCatching { t.pause(); t.flush() }; runCatching { t.release() } }; track = null; state = "off"; runCatching { am.abandonAudioFocusRequest(focus) } }
}
