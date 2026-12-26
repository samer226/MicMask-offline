package com.taocrypt.micmask.inject

import kotlin.math.abs
import kotlin.math.pow

/**
 * test13: lightweight three-channel mixing console (injector thread, after the sound card chain / AI chain).
 *
 * Channels: 0 voice (processed mic), 1 sound packs / TTS, 2 backing track. Each: fader (dB), mute, level sent to the 'send' bus, level sent to the 'monitor' bus.
 * Buses: send (written to the injection channel, heard by the other side) and monitor (this phone's earphones), each with a master fader.
 *
 * Backing alignment: the monitor bus uses the undelayed backing (the user sings along to it), the send bus backing goes through a delay line, [targetDelay] samples late
 * (= chain latency of the voice from mic to mix point + latency of the backing sounding on this phone + manual trim, computed and written in by the Binder-side control thread).
 * On delay changes, cross-fade within one block (old read point → new read point), no clicks. The delay line is sample exact; alignment error comes only from the delay estimate itself.
 *
 * Usage (audio thread, per block): [accPrepare] first computes this block's 'for send (delayed)' and 'for monitor (undelayed)' backing (take them before the kX rack if it uses the FX bus),
 * then after the voice has gone through the effect chain, [mix]. Parameters go through [set] (Binder thread) via a triple buffer. The audio thread neither allocates nor locks.
 * With default parameters (voice 0 dB to both buses, backing off) the send is sample-identical to test12: send = voice + SFX (soft limit same as the old mixSfx);
 * since test20 SFX also go to the monitor by default (0 dB), monitor = send (test13–19: monitor = voice).
 * Pure Kotlin, run directly by JVM unit tests.
 */
class ConsoleMix(private val sr: Int = 48000, maxDelayMs: Int = 2000, private val maxBlock: Int = 4800) {
    companion object {
        const val CH_VOICE = 0; const val CH_SFX = 1; const val CH_ACC = 2
        const val CHN = 3
        /** 4 items per channel: fader dB, mute (0/1), send-bus dB, monitor-bus dB */
        const val O_FADER = 0; const val O_MUTE = 1; const val O_SEND = 2; const val O_MON = 3
        fun idx(ch: Int, o: Int) = ch * 4 + o
        const val P_SEND_MASTER = 12   // send bus master fader dB
        const val P_MON_MASTER = 13    // monitor bus master fader dB
        const val P_ACC_TRIM = 14      // backing alignment trim ms (-200..+200, positive = backing in the send a bit later)
        const val P_CAP_MON = 15       // also mix captured backing into the monitor (0/1; default 0: the user hears the original app's playback)
        const val P_KX_ACC = 16        // feed backing into the kX rack FX bus (0/1)
        const val P_DUCK = 17          // test17: talk-over ducking (0/1, default 0): lower the backing while talking (backing in both send and monitor buses)
        const val P_DUCK_DB = 18       // test17: ducking depth dB (Ducker.DEPTH_MIN..DEPTH_MAX, default -12)
        // test20: reverb (separate echo unit EchoRack, see EchoUnit.kt): switch, amount 0..1, position (EchoRack.POS_*), also in monitor when post-mix (0/1, default 1)
        const val P_ECHO_ON = 19
        const val P_ECHO_AMT = 20
        const val P_ECHO_POS = 21
        const val P_ECHO_MON = 22
        val ECHO_KEYS = intArrayOf(P_ECHO_ON, P_ECHO_AMT, P_ECHO_POS, P_ECHO_MON)
        const val N = 23
        /** Fader floor: ≤ this value = silent */
        const val OFF_DB = -60f
        const val MAX_DB = 12f
        const val TRIM_MS = 200

        /** test20: SFX to monitor defaults to 0 dB (formerly -60 = off): while voice changing, local SFX listening goes through the console monitor bus, audible by default */
        fun defaults(): FloatArray = FloatArray(N).also { it[P_DUCK_DB] = Ducker.DEPTH_DEFAULT
            it[P_ECHO_AMT] = com.taocrypt.micmask.ConsoleEcho.DEFAULT; it[P_ECHO_POS] = EchoRack.POS_DEFAULT.toFloat(); it[P_ECHO_MON] = 1f }
        /** test20: the four reverb items are the console's own settings: applying a preset / restoring defaults keeps the current values (these four in [next] are replaced by those in [cur]) */
        fun keepEcho(next: FloatArray, cur: FloatArray): FloatArray { val q = pad(next); val c = pad(cur); for (i in ECHO_KEYS) q[i] = c[i]; return q }
        fun pad(a: FloatArray?): FloatArray { val d = defaults(); if (a != null) System.arraycopy(a, 0, d, 0, minOf(a.size, N)); return d }
        fun isDefault(a: FloatArray): Boolean { val d = defaults(); val q = pad(a); for (i in 0 until N) if (abs(q[i] - d[i]) > 1e-4f) return false; return true }
        fun gain(db: Float): Float = if (db <= OFF_DB) 0f else if (db == 0f) 1f else 10f.pow(db.coerceAtMost(MAX_DB) / 20f)

        /** Same soft limit as test12's mixSfx (compress above ±0.95) */
        @JvmStatic fun soft(y: Float): Float =
            if (y > 0.95f) 0.95f + (y - 0.95f) / (1f + (y - 0.95f) * 20f) else if (y < -0.95f) -0.95f + (y + 0.95f) / (1f - (y + 0.95f) * 20f) else y
    }

    /**
     * test20: gain (linear) of the SFX channel in the monitor = muted ? 0 : SFX fader × SFX monitor send × monitor master fader.
     * The app's "Play aloud while sending to mic" (SpeakerSfx local playback when monitor is off) multiplies by this; monitor fader / SFX monitor send at bottom or muted = no playback.
     */
    object SfxMon {
        @JvmStatic fun gain(m: FloatArray): Float { val q = pad(m)
            return if (q[idx(CH_SFX, O_MUTE)] > 0.5f) 0f else gain(q[idx(CH_SFX, O_FADER)]) * gain(q[idx(CH_SFX, O_MON)]) * gain(q[P_MON_MASTER]) }
    }

    private val box = ParamTripleBuffer(N)
    private val pIn = FloatArray(N)
    private val p = defaults()
    fun set(a: FloatArray) = box.publish(pad(a))

    /** When capture falls back to LOOP_BACK only (the phone's original sound is taken over), force the captured backing into the monitor */
    @Volatile var capMonForce = false
    /** Send bus backing delay (samples), written by the control thread; read once per block by the audio thread */
    @Volatile var targetDelay = 0
    /** Delay actually in use (samples, for diagnostics / UI) */
    @Volatile var appliedDelay = 0; private set
    private val dlen = sr * maxDelayMs / 1000 + maxBlock
    private val dl = FloatArray(dlen)
    private var dw = 0
    private var curD = 0
    /** Samples left to play in the delay line after the backing stopped */
    private var tail = 0

    /** This block's backing: for send (delayed), for monitor (undelayed) */
    val accSend = FloatArray(maxBlock)
    val accMon = FloatArray(maxBlock)
    private var accLive = false   // this block's send backing may be non-zero
    private var accMonLive = false
    private var accFromCap = false

    // levels (written by the audio thread, peak hold decays after about 300 ms; read by the UI): voice, SFX, backing (post-fader), send, monitor
    val meters = FloatArray(5)
    private val decay: Float = 0.5f.pow(1f / (0.3f * sr / 480f))

    // smoothed effective gains (each block ramps linearly from old to new)
    private val gS = FloatArray(CHN); private val gM = FloatArray(CHN)
    private val tS = FloatArray(CHN); private val tM = FloatArray(CHN)
    private var first = true
    /** test17: talk-over ducking (sidechain = post-fader voice peak) */
    private val duck = Ducker(sr)
    /** Current ducking gain (linear, 1 = not lowered; for diagnostics / tests) */
    val duckGain: Float get() = duck.gain

    private fun pollParams() { if (box.poll(pIn)) System.arraycopy(pIn, 0, p, 0, N); syncEcho() }

    /** test20: reverb units (four positions); parameters follow the console parameters */
    val echo = EchoRack(sr, maxBlock)
    private fun syncEcho() = echo.set(p[P_ECHO_ON] > 0.5f, p[P_ECHO_AMT], EchoRack.pos(p[P_ECHO_POS]), p[P_ECHO_MON] > 0.5f)
    /** Reverb positions on the voice chain (EchoRack.POS_FX / POS_KX / POS_JDSP): called by the audio thread after the corresponding processing */
    fun echoStage(pos: Int, buf: FloatArray, n: Int) { pollParams(); echo.stage(pos, buf, n) }

    /** [accSend] of this block is valid (backing playing or delay line tail not finished) */
    val accSendLive: Boolean get() = accLive
    /** Whether the backing into the kX rack (FX bus) is on */
    val kxAcc: Boolean get() = p[P_KX_ACC] > 0.5f
    /** Trim in the current parameters (samples) */
    fun trimSamples(): Int = (p[P_ACC_TRIM].coerceIn(-TRIM_MS.toFloat(), TRIM_MS.toFloat()) * sr / 1000f).toInt()

    /** test15: backing gain for the overlay recording's mix-in = backing channel fader / mute × backing send level (without the bus fader); called by the audio thread */
    fun accRecGain(): Float = chGain(CH_ACC) * gain(p[idx(CH_ACC, O_SEND)])

    private fun chGain(ch: Int): Float = if (p[idx(ch, O_MUTE)] > 0.5f) 0f else gain(p[idx(ch, O_FADER)])

    /**
     * Audio thread, call first each block: [acc] this block's backing as is (undelayed), [accOn] whether this block has backing, [fromCapture] from capture (not mixed into monitor by default).
     * Results in [accSend] / [accMon] (backing channel fader / mute applied, bus level not), for the kX FX bus and [mix].
     */
    fun accPrepare(acc: FloatArray?, accOn: Boolean, fromCapture: Boolean, n: Int) {
        pollParams()
        accFromCap = fromCapture
        val g = chGain(CH_ACC)
        val td = (targetDelay).coerceIn(0, dlen - maxBlock - 1)
        val active = accOn && acc != null
        if (!active && tail <= 0) {
            accLive = false; accMonLive = false
            if (curD != td) curD = td
            appliedDelay = curD
            return
        }
        // write the delay line (write 0 when the backing stops, to let the tail finish)
        var w = dw
        for (i in 0 until n) { dl[w] = if (active) acc!![i] else 0f; w++; if (w == dlen) w = 0 }
        // read: read point = write point − delay (sample i of this block corresponds to write position dw + i)
        val d0 = curD; val d1 = td
        if (d0 == d1) {
            var r = dw - d0; if (r < 0) r += dlen
            for (i in 0 until n) { accSend[i] = dl[r] * g; r++; if (r == dlen) r = 0 }
        } else {
            var r0 = dw - d0; if (r0 < 0) r0 += dlen
            var r1 = dw - d1; if (r1 < 0) r1 += dlen
            val inv = 1f / n
            for (i in 0 until n) {
                val a = (i + 1) * inv
                accSend[i] = (dl[r0] * (1f - a) + dl[r1] * a) * g
                r0++; if (r0 == dlen) r0 = 0; r1++; if (r1 == dlen) r1 = 0
            }
            curD = d1
        }
        dw = w
        appliedDelay = curD
        if (active) { for (i in 0 until n) accMon[i] = acc!![i] * g; tail = curD + n } else { java.util.Arrays.fill(accMon, 0, n, 0f); tail -= n }
        accLive = true; accMonLive = active
    }

    /**
     * Audio thread: [voice] in = processed voice, out = send bus; [mon] out = monitor bus; [sfx] this block's SFX ([sfxOn] = present); [heard] = the voice for the ear return, if it differs.
     */
    fun mix(voice: FloatArray, sfx: FloatArray, sfxOn: Boolean, mon: FloatArray, n: Int, heard: FloatArray = voice) {
        pollParams()
        val gv = chGain(CH_VOICE); val gs = chGain(CH_SFX)
        val sm = gain(p[P_SEND_MASTER]); val mm = gain(p[P_MON_MASTER])
        tS[CH_VOICE] = gv * gain(p[idx(CH_VOICE, O_SEND)]) * sm
        tM[CH_VOICE] = gv * gain(p[idx(CH_VOICE, O_MON)]) * mm
        tS[CH_SFX] = gs * gain(p[idx(CH_SFX, O_SEND)]) * sm
        tM[CH_SFX] = gs * gain(p[idx(CH_SFX, O_MON)]) * mm
        tS[CH_ACC] = gain(p[idx(CH_ACC, O_SEND)]) * sm          // the backing channel fader was already applied in accPrepare
        tM[CH_ACC] = if (accFromCap && p[P_CAP_MON] <= 0.5f && !capMonForce) 0f else gain(p[idx(CH_ACC, O_MON)]) * mm
        if (first) { first = false; for (c in 0 until CHN) { gS[c] = tS[c]; gM[c] = tM[c] } }

        // levels (post-fader, pre-bus)
        var pv = 0f; for (i in 0 until n) { val a = abs(voice[i]); if (a > pv) pv = a }
        meter(0, pv * gv)
        // test17: talk-over ducking: ramp linearly within the block from the previous block's ducking gain to this one (affects the backing only)
        val dk0 = duck.gain
        val dk1 = duck.step(pv * gv, n, p[P_DUCK] > 0.5f, p[P_DUCK_DB])
        val ducking = dk0 < 1f || dk1 < 1f
        var ps = 0f; if (sfxOn) for (i in 0 until n) { val a = abs(sfx[i]); if (a > ps) ps = a }
        meter(1, ps * gs)
        var pa = 0f; if (accLive) for (i in 0 until n) { val a = abs(if (accMonLive) accMon[i] else accSend[i]); if (a > pa) pa = a }
        meter(2, pa)

        val inv = 1f / n
        // ---- monitor ----
        val mv0 = gM[CH_VOICE]; val mv1 = tM[CH_VOICE]
        val ms0 = gM[CH_SFX]; val ms1 = tM[CH_SFX]
        val ma0 = gM[CH_ACC]; val ma1 = tM[CH_ACC]
        val monS = sfxOn && (ms0 > 0f || ms1 > 0f)
        val monA = accMonLive && (ma0 > 0f || ma1 > 0f)
        if (mv0 == 1f && mv1 == 1f && !monS && !monA) System.arraycopy(heard, 0, mon, 0, n)
        else {
            for (i in 0 until n) {
                val a = (i + 1) * inv
                var y = heard[i] * (mv0 + (mv1 - mv0) * a)
                if (monS) y += sfx[i] * (ms0 + (ms1 - ms0) * a)
                if (monA) y += accMon[i] * (ma0 + (ma1 - ma0) * a) * (if (ducking) dk0 + (dk1 - dk0) * a else 1f)
                mon[i] = if (monS || monA) soft(y) else y
            }
        }
        // ---- send ----
        val sv0 = gS[CH_VOICE]; val sv1 = tS[CH_VOICE]
        val ss0 = gS[CH_SFX]; val ss1 = tS[CH_SFX]
        val sa0 = gS[CH_ACC]; val sa1 = tS[CH_ACC]
        val sndS = sfxOn && (ss0 > 0f || ss1 > 0f)
        val sndA = accLive && (sa0 > 0f || sa1 > 0f)
        val vUnity = sv0 == 1f && sv1 == 1f
        if (!(vUnity && !sndS && !sndA)) {
            for (i in 0 until n) {
                val a = (i + 1) * inv
                var y = if (vUnity) voice[i] else voice[i] * (sv0 + (sv1 - sv0) * a)
                if (sndS) y += sfx[i] * (if (ss0 == ss1) ss1 else ss0 + (ss1 - ss0) * a)
                if (sndA) y += accSend[i] * (if (sa0 == sa1) sa1 else sa0 + (sa1 - sa0) * a) * (if (ducking) dk0 + (dk1 - dk0) * a else 1f)
                voice[i] = if (sndS || sndA) soft(y) else y
            }
        }
        for (c in 0 until CHN) { gS[c] = tS[c]; gM[c] = tM[c] }
        // test20: reverb 'after mixing': send bus (with backing / SFX) and monitor bus (only if echo in monitor is on); levels are computed after the reverb
        echo.bus(voice, mon, n)
        var pso = 0f; for (i in 0 until n) { val a = abs(voice[i]); if (a > pso) pso = a }
        meter(3, pso)
        var pmo = 0f; for (i in 0 until n) { val a = abs(mon[i]); if (a > pmo) pmo = a }
        meter(4, pmo)
    }

    private fun meter(i: Int, v: Float) { val m = meters[i] * decay; meters[i] = if (v > m) v else m }

    /** Clear the delay line (on changing backing source / restarting, called by the Binder side while the audio thread is stopped; not while it runs) */
    fun reset() { java.util.Arrays.fill(dl, 0f); dw = 0; tail = 0; accLive = false; accMonLive = false; meters.fill(0f); duck.reset(); echo.reset() }
}

/** Console levels and backing state (reply to TX_MIX op 2): peaks = voice / SFX / backing / send / monitor (linear peaks), delayMs = current send backing delay */
class MixMeter(val peaks: FloatArray, val delayMs: Int, val src: Int, val playing: Boolean, val posMs: Int, val lenMs: Int, val looping: Boolean,
               val capStatus: Int, val renderKept: Boolean, val capNote: String, val monQueueMs: Int,
               /** test14: capture path currently running (AccCapPath) and the method the injector process received (AccCapMode); old injector process = NONE / AUTO */
               val capPath: Int = AccCapPath.NONE, val capMode: Int = AccCapMode.AUTO)
