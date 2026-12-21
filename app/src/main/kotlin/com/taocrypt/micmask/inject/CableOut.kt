package com.taocrypt.micmask.inject

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.abs
import kotlin.math.pow

/**
 * Level and timing on the last step, done so that the band stays as narrow as the output filter made it. Lowering 16-bit samples leaves rounding noise (28 dB below the voice at −50 dB), and dropping
 * samples to keep up with the other clock is a click: both are sound outside the band. So: float samples, every change of level over 10 ms, and a speed that differs by at most [MAX_DRIFT].
 */
class CableFeed(private val sr: Int) {
    companion object { const val MAX_DRIFT = 0.003 }
    private val old = FloatArray(3); private var at = 0.0; private var gain = 0f
    fun reset() { old.fill(0f); at = 0.0; gain = 0f }
    /** Silence came in between (underrun): start softly again */
    fun fadeIn() { gain = 0f }

    /** [x] at [speed] (1 = as it is) and [level] into [out]; returns how many samples. 3 samples of delay */
    fun run(x: ShortArray, n: Int, speed: Double, level: Float, out: FloatArray): Int {
        fun s(i: Int) = if (i < 3) old[i] else x[i - 3] / 32768f
        val step = 100f / sr; var k = 0
        // sample at+1 … of old + x; four neighbours each (Catmull-Rom)
        while (at.toInt() + 3 < n + 3) {
            val i = at.toInt(); val t = (at - i).toFloat(); val b = s(i + 1)
            val y = if (t == 0f) b else { val a = s(i); val c = s(i + 2); val d = s(i + 3); b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a))) }
            gain += (level - gain).coerceIn(-step, step)
            out[k++] = y * gain; at += speed
        }
        at -= n; val e = FloatArray(3) { s(n + it) }; e.copyInto(old)
        return k
    }

    /** Speed for a queue of [queued] samples on average that should be [target]: alone within 8 ms, then gently */
    fun speed(queued: Double, target: Int): Double { val off = (queued - target) / sr; return if (abs(off) < 0.008) 1.0 else 1 + (off * 0.15).coerceIn(-MAX_DRIFT, MAX_DRIFT) }
}

/**
 * The changed voice on a cable: out of this phone's headphone socket (or a USB adapter) into the microphone input of another phone, which makes the call. Works for every call,
 * ordinary phone calls too, and needs neither Shizuku nor root, because nothing is injected on this phone.
 *
 * Only ever plays into a cable. With none plugged in, or pulled out in the middle, there is silence, never the loudspeaker. While its plug is in, the other phone listens to nothing else,
 * so whatever fails here, it hears silence and not the real voice; pulled out over there, it switches to its own microphone, which nothing here can prevent.
 * One thread writes; [close] comes after it has ended.
 */
class CableOut(private val am: AudioManager, private val sr: Int, private val log: (Char, String) -> Unit, private val newTrack: () -> AudioTrack) {   // a float track
    companion object {
        /** Best first: a socket made for it, the headphone socket, then USB adapters. A headset with a microphone counts too: some cables look like one */
        private val SOCKET = listOf(AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)
        private val USB = listOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        /** The outputs [port] allows: 0 = any (socket first), 1 = only the headphone socket, 2 = only USB */
        private fun allowed(port: Int) = when (port) { 1 -> SOCKET; 2 -> USB; else -> SOCKET + USB }
        /** Which of the connected outputs is the cable, by type; -1 = none */
        fun pick(types: List<Int>, port: Int = 0): Int = allowed(port).let { ok -> types.indices.filter { types[it] in ok }.minByOrNull { ok.indexOf(types[it]) } ?: -1 }
        fun find(am: AudioManager): AudioDeviceInfo? = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).let { l -> l.getOrNull(pick(l.map { it.type }, port)) }

        /** Settings, set in the app (the same process in this mode): output (see [allowed]) and queue length in ms (read at each start) */
        @Volatile var port = 0
        @Volatile var bufMs = 40
        const val MIN_BUF = 20; const val MAX_BUF = 200

        /** A microphone input wants a hundredth of what a headphone socket gives. Set in the app, which is the same process in this mode */
        @Volatile var gainDb = -20f
        const val MIN_DB = -50f

        /** What a call carries, Hz: 1 = ordinary (narrowband AMR of 2G and 3G), 2 = HD voice (wideband AMR; above 6.4 kHz the receiver makes sound up), 3 = the user's [own] */
        fun band(call: Int, own: Pair<Float, Float> = OWN): Pair<Float, Float>? = when (call) { 1 -> 100f to 3400f; 2 -> 80f to 6400f; 3 -> own; else -> null }
        val OWN = 300f to 3400f
        /** Where the own band's lowest and highest frequency may be set, Hz (at least 200 Hz apart) */
        val OWN_LO = 50f..1000f; val OWN_HI = 1000f..8000f
        /** Peaks are held this far down (dB), default and range; never 0, or an overload could put sound outside the band again */
        const val PEAK = -6f; const val MIN_PEAK = -20f; const val MAX_PEAK = -1f
        /**
         * Fits the output filter's settings in [a] to a call: nothing leaves outside [band], and a narrower band of the user's stays as narrow as it is. Pitch, resonances and timing are not
         * touched. Loud peaks are held [peak] dB down (6 by default), in front of the band limit, so that neither they nor an overloaded microphone input make sound outside the band.
         */
        fun fit(a: FloatArray, call: Int, own: Pair<Float, Float> = OWN, peak: Float = PEAK) {
            val (lo, hi) = band(call, own) ?: return
            val pk = peak.coerceIn(MIN_PEAK, MAX_PEAK)
            a[FxChain.P_OUT_HP] = maxOf(a[FxChain.P_OUT_HP], lo); a[FxChain.P_OUT_LP] = minOf(a[FxChain.P_OUT_LP], hi); a[FxChain.P_OUT_CUT] = 1f
            a[FxChain.P_OUT_MAX] = if (a[FxChain.P_OUT_MAX] == 0f) pk else minOf(a[FxChain.P_OUT_MAX], pk)
        }
    }

    /** on / unplugged / off */
    @Volatile var state = "off"; private set
    private var track: AudioTrack? = null
    private val feed = CableFeed(sr); private var target = sr * 40 / 1000; private var queued = target.toDouble(); private var written = 0L; private var under = 0
    private var checked = false; private var ticks = 0
    private val out = FloatArray(sr / 50); private val zeros = FloatArray(sr / 4)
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
        target = sr * bufMs.coerceIn(MIN_BUF, MAX_BUF) / 1000
        feed.reset(); queued = target.toDouble(); written = 0; under = 0; checked = false; ticks = 0; track = t; state = "on"
        log('I', "cable: playing into output ${d.type}")
        return true
    }

    private fun unplug(why: String) {
        val t = track ?: return; track = null; state = "unplugged"
        runCatching { t.pause(); t.flush() }; runCatching { t.release() }
        log('W', "cable: $why, silent until it is back")
    }

    private fun silence(t: AudioTrack, n: Long) { val w = t.write(zeros, 0, n.coerceIn(0, zeros.size.toLong()).toInt(), AudioTrack.WRITE_NON_BLOCKING); if (w > 0) written += w }

    /** Audio thread, never waits. [n] up to 10 ms */
    fun write(x: ShortArray, n: Int, muted: Boolean) {
        ticks++
        val t = track ?: run { if (ticks % 50 == 0) plug(); return }
        // where the sound really goes: right after the start and then 20 times a second. Until that is known to be the cable, only silence is played
        if (!checked || ticks % 5 == 0) {
            val type = runCatching { t.routedDevice?.type }.getOrNull()
            if (type != null && type !in allowed(port)) { unplug("output went to $type"); ticks = 0; return }
            if (type != null) checked = true else if (ticks > 100 && !checked) { unplug("no output after a second"); ticks = 0; return }
        }
        val head = t.playbackHeadPosition.toLong() and 0xffffffffL; val now = (written - head).coerceAtLeast(0)
        if (head == 0L) { if (now < target) silence(t, target - now); return }   // not running yet
        val u = t.underrunCount
        if (u > under && now < target / 2) { silence(t, target - now); feed.fadeIn(); queued = target.toDouble() }
        under = u
        if (now > target * 2) { feed.fadeIn(); return }   // a hiccup of the system let sound pile up: leave this block out
        queued += (now - queued) * 0.02
        val k = feed.run(x, n, feed.speed(queued, target), if (checked && !muted) 10f.pow(gainDb / 20f) else 0f, out)
        val w = t.write(out, 0, k, AudioTrack.WRITE_NON_BLOCKING)
        if (w < 0) { unplug("write=$w"); ticks = 0 } else written += w
    }

    fun close() { track?.let { t -> runCatching { t.pause(); t.flush() }; runCatching { t.release() } }; track = null; state = "off"; runCatching { am.abandonAudioFocusRequest(focus) } }
}
