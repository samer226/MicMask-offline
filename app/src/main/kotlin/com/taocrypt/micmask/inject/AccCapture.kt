package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build

/**
 * test13: backing track source A —— in the injector process (shell / root / priv-app) register a 'player' loopback mix with AudioPolicy (AudioMix, MIX_TYPE_PLAYERS),
 * capturing USAGE_MEDIA / GAME / UNKNOWN playback by usage, optionally only the given apps (uid rules), by default excluding MicMask, shell itself and the target chat app (prevents loops).
 * Route flags: try LOOP_BACK|RENDER first (captured while the phone still plays aloud / to earphones, needs Android 13+), else try naming the current output device,
 * finally fall back to LOOP_BACK only (the phone no longer plays the original → [renderKept] = false; the console mixes the captured backing track into the monitor so the user still hears it).
 * The capture thread downmixes stereo to mono into [FloatSpsc]; the injector thread [read]s each block.
 * test14: called "scrcpy method" in the setting 'backing track capture method'; the other is [AccCaptureQuve] (LOOP_BACK only + replay by this process); in auto mode each falls back to the other (AccCapSwitch).
 * Idea taken from scrcpy's playback audio source (Apache-2.0, https://github.com/Genymobile/scrcpy), code written from scratch; neither verified on a real device.
 */
class AccCapture(private val sr: Int, private val log: (Char, String) -> Unit) : AccSource {
    companion object {
        const val ST_IDLE = 0; const val ST_RUN = 1; const val ST_SILENT = 2; const val ST_FAIL = 3
    }
    override val path = AccCapPath.SCRCPY
    private val ring = FloatSpsc(sr)
    @Volatile override var status = ST_IDLE; private set
    @Volatile override var note = ""; private set
    @Volatile override var renderKept = true; private set
    @Volatile override var heard = false; private set
    private var exUids = IntArray(0)
    private var incUids = IntArray(0)
    @Volatile private var running = false
    private var policy: Any? = null
    private var rec: AudioRecord? = null
    private var thread: Thread? = null
    private var am: AudioManager? = null
    /** Time of the last captured non-zero sample (to detect 'app forbids capture / DRM') */
    @Volatile private var lastSoundNs = 0L

    /** Binder thread: register and start capturing; returns the reason on failure */
    @Synchronized override fun start(ctx: Context, audioManager: AudioManager, include: IntArray, exclude: IntArray): String? {
        stop()
        am = audioManager; exUids = exclude; incUids = include
        val I = Integer.TYPE
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleB = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mixB = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val polB = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        fun rule(): Any {
            val rb = ruleB.getConstructor().newInstance()
            runCatching { ruleB.getMethod("setTargetMixRole", I).invoke(rb, ruleCls.getField("MIX_ROLE_PLAYERS").getInt(null)) }
            val usage = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
            for (u in intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)) {
                val a = AudioAttributes.Builder().setUsage(u).build()
                ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, usage, a)
            }
            val ruleUid = ruleCls.getField("RULE_MATCH_UID").getInt(null)
            if (include.isNotEmpty()) for (u in include) ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, ruleUid, Integer.valueOf(u))
            else for (u in exclude) runCatching { ruleB.getMethod("excludeMixRule", I, Any::class.java).invoke(rb, ruleUid, Integer.valueOf(u)) }
            return ruleB.getMethod("build").invoke(rb)!!
        }
        val fmt = AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val loop = mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null)
        val render = mixCls.getField("ROUTE_FLAG_RENDER").getInt(null)
        val errs = ArrayList<String>()
        // 1) LOOP_BACK|RENDER without a device (Android 13+); 2) name the current media output device; 3) LOOP_BACK only
        val outDev = runCatching { pickOutput(audioManager) }.getOrNull()
        val ways = ArrayList<Pair<String, Int>>()
        if (Build.VERSION.SDK_INT >= 33) ways += "loopback+render" to (loop or render)
        if (outDev != null) ways += "loopback+render@dev" to (loop or render)
        ways += "loopback" to loop
        for ((name, flags) in ways) {
            try {
                val mb = mixB.getConstructor(ruleCls).newInstance(rule())
                mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
                mixB.getMethod("setRouteFlags", I).invoke(mb, flags)
                if (name.endsWith("@dev")) mixB.getMethod("setDevice", android.media.AudioDeviceInfo::class.java).invoke(mb, outDev)
                val mix = mixB.getMethod("build").invoke(mb)
                val pb = polB.getConstructor(Context::class.java).newInstance(ctx)
                polB.getMethod("addMix", mixCls).invoke(pb, mix)
                val pol = polB.getMethod("build").invoke(pb)
                val rc = AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(audioManager, pol) as Int
                if (rc != 0) { errs += "$name: registerAudioPolicy=$rc"; continue }
                val r = runCatching { polCls.getMethod("createAudioRecordSink", mixCls).invoke(pol, mix) as AudioRecord? }.getOrNull()
                if (r == null || r.state != AudioRecord.STATE_INITIALIZED) {
                    errs += "$name: createAudioRecordSink state=${r?.state}"
                    runCatching { r?.release() }
                    runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(audioManager, pol) }
                    continue
                }
                policy = pol; rec = r; renderKept = flags and render != 0
                note = name
                break
            } catch (t: Throwable) {
                val e = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                errs += "$name: ${e.javaClass.simpleName}: ${e.message}"
            }
        }
        val r = rec
        if (r == null) { status = ST_FAIL; note = errs.joinToString("; "); log('W', "Backing track capture: could not register ($note)"); return note }
        log('I', "Backing track capture: $note (the music itself ${if (renderKept) "keeps playing" else "is taken over, played by the monitor"}) scope=${if (include.isNotEmpty()) "uid " + include.joinToString(",") else "media/game/unknown, without uid " + exclude.joinToString(",")}" +
            if (errs.isNotEmpty()) "; failed before: ${errs.joinToString("; ")}" else "")
        ring.clear(); running = true; heard = false; status = ST_RUN; lastSoundNs = System.nanoTime()
        thread = Thread({ loop(r) }, "micmask-acc-cap").apply { isDaemon = true; start() }
        return null
    }

    private fun pickOutput(am: AudioManager): android.media.AudioDeviceInfo? {
        val pref = intArrayOf(android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        for (t in pref) devs.firstOrNull { it.type == t }?.let { return it }
        return null
    }

    private fun loop(r: AudioRecord) {
        val n = sr / 100
        val st = ShortArray(n * 2); val mono = FloatArray(n)
        try {
            r.startRecording()
            var silentLogged = false
            while (running) {
                val k = r.read(st, 0, st.size)
                if (k < 0) { status = ST_FAIL; note = "read=$k"; log('W', "Backing track capture: read returned $k, stopping"); break }
                val f = k / 2
                var any = false
                for (i in 0 until f) { val v = (st[2 * i] + st[2 * i + 1]) / 65536f; mono[i] = v; if (st[2 * i].toInt() != 0 || st[2 * i + 1].toInt() != 0) any = true }
                ring.write(mono, f)
                val now = System.nanoTime()
                if (any) { lastSoundNs = now; heard = true; if (status == ST_SILENT) status = ST_RUN; silentLogged = false }
                else if (now - lastSoundNs > 3_000_000_000L && playing.get(now)) {
                    // media is playing but we keep capturing pure zeros: most likely the app forbids capture (allowAudioPlaybackCapture=false / DRM) or nothing matched
                    status = ST_SILENT
                    if (!silentLogged) { silentLogged = true; log('W', "Backing track capture: something is playing but only silence came in for 3 s (the app may forbid capturing / DRM, or isn't in scope)") }
                }
            }
        } catch (t: Throwable) { status = ST_FAIL; note = "${t.javaClass.simpleName}: ${t.message}"; log('W', "Backing track capture: thread failed: $note") }
        finally { runCatching { r.stop() } }
    }
    /** test14: first check by playback configurations whether 'other apps' are playing (the monitor is also USAGE_MEDIA, so isMusicActive stays true); fall back to isMusicActive if unreadable */
    private val playing = AccPlayWatch.Throttle { musicActive() }
    private fun musicActive(): Boolean = AccPlayWatch.othersPlaying(am, exUids, incUids) ?: runCatching { am?.isMusicActive == true }.getOrDefault(false)

    /** Injector thread: read one block; target backlog 40 ms, drop old data beyond 200 ms. Returns false = not capturing */
    override fun read(dst: FloatArray, n: Int): Boolean {
        if (!running) return false
        ring.read(dst, n, sr / 5, sr / 25)
        return true
    }

    @Synchronized override fun stop() {
        running = false
        thread?.let { runCatching { it.join(300) } }; thread = null
        rec?.let { runCatching { it.release() } }; rec = null
        policy?.let { p -> runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy")).invoke(am, p) } }
        policy = null
        if (status != ST_FAIL) status = ST_IDLE
    }
}
