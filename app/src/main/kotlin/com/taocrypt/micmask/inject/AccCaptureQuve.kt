/*
 * MicMask — backing track capture, "Quve method".
 *
 * Approach adapted from Quve (https://github.com/nanbeimerco/Quve, GPL-3.0, AudioLoopbackUserService.kt, v1.11.2 / 54d4720):
 * in a uid 2000 (shell) process register a player loopback AudioPolicy with only ROUTE_FLAG_LOOP_BACK (no RENDER), capturing media / game / unknown by usage
 * (preferably the 'exclude the other usages' form, rules in AccCapPlan.planMixRules), with excludeMixRule excluding this process and other uids;
 * register with registerAudioPolicyStatic (if that fails, AudioManager.registerAudioPolicy);
 * for the AudioRecord sink use createAudioRecordSink first, if unavailable build it with REMOTE_SUBMIX + "addr=<registration>" + SUBMIX_FIXED_VOLUME;
 * the captured stereo is replayed with a low-latency AudioTrack of this (excluded) process, so the phone still hears the original with no feedback; 10 ms per block.
 * The idea of attributing the recording to the shell package when building the sink is from ViPER4Shizuku's capture-shizuku (https://github.com/Jirayu-ninl/ViPER4Shizuku,
 * GPL-3.0, Copyright (C) 2026 TheIceJi; CaptureUserService.createSink: on Android 16 audioserver rejects recordings whose package name and uid don't match).
 * MicMask changes: output downmixed to mono into FloatSpsc for the injector thread; on replay failure fall back to playback by the console monitor; 'media playing but all zeros for 3 s' detection.
 * None verified on a real device.
 *
 * This file is part of MicMask, free software under the GNU General Public License v3.0 (or later).
 * Portions adapted from Quve and ViPER4Shizuku, both licensed under the GNU General Public License v3.0.
 */
package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Looper

class AccCaptureQuve(private val sr: Int, private val log: (Char, String) -> Unit) : AccSource {
    companion object {
        private const val BLOCK_FRAMES_MS = 10
        /** Target buffer of the replay AudioTrack (frames): 40 ms; too small underruns and clicks, too large sounds laggy (inferred) */
        private const val TRACK_TARGET_MS = 40
    }
    override val path = AccCapPath.QUVE
    private val ring = FloatSpsc(sr)
    @Volatile override var status = AccCapture.ST_IDLE; private set
    @Volatile override var note = ""; private set
    @Volatile override var renderKept = true; private set
    @Volatile private var running = false
    private var policy: Any? = null
    private var regStatic = false
    private var rec: AudioRecord? = null
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var am: AudioManager? = null
    private var exUids = IntArray(0)
    private var incUids = IntArray(0)
    @Volatile private var lastSoundNs = 0L
    @Volatile override var heard = false; private set

    private val playing = AccPlayWatch.Throttle { AccPlayWatch.othersPlaying(am, exUids, incUids) == true }
    private val ruleCls by lazy { Class.forName("android.media.audiopolicy.AudioMixingRule") }
    private val ruleB by lazy { Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder") }
    private val mixCls by lazy { Class.forName("android.media.audiopolicy.AudioMix") }
    private val mixB by lazy { Class.forName("android.media.audiopolicy.AudioMix\$Builder") }
    private val polCls by lazy { Class.forName("android.media.audiopolicy.AudioPolicy") }
    private val polB by lazy { Class.forName("android.media.audiopolicy.AudioPolicy\$Builder") }

    @Synchronized override fun start(ctx: Context, audioManager: AudioManager, include: IntArray, exclude: IntArray): String? {
        stop()
        am = audioManager; exUids = exclude; incUids = include
        val reported = runCatching { NON_CAPTURED_USAGES.map { AudioAttributes.Builder().setUsage(it).build().usage } }.getOrDefault(NON_CAPTURED_USAGES)
        val plans = ArrayList<MixRulePlan>()
        val p0 = planMixRules(exclude, reported, include)
        plans += p0
        if (p0.excludeUsages) plans += planMixRulesInclusive(exclude)
        val errs = ArrayList<String>()
        for (plan in plans) {
            val tag = if (plan.excludeUsages) "exclude-usages" else "include-usages"
            var pol: Any? = null
            try {
                val rule = buildRule(plan)
                val fmt = AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                val mb = mixB.getConstructor(ruleCls).newInstance(rule)
                mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
                mixB.getMethod("setRouteFlags", Integer.TYPE).invoke(mb, mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
                val mix = mixB.getMethod("build").invoke(mb)!!
                val pb = polB.getConstructor(Context::class.java).newInstance(ctx)
                Looper.getMainLooper()?.let { l -> runCatching { polB.getMethod("setLooper", Looper::class.java).invoke(pb, l) } }
                polB.getMethod("addMix", mixCls).invoke(pb, mix)
                pol = polB.getMethod("build").invoke(pb)!!
                val rc = register(pol, audioManager)
                if (rc != 0) { errs += "$tag: register=$rc"; pol = null; continue }
                val r = createSink(ctx, pol, mix)
                if (r == null || r.state != AudioRecord.STATE_INITIALIZED) {
                    errs += "$tag: sink state=${r?.state}"
                    runCatching { r?.release() }; unregister(pol); pol = null
                    continue
                }
                policy = pol; rec = r
                note = "$tag ${if (regStatic) "static" else "am"}"
                log('I', "Backing track capture (Quve): rules $plan")
                break
            } catch (t: Throwable) {
                val e = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                errs += "$tag: ${e.javaClass.simpleName}: ${e.message}"
                pol?.let { unregister(it) }
            }
        }
        val r = rec
        if (r == null) { status = AccCapture.ST_FAIL; note = errs.joinToString("; "); log('W', "Backing track capture (Quve): could not register ($note)"); return note }
        // replay: this process's uid is excluded, so the replay isn't captured again
        val t = runCatching { newTrack(ctx) }.onFailure { log('W', "Backing track capture (Quve): couldn't create the playback AudioTrack ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
        if (t != null && t.state == AudioTrack.STATE_INITIALIZED) { track = t; renderKept = true }
        else { runCatching { t?.release() }; track = null; renderKept = false }
        log('I', "Backing track capture (Quve): $note, the music itself ${if (renderKept) "is played back by this process (about ${TRACK_TARGET_MS} ms buffer)" else "is taken over, played by the monitor"}" +
            if (errs.isNotEmpty()) "; failed before: ${errs.joinToString("; ")}" else "")
        ring.clear(); running = true; heard = false; status = AccCapture.ST_RUN; lastSoundNs = System.nanoTime()
        thread = Thread({ loop(r, track) }, "micmask-acc-quve").apply { isDaemon = true; start() }
        return null
    }

    private fun buildRule(plan: MixRulePlan): Any {
        val I = Integer.TYPE
        val rb = ruleB.getConstructor().newInstance()
        val usageM = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
        val uidM = ruleCls.getField("RULE_MATCH_UID").getInt(null)
        // Quve：excludeRule / addRule(AudioAttributes, RULE_MATCH_ATTRIBUTE_USAGE)
        val usageRule = ruleB.getMethod(if (plan.excludeUsages) "excludeRule" else "addRule", AudioAttributes::class.java, I)
        for (u in plan.usages) usageRule.invoke(rb, AudioAttributes.Builder().setUsage(u).build(), usageM)
        val addMix = ruleB.getMethod("addMixRule", I, Any::class.java)
        val exMix = ruleB.getMethod("excludeMixRule", I, Any::class.java)
        for (u in plan.includeUids) addMix.invoke(rb, uidM, Integer.valueOf(u))
        for (u in plan.excludedUids) exMix.invoke(rb, uidM, Integer.valueOf(u))
        if (plan.droppedUids.isNotEmpty()) log('W', "Backing track capture (Quve): more than $MAX_CRITERIA_PER_MIX rules, left out uid ${plan.droppedUids}")
        return ruleB.getMethod("build").invoke(rb)!!
    }

    private fun register(pol: Any, m: AudioManager): Int {
        regStatic = false
        val st = runCatching {
            val f = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", polCls); f.isAccessible = true
            f.invoke(null, pol) as Int
        }
        if (st.isSuccess) { regStatic = true; return st.getOrThrow() }
        return AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(m, pol) as Int
    }

    private fun unregister(pol: Any) {
        val m = am
        val ok = runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(m, pol) }.isSuccess
        if (!ok) runCatching {
            val f = AudioManager::class.java.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", polCls); f.isAccessible = true; f.invoke(null, pol)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun createSink(ctx: Context, pol: Any, mix: Any): AudioRecord? {
        val direct = runCatching { polCls.getMethod("createAudioRecordSink", mixCls).invoke(pol, mix) as AudioRecord? }.getOrNull()
        if (direct != null && direct.state == AudioRecord.STATE_INITIALIZED) return direct
        runCatching { direct?.release() }
        return runCatching {
            val reg = mixCls.getMethod("getRegistration").invoke(mix) as String
            val fixed = AudioRecord::class.java.getField("SUBMIX_FIXED_VOLUME").get(null) as String
            val ab = AudioAttributes.Builder()
            AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", Integer.TYPE).invoke(ab, MediaRecorder.AudioSource.REMOTE_SUBMIX)
            val addTag = AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
            addTag.invoke(ab, "addr=$reg"); addTag.invoke(ab, fixed)
            val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
            val min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val bytes = maxOf(min, sr * BLOCK_FRAMES_MS / 1000 * 4 * 4)
            val b = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(bytes)
            // ctx is the injector process's ShellContext (package name / AttributionSource already com.android.shell, matching uid 2000)
            if (Build.VERSION.SDK_INT >= 31) runCatching { AudioRecord.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, ctx) }
            AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java).invoke(b, ab.build())
            b.build()
        }.onFailure { log('W', "Backing track capture (Quve): couldn't create the sink ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

    private fun newTrack(ctx: Context): AudioTrack {
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val b = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(min, sr / 8 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        if (Build.VERSION.SDK_INT >= 34) runCatching { AudioTrack.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, ctx) }
        val t = b.build()
        runCatching { t.setBufferSizeInFrames(maxOf(sr * TRACK_TARGET_MS / 1000, min / 4)) }
        return t
    }

    private fun loop(r: AudioRecord, t: AudioTrack?) {
        val n = sr * BLOCK_FRAMES_MS / 1000
        val st = ShortArray(n * 2); val mono = FloatArray(n)
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            r.startRecording()
            t?.play()
            var silentLogged = false
            var trackOk = t != null
            while (running) {
                val k = r.read(st, 0, st.size)
                if (k < 0) { status = AccCapture.ST_FAIL; note = "read=$k"; log('W', "Backing track capture (Quve): read returned $k, stopping"); break }
                if (k == 0) continue
                if (trackOk) {
                    val w = t!!.write(st, 0, k, AudioTrack.WRITE_NON_BLOCKING)
                    if (w < 0) { trackOk = false; renderKept = false; log('W', "Backing track capture (Quve): playback write=$w, played by the monitor now") }
                }
                val f = k / 2
                var any = false
                for (i in 0 until f) { val a = st[2 * i]; val b = st[2 * i + 1]; mono[i] = (a + b) / 65536f; if (a.toInt() != 0 || b.toInt() != 0) any = true }
                ring.write(mono, f)
                val now = System.nanoTime()
                if (any) { lastSoundNs = now; heard = true; if (status == AccCapture.ST_SILENT) status = AccCapture.ST_RUN; silentLogged = false }
                else if (now - lastSoundNs > 3_000_000_000L && playing.get(now)) {
                    status = AccCapture.ST_SILENT
                    if (!silentLogged) { silentLogged = true; log('W', "Backing track capture (Quve): something is playing but only silence came in for 3 s") }
                }
            }
        } catch (e: Throwable) { status = AccCapture.ST_FAIL; note = "${e.javaClass.simpleName}: ${e.message}"; log('W', "Backing track capture (Quve): thread failed: $note") }
        finally { runCatching { r.stop() }; runCatching { t?.pause(); t?.flush() } }
    }

    override fun read(dst: FloatArray, n: Int): Boolean {
        if (!running) return false
        ring.read(dst, n, sr / 5, sr / 25)
        return true
    }

    @Synchronized override fun stop() {
        running = false
        thread?.let { runCatching { it.join(300) } }; thread = null
        rec?.let { runCatching { it.release() } }; rec = null
        track?.let { runCatching { it.release() } }; track = null
        policy?.let { unregister(it) }; policy = null
        if (status != AccCapture.ST_FAIL) status = AccCapture.ST_IDLE
    }
}
