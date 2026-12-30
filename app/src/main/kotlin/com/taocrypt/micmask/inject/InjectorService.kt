package com.taocrypt.micmask.inject

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Binder
import android.os.Build
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.FutureTask
import java.util.concurrent.ExecutionException
import java.io.File
import com.taocrypt.micmask.RvcTuner
import com.taocrypt.micmask.RvcProfile
import com.taocrypt.micmask.LiveRvc
import com.taocrypt.micmask.CpuPin
import com.taocrypt.micmask.BuildConfig

/**
 * Mic injection service running inside a **shell (uid 2000) process started by Shizuku**.
 *
 * How it works (consistent with the GameMicLab / MeKit reverse-engineering findings):
 *  1. AudioMixingRule: setTargetMixRole(MIX_ROLE_INJECTOR) + addMixRule(RULE_MATCH_UID, target uid)
 *  2. AudioMix: ROUTE_FLAG_LOOP_BACK + 48k/PCM16/stereo
 *  3. AudioManager.registerAudioPolicy(policy)   -- needs MODIFY_AUDIO_ROUTING, which shell already has
 *  4. AudioPolicy.createAudioTrackSource(mix)    -- the PCM written to this AudioTrack is what the target app records
 *
 * Interaction: the app first LOADs a chunk of 48k stereo PCM16, then ARMs. After ARM the target app's mic is taken over (it only hears what we write);
 * once the target app is detected to start recording (its uid shows up in getActiveRecordingConfigurations) we start playing this audio,
 * then keep writing silence after it ends until the target app stops recording or times out, then the policy is unregistered automatically and the real mic is handed back.
 *
 * All done via reflection: these are @SystemApi and not in the public android.jar.
 */
class InjectorService : Binder {

    private val ctx: Context?

    constructor() : super() { ctx = null; guardStart(null) }
    constructor(context: Context) : super() { ctx = context; guardStart(context.packageName) }
    /**
     * System-permission mode ([inApp]=true): the app is already a priv-app with MODIFY_AUDIO_ROUTING, and the service is instantiated directly in the app process.
     * The only differences from the shell process: the model directory moves to the app's private directory, no System.exit, no taking over the app log, and local monitoring does not set itself as the target.
     * Shizuku / ROOT modes use the two constructors above with inApp=false; behaviour is unchanged.
     */
    constructor(context: Context, inApp: Boolean) : super() {
        ctx = context; this.inApp = inApp
        if (inApp) { ShellAudioRecord.pkgOverride = context.packageName; runCatching { java.io.File(MODEL_DIR).mkdirs() } }
    }
    @Volatile private var inApp = false

    private val fx = FxChain(SR)
    /** Basic-mode voice characteristics (formants, intonation, breath, …); same parameter array as [fx]. In AI mode it runs on the
     *  AI voice with the privacy protections alone ([shaperFx]) */
    private val shaper = VoiceShaper(SR)
    private fun shaperFx(a: FloatArray) = if (liveExternal) VoicePresets.privacyOnly(a) else a
    /** Global output band limit (phone-call quality etc.), last stage of every mode incl. the soundboard; same array as [fx] */
    private val outF = OutFilter(SR)
    /** The microphone's own settings, before any voice change */
    private val inF = MicStage(SR)
    /** The same filter for ear return / recording preview, which have a mix of their own ([ConsoleMix]) */
    private val monF = OutFilter(SR); private val monF32 = FloatArray(SR / 100)
    /** ... and for the comfort noise around a loaded recording ([loop]) */
    private val padF = OutFilter(SR)
    /** Basic mode: how much of the speaker's voiceprint survives (status field anon=); needs the voiceprint model */
    /** Loops of the changed voice, in every mode; before the ear return, or nobody could overdub in time */
    private val loop = Looper(SR)
    private val anon = com.taocrypt.micmask.AnonMeter { models[com.taocrypt.micmask.SpeakerEmbedder.MODEL] }
    /** Rhythm, talk time and cover recordings: what happens to the finished voice in every mode */
    private val rhythm = Rhythm(SR); private val talk = TalkTime(SR); private val cover = Cover(SR)
    @Volatile private var flowCfg = FlowCfg(); private var flowNow: FlowCfg? = null
    /** Basic and speech mode: when the voice changer failed lately */
    private val stumbles = ArrayDeque<Long>()
    /** The voice changer threw an exception: silence instead of the voice, a cover recording if there is one, and a fresh start. False = it keeps failing */
    private fun stumble(e: Exception): Boolean {
        val now = System.nanoTime(); stumbles.addLast(now); while (now - stumbles.first() > 10_000_000_000L) stumbles.removeFirst()
        slog('E', "voice changer failed (${stumbles.size} in 10 s)", e)
        shaper.reset(); fxLast?.let { shaper.set(shaperFx(it), fxSeed); fx.set(it) }
        if (cover.after > 0 && !cover.active) cover.request()
        return stumbles.size <= 3
    }
    /** Optional JamesDSP at the end of the sound card (its native library isn't loaded while it is off) */
    private val jds = JdspStage(SR)
    /** Sound card: kX rack (FX8010 interpreter, sample by sample, no delay; after FxChain, before JamesDSP) */
    private val kxs = com.taocrypt.micmask.kx.KxStage()
    private var jdsLast: JdspCfg? = null
    @Volatile private var fxLast: FloatArray? = null
    /** The secret seed of the contact whose voice [fxLast] is; null = no contact */
    @Volatile private var fxSeed: Long? = null
    /** Only phrases and sounds go out, the voice (changed or not) does not */
    @Volatile private var micOff = false
    /** after-211: the AI post-effect source from the app's latest TX_LIVE_FX (-1 = not AI mode, -2 = not received / old app) */
    @Volatile private var fxPostSrc = -2
    private fun postFxLabel(v: Int) = when (v) { 0 -> "none"; 1 -> "basic voice"; 2 -> "sound card"; -1 -> "not AI mode"; else -> "not received" }
    private val fxBuf = FloatArray(SR / 100)
    @Volatile private var sfx: ShortArray? = null
    @Volatile private var sfxPos = 0
    /** A jump waiting to be done (taken by the mixing thread at the start of its next block; writing sfxPos directly would be overwritten by the block being mixed) */
    @Volatile private var sfxSeek = -1
    @Volatile private var sfxGain = 1f
    @Volatile private var sfxLoop = false
    /** Vocal expressions in the user's own changed voice */
    private val said = Said(SR)
    /** How high the AI voice usually is, for the expressions the AI can't do ([Said.toVoice]) */
    private val aiTrk = micmask.core.PitchTracker(SR); private val aiPitch = micmask.core.F0Habits()
    /** Whether the voice changer lets an expression through. Otherwise the recording itself is mixed in like any other sound.
     *  shortcut: voice focus and the voiceprint gate would take it for somebody else inside the AI, so with them it is always the recording; tell the engine which samples are ours if that is missed */
    private fun sayable(how: Int) = how and Said.VOICE != 0 && running && !micOff && speech == null &&
        (!liveExternal || how and Said.NOISE == 0 && !focus.enabled && (!liveRvcHere || engineState == "运行" && engine?.spk?.active != true))
    /** Voice pack / TTS channel: read this block (volume applied, -1..1); false = nothing playing. [console] mixes it with a soft limiter; voice effects don't touch it */
    private fun sfxRead(dst: FloatArray, n: Int): Boolean {
        val a = sfx ?: return false
        var p = sfxPos
        sfxSeek.let { k -> if (k >= 0) { sfxSeek = -1; p = k } }
        val g = sfxGain / 32768f
        var i = 0
        while (i < n) {
            if (p >= a.size) { if (sfxLoop) p = 0 else { sfx = null; break } }
            dst[i++] = a[p++] * g
        }
        while (i < n) dst[i++] = 0f
        sfxPos = p
        return true
    }

    // ---- test13: mixer (three channels voice / sound pack·TTS / backing, two buses send / ear monitor) and backing track ----
    private val console = ConsoleMix(SR)
    private val accPlayer = AccPlayer(SR)
    private val sfxF = FloatArray(SR / 100)
    private val accIn = FloatArray(SR / 100)
    private val monBus = FloatArray(SR / 100)
    /** The voice for the ear return while [micOff] keeps it from going out */
    private val heard = FloatArray(SR / 100)
    /** Backing source: 0 off, 1 capture (AudioPolicy loopback), 2 imported file */
    @Volatile private var accSrc = 0
    @Volatile private var accCap: AccSource? = null
    /** test14: fallback state machine of the backing capture method (new on every op 5); [accCapPrefer] = the path that last actually captured sound in this process */
    @Volatile private var accSw: AccCapSwitch? = null
    @Volatile private var accCapPrefer = AccCapPath.NONE
    private var accCapArgs: Pair<IntArray, IntArray>? = null
    private val accCapLock = Any()
    /** Samples queued in the ear monitor AudioTrack (written by the tap; used for backing alignment), -1 = ear monitor off */
    @Volatile private var monQueuedS = -1
    @Volatile private var accCtlThread: Thread? = null
    /** test15: return tap for floating-window recording 'mix in backing track' (TX_MIX op 6/7/8); [accRecDelayS] = backing delay estimated by the control thread (samples, inferred) */
    private val accTap = AccRecTap(SR)
    @Volatile private var accRecDelayS = 0
    private var lastAccOn = false
    /** Recording with the backing track (floating window): [mic] = the raw microphone of this block, the app changes the recording afterwards */
    private fun accTapWrite(mic: ShortArray, n: Int) {
        val t = accTap
        if (!t.on) return
        t.write(mic, accIn, lastAccOn, console.accRecGain(), accRecDelayS, n, android.os.SystemClock.uptimeMillis())
    }
    /** Backing delay estimate (ms): capture block + mic backlog + capture hardware (time for the voice to reach the main loop) + ear monitor queue for imported backing (time for backing to reach the headphones). Excludes output hardware latency (unknown, inferred) */
    private fun accRecDelayMs(parts: IntArray): Int {
        var ms = 0
        for (i in intArrayOf(0, 1, 4)) if (i < parts.size && parts[i] > 0) ms += parts[i]
        val mq = monQueuedS
        if (accSrc == 2 && mq > 0) ms += mq * 1000 / SR
        return ms
    }

    /**
     * Everything after the voice changer: [buf] = the changed voice of this block. FxChain → loops → rhythm → kX (the backing track on its FX bus if wanted) → JamesDSP → recordings instead of the
     * voice ([talk], [cover]) → mixed with sounds and backing track into what goes out (written back to [buf], output filter last) and the ear return. The echo unit sits at one of its places, see [EchoRack].
     * [mic] = the raw microphone of this block, [score] = compare it with the voice for [anon]; [missing], [ready] see [Cover.process]. Only used in the liveLoop thread
     */
    private fun finish(buf: FloatArray, mic: ShortArray, n: Int, missing: Boolean, ready: Boolean, score: Boolean) {
        flowCfg.let { c -> if (c !== flowNow) { flowNow = c; rhythm.set(c.rhythm, c.maxDelay, c.speed, c.stutter, c.air, c.airDb); talk.set(c.talk, c.talkDb, c.talkEvery, c.talkLongest); cover.after = c.coverAfter.toInt() } }
        val src = accSrc
        val accOn = when (src) { 2 -> accPlayer.read(accIn, n); 1 -> accCap?.read(accIn, n) == true; else -> false }
        lastAccOn = accOn
        console.accPrepare(accIn, accOn, src == 1, n)
        try {
            fx.process(buf, n); if (score) anon.feed(mic, buf, n)
            loop.process(buf, n); rhythm.process(buf, n)   // before the backing track joins in the rack: speed and stutter must not stretch it
            console.echoStage(EchoRack.POS_FX, buf, n)
            kxs.process(buf, n, if (console.kxAcc && console.accSendLive) console.accSend else null)
            console.echoStage(EchoRack.POS_KX, buf, n)
            jds.process(buf, n)
            console.echoStage(EchoRack.POS_JDSP, buf, n)
        } catch (t: Exception) { if (!stumble(t)) throw t; java.util.Arrays.fill(buf, 0, n, 0f) }
        val off = micOff
        if (off) { System.arraycopy(buf, 0, heard, 0, n); java.util.Arrays.fill(buf, 0, n, 0f) }   // the ear return keeps the voice, recordings still go out
        talk.process(buf, n); cover.process(buf, n, missing && !off, ready)
        console.mix(buf, sfxF, sfxRead(sfxF, n), monBus, n, if (off) heard else buf)
        voiceTap(monBus, n)
        outF.process(buf, n)
        accTapWrite(mic, n)
    }

    private fun mixTransact(data: Parcel, reply: Parcel?) {
        val op = data.readInt()
        reply?.writeNoException(); reply?.writeInt(MIX_MAGIC)
        when (op) {
            1 -> { val n = data.readInt().coerceIn(0, 64); val a = FloatArray(n) { data.readFloat() }; console.set(a) }
            2 -> {
                for (v in console.meters) reply?.writeFloat(v)
                reply?.writeInt(console.appliedDelay * 1000 / SR); reply?.writeInt(accSrc)
                reply?.writeInt(if (accPlayer.playing) 1 else 0); reply?.writeInt((accPlayer.position.toLong() * 1000 / SR).toInt()); reply?.writeInt((accPlayer.length.toLong() * 1000 / SR).toInt())
                reply?.writeInt(if (accPlayer.looping) 1 else 0)
                val c = accCap
                val lastErr = accCapLastErr
                reply?.writeInt(c?.status ?: if (accSrc == 1 && lastErr.isNotEmpty()) AccCapture.ST_FAIL else AccCapture.ST_IDLE)
                reply?.writeInt(if (c?.renderKept != false) 1 else 0); reply?.writeString(c?.note ?: lastErr)
                reply?.writeInt(monQueuedS.let { if (it < 0) -1 else it * 1000 / SR })
                reply?.writeInt(c?.path ?: AccCapPath.NONE); reply?.writeInt(accSw?.mode ?: AccCapMode.AUTO)
            }
            3 -> {
                val pfd = runCatching { data.readFileDescriptor() }.getOrNull()
                if (pfd == null) { accPlayer.load(null); reply?.writeInt(0); slog('I', "Backing track: unloaded"); return }
                val n = runCatching {
                    pfd.use { f ->
                        FileInputStream(f.fileDescriptor).use { s ->
                            val ch = s.channel; val size = ch.size().coerceAtMost(Int.MAX_VALUE.toLong() / 2 * 2)
                            val mb = ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            val sb = mb.asShortBuffer(); accPlayer.load(sb); sb.limit()
                        }
                    }
                }.onFailure { slog('W', "Backing track: mapping failed", it) }.getOrDefault(-1)
                if (n >= 0) slog('I', "Backing track: loaded ${n.toLong() * 1000 / SR}ms")
                reply?.writeInt(n)
            }
            4 -> {
                val cmd = data.readInt(); val v = data.readFloat()
                when (cmd) {
                    0 -> accPlayer.load(null)
                    1 -> accPlayer.play()
                    2 -> accPlayer.pause()
                    3 -> accPlayer.seek((v * SR / 1000f).toInt())
                    4 -> accPlayer.looping = v > 0.5f
                    5 -> accPlayer.vol = v.coerceIn(0f, 2f)
                }
                reply?.writeInt(if (accPlayer.playing) 1 else 0)
            }
            5 -> {
                val src = data.readInt().coerceIn(0, 2)
                val inc = if (src == 1) IntArray(data.readInt().coerceIn(0, 64)) { data.readInt() } else IntArray(0)
                // test14: a 'backing capture method' may follow at the end (old app omits it → auto)
                val mode = if (src == 1 && data.dataAvail() >= 4) AccCapMode.clamp(data.readInt()) else AccCapMode.AUTO
                var err: String? = null
                if (src == 1) {
                    val c = shellCtx ?: ctx; val m = am
                    if (c == null || m == null) err = "no context"
                    else {
                        val ex = accExcludeUids(listOf(Process.myUid(), ShellAudioRecord.REC_UID, callerUid), targetUids.toList())
                        err = accCapBegin(c, m, inc, ex, mode)
                    }
                } else synchronized(accCapLock) { accCap?.stop(); accCap = null; accSw = null; console.capMonForce = false }
                if (src != accSrc) slog('I', "Backing track source → ${when (src) { 1 -> "capture"; 2 -> "file"; else -> "off" }}")
                accSrc = if (src == 1 && err != null) 0 else src
                // test19: capturing backing → start preprocessing diagnostics (which system effects are attached to the target's recording session)
                if (accSrc == 1) { ppForce = true; ppEnsure() }
                accCtlEnsure()
                reply?.writeInt(if (err == null) 1 else 0); reply?.writeString(err)
            }
            // test15: mix backing into floating-window recording. 6 = open maxMs(int) withMic(int) → ok(int) delayMs(int) accSrc(int);
            // 7 = pull max(int) → on(int) stopReason(int) delayMs(int) withMic(int) [mic byte[]] acc byte[] (48k mono s16le, both the same length); 8 = close
            6 -> {
                val maxMs = data.readInt().toLong(); val mic = data.readInt() == 1
                val parts = runCatching { latencyParts() }.getOrNull()
                if (parts != null) accRecDelayS = accRecDelayMs(parts) * SR / 1000
                accTap.start(maxMs, mic, android.os.SystemClock.uptimeMillis())
                slog('I', "Quick recording with backing track: on (${if (mic) "real microphone + backing track" else "backing track only"}, source ${accSrc}, estimated delay ${accRecDelayS * 1000 / SR}ms, at most ${maxMs / 1000}s)")
                reply?.writeInt(1); reply?.writeInt(accRecDelayS * 1000 / SR); reply?.writeInt(accSrc)
            }
            7 -> {
                val max = data.readInt().coerceIn(0, SR)
                val now = android.os.SystemClock.uptimeMillis()
                if (accTap.checkExpire(now)) slog('W', "Quick recording with backing track: switched itself off (${if (accTap.stopReason == AccRecTap.STOP_DEADLINE) "time is up" else "nobody reads it"})")
                val (m, a) = accTap.pull(max, now)
                reply?.writeInt(if (accTap.on) 1 else 0); reply?.writeInt(accTap.stopReason); reply?.writeInt(accTap.appliedDelay * 1000 / SR); reply?.writeInt(if (m != null) 1 else 0)
                fun bytes(x: ShortArray): ByteArray { val b = ByteArray(x.size * 2); for (i in x.indices) { val v = x[i].toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }; return b }
                if (m != null) reply?.writeByteArray(bytes(m))
                reply?.writeByteArray(bytes(a))
            }
            8 -> { if (accTap.on) slog('I', "Quick recording with backing track: off"); accTap.stop() }
            // test19: 9 = 'keep backing track from being interrupted' switch on(int) → number of packages currently changed (int). Takes effect only with backing source = capture during voice change, see [focusTick]
            9 -> {
                val on = data.readInt() == 1
                if (on != focusOn) slog('I', "Keep the backing track playing → ${if (on) "on" else "off"}${if (inApp) " (not available in system permission mode, ignored)" else ""}")
                focusOn = on
                focusEnsure()
                reply?.writeInt(synchronized(focusLedger) { focusLedger.orig.size })
            }
            // test19: 10 = experiment 'turn off the other app's recording system noise reduction / echo cancellation' switch on(int); the diagnostic log is always written when backing source = capture
            10 -> {
                val on = data.readInt() == 1
                if (on != ppOn) slog('I', "Switch off the other app's system noise reduction / echo cancellation (experimental) → ${if (on) "on" else "off"}")
                ppOn = on; ppForce = true
                ppEnsure()
                reply?.writeInt(1)
            }
        }
    }

    // ---- test19: system preprocessing of the target recording session while capturing backing: diagnostic log (dumpsys media.audio_flinger) + experimental disable (PreprocOff) ----
    @Volatile private var ppOn = false
    @Volatile private var ppForce = false
    private var ppThread: android.os.HandlerThread? = null
    private var ppH: android.os.Handler? = null
    private var ppOff: PreprocOff? = null
    private var ppSig = ""
    private var ppDumpMs = 0L
    /** Start the preprocessing check thread (with Looper: AudioEffect callbacks need it), checks the target recording session every 2 s */
    private fun ppEnsure() {
        if (inApp) return
        synchronized(this) {
            if (ppH != null) { ppH?.post(ppTick); return }
            val t = android.os.HandlerThread("preproc").apply { start() }
            ppThread = t; ppH = android.os.Handler(t.looper); ppOff = PreprocOff { lv, m -> slog(lv, m) }
            ppH?.post(ppTick)
        }
    }
    private val ppTick: Runnable = object : Runnable { override fun run() {
        val hh = ppH ?: return
        hh.removeCallbacks(this)
        runCatching { ppStep() }.onFailure { slog('W', "system preprocessing: check failed", it) }
        if (!guardExiting.get()) hh.postDelayed(this, 2000)
    } }
    private fun ppStep() {
        val active = accSrc == 1 && running
        val off = ppOff ?: return
        if (!active) { if (off.holding) off.releaseAll("not capturing a backing track / voice changing stopped"); ppSig = ""; return }
        val ss = recSessions()
        val sig = ss.map { "${it.session}/${it.pkg}/${it.source}" }.sorted().joinToString(",")
        val changed = sig != ppSig
        var kinds: Map<Int, Set<String>> = emptyMap()
        val now = android.os.SystemClock.uptimeMillis()
        if ((changed || ppForce) && now - ppDumpMs >= 5000L && ss.isNotEmpty()) {
            ppDumpMs = now
            val dump = focusSh("dumpsys media.audio_flinger 2>&1 | head -c 400000")
            val parsed = runCatching { AfDump.parse(dump) }.getOrDefault(emptyMap())
            for (r in ss) slog('I', "Backing track capture, diagnosis: target recording " + AfDump.describe(parsed[r.session], r.session, r.source, r.pkg) + " device type=${r.device}")
            if (parsed.isEmpty()) slog('W', "Backing track capture, diagnosis: found no recording effect chain in audio_flinger (${dump.length} characters of output)")
            kinds = parsed.mapValues { (_, v) -> v.effects.map { it.kind }.toSet() }
            ppSig = sig; ppForce = false
        } else if (changed && ss.isEmpty()) ppSig = sig
        // Created only after dumpsys was seen (new session); if kinds is empty try all three
        if (!ppOn) { if (off.holding) off.releaseAll("switched off"); return }
        off.sync(true, ss.associate { it.session to it.pkg }, kinds)
    }
    private fun ppRelease(why: String) {
        val hh = ppH ?: return
        val done = java.util.concurrent.CountDownLatch(1)
        hh.post { runCatching { ppOff?.releaseAll(why) }; done.countDown() }
        runCatching { done.await(1000, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }
    private class RecSess(val pkg: String, val session: Int, val source: Int, val device: Int)
    /** Target app sessions now recording (session id, record source, input device type), same filter rule as [recordingTargets] */
    private fun recSessions(): List<RecSess> = runCatching {
        val list = am?.activeRecordingConfigurations ?: return emptyList()
        val c = android.media.AudioRecordingConfiguration::class.java
        val gu = c.getMethod("getClientUid")
        val pm = shellCtx?.packageManager
        list.mapNotNull { r ->
            val u = gu.invoke(r) as Int
            if (u < 10000 || u == callerUid || u == Process.myUid() || u == ShellAudioRecord.REC_UID || telephonyRec(r)) return@mapNotNull null
            if (!scopeAll && u !in targetUids) return@mapNotNull null
            val pkg = (runCatching { c.getMethod("getClientPackageName").invoke(r) as String? }.getOrNull()) ?: runCatching { pm?.getNameForUid(u) }.getOrNull()
                ?: targetAppPkgs[CloneUids.appId(u)] ?: "uid$u"
            RecSess(pkg.substringBefore(':'), r.clientAudioSessionId, r.clientAudioSource, r.audioDevice?.type ?: -1)
        }
    }.getOrDefault(emptyList())

    // ---- test19: keep backing track from being interrupted (TAKE_AUDIO_FOCUS → ignore, see FocusGuard.kt) ----
    @Volatile private var focusOn = false
    private val focusLedger = FocusLedger()
    @Volatile private var focusThread: Thread? = null
    @Volatile private var focusLoaded = false
    private val focusBad = HashSet<String>()
    private val focusFile get() = java.io.File(MODEL_DIR, FocusRules.FILE)
    private val focusLearnFile get() = java.io.File(MODEL_DIR, FocusRules.LEARN_FILE)
    /** test20: fallback auto resume */
    private val resumeWatch = ResumeWatch()
    @Volatile private var resumeBusy = false
    private val focusWake = Object()
    private fun focusLearnPersist() = runCatching { focusLearnFile.writeText(focusLedger.serializeLearned() + "\n") }
        .onFailure { slog('W', "Keep the backing track playing: couldn't save the list of recording apps", it) }
    private fun focusSh(c: String): String = runCatching {
        val p = ProcessBuilder("timeout", "4", "sh", "-c", c).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().trim().take(400).also { p.waitFor() }
    }.getOrElse { "ERR ${it.message}" }
    private fun focusPersist() = runCatching {
        val t = focusLedger.serialize()
        if (t.isEmpty()) focusFile.delete() else focusFile.writeText(t + "\n")
    }.onFailure { slog('W', "Keep the backing track playing: couldn't save the record", it) }
    /** Start the check thread (every 2 s); first merge in records on disk not restored last time */
    private fun focusEnsure() {
        if (inApp) return
        if (!focusLoaded) {
            focusLoaded = true
            runCatching { if (focusFile.isFile) synchronized(focusLedger) { val n = focusLedger.merge(focusFile.readText()); if (n > 0) slog('W', "Keep the backing track playing: $n settings from last time weren't restored (${focusLedger.serialize().replace('\n', ' ')}), restoring them") } }
            runCatching { if (focusLearnFile.isFile) synchronized(focusLedger) { focusLedger.loadLearned(focusLearnFile.readText()) } }
            slog('I', "Keep the backing track playing: ${synchronized(focusLedger) { focusLedger.learned.size }} recording apps learned (built in: ${FocusRules.SEED.joinToString(", ")})")
        }
        if (focusThread?.isAlive == true) { synchronized(focusWake) { focusWake.notifyAll() }; return }
        focusThread = Thread({
            while (!guardExiting.get()) {
                runCatching { focusTick() }.onFailure { slog('W', "Keep the backing track playing: check failed", it) }
                runCatching { resumeTick() }.onFailure { slog('W', "Resume music: check failed", it) }
                if (!focusOn && synchronized(focusLedger) { focusLedger.orig.isEmpty() }) break
                // test20: every 500 ms while the switch is on (a player pause within 3 s after mic open must be seen), else 2 s; op 9 wakes it at once
                try { synchronized(focusWake) { focusWake.wait(if (focusOn) 500L else 2000L) } } catch (_: InterruptedException) { break }
            }
            focusThread = null
        }, "focus-guard").apply { isDaemon = true; start() }
    }
    private fun focusTick(): Unit = synchronized(focusLedger) {
        val active = focusOn && accSrc == 1 && running && !inApp
        val rec = if (active) recordingTargets().map { it.second }.filter { it.isNotEmpty() && it !in focusBad } else emptyList()
        val now = android.os.SystemClock.uptimeMillis()
        // test20: applied in advance: learned recording apps + built-in + the current 'specified app' injection target (auto detection scope has no explicit package name, only learned / built-in)
        val pre = if (active) focusLedger.presetPkgs(targetAppPkgs.values).filter { it !in focusBad && focusInstalled(it) } else emptyList()
        val p = focusLedger.plan(active, rec, now, pre)
        if (p.empty) return
        var learnedNew = false
        for (pkg in p.set) {
            val out = focusSh(FocusRules.getCmd(pkg))
            val m = FocusRules.parseMode(out)
            if (m == null) { focusBad += pkg; slog('W', "Keep the backing track playing: can't read the original ${FocusRules.OP} of $pkg ($out), leaving it alone until the injection restarts"); continue }
            // Record to disk first, then change, so every change has a restore record
            if (focusLedger.applied(pkg, m, now)) learnedNew = true
            focusPersist()
            val r = focusSh(FocusRules.setCmd(pkg, "ignore"))
            slog('I', "Keep the backing track playing: $pkg ${FocusRules.OP} $m → ignore (${if (pkg in rec) "recording" else "in advance, before it opens the microphone"})${if (r.isNotEmpty()) " ($r)" else ""}")
        }
        if (learnedNew) focusLearnPersist()
        for ((pkg, m) in p.restore) {
            val r = focusSh(FocusRules.setCmd(pkg, m))
            slog('I', "Keep the backing track playing: restored $pkg ${FocusRules.OP} → $m${if (r.isNotEmpty()) " ($r)" else ""}")
            focusLedger.restored(pkg)
        }
        focusPersist()
    }
    /** Whether the preset packages are installed here (if not, don't change, to avoid running appops on missing packages) */
    private fun focusInstalled(pkg: String): Boolean = runCatching { shellCtx?.packageManager?.getPackageInfo(pkg, 0) != null }.getOrDefault(false)

    /** test20: player state (package → playing / paused): playerState of AudioPlaybackConfiguration (hidden API, reflection) + PlaybackState of active media sessions */
    private fun playerStates(): Pair<Set<String>, Set<String>> {
        val playing = HashSet<String>(); val paused = HashSet<String>()
        val pm = shellCtx?.packageManager
        runCatching {
            val c = android.media.AudioPlaybackConfiguration::class.java
            val gs = c.getMethod("getPlayerState"); val gu = c.getMethod("getClientUid")
            for (cfg in am?.activePlaybackConfigurations.orEmpty()) {
                val u = gu.invoke(cfg) as Int
                if (u < 10000) continue
                val pkg = runCatching { pm?.getPackagesForUid(u)?.firstOrNull() }.getOrNull() ?: continue
                when (gs.invoke(cfg) as Int) { 2 -> playing += pkg; 3 -> paused += pkg }   // PLAYER_STATE_STARTED / PAUSED
            }
        }
        for (mc in mediaControllers()) runCatching {
            when (mc.playbackState?.state) { android.media.session.PlaybackState.STATE_PLAYING -> playing += mc.packageName; android.media.session.PlaybackState.STATE_PAUSED -> paused += mc.packageName }
        }
        paused.removeAll(playing)
        return playing to paused
    }
    /** Available when shell has MEDIA_CONTENT_CONTROL; unavailable = empty table (resume falls back to cmd media_session / media key) */
    private fun mediaControllers(): List<android.media.session.MediaController> = runCatching {
        val msm = (shellCtx ?: ctx)?.getSystemService(Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
        msm?.getActiveSessions(null).orEmpty()
    }.getOrDefault(emptyList())

    /** test20: fallback auto resume: a player that was playing becomes paused within 3 s after the target opens the mic → send play (at most 2 retries, 500 ms apart) */
    private fun resumeTick() {
        val active = focusOn && accSrc == 1 && running && !inApp
        if (!active) { resumeWatch.step(false, 0L, 0, 0, emptySet(), emptySet(), emptySet()); return }
        val tg = recordingTargets()
        val mode = runCatching { am?.mode ?: 0 }.getOrDefault(0)
        val (playing, paused) = playerStates()
        val exclude = HashSet<String>().apply { tg.forEach { add(it.second) }; addAll(targetAppPkgs.values); add("com.taocrypt.micmask") }
        val now = android.os.SystemClock.uptimeMillis()
        val hit = resumeWatch.step(true, now, tg.size, mode, playing, paused, exclude)
        if (hit.isEmpty() || resumeBusy) return
        slog('W', "Resume music: after the target opened the microphone (${resumeWatch.openWhy}), ${hit.joinToString(", ")} paused, sending play")
        resumeBusy = true
        Thread({
            try { for (pkg in hit) resumePlay(pkg) } finally { resumeBusy = false }
        }, "focus-resume").apply { isDaemon = true; start() }
    }
    private fun resumePlay(pkg: String) {
        for (k in 0..2) {   // first time + at most 2 retries
            if (k > 0) { try { Thread.sleep(500) } catch (_: InterruptedException) { return } }
            if (pkg in playerStates().first) { slog('I', "Resume music: $pkg is playing again${if (k > 0) " (after try $k)" else ""}"); return }
            val mc = mediaControllers().firstOrNull { it.packageName == pkg }
            val how = if (mc != null && runCatching { mc.transportControls.play() }.isSuccess) "MediaController.play()"
            else {
                val r = focusSh("cmd media_session dispatch play 2>&1")
                if (r.isEmpty() || !(r.contains("Error", true) || r.contains("Exception") || r.contains("Unknown", true))) "cmd media_session dispatch play${if (r.isNotEmpty()) "（$r）" else ""}"
                else { val r2 = focusSh("input keyevent 126 2>&1"); "input keyevent 126 (media_session failed: $r)${if (r2.isNotEmpty()) " ($r2)" else ""}" }
            }
            slog('I', "Resume music: sent play to $pkg, try ${k + 1}: $how")
        }
        try { Thread.sleep(500) } catch (_: InterruptedException) { return }
        slog(if (pkg in playerStates().first) 'I' else 'W', "Resume music: $pkg ${if (pkg in playerStates().first) "is playing again" else "still isn't playing after several tries"}")
    }

    /** On exit / self cleanup: restore all (synchronous, at most 4 s per package) */
    private fun focusRestoreAll(why: String) {
        if (inApp) return
        val l = synchronized(focusLedger) { focusLedger.orig.map { it.key to it.value } }
        if (l.isEmpty()) return
        focusOn = false
        for ((pkg, m) in l) { val r = focusSh(FocusRules.setCmd(pkg, m)); slog('I', "Keep the backing track playing: $why, restored $pkg ${FocusRules.OP} → $m${if (r.isNotEmpty()) " ($r)" else ""}") }
        synchronized(focusLedger) { l.forEach { focusLedger.restored(it.first) }; focusPersist() }
    }

    private fun accCapName(p: Int) = when (p) { AccCapPath.SCRCPY -> "scrcpy 方式"; AccCapPath.QUVE -> "Quve 方式"; else -> "无" }
    private fun accModeName(m: Int) = when (m) { AccCapMode.SCRCPY -> "scrcpy 方式"; AccCapMode.QUVE -> "Quve 方式"; else -> "自动" }
    private fun newAccSource(p: Int): AccSource = if (p == AccCapPath.QUVE) AccCaptureQuve(SR) { lv, msg -> slog(lv, msg) } else AccCapture(SR) { lv, msg -> slog(lv, msg) }

    /** test14: start capture per the 'backing capture method'; in auto mode if one fails to register try the other at once. Returns null = success */
    private fun accCapBegin(c: Context, m: AudioManager, inc: IntArray, ex: IntArray, mode: Int): String? = synchronized(accCapLock) {
        accCap?.stop(); accCap = null
        val sw = AccCapSwitch(mode, accCapPrefer)
        accSw = sw; accCapArgs = inc to ex; accCapAllSilentLogged = false
        slog('I', "Capture method: ${accModeName(sw.mode)} (order ${sw.order.joinToString(" → ") { accCapName(it) }})")
        accCapTry(c, m, sw, sw.first(), "start")
    }

    private fun accCapTry(c: Context, m: AudioManager, sw: AccCapSwitch, first: Int, why: String): String? {
        val (inc, ex) = accCapArgs ?: return "no args"
        var p: Int? = first
        val errs = ArrayList<String>()
        var reason = why
        while (p != null) {
            val cap = newAccSource(p)
            val e = runCatching { cap.start(c, m, inc, ex) }.getOrElse { it.message ?: it.javaClass.simpleName }
            if (e == null) {
                sw.onStarted(p); accCap = cap; console.capMonForce = !cap.renderKept; accCapLastErr = ""
                slog('I', "Backing track capture → ${accCapName(p)} ($reason): the music itself ${if (cap.renderKept) "keeps playing" else "is played by the monitor now"}")
                return null
            }
            errs += "${accCapName(p)}: $e"
            slog('W', "Backing track capture (${accCapName(p)}) failed: $e")
            val failed = p
            p = sw.onStartFail(failed, e)
            reason = "${accCapName(failed)} could not be registered, switched automatically"
        }
        accCap = null; console.capMonForce = false
        accCapLastErr = errs.joinToString("; ")
        return accCapLastErr
    }

    /** Control thread every 100 ms: in auto mode, 'media playing but all 0 for 3 s' or a runtime error → switch to the other; a method that captured sound is preferred next time */
    private fun accCapWatch() {
        val cap = accCap ?: return
        val sw = accSw ?: return
        if (cap.heard && !sw.heard) { sw.onSound(cap.path); if (accCapPrefer != cap.path) { accCapPrefer = cap.path; slog('I', "Backing track capture: ${accCapName(cap.path)} has sound, Auto tries it first from now on") } }
        if (sw.mode != AccCapMode.AUTO) return
        val next = when (cap.status) {
            AccCapture.ST_SILENT -> sw.onSilent(cap.path)?.also { slog('W', "Backing track capture: ${accCapName(cap.path)} got only silence for 3 s although something is playing, switching to ${accCapName(it)}") }
            AccCapture.ST_FAIL -> sw.onRunFail(cap.path, cap.note)?.also { slog('W', "Backing track capture: ${accCapName(cap.path)} failed while running (${cap.note}), switching to ${accCapName(it)}") }
            else -> null
        } ?: run {
            if (cap.status == AccCapture.ST_SILENT && sw.history.lastOrNull()?.endsWith("silent 3s") == true && sw.order.size > 1 && !accCapAllSilentLogged) {
                accCapAllSilentLogged = true; slog('W', "Backing track capture: both methods get only silence, the app may forbid capturing (or protects its content), staying with ${accCapName(cap.path)}")
            }
            return
        }
        val c = shellCtx ?: ctx ?: return; val m = am ?: return
        synchronized(accCapLock) {
            if (accSw !== sw || accCap !== cap) return
            cap.stop(); accCap = null
            accCapTry(c, m, sw, next, "${accCapName(cap.path)} ${if (cap.status == AccCapture.ST_FAIL) "failed" else "got only silence"}, switched automatically")
        }
    }
    @Volatile private var accCapAllSilentLogged = false
    @Volatile private var accCapLastErr = ""

    /**
     * Backing alignment control thread (runs when there is a backing source, every 100 ms): send bus backing delay = voice chain latency (items of [latencyParts]: capture block + mic backlog + AI block + output buffer + capture hardware)
     * + ear monitor queue for imported files (the moment the user hears the backing in the ear monitor) + manual trim. Averaged over about 1 s, updated only on change ≥ 5 ms (avoids jumping with the output buffer sawtooth).
     */
    private fun accCtlEnsure() {
        if (accSrc == 0 || accCtlThread?.isAlive == true) return
        accCtlThread = Thread({
            val win = IntArray(10); var wn = 0; var wi = 0
            while (accSrc != 0) {
                if (accSrc == 1) runCatching { accCapWatch() }.onFailure { slog('W', "switching the capture method failed", it) }
                val parts = runCatching { latencyParts() }.getOrNull()
                if (parts != null && accTap.on) accRecDelayS = accRecDelayMs(parts) * SR / 1000
                if (parts != null) {
                    var ms = 0; for (v in parts) if (v > 0) ms += v
                    var s = ms * SR / 1000
                    val mq = monQueuedS
                    if (accSrc == 2 && mq > 0) s += mq
                    win[wi] = s; wi = (wi + 1) % win.size; if (wn < win.size) wn++
                    var sum = 0L; for (k in 0 until wn) sum += win[k]
                    val want = (sum / wn).toInt() + console.trimSamples()
                    val t = maxOf(0, want)
                    if (kotlin.math.abs(t - console.targetDelay) >= SR / 200) console.targetDelay = t
                }
                try { Thread.sleep(100) } catch (_: InterruptedException) { break }
            }
        }, "micmask-acc-ctl").apply { isDaemon = true; start() }
    }

    companion object {
        const val TAG = "MicMaskInjector"
        const val TX_PING = 1
        /** Build id: versionCode + CI commit / run number (reported by TX_GUARD op 5, compared by the app; an old injection process doesn't know op 5 → empty answer → treated as different) */
        val BUILD_ID: String = "${com.taocrypt.micmask.BuildConfig.VERSION_CODE}/${com.taocrypt.micmask.BuildConfig.BUILD_STAMP}"
        const val TX_LOAD = 2
        const val TX_ARM = 3
        const val TX_PLAY_NOW = 4
        const val TX_DISARM = 5
        const val TX_STATUS = 6
        /** Live voice changing: uids[], semitones(float), source(int) */
        const val TX_LIVE_START = 8
        const val TX_LIVE_SET = 9
        /** External processing mode: the app pulls real-mic PCM (48k mono s16le) / pushes back the processed PCM */
        const val TX_LIVE_PULL = 10
        const val TX_LIVE_PUSH = 11
        /** Fetch shell-side logs: sinceSeq(long) -> nextSeq(long), lines(String[]) */
        const val TX_LOG_DUMP = 12
        /** Send models: int n, n x (String name, FileDescriptor); mmap'd on the shell side, no copy */
        const val TX_LIVE_MODELS = 13
        /** Performance test: re-benchmark and pick a tier, returns a summary (blocking, about 10~20 s) */
        const val TX_LIVE_BENCH = 14
        /** Transaction code of Shizuku IUserService.destroy */
        /** Ear return / live monitoring: also play the voice-changed sound on the local headphones (int on) */
        const val TX_LIVE_MONITOR = 17
        /** Recording preview: record N seconds of voice-changed output (int sec), then play it back locally */
        const val TX_LIVE_CAPTURE = 18
        /** Effect chain parameters: int n, n x float (FxChain.P_*) */
        const val TX_LIVE_FX = 19
        /** Performance info: returns cpu%(float) cpuTemp(float, -1=unknown) selfRssMb(int) underruns(long) gpu%(int, -1=unknown) self cpu%(float, -1=unknown) */
        const val TX_SYS_STAT = 20
        /** Voice pack: fd(48k mono s16le) + gain + loop; 22 stops */
        const val TX_SFX_PLAY = 21
        const val TX_SFX_STOP = 22
        /** Output state: milliseconds since the last voiced output (-1 = never), output buffer milliseconds */
        const val TX_OUT_STATE = 23
        /** Advanced live AI parameters: tier(int) gateDb(float) featThreads(int) synThreads(int) ... (see readTune; at the end may follow voiceprint gate on(int) thr(float) n(int) n x float, then software echo cancellation aecMode(int 0 off 1 on), then voiceprint focus focus(int 0 off 1 on) printJson(String, may be null)) */
        const val TX_LIVE_TUNE = 24
        /** Switch voice while changing: the new synthesizer has already been delivered by TX_LIVE_MODELS; hot-switch inference: the old voice keeps sounding until the new synthesizer is ready, then crossfades to it; only if the hot switch is impossible, fall back to stop and reload (2.1.1-alpha.10) */
        const val TX_LIVE_RELOAD = 25
        /**
         * Enroll the voiceprint gate during voice changing (2.1.1-alpha.6): take the user's own voice from the live path (same recording source / device / system AEC·NS as scoring) and compute the embedding in the shell.
         * Request op(int): 1 start (followed by secs(int)), 0 cancel, 2 query. Reply: magic(int=[VP_ENROLL_MAGIC]) state(int) sec(int) levelDb(float) err(int) detail(String);
         * with state=3 (done) it is followed by consistency(float) windows(int) n(int) n x float. state: 0 idle 1 recording 2 computing 3 done 4 failed;
         * err: 0 none 1 not voice changing 2 voiceprint model not delivered 3 too little valid speech 4 computation error 5 cancelled
         */
        const val TX_VP_ENROLL = 26
        const val VP_ENROLL_MAGIC = 0x56504531
        /** TX_VP_ENROLL op=3 (after-211): marker for the similarity list at the end of the reply; old shells do not know op=3, treat it as a query and do not write this part */
        const val VP_SCORES_MAGIC = 0x56505331
        /**
         * Feed mode (2.1.1-alpha.16, in-process feeding): replies with [SINK_MAGIC] (an old service does not know this transaction code and cannot reply; the app falls back to AudioPolicy accordingly).
         * op(int) 1 = select: want(int) (0 AudioPolicy injection, 1 in-process feeding /dev/micmask) + whitelist (String?, when non-null also writes targets.txt)
         *             -> replies ok(int) (1 = next live voice changing uses the shared channel) + detail(String?, failure reason)
         *         2 = write whitelist String -> replies err(String?)
         *         3 = read consumer status -> replies String (one target process per line)
         */
        const val TX_SINK = 28
        const val SINK_MAGIC = 0x534E4B31
        /**
         * Injection process watchdog (2.1.1 exitstuck): op(int)
         *  1 = HELLO: appPid(int) + appToken(StrongBinder) -> replies [GUARD_MAGIC] pid(int). The service remembers the app main process and linkToDeath's its token;
         *      afterwards, when the app process disappears / the binder dies / there is no heartbeat for a long time (any transaction from the app counts as a heartbeat), it automatically unregisters the injection, restores and kills itself;
         *  2 = EXIT: why(String) -> replies [GUARD_MAGIC] pid(int), then unregisters the injection, restores and ends this process (used by the setting 'Stop injection');
         *  3 = PID -> replies [GUARD_MAGIC] pid(int);
         *  4 = clear source-switch records (round11): delete tgt_silence_fail.txt and voip_silence.txt and clear the in-memory records -> replies [GUARD_MAGIC] pid(int) + result(String).
         * An old service does not know this transaction code and replies empty; if the app reads a wrong magic it treats it as an old version.
         */
        const val TX_GUARD = 29
        /** Offline vocal benchmark, only runs when there is no live audio session. */
        const val TX_RVC_CALIBRATE = 30
        /**
         * User filter of "Chosen apps" (round5): sent before TX_LIVE_START / TX_ARM, applies only to the next arm.
         * Request n(int) + n × (appId(int) cnt(int) cnt × userId(int)); cnt = -1 means no user limit for this package (bare package name of the old settings: main space + all clones).
         * appIds that aren't listed have no user limit either. Answer [TARGET_USERS_MAGIC].
         */
        const val TX_TARGET_USERS = 36
        const val TARGET_USERS_MAGIC = 0x54555331
        /** Lists the installed apps of each user except the main one (round5, for the clones in "Chosen apps"): answer [USER_APPS_MAGIC] n(int) + n × (userId(int) flags(int) type(String) name(String) pkgCount(int) pkgs…) */
        const val TX_USER_APPS = 37
        /** Monitor volume (2.1.4-alpha.15): float 0..1, only sets the playback volume of the monitor's AudioTrack (PCM and AEC reference unchanged); doesn't affect whether the monitor is on */
        const val TX_LIVE_MONVOL = 38
        /**
         * Talk first, send later: a sentence of the plain microphone (after echo cancellation), which the app changes as a whole and sends with [TX_SFX_PLAY]. Recorded here, because Android gives an app's own
         * recording silence while another app is in a call. op(int): 1 = start, seconds(int) → 1, or 0 without a session; 0 = stop, from(int) → the part from that sample on (bytes, empty = that was all); -1 = drop it
         */
        const val TX_TAKE = 39
        /**
         * kX rack. int op: 1 load an image (int n + n ints; n = 0 unloads), 2 parameter commands (int n + n ints, groups of four), 3 switch (int 0/1),
         *  4 state (on, time of the last block in ns, instructions of the last block, NaN interceptions). An old injection process doesn't know this code; the app ignores the failure.
         */
        const val TX_KX = 41
        /**
         * Mixer / backing track: op(int) 1 = parameters n(int) n×float (ConsoleMix.P_*); 2 = levels and state; 3 = imported backing track fd (48k mono s16le, null = unload) → number of samples;
         * 4 = playback cmd(int) (0 unload, 1 play, 2 pause, 3 jump ms, 4 loop, 5 volume) + value(float); 5 = source src(int) (0 off, 1 captured, 2 imported) + when captured n(int) n×uid (empty = all media).
         * The answer starts with [MIX_MAGIC]; an old injection process doesn't know this code → empty answer, and the app says "injection service too old".
         */
        const val TX_MIX = 42
        const val MIX_MAGIC = 0x4D495831
        /** Kill switch ([MicGuard]): protected apps(String, `package@user` comma-separated, empty = off) + the app's copy of the noted modes(String) → applied at once, answer [MIC_GUARD_MAGIC] states(String) notes(String) */
        const val TX_MIC_GUARD = 43
        const val MIC_GUARD_MAGIC = 0x4D475231
        const val USER_APPS_MAGIC = 0x55415031
        /** Panic mute: int on. While on, the target apps receive silence instead of the changed voice; the app also sends it right before every TX_LIVE_START */
        const val TX_LIVE_MUTE = 31
        /**
         * Speech mode (speech → text → synthetic voice, [com.taocrypt.micmask.speech.SpeechChanger]): op(int)
         * 1 = files: int n, then n × (string path relative to the speech folder, fd), copied unless already identical;
         * 2 = config: string JSON (null / "" = off; same models = settings only, otherwise rebuilt); 3 = say: string text.
         * Cleared at DISARM; the app sends it again for every speech-mode session.
         */
        const val TX_SPEECH = 32
        /** [Looper]: int op (Looper.OP_*), int scatter type, int scatter depth → int state, loop ms, position ms, 1 = undo possible | 2 = undone */
        const val TX_LOOP = 33
        /** Recordings for [Cover] and [TalkTime]: op 0 = state only, 1 = kind (0 cover, 1 talk time), n, n files (48k mono s16le), 2 = cover now / stop; returns playing 0/1, number of cover recordings, 1 if op 2 worked */
        const val TX_CLIPS = 34
        /** Every process of the phone, see ProcWatch.write */
        const val TX_PROCS = 35
        /** Controls of the sound playing: op 0 = state only, 1 = jump to sample arg, 2 = volume arg/1000, 3 = repeat arg; returns [SFX_CTL_MAGIC], position, length (0 = nothing playing), repeat */
        const val TX_SFX_CTL = 40
        const val SFX_CTL_MAGIC = 0x53464331
        /** Background alarm ([com.taocrypt.micmask.speech.SoundAlarm]): int mode (0 off, 1 warn, 2 mute), string kinds (names, comma-separated) → "ok". Its model comes by [TX_SPEECH] op 1 */
        const val TX_ALARM = 44
        /** round10: prefix of the status-line hint 'these targets are not connected to in-process feeding' (the app-side MicInjector translates by this prefix) */
        const val ZYG_HINT_PREFIX = "in-process feed not connected: "
        const val GUARD_MAGIC = 0x47524431
        /** While injecting (injection registered), this long with no transaction from the app -> start judging (since round10: if the app process is still alive / the token is intact, only log and do not withdraw, see guardLoop) */
        const val GUARD_BEAT_ARMED_MS = 20_000L
        /** round10 P0: while injecting, the app process is still there but no transaction for this long, and no target recording within [GUARD_STUCK_NOREC_MS] -> treat the app as hung and withdraw the injection (not withdrawn when a freeze is confirmed) */
        const val GUARD_BEAT_STUCK_MS = 30 * 60_000L
        const val GUARD_STUCK_NOREC_MS = 10 * 60_000L
        /** When idle, this long with no app transaction and the app process not frozen -> treat as an orphan process and exit (when the app is connected it pulls logs every second, so this never triggers) */
        const val GUARD_BEAT_IDLE_MS = 180_000L
        /** Max wait for a single live voice-changing write to the injection track (alpha.4 Xiaomi measurements: normal blocking write p50≈45ms, occasionally <= 340ms) */
        const val WRITE_WAIT_MS = 400L
        /** After being judged stuck, each write waits only this long and the main loop keeps running at the mic cadence */
        const val STALL_WAIT_MS = 5L
        /** High bits of TX_LIVE_START source: force compatible recording */
        const val REC_COMPAT_FLAG = 0x10000
        /** TX_LIVE_START source bit: speech mode, the session plays the config TX_SPEECH op 2 sent just before */
        const val SPEECH_FLAG = 0x20000
        const val TX_DESTROY = 16777115

        /** AudioAttributes.USAGE_VIRTUAL_SOURCE (hidden constant) */
        const val USAGE_VIRTUAL_SOURCE = 15
        const val SR = 48000
        const val FRAME_BYTES = 4 // stereo 16bit
        /** Ear return target queue (ms): covers the 20~40 ms jitter of injection writes without noticeably adding ear return delay (2.1.1-alpha.7) */
        const val MON_TARGET_MS = 40
        /** AEC reference lead (ms): by timestamp take the playout position of 'recording moment + this much', so the reference is slightly earlier than the echo (AEC3 can only cancel echo later than the reference), absorbing small errors in the timestamp / recording moment */
        const val AEC_REF_LEAD_MS = 20
        /** Write 10ms each time */
        const val CHUNK_BYTES = SR / 100 * FRAME_BYTES
        /** After the target starts recording, pad a short stretch of silence before playing (QQ often drops a bit at the start) */
        const val LEAD_SILENCE_MS = 150
        /** Seconds to wait for the target app to open its mic after entering call mode; beyond that the injection is withdrawn and taken over again (2 s in alpha.3; alpha.9 changed it to 5/10 s, alpha.10 changed it back to 2 s) */
        const val CALL_WAIT_S = 2
        /**
         * phone15: upper limit (seconds) to wait, after entering call mode, for targets that 'open the mic themselves' (push-to-talk types, e.g. Douyin). Such apps do not need us to withdraw the injection first;
         * withdrawing makes the segment where they open the mic record the original voice (old-dy log: withdrew for 1.0-1.7 s, during which Douyin had already opened the mic)
         */
        const val CALL_WAIT_SELF_S = 5
        /** 12-19 (user log, nubia, QQ voice messages): if the target recorded within this time, entering call mode mostly means that it plays a tone / plays back, not an incoming call → the call takeover waits at least [CALL_WAIT_RECENT_S] s */
        const val RECENT_REC_NS = 10_000_000_000L
        const val CALL_WAIT_RECENT_S = 8
        /** round7 N4: start-of-session accessibility recording level check window (seconds with signal), low threshold, auto-gain target */
        const val PRE_LVL_SECS = 5
        const val PRE_LOW_DB = -40f
        const val PRE_AGC_TARGET_DB = -30f
        /** Apps known to open the mic themselves (push-to-talk): do not withdraw the injection the first time; the rest rely on learning at runtime (see selfOpeners) */
        val SELF_OPEN_SEED = setOf("com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite", "com.ss.android.ugc.live")
    }

    // ------------------------------------------------------------ state

    @Volatile private var pcm: ByteArray = ByteArray(0)
    @Volatile private var policy: Any? = null
    @Volatile private var track: AudioTrack? = null
    /** In-process feeding: the app selected the shared channel via TX_SINK (only really opened when live voice changing starts) */
    @Volatile private var sinkWant = 0
    /** This live voice changing is using the shared channel (no AudioPolicy registered, no injection track built) */
    @Volatile private var shmActive = false
    /** Cable to another phone: in this mode [shmActive] is set too (no policy, nothing injected), and this takes the sound */
    @Volatile private var cable: CableOut? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var targetUids = IntArray(0)
    /** appId → package name of the "Chosen apps" targets (clones included: the same package has the same appId for every user); used when a new clone uid shows up while recording, and to look up the package of a clone uid */
    @Volatile private var targetAppPkgs: Map<Int, String> = emptyMap()
    /** Number of clone uids found only while recording and added to the rule in this session (limit CloneUids.MAX_RUNTIME_ADDS) */
    @Volatile private var cloneAdds = 0
    @Volatile private var cloneChkNs = 0L
    @Volatile private var baseRecCount = 0
    @Volatile private var trigger = ""
    @Volatile private var autoStart = true
    @Volatile private var timeoutMs = 60_000L
    @Volatile private var playPos = -1          // -1 = not started; >=0 = playing; == size = finished
    @Volatile private var phase = "IDLE"        // IDLE / WAITING / PLAYING / TAIL
    @Volatile private var lastError = ""
    @Volatile private var targetSeenRecording = false
    /** Auto-detect scope: not by uid, take over all apps by recording source (excluding shell and MicMask itself) */
    @Volatile private var scopeAll = false
    /** Auto scope but the system does not support exclusion rules: shell itself records with VOICE_PERFORMANCE instead, to avoid recording its own injected sound */
    @Volatile private var autoNoExclude = false
    @Volatile private var callingUidNow = -1
    @Volatile private var callerUid = -1

    private val shellCtx: Context? by lazy { ctx?.let { ShellContext(it) } }
    private val am: AudioManager? by lazy {
        val c = shellCtx ?: return@lazy null
        // Build the AudioManager with a Context of the shell package name, to avoid carrying the com.taocrypt.micmask package name and mismatching uid 2000
        runCatching {
            AudioManager::class.java.getConstructor(Context::class.java).newInstance(c)
        }.getOrElse { c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    }

    // ---- kill switch "Never my real voice" (MicGuard.kt): the protected apps hear silence unless this process feeds them
    private val micGuard = MicGuardHost({ guardSh(it) }, { s -> if (!inApp) ProcessBuilder("sh", "-c", s).start() else if (MicInjector.rootOk) ProcessBuilder("su", "-c", s).start() else null }, { lv, m -> slog(lv, m) }) { runCatching { guardFeed() }.getOrNull() }
    private val guardUids = java.util.concurrent.ConcurrentHashMap<GuardApp, Int>()
    private fun guardSh(c: String): String = if (inApp) MicInjector.guardSh(c) else runCatching {
        val p = ProcessBuilder("timeout", "8", "sh", "-c", c).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().also { p.waitFor() }
    }.getOrElse { "ERR ${it.message}" }
    private fun guardUid(a: GuardApp): Int = guardUids.getOrPut(a) { runCatching {
        CloneUids.uidOf(a.user, CloneUids.appId((shellCtx ?: ctx)!!.packageManager.getApplicationInfo(a.pkg, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES).uid)) }.getOrDefault(-1) }
    /** Silenced by the kill switch, not by Android */
    private fun guardHeld(uid: Int) = micGuard.want.any { it !in micGuard.open && guardUid(it) == uid }
    /** The protected apps that hear the changed voice now, for [MicGuardHost]: covered by the injection, and none of their recordings is on a real microphone */
    private fun guardFeed(): Set<GuardApp>? {
        if (!running || cable != null || guardExiting.get()) return emptySet()
        if (policy == null && !shmActive) return null
        val gu = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
        val fed = if (shmActive) ShmSink.consumers().filter { it.alive && it.stage == 3 } else null
        val real = (am ?: return null).activeRecordingConfigurations.filter { r -> val u = gu.invoke(r) as Int
            if (fed == null) MicGuardRules.realMic(r.audioDevice?.type) else fed.none { it.uid == u && it.lastReadAgoMs in 0..1500 } }.map { gu.invoke(it) as Int }.toSet()
        return micGuard.want.filter { val u = guardUid(it); u >= Process.FIRST_APPLICATION_UID && u !in real && if (fed == null) scopeAll || u in targetUids else fed.any { c -> c.uid == u } }.toSet()
    }

    // ------------------------------------------------------------ Binder

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        // WARNING: the caller identity must be cleared: otherwise AudioPolicy's internal checkCallingOrSelfPermission checks
        // the app's uid (which lacks MODIFY_AUDIO_ROUTING), and createAudioTrackSource returns null directly.
        if (code == TX_RVC_CALIBRATE) {
            val appUid = ctx?.applicationInfo?.uid?.takeIf { ctx?.packageName == BuildConfig.APPLICATION_ID }
                ?: runCatching { ctx?.packageManager?.getApplicationInfo(BuildConfig.APPLICATION_ID, 0)?.uid }.getOrNull()
            if (appUid == null || Binder.getCallingUid() != appUid) throw SecurityException("RVC calibration requires the app UID")
        }
        callingUidNow = Binder.getCallingUid()
        // Watchdog heartbeat: any app transaction counts (while the app is connected the shell-log thread pulls logs once a second); transactions from Shizuku itself (uid 2000/0) do not count
        if (if (guardAppUid >= 0) callingUidNow == guardAppUid else callingUidNow >= Process.FIRST_APPLICATION_UID) lastBeatMs = android.os.SystemClock.elapsedRealtime()
        val ident = Binder.clearCallingIdentity()
        try { return transactInner(code, data, reply, flags) } finally { Binder.restoreCallingIdentity(ident) }
    }

    private fun transactInner(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        callerUid = callingUidNow
        when (code) {
            TX_LIVE_MODELS, TX_LIVE_START, TX_ARM, TX_DISARM, TX_LIVE_TUNE, TX_LIVE_RELOAD, TX_DESTROY ->
                calibrationEpoch.incrementAndGet()
        }
        try {
            when (code) {
                TX_DESTROY -> {
                    // System-permission-mode service lives in the app process: only stop injection, the process must not exit
                    if (inApp) { disarm("destroy"); reply?.writeNoException(); return true }
                    // Shizuku destroyed the user service (app process gone, etc.): first unregister the injection and restore, then SIGKILL ourselves.
                    // No longer using System.exit: it runs atexit / static destructors, and may hang while ORT thread pools etc. are still running, leaving the process half-dead with injection still active (exitstuck)
                    val dead = guardToken?.isBinderAlive == false || guardAppPid > 0 && !InjectorGuard.appAlive(guardAppPid, ctx?.packageName ?: "com.taocrypt.micmask")
                    "Shizuku is destroying the user service (TX_DESTROY)".let { if (dead || appLost) appGone(it) else guardExit(it) }
                    return true
                }
                TX_GUARD -> {
                    val op = data.readInt()
                    reply?.writeNoException()
                    reply?.writeInt(GUARD_MAGIC)
                    reply?.writeInt(Process.myPid())
                    when (op) {
                        1 -> {
                            val pid = data.readInt()
                            val tok = runCatching { data.readStrongBinder() }.getOrNull()
                            if (!inApp) {
                                guardAppUid = callerUid
                                // This process cannot see the app's /proc (e.g. after su 2000 drops privileges there is no readproc group, hidepid=2): do not judge by process existence, rely only on token death and heartbeat
                                val visible = InjectorGuard.appAlive(pid, ctx?.packageName ?: "com.taocrypt.micmask")
                                if (!visible) slog('W', "watchdog: cannot see the app process /proc/$pid (permission or hidepid), relying only on token death and heartbeat")
                                guardAppPid = if (visible) pid else 0
                                lastBeatMs = android.os.SystemClock.elapsedRealtime()
                                if (tok != null && tok !== guardToken) {
                                    guardToken = tok
                                    runCatching { tok.linkToDeath({ appGone("app process gone (app token binder died, pid=$pid)") }, 0) }
                                        .onFailure { appGone("app process gone (the token was already dead when registered, pid=$pid)") }
                                }
                                slog('I', "watchdog: app pid=$pid uid=$callerUid registered (this injection process pid=${Process.myPid()})")
                            }
                        }
                        4 -> reply?.writeString(clearSwitchRecords())
                        5 -> reply?.writeString(BUILD_ID)   // 2.1.4-alpha.9: the app compares the build id; if it differs (old process still alive after an update) it lets this process exit and restart
                        2 -> {
                            val why = data.readString().orEmpty().ifEmpty { "requested by the app" }
                            if (inApp) disarm("guard-exit: $why")
                            else Thread({ runCatching { Thread.sleep(50) }; guardExit(why) }, "guard-exit").start()   // let the reply go back first
                        }
                    }
                    return true
                }
                TX_PING -> {
                    if (Process.myUid() == 0 && !rootProbed) { rootProbed = true; Thread { rootProbe { slog('I', it) } }.start() }
                    reply?.writeNoException()
                    reply?.writeInt(Process.myUid())
                    reply?.writeInt(if (hasRoutingPermission()) 1 else 0)
                    return true
                }
                TX_LOAD -> {
                    val pfd = data.readFileDescriptor()
                    val bytes = pfd?.let { readAll(it) } ?: ByteArray(0)
                    pcm = bytes.copyOf(bytes.size - bytes.size % FRAME_BYTES)   // already through the output filter
                    if (data.dataAvail() > 0) data.createFloatArray()?.let { padF.set(it) }
                    slog('I', "LOAD ${pcm.size} bytes (${pcm.size / FRAME_BYTES * 1000L / SR} ms)")
                    reply?.writeNoException()
                    reply?.writeInt(pcm.size)
                    return true
                }
                TX_ARM -> {
                    // round5: read all n uids (only 16 were read before, the rest was taken for the parameters that follow)
                    val (uids, n) = TargetWire.readUids(ParcelWire(data))
                    if (n > uids.size) slog('W', "$n target uids, over the limit of ${TargetWire.MAX}, only taking over the first ${uids.size}")
                    val auto = data.readInt() != 0
                    val tmo = data.readLong()
                    val err = arm(uids, auto, tmo)
                    reply?.writeNoException()
                    reply?.writeString(err)
                    return true
                }
                TX_PLAY_NOW -> {
                    if (running) startPlayback("manual")
                    reply?.writeNoException()
                    reply?.writeInt(if (running) 1 else 0)
                    return true
                }
                TX_MIC_GUARD -> {
                    guardUids.clear()
                    val st = micGuard.config(data.readString().orEmpty(), data.readString().orEmpty())
                    reply?.writeNoException()
                    reply?.writeInt(MIC_GUARD_MAGIC); reply?.writeString(MicGuard.encode(st)); reply?.writeString(micGuard.notes)
                    return true
                }
                TX_DISARM -> {
                    disarm("client")
                    reply?.writeNoException()
                    return true
                }
                TX_SINK -> {
                    reply?.writeNoException()
                    reply?.writeInt(SINK_MAGIC)
                    when (data.readInt()) {
                        1 -> {
                            val want = data.readInt()
                            val targets = if (data.dataAvail() > 0) data.readString() else null
                            var detail: String? = null
                            if (want == 1) {
                                if (targets != null) ShmSink.writeTargets(targets)?.let { slog('W', "feeding: $it") }
                                // Try opening once first (without starting to feed); on failure tell the app right away to fall back
                                detail = if (!ShmSink.present()) "the shared channel ${ShmSink.PCM} doesn't exist (module not installed / not rebooted / not the new module)"
                                    else ShmSink.open()?.also { ShmSink.close() } ?: run { ShmSink.setState(false); ShmSink.close(); null }
                                if (detail == null && ShmSink.status().contains("selinux=fail")) detail = "the module's SELinux rules did not take effect (status: selinux=fail)"
                            }
                            sinkWant = if (want == 2 && inApp) 2 else if (want == 1 && detail == null) 1 else 0
                            slog(if (detail != null) 'W' else 'I', "feed mode → " + (if (sinkWant == 1) "in-process feed (module, shared channel ${ShmSink.DIR})" else if (sinkWant == 2) "cable to another phone" else "AudioPolicy injection") +
                                (detail?.let { "; in-process feed not available: $it" } ?: "") + (if (want == 1 && targets != null) "; allowlist ${targets.lines().count { it.isNotBlank() }}" else "") +
                                (if (sinkWant == 1) "; module status=${ShmSink.status().replace('\n', ' ')} stats header (version|build)=${ShmSink.statHdr().ifEmpty { "not initialized" }}" else ""))
                            reply?.writeInt(sinkWant)
                            reply?.writeString(detail)
                        }
                        2 -> reply?.writeString(ShmSink.writeTargets(data.readString().orEmpty()))
                        3 -> reply?.writeString(if (ShmSink.available()) ShmSink.consumers().joinToString("\n") { it.line() } else "")
                    }
                    return true
                }
                TX_LIVE_START -> {
                    // round5: all n target uids are read (limit TargetWire.MAX), so the semis / recording source / AI flag after them no longer shift
                    val head = TargetWire.readLiveHead(ParcelWire(data))
                    val uids = head.uids
                    if (head.uidsSent > uids.size) slog('W', "${head.uidsSent} target uids, over the limit of ${TargetWire.MAX}, only taking over the first ${uids.size}")
                    liveSemis = head.semis
                    val srcRaw = head.source
                    liveSource = srcRaw and 0xffff
                    recCompat = (srcRaw and REC_COMPAT_FLAG) != 0
                    val wantSpeech = (srcRaw and SPEECH_FLAG) != 0
                    liveExternal = head.external
                    val primeReq = head.primeMs.coerceIn(20, 1500)
                    // Link receive: the source is remote audio, do not reuse the pre-buffer set by the AI engine tier (tierPrimeMs may be the 330 ms+ left by the last AI voice changing)
                    val rvcHere = head.rvcHere
                    // AI on this device with its tier already chosen → the tier's own value (a warm start doesn't call onConfig; it used to take max(380, 330) = 380)
                    livePrimeMs = com.taocrypt.micmask.LivePrime.start(linkRx, rvcHere, primeReq, tierPrimeMs)
                    if (rvcHere && !linkRx) slog('I', "buffer before the start: asked for ${primeReq}ms, tier ${tierPrimeMs}ms → using ${livePrimeMs}ms")
                    liveRvcHere = rvcHere
                    if (data.dataAvail() >= 16) readTune(data)
                    micRing.clear(); outRing.clear()
                    // System-permission mode: real-mic recording is also the app uid, target=self (local monitoring) would record the injected sound back, so swap in a nonexistent placeholder uid
                    if (inApp && uids.contains(Process.myUid())) {
                        for (i in uids.indices) if (uids[i] == Process.myUid()) uids[i] = Process.LAST_APPLICATION_UID
                        slog('I', "system-permission mode: target is MicMask itself (local monitoring), using placeholder uid ${Process.LAST_APPLICATION_UID} to avoid recording the injected sound back")
                    }
                    // Speech mode: installed before the audio thread runs; without its config, refuse rather than pass the real mic on
                    val sp = pendingSpeech; pendingSpeech = null
                    if (speech !== sp) speech?.stop()
                    speech = sp?.takeIf { wantSpeech && !liveExternal } ?: run { sp?.stop(); null }
                    val err = if (wantSpeech && speech == null) "speech mode: no models loaded" else arm(uids, auto = false, tmo = 0L, live = true)
                    if (err == null && liveExternal && rvcHere) startEngine()
                    reply?.writeNoException()
                    reply?.writeString(err)
                    return true
                }
                TX_LIVE_PULL -> {
                    val max = data.readInt().coerceIn(0, SR * 2)
                    val tmp = ShortArray(max)
                    val k = micRing.read(tmp, 0, max)
                    val bytes = ByteArray(k * 2)
                    for (i in 0 until k) { val v = tmp[i].toInt(); bytes[2 * i] = v.toByte(); bytes[2 * i + 1] = (v shr 8).toByte() }
                    reply?.writeNoException()
                    reply?.writeByteArray(bytes)
                    return true
                }
                TX_LIVE_PUSH -> {
                    val bytes = data.createByteArray() ?: ByteArray(0)
                    val k = bytes.size / 2
                    val tmp = ShortArray(k) { i -> ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
                    outRing.write(tmp, 0, k)
                    reply?.writeNoException()
                    return true
                }
                TX_LIVE_MODELS -> {
                    // round5: first make sure that the model folder is usable (if it can't be created, report the reason with errno instead of ENOENT when opening the .part file)
                    checkModelDir("sending models")?.let { throw java.io.IOException(ModelDirDiag.TAG + it) }
                    val n = data.readInt().coerceIn(0, 64)
                    val got = ArrayList<String>()
                    // When the voice is changed the synthesizer is replaced as a whole: extra tiers left from the previous voice must not take part in the benchmark
                    val oldSynth = models.filterKeys { it.contains("_stream") }.mapValues { it.value.absolutePath }
                    models.keys.filter { it.contains("_stream") }.forEach { models.remove(it) }
                    // MeanVC2 voiceprint voice (feat/meanvc2): the voiceprint file only counts if it was sent this time; after switching back to an RVC voice it is gone → the engine uses RVC
                    val hadMv2 = models.remove(com.taocrypt.micmask.MeanVc2Stream.SHELL_EMB) != null
                    // The high-frequency models (mv2_sr_*) also only count if sent this time: the app sends them once they are there; switch / engine come separately and live over TX_LIVE_TUNE (tuneBwe)
                    models.keys.filter { it.startsWith(com.taocrypt.micmask.BweSr.SHELL_PREFIX) }.forEach { models.remove(it) }
                    repeat(n) {
                        val name = data.readString() ?: ""
                        val pfd = data.readFileDescriptor()
                        if (pfd != null && name.isNotEmpty()) {
                            // shell cannot read the app's private directory (reopening via /proc/self/fd is also denied by SELinux), copy to the shell's own directory
                            pfd.use { p ->
                                val size = p.statSize
                                val ch = FileInputStream(p.fileDescriptor).channel
                                // Synthesizers are stored in per-content directories (s_<sampled checksum>), one per voice, with unchanged modification time:
                                // the .ort cache and benchmark results can be reused across voices (previously all voices shared one file name, and a single switch invalidated and rebuilt everything)
                                val dir = if (name.contains("_stream")) java.io.File(MODEL_DIR, "s_" + java.lang.Long.toHexString(sampleCrc(ch, size)) + "_" + size) else java.io.File(MODEL_DIR)
                                val dst = java.io.File(dir, name)
                                // 2.1.4-alpha.9, standard name atri48_stream_* → micmask_stream_*: if the folder of the same content has the old-named file, rename it and go on using it (no new copy, same modification time, so the speed test settings can be moved)
                                if (com.taocrypt.micmask.SynthNames.adoptLegacy(dir, name, size))
                                    slog('I', "synthesizer renamed: ${com.taocrypt.micmask.SynthNames.legacyName(name)} → $name (${dir.name}, existing file kept, not copied again)")
                                val same = dst.length() == size && (name.contains("_stream") ||
                                    sampleCrc(ch, size) == dst.takeIf { it.exists() }?.let { f -> java.io.RandomAccessFile(f, "r").use { sampleCrc(it.channel, size) } })
                                if (!same) {
                                    if (!dir.mkdirs() && !dir.isDirectory) throw java.io.IOException(ModelDirDiag.TAG + "${dir.path}: can't create the subfolder (" + ModelDirDiag.kindName(pathKind(dir.path).first) + ")")
                                    val t0 = System.currentTimeMillis()
                                    val tmpF = java.io.File(dir, "$name.part")
                                    ch.position(0)
                                    FileInputStream(p.fileDescriptor).use { i -> java.io.FileOutputStream(tmpF).use { o -> i.channel.position(0); i.copyTo(o, 1 shl 20) } }
                                    if (!tmpF.renameTo(dst)) throw java.io.IOException("rename $name")
                                    slog('I', "copy model $name ${size shr 20}MB took ${System.currentTimeMillis() - t0}ms")
                                    // Base models (HuBERT/RMVPE) rebuild the whole engine only when their content changes
                                    if (!name.contains("_stream") && name != com.taocrypt.micmask.MeanVc2Stream.SHELL_EMB && synchronized(loadedNames) { name in loadedNames }) rebuildEngine = true
                                }
                                if (dir.name.startsWith("s_")) dir.setLastModified(System.currentTimeMillis())
                                models[name] = dst
                            }
                            got += name
                        }
                    }
                    // Only the voice focus files (handed over by Basic and Speech mode): the AI voice delivered earlier stays
                    if (got.isNotEmpty() && got.all { it in com.taocrypt.micmask.AlkoveStore.FILES }) oldSynth.forEach { (k, p) -> models[k] = java.io.File(p) }
                    // Synthesizer changed (different file, even with the same name, or streaming<->compat): mark it, so the next inference start drops the old synthesizer session first
                    val newSynth = models.filterKeys { it.contains("_stream") }.mapValues { it.value.absolutePath }
                    val hasMv2 = models.containsKey(com.taocrypt.micmask.MeanVc2Stream.SHELL_EMB)
                    if ((newSynth != oldSynth || hadMv2 || hasMv2) && engine != null) synthDirty = true
                    if (hadMv2 != hasMv2) slog('I', "voice engine → ${if (hasMv2) "MeanVC2 voiceprint" else "RVC"}")
                    else if (hadMv2 && hasMv2) slog('I', "voiceprint → voiceprint: hot switch possible (only the target voiceprint changes, no model reload)")
                    if (newSynth != oldSynth) clearSessionTier("voice changed")
                    pruneSynthDirs()
                    slog('I', "received models ${got.joinToString()}")
                    reply?.writeNoException()
                    reply?.writeString(null)
                    return true
                }
                TX_LIVE_BENCH -> {
                    val retune = data.dataAvail() >= 16 && readTune(data)
                    // round7 N2: performance test and inference start / reload are serialized (engineLock). Previously it loaded directly on the binder thread, concurrent with engine-start,
                    // when testing 6 thread / vocoder combinations in a row, the old engine's big arrays (retrieval index, vocoder split) were still referenced when a new one was built, exhausting the injection process Java heap
                    val my = startSeq.incrementAndGet()
                    val r = withEngineLock("speed test") {
                        val liveAi = running && liveExternal && liveRvcHere
                        if (retune || profileKey != null || safeKey != null || rebuildEngine) retireEngine()   // threads/tier changed: rebuild together with the feature model using the new thread count
                        else engine?.stop()
                        System.gc()
                        slog('I', "benchmark start: heap ${heapLine()}${if (liveAi) "(AI voice changing: restart inference after the test)" else ""}")
                        val res = try {
                            val e = ensureEngine()
                            synthDirty = false
                            e.load({ msg -> engineState = msg; engineProgress() }, force = true)
                            engineState = ""
                            e.benchSummary + (if (e.benchCfg.isNotEmpty()) "§" + e.benchCfg else "")
                        } catch (oom: OutOfMemoryError) {
                            engine?.let { e -> engine = null; runCatching { e.release() } }; engineState = ""
                            System.gc()
                            slog('E', "benchmark failed: injection process out of memory (heap ${heapLine()}), inference engine released")
                            "失败：out of memory, models released. Stop voice changing, use Stop injection in the settings, then test again"
                        } catch (t: Throwable) { slog('E', "benchmark failed", t); "失败：" + describe(t) }
                        slog('I', "benchmark end: heap ${heapLine()}")
                        if (liveAi && running && my == startSeq.get()) coldStart(my)
                        res
                    }
                    reply?.writeNoException()
                    reply?.writeString(r)
                    return true
                }
                TX_TARGET_USERS -> {
                    val n = data.readInt().coerceIn(0, 256)
                    val m = HashMap<Int, Set<Int>?>()
                    repeat(n) {
                        val aid = data.readInt(); val c = data.readInt()
                        m[aid] = if (c < 0) null else (0 until c.coerceAtMost(64)).map { data.readInt() }.toSet()
                    }
                    pendingUserFilter = m
                    reply?.writeNoException()
                    reply?.writeInt(TARGET_USERS_MAGIC)
                    return true
                }
                TX_USER_APPS -> {
                    val me = data.readInt()
                    val list = runCatching { userApps(me) }.getOrElse { slog('W', "listing the cloned apps failed: ${describe(it)}"); emptyList() }
                    reply?.writeNoException()
                    reply?.writeInt(USER_APPS_MAGIC)
                    reply?.writeInt(list.size)
                    list.forEach { u -> reply?.writeInt(u.id); reply?.writeInt(u.flags); reply?.writeString(u.type); reply?.writeString(u.name); reply?.writeInt(u.pkgs.size); u.pkgs.forEach { reply?.writeString(it) } }
                    return true
                }
                TX_RVC_CALIBRATE -> {
                    val epoch = calibrationEpoch.incrementAndGet()
                    val clear = data.readInt() == 1
                    val semitones = data.readFloat()
                    val result = runCatching {
                        require(semitones.isFinite())
                        fun checkIdle() = check(!running && epoch == calibrationEpoch.get()) { "The speed test isn't available, or voice changing was restarted meanwhile" }
                        synchronized(engineLock) { checkIdle(); readTune(data) }
                        // Warmups can change the caller's affinity. A Binder worker must never inherit a trial mask.
                        val task = FutureTask {
                            synchronized(engineLock) { checkIdle(); calibrate(clear, epoch, semitones) }
                        }
                        Thread(task, "rvc-calibration").start()
                        try { task.get() } catch (ex: InterruptedException) {
                            calibrationEpoch.compareAndSet(epoch, epoch + 1)
                            Thread.currentThread().interrupt()
                            throw ex
                        } catch (ex: ExecutionException) { throw ex.cause ?: ex }
                    }.getOrElse { "失败：" + describe(it) }
                    slog('I', result)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TX_LOG_DUMP -> {
                    val since = data.readLong()
                    val (next, lines) = logSince(since)
                    reply?.writeNoException()
                    reply?.writeLong(next)
                    reply?.writeStringArray(lines)
                    return true
                }
                TX_LIVE_MONITOR -> {
                    setMonitor(data.readInt() == 1)
                    reply?.writeNoException()
                    return true
                }
                TX_SPEECH -> {
                    val res = runCatching { speechCommand(data) }.getOrElse { slog('W', "speech: ${describe(it)}"); "失败：${it.message}" }
                    reply?.writeNoException()
                    reply?.writeString(res)
                    return true
                }
                TX_ALARM -> {
                    alarmMode = data.readInt(); val names = data.readString().orEmpty().split(',').toSet(); alarmKinds = com.taocrypt.micmask.speech.Telltale.entries.filter { it.name in names }.toSet(); alarmNew = true
                    slog('I', "background alarm: mode $alarmMode, ${alarmKinds.size} kinds")
                    reply?.writeNoException(); reply?.writeString("ok")
                    return true
                }
                TX_LIVE_MUTE -> {
                    muted = data.readInt() == 1
                    slog('I', "panic mute → $muted")
                    reply?.writeNoException()
                    return true
                }
                TX_LOOP -> {
                    val op = data.readInt(); loop.scatter = data.readInt(); loop.depth = data.readInt()
                    loop.command(op)
                    reply?.writeNoException()
                    reply?.writeInt(loop.state); reply?.writeInt((loop.len * 1000L / SR).toInt()); reply?.writeInt((loop.pos * 1000L / SR).toInt())
                    reply?.writeInt((if (loop.canUndo) 1 else 0) or (if (loop.undone) 2 else 0))
                    return true
                }
                TX_CLIPS -> {
                    val op = data.readInt(); var ok = true
                    if (op == 1) { val kind = data.readInt()
                        val l = List(data.readInt().coerceIn(0, 64)) { data.readFileDescriptor()?.let { readAll(it) } ?: ByteArray(0) }.map { b -> Clip(ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() }) }
                        if (kind == 0) cover.load(l) else talk.load(l); slog('I', "${if (kind == 0) "cover" else "talk time"} recordings: ${l.size}, ${l.sumOf { it.pcm.size } / SR} s")
                    } else if (op == 2) ok = cover.request()
                    reply?.writeNoException(); reply?.writeInt(if (cover.active) 1 else 0); reply?.writeInt(cover.count); reply?.writeInt(if (ok) 1 else 0)
                    return true
                }
                TX_LIVE_MONVOL -> {
                    setMonVolume(data.readFloat())
                    reply?.writeNoException()
                    return true
                }
                TX_LIVE_CAPTURE -> {
                    val result = previewCommand(data.readInt())
                    reply?.writeNoException()
                    for (value in result) reply?.writeInt(value)
                    return true
                }
                TX_KX -> {
                    when (data.readInt()) {
                        1 -> { val n = data.readInt().coerceIn(0, 1 shl 20); val img = IntArray(n) { data.readInt() }
                            if (n != 0 && kxs.preferCores.isEmpty()) kxs.preferCores = runCatching { CpuPin.bigCores().toIntArray() }.getOrDefault(IntArray(0))   // test10: used to avoid little cores
                            val ok = kxs.load(if (n == 0) null else img); slog('I', if (n == 0) "kX Rack: unloaded" else if (ok) "kX Rack: loaded $n words (handle 0x${java.lang.Long.toHexString(kxs.latestHandle())})" else "kX Rack: loading failed (native library or image invalid)")
                            reply?.writeNoException(); reply?.writeInt(if (ok) 1 else 0); return true }
                        2 -> { val n = data.readInt().coerceIn(0, 1 shl 16); val c = IntArray(n) { data.readInt() }; val put = kxs.push(c); reply?.writeNoException(); reply?.writeInt(put); return true }
                        3 -> { kxs.setOn(data.readInt() != 0); reply?.writeNoException(); reply?.writeInt(if (kxs.on) 1 else 0); return true }
                        else -> { reply?.writeNoException(); reply?.writeInt(if (kxs.on) 1 else 0); reply?.writeLong(kxs.lastNs); reply?.writeLong(kxs.lastInstr); reply?.writeInt(kxs.nanGuard); reply?.writeFloat(kxs.peakIn); reply?.writeFloat(kxs.peakOut)
                            // test9: load average / peak (%) over about a 1 s window, whether bypassed automatically for timeout, end-to-end latency items (ms; -1 = not applicable)
                            reply?.writeFloat(kxs.loadAvg); reply?.writeFloat(kxs.loadPeak); reply?.writeInt(if (kxs.guard.bypassed) 1 else 0)
                            latencyParts().forEach { reply?.writeInt(it) }
                            return true }
                    }
                }
                TX_MIX -> { mixTransact(data, reply); return true }
                TX_LIVE_FX -> {
                    val n = data.readInt().coerceIn(0, 256)
                    val a = FloatArray(n) { data.readFloat() }
                    inF.set(a); fx.set(a); outF.set(a); monF.set(a); flowCfg = FlowCfg.inside(a); fxLast = a; micOff = a.getOrElse(FxChain.P_MIC_OFF) { 0f } >= 0.5f
                    engine?.let { habitsTo(it, a) }
                    // after-211: AI post-effect source appended by the app (old apps do not send it -> -2); log a line when it changes
                    val pf = if (data.dataAvail() >= 4) data.readInt() else -2
                    // feat/soundcard-dsp test2: JamesDSP settings may follow (starting with a magic number; old app omits them → unchanged)
                    val jc = readJdspCfg(data); jc?.let { c -> jds.set(c); if (c.on && c != jdsLast) slog('I', "Sound card JamesDSP: reverb=${if (c.reverbOn) c.reverbPreset else "off"} bass=${if (c.bassOn) c.bassGain else "off"} tube=${if (c.tubeOn) c.tubeDb else "off"} liveprog=${if (c.liveOn) "on" else "off"}"); jdsLast = c }
                    // the seed of the contact whose voice this is comes last (0 = none, an old app sends nothing)
                    fxSeed = if (jc != null && data.dataAvail() >= 8) data.readLong().takeIf { it != 0L } else null; shaper.set(shaperFx(a), fxSeed)
                    if (pf != fxPostSrc) {
                        fxPostSrc = pf
                        if (pf in 0..2) slog('I', "post effects (AI) → ${postFxLabel(pf)}" + if (pf != 0 && a.size > FxChain.P_GATE) {
                            val g = a[FxChain.P_GATE]; " noise gate=${if (g > -79f) "${g}dB (may cut word endings)" else "off"} output=${if (a.size > FxChain.P_OUT) "%.1f".format(a[FxChain.P_OUT]) else "?"}dB" } else "")
                    }
                    reply?.writeNoException()
                    return true
                }
                TX_VP_ENROLL -> {
                    val op = data.readInt()
                    when (op) {
                        1 -> vpEnrollStart(if (data.dataAvail() >= 4) data.readInt() else com.taocrypt.micmask.Voiceprint.ENROLL_S)
                        0 -> vpEnrollCancel()
                    }
                    reply?.writeNoException()
                    reply?.writeInt(VP_ENROLL_MAGIC)
                    val st = vpEnState
                    reply?.writeInt(st); reply?.writeInt(vpEnPos / SR); reply?.writeFloat(vpEnLevel); reply?.writeInt(vpEnErr); reply?.writeString(vpEnDetail)
                    if (st == 3) {
                        val e = vpEnEmb ?: FloatArray(0)
                        reply?.writeFloat(vpEnCons); reply?.writeInt(vpEnWin); reply?.writeInt(e.size); e.forEach { reply?.writeFloat(it) }
                    }
                    // after-211 op=3: then follows [VP_SCORES_MAGIC] n(int) n x float = similarities measured after the current voiceprint enrollment (the app computes the suggested threshold)
                    if (op == 3) {
                        val sims = com.taocrypt.micmask.SpeakerGate.calibNow()
                        reply?.writeInt(VP_SCORES_MAGIC); reply?.writeInt(sims.size); sims.forEach { reply?.writeFloat(it) }
                    }
                    return true
                }
                TX_LIVE_RELOAD -> {
                    val ok = running && liveExternal && engine != null
                    slog('I', "voice switch while changing: ${if (ok) "hot switch (the old voice keeps playing and crossfades to the new synthesizer once it is ready)" else "not in AI voice changing, ignored"}")
                    if (ok) hotSwapEngine()
                    reply?.writeNoException()
                    reply?.writeInt(if (ok) 1 else 0)
                    return true
                }
                TX_LIVE_TUNE -> {
                    val reload = readTune(data)
                    if (reload && engine != null) {
                        // Merged and queued (RetuneQueue): at most one running and one waiting; a waiting one is replaced by the next instead of starting a thread each time
                        val my = startSeq.incrementAndGet()
                        val r = retuneQ.request(my, System.nanoTime())
                        slog('I', "advanced settings changed, reloading the models #${r.id}" + when {
                            r.superseded != null -> " (replaces #${r.superseded} in the queue, ${r.busy?.let { "#$it still running" } ?: "waiting for the lock"})"
                            r.busy != null -> " (queued behind #${r.busy})"
                            else -> ""
                        })
                        if (r.spawn) Thread({ runRetune() }, "engine-retune").start()
                    }
                    reply?.writeNoException()
                    return true
                }
                TX_LIVE_SET -> {
                    liveSemis = data.readFloat()
                    engine?.semis = liveSemis
                    reply?.writeNoException()
                    return true
                }
                TX_SFX_PLAY -> {
                    val pfd = data.readFileDescriptor()
                    val gain = data.readFloat().coerceIn(0f, 2f)
                    val how = data.readInt(); val loop = how and Said.LOOP != 0; val own = sayable(how)
                    val bytes = pfd?.let { readAll(it) } ?: ByteArray(0)
                    val n = bytes.size / 2
                    val a = ShortArray(n) { i -> ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
                    // one sound at a time, whichever way it goes
                    if (own) { sfx = null; said.play(a, gain, loop) } else {
                        val b = if (how and Said.VOICE != 0 && liveExternal && !micOff) Said.toVoice(a, how and Said.WOMAN != 0, aiPitch.median) else a
                        said.stop(); sfxSeek = -1; sfxPos = 0; sfxGain = gain; sfxLoop = loop; sfx = if (n > 0) b else null
                    }
                    slog('I', "voice pack play ${n * 1000L / SR}ms volume=$gain loop=$loop through the voice changer=$own injecting=$running")
                    reply?.writeNoException()
                    reply?.writeInt(n)
                    return true
                }
                TX_TAKE -> {
                    val op = data.readInt()
                    if (op != 0) take = if (op > 0 && running) Take(SR * data.readInt().coerceIn(1, 120)) else null
                    // The AI runs in the app now: an engine left here by an earlier session would take its memory twice
                    if (op > 0 && !liveExternal && engine != null) Thread({ withEngineLock("talk first, send later") { if (!liveExternal) runCatching { retireEngine() } } }, "engine-free").start()
                    reply?.writeNoException()
                    if (op == 0) reply?.writeByteArray(take?.read(data.readInt()) ?: ByteArray(0)) else reply?.writeInt(if (take != null) 1 else 0)
                    return true
                }
                TX_SFX_CTL -> {
                    val op = data.readInt(); val arg = data.readInt()
                    when (op) {
                        1 -> sfx?.let { a -> sfxSeek = arg.coerceIn(0, maxOf(0, a.size - 1)) }
                        2 -> sfxGain = (arg / 1000f).coerceIn(0f, 2f)
                        3 -> sfxLoop = arg == 1
                    }
                    if (op != 0) slog('I', "voice pack: " + when (op) { 1 -> "jump to ${arg * 1000L / SR}ms"; 2 -> "volume=${arg / 1000f}"; else -> "loop=${arg == 1}" })
                    reply?.writeNoException()
                    reply?.writeInt(SFX_CTL_MAGIC)
                    val a = sfx
                    reply?.writeInt(if (a == null) 0 else sfxPos)
                    reply?.writeInt(a?.size ?: said.size)   // an expression that goes through the voice changer isn't in sfx
                    reply?.writeInt(if (sfxLoop) 1 else 0)
                    return true
                }
                TX_SFX_STOP -> {
                    sfx = null; said.stop()
                    reply?.writeNoException()
                    return true
                }
                TX_OUT_STATE -> {
                    reply?.writeNoException()
                    val t = lastVoicedNs
                    reply?.writeInt(if (t == 0L) -1 else ((System.nanoTime() - t) / 1_000_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    reply?.writeInt(outRing.size() * 1000 / SR)
                    return true
                }
                TX_PROCS -> {
                    val rows = procWatch.sample()
                    reply?.writeNoException()
                    reply?.let { com.taocrypt.micmask.ProcWatch.write(it, rows) }
                    return true
                }
                TX_SYS_STAT -> {
                    reply?.writeNoException()
                    reply?.writeFloat(cpuPct()); reply?.writeFloat(cpuTemp())
                    reply?.writeInt(selfRssMb()); reply?.writeLong(underruns); reply?.writeInt(com.taocrypt.micmask.PhoneInfo.gpuBusy()); reply?.writeFloat(selfPct())
                    return true
                }
                TX_STATUS -> {
                    reply?.writeNoException()
                    reply?.writeString(status())
                    return true
                }
            }
        } catch (t: Throwable) {
            slog('E', "transact $code failed", t)
            lastError = describe(t)
            reply?.writeNoException()
            reply?.writeString("ERROR|$lastError")
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }

    // ------------------------------------------------------------ core

    private fun hasRoutingPermission(): Boolean {
        val c = ctx ?: return false
        return c.checkPermission(
            "android.permission.MODIFY_AUDIO_ROUTING", Process.myPid(), Process.myUid()
        ) == 0
    }

    @Synchronized
    private fun arm(uids: IntArray, auto: Boolean, tmo: Long, live: Boolean = false): String? {
        disarm("re-arm")
        // round7 N12: system apps (system phone com.android.phone uid 1001, etc.) cannot be taken over by injection, give a human-readable hint (the app side already filters first)
        if (uids.any { CloneUids.appId(it) < 10000 }) return "The targets include system apps (uid ${uids.filter { CloneUids.appId(it) < 10000 }.joinToString()}, such as the phone app). Their voice can't be changed: only internet voice such as WeChat, QQ and games is supported"
        if (Build.VERSION.SDK_INT < 29 && sinkWant != 2) return "Android 10 or later is needed"
        // In-process feeding: no AudioPolicy is registered, so MODIFY_AUDIO_ROUTING is not needed; if the shared channel cannot be opened, fall back to AudioPolicy (the log records the reason)
        var shm = false
        if (live && sinkWant == 2) {
            val line = CableOut(am ?: return "AudioManager not available", SR, { lv, m -> slog(lv, m) }) { newMediaTrack(100, AudioFormat.ENCODING_PCM_FLOAT) }
            line.open()?.let { return it }
            cable = line; shm = true
        } else if (live && sinkWant == 1) {
            val e = ShmSink.open()
            if (e == null) { shm = true; ShmSink.setState(true) }
            else slog('W', "in-process feeding cannot be opened ($e), falling back to AudioPolicy injection this time")
        }
        if (!shm && !hasRoutingPermission()) return "The shell of this ROM has no MODIFY_AUDIO_ROUTING permission"
        val c = shellCtx ?: return "The service got no Context (Shizuku too old?)"
        val audioManager = am ?: return "AudioManager not available"
        // round5: user filter sent by the app before this arm (users ticked one by one); nothing sent = no user limit (old app / old settings)
        targetUserFilter = pendingUserFilter ?: emptyMap(); pendingUserFilter = null
        // Chosen apps: also add the uids of the target packages in clone users (MIUI dual apps 999, clone profile and so on) to the rule (only the ticked users)
        @Suppress("NAME_SHADOWING") val uids = expandCloneUids(uids)

        armGen++; cycling = false
        if (shm) {
            shmActive = true
            scopeAll = uids.isEmpty(); autoNoExclude = false
            // priv-app host: the real-mic recording is first declared privacy-sensitive (it does not matter if the target app's concurrent recording is muted, it reads the shared audio), then switched to non-privacy when muted
            ShellAudioRecord.privacySensitive = inApp
            shmSeen.clear(); shmIdleSec = 0; shmIdleWarned = false
            if (cable == null) slog('I', "feed mode: in-process feeding (module). AudioPolicy is not registered; the target app must be in the module whitelist and started after the whitelist takes effect" +
                (if (inApp) "; real microphone recorded as privacy-sensitive (not when that mutes it)" else ""))
        } else {
            ShellAudioRecord.privacySensitive = false
            buildAndRegister(uids, c, audioManager)?.let { return it }
        }

        targetUids = uids
        baseRecCount = recCount()
        trigger = ""
        autoStart = auto
        timeoutMs = if (tmo > 0) tmo else 60_000L
        playPos = -1
        targetSeenRecording = false
        phase = "WAITING"
        lastError = ""
        running = true
        if (live) phase = "LIVE"
        worker = Thread({ if (live) liveLoop() else loop() }, "micmask-inject-pcm").apply { isDaemon = true; start() }
        micGuard.up()
        slog('I', "ARMED uids=${uids.joinToString()} baseRec=$baseRecCount auto=$auto pcm=${pcm.size}")
        return null
    }

    /** Build the AudioPolicy + mix, register them and build the injection track; returns null on success. Shared by arm and 're-take-over after call start' */
    private fun buildAndRegister(uids: IntArray, c: Context, audioManager: AudioManager): String? {
        try {
            val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
            val ruleB = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
            val mixB = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
            val polB = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val I = Integer.TYPE

            val rb = ruleB.getConstructor().newInstance()
            // New systems: setTargetMixRole(MIX_ROLE_INJECTOR); old systems fall back to setTargetMixType(MIX_TYPE_RECORDERS)
            val roleOk = runCatching {
                ruleB.getMethod("setTargetMixRole", I)
                    .invoke(rb, ruleCls.getField("MIX_ROLE_INJECTOR").getInt(null))
            }.isSuccess
            if (!roleOk) {
                ruleB.getMethod("setTargetMixType", I)
                    .invoke(rb, mixCls.getField("MIX_TYPE_RECORDERS").getInt(null))
            }
            val ruleUid = ruleCls.getField("RULE_MATCH_UID").getInt(null)
            scopeAll = uids.isEmpty()
            autoNoExclude = false
            val rule: Any
            if (!scopeAll) {
                for (u in uids) ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, ruleUid, Integer.valueOf(u))
                rule = ruleB.getMethod("build").invoke(rb)
            } else {
                // Auto-detect: take over by recording source (MIC / CAMCORDER / VOICE_RECOGNITION / VOICE_COMMUNICATION / UNPROCESSED)
                val rulePreset = ruleCls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
                val aab = Class.forName("android.media.AudioAttributes\$Builder")
                // 0 DEFAULT and 10 VOICE_PERFORMANCE are also taken over (same as SRVR); our own recording is handled by the uid exclusion below
                for (p in intArrayOf(0, 1, 5, 6, 7, 9, 10)) {
                    val b = aab.getConstructor().newInstance()
                    aab.getMethod("setCapturePreset", I).invoke(b, p)
                    val attr = aab.getMethod("build").invoke(b)
                    ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, rulePreset, attr)
                }
                // Exclude shell (our own real-mic recording) and the MicMask app, otherwise the injected sound would be recorded back
                val ex = runCatching {
                    for (u in listOf(Process.myUid(), ShellAudioRecord.REC_UID, callerUid).filter { it >= 0 }.distinct())
                        ruleB.getMethod("excludeMixRule", I, Any::class.java).invoke(rb, ruleUid, Integer.valueOf(u))
                }
                val built = if (ex.isSuccess) runCatching { ruleB.getMethod("build").invoke(rb) }.getOrNull() else null
                if (built == null) autoNoExclude = true
                rule = built ?: buildPresetRuleNoExclude(ruleB, ruleCls, mixCls)
                slog('I', "auto-detect scope: exclusion rule=${if (autoNoExclude) "unsupported (shell records with VOICE_PERFORMANCE instead)" else "excluded uid ${Process.myUid()},${ShellAudioRecord.REC_UID},$callerUid"}")
            }

            val fmt = AudioFormat.Builder()
                .setSampleRate(SR)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val mb = mixB.getConstructor(ruleCls).newInstance(rule)
            mixB.getMethod("setRouteFlags", I).invoke(mb, mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
            mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
            val mix = mixB.getMethod("build").invoke(mb)

            val pb = polB.getConstructor(Context::class.java).newInstance(c)
            polB.getMethod("addMix", mixCls).invoke(pb, mix)
            val pol = polB.getMethod("build").invoke(pb)

            val rc = AudioManager::class.java.getMethod("registerAudioPolicy", polCls)
                .invoke(audioManager, pol) as Int
            if (rc != 0) return "registerAudioPolicy returned $rc"
            policy = pol
            mixObj = mix

            val t = newInjectTrack(pol, mix)
            if (t == null || t.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { t?.release() }
                unregister()
                return lastTrackErr.ifEmpty { "the injection channel was not initialized (state=${t?.state})" }
            }
            t.play()
            track = t
        } catch (t: Throwable) {
            unregister()
            lastError = describe(t)
            slog('E', "arm failed", t)
            dumpAudioDiag()
            return lastError
        }

        micGuard.up()   // also after a re-takeover
        return null
    }

    /** Recording-source rule without exclusion rules (when the system does not support excludeMixRule) */
    private fun buildPresetRuleNoExclude(ruleB: Class<*>, ruleCls: Class<*>, mixCls: Class<*>): Any {
        val I = Integer.TYPE
        val rb = ruleB.getConstructor().newInstance()
        val roleOk = runCatching { ruleB.getMethod("setTargetMixRole", I).invoke(rb, ruleCls.getField("MIX_ROLE_INJECTOR").getInt(null)) }.isSuccess
        if (!roleOk) ruleB.getMethod("setTargetMixType", I).invoke(rb, mixCls.getField("MIX_TYPE_RECORDERS").getInt(null))
        val rulePreset = ruleCls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val aab = Class.forName("android.media.AudioAttributes\$Builder")
        for (p in intArrayOf(0, 1, 5, 6, 7, 9)) {
            val b = aab.getConstructor().newInstance()
            aab.getMethod("setCapturePreset", I).invoke(b, p)
            ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, rulePreset, aab.getMethod("build").invoke(b))
        }
        return ruleB.getMethod("build").invoke(rb)
    }

    private fun startPlayback(why: String) {
        if (playPos < 0) {
            playPos = 0
            phase = "PLAYING"
            slog('I', "injection started ($why)")
        }
    }

    private fun loop() {
        // WARNING: must not write pure 0: WeChat treats all-zero data as 'microphone disabled / recording error' and aborts directly.
        // Use +-2 LSB noise (inaudible, inside the output filter's band if that removes everything else) as 'comfort noise' padding.
        val q = FloatArray(2 * SR); padF.process(q, q.size)   // second half: the filter has settled
        val noise = ByteArray(SR * FRAME_BYTES) // 1 second, used in a loop
        run {
            var i = 0
            while (i < noise.size) {
                val v = padF.pcm16(q[SR + i / FRAME_BYTES])
                noise[i] = (v and 0xff).toByte(); noise[i + 1] = ((v shr 8) and 0xff).toByte()
                noise[i + 2] = noise[i]; noise[i + 3] = noise[i + 1]
                i += FRAME_BYTES
            }
        }
        var noisePos = 0
        val armedAt = System.currentTimeMillis()
        var lastPoll = 0L
        var recording = false
        var leadLeft = 0
        var finishedAt = 0L
        try {
            while (running) {
                val now = System.currentTimeMillis()
                if (now - lastPoll >= 80) {
                    lastPoll = now
                    runCatching { cloneCheck() }
                    val was = recording
                    recording = isTargetRecording()
                    if (recording) targetSeenRecording = true
                    if (recording && !was && autoStart && playPos < 0) {
                        leadLeft = LEAD_SILENCE_MS / 10
                        phase = "LEAD"
                    }
                    // Target stopped recording (the user released to send) and we have already played -> wrap up, restore the real microphone
                    if (!recording && was && playPos >= 0) {
                        slog('I', "target stopped recording, ending injection")
                        break
                    }
                }
                if ((now - armedAt > timeoutMs && !recording) || now - armedAt > 300_000L) {
                    slog('I', "timeout ${timeoutMs}ms, ending injection")
                    break
                }
                if (phase == "LEAD") {
                    if (leadLeft-- <= 0) startPlayback("target started recording")
                }

                val t = track ?: break
                val data = pcm
                val pos = playPos
                if (pos in 0 until data.size) {
                    val n = minOf(CHUNK_BYTES, data.size - pos)
                    val w = t.write(data, pos, n)
                    if (w < 0) { lastError = "AudioTrack.write=$w"; break }
                    playPos = pos + w
                    if (playPos >= data.size) {
                        phase = "TAIL"
                        finishedAt = System.currentTimeMillis()
                    }
                } else {
                    if (noisePos + CHUNK_BYTES > noise.size) noisePos = 0
                    t.write(noise, noisePos, CHUNK_BYTES)
                    noisePos += CHUNK_BYTES
                    // Manual mode / the target is not recording at all: wrap up by ourselves 1.5 seconds after playback ends
                    if (phase == "TAIL" && !recording && now - finishedAt > 1500) break
                }
            }
        } catch (t: Throwable) {
            lastError = describe(t)
            slog('E', "loop", t)
        }
        if (running) disarm("loop-end")
    }

    // ------------------------------------------------------------ shell-side log

    private val logRing = ArrayDeque<Pair<Long, String>>()
    private var logSeq = 0L
    private val logFmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)

    private var a11yFailed = false
    private var a11yPrevSrc = -1
    private var a11yFloor = -60f
    private var a11yPeak = -200f
    private var a11yChkSec = -1
    private var tgtSilSec = 0
    private var a11yIdle = 0
    /** Raw mic level peak per second over the last 3 s (since alpha.18: the per-second maximum; previously a 1-frame 10 ms snapshot per second, and source 7 noise reduction outputs all 0 between words, so the snapshot was often -120 dB) */
    private val lvlHist = ArrayDeque<Float>()

    // ---- alpha.18 (recsilent): own recording leaks into the injection channel / switch source when the target is muted by the system
    /** Watchdog -> main loop: own recording is routed into the injection channel (REMOTE_SUBMIX), asking the main loop to rebuild only the own recording with another source (non-0 = request time, value is the reason code 1=measured crosstalk 2=precaution) */
    @Volatile private var ownLoopReq = 0
    @Volatile private var ownLoopTries = 0
    @Volatile private var ownLoopLastNs = 0L
    /** Confirmed for this voice-changing session: when the own recording uses source 7 it shares one call input with the target's source 7 and is routed into the injection channel together -> own recording no longer uses source 7 */
    @Volatile private var avoidVoip = false
    /** round7 N5: own recording sources already tried on non-source-7 crosstalk / all tried and still crosstalking (handed to re-registering the policy) */
    private val micShareTried = java.util.Collections.synchronizedSet(LinkedHashSet<Int>())
    @Volatile private var micShareGaveUp = false
    /** Crosstalk above was once measured on this device (persisted to voip_share.txt): when the target opens the mic with source 7, swap the own source 7 out in advance */
    @Volatile private var voipShareLearned: Boolean? = null
    private fun voipShareKnown(): Boolean = voipShareLearned ?: runCatching { java.io.File(MODEL_DIR, "voip_share.txt").exists() }.getOrDefault(false).also { voipShareLearned = it }
    private fun learnVoipShare(why: String) {
        if (voipShareKnown()) return
        voipShareLearned = true
        runCatching { java.io.File(MODEL_DIR, "voip_share.txt").writeText("${Build.MANUFACTURER}/${Build.MODEL} sdk=${Build.VERSION.SDK_INT} $why\n") }
        slog('I', "source switch: remembered that on this device 'two call recordings (source 7) share the input and are routed into the injection channel together' ($why); later when the target opens the mic with source 7 the own source 7 is swapped out in advance (using recording source ${avoidSrc()})")
    }
    /**
     * round10 P1 (OnePlus Ace6T): when the own source 7 and the target's source 7 record at the same time, the own recording is muted by the system (the target preempts). Measured in this session -> [avoidVoip];
     * after persisting to voip_silence.txt, later when speaker call fallback / undecidable-plan fallback happens, if the target is also using source 7, do not go back to source 7.
     */
    @Volatile private var voipSilenceLearned: Boolean? = null
    private fun voipSilenceKnown(): Boolean = voipSilenceLearned ?: runCatching { java.io.File(MODEL_DIR, "voip_silence.txt").exists() }.getOrDefault(false).also { voipSilenceLearned = it }
    private fun learnVoipSilence(why: String) {
        if (voipSilenceKnown()) return
        voipSilenceLearned = true
        runCatching { java.io.File(MODEL_DIR, "voip_silence.txt").writeText("${Build.MANUFACTURER}/${Build.MODEL} sdk=${Build.VERSION.SDK_INT} $why\n") }
        slog('I', "source switch: remembered that on this device 'own source 7 is preempted and muted by the target's source 7' ($why); later when the target uses source 7 the own recording no longer falls back to source 7 (using recording source ${avoidSrc()})")
    }
    /** round10: confirmed that own source 7 conflicts with the target's source 7 (shared input crosstalk / preempted and muted), measured this time or from the persisted record */
    private fun voip7Conflict(): Boolean = avoidVoip || voipShareKnown() || voipSilenceKnown()
    /** Software automatic gain (used when switched to a low-gain recording source) */
    private val agc = SoftAgc()

    // ---- round8 (alpha.20): vivo-specific source switch / re-take-over fixes (non-vivo keeps the alpha.19 behaviour)
    /** vivo / iQOO models (Build.MANUFACTURER / BRAND). The round8 recorder / Douyin fixes only take effect on these models */
    private val vivoDev: Boolean = Build.MANUFACTURER.equals("vivo", true) || Build.BRAND.equals("vivo", true) || Build.BRAND.equals("iqoo", true) ||
        Build.MANUFACTURER.contains("vivo", true) || Build.BRAND.contains("iqoo", true)
    /** round8 P0-a: time of the latest 'rebuild only the own recording' (source switch, without re-registering the policy); if the target is moved to the real mic within 2 s afterwards, take over again immediately (not limited to in-call) */
    @Volatile private var ownOnlyNs = 0L
    /**
     * round16 item 11 (vivo, douyin-retest 21:54:56): when the own source 7 and the target's source 7 share one call input (VOIP_TX), after the own source 7 is swapped out
     * the target is still attached to that shared input, the system reports device 25 (injection channel), but Douyin records the original voice throughout -> the device number is inferred untrustworthy (the shared input is actually still on the body mic).
     * Before alpha.18, 're-registering the injection policy' could make the target reopen onto the injection channel (measured in old-dy 18:03:04). So after the own source-switch rebuild,
     * if the target is still recording, re-register the policy once (fast re-take-over: build the new one first, then withdraw the old one). Non-0 = time the own source-switch rebuild finished
     */
    @Volatile private var shareRetakeNs = 0L
    /** round16 P1-c: target uids for which the mic-off diagnosis has already been done in this voice-changing session (used by the liveLoop thread) */
    private val p1cDone = HashSet<Int>()
    @Volatile private var ownOnlyTgDev = ""
    @Volatile private var ownOnlyLogged = false
    /** round8 P1-b: time of the latest recording rebuild; underruns within 1.5 s afterwards do not count towards automatic tier downgrade */
    @Volatile private var lastRecRebuildNs = 0L
    /** Device summary of the target's recording (not ours, not carrier call recording), used by the 'target device X -> Y after source switch' log */
    private fun tgDevs(): String = runCatching {
        val list = am?.activeRecordingConfigurations ?: return ""
        val gu = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
        list.filter { val u = gu.invoke(it) as Int; u >= 10000 && u != callerUid && u != Process.myUid() && u != ShellAudioRecord.REC_UID && !telephonyRec(it) }
            .joinToString(",") { "${gu.invoke(it)}:${runCatching { it.audioDevice?.type }.getOrNull()}" }
    }.getOrDefault("")
    /** round8 P0-b: target uids currently muted by the system (same criterion as targetSilenced) */
    private fun silencedTargetUids(): Set<Int> = if (shmActive) emptySet() else runCatching {
        val list = am?.activeRecordingConfigurations ?: return emptySet()
        val c = android.media.AudioRecordingConfiguration::class.java
        val gu = c.getMethod("getClientUid"); val gs = c.getMethod("isClientSilenced")
        list.filter { val u = gu.invoke(it) as Int; u >= 10000 && u != callerUid && u != Process.myUid() && u != ShellAudioRecord.REC_UID && gs.invoke(it) == true && !telephonyRec(it) && !guardHeld(u) }
            .map { gu.invoke(it) as Int }.toSet()
    }.getOrDefault(emptySet())
    /** Target uids currently recording */
    private fun recordingTargetUids(): Set<Int> = recordingTargets().map { it.first }.toSet()
    /**
     * round8 P1-a: what to switch to when avoiding source 7. vivo: prefer UNPROCESSED(9) (when the system declares support), otherwise VOICE_RECOGNITION(6),
     * both differ from the src 1 the target commonly uses, so they no longer share one input with the recorder / Douyin; if the target happens to use this source too, use the other one, and only then 1.
     * non-vivo: keep MIC(1) of alpha.18/19.
     */
    private fun avoidSrc(): Int {
        if (!vivoDev) return android.media.MediaRecorder.AudioSource.MIC
        val tg = targetSources()
        val unp = Build.VERSION.SDK_INT >= 24 && runCatching { am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true" }.getOrDefault(false)
        val order = (if (unp) listOf(9, 6) else listOf(6)) + 1
        return order.firstOrNull { it !in tg } ?: order.first()
    }
    /** Turn on automatic gain when switched to a low-gain recording source (9 / 6) (vivo V2329A measured source 9 peak -57~-76 dB, source 6 -59~-64 dB, below the AI silence threshold) */
    private fun agcFor(src: Int, refDb: Float) {
        if (src != 9 && src != 6) return
        // round9 (alpha.21): source 9 initial +12 -> +20 dB; target peak at least -36 dB (source 7 normal speech is -34~-37 dB)
        // alpha.20 Douyin D2: the target was taken from the low-level history before the source switch (about -45 dB), gain only reached +2~+5 dB, and the -59~-63 dB input sat just under the AI silence threshold of -60 dB and was skipped
        val g0 = 20f
        val ref = maxOf(refDb, AGC_MIN_TARGET_DB)
        agc.start(ref, g0)
        slog('I', "auto gain: on (switched to recording source $src), target speech peak ${"%.0f".format(agc.targetDb)}dB(reference ${"%.0f".format(refDb)}dB, floor ${"%.0f".format(AGC_MIN_TARGET_DB)}dB), initial +${"%.0f".format(minOf(g0, agc.maxGainDb))}dB(limit +${"%.0f".format(agc.maxGainDb)} dB${if (agc.maxGainDb < EchoPolicy.AGC_MAX_DEFAULT_DB) ", speaker limit" else ""})")
    }
    private val AGC_MIN_TARGET_DB = -36f
    // ---- round9 (alpha.21, vivo): target apps known to be 'always muted by the system when the own recording opens the mic' no longer switch source
    /** vivo system recorder: V2329A (OriginOS, Android 14) measured as muted under any own recording source / accessibility combination, only normal when the own mic is not opened (rec2-triage) */
    private val VIVO_SYS_RECORDER = "com.android.bbksoundrecorder"
    /** 'All ineffective' persisted: one line per entry 'package name + system fingerprint', only honoured for this device's current Build.FINGERPRINT (re-judged after a system upgrade) */
    private val tsFailFile get() = java.io.File(MODEL_DIR, "tgt_silence_fail.txt")
    private val tsFailPkgs: MutableSet<String> by lazy {
        java.util.Collections.synchronizedSet(HashSet<String>().apply {
            runCatching { if (tsFailFile.isFile) tsFailFile.readLines().forEach { l -> val a = l.trim().split(' '); if (a.size >= 2 && a[1] == Build.FINGERPRINT) add(a[0]) } }
        })
    }
    private fun silenceHopeless(pkg: String): Boolean = vivoDev && pkg.isNotEmpty() && (pkg == VIVO_SYS_RECORDER || pkg in tsFailPkgs)
    private fun tsFailSave(pkgs: Collection<String>, why: String) {
        val add = pkgs.filter { it.isNotEmpty() && it != VIVO_SYS_RECORDER && it !in tsFailPkgs }
        if (add.isEmpty()) return
        tsFailPkgs += add
        runCatching { tsFailFile.writeText(tsFailPkgs.sorted().joinToString("") { "$it ${Build.FINGERPRINT}\n" }) }
            .onFailure { slog('W', "source switch: failed to record 'all ineffective' app: ${describe(it)}") }
        slog('I', "source switch: remembered ${add.joinToString(",")} on this device (${Build.FINGERPRINT}): source switching is entirely ineffective when it opens the mic ($why); later when it is muted no source switch will be tried, and the in-process feed is suggested")
    }
    private fun tsFailForget(pkg: String, why: String) {
        if (pkg !in tsFailPkgs) return
        tsFailPkgs -= pkg
        runCatching { tsFailFile.writeText(tsFailPkgs.sorted().joinToString("") { "$it ${Build.FINGERPRINT}\n" }) }
        slog('I', "source switch: $pkg is no longer muted when it opens the mic on this device ($why), removing it from the 'all ineffective' records")
    }
    /**
     * round11 P1-c: the setting 'Clear source-switch records'. Deletes the two learned records 'source switch all ineffective' (tgt_silence_fail.txt) and 'own source 7 is preempted and muted by the target' (voip_silence.txt),
     * and clears the in-memory records too (avoidVoip confirmed during this voice-changing session is left alone). Returns a one-line result to the app.
     */
    private fun clearSwitchRecords(): String {
        val names = listOf("tgt_silence_fail.txt", "voip_silence.txt")
        val gone = names.filter { n -> val f = java.io.File(MODEL_DIR, n); f.exists() && f.delete() }
        tsFailPkgs.clear(); voipSilenceLearned = false
        val msg = if (gone.isEmpty()) "no recorded source changes" else "deleted ${gone.joinToString(", ")}"
        slog('I', "source switch: user cleared the source-switch records ($MODEL_DIR): $msg")
        return msg
    }
    /** Target uid -> package name (look at recording sessions first, then ask PackageManager) */
    private fun pkgOfUid(u: Int): String = recordingTargets().firstOrNull { it.first == u }?.second?.takeIf { it.isNotEmpty() }
        ?: runCatching { shellCtx?.packageManager?.getNameForUid(u)?.substringBefore(':') }.getOrNull()?.takeIf { it.isNotEmpty() }
        ?: targetAppPkgs[CloneUids.appId(u)].orEmpty()

    // ---- round5: "Chosen apps" ticked per user
    /** User filter sent by the app before the next arm (appId → allowed userIds; null = no limit) */
    @Volatile private var pendingUserFilter: Map<Int, Set<Int>?>? = null
    /** User filter in effect for this session (taken from pendingUserFilter at arm; nothing received = empty map = no limit at all, as with an old app) */
    @Volatile private var targetUserFilter: Map<Int, Set<Int>?> = emptyMap()

    class UserApps(val id: Int, val flags: Int, val type: String, val name: String, val pkgs: List<String>)

    /**
     * Lists the apps installed for every user except [me] (the app's own user), for the clones in "Chosen apps".
     * Users: UserManager.getUsers (hidden API, shell / root have MANAGE_USERS) → otherwise `pm list users`;
     * apps: PackageManager.getInstalledPackagesAsUser (hidden API, needs INTERACT_ACROSS_USERS) → otherwise `pm list packages --user N`.
     */
    private fun userApps(me: Int): List<UserApps> {
        val c = shellCtx ?: ctx ?: return emptyList()
        val infos = LinkedHashMap<Int, Triple<Int, String, String>>()   // id → (flags, type, name)
        runCatching {
            val um = c.getSystemService(Context.USER_SERVICE) as android.os.UserManager
            (android.os.UserManager::class.java.getMethod("getUsers").invoke(um) as List<*>).forEach { ui ->
                if (ui == null) return@forEach
                val k = ui.javaClass
                val id = k.getField("id").getInt(ui)
                val flags = runCatching { k.getField("flags").getInt(ui) }.getOrDefault(0)
                val type = runCatching { k.getField("userType").get(ui) as? String }.getOrNull().orEmpty()
                val name = runCatching { k.getField("name").get(ui) as? String }.getOrNull().orEmpty()
                infos[id] = Triple(flags, type, name)
            }
        }
        val me0 = Process.myUid()
        if (infos.size <= 1 && (me0 == 0 || me0 == 2000)) runCatching {
            val p = ProcessBuilder("pm", "list", "users").redirectErrorStream(true).start()
            val txt = p.inputStream.bufferedReader().readText(); p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            CloneUids.parsePmUserInfos(txt).forEach { (id, name, flags) -> if (id !in infos) infos[id] = Triple(flags, "", name) }
        }
        if (infos.isEmpty()) runCatching { listUserIds(c).first.forEach { infos[it] = Triple(0, "", "") } }
        val out = ArrayList<UserApps>()
        val PM = android.content.pm.PackageManager::class.java
        for ((id, inf) in infos) {
            if (id == me) continue
            val pk = runCatching {
                @Suppress("UNCHECKED_CAST")
                (PM.getMethod("getInstalledPackagesAsUser", Integer.TYPE, Integer.TYPE).invoke(c.packageManager, 0, id) as List<android.content.pm.PackageInfo>).map { it.packageName }
            }.getOrNull() ?: if (me0 == 0 || me0 == 2000) runCatching {
                val p = ProcessBuilder("pm", "list", "packages", "--user", id.toString()).redirectErrorStream(true).start()
                val txt = p.inputStream.bufferedReader().readText(); p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
                txt.lineSequence().filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.toList()
            }.getOrNull() else null
            out += UserApps(id, inf.first, inf.second, inf.third, pk.orEmpty())
        }
        slog('I', "listing the cloned apps: " + out.joinToString("; ") { "user ${it.id} (${it.name.ifEmpty { "?" }} type=${it.type.ifEmpty { "-" }} flags=0x${Integer.toHexString(it.flags)}) ${it.pkgs.size} apps" }.ifEmpty { "no users besides the main one" })
        return out
    }

    // ---- Chosen apps include clones (12-15): AudioMixingRule matches the uid exactly, and the same package has another uid for a clone user
    /** Our own uids (injection process / recording identity / MicMask app), left out when looking for clones */
    private fun selfUids(): Set<Int> = setOf(Process.myUid(), ShellAudioRecord.REC_UID, callerUid).filter { it >= 0 }.toSet()

    /**
     * All user ids of this phone (including MIUI dual apps 999, clone profile, work profile). Tried in this order: UserManager.getUserHandles / getUsers (hidden API,
     * shell / root have MANAGE_USERS) → getUserProfiles (public API, same profile group) → `pm list users` as shell / root if the first two only gave the main user.
     * Returns the ids and how they were found (for the log).
     */
    private fun listUserIds(c: Context): Pair<List<Int>, String> {
        val out = LinkedHashSet<Int>(); val how = ArrayList<String>()
        val um = runCatching { c.getSystemService(Context.USER_SERVICE) as? android.os.UserManager }.getOrNull()
        if (um != null) {
            runCatching {
                @Suppress("UNCHECKED_CAST")
                val l = android.os.UserManager::class.java.getMethod("getUserHandles", java.lang.Boolean.TYPE).invoke(um, true) as List<android.os.UserHandle>
                l.forEach { out += it.hashCode() }   // UserHandle.hashCode() == getIdentifier()
                if (l.isNotEmpty()) how += "getUserHandles"
            }
            if (out.size <= 1) runCatching {
                val l = android.os.UserManager::class.java.getMethod("getUsers").invoke(um) as List<*>
                l.forEach { ui -> ui?.javaClass?.getField("id")?.getInt(ui)?.let { out += it } }
                if (l.isNotEmpty()) how += "getUsers"
            }
            runCatching {
                val l = um.userProfiles
                val n = out.size
                l.forEach { out += it.hashCode() }
                if (out.size > n || how.isEmpty()) how += "getUserProfiles"
            }
        }
        val me = Process.myUid()
        if (out.size <= 1 && (me == 0 || me == 2000)) runCatching {
            val p = ProcessBuilder("pm", "list", "users").redirectErrorStream(true).start()
            val txt = p.inputStream.bufferedReader().readText()
            p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            val l = CloneUids.parsePmUsers(txt)
            if (l.isNotEmpty()) { out += l; how += "pm list users" }
        }
        if (out.isEmpty()) out += CloneUids.userId(callerUid.coerceAtLeast(0))
        return out.toList() to how.joinToString("+").ifEmpty { "none" }
    }

    /** uid of package [pkg] for user [userId]; null if not installed / not found. [why] collects the reasons (for the log) */
    private fun uidInUser(c: Context, pkg: String, userId: Int, appId: Int, why: MutableList<String>): Int? {
        val pm = c.packageManager
        val PM = android.content.pm.PackageManager::class.java
        val r = runCatching {
            runCatching { PM.getMethod("getPackageUidAsUser", String::class.java, Integer.TYPE, Integer.TYPE).invoke(pm, pkg, 0, userId) as Int }
                .getOrElse { e -> if (e is NoSuchMethodException) PM.getMethod("getPackageUidAsUser", String::class.java, Integer.TYPE).invoke(pm, pkg, userId) as Int else throw e }
        }
        r.getOrNull()?.let { return it }
        val e = r.exceptionOrNull().let { if (it is java.lang.reflect.InvocationTargetException) it.targetException ?: it else it }
        if (e is android.content.pm.PackageManager.NameNotFoundException) return null   // not installed for this user
        // No cross-user permission (the priv-app of system-privilege mode has no INTERACT_ACROSS_USERS): for users of the same profile group LauncherApps confirms that it is installed
        val ok = runCatching {
            val la = c.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
            la.isPackageEnabled(pkg, android.os.UserHandle.getUserHandleForUid(CloneUids.uidOf(userId, appId)))
        }
        if (ok.getOrNull() == true) return CloneUids.uidOf(userId, appId)
        why += "user $userId: ${e?.javaClass?.simpleName ?: "?"}${if (ok.isFailure) "/LauncherApps ${ok.exceptionOrNull()?.javaClass?.simpleName}" else ""}"
        return null
    }

    /**
     * "Chosen apps": adds the uid of each target package for every user (only where it is really installed); the log has one part per package, "injection targets: package → uid a,b".
     * Automatic detection (uids empty) is returned as it is. MicMask itself / the placeholder uid of the local preview aren't extended.
     */
    private fun expandCloneUids(uids: IntArray): IntArray {
        cloneAdds = 0; cloneChkNs = 0L
        if (uids.isEmpty()) { targetAppPkgs = emptyMap(); return uids }
        val c = shellCtx ?: ctx ?: run { targetAppPkgs = emptyMap(); return uids }
        val t0 = System.nanoTime()
        val self = selfUids().map { CloneUids.appId(it) }.toSet()
        val (users, how) = runCatching { listUserIds(c) }.getOrElse { listOf(0) to "失败：${describe(it)}" }
        val pkgs = HashMap<Int, String>()
        val all = ArrayList<Int>(); uids.forEach { all += it }
        val lines = ArrayList<String>(); val why = ArrayList<String>()
        for (u in uids) {
            val aid = CloneUids.appId(u)
            if (!CloneUids.isAppUid(u) || aid in self || u == Process.LAST_APPLICATION_UID) { lines += "uid $u (not extended)"; continue }
            val names = runCatching { c.packageManager.getPackagesForUid(u)?.toList() }.getOrNull().orEmpty()
            val pkg = names.firstOrNull()
            if (pkg == null) { lines += "uid $u (package name not found, not extended)"; continue }
            pkgs[aid] = pkg
            val mine = LinkedHashSet<Int>(); mine += u
            val allow = targetUserFilter[aid]
            for (usr in users) {
                if (usr == CloneUids.userId(u)) continue
                if (allow != null && usr !in allow) continue   // round5: users that aren't ticked are left out
                val x = runCatching { uidInUser(c, pkg, usr, aid, why) }.getOrNull() ?: continue
                if (CloneUids.appId(x) == aid) mine += x   // a different appId = something else, not added
            }
            all += mine
            lines += CloneUids.line(if (names.size > 1) "$pkg (shared uid: ${names.joinToString("/")})" else pkg, mine) +
                (if (allow != null) " (only users ${allow.sorted().joinToString(",")})" else " (all users)")
        }
        targetAppPkgs = pkgs
        val res = CloneUids.merge(uids, all)
        slog('I', "injection targets: " + lines.joinToString("; ") + " (users ${users.joinToString(",")}, from $how, ${(System.nanoTime() - t0) / 1_000_000}ms)" +
            (if (why.isNotEmpty()) "; not found: ${why.take(4).joinToString(", ")}" else ""))
        return res
    }

    /**
     * Clone uids found while recording (clone users created after voice changing started, or not listed at the start): same appId as a target, uid not in the rule →
     * added to targetUids and, with AudioPolicy injection, one quick re-takeover (new policy first, then the old one is withdrawn). Checked at most every 600 ms, at most 8 additions per session.
     */
    private fun cloneCheck() {
        if (scopeAll || !running || cycling) return
        val ids = targetAppPkgs
        if (ids.isEmpty() || cloneAdds >= CloneUids.MAX_RUNTIME_ADDS) return
        val now = System.nanoTime()
        if (now - cloneChkNs < 600_000_000L) return
        cloneChkNs = now
        val list = runCatching { am?.activeRecordingConfigurations }.getOrNull() ?: return
        val gu = runCatching { android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid") }.getOrNull() ?: return
        val self = selfUids()
        val cur = targetUids
        val found = list.mapNotNull { runCatching { gu.invoke(it) as Int }.getOrNull() }
            .filter { CloneUids.isNewClone(it, cur, ids.keys, self) && CloneUids.allowed(it, targetUserFilter) }.distinct()
        if (found.isEmpty()) return
        val add = found.take(CloneUids.MAX_RUNTIME_ADDS - cloneAdds)
        cloneAdds += add.size
        targetUids = CloneUids.merge(cur, add)
        val desc = add.joinToString(", ") { "${ids[CloneUids.appId(it)]} (uid $it, user ${CloneUids.userId(it)})" }
        if (shmActive || policy == null) {
            slog('I', "injection targets: found the cloned app $desc recording, added it (${if (shmActive) "in-process feed, no new registration needed" else "policy not registered"}); target uids ${targetUids.joinToString(",")}")
            return
        }
        slog('I', "injection targets: found the cloned app $desc recording, adding it to the injection rules; target uids ${targetUids.joinToString(",")}")
        quickRetake("cloned app's uid added to the injection rules ${recDetail()}")
    }
    /** Audio mode name (for logs) */
    private fun modeName(m: Int): String = when (m) { 0 -> "0 normal"; 1 -> "1 ringing"; 2 -> "2 phone call"; 3 -> "3 internet call"; 4 -> "4 call recording"; 5 -> "5 call transcription"; -9 -> "?"; else -> "$m" }
    /** Whether this own recording is currently muted by the system */
    private fun ownSilenced(r: android.media.AudioRecord?): Boolean? = if (r == null || Build.VERSION.SDK_INT < 29) null else runCatching {
        val sid = r.audioSessionId
        am?.activeRecordingConfigurations?.firstOrNull { it.clientAudioSessionId == sid }?.isClientSilenced
    }.getOrNull()
    /** Context for source-switch logs: own/target muted, audio mode, all recording sessions */
    private fun swCtx(r: android.media.AudioRecord?): String =
        "own recording muted=${ownSilenced(r)} target muted=${targetSilenced()} audio mode=${modeName(runCatching { am?.mode ?: -9 }.getOrDefault(-9))} own device=${runCatching { r?.routedDevice?.type }.getOrNull()} ${recDetail()}"
    /** Recording sources of the target app (deduplicated); empty when none visible */
    /**
     * round7 N8: carrier phone call recording (source 2/3/4 VOICE_UPLINK/DOWNLINK/CALL, or device TYPE_TELEPHONY=18, e.g. Xiaomi recorder recording a call).
     * It goes through the baseband and AudioPolicy injection cannot take it over, so it does not count as a voice-changing target (does not trigger mic-open detection / call takeover / source switch)
     */
    private fun telephonyRec(r: android.media.AudioRecordingConfiguration): Boolean =
        r.clientAudioSource in 2..4 || runCatching { r.audioDevice?.type == 18 }.getOrDefault(false)

    private fun targetSources(): Set<Int> = runCatching {
        val list = am?.activeRecordingConfigurations ?: return emptySet()
        val gu = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
        list.filter { val u = gu.invoke(it) as Int; u >= 10000 && u != callerUid && u != Process.myUid() && u != ShellAudioRecord.REC_UID && (scopeAll || u in targetUids) && !telephonyRec(it) }
            .map { it.clientAudioSource }.toSet()
    }.getOrDefault(emptySet())
    @Volatile private var a11yKickLastNs = 0L
    @Volatile private var a11yKicks = 0
    /**
     * After registering the accessibility uid, trigger a 'concurrent recording arbitration recompute': AOSP 14's setA11yServicesUids only changes the list and does not trigger updateUidStates_l,
     * and when the system (AccessibilityManagerService) changes accessibility state it overwrites with its own list. The recompute only happens when recording starts/stops, uid state changes or call mode changes,
     * so after re-registering, open a very short recording and stop it, letting the system recompute once with the new list (inferred, not verified on vivo). At most once per 2 s.
     */
    private fun a11yKick(src: Int) {
        val now = System.nanoTime()
        if (now - a11yKickLastNs < 2_000_000_000L) return
        a11yKickLastNs = now; a11yKicks++
        runCatching {
            val res = ShellAudioRecord.create(src, SR, SR / 50 * 2 * 2, shellCtx, false) { _, _ -> }
            val r = res.rec ?: return
            try { r.startRecording(); Thread.sleep(40); r.stop() } finally { r.release() }
        }.onFailure { if (a11yKicks <= 1) slog('W', "source switch: extra arbitration recompute failed: ${describe(it)}") }
        if (a11yKicks <= 3) slog('I', "source switch: extra arbitration recompute after re-registering the accessibility uid (very short recording on/off, #$a11yKicks)${recDetail()}")
    }

    /** Another app (not us) has a recording muted by the system */
    private fun targetSilenced(): Boolean = if (shmActive) false else runCatching {
        val list = am?.activeRecordingConfigurations ?: return false
        val c = android.media.AudioRecordingConfiguration::class.java
        val gu = c.getMethod("getClientUid"); val gs = c.getMethod("isClientSilenced")
        list.any { val u = gu.invoke(it) as Int; u >= 10000 && u != callerUid && u != Process.myUid() && u != ShellAudioRecord.REC_UID && gs.invoke(it) == true && !telephonyRec(it) && !guardHeld(u) }
    }.getOrDefault(false)

    /** Another app (uid>=10000, not us) is recording */
    private fun appRecording(): Boolean = runCatching {
        val list = am?.activeRecordingConfigurations ?: return false
        val gu = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
        list.any { val u = gu.invoke(it) as Int; u >= 10000 && u != callerUid && u != Process.myUid() && u != ShellAudioRecord.REC_UID && !telephonyRec(it) }
    }.getOrDefault(false)

    /** Returns the package name when the foreground app is a voice-changing target, otherwise null. Manual targets: uid in the target list; auto-detect: third-party apps (not MicMask, not system UI / permission dialogs / launcher) */
    private fun fgTarget(): String? = runCatching {
        val pkg = fgPkg().takeIf { it != "?" && it.isNotBlank() } ?: return null
        val uid = runCatching { shellCtx?.packageManager?.getApplicationInfo(pkg, 0)?.uid }.getOrNull() ?: return null
        if (uid < 10000 || uid == callerUid || uid == Process.myUid() || uid == ShellAudioRecord.REC_UID || pkg == ctx?.packageName) return null
        if (!scopeAll) return if (uid in targetUids) pkg else null
        val p = pkg.lowercase()
        if (p.contains("systemui") || p.contains("permissioncontroller") || p.contains("packageinstaller") || p.contains("launcher")) null else pkg
    }.getOrNull()

    @Volatile private var a11yThread: Thread? = null
    @Volatile private var a11yOn = false
    private var a11yLast = ""

    /** uids of accessibility services enabled in the system (AccessibilityManagerService also registers only these) */
    private fun sysA11yUids(): List<Int> = runCatching {
        val c = shellCtx ?: return emptyList()
        val v = android.provider.Settings.Secure.getString(c.contentResolver, "enabled_accessibility_services") ?: ""
        v.split(':').mapNotNull { it.substringBefore('/').takeIf { p -> p.isNotBlank() } }.distinct()
            .mapNotNull { p -> runCatching { c.packageManager.getPackageUid(p, 0) }.getOrNull() ?: runCatching { c.packageManager.getApplicationInfo(p, 0).uid }.getOrNull() }
    }.getOrDefault(emptyList())

    /** Call AudioSystem.setA11yServicesUids (hidden API) to add / remove ourselves in the accessibility uid list; the system overwrites it when it changes accessibility settings, so re-register periodically */
    private fun a11yBoost(on: Boolean, quiet: Boolean = false): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < 29) return false
        val mine = listOf(Process.myUid(), ShellAudioRecord.REC_UID).distinct()
        val uids = (sysA11yUids() + if (on) mine else emptyList()).distinct()
        val key = uids.joinToString(",")
        if (quiet && key == a11yLast) {
            // Re-register even if the list is unchanged: the system may have just overwritten it
        }
        val m = Class.forName("android.media.AudioSystem").getDeclaredMethod("setA11yServicesUids", IntArray::class.java)
        m.isAccessible = true
        val r = m.invoke(null, uids.toIntArray())
        a11yOn = on
        if (!quiet || key != a11yLast) slog('I', "accessibility uid ${if (on) "registered" else "restored"} [$key] → $r")
        a11yLast = key
        (r as? Int ?: 0) == 0
    }.getOrElse { if (!quiet) slog('W', "accessibility uid registration failed: ${describe(it)}"); false }

    @Volatile private var rootProbed = false
    /** root debugging: print the identity and the available root solutions, to scope out direct root-mode support (without Shizuku) later */
    private fun rootProbe(out: (String) -> Unit) {
        fun sh(c: String) = runCatching {
            val p = ProcessBuilder("timeout", "4", "sh", "-c", c).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().trim().take(300).also { p.waitFor() }
        }.getOrElse { "ERR ${it.message}" }
        fun f(path: String) = java.io.File(path).exists()
        out("ROOT recording identity uid=${ShellAudioRecord.REC_UID} (MICMASK_ROOT_ID=${System.getenv("MICMASK_ROOT_ID")})")
        out("ROOT id: ${sh("id")}")
        out("ROOT selinux: ${sh("cat /proc/self/attr/current; echo; getenforce")}")
        out("ROOT solutions: magisk=${f("/data/adb/magisk")} ksu=${f("/data/adb/ksu")} apatch=${f("/data/adb/ap")} su=${sh("command -v su")}")
        out("ROOT su version: ${sh("su -v 2>&1; su -V 2>&1")}")
        out("ROOT su switch to shell: ${sh("su 2000 -c id 2>&1 || su shell -c id 2>&1")}")
        out("ROOT shizuku process: ${sh("ps -A -o USER,PID,NAME 2>/dev/null | grep -i shizuku")}")
        out("ROOT audio policy: ${sh("dumpsys media.audio_policy 2>/dev/null | grep -iE 'silenc|Capture|uid 10' | head -15")}")
    }

    /**
     * Background diagnostics (once every 10 s): cgroup, big-core current frequency / limit, temperature, whether the app is on the battery whitelist, foreground app. Items that cannot be read are written as ?.
     * 2.1.1-alpha.6: shell cannot read /sys/class/thermal (alpha.4 was all ?), temperature is tried in turn: thermal zone -> system thermal service (binder,
     * IThermalService.getCurrentTemperatures) -> /sys/class/power_supply/battery/temp -> dumpsys thermalservice (at most once per 60 s, result cached).
     * Whitelist state is queried once per 60 s. All are binder / small file reads; dumpsys is only used when none of the first three work
     */
    private fun bgDiag(): String {
        fun rd(path: String) = runCatching { java.io.File(path).readText().trim() }.getOrNull()
        val cg = rd("/proc/self/cgroup")?.lines()?.filter { it.isNotBlank() }?.joinToString(";") { it.substringAfter(':') } ?: "?"
        val big = com.taocrypt.micmask.CpuPin.bigCores()
        val cores = (if (big.isEmpty()) (0 until Runtime.getRuntime().availableProcessors()).toList() else big.sorted())
        val freq = cores.joinToString(" ") { c ->
            val cur = rd("/sys/devices/system/cpu/cpu$c/cpufreq/scaling_cur_freq")?.toLongOrNull()?.div(1000)
            val mx = rd("/sys/devices/system/cpu/cpu$c/cpufreq/scaling_max_freq")?.toLongOrNull()?.div(1000)
            "cpu$c=${cur ?: "?"}/${mx ?: "?"}"
        }
        return "cgroup=$cg | MHz (now/limit) $freq | temperature ${diagTemp()} | thermal status ${thermalStatus()} | app on the battery allowlist ${appWhitelisted()} | foreground ${fgPkg()}"
    }

    private val diagBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Background diagnostics run on a separate thread (skipped if the previous run has not finished), not occupying the live mic-reading thread; the line end carries this run's diagnostic duration */
    private fun diagAsync() {
        if (!diagBusy.compareAndSet(false, true)) return
        Thread({
            try { val t0 = System.nanoTime(); val d = bgDiag(); slog('I', "background diagnostics: $d | diagnostics took ${(System.nanoTime() - t0) / 1_000_000}ms") }
            catch (_: Throwable) {} finally { diagBusy.set(false) }
        }, "micmask-diag").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    private var tempSrcBad = 0          // bits: 1 zone 2 hal 4 battery
    private var zoneMiss = 0
    private var dumpTempT = 0L
    private var dumpTempV = "?"

    private fun diagTemp(): String {
        fun rd(path: String) = runCatching { java.io.File(path).readText().trim() }.getOrNull()
        fun c(v: Float) = if (v > 1000f) v / 1000f else v
        if (tempSrcBad and 1 == 0) {
            val z = zoneTemp()
            if (z != null) return "%.1f°C(%s)".format(z.first, z.second)
            // If there are zones but all invalid, try again next time (may be only temporarily invalid); give up on zones only after 3 consecutive failures
            if (++zoneMiss >= 3) tempSrcBad = tempSrcBad or 1
        }
        if (tempSrcBad and 2 == 0) {
            val h = halTemps()
            if (h != null) return h
            tempSrcBad = tempSrcBad or 2
        }
        if (tempSrcBad and 4 == 0) {
            val b = rd("/sys/class/power_supply/battery/temp")?.toFloatOrNull()
            if (b != null && b / 10f in -20f..80f) return "battery %.1f°C(battery)".format(b / 10f)
            tempSrcBad = tempSrcBad or 4
        }
        val now = System.nanoTime()
        if (dumpTempT == 0L || now - dumpTempT > 60_000_000_000L) {
            dumpTempT = now
            dumpTempV = runCatching {
                val p = ProcessBuilder("dumpsys", "thermalservice").redirectErrorStream(true).start()
                val lines = p.inputStream.bufferedReader().useLines { it.take(200).toList() }
                p.waitFor()
                val re = Regex("mValue=([0-9.]+), mType=(\\d+), mName=([^,]+)")
                val ts = lines.dropWhile { !it.contains("Current temperatures from HAL") }.drop(1).takeWhile { it.contains("Temperature{") }
                    .mapNotNull { re.find(it)?.destructured?.let { (v, t, n) -> Triple(v.toFloat(), t.toInt(), n.trim()) } }
                fmtTemps(ts) ?: "?"
            }.getOrDefault("?") + "(dumpsys)"
        }
        return dumpTempV
    }

    /** Type: 0 CPU 1 GPU 2 battery 3 skin (android.os.Temperature) */
    private fun fmtTemps(ts: List<Triple<Float, Int, String>>): String? {
        if (ts.isEmpty()) return null
        val ok = ts.filter { tempValid(it.third, it.first) }
        fun mx(type: Int) = ok.filter { it.second == type }.maxByOrNull { it.first }
        val parts = listOfNotNull(mx(0)?.let { "CPU %.1f(%s)".format(it.first, it.third) }, mx(3)?.let { "skin %.1f(%s)".format(it.first, it.third) }, mx(2)?.let { "battery %.1f(%s)".format(it.first, it.third) })
        return if (parts.isEmpty()) ok.maxByOrNull { it.first }?.let { "%.1f°C(%s)".format(it.first, it.third) } else parts.joinToString(" ") + "°C"
    }

    private var thermalSvc: Any? = null
    /** System thermal service (hidden API IThermalService, shell has DEVICE_POWER); returns null when unavailable */
    private fun halTemps(): String? = runCatching {
        val svc = thermalSvc ?: run {
            val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "thermalservice") as android.os.IBinder
            Class.forName("android.os.IThermalService\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, b)
        }.also { thermalSvc = it }
        @Suppress("UNCHECKED_CAST")
        val arr = svc!!.javaClass.getMethod("getCurrentTemperatures").invoke(svc) as Array<Any>
        val tc = Class.forName("android.os.Temperature")
        val ts = arr.map { t -> Triple((tc.getMethod("getValue").invoke(t) as Float), (tc.getMethod("getType").invoke(t) as Int), (tc.getMethod("getName").invoke(t) as String)) }
        fmtTemps(ts)
    }.getOrNull()

    private fun thermalStatus(): String = runCatching {
        if (Build.VERSION.SDK_INT < 29) return@runCatching "?"
        val pm = shellCtx?.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return@runCatching "?"
        val st = pm.currentThermalStatus
        val hr = if (Build.VERSION.SDK_INT >= 30) runCatching { pm.getThermalHeadroom(10) }.getOrDefault(Float.NaN) else Float.NaN
        "$st" + if (hr.isNaN()) "" else " headroom %.2f".format(hr)
    }.getOrDefault("?")

    private var wlT = 0L
    private var wlV = "?"
    /** Whether the app (not the shell process) is on the battery optimization whitelist; queried once per 60 s */
    private fun appWhitelisted(): String {
        val now = System.nanoTime()
        if (wlT != 0L && now - wlT < 60_000_000_000L) return wlV
        wlT = now
        wlV = runCatching {
            val pkg = ctx?.packageName ?: return@runCatching "?"
            val pm = (shellCtx ?: ctx)?.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return@runCatching "?"
            if (pm.isIgnoringBatteryOptimizations(pkg)) "yes" else "no"
        }.getOrDefault("?")
        return wlV
    }

    /** Foreground app package name: ActivityTaskManager hidden interface (API 31+ getFocusedRootTaskInfo / older getFocusedStackInfo) -> fall back to the foreground process list */
    private fun fgPkg(): String {
        runCatching {
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
            val info = runCatching { atm.javaClass.getMethod("getFocusedRootTaskInfo").invoke(atm) }.getOrNull()
                ?: runCatching { atm.javaClass.getMethod("getFocusedStackInfo").invoke(atm) }.getOrNull()
            val cn = info?.let { i -> runCatching { i.javaClass.getField("topActivity").get(i) }.getOrNull() } as? android.content.ComponentName
            if (cn != null) return cn.packageName
        }
        return runCatching {
            val am2 = (shellCtx ?: ctx)?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return@runCatching "?"
            am2.runningAppProcesses?.firstOrNull { it.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND && it.pid != Process.myPid() }
                ?.let { it.pkgList?.firstOrNull() ?: it.processName } ?: "?"
        }.getOrDefault("?")
    }

    // ------------------------------------------------------------ watchdog (2.1.1 exitstuck)

    @Volatile private var guardAppPid = -1
    @Volatile private var guardAppUid = -1
    @Volatile private var guardToken: android.os.IBinder? = null
    @Volatile private var lastBeatMs = android.os.SystemClock.elapsedRealtime()
    private val guardExiting = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Called when the shell / root injection process starts (in the constructor): singleton (clears earlier injection processes), restores accessibility uids possibly left by the previous process, starts the watchdog thread.
     * Not called in system-permission mode (the service lives in the app process).
     */
    private fun guardStart(pkg0: String?) {
        val pkg = pkg0 ?: "com.taocrypt.micmask"
        slog('I', "injection process started: pid=${Process.myPid()} uid=${Process.myUid()}")
        // callfail diagnostics: register this process (deleted on normal self-cleanup exit), stdout/stderr to file, uncaught Java exceptions to file
        checkModelDir("injection process start")
        InjectorGuard.markStart()
        slog('I', "injection process stdio: ${InjectorGuard.redirectStdio()}")
        installCrashHandler()
        if (!InjectorGuard.acquire(pkg) { lv, m -> slog(lv, m) }) {
            // A newer injection process already exists: this process has not registered any injection yet, just end it
            InjectorGuard.markCleanExit()
            Process.killProcess(Process.myPid())
        }
        // If the previous injection process vanished without self-cleanup (crash / killed), capture its shell-side logcat (background thread, does not slow startup)
        Thread({ runCatching { InjectorGuard.capturePrevious { lv, m -> slog(lv, m) } }.onFailure { slog('W', "failed to capture the previous injection process log: ${describe(it)}") } },
            "injector-postmortem").apply { isDaemon = true; start() }
        // If the previous injection process was SIGKILLed / crashed, the accessibility uid it registered stays in audioserver (AudioPolicy is unregistered by the system when the process dies, this is not).
        // Without a Context the system's accessibility service list cannot be read, so leave it alone (otherwise real accessibility services would be cleared too)
        if (pkg0 != null) runCatching { a11yBoost(false) }
        liftHeapLimit()
        Thread({ guardLoop(pkg) }, "injector-guard").apply { isDaemon = true; start() }
    }

    /**
     * callfail: uncaught Java exceptions in the injection process (Shizuku user service / autostart) are first written to a file (imported by the app later), then guardExit unregisters the injection and ends the process.
     * On the autostart path ShellMain has already installed a handler (it also calls guardExit), this one chains in front of it; native crashes (SIGSEGV etc.) never reach here, relying on capturing logcat at the next start.
     */
    private fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                InjectorGuard.writeJavaCrash(t.name, sw.toString())
                slog('E', "injection process uncaught exception (thread ${t.name})", e)
                System.err.println("MicMask injector uncaught in ${t.name}: $sw"); System.err.flush()
            }
            if (!guardExiting.get()) guardExit("uncaught exception (thread ${t.name}): ${describe(e)}")
            prev?.uncaughtException(t, e)
        }
    }

    /**
     * round7 N2: the injection process started by app_process inherits dalvik.vm.heapgrowthlimit (mostly 256 MB). On vivo V2425A, after importing several voices + a benchmark,
     * the Java heap hit its ceiling (target footprint 268435456 = growth limit), and PhaseLock / vocoder split / retrieval index / finally liveLoop all hit OOM and voice changing stopped.
     * Like a largeHeap app, lift the growth limit and raise the ceiling to dalvik.vm.heapsize (mostly 512 MB).
     */
    private fun liftHeapLimit() {
        val before = Runtime.getRuntime().maxMemory() shr 20
        val r = runCatching {
            hiddenApiOnce
            val vm = Class.forName("dalvik.system.VMRuntime")
            val rt = vm.getMethod("getRuntime").invoke(null)
            vm.getMethod("clearGrowthLimit").invoke(rt)
        }
        slog('I', "Java heap limit: ${before}MB → ${Runtime.getRuntime().maxMemory() shr 20}MB" + (r.exceptionOrNull()?.let { " (removing the growth limit failed: ${describe(it)})" } ?: " (growth limit removed)"))
    }

    /** Current Java heap usage (for logs): used / limit MB */
    private fun heapLine(): String = Runtime.getRuntime().let { "${(it.totalMemory() - it.freeMemory()) shr 20}/${it.maxMemory() shr 20}MB" }

    private fun guardLoop(pkg: String) {
        var frozenLogged = false
        var beatWarned = false
        var aliveLogged = false
        var maxIdle = 0L
        var lastTgtRecMs = android.os.SystemClock.elapsedRealtime()
        var lastRecPollMs = 0L
        while (!guardExiting.get()) {
            try { Thread.sleep(500) } catch (_: InterruptedException) { return }
            try {
                InjectorGuard.stopRequested()?.let { guardExit(it); return }
                val pid = guardAppPid
                if (pid < 0) continue   // the app has not registered yet (old app / just connected): only respond to stop requests
                if (pid > 0 && !InjectorGuard.appAlive(pid, pkg)) { appGone("the app process is gone (pid=$pid; one-tap cleanup, force stop or a crash)"); continue }
                val now = android.os.SystemClock.elapsedRealtime()
                val idle = now - lastBeatMs
                val armed = running || policy != null || shmActive
                if (idle < GUARD_BEAT_ARMED_MS) {
                    // round10 P0: the app resumed transactions (mostly unfrozen / back to foreground) -> log a line, to correlate 'how long it was frozen in the background'
                    if (aliveLogged || frozenLogged) slog('I', "watchdog: app resumed transactions (about ${maxIdle / 1000}s without transactions before), injection kept the whole time")
                    beatWarned = false; frozenLogged = false; aliveLogged = false; maxIdle = 0L; lastTgtRecMs = now; continue
                }
                maxIdle = idle
                val frozenWhy = if (pid > 0) InjectorGuard.appFrozenWhy(pid, guardAppUid) else null
                val frozen = frozenWhy != null
                if (frozen && !armed) {
                    if (!frozenLogged) { frozenLogged = true; slog('I', "watchdog: app has had no transactions for ${idle / 1000}s, but it is frozen by the system ($frozenWhy), not acting yet") }
                    continue
                }
                if (armed) {
                    // round10 P0 (alpha.19 regression fix): vivo / Xiaomi etc. freeze the whole app when it goes to the background (detection may not read it), the heartbeat stops but the process is still there.
                    // As long as the app process is still there (/proc visible and process name right) or the token binder is not dead, only log and keep injecting; if the app is really gone it is handled by appAlive / token death / stop request.
                    val tok = guardToken
                    val tokAlive = tok?.isBinderAlive == true
                    if (pid == 0 && tok == null) {
                        // round11: cannot see /proc and there is no token (old app / HELLO failed to read the token): cannot tell whether the app is alive, only log and do not withdraw;
                        // app exit is still handled by the stop request (an old app does not send a token, so there is no token-death callback)
                        if (!aliveLogged) {
                            aliveLogged = true
                            slog('W', "watchdog: while injecting, app has had no transactions for ${idle / 1000}s, the app process cannot be seen (/proc invisible) and there is no token, cannot confirm app state, only logging, injection continues")
                        }
                        continue
                    }
                    val appStillThere = pid > 0 || tokAlive
                    if (appStillThere) {
                        if (!aliveLogged) {
                            aliveLogged = true
                            slog('I', "watchdog: while injecting, app has had no transactions for ${idle / 1000}s, but the app process is still there (" +
                                (if (pid > 0) "pid=$pid" else "/proc not visible, token still alive") + "; freeze detection: " + (frozenWhy ?: "not detected, probably frozen in the background by the system") + "), injection continues")
                        }
                        if (now - lastRecPollMs >= 5000) { lastRecPollMs = now; if (runCatching { recCount() }.getOrDefault(0) > 0) lastTgtRecMs = now }
                        // Fallback: the app is alive but ignoring us for a long time (really hung) -- no transaction for >= 30 min and no target recording in the last 10 min, and not confirmed frozen.
                        // round11: only effective when /proc is visible (pid > 0); when /proc is invisible (hidepid, e.g. OPPO PKC110) only token death counts, and at the deadline only log
                        if (pid == 0 && !beatWarned && idle >= GUARD_BEAT_STUCK_MS && now - lastTgtRecMs >= GUARD_STUCK_NOREC_MS) {
                            beatWarned = true
                            slog('W', "watchdog: while injecting, app has had no transactions for ${idle / 1000}s and no target recording for ${(now - lastTgtRecMs) / 1000}s, but the app process cannot be seen and the token is intact, only logging, injection continues (the real mic is restored only on token break or stop request)")
                        }
                        if (pid > 0 && !frozen && !beatWarned && idle >= GUARD_BEAT_STUCK_MS && now - lastTgtRecMs >= GUARD_STUCK_NOREC_MS) {
                            beatWarned = true
                            slog('W', "watchdog: while injecting, app has had no transactions at all for ${idle / 1000}s and no target recording for ${(now - lastTgtRecMs) / 1000}s (app may be hung), withdrawing injection and restoring the real mic")
                            InjectorGuard.record("no transaction from the app for ${idle / 1000}s and no target recording for a long time (pid=$pid), injection removed")
                            guardCleanup("the app hasn't answered for a long time")
                        }
                        continue
                    }
                    if (!beatWarned) {
                        // Cannot see the app process and the token is broken (the death callback was missed): the app is gone, withdraw the injection
                        beatWarned = true
                        slog('W', "watchdog: while injecting, app has had no transactions at all for ${idle / 1000}s, the app process cannot be seen and the token is broken, withdrawing injection and restoring the real mic")
                        InjectorGuard.record("heartbeat timeout ${idle / 1000}s (app process not visible, token dead), injection removed")
                        appGone("the app token is dead")
                    }
                } else if (idle >= GUARD_BEAT_IDLE_MS) {
                    guardExit("idle and no transaction from the app for ${idle / 1000}s (orphaned injection process)"); return
                }
            } catch (t: Throwable) { slog('W', "watchdog exception: ${describe(t)}") }
        }
    }

    /** Unregister the injection, restore accessibility uid / Bluetooth communication device; when disarm is stuck (lock held), unregister the policy directly after 1.5 s */
    private fun guardCleanup(why: String) {
        runCatching { micGuard.down("injection process cleaning up") }
        runCatching { focusRestoreAll("injection process cleaning up ($why)") }
        runCatching { ppRelease("injection process cleaning up ($why)") }
        val t = Thread({ runCatching { disarm("guard: $why") } }, "guard-disarm").apply { isDaemon = true; start() }
        runCatching { t.join(1500) }
        if (t.isAlive) {
            slog('W', "watchdog: disarm did not finish in 1.5 s ($why), unregistering the injection policy directly")
            running = false
            runCatching { track?.stop() }; runCatching { track?.release() }
            runCatching { if (shmActive) { if (cable == null) ShmSink.close(); cable?.close(); cable = null; shmActive = false } }
            runCatching { unregister() }
        }
        runCatching { if (a11yOn) a11yBoost(false) }
        runCatching { btRestore("watchdog: $why") }
    }

    /** The app died while the voice was being changed, see [appGone] */
    @Volatile private var appLost = false

    /**
     * The app process died. If another app is recording the changed voice, keep it taken over and send silence ([holdSilence]) until it stops recording:
     * ending right away would hand it the real microphone in the middle of a call. A newly started app ends this process with a stop request.
     */
    fun appGone(why: String) {
        synchronized(guardExiting) {
            if (appLost) return
            appLost = !inApp && running && (phase == "LIVE" || phase == "HOLD") && recCount() > 0
        }
        if (!appLost) { guardExit(why); return }
        muted = true
        guardAppPid = -1   // guardLoop now only answers stop requests
        slog('W', "app process gone ($why) while an app is recording: sending silence until it stops")
        InjectorGuard.record("$why; an app is still recording, sending only silence until it stops")
        Thread({
            var quiet = 0
            while (running && quiet < 4) { Thread.sleep(500); quiet = if (recCount() == 0) quiet + 1 else 0 }
            guardExit("$why; the target has stopped recording")
        }, "guard-silent").start()
    }

    /**
     * The injection process cleans itself up and ends: unregister the AudioPolicy, restore, then SIGKILL itself (not via System.exit's atexit / static destructors, to avoid hanging in the ORT thread pool).
     * The app may already be gone, so the cleanup record is also written to a file ([InjectorGuard.LOG]), imported by the app on its next start / connection.
     */
    fun guardExit(why: String) {
        if (inApp) { runCatching { disarm("guard: $why") }; return }
        if (!guardExiting.compareAndSet(false, true)) return
        val armed = running || policy != null || shmActive
        slog('W', "injection process self-cleaning and exiting: pid=${Process.myPid()} reason=$why injecting=$armed")
        InjectorGuard.record("cleaning up and leaving: $why; injecting before leaving=$armed")
        guardCleanup(why)
        runCatching { engine?.stop() }
        // mtknpu5: being ended here (app closed / swiped away) while a Dimensity / Snapdragon NPU model is compiled doesn't count as a compiler crash
        runCatching { com.taocrypt.micmask.MtkVocoder.clearRunningMarks("injection process cleaning itself up: $why") }
        InjectorGuard.record("injection unregistered and restored, ending the process")
        InjectorGuard.markCleanExit()
        System.out.flush()
        Process.killProcess(Process.myPid())
    }

    private fun slog(level: Char, msg: String, t: Throwable? = null) {
        if (lockHolder === Thread.currentThread()) lockProgressNs = System.nanoTime()   // round7 R1: a log from the lock-holding thread = progress
        when (level) { 'E' -> Log.e(TAG, msg, t); 'W' -> Log.w(TAG, msg, t); else -> Log.i(TAG, msg) }
        val line = synchronized(logFmt) { logFmt.format(java.util.Date()) } + " $level [shell/${Thread.currentThread().name}] " + msg +
            (if (t != null) "\n" + Log.getStackTraceString(t) else "")
        synchronized(logRing) {
            logRing.addLast(++logSeq to line)
            while (logRing.size > 2000) logRing.removeFirst()
        }
    }


    private fun logSince(since: Long): Pair<Long, Array<String>> = synchronized(logRing) {
        val out = logRing.filter { it.first > since }.take(500)
        (out.lastOrNull()?.first ?: maxOf(since, logSeq - logRing.size)) to out.map { it.second }.toTypedArray()
    }

    // ------------------------------------------------------------ in-shell inference (unaffected by app background freezing / throttling)

    /** shell process: /data/local/tmp/micmask-models; system-permission mode (app process) cannot write there, so use the app's no_backup directory instead */
    private val MODEL_DIR: String get() =
        if (inApp && ctx != null) java.io.File(ctx.noBackupFilesDir, "injector-models").absolutePath else "/data/local/tmp/micmask-models"
    // ---- round5: self-check of the model folder (12-10, vivo V2307A: the folder couldn't be created, and ENOENT appeared only when models were sent)
    @Volatile private var modelDirErr: String? = null

    /** lstat: what the path is, plus the symlink target / the name of the error */
    private fun pathKind(p: String): Pair<ModelDirDiag.Kind, String?> = try {
        val m = android.system.Os.lstat(p).st_mode
        when {
            android.system.OsConstants.S_ISDIR(m) -> ModelDirDiag.Kind.DIR to null
            android.system.OsConstants.S_ISLNK(m) -> {
                val t = runCatching { android.system.Os.readlink(p) }.getOrNull()
                (if (java.io.File(p).exists()) ModelDirDiag.Kind.LINK_OK else ModelDirDiag.Kind.LINK_DANGLING) to t
            }
            android.system.OsConstants.S_ISREG(m) -> ModelDirDiag.Kind.FILE to null
            else -> ModelDirDiag.Kind.OTHER to null
        }
    } catch (e: android.system.ErrnoException) {
        if (e.errno == android.system.OsConstants.ENOENT) ModelDirDiag.Kind.MISSING to null
        else ModelDirDiag.Kind.UNKNOWN to (android.system.OsConstants.errnoName(e.errno) ?: "errno ${e.errno}")
    }

    private fun errnoOf(t: Throwable): String = (generateSequence(t) { it.cause }.firstOrNull { it is android.system.ErrnoException } as? android.system.ErrnoException)
        ?.let { android.system.OsConstants.errnoName(it.errno) ?: "errno ${it.errno}" } ?: "${t.javaClass.simpleName}: ${t.message}"

    /** Whether a file can really be created in the folder (canWrite isn't reliable for shell, so try it) */
    private fun dirWritable(p: String): String? = try {
        val f = java.io.File(p, ".mm_wtest_${Process.myPid()}")
        java.io.FileOutputStream(f).use { it.write(1) }; f.delete(); null
    } catch (t: Throwable) { errnoOf(t) }

    /**
     * Checks / repairs shell's model folder: creates it if missing; deletes and recreates a broken symlink or a regular file; if it can't be created / written, returns an explanation with errno and the kind of path (also logged).
     * Not checked in system-privilege mode (no_backup folder of the app process). The result is kept in [modelDirErr] and reported to the app as mdir= in the status.
     */
    private fun checkModelDir(why: String): String? {
        if (inApp) return null
        val path = MODEL_DIR
        val (k, link) = pathKind(path)
        val parent = pathKind("/data/local/tmp").first
        val wErr = if (k == ModelDirDiag.Kind.DIR || k == ModelDirDiag.Kind.LINK_OK) dirWritable(path) else null
        var err: String? = null
        when (ModelDirDiag.action(k, wErr == null)) {
            ModelDirDiag.Action.OK -> {}
            ModelDirDiag.Action.FAIL -> err = ModelDirDiag.detail(path, k, parent, wErr ?: link, Process.myUid(), if (k == ModelDirDiag.Kind.LINK_OK) link else null)
            else -> {
                val remove = ModelDirDiag.action(k, false) == ModelDirDiag.Action.REMOVE_AND_MKDIR
                val e = runCatching {
                    if (remove) android.system.Os.remove(path)
                    android.system.Os.mkdir(path, "771".toInt(8))
                }.exceptionOrNull()?.let { errnoOf(it) } ?: dirWritable(path)
                if (e == null) slog('I', "model folder: $path ${ModelDirDiag.kindName(k)}${link?.let { " → $it" } ?: ""}, ${if (remove) "deleted and " else ""}created again ($why)")
                else err = ModelDirDiag.detail(path, k, parent, e, Process.myUid(), link)
            }
        }
        if (err != null) slog('E', "model folder not usable ($why): $err")
        else if (modelDirErr != null) slog('I', "model folder usable again ($why)")
        modelDirErr = err
        return err
    }

    @Volatile private var speech: com.taocrypt.micmask.speech.SpeechChanger? = null
    @Volatile private var pendingSpeech: com.taocrypt.micmask.speech.SpeechChanger? = null
    private val speechDir get() = java.io.File(MODEL_DIR, "speech")
    /** Words to bleep out, set by TX_SPEECH op 4; the live loop makes the bleeper at its start and when they change */
    @Volatile private var bleepWords = emptyList<String>(); @Volatile private var bleepTone = false; @Volatile private var bleepSounds = false; @Volatile private var bleepNew = true
    @Volatile private var bleeper: com.taocrypt.micmask.speech.Bleeper? = null
    private fun renewBleeper() {
        bleepNew = false; val words = bleepWords; val sounds = bleepSounds; bleeper?.stop()
        bleeper = if (words.isEmpty() && !sounds) null else com.taocrypt.micmask.speech.Bleeper(bleepTone, { lv, m -> slog(lv, m) }) { com.taocrypt.micmask.speech.WordEar.open(speechDir, words, sounds) }
    }

    /** Set by TX_ALARM; made anew by the live loop like the bleeper */
    @Volatile private var alarmMode = 0; @Volatile private var alarmKinds = emptySet<com.taocrypt.micmask.speech.Telltale>(); @Volatile private var alarmNew = true
    @Volatile private var alarm: com.taocrypt.micmask.speech.SoundAlarm? = null
    private fun renewAlarm() {
        alarmNew = false; alarm?.stop()
        alarm = if (alarmMode == 0 || alarmKinds.isEmpty()) null else com.taocrypt.micmask.speech.SoundAlarm(alarmMode == 2, alarmKinds, { lv, m -> slog(lv, m) }) { com.taocrypt.micmask.speech.CedTagger(java.io.File(speechDir, "tag")) }
    }

    private fun speechCommand(data: Parcel): String? = when (data.readInt()) {
        1 -> {
            val n = data.readInt().coerceIn(0, 256)
            var copied = 0
            repeat(n) {
                val rel = data.readString().orEmpty(); val pfd = data.readFileDescriptor()
                pfd?.use { p ->
                    require(com.taocrypt.micmask.speech.SpeechModels.safeRel(rel)) { "bad path" }
                    val dst = java.io.File(speechDir, rel)
                    val size = p.statSize
                    val ch = FileInputStream(p.fileDescriptor).channel
                    val same = dst.length() == size && sampleCrc(ch, size) == java.io.RandomAccessFile(dst, "r").use { sampleCrc(it.channel, size) }
                    if (!same) {
                        dst.parentFile?.mkdirs()
                        val tmp = java.io.File(dst.parentFile, dst.name + ".part")
                        FileInputStream(p.fileDescriptor).use { i -> java.io.FileOutputStream(tmp).use { o -> i.channel.position(0); i.copyTo(o, 1 shl 20) } }
                        if (!tmp.renameTo(dst)) throw java.io.IOException("rename ${dst.name}")
                        copied++
                    }
                }
            }
            if (copied > 0) slog('I', "speech: copied $copied of $n model files")
            null
        }
        2 -> {
            val json = data.readString().orEmpty()
            fun build() = com.taocrypt.micmask.speech.SpeechChanger(speechDir, json) { lv, m -> slog(lv, m) }
            val live = speech
            if (live != null) {
                // a speech session is running: change it in place, never switch it off (the basic path would pass the real mic)
                if (json.isNotEmpty()) speech = if (live.sameModels(json)) live.also { it.update(json) } else { live.stop(); build() }
            } else {
                // before a session: loads now, installed by the next TX_LIVE_START
                val p = pendingSpeech
                pendingSpeech = when { json.isEmpty() -> { p?.stop(); null }; p != null && p.sameModels(json) -> p.also { it.update(json) }; else -> { p?.stop(); build() } }
            }
            null
        }
        3 -> { speech?.say(data.readString().orEmpty()); null }
        4 -> { bleepWords = data.readString().orEmpty().split('\n').filter { it.isNotEmpty() }; bleepTone = data.readInt() == 1; bleepSounds = data.readInt() == 1; bleepNew = true
            slog('I', "bleeping: ${bleepWords.size} words, sounds=$bleepSounds"); null }   // how many, never which
        else -> "unknown op"
    }

    /** Sampled fingerprint: read 64KB each at 1/4, 1/2, 3/4 and the end and compute CRC32 (without moving the stream position), to tell apart different models of the same size */
    private fun sampleCrc(ch: java.nio.channels.FileChannel, size: Long): Long {
        val crc = java.util.zip.CRC32(); val buf = java.nio.ByteBuffer.allocate(64 * 1024)
        for (pos in longArrayOf(size / 4, size / 2, size * 3 / 4, maxOf(0L, size - buf.capacity()))) {
            buf.clear(); var p = pos
            while (buf.hasRemaining()) { val k = ch.read(buf, p); if (k <= 0) break; p += k }
            buf.flip(); crc.update(buf)
        }
        return crc.value
    }
    private val loadedNames = HashSet<String>()
    /** The synthesizer file changed; dropSynth is needed before the next inference start */
    @Volatile private var synthDirty = false
    private val engineLock = Any()
    private val startSeq = AtomicLong()
    private val calibrationEpoch = AtomicLong()
    @Volatile private var rebuildEngine = false
    @Volatile private var profileKey: String? = null
    @Volatile private var rejectedKey: String? = null
    @Volatile private var safeKey: String? = null
    // ---- round7 R1 fallback: engineLock hold monitor. Held longer than [ENGINE_STUCK_MS] and the holding thread made no progress (log / load progress) during that time
    // -> record the call stacks of engine-* etc. threads, mark 'inference load stuck' (status stuck=1), the app restarts the injection process accordingly; if the app does not handle it within 15 s (old app), self-clean and exit
    @Volatile private var lockHolder: Thread? = null
    @Volatile private var lockTag = ""
    @Volatile private var lockSinceNs = 0L
    @Volatile private var lockProgressNs = 0L
    @Volatile private var engineStuck = false
    @Volatile private var engineStuckNs = 0L
    @Volatile private var lockWatch: Thread? = null
    private val ENGINE_STUCK_MS = 30_000L

    /** Take engineLock and run [body], registering the holding thread / start time for the stuck monitor */
    private inline fun <T> withEngineLock(tag: String, body: () -> T): T = synchronized(engineLock) {
        val now = System.nanoTime()
        lockHolder = Thread.currentThread(); lockTag = tag; lockSinceNs = now; lockProgressNs = now
        ensureLockWatch()
        try { body() } finally { lockSinceNs = 0L; lockHolder = null; lockTag = "" }
    }

    private fun engineProgress() { if (lockHolder === Thread.currentThread()) lockProgressNs = System.nanoTime() }

    private fun ensureLockWatch() {
        if (lockWatch?.isAlive == true) return
        lockWatch = Thread({
            while (true) {
                try { Thread.sleep(1000) } catch (_: InterruptedException) { return@Thread }
                runCatching { lockWatchTick() }
            }
        }, "engine-lock-watch").apply { isDaemon = true; start() }
    }

    private fun lockWatchTick() {
        val since = lockSinceNs
        val now = System.nanoTime()
        if (engineStuck) {
            // Already marked: the app did not restart within 15 s (old app / app frozen) -> this process cleans itself up and exits, and the next voice changing start spawns a new injection process
            if (!inApp && now - engineStuckNs > 15_000_000_000L) guardExit("loading the inference is stuck and the app did not restart the injection process within 15 s")
            return
        }
        if (since == 0L) return
        val held = (now - since) / 1_000_000; val idle = (now - lockProgressNs) / 1_000_000
        if (held < ENGINE_STUCK_MS || idle < ENGINE_STUCK_MS) return
        engineStuck = true; engineStuckNs = now
        val h = lockHolder
        val sb = StringBuilder()
        runCatching {
            Thread.getAllStackTraces().entries.filter { (t, _) -> t === h || t.name.startsWith("engine-") || t.name == "micmask-inject-pcm" || t.name.contains("live") }
                .take(10).forEach { (t, st) -> sb.append("\n--- ${t.name} (${t.state})${if (t === h) " ← holds the lock" else ""}"); st.take(28).forEach { sb.append("\n    at ").append(it) } }
        }
        slog('E', "inference load stuck: engineLock held by ${h?.name ?: "?"} ($lockTag) for ${held / 1000}s, no progress for ${idle / 1000}s, heap ${heapLine()}; marked as stuck, asking the app to restart the injection process. Call stacks: $sb")
        engineState = "失败：推理加载卡住（${held / 1000}s），正在重启注入服务"
        // The app often can't fetch the error line above in time, so the clean-up record keeps a short stack too (thread holding the lock + live-feat / live-syn)
        val brief = runCatching {
            Thread.getAllStackTraces().entries.filter { (t, _) -> t === h || t.name == "live-feat" || t.name == "live-syn" || t.name == "live-f0swap" }
                .take(4).joinToString(" | ") { (t, st) -> "${t.name}(${t.state}): " + com.taocrypt.micmask.ReleaseWait.top(st.map { f -> "${f.className.substringAfterLast('.')}.${f.methodName}" }, 6) }
        }.getOrDefault("")
        InjectorGuard.record("loading the inference is stuck for ${held / 1000}s ($lockTag), marked as stuck" + if (brief.isNotEmpty()) "; stack: $brief" else "")
    }

    /**
     * Keeps only the synthesizer folders of the 8 most recently used voices (with their .ortcache) and removes the synthesizers that old versions put directly into the root folder;
     * then goes through all s_* folders and caches and removes files with the old standard name atri48_stream_* (renamed in 2.1.4-alpha.9, see [com.taocrypt.micmask.SynthNames.pruneLegacy]:
     * caches are deleted, old-named models of other voices are renamed and kept; files in use aren't touched; can be repeated, and once all is clean it finds 0 and logs nothing). Called after each transfer of models.
     */
    private fun pruneSynthDirs() = runCatching {
        val root = java.io.File(MODEL_DIR)
        val inUse = models.values.map { it.parentFile?.absolutePath }.toSet()
        root.listFiles()?.filter { it.isFile && it.name.contains("_stream") }?.forEach { it.delete() }
        root.listFiles()?.filter { it.isDirectory && it.name.startsWith("s_") && it.absolutePath !in inUse }
            ?.sortedByDescending { it.lastModified() }?.drop(7)?.forEach { it.deleteRecursively(); slog('I', "cleaning old voice cache ${it.name}") }
        java.io.File(root, ".ortcache").listFiles()?.filter { it.name.contains("_stream") }?.forEach { it.delete() }
        val r = com.taocrypt.micmask.SynthNames.pruneLegacy(root, models.values.mapTo(HashSet()) { it.absolutePath })
        if (r.files > 0 || r.renamed > 0) slog('I', "cleaning up synthesizers with old names: deleted ${r.files} atri48_stream_* files / caches, freed ${"%.1f".format(java.util.Locale.ROOT, r.bytes / 1048576.0)} MB; ${r.renamed} old-named models of other voices renamed and kept")
    }.onFailure { slog('W', "cleaning up the synthesizer folder failed: ${describe(it)}") }
    private val models = java.util.concurrent.ConcurrentHashMap<String, java.io.File>()
    @Volatile private var engine: com.taocrypt.micmask.LiveRvc? = null
    @Volatile private var engineState = ""
    /** +1 each time the engine really starts running (models loaded, inference started); the app uses it to tell whether 'switch voice' has taken effect */
    @Volatile private var engGen = 0

    @Volatile private var tuneTier = 0
    @Volatile private var tuneGate = com.taocrypt.micmask.LiveRvc.GATE_DB
    @Volatile private var tuneFeat = com.taocrypt.micmask.LiveRvc.FEAT_THREADS
    @Volatile private var tuneSyn = com.taocrypt.micmask.LiveRvc.SYN_THREADS
    @Volatile private var tunePin = true
    /** ADPF target: true = block length x 60% (default, rt-overload), false = whole block; not part of the benchmark config identity, takes effect immediately */
    @Volatile private var tuneAdpf = CpuPin.mediaTek
    /**
     * alpha.31 scheduling diagnostics ([com.taocrypt.micmask.RvcSched], one int at the end of the tune Parcel): scheduling mode (auto / version 27 / PR #3),
     * input backlog handling (off / 1.5 blocks / 3 blocks), NPU overload fallback to NEON. Old apps do not send it -> auto + platform default
     */
    @Volatile private var tuneSchedMode = com.taocrypt.micmask.RvcSched.AUTO
    /** 2.1.4-alpha.2 B2: the Bluetooth mic holds the call link only while the target is recording (one int after the tune Parcel scheduling diagnostics; old apps do not send it -> off = hold all the time, behaviour as before) */
    @Volatile private var tuneBtLazy = false
    @Volatile private var tuneBacklog = com.taocrypt.micmask.RvcSched.defaultBacklog(CpuPin.mediaTek)
    @Volatile private var tuneNpuGrey = com.taocrypt.micmask.RvcSched.defaultNpuGrey(CpuPin.mediaTek)
    /** Scheduling actually in effect: true = PR #3 scheduling, false = version 27 scheduling */
    private val schedPr3 get() = com.taocrypt.micmask.RvcSched.usePr3(tuneSchedMode, CpuPin.mediaTek)
    @Volatile private var tuneIdx = 0.3f
    /** Silent-segment protection (RVC protect, 0..0.5, 0.5 = off); appended after call takeover (old apps do not send it -> 0.33); takes effect immediately */
    @Volatile private var tuneProtect = 0.33f
    /** Vocoder 0=auto 1=ORT whole graph 2=NEON fp16 (old apps do not send it -> auto) */
    @Volatile private var tuneVoc = 0
    @Volatile private var tuneRms = 0f
    @Volatile private var tuneFormant = 0f
    /** Formant algorithm 0 = PSOLA 1 = envelope (experimental); appended after on-demand holding (old apps do not send it -> PSOLA); takes effect immediately */
    @Volatile private var tuneFormantAlgo = 0
    /** First-sentence buffer protection (PR #9, experimental): appended after the formant algorithm (old apps do not send it -> off); only effective on Snapdragon, takes effect immediately */
    @Volatile private var tuneFirstSpeechGuard = false
    /** MeanVC2 high-frequency restoration switch / engine (0 off, 1 automatic, 2 LavaSR, 3 NovaSR, -1 = not sent by an old app), appended after the first-sentence buffer guard; a change while running goes to MeanVc2Live at once and applies with the next block */
    @Volatile private var tuneBwe = -1
    @Volatile private var tuneMv2Steps = 0
    private val firstSpeechGuardOn get() = CpuPin.qualcomm && tuneFirstSpeechGuard
    @Volatile private var tunePl = false
    @Volatile private var tuneDnIn = false
    /** Input denoise algorithm (LiveRvc.DN_GTCRN / DN_LIGHT) and the GTCRN keep-original ratio, decoded from the same int in the tune package (MicInjector.dnInCode) */
    @Volatile private var tuneDnAlgo = com.taocrypt.micmask.LiveRvc.DN_GTCRN
    @Volatile private var tuneDnDry = com.taocrypt.micmask.LiveRvc.DN_DRY_DEFAULT
    @Volatile private var tuneDnOut = false
    /** Input microphone 0=auto 1=body mic 2=headset mic 3=Bluetooth headset (phone15; old apps do not send it -> auto); takes effect when voice changing starts, re-selected every 1 s during voice changing */
    @Volatile private var tuneMic = 0
    /** Voiceprint gate: switch, threshold, enrolled voiceprint embedding (old apps do not send it -> off); takes effect immediately */
    @Volatile private var tuneVpOn = false
    @Volatile private var tuneVpThr = com.taocrypt.micmask.SpeakerGate.DEFAULT_THR
    @Volatile private var tuneVpEmb: FloatArray? = null
    /** Software echo cancellation (WebRTC AEC3) 0=off 1=on (old apps do not send it -> off); follows the voiceprint gate fields, takes effect immediately during voice changing */
    @Volatile private var tuneAec = 0
    /** Voiceprint focus (Alkove) 0=off 1=on (old apps do not send it -> off); follows aecMode, takes effect immediately during voice changing. Mutually exclusive with the voiceprint gate: when focus is on the gate does not apply */
    @Volatile private var tuneFocus = 0
    /** Switch for automatically re-taking-over during calls (cyclePolicy), default on (old apps do not send it -> on) */
    @Volatile private var tuneCallRecycle = true
    /** Voiceprint focus: shell-side processor (model in MODEL_DIR, voiceprint persisted to MODEL_DIR/alkove/voiceprint.json), kept across engine rebuilds */
    private val focus by lazy { com.taocrypt.micmask.AlkoveFocus(java.io.File(MODEL_DIR)) }
    /** The same focus for the modes without an AI engine (the engine calls it itself, LiveRvc.pumpLoop); audio thread only */
    private val focusFeed = FocusFeed(SR * 30 / 1000) { focus.process(it) }
    /** Input device id specified for the current recording (-1 = none specified) */
    @Volatile private var curMicId = -1
    /** Pick the device by the 'input microphone' setting: 1=body mic 2=headset mic (falls back to body mic if not plugged in) 0=auto, a USB/wired headset mic takes priority */
    private fun pickMic(warn: Boolean): android.media.AudioDeviceInfo? {
        val mics = am?.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS) ?: return null
        val head = mics.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET }
        val builtin = mics.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }
        if (cable != null) return builtin   // a "headset microphone" would be the cable itself
        if (warn && tuneMic == 2 && head == null) slog('W', "input microphone set to headset mic, but no USB/wired headset mic found → using body mic")
        // phone15: Bluetooth headset (SCO / LE Audio). If not connected, fall back to 'auto' (wired/USB headset mic first, otherwise body mic); 'auto' never actively picks Bluetooth (behaviour unchanged)
        // round11 P0: in this voice-changing session the Bluetooth headset mic was judged all-zero and fell back -> pick as 'auto'
        // 2.1.4-alpha.2 B2: with on-demand holding, after the target stops recording (btParked) and while the link is being rebuilt (btPendingNs) pick as 'auto', the body mic fills in
        val btHold = btParked || btPendingNs != 0L
        val bt = if (tuneMic == 3 && !btFellBack && !btHold) mics.firstOrNull { it.type in BT_IN_TYPES } else null
        if (warn && tuneMic == 3 && btFellBack) slog('W', "input microphone set to Bluetooth headset, but in this voice-changing session the Bluetooth headset mic only recorded all zeros, fell back to auto")
        else if (warn && tuneMic == 3 && btHold) slog('I', "input microphone set to Bluetooth headset, on-demand holding: ${if (btParked) "target is not recording, Bluetooth call link released" else "call link being established"}, using auto for now")
        else if (warn && tuneMic == 3 && bt == null) slog('W', "input microphone set to Bluetooth headset, but no Bluetooth headset mic (SCO/LE) found → falling back to auto")
        return when (tuneMic) { 1 -> builtin ?: head; 3 -> bt ?: head ?: builtin; else -> head ?: builtin }
    }
    /** round11 P0: in this voice-changing session the Bluetooth headset mic was still all-zero after a rebuild -> fall back to auto (cleared when voice changing starts / the 'input microphone' setting changes) */
    @Volatile private var btFellBack = false
    /** Whether the input device specified for the current recording is a Bluetooth headset mic */
    @Volatile private var curMicBt = false
    /** 2.1.4-alpha.2 B2: on-demand holding -- the call link is released after the target stops recording for >= 3 s (recording falls back to auto); start point of the link rebuild after the target opens the mic (0 = not rebuilding) */
    @Volatile private var btParked = false
    @Volatile private var btPendingNs = 0L
    /** TYPE_BLUETOOTH_SCO(7)、TYPE_BLE_HEADSET(26，API 31) */
    private val BT_IN_TYPES = setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26)
    /** Communication device / SCO we opened for Bluetooth input (restored on stop); only modified in the shell's liveLoop thread and the watchdog thread */
    @Volatile private var btCommSet = false
    @Volatile private var btScoStarted = false
    /**
     * Open the Bluetooth headset's call link (SCO / LE Audio recording only has sound after the communication link is established):
     * API 31+ uses setCommunicationDevice(Bluetooth SCO / BLE headset), older versions startBluetoothSco + setBluetoothScoOn. Returns whether it is ready / initiated.
     */
    private fun btEnable(): Boolean = runCatching {
        val m = am ?: return false
        if (Build.VERSION.SDK_INT >= 31) {
            val dev = m.availableCommunicationDevices.firstOrNull { it.type in BT_IN_TYPES } ?: run { slog('W', "Bluetooth headset: no available communication device (SCO/LE)"); return false }
            if (m.communicationDevice?.id == dev.id) { slog('I', "Bluetooth headset: communication device is already ${dev.type}/${dev.productName}"); return true }
            val ok = m.setCommunicationDevice(dev)
            if (ok) btCommSet = true
            slog(if (ok) 'I' else 'W', "Bluetooth headset: setCommunicationDevice(${dev.type}/${dev.productName}) → $ok")
            ok
        } else {
            @Suppress("DEPRECATION") run { m.startBluetoothSco(); m.isBluetoothScoOn = true }
            btScoStarted = true
            slog('I', "Bluetooth headset: startBluetoothSco (old system)")
            true
        }
    }.getOrElse { slog('W', "Bluetooth headset: failed to open the call link ${describe(it)}"); false }
    /** Restore: only withdraw what we opened ourselves */
    private fun btRestore(why: String) {
        val m = am ?: return
        if (btCommSet) { runCatching { if (Build.VERSION.SDK_INT >= 31) m.clearCommunicationDevice() }; btCommSet = false; slog('I', "Bluetooth headset: communication device restored ($why)") }
        if (btScoStarted) { @Suppress("DEPRECATION") runCatching { m.isBluetoothScoOn = false; m.stopBluetoothSco() }; btScoStarted = false; slog('I', "Bluetooth headset: SCO stopped ($why)") }
    }
    /** Log the actual recording device and sample rate (SCO devices are often 16k/8k; AudioRecord is built at 48k and the system RecordThread resamples to the pipeline rate) */
    private fun logRoute(r: android.media.AudioRecord, tag: String) = runCatching {
        val rd = r.routedDevice
        val rates = rd?.sampleRates?.takeIf { it.isNotEmpty() }?.joinToString("/") ?: "any"
        val warn = r.sampleRate != SR
        slog(if (warn) 'W' else 'I', "$tag actual input ${rd?.type}/${rd?.productName}(id ${rd?.id}, device sample rates $rates) recording sample rate ${r.sampleRate}" +
            (if (warn) " (≠ pipeline $SR, needs resampling!)" else " (= pipeline $SR, the system resamples for devices with a lower rate)"))
    }
    /** Read the advanced parameters and apply them to the existing engine; returns whether a reload is needed */
    private fun readTune(d: android.os.Parcel): Boolean {
        val previousSettings = calibrationSettings()
        val previousPin = tunePin
        val previousPr3 = schedPr3
        tuneTier = d.readInt(); tuneGate = d.readFloat(); tuneFeat = d.readInt(); tuneSyn = d.readInt()
        if (d.dataAvail() >= 4) tunePin = d.readInt() != 0
        if (d.dataAvail() >= 4) tuneIdx = d.readFloat()
        if (d.dataAvail() >= 4) tuneVoc = d.readInt()
        if (d.dataAvail() >= 4) tuneRms = d.readFloat()
        if (d.dataAvail() >= 4) tuneFormant = d.readFloat()
        if (d.dataAvail() >= 4) tunePl = d.readInt() != 0
        if (d.dataAvail() >= 4) { val c = d.readInt(); tuneDnIn = c != 0
            tuneDnAlgo = if (c >= 2) com.taocrypt.micmask.LiveRvc.DN_GTCRN else com.taocrypt.micmask.LiveRvc.DN_LIGHT
            tuneDnDry = if (c >= 2) (c - 2).coerceIn(0, 100) / 100f else com.taocrypt.micmask.LiveRvc.DN_DRY_DEFAULT }
        if (d.dataAvail() >= 4) tuneDnOut = d.readInt() != 0
        if (d.dataAvail() >= 4) { val m = d.readInt().coerceIn(0, 3); if (m != tuneMic) btFellBack = false; tuneMic = m }
        if (d.dataAvail() >= 12) {
            tuneVpOn = d.readInt() != 0; tuneVpThr = d.readFloat()
            val n = d.readInt()
            tuneVpEmb = if (n in 1..1024 && d.dataAvail() >= n * 4) FloatArray(n) { d.readFloat() } else null
            // Software echo cancellation: appended after the voiceprint gate (only read on once the voiceprint section is completely read, to avoid misalignment)
            if ((n == 0 || tuneVpEmb != null) && d.dataAvail() >= 4) {
                val a = d.readInt().coerceIn(0, 1)
                if (a != tuneAec) slog('I', "software echo cancellation (AEC3) → ${if (a != 0) "on" else "off"}")
                tuneAec = a
                // Voiceprint focus (Alkove): appended after aecMode
                if (d.dataAvail() >= 4) {
                    tuneFocus = d.readInt().coerceIn(0, 1)
                    val json = if (d.dataAvail() >= 4) d.readString() else null
                    focus.configure(tuneFocus != 0, json, updatePrint = true)
                    slog('I', "voiceprint focus parameters: ${if (tuneFocus != 0) "on" else "off"} voiceprint=${if (json.isNullOrEmpty()) "not enrolled" else "${json.length} bytes"} model=${
                        if (com.taocrypt.micmask.AlkoveStore.FILES.all { java.io.File(MODEL_DIR, it).isFile }) "delivered" else "not delivered"}" +
                        if (tuneFocus != 0 && tuneVpOn) "(mutually exclusive with the voiceprint gate: the gate does not apply this time)" else "")
                    // Auto re-take-over during calls: appended after voiceprint focus (old apps do not send it -> on)
                    if (d.dataAvail() >= 4) {
                        val cr = d.readInt() != 0
                        if (cr != tuneCallRecycle) slog('I', "call takeover → ${if (cr) "on" else "off"}")
                        tuneCallRecycle = cr
                        // Silent-segment protection (2.1.1-alpha.27): appended after call takeover
                        if (d.dataAvail() >= 4) tuneProtect = d.readFloat().let { if (it.isNaN()) 0.33f else it.coerceIn(0f, 0.5f) }
                        // ADPF target (rt-overload): appended after silent-segment protection (old apps do not send it -> default 60%)
                        if (d.dataAvail() >= 4) tuneAdpf = d.readInt() != 0
                        // alpha.31 scheduling diagnostics: appended after ADPF (old apps do not send it -> auto + platform default)
                        if (d.dataAvail() >= 4) com.taocrypt.micmask.RvcSched.unpack(d.readInt())?.let { (m, b, g) ->
                            tuneSchedMode = m; tuneBacklog = b; tuneNpuGrey = g
                        }
                        // 2.1.4-alpha.2: on-demand holding, appended after scheduling diagnostics (old apps do not send it -> off)
                        if (d.dataAvail() >= 4) {
                            val bl = d.readInt() != 0
                            if (bl != tuneBtLazy) slog('I', "on-demand holding → ${if (bl) "on" else "off"}")
                            tuneBtLazy = bl
                            // Formant algorithm: appended after on-demand holding (old apps do not send it -> PSOLA)
                            if (d.dataAvail() >= 4) {
                                val fa = d.readInt().coerceIn(0, 1)
                                if (fa != tuneFormantAlgo) slog('I', "formant algorithm → ${com.taocrypt.micmask.LiveRvc.formantAlgoLabel(fa)}")
                                tuneFormantAlgo = fa
                                // First-sentence buffer protection (PR #9, experimental): appended after the formant algorithm (old apps do not send it -> off)
                                val fg = d.dataAvail() >= 4 && d.readInt() != 0
                                if (fg != tuneFirstSpeechGuard) slog('I', "first-phrase buffer guard → ${if (fg) "on" else "off"}${if (fg && !CpuPin.qualcomm) "(not Snapdragon, not in effect)" else ""}")
                                tuneFirstSpeechGuard = fg
                                // MeanVC2 high-frequency restoration switch / engine: appended after the first-sentence buffer guard (an old app doesn't send it → -1, "automatic" according to the model files received)
                                if (d.dataAvail() >= 4) {
                                    val bm = d.readInt().coerceIn(-1, 3)
                                    if (bm != tuneBwe) slog('I', "high-frequency restoration → ${com.taocrypt.micmask.LiveRvc.bweModeLabel(bm)}${if (engine?.mv2Active == true) " (voice changing is on, switches with the next block)" else ""}")
                                    tuneBwe = bm
                                }
                                // Refinement steps of cloned voices: appended last
                                if (d.dataAvail() >= 4) tuneMv2Steps = d.readInt().coerceIn(0, com.taocrypt.micmask.Mv2Steps.MAX)
                            }
                        }
                    }
                }
            }
            slog('I', "voiceprint gate parameters: ${if (tuneVpOn) "on" else "off"} pass threshold=$tuneVpThr block threshold=${"%.2f".format(com.taocrypt.micmask.VpDecision.thresholds(tuneVpThr).second)} voiceprint=${tuneVpEmb?.size ?: 0} dims model=${if (models.containsKey(com.taocrypt.micmask.SpeakerEmbedder.MODEL)) "delivered" else "not delivered"}")
        }
        engine?.voiceprint(vpEffective(), tuneVpThr, tuneVpEmb)
        val plChanged = engine?.let { it.phaseLock != tunePl } ?: false
        engine?.let { it.rmsFollow = tuneRms; it.formant = tuneFormant; it.formantAlgo = tuneFormantAlgo; it.phaseLock = tunePl; it.denoiseIn = tuneDnIn; it.denoiseAlgo = tuneDnAlgo; it.denoiseDry = tuneDnDry; it.denoiseOut = tuneDnOut; it.protectFirstSpeech = firstSpeechGuardOn; it.bweMode = tuneBwe; it.mv2Steps = tuneMv2Steps }
        slog('I', "voice parameters: loudness follow=$tuneRms formant=$tuneFormant formant algorithm=${com.taocrypt.micmask.LiveRvc.formantAlgoLabel(tuneFormantAlgo)} phase lock=$tunePl input denoise=${if (!tuneDnIn) "off" else com.taocrypt.micmask.LiveRvc.denoiseLabel(tuneDnAlgo, tuneDnDry)} output denoise=$tuneDnOut post effects=${postFxLabel(fxPostSrc)}" +
            if (CpuPin.qualcomm) " first-phrase buffer guard=${if (tuneFirstSpeechGuard) "on" else "off"}" else "")
        engine?.indexRate = tuneIdx; engine?.protect = tuneProtect; engine?.adpfTight = tuneAdpf
        engine?.backlogMode = tuneBacklog; engine?.npuGreyNeon = tuneNpuGrey
        // The vocoder only looks at the low 2 bits (4 = HuBERT NPU, 8 = pitch FCPE, 16 = NEON merged compute)
        slog('I', "advanced settings: tier=${listOf("auto", "Standard", "Battery saver", "Pro 0.25s", "low delay 0.2s", "fastest 0.15s").getOrElse(tuneTier) { "?" }} silence gate=${tuneGate}dB threads=$tuneFeat/$tuneSyn big cores=$tunePin index=$tuneIdx consonant protection=${if (tuneProtect >= 0.5f) "off" else "%.2f".format(tuneProtect)} vocoder=${listOf("auto", "ORT", "NEON fp16", "NPU").getOrElse(tuneVoc and 3) { "?" }}${if (tuneVoc and 4 != 0) " HuBERT=NPU" else ""} pitch=${if (tuneVoc and LiveRvc.FCPE_FLAG != 0) "FCPE" else "RMVPE"} merged computation requested=${(tuneVoc and LiveRvc.FUSED_NEON_FLAG) != 0} ADPF target=${com.taocrypt.micmask.RvcAdpf.label(tuneAdpf)} scheduling=${com.taocrypt.micmask.RvcSched.label(tuneSchedMode)}→${com.taocrypt.micmask.RvcSched.pathLabel(schedPr3)} backlog=${com.taocrypt.micmask.RvcBacklog.label(tuneBacklog)} NPU falls back to NEON=$tuneNpuGrey")
        val measured = profileKey != null || safeKey != null
        val e = engine
        // Pitch algorithm (alpha.27) is not part of the benchmark config: always hot-switched directly on the engine, never triggers a rebuild
        e?.setPitch(tuneVoc and LiveRvc.FCPE_FLAG != 0); if (!measured) e?.pitchBeside = tuneVoc and LiveRvc.BESIDE_FLAG != 0   // a measured config was timed without it
        val vocChanged = !measured && e?.setVocoder(tuneVoc) == true
        val threadsChanged = !measured && e?.tune(tuneTier, tuneGate, tuneFeat, tuneSyn) == true
        // With a benchmark config the tier / threads are decided by the config (a change goes through the rebuild below), the silence gate still takes effect immediately
        if (measured) e?.setGate(tuneGate)
        if (plChanged) synthDirty = true
        // Scheduling mode changed: the engine's scheduling path (core pinning, in-flight rules, whether to read the benchmark config) is fixed when the engine is built, so it must be rebuilt
        if (previousPr3 != schedPr3) slog('I', "scheduling mode → ${com.taocrypt.micmask.RvcSched.pathLabel(schedPr3)} (rebuilding engine)")
        if (previousPin != tunePin || previousPr3 != schedPr3 || vocChanged || threadsChanged ||
            (measured && previousSettings != calibrationSettings())) rebuildEngine = true
        return rebuildEngine
    }

    /** Identity of the benchmark config (what is and is not included: see [com.taocrypt.micmask.RvcCalSettings]; model file identity is in cacheKey) */
    private fun calibrationSettings() = com.taocrypt.micmask.RvcCalSettings.of(tuneTier, tuneFeat, tuneSyn, tunePin, tuneIdx, tuneVoc)

    /** The usual 'default big-core pinning' decision when there is no benchmark config (computed once per switch state: reads /proc/cpuinfo and cpufreq) */
    private var defaultPinMemo: Pair<Pair<Boolean, Boolean>, com.taocrypt.micmask.RvcDefaultPin.Plan>? = null
    private fun defaultPinPlan(): com.taocrypt.micmask.RvcDefaultPin.Plan {
        val k = tunePin to schedPr3
        return defaultPinMemo?.takeIf { it.first == k }?.second ?: com.taocrypt.micmask.RvcDefaultPin.plan(schedPr3, false, tunePin,
            Process.myUid() == 2000, com.taocrypt.micmask.NeonVocoder.available()) { CpuPin.legacyBigCores(CpuPin.topology()) }
            .also { defaultPinMemo = k to it }
    }
    /** Benchmark criterion: models that usually pin to big cores use the new criterion (old configs were never compared against default big-core pinning, so they are invalidated and re-benchmarked), the rest unchanged */
    private fun calLogic() = com.taocrypt.micmask.RvcTuner.calLogic(defaultPinPlan().pinned)

    private fun calibrate(clear: Boolean, epoch: Long, semitones: Float): String {
        val snapshot = models.toMap()
        val topology = CpuPin.topology()
        val key = RvcTuner.cacheKey(snapshot, topology, calibrationSettings() + "|pitch=$semitones", calLogic())
        val dir = File(MODEL_DIR)
        if (clear) {
            RvcTuner.forget(dir, key)
            if (rejectedKey == key) rejectedKey = null
            if (profileKey == key || safeKey == key) retireEngine()
            return "cleared the speed test settings for this voice and these settings; the usual settings apply from the next start"
        }
        val cancelled = { running || epoch != calibrationEpoch.get() }
        // Keep at most one model set resident while comparing the candidates.
        retireEngine()
        slog('I', "RVC-CAL begin semitones=$semitones key=$key")
        val log = { line: String -> slog('I', line) }
        val progress = com.taocrypt.micmask.RvcProfileCache.progress(dir, key, semitones, log)
        // 'Default big-core pinning' baseline: on non-Dimensity with the switch on it normally runs pinned to big cores, and the benchmark must compare under the same conditions (null on Dimensity / when not pinning)
        val basePlan = defaultPinPlan()
        val defaultPin = com.taocrypt.micmask.RvcDefaultPin.calBaseline(basePlan, topology.fast, tuneFeat, tuneSyn, LiveRvc.FEAT_THREADS, LiveRvc.SYN_THREADS)
        slog('I', "RVC-CAL default big-core pinning baseline: " + when {
            defaultPin != null -> "cpu ${basePlan.cores.joinToString(",")} threads ${defaultPin.feat}/${defaultPin.syn}${if (defaultPin.serial) " serial" else " parallel"}, included in the comparison"
            basePlan.pinned -> "big cores ${basePlan.cores} differ from the faster cores ${topology.fast} the speed test can use, can't be reproduced exactly, skipped"
            else -> "none (${basePlan.reason})"
        })
        val result = RvcTuner.benchmark(snapshot, topology, tunePin, {
            newEngine { n -> snapshot[n] }.also { it.semis = semitones }
        }, cancelled, log, progress, defaultPin)
        check(!cancelled() && key == RvcTuner.cacheKey(models, CpuPin.topology(), calibrationSettings() + "|pitch=$semitones", calLogic())) { "the model, the settings or the running state changed, the speed test no longer counts" }
        result.winner?.let {
            RvcTuner.writeCache(dir, key, it)
            rejectedKey = null
        }
        progress.finish()
        return result.report
    }

    /** after-211: record of tier downgrades that succeeded in this voice-changing session ([LiveRvc.sessionTier]); cleared when voice changing stops / the voice is switched */
    @Volatile private var sessionTier: com.taocrypt.micmask.RvcSessionTier? = null

    private fun clearSessionTier(why: String) {
        val st = sessionTier ?: return
        sessionTier = null
        engine?.sessionTier = null
        slog('I', "RVC_TIER_SESSION action=CLEAR reason=$why from=${st.from} to=${st.to}")
    }

    /** Queue that merges model reloads (see [com.taocrypt.micmask.RetuneQueue]) */
    private val retuneQ = com.taocrypt.micmask.RetuneQueue()

    /**
     * Worker thread (engine-retune) for "advanced settings changed, reloading the models".
     * One after the other with engine-start (engineLock). Without the lock, a second change (dragging the threads slider sends many) released the engine while the previous reload
     * was still loading or testing it: the ORT session was closed under the thread using it (the injection process died after such a log, inferred cause).
     * The job is taken only once the lock is held (the latest one waiting), and every step logs its time: lock → old engine released → loaded and started.
     */
    private fun runRetune() {
        withEngineLock("reloading the models") {
            val job = retuneQ.begin() ?: return@withEngineLock
            val tag = "reloading the models #${job.id}"
            val t0 = System.nanoTime()
            try {
                slog('I', "$tag starts: waited ${(t0 - job.queuedNs) / 1_000_000}ms for the lock${if (job.merged > 1) ", ${job.merged} changes merged" else ""}")
                if (rebuildEngine && engine != null) {
                    val t1 = System.nanoTime()
                    try { retireEngine() } catch (e: Exception) {
                        engineState = "couldn't release the old engine"
                        slog('E', "$tag: $engineState", e)
                        return@withEngineLock
                    }
                    slog('I', "$tag: old engine released in ${(System.nanoTime() - t1) / 1_000_000}ms")
                }
                when {
                    !running -> slog('I', "$tag: voice changing has stopped, not starting the AI again")
                    !liveExternal -> slog('I', "$tag: not in AI mode, only released the old engine")
                    job.seq != startSeq.get() -> slog('I', "$tag: replaced by a newer change")
                    engine?.isRunning == true -> slog('I', "$tag: the engine already runs with the new settings, skipped")
                    else -> {
                        val t2 = System.nanoTime()
                        coldStart(job.seq)
                        slog('I', "$tag done: loaded and started in ${(System.nanoTime() - t2) / 1_000_000}ms (${(System.nanoTime() - t0) / 1_000_000}ms in all) state=${engineState.ifEmpty { "-" }}")
                    }
                }
            } finally { retuneQ.end(job.id) }
        }
    }

    private fun retireEngine() {
        engine?.let { old ->
            rebuildEngine = true
            old.onProfileFailure = null
            old.release()
        }
        engine = null
        profileKey = null
        safeKey = null
        rebuildEngine = false
    }

    private fun newEngine(resolve: (String) -> File?): LiveRvc {
        runCatching { com.taocrypt.micmask.sweepAtomicLeftovers(File(MODEL_DIR)) }
        if (!inApp) com.taocrypt.micmask.L.sink = { lv, m -> slog(lv, m) }   // in the app process L already writes the app log, so it is not taken over
        return LiveRvc { n -> resolve(n)?.takeIf(File::isFile) }.also {
            it.tune(tuneTier, tuneGate, tuneFeat, tuneSyn)
            it.pinBig = tunePin; it.indexRate = tuneIdx; it.protect = tuneProtect; it.adpfTight = tuneAdpf; it.setVocoder(tuneVoc)
            it.schedPr3 = schedPr3; it.backlogMode = tuneBacklog; it.npuGreyNeon = tuneNpuGrey
            it.rmsFollow = tuneRms; it.formant = tuneFormant; it.formantAlgo = tuneFormantAlgo; it.phaseLock = tunePl; it.denoiseIn = tuneDnIn; it.denoiseAlgo = tuneDnAlgo; it.denoiseDry = tuneDnDry; it.denoiseOut = tuneDnOut
            it.bweMode = tuneBwe; it.mv2Steps = tuneMv2Steps
            it.voiceprint(vpEffective(), tuneVpThr, tuneVpEmb)
            it.focus = focus
            // after-211: this session's tier-downgrade record is kept across engine rebuilds (after a parameter-change reload the downgraded block length is reused directly), cleared when voice changing stops
            it.sessionTier = sessionTier
            val owner = it
            it.onTierKept = { st ->
                if (running && engine === owner) {
                    sessionTier = st
                    slog('I', "RVC_TIER_SESSION action=REMEMBER from=${st.from} to=${st.to} toMs=${st.toBlockMs}(reused directly on parameter-change reloads within this voice-changing session, cleared after voice changing stops)")
                }
            }
            it.hintCtx = { shellCtx }
            it.qnnDirProvider = { if (inApp) com.taocrypt.micmask.QnnPack.shellDir(ctx?.packageName, MODEL_DIR, ctx?.filesDir) else com.taocrypt.micmask.QnnPack.shellDir(ctx?.packageName) }
        }
    }

    @Synchronized private fun ensureEngine(): LiveRvc =
        engine ?: newEngine { n -> models[n]?.also { synchronized(loadedNames) { loadedNames += n } } }.also {
            it.pickCache = File(MODEL_DIR, "pick.txt")
            it.onConfig = { blockMs -> tierPrimeMs = blockMs + 80; livePrimeMs = tierPrimeMs
                slog('I', if (it.mv2Active) "MeanVC2 pre-buffer → ${livePrimeMs}ms (sound starts once this much is there, also after an underrun)" else "pre-buffer follows tier → ${livePrimeMs}ms") }
            engine = it
        }

    private fun startEngine() {
        if (!inApp) com.taocrypt.micmask.L.sink = { lv, m -> slog(lv, m) }   // in the app process L already writes the app log, so it is not taken over
        engine?.stop()
        val my = startSeq.incrementAndGet()
        Thread({
            // Serialized: finish the previous start (e.g. the voice was switched again while models were still loading) before starting, so two threads do not load the same engine at the same time
            withEngineLock("starting the inference") {
                if (my != startSeq.get()) return@withEngineLock
                coldStart(my)
            }
        }, "engine-start").start()
    }

    /**
     * Switch voice while changing (2.1.1-alpha.10): inference does not stop, the old voice keeps sounding until the new synthesizer is ready (see LiveRvc.hotSwap), and the output buffer is not drained.
     * When the engine is not running, dimensions are incompatible, etc. and the hot switch is impossible, fall back to the former 'stop -> reload -> restart'.
     */
    private fun hotSwapEngine() {
        if (!inApp) com.taocrypt.micmask.L.sink = { lv, m -> slog(lv, m) }
        val my = startSeq.incrementAndGet()
        Thread({
            withEngineLock("hot-switching the voice") {
                if (my != startSeq.get()) return@withEngineLock
                val e = engine
                if (!running) return@withEngineLock
                val why = if (e == null || !e.isRunning || engineState != "运行") "voice changing isn't running"
                    else if (rebuildEngine) "the voice or the speed test settings need a reload"
                    // P3: voiceprint → voiceprint only changes the target voiceprint and has nothing to do with the RVC speed test settings, so hotSwapProfileBlocker isn't asked
                    else (if (e.mv2Active && e.mv2Voice) null else hotSwapProfileBlocker()) ?: try {
                        runCatching { android.os.Process.setThreadPriority(-16) }
                        if (profileKey != null) slog('I', "voice hot switch: reusing the current benchmark config (the new voice has no config of its own or it is the same as the current one)")
                        e.hotSwap({ msg -> engineState = msg; engineProgress() },
                            onLive = { engineState = "运行"; engGen++; slog('I', "voice hot switch: the new voice is now sounding (engine generation $engGen)") },
                            stale = { my != startSeq.get() || !running })
                    } catch (t: Throwable) { slog('E', "voice hot switch exception", t); describe(t) }
                if (why == null) { synthDirty = false; return@withEngineLock }
                if (why.isEmpty()) { if (running && e?.isRunning == true) engineState = "运行"; return@withEngineLock }   // superseded by a newer switch: the old voice is still running
                if (my != startSeq.get() || !running) return@withEngineLock
                slog('W', "voice hot switch unavailable ($why), stopping and reloading instead: this stretch of output is smoothly filled with silence")
                engine?.stop()
                coldStart(my)
            }
        }, "engine-start").start()
    }

    /**
     * With a benchmark config the voice is also hot-switched (sidefx fix; PR #3 used to always stop and reload): the new voice has no config of its own -> reuse the current engine's config (or untuned parameters) without stopping the stream;
     * the new voice has a config and it equals the running parameters in use (synthesizer slot / block length / backend / threads / serial / core assignment) -> also hot-switch; only if different stop and reload with the new config.
     * Returns null = hot switch is possible. After a hot switch profileKey still points to the original config: on a runtime error the original config is the one disabled, and the next start re-matches by the new voice.
     */
    private fun hotSwapProfileBlocker(): String? {
        val next = measuredProfile(calibrationKey())?.second ?: return null
        val cur = profileKey?.let { RvcTuner.readCache(File(MODEL_DIR), it) } ?: return "the new voice has its own speed test settings, reloading with them"
        return if (next.copy(startupHoldMs = null) == cur.copy(startupHoldMs = null)) null else "the new voice's speed test settings differ from the current ones, reloading with them"
    }

    private fun calibrationKey(semitones: Float = liveSemis): String? {
        // Version 27 scheduling: does not read or use PR #3's benchmark config (alpha.27 did not have it)
        // Its configs only know ORT and NEON: the GPU runs without one
        if (!schedPr3 || tuneVoc and LiveRvc.GPU_FLAG != 0) return null
        val settings = calibrationSettings() + "|pitch=$semitones"
        return runCatching { RvcTuner.cacheKey(models, CpuPin.topology(), settings, calLogic()) }
            .onFailure { slog('W', "benchmark cache unavailable: ${describe(it)}") }.getOrNull()
            ?.also { migrateLegacyProfile(it, settings) }
    }

    private fun measuredProfile(key: String?): Pair<String, RvcProfile>? =
        key?.takeUnless { it == rejectedKey }?.let { k -> RvcTuner.readCache(File(MODEL_DIR), k)?.let { k to it } }

    /** Speed test keys that were already tried for migration (the old key is calculated only once per key) */
    private val legacyTried = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * 2.1.4-alpha.9, the synthesizer's standard name is now micmask_stream_*: the speed test key contains the model name and path, so it changed with the name.
     * If the new key has no settings, calculate the old key from the old name (atri48_stream_*, same folder, size and modification time, since files received under the new name were renamed and kept);
     * if it has settings, replace the synthesizer names in them, write them under the new key and delete the old key, so nobody has to run the speed test again.
     */
    private fun migrateLegacyProfile(key: String, settings: String) {
        if (!legacyTried.add(key)) return
        runCatching {
            val dir = File(MODEL_DIR)
            if (RvcTuner.readCache(dir, key) != null || models.keys.none { com.taocrypt.micmask.SynthNames.isCanon(it) }) return
            val old = RvcTuner.cacheKey(models, CpuPin.topology(), settings, calLogic(), com.taocrypt.micmask.SynthNames::legacyName)
            val p = RvcTuner.readCache(dir, old) ?: return
            val np = p.copy(model = com.taocrypt.micmask.SynthNames.fromLegacy(p.model))
            RvcTuner.writeCache(dir, key, np)
            RvcTuner.forget(dir, old)
            slog('I', "speed test settings kept: synthesizer renamed ${p.model} → ${np.model}, moved to the new key")
        }.onFailure { slog('W', "moving the old speed test settings failed: ${describe(it)}") }
    }

    private fun safeEngine(key: String): LiveRvc {
        safeKey = key
        return ensureEngine().apply { pinBig = false; setVocoder(1 or (tuneVoc and LiveRvc.FCPE_FLAG)) }
    }

    private fun rejectProfile(key: String, reason: String) {
        rejectedKey = key
        runCatching { RvcTuner.forget(File(MODEL_DIR), key) }.onFailure { slog('W', "failed to clear benchmark cache: ${describe(it)}") }
        slog('W', "benchmark config disabled, falling back to system scheduling and the ORT whole graph: $reason")
    }

    private fun loadEngine(semitones: Float, current: () -> Boolean): LiveRvc {
        if (engine == null) { profileKey = null; safeKey = null }
        val key = calibrationKey(semitones)
        val measured = measuredProfile(key)
        val safe = key?.takeIf { it == rejectedKey }
        if (rebuildEngine || profileKey != measured?.first || safeKey != safe) retireEngine()
        var e = if (safe != null) safeEngine(safe) else ensureEngine()
        if (synthDirty) { synthDirty = false; e.dropSynth() }
        engineState = "加载模型"
        val progress = { msg: String ->
            if (!current()) throw java.util.concurrent.CancellationException("voice changing was restarted meanwhile")
            engineState = msg
            engineProgress()
        }
        try {
            if (measured != null && profileKey == null) {
                val (key, profile) = measured
                val owner = e
                e.configureTrial(profile)
                profileKey = key
                e.onProfileFailure = { reason ->
                    Thread({
                        synchronized(engineLock) {
                            if (engine === owner && profileKey == key) {
                                rejectProfile(key, reason)
                                rebuildEngine = true
                                if (running && liveRvcHere) startEngine()
                            }
                        }
                    }, "rvc-fallback").start()
                }
            }
            e.semis = semitones; habitsTo(e, fxLast)
            e.load(progress)
        } catch (t: Throwable) {
            if (!current() || t is java.util.concurrent.CancellationException) {
                rebuildEngine = true
                throw t
            }
            if (measured == null || (t !is Exception && t !is LinkageError)) throw t
            rejectProfile(measured.first, describe(t))
            retireEngine()
            check(current()) { "voice changing was restarted meanwhile" }
            e = safeEngine(measured.first)
            e.semis = semitones; habitsTo(e, fxLast)
            e.load(progress)
        }
        return e
    }

    /** AI pitch habits ride in the FX array's P_F0_* slots (the AI branch does not run VoiceShaper) */
    private fun habitsTo(e: com.taocrypt.micmask.LiveRvc, a: FloatArray?) {
        if (a != null && a.size > FxChain.P_F0_SPREAD) e.habits = floatArrayOf(a[FxChain.P_F0_MAP], a[FxChain.P_F0_TGT], a[FxChain.P_F0_SPREAD])
        e.pttWarm = a != null && a.getOrElse(FxChain.P_SHUT) { 0f } >= 0.5f
    }

    /** Cold-start inference (called inside engineLock): load models -> start; when the voice is switched, drop the old synthesizer first */
    /** 2.1.4-alpha.1: the session (armGen) of the last RVC_START_FLUSH, to tell the first engine start of this session from reloads after parameter changes / fallback */
    private var flushSession = -1L

    private fun coldStart(my: Long) {
        val setupT0 = System.nanoTime()
        try {
            runCatching { android.os.Process.setThreadPriority(-16) }
            val e = loadEngine(liveSemis) { my == startSeq.get() && running }
            val traceStartup = CpuPin.qualcomm
            val loadedNs = if (traceStartup) System.nanoTime() else 0L
            val generation = engGen + 1
            e.io = object : LiveRvc.BufferedIo {
                private var traceFirstWrite = traceStartup
                private val session = armGen
                private val adaptiveRvcInput = schedPr3 || profileKey != null
                override fun queuedInputSamples() = micRing.size()
                override fun overwrittenInputSamples() = micRing.overwrittenSamples
                override fun silencePaceCredit(blockSamples: Int) = outRing.silencePaceCredit(micRing.size(), blockSamples)
                override fun firstSpeechOutputSamples(): Int? {
                    if (!running || session != armGen) return null
                    val out = outRing.stats()
                    // Before the first read, keep the normal prebuffering.
                    return out.queued.takeIf { out.written > out.overwritten + out.trimmed + out.queued }
                }
                // Input queue cap (rt-overload, LiveRvc / RvcInputCap): only drops recordings in this session's micRing that have not been taken yet
                override fun dropQueuedInput(keepHead: Int, drop: Int, fade: Int) =
                    synchronized(micRing) { if (running && session == armGen) micRing.spliceOut(keepHead, drop, fade) else 0 }
                // Input backlog handling (alpha.31, RvcBacklog): first compress the inter-sentence silence in the backlog (10 ms frames, segments >= 200 ms, keeping 60 ms at both ends)
                override fun compressQueuedSilence(keepHead: Int, want: Int, thresholdDb: Float, fade: Int) =
                    synchronized(micRing) {
                        if (running && session == armGen) micRing.compressSilence(keepHead, want, SR * com.taocrypt.micmask.RvcBacklog.FRAME_MS / 1000, thresholdDb,
                            SR * com.taocrypt.micmask.RvcBacklog.MIN_RUN_MS / 1000, SR * com.taocrypt.micmask.RvcBacklog.KEEP_MS / 1000, fade) else 0
                    }
                override fun pull(max: Int): ShortArray {
                    var silence = 0
                    val pcm = micRing.pullForSession(max) {
                        val current = running && session == armGen
                        if (current && adaptiveRvcInput && max == e.BLOCK_S && capturePreview == null &&
                            !focus.enabled && !focus.pending() && micRing.size() >= LiveRvc.WIN48 + max) {
                            // Keep an entire zero context before the next word, even for a one-LSB onset.
                            silence = micRing.trimSilentPrefix(LiveRvc.WIN48, max, max, retainZeros = LiveRvc.WIN48)
                        }
                        current
                    }
                    if (silence > 0) slog('I', "RVC_CAPTURE_SILENCE session=$session trimmedSamples=$silence keepContextSamples=${LiveRvc.WIN48}")
                    return pcm
                }
                override fun push(pcm: ShortArray) {
                    val firstPcmNs = synchronized(outRing) {
                        if (!running || session != armGen) return
                        outRing.write(pcm, 0, pcm.size)
                        if (traceFirstWrite && pcm.isNotEmpty()) {
                            traceFirstWrite = false
                            System.nanoTime()
                        } else 0L
                    }
                    if (firstPcmNs != 0L) {
                        slog('I', "RVC_START_PCM session=$session gen=$generation atMs=${firstPcmNs / 1_000_000} " +
                            "sinceLoadMs=${(firstPcmNs - loadedNs) / 1_000_000} pcmMs=${pcm.size * 1000 / SR}")
                    }
                }
            }
            if (!running) { engineState = ""; return }
            if (my != startSeq.get()) { slog('I', "inference start superseded by a newer switch"); return }
            // 2.1.2-alpha.5: drop the sound recorded while models were loading (on slow devices up to the 3 s cap), so the start-up backlog does not drag the whole session's latency back
            // (Issue #4: on Dimensity 7050 the input queue sat at 3 s right from the start). Only done on cold start, the hot voice switch does not come through here.
            // alpha.6: drop all of it, no longer keeping 1 s. The engine treats every sample in micRing as new input and outputs it (the context is maintained by LiveRvc itself),
            // the 1.02 s kept in alpha.5 directly became 1 s more in outBuf (Xiaomi 25102RKBEC 11:34:08 outBuf 1090-1420ms, continuous speech with no silence segment, only trimmed after 10 s),
            // while a reopened micRing without a model reload is empty anyway, so 'stop then start again / switch models a few times' actually ends up lower
            // 2.1.4-alpha.1: log a line every time (including 0 ms), with session / first or reload / load time / block length, behaviour unchanged (first and reload both drop everything)
            synchronized(micRing) {
                val stale = micRing.size()
                val first = flushSession != armGen.toLong()
                // alpha.8 (ph-1645, Xiaomi MT6991, "the beginning has no sound"): at the first cold start of a session, keep up to the last 1 s of the loading time if it has speech (from the first speech frame on);
                // if all of it is quiet (peak below silence gate +6 dB) everything is dropped as before; reloads / parameter changes still drop everything (reason in alpha.6: keeping 1 s delays the whole session by 1 s)
                // System Mic mode and the target isn't recording yet (voice message button not pressed): keep up to 2.5 s (RvcBacklog.startKeepSamples)
                val keepMax = com.taocrypt.micmask.RvcBacklog.startKeepSamples(first, stale, liveExternal, tgtRecNow, SR)
                var d = if (running && stale - keepMax > 0) micRing.spliceOut(0, stale - keepMax, 0) else 0
                var kept = 0
                if (running && keepMax > 0) {
                    val peak = (32767.0 * Math.pow(10.0, (tuneGate + 6f) / 20.0)).toInt().coerceIn(1, 32767)
                    d += micRing.trimQuietPrefix(0, keepMax, SR / 100, peak)
                    kept = micRing.size()
                }
                flushSession = armGen.toLong()
                val now = System.nanoTime()
                val stages = if (traceStartup) "gen=$generation loadEngineMs=${(loadedNs - setupT0) / 1_000_000} atMs=${now / 1_000_000} firstSpeechGuard=${if (tuneFirstSpeechGuard) 1 else 0} " else ""
                slog('I', "RVC_START_FLUSH session=$armGen first=${if (first) 1 else 0} setupMs=${(now - setupT0) / 1_000_000} $stages" +
                    "inputBeforeMs=${stale * 1000 / SR} droppedMs=${d * 1000 / SR} blockMs=${e.BLOCK_S * 1000 / SR} keptMs=${kept * 1000 / SR} keepMaxMs=${keepMax * 1000 / SR} targetRec=$tgtRecNow dropped recording made while loading ${d * 1000 / SR}ms")
            }
            previewOrigin = PreviewOrigin(armGen, engGen + 1, micRing.stats(), outRing.writtenSamples)
            e.protectFirstSpeech = firstSpeechGuardOn
            e.start()
            engineState = "运行"
            engGen++
            slog('I', "shell inference started (in-process, not via the app)")
        } catch (t: Throwable) {
            if (my != startSeq.get()) { slog('W', "old inference start failed (superseded by a newer switch): ${describe(t)}"); return }
            engineState = "失败：" + describe(t)
            slog('E', "shell inference start failed", t)
        }
    }

    // ------------------------------------------------------------ live voice changing

    @Volatile private var liveSemis = 0f
    @Volatile private var liveSource = 1 // MediaRecorder.AudioSource.MIC
    /** Force the native_setup fallback recording (app setting 'Compatible recording', passed via the high bits of source in TX_LIVE_START) */
    @Volatile private var recCompat = false
    @Volatile private var recPath = ""
    /** Mic health hint (empty = normal): no data received / pure silence / muted by the system; shown on the app status line */
    @Volatile private var micHint = ""
    /** round9 original UI hint text (MicInjector status line tr, see en.json) */
    private val HINT_SYS_REC = "此机系统录音机在本机开麦时会被系统静音，请用传音（电脑发送变声、手机只接收注入）"
    private val HINT_HOPELESS = "此应用在本机开麦时会被系统静音（换录音方式无效），请用传音（电脑发送变声、手机只接收注入）"
    @Volatile private var lastReadNs = 0L
    @Volatile private var curRec: android.media.AudioRecord? = null
    @Volatile private var mixObj: Any? = null
    private var recRebuilds = 0
    private var aec: android.media.audiofx.AcousticEchoCanceler? = null
    private var ns: android.media.audiofx.NoiseSuppressor? = null
    /** Whether the system AEC was really built and enabled (read once when the recording is built; cleared on release). Recording source 7 bypasses the software AEC3 only when this is true */
    @Volatile private var sysAecOn = false
    /** Whether 'system echo cancellation not in effect, using software echo cancellation' has been logged for this recording */
    private var sysAecWarned = false
    @Volatile private var liveExternal = false
    @Volatile private var livePrimeMs = 100
    /** Pre-buffer after the engine settles on a tier; when live voice changing starts a second time the engine is already there and onConfig is not called again, so it must be reused (1.23 log: continuous underruns after falling back to 380ms) */
    @Volatile private var tierPrimeMs = 0
    /** after-211: adaptive pre-buffer for live AI (non-PR #3 player) -- 60 ms is reclaimed after 20 s without underruns, 120 ms is put back after an underrun; lower bound max(220, block length x 0.6) */
    private var primeAdaptNs = 0L
    /** after-alpha.4: target trough for slow reclaiming during silence (the lowest point of the output buffer sawtooth) */
    private val SLOW_VALLEY_MS = 150
    /** 6 s (RvcBacklog.MIC_RING_MS): an NPU that hangs for about 3 s no longer overwrites what was said meanwhile */
    private val micRing = ShortRing(SR * com.taocrypt.micmask.RvcBacklog.MIC_RING_MS / 1000)
    /** 10 s: while a cover recording plays, what the user says meanwhile waits here */
    private val outRing = ShortRing(SR * 10)
    // Link receive / send tap (removed with the network code): always off now.
    // shortcut: the linkRx branches in the injection loop are unreachable but left in place; delete them once the loop can be re-tested on a phone
    private val linkRx = false
    private val linkTap = false
    private val linkTapMic = false
    /** Whether this TX_LIVE_START runs RVC in the shell (false for Link receive); the engine object is kept across sessions, so engine != null cannot be used to tell */
    @Volatile private var liveRvcHere = false
    /**
     * 2.1.1-alpha.14: Link 'receive only' -- external mode + receive injection, and no 'send tap = real mic' (the same session is not sending this device's mic to the peer).
     * In this case the shell does not open the local recording: as soon as shell (uid 2000) records it takes part in Android's concurrent recording arbitration, and the system mutes the target app
     * (ph-000008 measured on the vivo recorder com.android.bbksoundrecorder src=1 muted=true, the other side cannot hear anything); the injection loop is driven by a monotonic clock instead.
     * Bidirectional (receive injection + send tap = real mic) still needs the local recording, arbitration as before, keeping the accessibility fallback.
     */
    private fun linkRxOnly(): Boolean = liveExternal && linkRx && !liveRvcHere && !(linkTap && linkTapMic)
    /** Moment the target opens the mic (other-app recording count 0 -> >=1), set by the watchdog thread and taken by liveLoop for handling; 0 = none (2.1.1: trimming the old backlog at the start of push-to-talk) */
    private val tgtOpenNs = java.util.concurrent.atomic.AtomicLong(0L)
    /** 2.1.4-alpha.2 A1: moment the target opens the mic (set by the watchdog; within [TargetOpenRules.SIL_FAST_WINDOW_MS] after it, check whether the own recording is muted; 0 = not in the mic-open window) */
    @Volatile private var tgtOpenAtNs = 0L
    /** A1: the watchdog found 'target muted right after opening the mic' -> the mic-reading thread immediately runs the per-second check once and treats it as muted for 2 s; the value is milliseconds from mic open to discovery, -1 = none */
    @Volatile private var silFastAgeMs = -1L
    /** Moment a voice was last present in the external (AI) output; a peak of about -30 dBFS or above counts as voiced */
    @Volatile private var lastVoicedNs = 0L
    private val VOICED_PEAK = 1000
    /** after-211: upper peak limit regarded as 'quiet' when trimming the backlog (about -40 dBFS, well below the voiced criterion VOICED_PEAK ≈ -30 dBFS) */
    private val QUIET_TRIM_PEAK = 330
    @Volatile private var underruns = 0L
    // ---- 2.1.4-alpha.2 (Kuaishou word-dropping F1): target recording window summary (only read/written in the watchdog thread; slowApps is thread-safe, read by the status line)
    private val slowApps = SlowAppTracker()
    private var twStartNs = 0L; private var twPkg = ""; private var twUnder0 = 0L
    private var twEng: com.taocrypt.micmask.LiveRvc? = null
    private val twMhz = ArrayList<Int>(); private val twRatio = ArrayList<Float>(); private val twFg = ArrayList<String>()
    private var twTick = 0
    /** Target opens the mic: record the window start, so the inference engine starts counting this window's blocks separately */
    private fun twBegin() {
        twStartNs = System.nanoTime(); twUnder0 = underruns; twMhz.clear(); twRatio.clear(); twFg.clear(); twTick = 0
        twPkg = recordingTargets().map { it.second }.firstOrNull { it.isNotEmpty() } ?: ""
        twEng = engine?.takeIf { liveExternal && liveRvcHere && engineState == "运行" }
        twEng?.targetWindowBegin()
    }
    /** While the target is recording, every 1 s: current big-core frequency, foreground app */
    private fun twSample() {
        if (twStartNs == 0L) return
        com.taocrypt.micmask.CpuFreq.bigNow()?.let { (m, r) -> twMhz += m; twRatio += r }
        if (twFg.size < 120) twFg += fgPkg()
        if (twPkg.isEmpty()) twPkg = recordingTargets().map { it.second }.firstOrNull { it.isNotEmpty() } ?: ""
    }
    /** Target stops recording: write a window summary line, update the 'an app has many dropped blocks and is frequency-throttled' hint */
    private fun twEnd() {
        val st = twStartNs; twStartNs = 0L
        val eng = twEng; twEng = null
        if (st == 0L || eng == null) return
        val a = eng.takeIf { it === engine }?.targetWindowEnd()
        if (a == null) { slog('I', "target window summary: ${twPkg.ifEmpty { "?" }} inference engine was reloaded / replaced within the window, not counted"); return }
        if (twMhz.isEmpty()) com.taocrypt.micmask.CpuFreq.bigNow()?.let { (m, r) -> twMhz += m; twRatio += r }
        val w = TargetWindow(pkg = twPkg, durMs = (System.nanoTime() - st) / 1_000_000, blocks = a[0], drops = a[1], gated = a[2],
            under = underruns - twUnder0, featP50 = a[3], synP50 = a[4], blockMs = a[5].toInt(),
            bigMhz = SlowAppTracker.median(twMhz), bigRatio = SlowAppTracker.medianF(twRatio),
            fg = SlowAppTracker.mode(twFg.ifEmpty { listOf(fgPkg()) }), sched27 = eng.sched27)
        val was = slowApps.latest()?.pkg
        val slow = slowApps.update(w)
        slog('I', "target window summary: ${w.pkg.ifEmpty { "?" }} duration ${"%.1f".format(w.durMs / 1000f)}s inference blocks ${w.blocks} dropped blocks ${w.drops}(${w.dropPct}%) silent blocks ${w.gated} underruns ${w.under} " +
            "feature/synth p50 ${w.featP50}/${w.synP50}ms block length ${w.blockMs}ms big core ${if (w.bigMhz < 0) "?" else "${w.bigMhz}MHz"}(of peak ${if (w.bigRatio < 0f) "?" else "${(w.bigRatio * 100).toInt()}%"}, median ${twMhz.size} samples)" +
            " foreground ${w.fg} scheduling ${if (w.sched27) "version 27" else "PR #3/benchmark config"} backlog handling ${com.taocrypt.micmask.RvcBacklog.label(tuneBacklog)}" +
            when {
                slow -> " → many dropped blocks and the big cores are throttled (≤ ${(SlowAppTracker.SLOW_FREQ_RATIO * 100).toInt()}%), advice: scheduling on automatic, backlog 3 blocks, turn on the performance mode"
                was == w.pkg && slowApps.latest()?.pkg != w.pkg -> " → normal this time, throttling advice withdrawn"
                else -> ""
            })
    }
    @Volatile private var liveLevelDb = -120f
    @Volatile private var liveFrames = 0L

    // ------------------------------------------------------------ voiceprint gate enrollment during voice changing (2.1.1-alpha.6)
    /** 0 idle 1 recording 2 computing 3 done 4 failed (see TX_VP_ENROLL) */
    @Volatile private var vpEnState = 0
    @Volatile private var vpEnErr = 0
    @Volatile private var vpEnDetail = ""
    @Volatile private var vpEnBuf: FloatArray? = null
    @Volatile private var vpEnPos = 0
    @Volatile private var vpEnLevel = -120f
    @Volatile private var vpEnEmb: FloatArray? = null
    @Volatile private var vpEnCons = 0f
    @Volatile private var vpEnWin = 0
    private var vpEnE2 = 0.0; private var vpEnN = 0

    /** See [TX_TAKE] */
    @Volatile private var take: Take? = null

    private fun vpEnrollFail(err: Int, detail: String) {
        vpEnBuf = null; vpEnErr = err; vpEnDetail = detail; vpEnState = 4
        slog('W', "voiceprint enrollment (while voice changing) failed: err=$err $detail")
    }

    private fun vpEnrollStart(secs: Int) {
        if (vpEnState == 1 || vpEnState == 2) return
        vpEnEmb = null; vpEnErr = 0; vpEnDetail = ""; vpEnLevel = -120f; vpEnE2 = 0.0; vpEnN = 0
        if (!running || phase != "LIVE") { vpEnrollFail(1, ""); return }
        if (models[com.taocrypt.micmask.SpeakerEmbedder.MODEL]?.isFile != true) { vpEnrollFail(2, ""); return }
        val n = SR * secs.coerceIn(5, 20)
        vpEnPos = 0; vpEnBuf = FloatArray(n); vpEnState = 1
        slog('I', "voiceprint enrollment (while voice changing): started, taking ${n / SR} s from the live path (recording source=$liveSource path=$recPath system AEC=${aec?.enabled} system NS=${ns?.enabled} software AEC=${tuneAec != 0})")
    }

    private fun vpEnrollCancel() {
        if (vpEnState == 1 || vpEnState == 2) { vpEnBuf = null; vpEnErr = 5; vpEnDetail = ""; vpEnState = 4; slog('I', "voiceprint enrollment (while voice changing): cancelled") }
    }

    /** Recording thread: collect the sound fed into inference (after AEC, before focus / denoise / gate, same source as scoring) into the enrollment buffer */
    private fun vpEnrollFeed(x: ShortArray, n: Int) {
        val b = vpEnBuf ?: return
        if (vpEnState != 1) return
        val p = vpEnPos
        val k = minOf(n, b.size - p)
        for (i in 0 until k) { val v = x[i] / 32768f; b[p + i] = v; vpEnE2 += v.toDouble() * v }
        vpEnN += k
        vpEnPos = p + k
        if (vpEnN >= SR / 5) { vpEnLevel = (10 * Math.log10(vpEnE2 / vpEnN + 1e-12)).toFloat(); vpEnE2 = 0.0; vpEnN = 0 }
        if (vpEnPos >= b.size) {
            vpEnState = 2
            Thread({ vpEnrollCompute(b) }, "vp-enroll").apply { isDaemon = true; start() }
        }
    }

    private fun vpEnrollCompute(x: FloatArray) {
        try {
            val f = models[com.taocrypt.micmask.SpeakerEmbedder.MODEL]
            if (f == null || !f.isFile) { vpEnrollFail(2, ""); return }
            val t0 = System.nanoTime()
            val embs = com.taocrypt.micmask.SpeakerEmbedder(f, 1).use { e ->
                com.taocrypt.micmask.SpeakerGate.enrollEmbeddings(e, x, com.taocrypt.micmask.Voiceprint.ENROLL_FLOOR_DB)
            }
            if (vpEnState != 2) return   // cancelled during computation
            slog('I', "voiceprint enrollment (while voice changing): ${embs.size} valid windows, took ${(System.nanoTime() - t0) / 1_000_000}ms")
            if (embs.size < com.taocrypt.micmask.Voiceprint.MIN_WINDOWS) { vpEnrollFail(3, "${embs.size}"); return }
            val (ref, cons) = com.taocrypt.micmask.SpeakerGate.meanRef(embs)
            vpEnEmb = ref; vpEnCons = cons; vpEnWin = embs.size; vpEnBuf = null; vpEnState = 3
            slog('I', "voiceprint enrollment (while voice changing): done, consistency ${"%.2f".format(cons)}, waiting for the app to fetch and save")
        } catch (t: Throwable) {
            slog('E', "voiceprint enrollment (while voice changing) computation error", t)
            vpEnrollFail(4, describe(t))
        }
    }

    // ------------------------------------------------------------ ear return / recording preview
    @Volatile private var monTrack: AudioTrack? = null
    private val capLock = Any()
    @Volatile private var capturePreview: PreviewCapture? = null
    @Volatile private var previewOrigin: PreviewOrigin? = null

    private fun pendingAtMixer(mic: ShortRing.Stats, out: ShortRing.Stats): Long {
        val origin = previewOrigin ?: return -1
        if (!liveRvcHere || linkRx || origin.session != armGen || origin.generation != engGen ||
            engineState != "运行" || focus.enabled || focus.pending()) return -1
        return origin.pendingAtMixer(mic, out)
    }

    /** Only the background release request waits. Capture and playback use their own workers. */
    private fun previewCommand(sec: Int): IntArray {
        val empty = intArrayOf(0, 0, 0)
        if (sec != 0) {
            val next = if (sec > 0) {
                val tail = if (liveRvcHere) micRing.capacity + outRing.capacity + LiveRvc.WIN48 else 2 * SR
                PreviewCapture(sec.coerceAtMost(30) * SR, tail, micRing.overwrittenSamples, outRing.overwrittenSamples)
            } else null
            synchronized(capLock) {
                capturePreview?.finish("cancelled")
                capturePreview = next
            }
            slog('I', "recording preview cmd=$sec")
            return empty
        }
        val c = synchronized(capLock) {
            val recording = capturePreview ?: return empty
            if (recording.end != null) return@synchronized recording
            if (recording.length <= SR / 5) {
                recording.finish("cancelled"); capturePreview = null; return empty
            }
            val mic = micRing.stats()
            val origin = previewOrigin?.takeIf { liveRvcHere && !linkRx && it.session == armGen && it.generation == engGen &&
                engineState == "运行" && !focus.enabled && !focus.pending() }
            val fallback = (livePrimeMs * 2 + 100).coerceIn(250, 1500) * SR / 1000
            val estimate = if (liveRvcHere) maxOf(fallback, mic.queued + outRing.size() + (engine?.BLOCK_S ?: 0)) else fallback
            // Include the local capture hop that can still be in read()/AEC when the button is released.
            val target = origin?.target(mic, LiveRvc.XF_FR * LiveRvc.UPP + SR / 100) ?: 0L
            recording.release(origin, target, estimate)
            slog('I', "RVC_PREVIEW release gen=$engGen targetOutputSamples=$target maxTailSamples=${recording.maxTail}")
            recording
        }
        if (!c.finished.await(c.maxTail * 1000L / SR + 1000L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            val partial = synchronized(capLock) {
                if (capturePreview === c && c.finish("clockTimeout")) { capturePreview = null; true } else false
            }
            if (partial) finishPreview(c)
        }
        if (c.end == "cancelled") return empty
        synchronized(capLock) { if (capturePreview === c) capturePreview = null }
        val partial = c.end != "outputPosition" && c.end != "estimated"
        return intArrayOf(0, c.length * 1000 / SR, if (partial) -1 else 0)
    }

    private fun finishPreview(c: PreviewCapture) {
        val tailMs = if (c.releaseAt < 0) 0 else (c.length - c.releaseAt) * 1000 / SR
        slog('I', "RVC_PREVIEW end=${c.end} tailMs=$tailMs capturedSamples=${c.length}")
        playPreview(c.pcm, c.length)
    }

    private fun newMediaTrack(bufMs: Int, enc: Int = AudioFormat.ENCODING_PCM_16BIT): AudioTrack {
        val attrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val fmt = AudioFormat.Builder().setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(enc).build()
        val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, enc)
        val b = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, SR * bufMs / 1000 * if (enc == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2))
        if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        // Android 17: building an AudioTrack in the shell process without a Context throws Cannot create AudioTrack (measured on Redmi 24117RK2CC), so pass shellCtx
        if (Build.VERSION.SDK_INT >= 34) shellCtx?.let { c ->
            runCatching { AudioTrack.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, c) }
        }
        return b.build()
    }

    // ------------------------------------------------------------ speaker echo (echo loop: speaker -> the other side's voice is picked up by the mic and then voice-changed and sent back)
    /** Current output device (only updated in liveLoop thread's per-second stats, for logs) */
    private var outNow = EchoPolicy.Out.UNKNOWN
    private var outLogged = false
    /** This voice-changing session has been judged 'speaker echo risk' (the app shows the hint at most once per voice-changing session) */
    @Volatile private var echoFlag = false
    private val echoHint = EchoHint()
    private val focusFb = FocusGateFallback()
    /** Speaker output and not enough focus compute -> temporarily use the voiceprint gate instead */
    @Volatile private var focusFbOn = false
    /** Whether the voiceprint gate is actually in effect: the user turned on the gate (and not focus), or the speaker fallback temporarily uses it */
    private fun vpEffective(): Boolean = (tuneVpOn && tuneFocus == 0) || focusFbOn

    /** Every time the live loop is (re-)entered: clear the previous round's output device record, hint and focus fallback, and reset the automatic gain limit to the default */
    private fun echoReset() {
        outNow = EchoPolicy.Out.UNKNOWN; outLogged = false; echoFlag = false; echoHint.reset()
        if (focusFbOn) { focusFbOn = false; focus.yieldToGate = false; engine?.voiceprint(vpEffective(), tuneVpThr, tuneVpEmb) }
        focusFb.reset()
        agc.maxGainDb = EchoPolicy.AGC_MAX_DEFAULT_DB
    }

    /**
     * Output device: when ear return is on, read the ear-return AudioTrack's actual route; in network call mode (API 31+) read the communication device;
     * otherwise infer from the connected output devices (Bluetooth > USB > wired > speaker). Returns (type, how it was obtained)
     */
    private fun outDevice(): Pair<EchoPolicy.Out, String> = runCatching {
        val m = am ?: return@runCatching EchoPolicy.Out.UNKNOWN to "no AudioManager"
        val mt = monTrack
        if (mt != null && Build.VERSION.SDK_INT >= 24) mt.routedDevice?.let { return@runCatching EchoPolicy.outKind(it.type) to "actual route of the ear monitor ${it.type}" }
        if (Build.VERSION.SDK_INT >= 31 && m.mode == android.media.AudioManager.MODE_IN_COMMUNICATION)
            m.communicationDevice?.let { return@runCatching EchoPolicy.outKind(it.type) to "call device ${it.type}" }
        val types = m.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        EchoPolicy.guessFromConnected(types) to "judged by the connected devices ${types.joinToString(",")}"
    }.getOrElse { EchoPolicy.Out.UNKNOWN to "couldn't be read ${it.javaClass.simpleName}" }

    /** uids of other apps currently playing (excluding ourselves / the MicMask app / system) */
    private fun otherPlayers(): List<Int> = runCatching {
        val m = am ?: return@runCatching emptyList<Int>()
        val pc = android.media.AudioPlaybackConfiguration::class.java
        val gu = pc.getMethod("getClientUid"); val gs = pc.getMethod("getPlayerState")
        val mine = setOf(Process.myUid(), ShellAudioRecord.REC_UID, callerUid)
        m.activePlaybackConfigurations.mapNotNull { c ->
            val u = gu.invoke(c) as Int; val st = gs.invoke(c) as Int
            if (EchoPolicy.isOtherPlayer(u, st, mine)) u else null
        }.distinct()
    }.getOrDefault(emptyList())

    /** Every second (in liveLoop's per-second stats): output device log, auto-gain limit when on speaker, speaker echo hint, focus fallback */
    private fun echoTick(micOn: Boolean, tgtRec: Int) {
        val (out, how) = outDevice()
        if (!outLogged) { outLogged = true; outNow = out; slog('I', "output device (start): ${out.label} ($how)") }
        else if (out != outNow) { slog('I', "output device changed: ${outNow.label} → ${out.label} ($how)"); outNow = out }
        val speaker = out == EchoPolicy.Out.SPEAKER
        // P2: on speaker the auto-gain limit is +6 dB (the echo would be amplified together with the voice); for other outputs restore +30 dB
        val cap = EchoPolicy.agcMaxDb(out)
        if (agc.maxGainDb != cap) {
            val was = agc.maxGainDb
            agc.maxGainDb = cap
            slog('I', "auto gain limit +${"%.0f".format(was)} → +${"%.0f".format(cap)} dB(${if (speaker) "speaker: the echo would be amplified together with the voice" else "not on speaker, restored"}; auto gain is now ${if (agc.enabled) "on" else "off"})")
        }
        if (!micOn) return
        // P0: speaker + target recording continuously + another app playing -> hint once per voice-changing session (app dialog / Toast)
        val others = if (speaker && tgtRec > 0 && !echoHint.fired) otherPlayers() else emptyList()
        if (echoHint.step(speaker, tgtRec > 0, others.isNotEmpty())) {
            echoFlag = true
            slog('W', "speaker echo risk: output=speaker, target app recording continuously for >=${EchoPolicy.HINT_SUSTAIN_S}s, other apps playing (uid ${others.joinToString(",")}) → " +
                "the other side's voice will be picked up by the mic, voice-changed and sent back, hinting to wear headphones (at most once per voice-changing session)")
        }
        // P1: on speaker the voiceprint focus was downgraded several times for lack of compute -> if the voiceprint gate has an enrolled voiceprint, switch to the voiceprint gate
        val focusOn = tuneFocus != 0 && liveExternal
        val gateReady = tuneVpEmb != null && models[com.taocrypt.micmask.SpeakerEmbedder.MODEL]?.isFile == true
        when (focusFb.step(speaker, focusOn, focus.perfDrops, gateReady)) {
            FocusGateFallback.Act.TO_GATE -> {
                focusFbOn = true; focus.yieldToGate = true
                engine?.voiceprint(vpEffective(), tuneVpThr, tuneVpEmb)
                slog('W', "on speaker, voiceprint focus has been downgraded ${focus.perfDrops} times for lack of compute (nearby voice / bypass), the other side's voice from the speaker may be let through as a nearby voice → " +
                    "using the voiceprint gate this time (voices unlike the user are attenuated by ${com.taocrypt.micmask.SpeakerGate.ATTEN_DB.toInt()} dB, pass threshold ${"%.2f".format(tuneVpThr)}), focus paused to save compute")
            }
            FocusGateFallback.Act.NO_PRINT -> slog('I', "on speaker, voiceprint focus has been downgraded ${focus.perfDrops} times for lack of compute; the voiceprint gate has no enrolled voiceprint yet, left unchanged (after enrollment the gate will be used automatically next time)")
            FocusGateFallback.Act.RESTORE -> {
                focusFbOn = false; focus.yieldToGate = false
                engine?.voiceprint(vpEffective(), tuneVpThr, tuneVpEmb)
                slog('I', "${if (!speaker) "no longer on speaker" else "voiceprint focus is off"} → voiceprint focus restored, voiceprint gate reverted to the setting (${if (vpEffective()) "on" else "off"})")
            }
            FocusGateFallback.Act.NONE -> if (focusFbOn && !focus.yieldToGate) focus.yieldToGate = true   // focus.reset clears it when the engine is rebuilt
        }
    }


    private fun setMonitor(on: Boolean) {
        if (on) {
            if (monTrack != null || cable != null) return   // the socket is taken: an ear return would go to the other phone a second time
            // 2.1.1-alpha.7: capacity 60 -> 100 ms (only a cap, the actual queue is held at about 40 ms by MonQueue), leaving margin for writer jitter and reducing dropped writes
            runCatching { newMediaTrack(100).also { it.setVolume(monVol); it.play(); monTrack = it } }
                .onSuccess { slog('I', "ear return on (headphones recommended, speakers will howl), volume ${monVolPct()}%") }
                .onFailure { slog('E', "failed to open ear return", it) }
        } else {
            val t = monTrack ?: return
            monTrack = null
            runCatching { t.stop() }; runCatching { t.release() }
            slog('I', "ear return off")
        }
    }

    /**
     * Monitor volume 0..1 (TX_LIVE_MONVOL, default 1). Only AudioTrack.setVolume on monTrack:
     * the PCM written to the monitor stays as it is (tap / MonitorOutput still write the original samples), and so does the AEC reference (still the original samples written to the monitor;
     * the volume is like a gain change of the echo path, which AEC3's echo path estimate absorbs). The output sent to the target app isn't affected.
     */
    @Volatile private var monVol = 1f
    /** Log throttle for the ear monitor volume (at most one line per second, the last value held back follows after 1 s, see [com.taocrypt.micmask.LatestThrottle]) */
    private val monVolLog = com.taocrypt.micmask.LatestThrottle<Int>(1000L)
    @Volatile private var monVolFlushArmed = false
    private fun monVolPct() = Math.round(monVol * 100)
    private fun monVolLine(pct: Int, tail: String = "") = "ear monitor volume=$pct%$tail${if (monTrack == null) " (the monitor is off; applies once it is on)" else ""}"
    private fun setMonVolume(v: Float) {
        val x = if (v.isNaN()) 1f else v.coerceIn(0f, 1f)
        val changed = x != monVol
        monVol = x
        monTrack?.let { t -> runCatching { t.setVolume(x) }.onFailure { slog('W', "setting the ear monitor volume failed", it) } }
        // While dragging, the app sends about every 100 ms (and the final value on release): at most one log line per second. Only the first value of each second used to be logged, as if the final one hadn't arrived
        if (!changed) return
        val now = android.os.SystemClock.elapsedRealtime()
        monVolLog.offer(monVolPct(), now)?.let { slog('I', monVolLine(it)) }
        if (monVolLog.hasPending() && !monVolFlushArmed) {
            monVolFlushArmed = true
            Thread({
                try {
                    while (true) {
                        Thread.sleep(1050L)
                        monVolLog.flush(android.os.SystemClock.elapsedRealtime())?.let { slog('I', monVolLine(it, " (final)")) }
                        if (!monVolLog.hasPending()) {
                            monVolFlushArmed = false
                            // a value held back while the flag was being cleared started no thread of its own
                            if (!monVolLog.hasPending()) break
                            monVolFlushArmed = true
                        }
                    }
                } catch (_: InterruptedException) { monVolFlushArmed = false }
            }, "monvol-log").apply { isDaemon = true; start() }
        }
    }

    private val monBuf = ShortArray(SR / 100)

    // ------------------------------------------------------------ software echo cancellation (AEC3, phase 1: reference = this process's ear return / recording preview)
    /**
     * 2.1.1-alpha.7: all samples the ear return writes to monTrack (including pre-filled silence) are recorded in write order, and when AEC takes its reference it takes, by the monTrack playback head,
     * 'the 10 ms just played out' instead of 'the 10 ms just written in' (written and read by the liveLoop thread)
     */
    private val aecAlign = com.taocrypt.micmask.PlayoutAligner(SR * 2)
    /** Ear-return queue stabilizer (pre-fills silence at start / after underrun, writes a little less when the backlog stays too large); used by the liveLoop thread */
    private val monQ = com.taocrypt.micmask.MonQueue(SR, MON_TARGET_MS)
    /** The monTrack the tap last wrote to (reset alignment and queue when it changes) */
    private var monSeen: AudioTrack? = null
    private var monUnderLast = -1
    private val monZeros = ShortArray(SR / 10)
    private val monitorOutput = if (CpuPin.qualcomm)
        MonitorOutput(monQ, aecAlign, SR * (WRITE_WAIT_MS.toInt() + MON_TARGET_MS) / 1000) else null
    /** AEC fallback half-duplex ducking; used by the liveLoop thread */
    private val aecDuck = com.taocrypt.micmask.AecDuck()
    /** round16: reference pre-delay (when the speaker has a playout delay the system does not report, push the reference back by the AEC3 estimated delay); used by the liveLoop thread */
    private val aecPre = com.taocrypt.micmask.AecPreDelay()
    private var aecPreSeq = -1

    /**
     * Whether the fallback applies: on speaker (the ear-return AudioTrack is actually routed to the speaker/earpiece; if the route cannot be obtained, check whether there is a headset),
     * or when playing a recording preview without a headset. [headset] = whether a headset-type output is currently connected
     */
    private fun aecOnSpeaker(headset: Boolean): Boolean {
        val mt = monTrack
        if (mt != null) {
            val d = if (Build.VERSION.SDK_INT >= 24) runCatching { mt.routedDevice }.getOrNull() else null
            if (d != null) return d.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                d.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || d.type == 24 /* TYPE_BUILTIN_SPEAKER_SAFE（API 30） */
            return !headset
        }
        return previewPlaying && !headset
    }

    /** Frames the ear-return AudioTrack has played out (playback head, as unsigned 32-bit); returns -1 if unavailable */
    private fun monHead(t: AudioTrack): Long = runCatching { t.playbackHeadPosition.toLong() and 0xffffffffL }.getOrDefault(-1L)
    /** Samples written out by the recording preview playback (written by the preview thread, read by liveLoop) */
    private val aecPrevRef = ShortRing(SR)
    @Volatile private var previewPlaying = false
    /** Only used in the liveLoop thread */
    private var softAec: com.taocrypt.micmask.SoftAec? = null
    /** Ear return / recording preview = the mixer's ear bus: the voice, by default also sound effects (see SfxMonitorRule), and the backing track */
    private fun voiceTap(buf: FloatArray, n: Int) {
        if (monTrack == null && synchronized(capLock) { capturePreview } == null) { monF.reset(); return }   // nobody listens: save the filter's CPU
        System.arraycopy(buf, 0, monF32, 0, n); monF.process(monF32, n)
        for (i in 0 until n) monBuf[i] = monF.pcm16(monF32[i]).toShort()
        tap(monBuf, n)
    }

    /** Where the mode at work puts F1–F4, for the output filter's formant removal */
    private fun seek(hz: FloatArray) { outF.expect(hz); monF.expect(hz) }

    /** Bridge threads (they write while the main loop waits for the own recording): the [k] samples taken from the voice-changed buffer + silence, through the output filter like in the main loop */
    private fun bridgeOut(mono: ShortArray, fb: FloatArray, k: Int) {
        for (i in fb.indices) fb[i] = if (i < k && !micOff) mono[i] / 32768f else 0f
        outF.process(fb, fb.size)
        for (i in fb.indices) mono[i] = outF.pcm16(fb[i]).toShort()
    }

    /** Output one AEC stats line (AEC3 metrics + reference path counters) and zero the counters; called by the liveLoop thread */
    private fun aecReport(tag: String) {
        val r = softAec?.report() ?: return
        val mt = monTrack
        val ur = if (mt != null && Build.VERSION.SDK_INT >= 24) runCatching { mt.underrunCount }.getOrDefault(-1) else -1
        val dUr = if (ur >= 0 && aecMonUnderBase >= 0) ur - aecMonUnderBase else -1
        if (ur >= 0) aecMonUnderBase = ur
        fun ms(x: Long) = x * 1000 / SR
        val q = monQ
        val qs = if (q.qN > 0) "${ms(q.qSum / q.qN)}/${ms(q.qMin)}/${ms(q.qMax)}" else "?"
        val alignQ = if (aecAlignN > 0) "${ms(aecAlignSum / aecAlignN)}ms (${ms(aecAlignMin)}~${ms(aecAlignMax)})" else "?"
        val d = aecDuck
        val duck = when {
            !aecDuckAllowed -> "not applicable (${if (monTrack == null && !previewPlaying) "nothing on the speaker" else "headphones"})"
            d.engaged -> "active"
            else -> "not active"
        } + (if (d.engages > 0) " active ${d.engages} times in this part" else "") +
            (if (d.engaged || d.duckFrames > 0 || d.nearCount > 0) " lowered for ${d.duckFrames * 10}ms, by -${if (d.duckFrames > 0) "%.1f".format(d.duckDbSum / d.duckFrames) else "0"} dB on average, at most -${"%.0f".format(d.maxDuck)} dB (limit ${"%.0f".format(d.maxDuckDb)})" +
                " own voice detected ${d.nearCount} times, not lowered for ${d.spareFrames * 10}ms, echo delay≈${d.lag * 10}ms, correlation ${"%.2f".format(d.corr)}, coupling ${if (d.couplingDb.isNaN()) "?" else "%.0f".format(d.couplingDb)}dB" else "")
        // after alpha.7: playout position source, getTimestamp playout delay (write -> speaker output) and the HAL/DSP delay beyond playbackHeadPosition
        val srcS = when {
            aecTsFrames > 0 && aecHeadFrames == 0 -> "time stamp"
            aecTsFrames > 0 -> "time stamp (${aecHeadFrames * 10}ms from the playback position instead)"
            aecHeadFrames > 0 -> "playback position (no time stamps)"
            else -> if (aecHeadOk) "?" else "none (going by what was written)"
        }
        val tsLat = if (aecTsLatN > 0) "${ms(aecTsLatSum / aecTsLatN)}/${ms(aecTsLatMin)}/${ms(aecTsLatMax)}ms (${ms(aecTsDiffSum / aecTsLatN)}ms more than the playback position)" else "?"
        val capS = when {
            aecCapTsFrames > 0 && aecCapEstFrames == 0 -> "recording time stamp"
            aecCapTsFrames > 0 -> "recording time stamp (${aecCapEstFrames * 10}ms estimated)"
            else -> "estimated"
        }
        slog('I', "AEC${if (tag.isEmpty()) "" else "($tag)"}: $r | reference alignment: playout position=$srcS getTimestamp playout delay avg/min/max $tsLat recording moment=$capS lead ${AEC_REF_LEAD_MS}ms " +
            "queue compensation $alignQ nudges ${aecAlign.nudges} times resyncs ${aecAlign.resyncs} times silence padded ${ms(aecAlign.zeroed)}ms " +
            "unwritten zero-fill ${ms(aecAlign.missing)}ms pre-delay ${aecPre.preMs}ms(adjusted ${aecPre.changes} times) | ear return: queue avg/min/max $qs ms (target $MON_TARGET_MS) prefills ${q.prefills} times ${ms(q.prefillSamples)}ms wait-for-head trimmed ${ms(q.waitTrimmed)}ms " +
            "trimmed ${ms(q.trimmedSamples)}ms underruns ${if (dUr >= 0) "$dUr" else "?"} times dropped writes $aecMonPartial times ${ms(aecMonDrop)}ms | fallback: $duck | output backlog ${ms(outRing.size().toLong())}ms")
        aecMonDrop = 0L; aecMonPartial = 0
        aecAlign.clearCounters(); q.clearStats(); d.clearStats(); aecPre.clearCounters()
        aecAlignSum = 0L; aecAlignN = 0; aecAlignMin = Long.MAX_VALUE; aecAlignMax = 0L
        aecTsFrames = 0; aecHeadFrames = 0; aecCapTsFrames = 0; aecCapEstFrames = 0
        aecTsLatSum = 0L; aecTsLatN = 0; aecTsLatMin = Long.MAX_VALUE; aecTsLatMax = 0L; aecTsDiffSum = 0L
    }

    // AEC reference path stats (read and written by the liveLoop thread; zeroed after being output with the AEC stats line)
    /** Number of samples the ear-return non-blocking write failed to write and dropped (these samples were not played out, so they do not enter the reference) */
    private var aecMonDrop = 0L
    private var aecMonPartial = 0
    /** Reference alignment: per frame 'queue compensation' (how many samples the reference start lags behind the end of the writes), cumulative / min / max */
    private var aecAlignSum = 0L
    private var aecAlignN = 0
    private var aecAlignMin = Long.MAX_VALUE
    private var aecAlignMax = 0L
    /** Whether the ear-return playback head could be obtained in the latest frame */
    private var aecHeadOk = true
    /** Playout position: frames using timestamp / falling back to the playback head; recording moment: frames using AudioRecord timestamp / estimate */
    private var aecTsFrames = 0
    private var aecHeadFrames = 0
    private var aecCapTsFrames = 0
    private var aecCapEstFrames = 0
    /** getTimestamp playout delay (written - playout position now, in samples) cumulative / min / max, and cumulative 'playback head - timestamp playout position' */
    private var aecTsLatSum = 0L
    private var aecTsLatN = 0
    private var aecTsLatMin = Long.MAX_VALUE
    private var aecTsLatMax = 0L
    private var aecTsDiffSum = 0L
    /** Latest getTimestamp of the ear-return AudioTrack (framePosition / nanoTime, -1 = none); read and written by the liveLoop thread, cleared when monTrack changes */
    private val monTs = android.media.AudioTimestamp()
    private var monTsFrame = -1L
    private var monTsNs = 0L
    private var monTsPoll = 0
    /** Whether the fallback applies (AEC on + speaker): evaluated once per second by liveLoop */
    private var aecDuckAllowed = false
    /** Underrun count of the ear-return AudioTrack (system cumulative value, take the difference when computing stats) */
    private var aecMonUnderBase = -1

    /** Every 10 ms frame of voice-changed output passes through here: ear return + recording preview */
    private fun tap(mono: ShortArray, n: Int) {
        if (monTrack == null) monQueuedS = -1
        monTrack?.let { t ->
            if (t !== monSeen) {
                monSeen = t
                if (monitorOutput != null) monitorOutput.reset() else { aecAlign.reset(); monQ.reset() }
                monTsFrame = -1L; monTsPoll = 0
                monUnderLast = if (Build.VERSION.SDK_INT >= 24) runCatching { t.underrunCount }.getOrDefault(-1) else -1
            }
            // 2.1.1-alpha.7: ear-return queue stabilization -- the first write is padded with 40 ms of silence, 40 ms is added back after an underrun; if the whole second is over by 25 ms or more, write a few ms less to pull it back.
            // Previously the queue often hovered at 0~10 ms, and writer jitter (a single injection write of 20~40 ms, occasionally a mic read of 80 ms) caused underruns; on a real device in alpha.6 there were 20~53 underruns every 3 s
            val head = monHead(t)
            val queued = if (head >= 0) (aecAlign.written - head).coerceAtLeast(0L) else -1L
            monQueuedS = if (queued >= 0) queued.coerceAtMost(SR.toLong()).toInt() else -1
            val ur = if (Build.VERSION.SDK_INT >= 24) runCatching { t.underrunCount }.getOrDefault(-1) else -1
            val underran = ur >= 0 && monUnderLast >= 0 && ur > monUnderLast
            if (ur >= 0) monUnderLast = ur
            val output = monitorOutput
            if (output != null) {
                val before = output.dropped
                val ok = output.offer(mono, n, head, underran) { data, offset, size ->
                    t.write(data, offset, size, AudioTrack.WRITE_NON_BLOCKING)
                }
                if (!ok && monTrack === t) setMonitor(false)
                if (output.dropped > before) {
                    aecMonDrop += output.dropped - before
                    aecMonPartial++
                }
            } else {
                // round16: when the playback head has not moved yet (the first tens of ms of a new AudioTrack) do not pre-fill and write a limited amount, pre-fill once it moves; the queue within 300 ms after the start does not count in the stats
                monQ.plan(queued, underran, n, headMoving = head > 0)
                var pre = monQ.prefill
                while (pre > 0) {
                    val zw = t.write(monZeros, 0, minOf(pre, monZeros.size), AudioTrack.WRITE_NON_BLOCKING)
                    if (zw <= 0) break
                    aecAlign.writeZeros(zw); pre -= zw
                }
                val off = monQ.skip.coerceIn(0, n)
                val w = t.write(mono, off, n - off, AudioTrack.WRITE_NON_BLOCKING)
                if (w < 0) setMonitor(false)
                else {
                    // 2.1.1-alpha.6: the software AEC reference only records samples actually written to the ear return (those not written when the buffer is full are not played, previously n were recorded anyway and the reference gradually drifted from the real playout)
                    if (w < n - off) { aecMonDrop += (n - off - w).toLong(); aecMonPartial++ }
                    // Record regardless of whether AEC is on (it records this AudioTrack's frame number, and queueing and alignment rely on it)
                    if (w > 0) aecAlign.write(mono, off, w)
                }
            }
        }
        val done = synchronized(capLock) {
            val c = capturePreview ?: return@synchronized null
            val output = outRing.stats()
            val playedPosition = output.written - output.queued
            if (c.append(mono, n, engGen, playedPosition, micRing.overwrittenSamples, outRing.overwrittenSamples)) {
                // A suspended UI may send "release" after the sample limit played the preview.
                if (c.releaseAt >= 0) capturePreview = null
                c
            } else null
        }
        done?.let { finishPreview(it) }
    }

    private fun playPreview(pcm: ShortArray, count: Int) {
        Thread({
            var track: AudioTrack? = null
            try {
                slog('I', "recording preview playback started ${count * 1000 / SR}ms")
                val t = newMediaTrack(200).also { track = it }
                t.play()
                aecPrevRef.clear(); previewPlaying = true
                var o = 0
                while (o < count) {
                    val w = t.write(pcm, o, minOf(4800, count - o)); if (w <= 0) break
                    if (tuneAec != 0) aecPrevRef.write(pcm, o, w)   // software AEC reference: preview playback (also in the shell process)
                    o += w
                }
                var head = monHead(t)
                val deadline = android.os.SystemClock.elapsedRealtime() + t.bufferSizeInFrames * 1000L / SR + 1000L
                while (head in 0 until o.toLong() && android.os.SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(10); head = monHead(t)
                }
                if (head < 0L) Thread.sleep(t.bufferSizeInFrames * 1000L / SR + 10L)
                // Less than one mixing period (≤40 ms) short is the normal tail of a stream-mode AudioTrack, stop() in finally plays it: only noted
                when (com.taocrypt.micmask.PreviewDrain.judge(head, o, count, SR)) {
                    com.taocrypt.micmask.PreviewDrain.Verdict.OK -> {}
                    com.taocrypt.micmask.PreviewDrain.Verdict.TAIL -> slog('I', "preview ended: play head ${if (head >= 0) "${(o - head) * 1000 / SR}ms before the end" else "unreadable"} (less than one mixing period, played on stop) head=$head written=$o")
                    com.taocrypt.micmask.PreviewDrain.Verdict.SHORT -> slog('W', "preview: the play head didn't confirm all samples head=$head written=$o captured=$count")
                }
            } catch (t: Throwable) { slog('E', "preview playback failed", t) }
            finally { runCatching { track?.stop() }; runCatching { track?.release() }; previewPlaying = false; aecPrevRef.clear() }
        }, "preview").start()
    }

    /**
     * Live path: record the real mic in the shell (uid 2000) process -> pitch shift -> write into the injection channel.
     * A non-app uid is not affected by the 'background app recording is muted' policy (inferred), so when QQ/WeChat is recording in the foreground the real mic can still be obtained here.
     */
    /** liveLoop0 exited because the Java heap was exhausted and must reopen after releasing caches (without disarm) */
    @Volatile private var oomRestart = false

    /**
     * round7 N2: live voice-changing main loop wrapper. When the main loop hits OOM (vivo V2425A: once the heap is full liveLoop cannot even allocate 16 bytes, and voice changing stops silently)
     * first drop the inference engine's large caches (retrieval index etc.), GC, then reopen the recording / injection loop once; only a second OOM stops it, with a clear message.
     */
    private fun liveLoop() {
        var oomTries = 0
        while (true) {
            oomRestart = false
            liveLoop0()
            if (!oomRestart) { if (running) holdSilence(); return }
            if (!running) return
            oomTries++
            val freed = engine?.trimMemory().orEmpty()
            System.gc()
            if (oomTries > 1) {
                lastError = "The injection process ran out of memory and voice changing has stopped. Use Stop injection in the settings, then start again"
                micHint = lastError
                slog('E', "live voice-changing main loop out of memory for the #$oomTries time (heap ${heapLine()}), stopping voice changing")
                holdSilence()
                return
            }
            slog('W', "live voice-changing main loop out of memory: inference caches released (${freed.ifEmpty { "none" }}), heap ${heapLine()}, reopening the recording / injection loop")
        }
    }

    private fun liveLoop0() {
        val c = shellCtx
        var rec: android.media.AudioRecord? = null
        var watchdog: Thread? = null
        // Recovery can keep running=true while tearing down this session.
        val watchdogStop = java.util.concurrent.atomic.AtomicBoolean()
        try {
            resetLiveWrite(); leakSinceNs = 0L; leakFlag = false
            avoidVoip = false; ownLoopReq = 0; ownLoopTries = 0; ownLoopLastNs = 0L; micShareTried.clear(); micShareGaveUp = false; shareRetakeNs = 0L; p1cDone.clear()
            val minBuf = android.media.AudioRecord.getMinBufferSize(SR,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val bufBytes = maxOf(minBuf, SR / 50 * 2 * 2)
            val log: (Char, String) -> Unit = { lv, m -> slog(lv, m) }
            /** Build the recording + AEC/NS + start; returns null on failure (lastError already written) */
            fun openRec(): android.media.AudioRecord? {
                // Regular Builder -> on failure native_setup fallback (vivo etc. ROMs modified the constructor); recCompat = force the fallback, for testing
                // Auto scope and cannot exclude itself: the shell records the real mic with VOICE_PERFORMANCE, which is not in the takeover list
                if (scopeAll && autoNoExclude && Build.VERSION.SDK_INT >= 29 && liveSource != 10) { slog('I', "recording source changed to VOICE_PERFORMANCE (to avoid recording the injected sound)"); liveSource = 10 }
                // alpha.18: this session has confirmed that source 7 shares the input with the target and leaks into the injection channel -> no fallback / restore goes back to source 7 any more
                if (avoidVoip && liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION) {
                    // round8 P1-a: vivo no longer switches to a fixed src 1 (sharing an input with src 1 commonly used by the recorder / Douyin would cross-talk again), prefer 9 then 6
                    val a = avoidSrc()
                    slog('I', "source switch [avoid call source]: confirmed this time that own source 7 conflicts with the target (leaks into the injection channel / preempted and muted), using recording source $a (${if (a == 1) "raw microphone" else if (a == 9) "unprocessed recording" else "voice recognition source"}, body mic specified)")
                    liveSource = a
                    if (a != 1 && !agc.enabled) agcFor(a, lvlHist.maxOrNull()?.takeIf { it > -60f } ?: -32f)
                }
                var res = ShellAudioRecord.create(liveSource, SR, bufBytes, c, recCompat, log)
                if (res.rec == null && !(scopeAll && autoNoExclude) && liveSource != android.media.MediaRecorder.AudioSource.MIC) {
                    slog('W', "recording source $liveSource failed to initialize, falling back to MIC")
                    liveSource = android.media.MediaRecorder.AudioSource.MIC
                    res = ShellAudioRecord.create(liveSource, SR, bufBytes, c, recCompat, log)
                }
                // alpha.10 (user screenshot 12-15: src 6 / src 1, normal and native_setup, all -20, then DISARM):
                // an app that has just been left (Douyin, screen recorder, call) often holds the microphone briefly, or privacy-sensitive recordings exclude each other → try a few more times, from the 2nd try on with the privacy-sensitive flag reversed
                if (res.rec == null) {
                    val firstSrc = liveSource
                    val oldPs = ShellAudioRecord.privacySensitive
                    for ((i, wait) in longArrayOf(300L, 800L, 1500L).withIndex()) {
                        if (!running) break
                        try { Thread.sleep(wait) } catch (_: InterruptedException) { break }
                        if (i >= 1 && Build.VERSION.SDK_INT >= 30) ShellAudioRecord.privacySensitive = !oldPs
                        slog('W', "creating the recording failed, trying again in ${wait}ms (try ${i + 1} of 3, source $firstSrc, privacy-sensitive=${ShellAudioRecord.privacySensitive})")
                        res = ShellAudioRecord.create(firstSrc, SR, bufBytes, c, recCompat, log)
                        if (res.rec == null && firstSrc != android.media.MediaRecorder.AudioSource.MIC && !(scopeAll && autoNoExclude))
                            res = ShellAudioRecord.create(android.media.MediaRecorder.AudioSource.MIC, SR, bufBytes, c, recCompat, log)
                                .also { if (it.rec != null) liveSource = android.media.MediaRecorder.AudioSource.MIC }
                        else if (res.rec != null) liveSource = firstSrc
                        if (res.rec != null) { slog('I', "the recording worked on a later try (no. ${i + 1}, source $liveSource)"); break }
                    }
                    if (res.rec == null) ShellAudioRecord.privacySensitive = oldPs
                }
                recPath = res.path
                val r = res.rec
                if (r == null || r.state != android.media.AudioRecord.STATE_INITIALIZED) {
                    runCatching { r?.release() }
                    lastError = if (res.error.contains("-20") || res.error.contains("Cannot create AudioRecord"))
                        "Couldn't open the microphone: the system refused the recording (${res.error}). Usually another app is using the microphone (call, screen recording, live stream, voice input), or Shizuku's permission has expired. Close the app that uses the microphone, activate Shizuku again and retry. If that doesn't help, export the log."
                    else "the shell recording could not be initialized (${res.error})"
                    return null
                }
                slog('I', "LIVE recording path=${res.path} force compat=$recCompat sdk=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER}/${Build.MODEL}")
                // Echo cancellation / noise reduction: sound from the speaker is recorded by the real mic, remove it with the system (mostly Qualcomm hardware) AEC
                val sid = r.audioSessionId
                runCatching { aec?.release() }; runCatching { ns?.release() }
                aec = if (android.media.audiofx.AcousticEchoCanceler.isAvailable())
                    runCatching { android.media.audiofx.AcousticEchoCanceler.create(sid)?.apply { enabled = true } }.getOrNull() else null
                ns = if (android.media.audiofx.NoiseSuppressor.isAvailable())
                    runCatching { android.media.audiofx.NoiseSuppressor.create(sid)?.apply { enabled = true } }.getOrNull() else null
                slog('I', "LIVE echo cancellation available=${android.media.audiofx.AcousticEchoCanceler.isAvailable()} enabled=${aec?.enabled} system noise suppression effect enabled=${ns?.enabled} (recording source=$liveSource)")
                // Speaker echo loop (vivo A16): when system AEC creation fails (status -1, enabled=null) source 7 cannot be treated as 'already has system echo cancellation'
                sysAecOn = aec?.let { e -> runCatching { e.enabled }.getOrDefault(false) } == true
                sysAecWarned = false
                // Specify the real mic: on Xiaomi A13 its own recording was measured being routed to the injection channel (device 25 remote submix), recording silence and also fighting the target app for the channel
                runCatching {
                    slog('I', "input microphone selection=${listOf("auto", "body mic", "headset mic", "Bluetooth headset").getOrElse(tuneMic) { "?" }}")
                    val want = pickMic(true)
                    curMicId = want?.id ?: -1
                    curMicBt = want != null && want.type in BT_IN_TYPES
                    if (curMicBt) btEnable()
                    // 2.1.4-alpha.2 B3: this time no Bluetooth mic was specified (no Bluetooth headset mic found so it fell back to auto / the input channel was changed), but the call link opened earlier for Bluetooth is still open -> withdraw it,
                    // so the headset does not stay in call mode (mono) while the recording actually uses the body mic (22:33:11 log). Not withdrawn while the link is being rebuilt (B2)
                    else if ((btCommSet || btScoStarted) && btPendingNs == 0L)
                        btRestore(if (tuneMic == 3) (if (btParked) "on-demand holding: the target is not recording" else "no Bluetooth headset microphone found, back to automatic") else "the input channel is not a Bluetooth headset")
                    if (want != null) slog('I', "LIVE specified input device ${want.type}/${want.productName} → ${r.setPreferredDevice(want)}")
                }
                try { r.startRecording() } catch (e: SecurityException) {
                    // HyperOS refuses to read a system setting inside startRecording (package name android doesn't match the uid) → seed the settings provider and try once more
                    if (!SettingsSeed.isPkgUidMismatch(e)) throw e
                    // Only after exactly this exception (other phones aren't affected); later reads of system settings in this process use the seeded provider too
                    hiddenApiOnce
                    slog('W', "the system refused to start recording (package name and uid don't match when reading a setting, HyperOS enterprise check): ${describe(e)}; seeding the settings provider (${SettingsSeed.seed()}) and trying again")
                    r.startRecording()
                    slog('I', "start of recording: the second try worked")
                }
                if (tuneMic == 3) Thread({ runCatching { Thread.sleep(600) }; if (curRec === r || curRec == null) logRoute(r, "Bluetooth headset: ") }, "bt-route").apply { isDaemon = true; start() }
                lastReadNs = System.nanoTime()
                val rd = runCatching { r.routedDevice }.getOrNull()
                slog(if (rd?.type == android.media.AudioDeviceInfo.TYPE_REMOTE_SUBMIX) 'W' else 'I', "LIVE start: src=$liveSource semis=$liveSemis dev=${rd?.type}/${rd?.productName}" +
                    (if (rd?.type == android.media.AudioDeviceInfo.TYPE_REMOTE_SUBMIX) " (the injection channel was recorded!)" else ""))
                return r
            }
            // Concurrent recording arbitration: the system lets only the 'topmost / most recently started' one through, and whoever opens later between us and the foreground TT wins (measured on realme uid 2000).
            // Only register ourselves as an accessibility uid (not taking part in arbitration) + VOICE_RECOGNITION when the target app is muted; on vivo registering right from the start records silence (measured in test9)
            a11yFailed = false; a11yPrevSrc = -1; a11yIdle = 0
            // alpha.6: on non-vivo models register the accessibility uid + recording source 6 right from the start. Waiting for the target app to be muted before switching takes 0.2-1.3 s,
            // and a short WeChat voice message cannot wait that long (M332BF log); source 6 was measured usable on realme test9 and Xiaomi 2604FRK1EC. On vivo registering from the start records silence, so the delayed switch is still used
            // alpha.7: choose by scenario -- on speaker and in a call (mode=IN_COMMUNICATION/IN_CALL, no headset) source 6 has no echo cancellation and easily howls,
            // so keep the original recording source (mostly call source 7 with AEC) and fall back to the original delayed switch once muted; switch back to source 6 after the call ends or a headset is plugged in
            val isVivo = Build.MANUFACTURER.equals("vivo", true) || Build.BRAND.equals("vivo", true) || Build.BRAND.equals("iqoo", true)
            val preOk = !isVivo && Build.VERSION.SDK_INT >= 29 && liveSource != 10 && !(scopeAll && autoNoExclude)
            fun headsetOut(): Boolean = runCatching {
                val t = setOf(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* TYPE_BLE_HEADSET（API 31） */)
                (am ?: return@runCatching false).getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any { it.type in t }
            }.getOrDefault(false)
            // round7 N8: only network calls (mode 3). Carrier phone calls (mode 2) do not switch the recording source (switching source back and forth while the Xiaomi recorder records a call would disturb the call recording)
            fun echoRisk(): Boolean = runCatching {
                val m = am?.mode
                m == android.media.AudioManager.MODE_IN_COMMUNICATION && !headsetOut()
            }.getOrDefault(false)
            var preOn = false; var preRevoked = false; var riskSec = 0; var safeSec = 0
            /** round10: on speaker call fallback another source was used to avoid source 7 -> remember the user's original recording source, and when switching back to accessibility it is still used as the 'original recording source' */
            var preOrigSrc = -1
            /** round10: moment the target was last seen recording (for debouncing the switch back to accessibility recording) */
            var tgtRecLastNs = 0L
            // round7 N4: level check for the start-of-session accessibility recording (source 6). On Xiaomi etc. source 6 gain is very low (block level p90 only -43~-46 dB, source 7 is -19~-22),
            // so most speech is below the AI silence threshold (-60 dB) and skipped as silence. If the peak is below -40 dB during the first 5 s with voice after the start -> turn on auto gain (adaptive, limit +30 dB, with noise gate)
            var preChkSec = -1; var prePeak = -200f; var preAgc = false
            /** At the start (or after a call ends) switch to accessibility recording + source 6, without rebuilding the recording (the caller is responsible) */
            fun preEnable(why: String): Boolean {
                if (!a11yBoost(true)) return false
                a11yPrevSrc = if (preOrigSrc >= 0) preOrigSrc else liveSource
                preOrigSrc = -1
                slog('I', "$why: recording source $liveSource → 6 (accessibility recording)")
                liveSource = 6; a11yChkSec = -1; preOn = true; preRevoked = false
                preChkSec = 0; prePeak = -200f
                a11yThread?.interrupt()
                a11yThread = Thread({ try { while (true) { Thread.sleep(3000); a11yBoost(true, quiet = true) } } catch (_: InterruptedException) {} }, "a11y-keep").apply { isDaemon = true; start() }
                return true
            }
            /** Open the own recording (at the start or when Link changes from receive-only to bidirectional): includes the start-of-session accessibility pre-registration; returns false on failure (lastError already written) */
            fun startMic(): Boolean {
                if (preOk && !preOn && !preRevoked) {
                    if (echoRisk()) { preRevoked = true; slog('I', "on speaker and in a call, keeping recording source $liveSource (echo cancellation), switching to accessibility recording when muted") }
                    else preEnable("accessibility recording from the start (not a vivo phone, ${if (headsetOut()) "headphones connected" else "not in a call"})")
                }
                val r = openRec() ?: return false
                rec = r; curRec = r
                return true
            }
            /** Close the own recording (Link changes from bidirectional back to receive-only): withdraw the accessibility registration, restore the recording source, release the recording and system AEC/NS */
            fun stopMic(why: String) {
                curRec = null
                a11yThread?.interrupt(); a11yThread = null
                if (a11yOn) a11yBoost(false)
                if (a11yPrevSrc >= 0) liveSource = a11yPrevSrc
                a11yPrevSrc = -1; a11yFailed = false; a11yChkSec = -1; a11yIdle = 0; tgtSilSec = 0
                preOn = false; preRevoked = false; riskSec = 0; safeSec = 0; preChkSec = -1; preAgc = false
                runCatching { rec?.stop() }; runCatching { rec?.release() }; rec = null
                runCatching { aec?.release() }; runCatching { ns?.release() }; aec = null; ns = null; sysAecOn = false
                micHint = ""; agc.stop()
                slog('I', "Link: $why, closing the own mic (to avoid the system muting the target app)")
            }
            micHint = ""; recRebuilds = 0; btFellBack = false; btParked = false; btPendingNs = 0L
            tgtOpenAtNs = 0L; silFastAgeMs = -1L; twStartNs = 0L; twEng = null
            echoReset()
            // Link receive-only: do not open the own mic, the injection loop is driven by a monotonic clock in 10 ms frames
            var noMicSince = 0L
            var biWarned = false; var biSilSec = 0
            if (linkRxOnly()) {
                slog('I', "Link: receive only, not opening the own mic (to avoid the system muting the target app), injection driven by a monotonic clock at 10 ms/frame")
            } else {
                if (liveExternal && linkRx) slog('W', "Link: bidirectional (receive injection + send own mic), the own mic must be opened; the system may mute the target app through concurrent recording arbitration, keeping the accessibility fallback")
                if (!startMic()) return
            }
            // Watchdog: if no mic data can be read for 0.6 s (stream invalid, route switched, audio service restarted) stop the current recording and let the main loop rebuild
            tgtOpenNs.set(0L)
            watchdog = Thread({
                var micChk = 0
                var tgtPrev = -1
                var btIdleSince = 0L
                while (running && !watchdogStop.get()) {
                    runCatching { Thread.sleep(200) }
                    if (!running || watchdogStop.get()) break
                    // Chosen apps: a clone uid of a target shows up while recording (not in the rule yet) → add it to the rule; done before counting the recordings, so it already counts as a target in this round
                    runCatching { cloneCheck() }.onFailure { slog('W', "checking for cloned apps failed: ${describe(it)}") }
                    // Target mic-open detection (AI external mode only): placed in the watchdog thread (once every 200 ms), not doing binder calls in the mic-reading / writing main loop.
                    // The first time only records the baseline: a target already recording when voice changing starts does not count as opening the mic
                    if (watchdogStop.get()) break
                    val rc = recCount()
                    if (watchdogStop.get()) break
                    tgtRecNow = rc
                    if (rc > 0) tgtRecSeenNs = System.nanoTime()
                    // alpha.8: tells the engine whether the target is recording (backlog handling keeps speech while the target isn't recording / within 2 s after it opened the mic); sending over Link isn't covered
                    if (liveExternal && !linkTap) engine?.noteTargetRec(rc)
                    if (liveExternal) {
                        if (tgtPrev == 0 && rc > 0) tgtOpenNs.set(System.nanoTime())
                    }
                    // phone15: target opens the mic (0 -> >=1) -> reset the fast re-take-over count; a mic opened by itself in call mode -> learn 'opens the mic by itself'
                    if (tgtPrev == 0 && rc > 0) {
                        retakeCount = 0; ownLoopTries = 0
                        if (micPinnedWarned) { micPinnedWarned = false; if (micHint.startsWith("目标应用被系统固定到机身麦")) micHint = "" }
                        tgtOpenAtNs = System.nanoTime()
                        runCatching { twBegin() }
                        val m0 = runCatching { am?.mode ?: -9 }.getOrDefault(-9)
                        if ((m0 == AudioManager.MODE_IN_COMMUNICATION || m0 == AudioManager.MODE_IN_CALL) && policy != null && !cycling) noteSelfOpen("microphone opened during a call while the injection was still in place", learn = true)
                    }
                    // 2.1.4-alpha.2 F1: write the window summary when the target stops recording; while recording, sample big-core frequency / foreground app every 1 s
                    if (tgtPrev > 0 && rc == 0) runCatching { twEnd() }
                    else if (rc > 0 && ++twTick >= 5) { twTick = 0; runCatching { twSample() } }
                    tgtPrev = rc
                    // 2.1.4-alpha.2 A1: own recording muted by the system within 2 s after the target opens the mic -> do not wait for the per-second count to reach 2 s, notify the mic-reading thread to handle it immediately (same branches as the per-second check: in-process feeding switches to non-privacy -> switch to accessibility -> rebuild).
                    // The watchdog already queries the recording sessions every 200 ms here, so it checks the own muted state one more time; not reported while rebuilding (curRec=null) or when a rebuild happened within the last 1 s (including ones triggered by a read error in this watchdog)
                    val openAt = tgtOpenAtNs
                    if (openAt != 0L && Build.VERSION.SDK_INT >= 29) {
                        val nowO = System.nanoTime()
                        val age = (nowO - openAt) / 1_000_000
                        val r0 = curRec
                        if (age > TargetOpenRules.SIL_FAST_WINDOW_MS || rc <= 0) tgtOpenAtNs = 0L
                        else if (r0 != null && silFastAgeMs < 0) {
                            val silNow = runCatching {
                                val sid = r0.audioSessionId
                                am?.activeRecordingConfigurations?.firstOrNull { it.clientAudioSessionId == sid }?.isClientSilenced == true
                            }.getOrDefault(false)
                            val sinceRb = if (lastRecRebuildNs == 0L) Long.MAX_VALUE else (nowO - lastRecRebuildNs) / 1_000_000
                            if (TargetOpenRules.fastSilence(age, silNow, sinceRb)) { silFastAgeMs = age; tgtOpenAtNs = 0L }
                        }
                    }
                    // phone15: injection cross-talk detection (while the target is recording, check the route every 200 ms, and quickly re-take-over on anomaly)
                    if (rc > 0) {
                        val m1 = runCatching { am?.mode ?: -9 }.getOrDefault(-9)
                        // round7 N8: carrier phone calls (mode 2) go through the baseband, no cross-talk detection / fast re-take-over
                        if (m1 != AudioManager.MODE_IN_CALL) routeCheck(m1 == AudioManager.MODE_IN_COMMUNICATION, curRec)
                    } else { leakSinceNs = 0L; leakFlag = false }
                    val r = curRec ?: continue
                    // 2.1.4-alpha.2 B2: on-demand holding. Target stops recording for 3 s -> release the call link (headset returns to media mode, video / music restore stereo), recording falls back to the body mic;
                    // target opens the mic -> immediately reopen the call link, during link setup (0.3-1 s) keep using the body mic as a stand-in, once the communication device is Bluetooth and 0.5 s has passed (waiting at most 1.5 s) switch to the Bluetooth mic.
                    // The recording is not rebuilt (the preferred device is changed like when a headset is plugged / unplugged midway), so it does not stack with A1's mic-open mute rebuild / the watchdog rebuild
                    if (tuneBtLazy && tuneMic == 3 && !btFellBack) {
                        val nowB = System.nanoTime()
                        if (rc > 0) btIdleSince = 0L else if (btIdleSince == 0L) btIdleSince = nowB
                        val idleMs = if (btIdleSince == 0L) 0L else (nowB - btIdleSince) / 1_000_000
                        if (curMicBt && TargetOpenRules.btShouldPark(true, true, btFellBack, rc, idleMs, btParked)) {
                            btParked = true; btPendingNs = 0L
                            runCatching {
                                btRestore("on-demand holding: target stopped recording ${idleMs}ms ago")
                                val alt = pickMic(false)
                                if (alt != null) {
                                    curMicId = alt.id; curMicBt = false
                                    slog('I', "on-demand holding: target stopped recording for ${idleMs}ms, releasing the Bluetooth call link, recording falls back to ${alt.type}/${alt.productName} ${r.setPreferredDevice(alt)} (headset returns to media mode, video / music restore stereo)")
                                }
                            }
                        }
                        if (btParked && rc > 0 && btPendingNs == 0L) {
                            btPendingNs = nowB
                            val ok = btEnable()
                            slog('I', "on-demand holding: target opened the mic, reopening the Bluetooth call link (${if (ok) "initiated" else "failed, left to the reselection each second"}), body mic stands in while the link is being set up")
                            if (!ok) { btParked = false; btPendingNs = 0L }
                        }
                        val pend = btPendingNs
                        if (pend != 0L) {
                            val el = (nowB - pend) / 1_000_000
                            val commBt = Build.VERSION.SDK_INT < 31 || runCatching { am?.communicationDevice?.type in BT_IN_TYPES }.getOrDefault(false)
                            if (TargetOpenRules.btSwitchNow(el, commBt)) {
                                btParked = false; btPendingNs = 0L
                                runCatching {
                                    val bt = pickMic(false)
                                    if (bt != null && bt.type in BT_IN_TYPES) {
                                        curMicId = bt.id; curMicBt = true
                                        slog('I', "on-demand holding: call link ${if (commBt) "ready" else "wait timed out"} (${el}ms after mic open), recording switched to Bluetooth mic ${bt.productName} ${r.setPreferredDevice(bt)}")
                                        Thread({ runCatching { Thread.sleep(600) }; logRoute(r, "Bluetooth headset: ") }, "bt-route").apply { isDaemon = true; start() }
                                    } else slog('W', "on-demand holding: no Bluetooth headset mic found after reopening the call link, continuing with ${bt?.type}/${bt?.productName}")
                                }
                            }
                        }
                    } else if (btParked || btPendingNs != 0L) {
                        // switch off / input channel changed / already fell back: clear the on-demand state and leave it to the per-1-s reselection below
                        btParked = false; btPendingNs = 0L; btIdleSince = 0L
                    }
                    // Headset plugged / unplugged midway: every 1 s reselect by the 'input microphone' setting, and if it changed switch the recording's preferred device (the recording is not rebuilt)
                    if (++micChk >= 5) {
                        micChk = 0
                        runCatching {
                            val want = pickMic(false)
                            val id = want?.id ?: -1
                            if (id != curMicId && want != null) {
                                val wasBt = btCommSet || btScoStarted
                                val isBt = want.type in BT_IN_TYPES
                                // phone15: Bluetooth headset disconnected -> fall back to auto and hint; reconnected -> reopen the call link and switch back to Bluetooth
                                if (wasBt && !isBt) {
                                    if (tuneMic == 3 && !btFellBack) {
                                        btRestore("Bluetooth headset disconnected")
                                        micHint = "蓝牙耳机已断开，输入已回退自动"
                                        slog('W', "Bluetooth headset disconnected → input back to automatic (${want.type}/${want.productName})")
                                    } else btRestore("input channel changed to ${listOf("automatic", "phone microphone", "headset microphone").getOrElse(tuneMic) { "?" }}")
                                }
                                if (isBt) { btEnable(); if (micHint.startsWith("蓝牙耳机已断开")) micHint = "" }
                                curMicId = id; curMicBt = isBt
                                slog('I', "input device changed → ${want.type}/${want.productName} ${r.setPreferredDevice(want)}")
                                if (isBt) Thread({ runCatching { Thread.sleep(600) }; logRoute(r, "Bluetooth headset: ") }, "bt-route").apply { isDaemon = true; start() }
                            }
                        }
                    }
                    val nowW = System.nanoTime()
                    // 2.1.1-alpha.6: cannot read != cannot write. While the injection write (or rebuilding the injection track) is stuck, the main loop is not reading the mic at all,
                    // so stopping the recording is useless (in alpha.4 after entering a game writeMax=38897ms and the watchdog falsely reported 64 times): only log once, do not stop / rebuild the recording
                    val wb = outBusySinceNs
                    if (wb != 0L && nowW - wb > 500_000_000L && rc == 0) {
                        lastReadNs = nowW   // round7 N11: target not recording and injection not being drained is normal idle: do not report stuck, do not stop the recording
                    } else if (wb != 0L && nowW - wb > 500_000_000L) {
                        if (!wdWriteLogged) {
                            wdWriteLogged = true
                            slog('W', "watchdog: injection write stuck for ${(nowW - wb) / 1_000_000}ms (not a mic problem, not stopping / rebuilding the recording)${audioSnapshot()}")
                        }
                        lastReadNs = nowW
                    } else if (nowW - lastReadNs > 600_000_000L) {
                        wdWriteLogged = false
                        micHint = "没有收到麦克风数据，正在重建录音"
                        slog('W', "no mic data for 0.6 s, stopping the current recording to rebuild")
                        lastReadNs = System.nanoTime()
                        runCatching { r.stop() }
                    } else if (wb == 0L) wdWriteLogged = false
                }
            }, "micmask-mic-watchdog").apply { isDaemon = true; start() }
            var rebuildWindow = System.currentTimeMillis()
            var swRebuilds = 0
            /**
             * Rebuild the recording: mic-failure kinds (read error, digital silence, etc.) at most 9 times within 1 minute, only beyond that is voice changing ended.
             * round8 P1-b: source-switch rebuilds with [count]=false (switching plan because the target is muted, cross-talk source switch, own pure-silence source switch, etc.) do not count towards this limit,
             * there is a separate safety cap of 30 per minute, to prevent the source-switch logic itself from running away
             */
            fun rebuildRec(why: String, count: Boolean = true): Boolean {
                val now = System.currentTimeMillis()
                if (now - rebuildWindow > 60_000L) { rebuildWindow = now; recRebuilds = 0; swRebuilds = 0 }
                if (count) { if (++recRebuilds > 9) { lastError = "The microphone failed again and again ($why), stopped"; return false } }
                else if (++swRebuilds > 30) { lastError = "The recording method kept changing ($why), stopped"; return false }
                slog('W', "rebuilding recording ($why)" + if (count) "#$recRebuilds" else "(source switch, not counted towards the failure limit; source switch #$swRebuilds this minute)")
                // alpha.18: during the rebuild (stop the old recording + 150 ms + open the new recording, about 200-400 ms) the main loop does not write the injection track, so the target would see an underrun / timestamp jump.
                // Start a bridge thread that keeps writing at a 10 ms cadence: in AI external mode first take the already voice-changed sound from the output buffer, and if none pad with +-2 LSB dither (do not write pure 0, WeChat treats it as a recording anomaly)
                val bridgeStop = java.util.concurrent.atomic.AtomicBoolean(false)
                val bridgeN = java.util.concurrent.atomic.AtomicInteger(0); val bridgeVoiced = java.util.concurrent.atomic.AtomicInteger(0)
                val bridge = if (rec == null || !running) null else Thread({
                    val n = SR / 100
                    val mono = ShortArray(n); val bytes = ByteArray(n * FRAME_BYTES); val fb = FloatArray(n)
                    var next = System.nanoTime()
                    while (!bridgeStop.get() && running) {
                        val k = if (liveExternal) outRing.read(mono, 0, n) else 0
                        if (k > 0) bridgeVoiced.addAndGet(k)
                        bridgeOut(mono, fb, k)
                        for (i in 0 until n) {
                            val v = mono[i].toInt(); val o = i * FRAME_BYTES
                            val lo = (v and 0xff).toByte(); val hi = ((v shr 8) and 0xff).toByte()
                            bytes[o] = lo; bytes[o + 1] = hi; bytes[o + 2] = lo; bytes[o + 3] = hi
                        }
                        if (!writeOutLive(bytes, mono)) break
                        bridgeN.incrementAndGet()
                        next += 10_000_000L
                        val d = next - System.nanoTime()
                        if (d > 0) java.util.concurrent.locks.LockSupport.parkNanos(d) else if (d < -100_000_000L) next = System.nanoTime()
                    }
                }, "micmask-rec-bridge").apply { isDaemon = true; start() }
                val tb0 = System.nanoTime()
                try {
                    curRec = null
                    runCatching { rec?.stop() }; runCatching { rec?.release() }
                    rec = null
                    runCatching { Thread.sleep(150) }
                    if (!running) return false
                    rec = openRec() ?: return false
                    curRec = rec
                } finally {
                    bridgeStop.set(true); runCatching { bridge?.join(1000) }; if (bridge?.isAlive == true) slog('W', "rebuilding recording: bridge write did not exit within 1 s (injection write stuck?)")
                    if (bridge != null) slog('I', "bridge wrote ${bridgeN.get() * 10}ms during the recording rebuild (of which voice-changed ${bridgeVoiced.get() * 1000 / SR}ms, the rest dither), rebuild took ${(System.nanoTime() - tb0) / 1_000_000}ms")
                }
                lastReadNs = System.nanoTime()
                lastRecRebuildNs = System.nanoTime()
                return true
            }
            var zeroFrames = 0
            // fb1840: while all is zero, ask once per full second for system mute / target recording ([MicZeroHint]); zeroTgtSec = seconds in a row during which the target kept recording
            var zeroTgtSec = 0; var zeroHinted = false; var zeroQuietLogs = 0
            // round11 P0: Bluetooth headset mic all-zero judgment (0 = observing, 1 = rebuilt once, 2 = finished: has voice / already fell back)
            var btStage = 0; var btWin = 0; var btNz = 0; var btPrevSrc = -1
            // alpha.6: what was recorded was flat digital silence all along (vivo V2148A 2.0.0: shell recording source 7 stayed at a constant -87 dB for over ten minutes, unchanged even when speaking) -> switch recording sources in turn.
            // Criterion: max level < -84 dB for 10 consecutive seconds with fluctuation <= 1.5 dB; a real noise floor fluctuates (Xiaomi source 7 jumps between -80 and -85 when silent)
            // Pure 0 (-120 dB) does not count: call noise reduction outputs all 0 when not speaking anyway (2410DPN6CC), that is the business of the muted-by-system detection
            var stuckSec = 0; var stuckMax = -200f; var stuckMin = 0f; val stuckTried = LinkedHashSet<Int>(); var stuckOrig = -1; var stuckGaveUp = false
            var stuckT = System.nanoTime()
            var lastTgtSil: Boolean? = null
            // Muted-by-system detection (checked in both AI / normal modes): muted for 2 consecutive seconds and not currently the raw microphone -> rebuild once with the raw microphone
            var silChkT = System.nanoTime(); var silSec = 0
            var diagSec = 0
            var callSec = 0; var callCycled = false; var callOffSec = 0; var lastMode = -99
            // fb1840: once "the target recorded within the last 10 s" was seen in this stretch of call mode it keeps counting (it used to be recalculated every second and fell back to 5 / 2 s when the 10 s ran out while waiting)
            var callRecent = false
            // 0 DEFAULT、1 MIC、5 CAMCORDER、6 VOICE_RECOGNITION、9 UNPROCESSED、10 VOICE_PERFORMANCE
            val silOrder = intArrayOf(1, 6, 5, 9, 10, 0); var silTry = 0; val silTried = LinkedHashSet<Int>(); var silGood = true
            // ---- alpha.18: when the target is muted by the system, switch source by plan (replaces 'switch to accessibility source 6, fall back to source 7 if the level is low')
            // vivo V2329A measurements (rec-silent2 / douyin-silent): with own source 7 the system recorder (src 1) is muted as soon as it starts recording; after switching to source 6 + accessibility the target is still muted within 4 s,
            // and source 6 block level is only -59~-64 dB (source 7 is -34~-37 dB), so whole blocks are skipped by the AI silence threshold (-60 dB); the old logic accordingly 'fell back to source 7', and the target stayed muted.
            // Now: try the plans in the plan table one by one, each plan watches for 3 s whether 'the target is unmuted', a low level is compensated with auto gain and no longer causes a fallback; if the own recording is pure silence / muted switch to the next one immediately;
            // only if all fail fall back to the original recording source and hint. A successful plan is persisted, and next time the target opens the mic with a non-call source it is used directly (prevention, saves 2 s of muting)
            val tsPlans = arrayOf(intArrayOf(1, 1), intArrayOf(6, 1), intArrayOf(9, 1), intArrayOf(1, 0))
            val tsNames = arrayOf("raw microphone + accessibility registration", "accessibility recording (voice recognition source)", "unprocessed recording + accessibility registration", "原始麦克风")
            // Original UI hint texts (for i18n_check, see the MicInjector status line)
            val tsHints = arrayOf("目标被系统静音，已切换方案：原始麦克风 + 无障碍登记", "目标被系统静音，已切换方案：无障碍录音",
                "目标被系统静音，已切换方案：未处理录音 + 无障碍登记", "目标被系统静音，已切换方案：原始麦克风")
            var tsPlan = -1; var tsChk = -1; val tsTried = LinkedHashSet<Int>(); var tsGaveUp = false
            // round8 P0-b (vivo): 'all ineffective' is recorded per app (uid), re-judged after the recording stops / the app changes; on non-vivo it is still tsGaveUp for the whole voice-changing session
            val tsGaveUpUids = HashSet<Int>(); var tgIdleSec = 0
            // round8 (vivo, non-call): when the target is muted first use the 2.1.0 approach (accessibility uid + source 6, fall back if the 3 s level is more than 15 dB lower than before the change),
            // only after this step fails enter the alpha.18 source-switch plan table. legacyOn = currently in the 2.1.0 judgment window; legacyDone = already gone through in this round
            var legacyOn = false; var legacyDone = false; var legacyPrev = -1
            // vivo plan order: only try sources different from the src 1 the target commonly uses (9, 6). round9 (alpha.21) removed the two src 1 plans:
            // src 1 would share the input with the recorder / Douyin, and the alpha.20 recorder plan table left the own recording on source 1 -> Douyin D1 cross-talked at the start and was moved to the real mic
            val tsOrder = if (vivoDev) intArrayOf(2, 1) else intArrayOf(0, 1, 2, 3)
            var tsRef = -32f; var tsOrig = -1; var tsOwnPk = -200f; var tsZero = 0; var tsIdle = 0
            var ownDeadSec = 0; var ownDeadSwitches = 0; var tsAppRec = false
            val tsFailOk = HashMap<String, Int>()
            val tsLearnFile = java.io.File(MODEL_DIR, "tgt_silence_plan.txt")
            var tsLearned = runCatching { tsLearnFile.readText().trim().substringBefore(' ').toInt() }.getOrDefault(-1).takeIf { it in tsPlans.indices } ?: -1
            agc.stop()
            fun tsKeep(on: Boolean) {
                a11yThread?.interrupt(); a11yThread = null
                if (!on) return
                // The accessibility list is overwritten by the system: re-register every 1 s; while the target is still muted do one extra arbitration recompute (at most once every 2 s)
                a11yThread = Thread({ try { while (true) { Thread.sleep(1000); a11yBoost(true, quiet = true); if (targetSilenced()) a11yKick(liveSource) } } catch (_: InterruptedException) {} }, "a11y-keep").apply { isDaemon = true; start() }
            }
            /** Switch to plan idx: 1 = rebuilt, 0 = plan unavailable (not switched), -1 = rebuild failed (end voice changing) */
            fun tsSwitch(idx: Int, why: String): Int {
                val pl = tsPlans[idx]; val old = liveSource
                tsTried += idx
                if (pl[1] == 1) { if (!a11yBoost(true)) { slog('W', "source switch [$why]: plan '${tsNames[idx]}' failed to register the accessibility uid, skipped"); return 0 } }
                else if (a11yOn) a11yBoost(false)
                tsKeep(pl[1] == 1)
                if (tsOrig < 0) { tsOrig = if (legacyPrev >= 0) legacyPrev else old; a11yPrevSrc = tsOrig; tsRef = lvlHist.maxOrNull()?.takeIf { it > -60f } ?: -32f }
                legacyOn = false
                slog('W', "source switch [$why]: plan '${tsNames[idx]}' recording source $old → ${pl[0]}, accessibility=${pl[1] == 1}, speech peak before the change ${"%.0f".format(tsRef)}dB; ${swCtx(rec)}")
                liveSource = pl[0]; tsPlan = idx; tsChk = 0; tsOwnPk = -200f; tsZero = 0; tsIdle = 0
                a11yKicks = 0; a11yKickLastNs = System.nanoTime() - 1_000_000_000L
                val g0 = if (pl[0] == android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION || (vivoDev && pl[0] == android.media.MediaRecorder.AudioSource.UNPROCESSED)) 20f else 6f
                agc.start(if (vivoDev && pl[0] != android.media.MediaRecorder.AudioSource.MIC) maxOf(tsRef, AGC_MIN_TARGET_DB) else tsRef, g0)
                slog('I', "auto gain: on, target speech peak ${"%.0f".format(agc.targetDb)}dB, initial +${"%.0f".format(minOf(g0, agc.maxGainDb))}dB(limit +${"%.0f".format(agc.maxGainDb)} dB${if (agc.maxGainDb < EchoPolicy.AGC_MAX_DEFAULT_DB) ", speaker limit" else ""}, noise gate = noise floor + 10 dB and > -80 dB, at most +6 dB outside the gate)")
                micHint = tsHints[idx]
                return if (rebuildRec("target muted, changing the method", count = false)) 1 else -1
            }
            /** round9 D1 (vivo): the target stopped recording and the plan cannot be judged -> fall back to the original recording source (round10: originally only avoidSrc() when it was source 7 and a conflict was confirmed), withdraw the accessibility registration. 1 = rebuilt, 0 = no need to switch, -1 = rebuild failed */
            fun tsRevert(what: String): Int {
                tsKeep(false); if (a11yOn) a11yBoost(false)
                val orig = if (tsOrig >= 0) tsOrig else if (legacyPrev >= 0) legacyPrev else if (a11yPrevSrc >= 0) a11yPrevSrc else liveSource
                // round10 (source 7 rule agreed by the user): when it cannot be judged, no longer always avoid source 7; avoid it only when own source 7 is confirmed to conflict with the target (shared input / preempted and muted), preserving the system echo cancellation for WeChat / QQ calls
                val back = if (orig == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && voip7Conflict()) avoidSrc() else orig
                slog('I', "source switch: target app stopped recording, $what cannot be judged, falling back to the original recording source: $liveSource → $back (original recording source $orig${if (back != orig) ", source 7 confirmed to conflict with the target, using a source that avoids source 7" else if (orig == 7) ", source 7 not confirmed to conflict with the target, keeping source 7" else ""}), withdrawing the accessibility registration; ${swCtx(rec)}")
                tsPlan = -1; a11yPrevSrc = -1; legacyPrev = -1; tsOrig = -1
                if (micHint.startsWith("目标被系统静音，已切换方案")) micHint = ""
                if (back == 9 || back == 6) { if (back != liveSource || !agc.enabled) agcFor(back, tsRef) } else agc.stop()
                if (back == liveSource) return 0
                liveSource = back
                return if (rebuildRec("the method can't be judged, back to the original source", count = false)) 1 else -1
            }
            /**
             * round16 P1-c: when the target is muted and source switching is entirely ineffective / known unsolvable, stop the own mic for 1 s for one diagnosis: whether the target is unmuted while the own mic is not recording
             * (to distinguish 'the own recording causes the other side to be muted by the system (concurrent recording arbitration)' from 'unrelated to the own recording'). Done only once per voice-changing session per target app;
             * not done during carrier phone / network calls; the target cannot receive sound at this moment anyway, and while the mic is stopped the injection keeps writing at a 10 ms cadence (what is left in the voice-changing buffer + dither), so the stream does not break.
             */
            fun micOffDiag(why: String) {
                val r0 = rec ?: return
                val mode = runCatching { am?.mode ?: -9 }.getOrDefault(-9)
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) { slog('I', "mic-stop diagnosis [P1-c]: skipped (audio mode $mode, in a call)"); return }
                val su = silencedTargetUids().filter { it !in p1cDone }
                if (su.isEmpty()) return
                p1cDone += su
                val pk = su.joinToString(",") { "${pkgOfUid(it)}(uid $it)" }
                val bStop = java.util.concurrent.atomic.AtomicBoolean(false)
                val br = Thread({
                    val n = SR / 100
                    val mono = ShortArray(n); val bytes = ByteArray(n * FRAME_BYTES); val fb = FloatArray(n)
                    var next = System.nanoTime()
                    while (!bStop.get() && running) {
                        val k = if (liveExternal) outRing.read(mono, 0, n) else 0
                        bridgeOut(mono, fb, k)
                        for (i in 0 until n) {
                            val v = mono[i].toInt(); val o = i * FRAME_BYTES
                            val lo = (v and 0xff).toByte(); val hi = ((v shr 8) and 0xff).toByte()
                            bytes[o] = lo; bytes[o + 1] = hi; bytes[o + 2] = lo; bytes[o + 3] = hi
                        }
                        if (!writeOutLive(bytes, mono)) break
                        next += 10_000_000L
                        val d = next - System.nanoTime()
                        if (d > 0) java.util.concurrent.locks.LockSupport.parkNanos(d) else if (d < -100_000_000L) next = System.nanoTime()
                    }
                }, "micmask-p1c-bridge").apply { isDaemon = true; start() }
                val t0 = System.nanoTime()
                var freedMs = -1L; var stillRec = true
                curRec = null   // the watchdog must not treat the mic stop as 'cannot read the mic'
                val stopped = runCatching { r0.stop() }.isSuccess
                try {
                    while (running && System.nanoTime() - t0 < 1_000_000_000L) {
                        runCatching { Thread.sleep(100) }
                        val nowSil = silencedTargetUids()
                        stillRec = recordingTargetUids().any { it in su }
                        if (su.none { it in nowSil }) { if (freedMs < 0) freedMs = (System.nanoTime() - t0) / 1_000_000 } else freedMs = -1L
                    }
                } finally {
                    val restarted = runCatching { r0.startRecording(); r0.recordingState == android.media.AudioRecord.RECORDSTATE_RECORDING }.getOrDefault(false)
                    bStop.set(true); runCatching { br.join(500) }
                    lastReadNs = System.nanoTime(); if (rec === r0) curRec = r0
                    val verdict = when {
                        !stopped -> "stopping the microphone failed, no conclusion"
                        !stillRec -> "the target stopped recording during the diagnosis, no conclusion"
                        freedMs >= 0 -> "the target was unmuted ${freedMs} ms after our microphone stopped → conclusion: our recording makes the system mute the target (it only lets one of them record). Use the in-process feed for such apps"
                        else -> "the target is still muted 1 s after our microphone stopped → conclusion: not caused by our recording (a recording rule of the system or phone maker for this app, a privacy switch, or another app holding the microphone)"
                    }
                    slog('W', "mic-stop diagnosis [P1-c] ($why): target $pk, recording source $liveSource; $verdict; restore own recording=${if (restarted) "ok" else "failed, rebuilding"}; ${recDetail()}")
                    if (!restarted) rebuildRec("resuming our recording after the microphone-stop diagnosis failed", count = false)
                }
            }
            fun tsGiveUp(why: String): Int {
                tsChk = -1
                micOffDiag(why)
                if (vivoDev) {
                    val su = silencedTargetUids()
                    tsGaveUpUids += su; tsGaveUpUids += recordingTargetUids()
                    // round9: apps still muted when 'all ineffective' are persisted by package name + system version, and next time they are muted the 2.1.0 approach and the plan table are skipped directly
                    tsFailSave(su.map { pkgOfUid(it) }, why)
                } else tsGaveUp = true
                tsKeep(false); if (a11yOn) a11yBoost(false)
                agc.stop()
                var back = if (tsOrig >= 0) tsOrig else liveSource
                // round8 P0-b (vivo): when own source 7 is known to share the input with the target (measured this time or voip_share.txt) do not fall back to source 7, use a source that avoids source 7
                if (vivoDev && back == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && (avoidVoip || voipShareKnown())) {
                    back = avoidSrc()
                    slog('I', "source switch [all ineffective]: own source 7 is known to share the input with the target, not falling back to source 7, using recording source $back")
                    agcFor(back, tsRef)
                }
                slog('W', "source switch [all ineffective]: $why; plans tried ${tsTried.joinToString(", ") { tsNames[it] }} all failed to unmute the target, falling back to recording source $back, ${if (vivoDev) "these apps (uid ${tsGaveUpUids.joinToString(",")}) will not be switched automatically again until they stop recording or the app changes" else "no more automatic switching this time"}; ${swCtx(rec)}")
                micHint = "目标仍被系统静音：已试过的录音方式都无法解除"
                tsPlan = -1; a11yPrevSrc = -1; legacyPrev = -1
                if (back == liveSource) return 0
                liveSource = back
                return if (rebuildRec("no source change helped, back to the original source", count = false)) 1 else -1
            }
            fun tsNextPlan(why: String): Int {
                for (i in tsOrder) {
                    if (i in tsTried) continue
                    val pl = tsPlans[i]
                    if (pl[0] == liveSource && (pl[1] == 1) == a11yOn) { tsTried += i; continue }
                    val r = tsSwitch(i, why); if (r != 0) return r
                }
                return tsGiveUp(why)
            }
            fun silWho(): String = runCatching {
                am?.activeRecordingConfigurations?.filter { it.clientAudioSessionId != (rec?.audioSessionId ?: -1) }
                    ?.joinToString(" ") { "src=${it.clientAudioSource}" + (runCatching { " uid=" + it.javaClass.getMethod("getClientUid").invoke(it) }.getOrDefault("")) }
            }.getOrNull().orEmpty().ifEmpty { "unknown app" }
            focusFeed.reset(); if (!liveExternal) focus.reset()   // AI: the engine resets it
            renewBleeper(); renewAlarm()
            rhythm.reset(); talk.reset(); cover.reset(); stumbles.clear(); val micLvl = VoiceLevel(); var sinceSpeech = 1000
            loop.reset(); shaper.reset(); fxLast?.let { shaper.set(shaperFx(it), fxSeed) }; inF.reset(); outF.reset(); monF.reset(); aiPitch.reset(); anon.reset(if (liveExternal) 8 else com.taocrypt.micmask.AnonMeter.STEP_S)   // AI: measure half as often, inference needs the CPU
            var shGrain = shaper.grainMs
            var shifter = PitchShifter(SR, shGrain)
            val hop = SR / 100            // 10 ms
            val inBuf = ShortArray(hop)
            // Software AEC: the processed result goes to aecBuf; detection logic (all-zero / digital silence / muted / level) keeps using the raw inBuf
            val aecBuf = ShortArray(hop); val aecRef = ShortArray(hop); val aecTmp = ShortArray(hop)
            var aecWhy: String? = "off"; var aecStatT = System.nanoTime(); var aecRunT = 0L
            aecMonDrop = 0L; aecMonPartial = 0; aecMonUnderBase = -1
            aecAlign.clearCounters(); monQ.clearStats(); aecDuck.reset(); aecDuck.clearStats(); aecPre.reset(); aecPre.clearCounters(); aecPreSeq = -1
            aecAlignSum = 0L; aecAlignN = 0; aecAlignMin = Long.MAX_VALUE; aecAlignMax = 0L
            aecTsFrames = 0; aecHeadFrames = 0; aecCapTsFrames = 0; aecCapEstFrames = 0
            aecTsLatSum = 0L; aecTsLatN = 0; aecTsLatMin = Long.MAX_VALUE; aecTsLatMax = 0L; aecTsDiffSum = 0L
            var duckChkT = 0L
            // Recording moment (for AEC reference alignment): AudioRecord.getTimestamp first, if unavailable estimate with CaptureClock from the read time
            val capClock = com.taocrypt.micmask.CaptureClock()
            val recTs = android.media.AudioTimestamp()
            var recTsOwner: android.media.AudioRecord? = null
            var recRead = 0L; var recTsFrame = -1L; var recTsNs = 0L; var recTsPoll = 0
            val outBytes = ByteArray(hop * FRAME_BYTES)
            val ext = ShortArray(hop)
            // De-popping (2.1.1-alpha.10): on an underrun ramp linearly from the last sample to 0 over 5 ms (previously a hard cut to 0, which clicked); the first 10 ms after restarting playback uses a cosine fade-in
            val declickN = SR / 200
            val rampIn = FloatArray(hop) { i -> (0.5 - 0.5 * Math.cos(Math.PI * (i + 0.5) / hop)).toFloat() }
            var lastExt = 0f; var fadeInNext = false
            // After the old backlog is trimmed on target mic open, the first 5 ms of the next frame is smoothly joined from the previous sample (the two segments around the trim point are discontinuous)
            var joinNext = false
            // 2.1.4-alpha.2 A2: when the output was all silence for the last 1 s before the mic opened, the mic-open trim uses an aggressive criterion (trough pulled to half the pre-buffer, >= 150 ms);
            // underrun within 2 s after an aggressive trim -> this voice-changing session reverts to the original criterion (weak device protection)
            var openAggrNs = 0L; var openAggrOff = false
            val tapBuf = ShortArray(hop)
            var statT = System.nanoTime(); var rdMax = 0L; var wrMax = 0L; var obMin = Int.MAX_VALUE; var obMax = 0
            var lastUnder = 0L; var lastRec = -1; var liveDrop0 = liveDropSamples
            var lastRecDet = ""   // recording sessions noted last (a change is logged even if the number of targets stays the same)
            // Output backlog trimming (alpha.9): minimum output buffer within the current 1 s window / the last complete window (-1 = no complete window yet)
            var trimWinMin = Int.MAX_VALUE; var trimLastMin = -1; var trimWinT = System.nanoTime()
            var trimZeroLogNs = 0L; var lastQuietTrim = false
            var slowTrimNs = 0L   // after-alpha.4: slowly reclaim the pre-buffer during silence, at most once every 3 s
            /** after-211: trim pure 0 first; if that cannot trim enough, trim noise-floor segments with peak <= -40 dBFS in 10 ms frames (AI silent blocks are often noise floor, not pure 0) */
            fun trimQuietHead(keep: Int, maxDrop: Int): Int {
                lastQuietTrim = false
                val z = outRing.trimSilentPrefix(keep, maxDrop, hop)
                if (z > 0) return z
                val q = outRing.trimQuietPrefix(keep, maxDrop, hop, QUIET_TRIM_PEAK)
                lastQuietTrim = q > 0
                return q
            }
            val rvcPlayout = RvcPlayout()
            val rvcValley = RvcQueueValley()
            var traceFirstRvcRead = CpuPin.qualcomm && liveRvcHere && !linkRx
            var outTargetLogged = -1   // 2.1.4-alpha.1: the playback target (in samples) last logged by RVC_OUT_TARGET
            var primed = false
            // In external mode accumulate enough before starting playback: the app pushes a whole block every 300 ms, so the buffer must exceed one block, otherwise there is an underrun between every block
            var prime = SR * livePrimeMs / 1000
            slog('I', "LIVE external mode=${liveExternal} pre-buffer=${livePrimeMs}ms")
            /** Monotonic clock cadence: the moment the next frame (10 ms) should be processed; 0 = cadence not started */
            var clkNext = 0L
            val hopNs = 10_000_000L
            // ---- round7 N6: Link receive measurements + continuous catch-up + comfort noise on underrun
            val rxRate = RxRateTracker(outRing, SR)
            var rxEverPrimed = false
            var rxResync = 0; var rxResyncSec = 0; var rxSkipNs = 0L          // monotonic-clock 'cadence restart' count / skipped duration (receive only)
            var rxMinT = System.nanoTime(); var rxMinFrames = 0L; var rxMinDrop0 = liveDropSamples; var rxMinUnder0 = underruns
            var rxMinResync = 0; var rxMinSkipNs = 0L; var rxMinTrimS = 0L; var rxTrimS = 0L
            var cnFloorDb = -60f; var cnLp = 0f; var cnSamples = 0L; var cnRun = 0
            val cnRnd = java.util.Random(11)
            var kxDiagT = System.nanoTime()
            /** round7 N13: per-second stats (shared by AI / normal / Link): live/s, target recording count change, feeding status */
            fun secStat(now: Long) {
                // test6: kX rack one line every 5 s (on / blocks run / handle / instruction count / time per block / peak in→out / NaN blocks), used on real devices to confirm it takes effect
                if (now - kxDiagT >= 5_000_000_000L) { kxDiagT = now; kxs.diag()?.let { slog('I', it) } }
                val rc = recCount()
                val rs = if (liveExternal && linkRx) rxRate.takeStats() else null
                slog('M', (if (liveExternal) "live/s" else "live/s (basic)") + " mic=${"%.0f".format(liveLevelDb)}dB readMax=${rdMax / 1_000_000}ms writeMax=${wrMax / 1_000_000}ms " +
                    (if (liveExternal) "outBuf=${obMin * 1000 / SR}~${obMax * 1000 / SR}ms underruns+${underruns - lastUnder} backlog mic=${micRing.size() * 1000 / SR}ms " else "semitones=$liveSemis ") +
                    "targets recording=$rc" + (if (rec == null) " own microphone=off (receive only)" else "") +
                    // alpha.18: mic= is the snapshot of this moment's 10 ms (source 7 inter-word noise reduction is often -120), micPk= is the raw peak of the previous whole second; src= own recording source; gain= auto gain (only present when on)
                    (if (rec != null) " micPk=${lvlHist.lastOrNull()?.let { "%.0f".format(it) } ?: "?"}dB src=$liveSource" + (if (agc.enabled) " gain=+${"%.0f".format(agc.gainNowDb())}dB" else "") else "") +
                    // round7 N6: Link receive catch-up= average read rate this second (1.000 = no speed change, >1 = catching up the backlog), resync+N = number of monotonic-clock restarts this second
                    (if (rs != null) " catch-up speed=${"%.3f".format(rs.first)} resyncs+$rxResyncSec" else "") +
                    (if (liveDropSamples != liveDrop0) " couldn't write=${(liveDropSamples - liveDrop0) * 1000 / SR}ms" else ""))
                rxResyncSec = 0; liveDrop0 = liveDropSamples
                // Recordings by others than the targets, such as the system's screen recorder (uid < 10000), don't count as targets and left no trace; a changed list of sessions is logged now (at most once per second)
                val recDet = recDetail()
                if (rc != lastRec) { slog('I', "target recordings $lastRec → $rc $recDet"); lastRec = rc; lastRecDet = recDet }
                else if (recDet != lastRecDet) { slog('I', "recording sessions changed (still $rc target recordings): $recDet"); lastRecDet = recDet }
                echoTick(rec != null, rc)
                if (shmActive && cable == null) shmReport(rc)
                if (liveRvcHere && !linkRx) {
                    val mic = micRing.stats()
                    val out = outRing.stats()
                    slog('M', "RVC_QUEUE mark=window session=$armGen gen=$engGen engineBuild=${BuildConfig.VERSION_CODE} " +
                        "micQueuedSamples=${mic.queued} outQueuedSamples=${out.queued} micOverwriteSamples=${mic.overwritten} " +
                        "micTrimSamples=${mic.trimmed} outOverwriteSamples=${out.overwritten} outTrimSamples=${out.trimmed} " +
                        "pendingAudioSamples=${pendingAtMixer(mic, out)} underruns=$underruns")
                }
                statT = now; rdMax = 0; wrMax = 0; obMin = Int.MAX_VALUE; obMax = 0; lastUnder = underruns
            }
            while (running && !appLost) {
                // ---- Link: open / close the own mic by the 'receive only / bidirectional' switch (send tap = real mic is only opened by the app after TX_LIVE_START, so it must be followed in the loop)
                if (liveExternal && linkRx) {
                    val rxOnly = linkRxOnly()
                    if (rxOnly && rec != null) {
                        // Mic-off debounce 300 ms: when the app stops sending it first turns the tap off and then changes the tap source, and the intermediate state must not toggle the recording back and forth
                        val nowS = System.nanoTime()
                        if (noMicSince == 0L) noMicSince = nowS
                        else if (nowS - noMicSince >= 300_000_000L) { stopMic("receive only (send tap closed)"); noMicSince = 0L; clkNext = 0L; biWarned = false; biSilSec = 0 }
                    } else noMicSince = 0L
                    if (!rxOnly && rec == null) {
                        slog('W', "Link: bidirectional (receive injection + send tap = real mic), opening the own mic; the system may mute the target app through concurrent recording arbitration, keeping the accessibility fallback (enabling MicMask accessibility can improve this)")
                        if (!startMic()) return
                    }
                }
                // ---- alpha.18: the watchdog found the own recording leaking into the injection channel (or precaution) -> only rebuild the own recording and swap out source 7, without re-registering the injection policy
                val olr = ownLoopReq
                if (olr != 0) {
                    ownLoopReq = 0
                    if (rec != null && liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION) {
                        avoidVoip = true
                        if (olr == 1) learnVoipShare("measured: with own recording and target both on source 7, our recording was routed to device 25")
                        slog('W', "source switch [${if (olr == 1) "leaked into the injection channel" else "cross-talk precaution"}]: " +
                            (if (olr == 1) "our recording (source 7) was routed into the injection channel (it recorded our own output)" else "the target opened the microphone with source 7; on this phone two recordings on source 7 are known to share the input") +
                            ", rebuilding only the own recording: recording source 7 → ${avoidSrc()} (body mic specified), not re-registering the injection policy (#$ownLoopTries); ${swCtx(rec)}")
                        val a = avoidSrc()
                        micHint = if (a == 1) "本机录音被路由进注入通道，已改用原始麦克风" else "本机录音被路由进注入通道，已换录音方式"
                        liveSource = a
                        if (a != 1 && !agc.enabled) agcFor(a, lvlHist.maxOrNull()?.takeIf { it > -60f } ?: -32f)
                        if (vivoDev) { ownOnlyTgDev = tgDevs(); ownOnlyLogged = false }
                        if (!rebuildRec("our recording leaked into the injection channel", count = false)) return
                        if (vivoDev) { ownOnlyNs = System.nanoTime(); shareRetakeNs = ownOnlyNs }
                        continue
                    }
                    if (rec != null && olr == 3) {
                        micShareTried += liveSource
                        val next = intArrayOf(android.media.MediaRecorder.AudioSource.UNPROCESSED, android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION)
                            .firstOrNull { it != liveSource && it !in micShareTried && !(it == android.media.MediaRecorder.AudioSource.UNPROCESSED && Build.VERSION.SDK_INT < 24) }
                        if (next != null) {
                            slog('W', "source switch [leaked into the injection channel]: own recording (source $liveSource${if (recCompat) ", compat recording" else ""}) was routed into the injection channel (shares the input with the target, recording its own output), " +
                                "rebuilding only the own recording: recording source $liveSource → $next (body mic specified), not re-registering the injection policy (#$ownLoopTries); ${swCtx(rec)}")
                            micHint = "本机录音被路由进注入通道，已换录音方式"
                            liveSource = next
                            if (vivoDev) { ownOnlyTgDev = tgDevs(); ownOnlyLogged = false; if (!agc.enabled) agcFor(next, lvlHist.maxOrNull()?.takeIf { it > -60f } ?: -32f) }
                            if (!rebuildRec("our recording leaked into the injection channel (not a call source)", count = false)) return
                            if (vivoDev) ownOnlyNs = System.nanoTime()
                            continue
                        }
                        micShareGaveUp = true
                        slog('W', "source switch [leaked into the injection channel]: already tried recording sources ${micShareTried.joinToString(",")} and still cross-talking, switching to re-registering the injection policy; ${swCtx(rec)}")
                    }
                }
                var got = 0
                val tr0 = System.nanoTime()
                var zeroReads = 0
                if (rec == null) {
                    // Own mic not opened: there is no mic reading to serve as cadence, so advance with a monotonic clock in 10 ms frames; if behind by more than 100 ms (frozen by the system / write stuck) restart the cadence instead of catching up all at once
                    java.util.Arrays.fill(inBuf, 0.toShort())
                    val nowC = System.nanoTime()
                    if (clkNext == 0L || nowC - clkNext > 100_000_000L) {
                        if (clkNext != 0L) { rxResync++; rxResyncSec++; rxSkipNs += nowC - clkNext }
                        clkNext = nowC
                    }
                    else if (clkNext > nowC) java.util.concurrent.locks.LockSupport.parkNanos(clkNext - nowC)
                    clkNext += hopNs
                    got = hop
                    lastReadNs = System.nanoTime()
                } else clkNext = 0L
                while (got < hop && running) {
                    val rr = rec ?: break
                    val r = rr.read(inBuf, got, hop - got)
                    if (r < 0 || (r == 0 && ++zeroReads > 3)) {
                        if (!rebuildRec("read=$r")) return
                        got = 0; zeroReads = 0; continue
                    }
                    if (r > 0) { got += r; lastReadNs = System.nanoTime() }
                }
                if (!running) break
                // Recording moment: the recording moment of this frame (its end); restart counting from scratch when the recording object changes
                val nowRd = System.nanoTime()
                if (rec !== recTsOwner) { recTsOwner = rec; recRead = 0L; recTsFrame = -1L; recTsPoll = 0; capClock.reset() }
                recRead += hop
                val capEst = capClock.frame(nowRd)
                if (tuneAec != 0 && Build.VERSION.SDK_INT >= 24 && recTsPoll-- <= 0) {
                    recTsPoll = 4
                    val rr = rec
                    if (rr != null && runCatching { rr.getTimestamp(recTs, android.media.AudioTimestamp.TIMEBASE_MONOTONIC) }.getOrDefault(-1) == android.media.AudioRecord.SUCCESS) {
                        recTsFrame = recTs.framePosition; recTsNs = recTs.nanoTime
                    }
                }
                val capTs = if (recTsFrame >= 0) recTsNs + (recRead - recTsFrame) * 1_000_000_000L / SR else -1L
                // Sanity: a frame already read cannot be later than now, nor more than 0.5 s earlier than now (fall back to the estimate on dropped frames / invalid timestamps)
                val capOk = capTs > 0 && capTs <= nowRd + 2_000_000L && nowRd - capTs < 500_000_000L
                val capNs = if (capOk) capTs else capEst
                // The raw microphone never gives continuous pure digital 0: all zeros for 3 consecutive seconds = muted by the system or occupied by another recording.
                // In noise-reduction mode (VOICE_COMMUNICATION) the noise reduction itself outputs all 0 when not speaking, so no hint can be given on this basis (false alarm on a real device in alpha101)
                var allZero = rec != null && !muted && liveSource != android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION
                if (allZero) for (i in 0 until hop) if (inBuf[i].toInt() != 0) { allZero = false; break }
                // round11 P0: 'Bluetooth headset' is selected and the current recording specifies the Bluetooth mic -> handled by the Bluetooth judgment below, no generic pure-silence hint
                val btChk = rec != null && !muted && tuneMic == 3 && curMicBt && !btFellBack && btStage < 2
                if (btChk) {
                    var nz = false
                    for (i in 0 until hop) if (inBuf[i].toInt() != 0) { nz = true; break }
                    btWin++; if (nz) btNz++
                    // Judgment window: 3 s for non-call sources (all 0 cannot be caused by noise reduction); call source 7 outputs all 0 when not speaking, so use 10 s and look at the non-zero ratio
                    val win = if (liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION) 1000 else 300
                    if (btWin >= win) {
                        val dead = btNz * 100 <= btWin   // non-zero blocks <= 1% (occasional spikes allowed) = all 0
                        val nzPct = btNz * 100 / btWin
                        btWin = 0; btNz = 0
                        if (!dead) {
                            if (btStage == 1) { btStage = 2; slog('I', "Bluetooth headset mic: has sound after the rebuild (recording source $liveSource, non-zero blocks $nzPct%)"); if (micHint.startsWith("蓝牙耳机麦没有声音")) micHint = "" }
                            else if (liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION) btStage = 2   // once source 7 is confirmed to have sound stop judging (avoid misjudging when not speaking)
                        } else if (micHint.startsWith("麦克风被系统静音")) {
                            // Muted by the system is handled separately, not counted as a Bluetooth link problem
                        } else if (btStage == 0) {
                            btStage = 1; btPrevSrc = liveSource
                            slog('W', "Bluetooth headset mic: recording source $liveSource all 0 for ${win / 100}s in a row (inferred: the system did not establish the Bluetooth call link), reopening the communication device and rebuilding once with call recording source 7")
                            micHint = "蓝牙耳机麦没有声音，正在重建"
                            btRestore("Bluetooth microphone all zero, rebuilding")
                            liveSource = android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION
                            if (!rebuildRec("Bluetooth microphone all zero", count = false)) return
                            continue
                        } else {
                            btStage = 2; btFellBack = true
                            slog('W', "Bluetooth headset mic: after the rebuild (recording source $liveSource) still all 0 for ${win / 100}s → input of this voice-changing session falls back to auto (body / wired headset mic)")
                            micHint = "蓝牙耳机麦没有声音（系统没建立通话链路），已改用手机麦"
                            btRestore("Bluetooth microphone all zero, back to automatic")
                            if (btPrevSrc >= 0) liveSource = btPrevSrc
                            if (!rebuildRec("Bluetooth microphone all zero, back to automatic", count = false)) return
                            continue
                        }
                    }
                } else { btWin = 0; btNz = 0 }
                if (allZero && btChk) { zeroFrames = 0; zeroTgtSec = 0; zeroHinted = false }
                else if (allZero) {
                    // fb1840: 3 s of zeros in a row used to give the notice "… may be muted by the system or occupied". On vivo tablets with the system's noise suppression / echo cancellation, speech pauses steadily give zeros too,
                    // although the system reports no mute (log "own muted=false target muted=false") → false alarm. Now only if the system reports a mute, or if the target records and it stays zero for 8 s
                    if (++zeroFrames % 100 == 0 && !zeroHinted) {
                        val oSil = ownSilenced(rec) == true
                        val tSil = targetSilenced()
                        val tRec = appRecording()
                        zeroTgtSec = if (tRec) zeroTgtSec + 1 else 0
                        val zw = MicZeroHint.decide(zeroFrames * 10L, oSil, tSil, zeroTgtSec * 1000L)
                        if (zw != MicZeroHint.Why.NONE) {
                            zeroHinted = true
                            micHint = MicZeroHint.text(zw)
                            slog('W', "$micHint (our recording all zero for ${zeroFrames / 100} s, reason=${if (zw == MicZeroHint.Why.SYS_SILENCED) "the system reports muted" else "still all zero after the target recorded ${zeroTgtSec} s"}; own muted=$oSil target muted=$tSil target recording=$tRec source $liveSource)")
                        } else if (zeroFrames == 300 && zeroQuietLogs < 3) {
                            zeroQuietLogs++
                            slog('I', "our recording all zero for 3 s and the system doesn't report it as muted (own muted=$oSil target muted=$tSil target recording=$tRec source $liveSource): no notice (noise and echo cancellation often give zeros in speech pauses; a notice comes only when the target records and it stays all zero for ${MicZeroHint.TGT_ZERO_MS / 1000} s; only the first 3 times are logged)")
                        }
                    }
                }
                else { if (zeroFrames >= 300 || micHint.startsWith("没有收到")) micHint = ""; zeroFrames = 0; zeroTgtSec = 0; zeroHinted = false }
                if (rec == null) { stuckT = System.nanoTime(); stuckSec = 0 }
                if (System.nanoTime() - stuckT >= 1_000_000_000L) {
                    stuckT = System.nanoTime()
                    val lv = liveLevelDb
                    if (lv < -84f) {
                        stuckMax = if (stuckSec == 0) lv else maxOf(stuckMax, lv); stuckMin = if (stuckSec == 0) lv else minOf(stuckMin, lv)
                        if (++stuckSec >= 10 && !stuckGaveUp && stuckMax - stuckMin <= 1.5f && stuckMin > -100f && a11yChkSec !in 0..3 && !micHint.startsWith("麦克风被系统静音")) {
                            stuckSec = 0
                            if (stuckOrig < 0) stuckOrig = liveSource
                            stuckTried += liveSource
                            val next = intArrayOf(1, 6, 0).firstOrNull { it != liveSource && it !in stuckTried }
                            if (next != null) {
                                slog('W', "recording source $liveSource has been flat digital silence for 10 s (${"%.0f".format(stuckMax)}dB), switching to recording source $next")
                                micHint = "麦克风只录到静音，正在换录音方式"
                                liveSource = next
                                if (!rebuildRec("changing the source because of digital silence")) return
                                continue
                            } else {
                                slog('W', "recording sources ${stuckTried.joinToString(",")} all only recorded digital silence, falling back to recording source $stuckOrig, no more automatic switching")
                                micHint = "麦克风只录到静音：请检查系统的麦克风权限/隐私开关，或在设置里换录音方式"
                                stuckGaveUp = true
                                if (liveSource != stuckOrig) { liveSource = stuckOrig; if (!rebuildRec("changing the source because of digital silence failed")) return; continue }
                            }
                        }
                    } else {
                        if (stuckTried.isNotEmpty() && !stuckGaveUp && lv > -70f) { slog('I', "recording source $liveSource has sound now (${"%.0f".format(lv)}dB), previously digital silence: ${stuckTried.joinToString(",")}"); stuckTried.clear(); stuckOrig = -1; if (micHint.startsWith("麦克风只录到静音")) micHint = "" }
                        stuckSec = 0
                    }
                }
                // 2.1.4-alpha.2 A1: the watchdog reported 'target muted right after opening the mic' -> run the per-second check in this very frame (only this one time ahead of schedule, then as usual every 1 s)
                if (silFastAgeMs >= 0 && rec == null) silFastAgeMs = -1L
                if (Build.VERSION.SDK_INT >= 29 && (System.nanoTime() - silChkT >= 1_000_000_000L || silFastAgeMs >= 0)) {
                    silChkT = System.nanoTime()
                    val fastAge = silFastAgeMs; silFastAgeMs = -1L
                    val secPk = agc.takeSecPeak()   // raw (pre-gain) level peak this second, -200 = nothing read this second
                    val sil = runCatching {
                        val sid = rec?.audioSessionId ?: -1
                        am?.activeRecordingConfigurations?.firstOrNull { it.clientAudioSessionId == sid }?.isClientSilenced == true
                    }.getOrDefault(false)
                    // Diagnostics: every 10 s log the inference process's cgroup, current big-core frequency, highest temperature (logging only, behaviour unchanged)
                    // alpha.9: moved to a separate thread. On TB323FU one diagnosis (reading hundreds of thermal_zones one by one etc.) takes 80~120 ms,
                    // doing it in this thread stalls mic reading, and the catch-up read afterwards eats ~100 ms of the output buffer at once (underrun #1 at 22:11:43 was the diagnosis and backlog trimming stacking together)
                    if (++diagSec >= 10) { diagSec = 0; diagAsync() }
                    // 2.1.1-alpha.3: after entering call mode, if no other app's recording is still seen -> withdraw the injection and take over again (once per call)
                    // QQ speaker outgoing call: it enters call mode while ringing, on connect the mode briefly leaves and re-enters, and it opens the mic only 2-3 s after connecting (measured on TB323FU). Leaving call mode only resets the timer,
                    // only leaving continuously for >= 3 s counts as this call ending (previously leaving once reset 'already done for this call', so the mode flicker on connect withdrew once more)
                    val mode = runCatching { am?.mode ?: -9 }.getOrDefault(-9)
                    // round7 N8: carrier phone calls (MODE_IN_CALL=2) go through the baseband and AudioPolicy injection cannot take them over: no call takeover, no recording source switch, only a hint
                    val carrier = mode == android.media.AudioManager.MODE_IN_CALL
                    val inCall = mode == android.media.AudioManager.MODE_IN_COMMUNICATION
                    if (mode != lastMode) {
                        if (lastMode != -99) slog('I', "audio mode $lastMode → $mode (${if (carrier) "carrier phone call" else if (inCall) "in a call" else "not in a call"}) ${recDetail()}")
                        if (carrier) { slog('W', "carrier phone call (audio mode 2): goes through the baseband, voice-changing takeover is impossible; no call takeover and no recording source switch for this call (call recording etc. does not count as a voice-changing target)"); micHint = "运营商电话不支持变声" }
                        else if (lastMode == android.media.AudioManager.MODE_IN_CALL && micHint == "运营商电话不支持变声") micHint = ""
                        lastMode = mode
                    }
                    if (carrier) { callSec = 0; callOffSec = 0; callRecent = false }
                    else if (!inCall) { callSec = 0; callRecent = false; if (++callOffSec >= 3) callCycled = false }
                    else {
                        callOffSec = 0
                        if (!callCycled) {
                            callSec++
                            if (appRecording()) { callCycled = true; if (callSec > 1) slog('I', "target app opened the mic ${callSec} s after entering call mode, no need to take over again") }
                            else {
                                // alpha.10: the wait is back to 2 s (the 5/10 s of alpha.9 made the silence longer when vivo starts voice changing first and then calls WeChat: WeChat waits until we withdraw before opening the mic).
                                // The TB323FU problem was the mode flickering on connect and withdrawing once more, already solved by 'withdraw only once per call + leaving continuously for >= 3 s counts as the end', unrelated to the wait length
                                // phone15: the foreground app is one that 'opens the mic by itself' (Douyin push-to-talk, etc.) -> do not withdraw the injection first, wait for it to open the mic itself (<= CALL_WAIT_SELF_S),
                                // after it opens the mic, if the injection did not take effect, fast re-take-over (routeCheck) remedies it; only if it still does not open the mic after the timeout is it withdrawn the old way
                                val selfPkg = if (callSec >= CALL_WAIT_S) fgSelfOpener() else null
                                // 12-19 (nubia, QQ voice messages in a row: after each one QQ enters mode 3 for about 3 s; after 2 s the injection was withdrawn and rebuilt, and after two of these QQ's next recording landed on an empty remote-submix
                                // and showed "audio forbidden"): target recorded within the last 10 s → wait at least CALL_WAIT_RECENT_S; if the mode ends first, nothing is withdrawn
                                val seen = tgtRecSeenNs
                                if (seen != 0L && System.nanoTime() - seen < RECENT_REC_NS) callRecent = true
                                val recent = callRecent
                                // fb1840: the largest value counts if several conditions hold (opening the mic itself used to win, so QQ, once learned into self_open.txt, waited only 5 s and got around the 8 s)
                                val cw = CallWait.need(selfOpener = selfPkg != null, recent = recent)
                                val need = cw.sec
                                if (callSec == CALL_WAIT_S && need > CALL_WAIT_S) {
                                    val parts = listOfNotNull(selfPkg?.let { "foreground app $it opens the microphone by itself" },
                                        if (recent) "target recorded ${(System.nanoTime() - seen) / 1_000_000_000L} s ago (most likely a notification sound / playback)" else null)
                                    slog('I', "in call mode for $callSec s, ${parts.joinToString(", ")}: keeping the injection for now, at most ${need - CALL_WAIT_S} s more (waiting ${need} s, ${cw.why})")
                                }
                                if (callSec >= need) {
                                    callCycled = true
                                    val why = "in call mode for $callSec s and no target app recording yet (waiting limit ${need} s, ${cw.why}, ${if (!scopeAll) "targets chosen by hand" else "automatic detection"})"
                                    if (tuneCallRecycle) cyclePolicy(why)
                                    else slog('W', "$why ${recDetail()}, 'call takeover' is turned off, not withdrawing the injection")
                                }
                            }
                        }
                    }
                    // Target app still muted while bidirectional: hint once (Android concurrent recording arbitration, the accessibility fallback may not be able to clear it)
                    if (rec != null && liveExternal && linkRx) {
                        if (targetSilenced()) {
                            if (++biSilSec >= 5 && !biWarned) {
                                biWarned = true
                                slog('W', "Link: target app still muted by the system while bidirectional ${biSilSec}s${recDetail()} (Android concurrent recording arbitration; accessibility fallback=${if (a11yOn) "registered" else if (a11yFailed) "ineffective" else "not in effect"}). If the other side cannot hear, stop the own side -> set the peer's sending to receive only, or enable MicMask accessibility")
                            }
                        } else biSilSec = 0
                    }
                    // Receive only (own mic not opened): the accessibility fallback / muted rebuild below are all related to the own recording, skip
                    if (rec != null && !muted) { lvlHist.addLast(secPk); while (lvlHist.size > 3) lvlHist.removeFirst() }
                    // round7 N8: no source switching / rebuilding at all during carrier phone calls (only record the level)
                    // Same while muted: the phone's microphone is off then, the silence is no fault
                    if (rec != null && !carrier && !muted) {
                        if (preOk && (preOn || preRevoked)) {
                            val risk = echoRisk()
                            if (tgtRecNow > 0) tgtRecLastNs = System.nanoTime()
                            if (risk) { riskSec++; safeSec = 0 } else { safeSec++; riskSec = 0 }
                            if (preOn && a11yOn && riskSec >= 2 && a11yPrevSrc >= 0) {
                                // round10 P1 (OnePlus Ace6T): the target is also using source 7, and own source 7 is confirmed to conflict with it (preempted and muted / shared input) -> do not fall back to source 7, use avoidSrc();
                                // when not confirmed fall back to source 7 as before (preserving the system echo cancellation for WeChat / QQ calls), and the preemption branch below learns after a preemption
                                val tg7 = android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION in targetSources()
                                var back = a11yPrevSrc
                                if (back == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && tg7 && voip7Conflict()) {
                                    back = avoidSrc(); preOrigSrc = a11yPrevSrc
                                    slog('W', "speaker call started, the target is also using recording source 7, own source 7 is confirmed to be preempted / share the input (this time=${avoidVoip} cross-talk record=${voipShareKnown()} muted record=${voipSilenceKnown()}), not falling back to source 7, using recording source $back; ${recDetail()}")
                                } else slog('W', "speaker call started, falling back to recording source $back (${if (back == 7) "echo cancellation" else "original recording source"}), switching to accessibility recording when muted (target source 7=$tg7)")
                                a11yThread?.interrupt(); a11yThread = null; a11yBoost(false)
                                liveSource = back; preOn = false; preRevoked = true; a11yFailed = false; a11yChkSec = -1; riskSec = 0
                                if (preAgc) { agc.stop(); preAgc = false; preChkSec = -1; if (micHint.startsWith("无障碍录音输入偏低")) micHint = "" }
                                if (!rebuildRec("speaker call, back to echo cancellation")) return
                                continue
                            }
                            // round10 P1: debounce -- when the target recorded within the last 30 s (game push-to-talk / free-mic intermittent), after the call ends wait 15 s continuously before switching back to accessibility recording, so each mic open does not rebuild twice
                            val recentTgt = tgtRecLastNs != 0L && System.nanoTime() - tgtRecLastNs < 30_000_000_000L
                            val safeNeed = if (recentTgt) 15 else 3
                            if (preRevoked && !a11yOn && safeSec == 3 && recentTgt) slog('I', "call ended but the target recorded within 30 s, waiting ${safeNeed - 3}s more before switching back to accessibility recording (debounce)")
                            if (preRevoked && !a11yOn && safeSec >= safeNeed) {
                                safeSec = 0
                                if (preEnable(if (headsetOut()) "headphones connected" else "call ended")) { if (!rebuildRec("back to accessibility recording")) return; continue }
                                else preRevoked = false
                            }
                        }
                        // round7 N4: start-of-session accessibility recording level check (only seconds with signal count: below -100 dB is pure silence / nothing read, not counted)
                        if (preOn && a11yOn && liveSource == 6 && preChkSec >= 0) {
                            if (tsPlan >= 0 || agc.enabled) preChkSec = -1
                            else if (secPk > -100f) {
                                prePeak = maxOf(prePeak, secPk)
                                if (++preChkSec >= PRE_LVL_SECS) {
                                    preChkSec = -1
                                    if (prePeak < PRE_LOW_DB) {
                                        val g0 = (PRE_AGC_TARGET_DB - prePeak).coerceIn(6f, 24f)
                                        agc.start(PRE_AGC_TARGET_DB, g0); preAgc = true
                                        micHint = "无障碍录音输入偏低，已开自动增益"
                                        slog('W', "accessibility recording (start) input too low: peak in the first ${PRE_LVL_SECS} s ${"%.0f".format(prePeak)}dB < ${"%.0f".format(PRE_LOW_DB)}dB (AI silence threshold ${"%.0f".format(tuneGate)}dB would swallow most of the speech), " +
                                            "turning on auto gain: target ${"%.0f".format(PRE_AGC_TARGET_DB)}dB, initial +${"%.0f".format(minOf(g0, agc.maxGainDb))}dB(limit +${"%.0f".format(agc.maxGainDb)} dB${if (agc.maxGainDb < EchoPolicy.AGC_MAX_DEFAULT_DB) ", speaker limit" else ""}, noise gate = noise floor + 10 dB)")
                                    } else slog('I', "accessibility recording (start) level normal: peak in the first ${PRE_LVL_SECS} s ${"%.0f".format(prePeak)}dB")
                                }
                            }
                        }
                        // alpha.6: log a line whenever the target app's muted state changes (previously only printed when the recording count changed, so one could not tell whether WeChat was unmuted after a switch)
                        val ts = targetSilenced()
                        if (lastTgtSil != null && ts != lastTgtSil) slog('I', "target app muted ${lastTgtSil} → $ts ${recDetail()}")
                        lastTgtSil = ts
                        val tsAppNow = appRecording()
                        // Prevention: a plan that worked last time, target opens the mic with a non-call source and is not in a call -> switch directly (saves the 2 s muted detection)
                        // round8: vivo does not do this prevention when not in a call (first follow the 2.1.0 recording / injection behaviour, switch plans only when muted and the 2.1.0 approach is ineffective)
                        if (!vivoDev && tsAppNow && !tsAppRec && !sil && !preOn && !tsGaveUp && tsPlan < 0 && tsLearned >= 0 && liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && !inCall) {
                            val srcs = targetSources()
                            if (srcs.isNotEmpty() && android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION !in srcs) {
                                tsAppRec = true
                                val r = tsSwitch(tsLearned, "prevention: the target opens the microphone with a non-call source ${srcs.joinToString(",")}, using the method that worked last time")
                                if (r < 0) return
                                if (r > 0) continue
                            }
                        }
                        tsAppRec = tsAppNow
                        // round8 P0-b (vivo): all targets stopped recording for 2 s -> the 'all ineffective' record is reset and the 2.1.0 approach can be tried again (re-judged after the app changes / recording restarts)
                        if (vivoDev) {
                            if (!tsAppNow) {
                                if (++tgIdleSec == 2 && (tsGaveUpUids.isNotEmpty() || legacyDone)) {
                                    slog('I', "source switch: all targets stopped recording, clearing the 'all ineffective' records (uid ${tsGaveUpUids.joinToString(",")}), to be re-judged at the next mic open")
                                    tsGaveUpUids.clear(); legacyDone = false
                                    if (micHint == HINT_SYS_REC || micHint == HINT_HOPELESS) micHint = ""
                                    if (tsPlan < 0 && !a11yOn) tsTried.clear()
                                }
                            } else tgIdleSec = 0
                        }
                        val silUids = if (vivoDev && ts) silencedTargetUids() else emptySet()
                        // round9 (alpha.21, vivo): the muted targets are all known-unsolvable apps (system recorder / already recorded as 'all ineffective') -> skip the 2.1.0 approach and the plan table,
                        // the own recording stays on the current source, only hint to use Link (computer sends the changed voice, the phone only receives injection, and the recorder is not muted when the own mic is not opened)
                        if (vivoDev && silUids.isNotEmpty() && !tsGaveUpUids.containsAll(silUids)) {
                            val sp = silUids.associateWith { pkgOfUid(it) }
                            if (sp.values.all { silenceHopeless(it) }) {
                                tsGaveUpUids += silUids
                                val rec0 = sp.values.all { it == VIVO_SYS_RECORDER }
                                slog('W', "target app muted by the system ${recDetail()}: ${sp.entries.joinToString(",") { "${it.value}(uid ${it.key})" }} ${if (rec0) "is the vivo system recorder" else "is on record: no source change helps"}, can't be unmuted while our microphone is open; skipping the 2.1.0 way and the source changes, staying on source $liveSource (accessibility=$a11yOn); use the in-process feed for this app")
                                micHint = if (rec0) HINT_SYS_REC else HINT_HOPELESS
                                tgtSilSec = 0
                                if (tsChk < 0) micOffDiag("app with no known solution")
                                if (tsChk >= 0) {
                                    val r = tsGiveUp("the muted app has no known solution")
                                    micHint = if (rec0) HINT_SYS_REC else HINT_HOPELESS
                                    if (r < 0) return
                                    if (r > 0) continue
                                }
                            }
                        }
                        // round9: an app recorded as 'all ineffective' (except the system recorder) that is not muted for 3 consecutive seconds while the own mic is open -> removed from the record (system update / setting changed)
                        if (vivoDev && tsAppNow && tsFailPkgs.isNotEmpty() && rec != null) {
                            val nowSil = if (ts) silencedTargetUids() else emptySet()
                            val ok = recordingTargets().filter { it.first !in nowSil && it.second in tsFailPkgs }.map { it.second }.toSet()
                            tsFailOk.keys.retainAll(ok)
                            for (pk in ok) { val n = (tsFailOk[pk] ?: 0) + 1; tsFailOk[pk] = n; if (n >= 3) { tsFailOk.remove(pk); tsFailForget(pk, "target not muted for 3 s in a row") } }
                        } else if (tsFailOk.isNotEmpty()) tsFailOk.clear()
                        val gaveUp = if (vivoDev) silUids.isNotEmpty() && tsGaveUpUids.containsAll(silUids) else tsGaveUp
                        // We are not muted but the target app is muted for 2 s -> switch source by the plan table (alpha.18); vivo not in a call first follows the 2.1.0 approach
                        if (!sil && !preOn && !gaveUp && tsChk < 0 && !(legacyOn && a11yChkSec in 0..3) && ts) {
                            if (++tgtSilSec >= 2) {
                                tgtSilSec = 0
                                val tgSrc = targetSources()
                                if (vivoDev && !inCall && android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION !in tgSrc && !legacyDone && !a11yOn && tsPlan < 0) {
                                    // 2.1.0 approach (InjectorService v2.1.0 lines 1172-1183): register accessibility uid + source 6, judge by level after 3 s
                                    legacyDone = true
                                    a11yFloor = lvlHist.maxOrNull() ?: -60f
                                    if (a11yBoost(true)) {
                                        legacyPrev = liveSource; a11yPrevSrc = liveSource
                                        slog('W', "target app muted by the system${recDetail()} (vivo, not in a call), switching to accessibility recording the 2.1.0 way: recording source $liveSource → 6, input before the change ${"%.0f".format(a11yFloor)}dB")
                                        liveSource = 6; a11yChkSec = 0; a11yPeak = -200f; a11yIdle = 0; legacyOn = true
                                        a11yThread?.interrupt()
                                        a11yThread = Thread({ try { while (true) { Thread.sleep(3000); a11yBoost(true, quiet = true) } } catch (_: InterruptedException) {} }, "a11y-keep").apply { isDaemon = true; start() }
                                        if (!rebuildRec("switching to accessibility recording (the 2.1.0 way)", count = false)) return
                                        continue
                                    }
                                }
                                // vivo: a newly muted app (not in the 'all ineffective' record) is re-judged, the plan table starts from the beginning
                                if (vivoDev && tsPlan < 0 && tsTried.containsAll(tsOrder.toList())) tsTried.clear()
                                val r = tsNextPlan(if (tsPlan < 0) "target muted by the system" else "target muted again with the method ${tsNames[tsPlan]}")
                                if (r < 0) return
                                if (r > 0) continue
                            }
                        } else tgtSilSec = 0
                        // Plan judgment window: only counted while the target is still recording (when the target stops recording the user does not speak either, and neither level nor muted state can be judged)
                        if (tsChk >= 0) {
                            if (!tsAppNow) {
                                if (++tsIdle >= 10) {
                                    tsChk = -1; tsIdle = 0
                                    if (vivoDev) {
                                        // round9 D1 (vivo): when it cannot be judged, no longer keep the plan's recording source (in alpha.20 the recorder stopped on source 1, then Douyin opened the mic with source 1 -> cross-talk, moved to the real mic).
                                        // Fall back to the original recording source (if it was source 7, use a source that avoids source 7), withdraw the accessibility registration
                                        val r = tsRevert("method ${tsNames[tsPlan]}")
                                        if (r < 0) return
                                        if (r > 0) continue
                                    } else slog('I', "source switch: target app stopped recording, plan '${tsNames[tsPlan]}' cannot be judged, keeping it for now")
                                }
                            } else {
                                tsIdle = 0; tsChk++
                                if (secPk > tsOwnPk) tsOwnPk = secPk
                                if (secPk > -199f) { if (secPk <= -100f) tsZero++ else tsZero = 0 }
                                val tsNow = targetSilenced()
                                val r = when {
                                    sil -> tsNextPlan("own recording muted by the system with the method ${tsNames[tsPlan]}")
                                    tsZero >= 2 -> tsNextPlan("own recording is pure silence with the method ${tsNames[tsPlan]} (${"%.0f".format(secPk)}dB)")
                                    !tsNow -> {
                                        slog('I', "source switch result [target unmuted]: plan '${tsNames[tsPlan]}' recording source $liveSource, own raw peak ${"%.0f".format(tsOwnPk)}dB, auto gain +${"%.0f".format(agc.gainNowDb())}dB(target ${"%.0f".format(agc.targetDb)}dB); ${swCtx(rec)}")
                                        tsChk = -1
                                        if (tsLearned != tsPlan) { tsLearned = tsPlan; runCatching { tsLearnFile.writeText("$tsPlan ${tsNames[tsPlan]}\n") } }
                                        0
                                    }
                                    tsChk >= 3 -> tsNextPlan("target still muted 3 s into the method ${tsNames[tsPlan]} (own peak ${"%.0f".format(tsOwnPk)}dB)")
                                    else -> 0
                                }
                                if (r < 0) return
                                if (r > 0) continue
                            }
                        }
                        // Own recording is pure silence (below -100 dB) while the target is recording: source 7 inter-word noise reduction naturally gives all 0, so source 7 only counts when not in a call and for 5 consecutive seconds; other sources (the raw microphone never gives pure 0) for 2 consecutive seconds.
                        // After falling back to source 7 from rec-silent2 23:28:43 it stayed at -120 dB: the target was still muted then and everything sent out was silence -> switch source immediately, no longer wait
                        if (tsChk < 0 && tsAppNow && !sil && secPk > -199f) {
                            val v7 = liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION
                            // Source 7 counts only after 'the target is muted' or 'a source switch / fallback has been done' (normally the user pausing for 5 s also gives all 0, and the echo cancellation must not be dropped for that)
                            if (secPk <= -100f && (!v7 || (!inCall && (ts || tsOrig >= 0)))) ownDeadSec++ else ownDeadSec = 0
                            // fb1840: if the system reports no mute of the target, pauses give zeros too (noise suppression of vivo tablets), so it takes 8 s in a row to change the source; 5 / 2 s as before if the target is muted by the system
                            val ownNeed = MicZeroHint.ownDeadNeedSec(v7, ts)
                            if (ownDeadSec >= ownNeed && ownDeadSwitches < 3) {
                                ownDeadSec = 0; ownDeadSwitches++
                                // round8 P1-a (vivo): pure silence on source 7 does not switch to src 1 (shares the input with the target), switch to 9 / 6; pure silence on source 9 switches to 6
                                val next = if (vivoDev) (if (v7) avoidSrc() else if (liveSource == 9) 6 else 9) else if (v7 || liveSource == 9) 1 else 9
                                slog('W', "source switch [own pure silence]: recording source $liveSource: $ownNeed s in a row with the target recording at only ${"%.0f".format(secPk)}dB (${if (ts) "target muted by the system" else "no mute reported"}), rebuilding with recording source $next (#$ownDeadSwitches); ${swCtx(rec)}")
                                micHint = "麦克风只录到静音，正在换录音方式"
                                if (v7) avoidVoip = true
                                liveSource = next
                                if (vivoDev && !agc.enabled) agcFor(next, lvlHist.maxOrNull()?.takeIf { it > -60f } ?: -32f)
                                if (!rebuildRec("own recording is pure silence, changing the source", count = false)) return
                                continue
                            }
                        } else ownDeadSec = 0
                        // round8 (vivo not in a call): the 2.1.0 approach's judgment (v2.1.0 lines 1186-1199 verbatim): peak in the 3 s after the change is more than 15 dB lower than before the change or below -80 dB -> fall back to the original recording source
                        if (legacyOn && a11yOn && tsPlan < 0 && a11yChkSec in 0..3) {
                            if (!tsAppNow) {
                                if (++a11yIdle >= 10) {
                                    a11yChkSec = -1; a11yIdle = 0; legacyOn = false
                                    // round9 D1 (vivo): same as above, no longer keep source 6 + accessibility
                                    val r = tsRevert("the 2.1.0 way (source 6)")
                                    if (r < 0) return
                                    if (r > 0) continue
                                }
                            } else {
                                a11yIdle = 0
                                if (a11yChkSec > 0) a11yPeak = maxOf(a11yPeak, secPk)
                                if (++a11yChkSec > 3) {
                                    legacyOn = false; a11yChkSec = -1
                                    if (a11yPeak < a11yFloor - 15f || a11yPeak < -80f) {
                                        slog('W', "accessibility recording (2.1.0 approach) input is only ${"%.0f".format(a11yPeak)}dB(before the change ${"%.0f".format(a11yFloor)}dB), falling back to recording source $a11yPrevSrc; ${swCtx(rec)}")
                                        a11yThread?.interrupt(); a11yThread = null; a11yBoost(false)
                                        if (a11yPrevSrc >= 0) liveSource = a11yPrevSrc
                                        a11yPrevSrc = -1; legacyPrev = -1
                                        if (!rebuildRec("accessibility recording didn't help (the 2.1.0 way)", count = false)) return
                                        continue
                                    } else slog('I', "accessibility recording (2.1.0 approach) normal: input ${"%.0f".format(a11yPeak)}dB, target muted=${targetSilenced()}")
                                }
                            }
                        }
                        // Accessibility recording switched to after the own mic is taken by another app (sil branch below): within the judgment window only look at whether the own recording records sound; a low level is compensated by auto gain (since alpha.18 no longer falls back because of a low level)
                        if (a11yOn && tsPlan < 0 && !legacyOn && a11yChkSec in 0..3 && !tsAppNow) {
                            if (++a11yIdle >= 10) { slog('I', "accessibility recording: target app stopped recording, cannot judge, keeping source 6"); a11yChkSec = -1; a11yIdle = 0 }
                        } else if (a11yOn && tsPlan < 0 && !legacyOn && a11yChkSec in 0..3) {
                            a11yIdle = 0
                            if (a11yChkSec > 0) a11yPeak = maxOf(a11yPeak, secPk)
                            if (++a11yChkSec > 3) {
                                if (a11yPeak <= -100f) {
                                    slog('W', "accessibility recording only captured pure silence (${"%.0f".format(a11yPeak)}dB), falling back to recording source $a11yPrevSrc; ${swCtx(rec)}")
                                    a11yThread?.interrupt(); a11yThread = null; a11yBoost(false); a11yFailed = true; agc.stop()
                                    if (a11yPrevSrc >= 0) liveSource = a11yPrevSrc
                                    if (!rebuildRec("accessibility recording didn't help")) return
                                    continue
                                } else if (a11yPeak < a11yFloor - 10f) {
                                    val g0 = (a11yFloor - a11yPeak).coerceIn(0f, 30f)
                                    agc.start(a11yFloor, g0)
                                    slog('I', "accessibility recording is quiet: ${"%.0f".format(a11yPeak)}dB (before ${"%.0f".format(a11yFloor)}dB), staying on source 6 with auto gain +${"%.0f".format(g0)}dB")
                                    a11yChkSec = -1
                                } else { slog('I', "accessibility recording normal: input ${"%.0f".format(a11yPeak)}dB"); a11yChkSec = -1 }
                            }
                        }
                        if (sil) {
                            silSec++
                            if (!micHint.startsWith("麦克风被系统静音")) { micHint = MicZeroHint.TEXT_MUTED; slog('W', micHint) }
                            // 2.1.4-alpha.2 A1: the own recording is muted right after the target opens the mic (within 2 s) -> follow the same branches below as 'muted for 2 s' (order unchanged), saving about 1-2 s of blank at the start
                            if (fastAge >= 0 && silSec < 2) {
                                silSec = 2
                                slog('W', "target muted right after opening the mic, rebuilding immediately: ${fastAge}ms after mic open the own recording source $liveSource was muted by the system (${silWho()}), not waiting for the 2 s count")
                            }
                            if (silSec >= 2 && shmActive && inApp && ShellAudioRecord.privacySensitive) {
                                // In-process feeding + priv-app: a privacy-sensitive recording is still muted -> switch to a non-privacy recording, bypassing concurrent arbitration via CAPTURE_AUDIO_OUTPUT (Android 16+ also has BYPASS_CONCURRENT_RECORD_AUDIO_RESTRICTION)
                                silSec = 0
                                ShellAudioRecord.privacySensitive = false
                                slog('W', "in-process feeding: privacy-sensitive recording muted by the system (${silWho()}), switching to non-privacy recording (CAPTURE_AUDIO_OUTPUT bypasses concurrent arbitration)")
                                if (!rebuildRec("switching to non-private recording")) return
                                continue
                            }
                            if (silSec >= 2 && !a11yOn && !a11yFailed && appRecording()) {
                                // Mic taken by another app (WeChat etc.): first switch to accessibility recording so neither side is muted; if it is taken back again the other side would be muted (showing the mic is occupied)
                                silSec = 0
                                a11yFloor = lvlHist.maxOrNull() ?: -60f
                                if (a11yBoost(true)) {
                                    // round10 P1: own source 7 preempted by a target that also uses source 7 -> this time no longer fall back to source 7, and persist (voip_silence.txt)
                                    if (liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION &&
                                        android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION in targetSources()) {
                                        avoidVoip = true
                                        learnVoipSilence("measured: our source 7 is muted in favour of the target's source 7: ${silWho()}")
                                    }
                                    a11yPrevSrc = if (preOrigSrc >= 0) preOrigSrc else liveSource
                                    preOrigSrc = -1
                                    slog('W', "recording preempted by another app (${silWho()}), switching to accessibility recording: recording source $liveSource → 6, input before the change ${"%.0f".format(a11yFloor)}dB")
                                    liveSource = 6; a11yChkSec = 0; a11yPeak = -200f
                                    a11yThread = Thread({ try { while (true) { Thread.sleep(3000); a11yBoost(true, quiet = true) } } catch (_: InterruptedException) {} }, "a11y-keep").apply { isDaemon = true; start() }
                                    if (!rebuildRec("switching to accessibility recording")) return
                                    micHint = "麦克风被系统静音，正在重新接管"
                                    continue
                                } else a11yFailed = true
                            }
                            if (silSec >= 2) {
                                // Muted for 2 s: rebuild the recording (after the rebuild the shell becomes the most recently started recording, measured to recover on OPPO/OnePlus).
                                // If it recovered after the last rebuild -> rebuild with the same recording source again; if the last rebuild did not help -> switch to the next recording source (if all have been tried, only rebuild)
                                silSec = 0
                                var next = liveSource
                                if (liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION || !silGood) {
                                    while (silTry < silOrder.size) { val c = silOrder[silTry++]; if (c != liveSource && c !in silTried) { next = c; break } }
                                }
                                silTried += liveSource
                                silGood = false
                                slog('W', "recording source $liveSource muted by the system (${silWho()}), " + (if (next == liveSource) "rebuilding the original source" else "rebuilding with source $next"))
                                liveSource = next
                                if (!rebuildRec("muted by the system")) return
                                micHint = "麦克风被系统静音，正在重新接管"
                                continue
                            }
                        } else {
                            if (silTried.isNotEmpty() && !silGood) { silGood = true; slog('I', "recording source $liveSource is not muted (previously muted: ${silTried.joinToString(",")})") }
                            silSec = 0
                            if (micHint.startsWith("麦克风被系统静音")) micHint = ""
                        }
                    }
                }
                rdMax = maxOf(rdMax, System.nanoTime() - tr0)
                // ---- software echo cancellation (AEC3): before micRing / noise reduction / PitchShifter / RVC
                // alpha.18: auto gain (only enabled after switching to a low-gain recording source; when not enabled only measures the per-second raw level peak). The detection logic above has already finished using the raw inBuf
                if (rec != null && !muted) agc.process(inBuf, hop)
                var mic = inBuf
                if (tuneAec != 0) {
                    if (rec != null && liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && !sysAecOn && !sysAecWarned) {
                        sysAecWarned = true
                        slog('W', "system echo cancellation not in effect, using software echo cancellation (recording source 7, system AEC enabled=${aec?.let { e -> runCatching { e.enabled }.getOrNull() }})")
                    }
                    val why = when {
                        rec == null -> "receive only, own microphone not open"
                        EchoPolicy.sysAecBypass(liveSource, sysAecOn) -> "source 7 already has the system's echo cancellation"
                        softAec?.failed != null -> "error: ${softAec?.failed}"
                        monTrack == null && !previewPlaying -> "no reference signal (ear monitor off, no preview playing)"
                        else -> null
                    }
                    if (why == null) {
                        val sa = softAec ?: com.taocrypt.micmask.SoftAec { lv, m -> slog(lv, m) }.also { softAec = it }
                        // Reference and mic one to one: for every mic frame read (hop=480) take one reference frame.
                        // 2.1.1-alpha.7: the ear-return reference takes 'the 10 ms just played out' by the monTrack playback head (PlayoutAligner), and AEC3 only has to estimate the hardware/HAL delay
                        val mt = monTrack
                        if (mt != null && mt === monSeen) {
                            val hd = monHead(mt)
                            aecHeadOk = hd >= 0
                            // after alpha.7: the playout position prefers AudioTrack.getTimestamp() (includes HAL/DSP playout delay), extrapolated to this mic frame's recording moment + lead;
                            // if unavailable fall back to playbackHeadPosition (only reaches the mixer, AEC3 would have to estimate a DSP delay on the order of 200 ms by itself, and it hops by 20~40 ms)
                            if (monTsPoll-- <= 0) {
                                monTsPoll = 4
                                if (runCatching { mt.getTimestamp(monTs) }.getOrDefault(false)) { monTsFrame = monTs.framePosition; monTsNs = monTs.nanoTime }
                            }
                            if (capOk) aecCapTsFrames++ else aecCapEstFrames++
                            val nowTs = System.nanoTime()
                            val wr = aecAlign.written
                            val tsNow = com.taocrypt.micmask.TrackClock.framesAt(monTsFrame, monTsNs, nowTs, SR, wr)
                            val tsAt = com.taocrypt.micmask.TrackClock.framesAt(monTsFrame, monTsNs, capNs + AEC_REF_LEAD_MS * 1_000_000L, SR, wr)
                            if (tsNow >= 0) {
                                val lat = wr - tsNow
                                aecTsLatSum += lat; aecTsLatN++; aecTsLatMin = minOf(aecTsLatMin, lat); aecTsLatMax = maxOf(aecTsLatMax, lat)
                                if (hd >= 0) aecTsDiffSum += hd - tsNow
                            }
                            // round16: reference pre-delay (default 0; only > 0 when the AEC3 estimated delay stays very large and does not converge)
                            val preS = aecPre.preMs * SR / 1000L
                            if (tsAt >= 0) { aecTsFrames++; aecAlign.read(aecRef, hop, (tsAt - preS).coerceAtLeast(0L), smooth = true) }
                            else { aecHeadFrames++; aecAlign.read(aecRef, hop, if (hd >= 0) (hd - preS).coerceAtLeast(0L) else hd) }
                            val lq = aecAlign.lastQueue
                            aecAlignSum += lq; aecAlignN++; aecAlignMin = minOf(aecAlignMin, lq); aecAlignMax = maxOf(aecAlignMax, lq)
                        } else java.util.Arrays.fill(aecRef, 0.toShort())
                        if (previewPlaying || aecPrevRef.size() > 0) {
                            val k2 = aecPrevRef.read(aecTmp, 0, hop)
                            for (i in 0 until k2) aecRef[i] = (aecRef[i] + aecTmp[i]).coerceIn(-32768, 32767).toShort()
                        }
                        if (sa.render(aecRef, hop) && sa.process(inBuf, aecBuf)) {
                            mic = aecBuf
                            // ---- Fallback (2.1.1-alpha.7, made gentler later): with AEC on + speaker, ERLE stays < 3 dB and the reference has sound -> trigger;
                            // after triggering, duck by at most 8 dB only in echo-dominated frames, and release immediately and hold for 0.4 s when near-end speech occurs (the mic is clearly above the expected echo)
                            val nowD = System.nanoTime()
                            if (nowD - duckChkT >= 1_000_000_000L) { duckChkT = nowD; aecDuckAllowed = aecOnSpeaker(headsetOut()) }
                            val refDb = com.taocrypt.micmask.AecDuck.levelDb(aecRef, hop)
                            val micDb = com.taocrypt.micmask.AecDuck.levelDb(inBuf, hop)
                            val erle = sa.lastErle.let { if (it.isNaN()) 99f else it }
                            val g0 = aecDuck.gainDb
                            if (aecDuck.step(refDb, micDb, erle, aecDuckAllowed)) {
                                slog(if (aecDuck.engaged) 'W' else 'I', if (aecDuck.engaged)
                                    "AEC fallback: ERLE stays < 3 dB while the reference has sound (now ${"%.1f".format(erle)} dB, reference ${"%.0f".format(refDb)} dB), from now on the mic is ducked by at most ${"%.0f".format(aecDuck.maxDuckDb)} dB, only when the mic clearly follows the speaker (echo-dominated); not ducked while you speak"
                                    else "AEC fallback: released (${if (!aecDuckAllowed) "no longer on speaker / turned off" else "ERLE recovered to ${"%.1f".format(erle)} dB"})")
                            }
                            // round16: the reference pre-delay steps by the new AEC3 readings (counted only on speaker with a voiced reference)
                            if (sa.metricSeq != aecPreSeq) {
                                aecPreSeq = sa.metricSeq
                                if (aecPre.step(sa.lastDelayMs, sa.lastErle, refDb >= -50f, aecDuckAllowed && mt != null))
                                    slog('W', "AEC reference pre-delay → ${aecPre.preMs} ms (${aecPre.lastWhy}; speaker playout may have a delay the system does not report, the reference is pushed back accordingly)")
                            }
                            val g1 = aecDuck.gainDb
                            if (g0 < 0f || g1 < 0f) {
                                // within the frame, ramp the gain linearly from the previous frame to this one, to avoid clicks
                                val l0 = Math.pow(10.0, g0 / 20.0).toFloat(); val l1 = Math.pow(10.0, g1 / 20.0).toFloat()
                                for (i in 0 until hop) {
                                    val gl = l0 + (l1 - l0) * (i + 1) / hop
                                    aecBuf[i] = (aecBuf[i] * gl).toInt().coerceIn(-32768, 32767).toShort()
                                }
                            }
                        }
                    } else { aecPrevRef.clear(); aecDuck.reset(); aecPre.reset(); aecPreSeq = -1 }
                    val st = why ?: "working"
                    if (st != aecWhy) {
                        // 2.1.1-alpha.6: when switching from 'working' to bypass, first output this segment's stats once (previously sessions shorter than 10 s had no ERL/ERLE at all)
                        if (aecWhy == "working") aecReport("before the bypass")
                        slog('I', if (why == null) "AEC: processing started (reference=${if (monTrack != null) "ear return" else ""}${if (previewPlaying) " preview" else ""})" else "AEC: bypassed ($why)")
                        if (why == null) { aecRunT = System.nanoTime(); aecStatT = aecRunT }
                        aecWhy = st
                    }
                    val nowA = System.nanoTime()
                    // Stats: every 3 s for the first 30 s after processing starts, then every 10 s
                    val every = if (why == null && nowA - aecRunT < 30_000_000_000L) 3_000_000_000L else 10_000_000_000L
                    if (nowA - aecStatT >= every) {
                        aecStatT = nowA
                        if (why == null) aecReport("")
                        else slog('I', "AEC: bypassed ($why)")
                    }
                } else if (aecWhy != "off") {
                    if (aecWhy == "working") aecReport("before switching off")
                    softAec?.release(); softAec = null; aecPrevRef.clear(); aecDuck.reset(); aecPre.reset(); aecPreSeq = -1
                    slog('I', "AEC: turned off"); aecWhy = "off"
                }
                if (vpEnState == 1 && rec != null) vpEnrollFeed(mic, hop)
                if (rec != null) take?.feed(mic, hop)
                // Enrolling and the level meter keep the plain microphone: a voiceprint must not depend on these settings
                if (rec != null) mic = inF.process(mic, hop)
                // Voice focus: people nearby are taken out before the voice changer, the recogniser and the anonymity meter hear the microphone
                if (!liveExternal) { if (focus.enabled) mic = focusFeed.process(mic) else if (focusFeed.on) { focusFeed.reset(); focus.reset() } }
                if (bleepNew) renewBleeper(); if (alarmNew) renewAlarm()
                if (rec != null) { val now = mic; val held = bleeper?.process(mic, hop); mic = alarm?.process(now, held, hop) ?: held ?: mic }
                val saying = said.busy; mic = said.process(mic, hop)
                if (liveExternal) {
                    if (rec != null || saying) micRing.write(mic, 0, hop)
                    var e2 = 0.0
                    for (i in 0 until hop) { val x = inBuf[i] / 32768f; e2 += x * x }
                    liveLevelDb = (10 * Math.log10(e2 / hop + 1e-12)).toFloat()
                    liveFrames++
                    prime = SR * livePrimeMs / 1000
                    // MeanVC2 voiceprint voice (feat/meanvc2): the output comes in bursts of 0/1/2 blocks and doesn't use RVC's RvcPlayout (target by block length and speed test settings), but a simple prebuffer + the adaptation below
                    val mv2Here = liveRvcHere && engine?.mv2Active == true
                    val bufferedAi = liveRvcHere && !linkRx && !mv2Here && (schedPr3 || profileKey != null)
                    val under: Boolean
                    val k: Int
                    val held = cover.holding
                    if (held) { k = 0; under = false; fadeInNext = true } else if (bufferedAi) {
                        val blockMs = (tierPrimeMs - 80).coerceIn(0, outRing.capacity * 1000 / SR)
                        val before = rvcPlayout.primed
                        val underBefore = rvcPlayout.underruns
                        val owner = engine?.takeIf { rvcPlayout.readSamples == 0L && profileKey != null &&
                            livePrimeMs == tierPrimeMs && !rebuildEngine && !synthDirty && engineState == "运行" }
                        val hold = owner?.measuredStartupHoldMs(blockMs) ?: 0
                        k = rvcPlayout.read(outRing, ext, prime, blockMs * SR / 1000, engGen, hold, nowRd)
                        prime = rvcPlayout.targetSamples
                        if (prime != outTargetLogged) {
                            // 2.1.4-alpha.1: log playback target changes (underrun padding deepened / falling back after stabilizing / tier or voice switch) one entry each; the number of changes is bounded by the number of underruns, so it does not flood the log
                            if (outTargetLogged >= 0) slog('I', "RVC_OUT_TARGET fromMs=${outTargetLogged * 1000 / SR} toMs=${prime * 1000 / SR} " +
                                "baseMs=${(prime - rvcPlayout.extraSamples) * 1000 / SR} extraMs=${rvcPlayout.extraSamples * 1000 / SR} reason=${rvcPlayout.targetReason}")
                            outTargetLogged = prime
                        }
                        primed = rvcPlayout.primed
                        under = rvcPlayout.underruns != underBefore
                        if (!before && k > 0) fadeInNext = true
                        if (under && rvcPlayout.usedMeasuredStartup) engine?.rejectMeasuredStart()
                    } else {
                        if (!primed && outRing.size() >= prime) { primed = true; fadeInNext = true; if (linkRx) { rxRate.reset(keepDrift = true); rxEverPrimed = true }
                            if (mv2Here) slog('I', "MeanVC2 starts playing: output buffer ${outRing.size() * 1000 / SR}ms (starting amount ${prime * 1000 / SR}ms, $underruns underruns)") }
                        k = if (primed) (if (linkRx) rxRate.read(ext, hop) else outRing.read(ext, 0, hop)) else 0
                        under = primed && k < hop
                        if (under) primed = false
                    }
                    val ob = outRing.size() + (if (linkRx) rxRate.buffered() else 0); obMin = minOf(obMin, ob); obMax = maxOf(obMax, ob)
                    if (traceFirstRvcRead && k > 0) {
                        traceFirstRvcRead = false
                        slog('I', "RVC_START_PLAYOUT session=$armGen atMs=${System.nanoTime() / 1_000_000} " +
                            "primeMs=${prime * 1000 / SR} outRemainingMs=${ob * 1000 / SR} buffered=$bufferedAi")
                    }
                    if (under) { underruns++; val nearRb = System.nanoTime() - lastRecRebuildNs < 1_500_000_000L
                        slog('W', "underrun #$underruns: output buffer down to only ${k * 1000 / SR}ms" + if (nearRb) " (within 1.5 s after a recording rebuild, not counted towards automatic tier downgrade)" else "")
                        if (openAggrNs != 0L && !openAggrOff && nowRd - openAggrNs < TargetOpenRules.QUIET_GUARD_MS * 1_000_000L) {
                            openAggrOff = true
                            slog('W', "target mic open: underrun ${(nowRd - openAggrNs) / 1_000_000}ms after aggressive trimming, the mic-open trimming of this voice-changing session reverts to the original criterion (pre-buffer + margin)")
                        }
                        // round8 P1-b: underruns caused by a source switch / recording rebuild are not due to insufficient compute and do not count towards a tier downgrade
                        if (!nearRb) engine?.takeIf { engineState == "运行" }?.noteTrouble("output underrun") }
                    // after-211: adaptive pre-buffer (on Dimensity at the 0.5 s tier outBuf stayed at 500-1050 ms for a long time, with 3 whole-session underruns, and a 580 ms pre-buffer is too conservative)
                    if (!bufferedAi && !linkRx && liveRvcHere && tierPrimeMs > 0 && (primed || under)) {
                        // MeanVC2: the lower limit is the start amount (300 ms, P1 dropout fix), plus at most 120 ms after dropouts; in steady operation the latency is pushed down by "output buffer reclaim" during silence, not by shrinking the prebuffer
                        val floor = if (mv2Here) tierPrimeMs else maxOf(220, (tierPrimeMs - 80) * 6 / 10)
                        if (primeAdaptNs == 0L) primeAdaptNs = nowRd
                        if (under && System.nanoTime() - lastRecRebuildNs >= 1_500_000_000L) {
                            val nv = minOf(if (mv2Here) tierPrimeMs + 120 else tierPrimeMs, livePrimeMs + 120)
                            if (nv != livePrimeMs) { slog('I', "pre-buffer adaptation: underrun, ${livePrimeMs}ms → ${nv}ms"); livePrimeMs = nv }
                            primeAdaptNs = nowRd
                        } else if (nowRd - primeAdaptNs >= 20_000_000_000L) {
                            primeAdaptNs = nowRd
                            val nv = maxOf(floor, livePrimeMs - 60)
                            if (nv < livePrimeMs) { slog('I', "pre-buffer adaptation: no underrun for 20 s, ${livePrimeMs}ms → ${nv}ms (floor ${floor}ms)"); livePrimeMs = nv }
                        }
                    } else if (!primed) primeAdaptNs = 0L
                    // When the backlog exceeds 'pre-buffer + one block', drop the old part back to the pre-buffer: the startup backlog does not hang around and turn into latency (1.13 measured stable at 0.7~1 s)
                    // alpha104: only trim when the backlog exceeds 1 s and there was no voice in the output for the last 0.5 s, so silence is trimmed rather than half a sentence
                    // alpha.6: the threshold dropped from 'pre-buffer + 1 s' to 'pre-buffer + one block' (at least 250 ms). On OnePlus at the 0.5 s tier outBuf stayed at 600-1150 ms for a long time and never reached 1580 ms, hanging about half a second extra
                    // alpha.9: previously as soon as it exceeded 'pre-buffer + one block' it was trimmed to exactly the pre-buffer. Blocks are pushed in whole, and the buffer naturally sawtooths between 'trough ~ trough + one block',
                    // trimming to the pre-buffer right after a block was just pushed left only pre-buffer - block interval (330 - 260 ≈ 70 ms) before the next block, and a slight stall in mic reading caused an underrun (TB323FU 22:11:43).
                    // Now: look only at the 'trough' -- only if the minimum buffer over a complete 1 s window is still above pre-buffer + margin does it count as persistent backlog; the amount trimmed = trough - pre-buffer,
                    // i.e. pull the trough back to the pre-buffer (normally the trough is already below the pre-buffer), and after trimming keep at least pre-buffer + margin. Margin = max(120 ms, half a block)
                    // Link receive (remote pushes packet by packet, no 'whole block'): block counted as 40 ms, margin 30 ms, and no silent segment required -- used to absorb clock drift between two devices and the backlog after a Wi-Fi burst
                    val blkS = if (linkRx) SR * 40 / 1000 else maxOf(SR / 4, SR * (livePrimeMs - 80).coerceAtLeast(0) / 1000)
                    val trimJit = if (linkRx) SR * 30 / 1000 else maxOf(SR * 120 / 1000, blkS / 2)
                    var obNow = outRing.size()
                    if (primed) trimWinMin = minOf(trimWinMin, obNow) else { trimWinMin = 0; trimLastMin = -1 }
                    if (nowRd - trimWinT >= 1_000_000_000L) {
                        trimWinT = nowRd; trimLastMin = trimWinMin; trimWinMin = Int.MAX_VALUE
                        // round7 N6: continuously adjust the read rate by the trough of the last 1 s, pulling the trough toward the pre-buffer (replaces trimming once per second)
                        if (linkRx && primed && trimLastMin >= 0) rxRate.update(trimLastMin, prime)
                    }
                    val valley = if (bufferedAi) rvcValley.observe(nowRd, obNow, primed) else if (trimLastMin < 0) -1 else minOf(trimLastMin, trimWinMin)
                    // Target opens the mic (push-to-talk / call connected): at this moment outRing is full of old audio from before the press (the audio in the buffer is later than now by end-to-end + buffer ≈ 0.6 s or more),
                    // trim the excess at once so the first sentence after the press enters the other side's recording earlier. The lower bound is exactly the same as silent-segment trimming: pull the trough of the last 1 s back to the pre-buffer, and keep at least pre-buffer + margin,
                    // regardless of whether there is voice, not requiring the trough to exceed the margin; if the trough is not above the pre-buffer do not trim. Do not trim if detection is later than 0.5 s (watchdog stuck) or there are no complete 1 s stats yet, to avoid trimming sound after the press or trimming in an unclear state
                    val firstSpeechReserve = if (firstSpeechGuardOn && liveRvcHere && !linkRx && primed)
                        (engine?.firstSpeechReserveMs ?: 0) * SR / 1000 else 0
                    var joinArm = false
                    val openEv = tgtOpenNs.getAndSet(0L)
                    if (openEv != 0L) {
                        val late = (nowRd - openEv) / 1_000_000
                        // 2.1.4-alpha.2 A2: when the output in the last 1 s before the mic opened was all silence (no voice peaks) and weak-device protection was not triggered this time -> aggressive criterion: trough pulled to max(150 ms, half the pre-buffer);
                        // otherwise the original criterion (trough pulled back to the pre-buffer, keeping at least pre-buffer + margin). Link receive does not use the aggressive criterion
                        val quietOk = !linkRx && !openAggrOff && System.nanoTime() - lastVoicedNs > TargetOpenRules.QUIET_BEFORE_MS * 1_000_000L
                        val keep = firstSpeechTrimKeep(obNow, valley,
                            TargetOpenRules.openKeep(obNow, valley, prime, trimJit, SR, quietOk), firstSpeechReserve)
                        val qTgt = TargetOpenRules.quietTarget(prime, SR)
                        val rule = if (quietOk) "active rule: silent for 1 s before the microphone opened, lowest level pulled to ${qTgt * 1000 / SR}ms (half the pre-buffer, at least ${TargetOpenRules.QUIET_KEEP_MIN_MS}ms)"
                            else "original rule: pre-buffer ${livePrimeMs}ms + margin ${trimJit * 1000 / SR}ms" + if (openAggrOff) ", active rule off this time (protection for slow phones)" else ""
                        val why = when {
                            !primed -> "not playing yet (pre-buffering), nothing trimmed"
                            late > 500 -> "detected ${late}ms late, nothing trimmed (so that no sound after the button press is lost)"
                            valley < 0 -> "no buffer statistics for a full second yet, nothing trimmed"
                            keep >= obNow -> "the lowest level of the last second, ${valley * 1000 / SR}ms, is already at the limit; $rule"
                            else -> null
                        }
                        if (why == null) {
                            val removed = if (bufferedAi) trimQuietHead(keep, minOf(blkS, obNow - keep)) else outRing.trimTo(keep, obNow - keep)
                            if (bufferedAi) rvcValley.trimmed(removed)
                            joinArm = removed > 0
                            if (quietOk && removed > 0) openAggrNs = nowRd
                            slog('I', "target mic open: trimmed old backlog ${removed * 1000 / SR}ms, ${outRing.size() * 1000 / SR}ms left (trough of the last 1 s ${valley * 1000 / SR}ms; $rule)")
                            trimLastMin = -1; trimWinMin = Int.MAX_VALUE; trimWinT = nowRd
                            obNow = if (firstSpeechReserve > 0) outRing.size() else keep
                        } else slog('I', "target mic open: trimmed old backlog 0ms, ${obNow * 1000 / SR}ms left ($why)")
                    }
                    // round7 N6: Link receive only trims on a burst backlog (trough more than 200 ms above the pre-buffer); the usual clock difference / slow consumption is left to continuous catch-up
                    val trimOver = if (linkRx) SR / 5 else trimJit
                    if (!joinArm && obNow > prime + blkS && valley > prime + trimOver && (linkRx || System.nanoTime() - lastVoicedNs > 500_000_000L)) {
                        val keep = firstSpeechTrimKeep(obNow, valley,
                            maxOf(prime + trimJit, obNow - (valley - prime)), firstSpeechReserve)
                        if (keep < obNow) {
                            val removed = if (bufferedAi) trimQuietHead(keep, minOf(blkS, obNow - keep)) else outRing.trimTo(keep, obNow - keep)
                            if (bufferedAi) rvcValley.trimmed(removed)
                            if (linkRx && removed > 0) { joinArm = true; rxTrimS += removed.toLong() }   // voiced segments are also trimmed: the first 5 ms of the next frame is smoothly joined
                            if (bufferedAi && removed > 0 && lastQuietTrim) joinArm = true                 // what was trimmed is noise floor, not pure 0: the next frame is smoothly joined
                            // after-211: when the start is not a quiet segment and nothing can be trimmed, log at most one entry per 5 s (previously one 'dropped 0ms' entry every 10 ms flooded the log)
                            if (removed > 0 || nowRd - trimZeroLogNs >= 5_000_000_000L) {
                                if (removed == 0) trimZeroLogNs = nowRd
                                slog('I', (if (linkRx) "link: receive buffer too full (drift/burst)" else "too much output waiting (silent part)") + ": trough of the last 1 s ${valley * 1000 / SR}ms > pre-buffer ${livePrimeMs}ms + margin ${trimJit * 1000 / SR}ms, " +
                                    "dropped ${removed * 1000 / SR}ms${if (bufferedAi && removed > 0 && lastQuietTrim) " (noise-floor segment)" else ""}, remaining ${outRing.size() * 1000 / SR}ms" +
                                    (if (removed == 0) " (speech at the beginning, trimming in a quiet part instead; not logged again for 5 s)" else ""))
                            }
                            if (removed > 0) { trimLastMin = -1; trimWinMin = Int.MAX_VALUE; trimWinT = nowRd }
                        }
                    }
                    // after-alpha.4: blocks are pushed in whole, and the buffer sawtooths between 'trough ~ trough + one block'. If another block happens to arrive at the moment the start-up pre-buffer fills,
                    // the trough hangs a whole extra block and stays there, so each start has a latency difference of about one block (vivo V2329A 300 ms tier, pre-buffer 380 ms: in the same version some sessions had a trough of 80-120 ms,
                    // others 280-410 ms). The trimming above only acts when the trough exceeds the pre-buffer, and does not cover this case. Here, in silent segments, slowly reclaim the trough to SLOW_VALLEY_MS:
                    // only act when the trough is 30 ms or more above it, at most once per 1 s and at most 80 ms each time, the amount trimmed never exceeds trough - target (the trough after trimming is not below the target), and only quiet segments are trimmed.
                    // Target trough 150 ms: after running 50 s with a trough of 80-100 ms an underrun happened once when the target opened the mic, so do not reclaim lower.
                    // alpha.5 measurement (V2329A 11:33): with a 200 ms target, 60 ms every 3 s and the post-trim buffer required to be >= the pre-buffer, a 6-8 s session only reclaimed 60-120 ms, the trough stayed at 250-300 ms, too slow
                    else if (!joinArm && !linkRx && primed && valley >= 0 && valley > maxOf(SR * SLOW_VALLEY_MS / 1000, firstSpeechReserve) + SR * 30 / 1000 &&
                        System.nanoTime() - lastVoicedNs > 500_000_000L && nowRd - slowTrimNs >= 1_000_000_000L) {
                        slowTrimNs = nowRd
                        val floor = maxOf(SR * SLOW_VALLEY_MS / 1000, firstSpeechReserve)
                        val keep = obNow - minOf(valley - floor, SR * 80 / 1000)
                        if (keep < obNow) {
                            val removed = if (bufferedAi) trimQuietHead(keep, obNow - keep) else outRing.trimTo(keep, obNow - keep)
                            if (bufferedAi) rvcValley.trimmed(removed)
                            if (bufferedAi && removed > 0 && lastQuietTrim) joinArm = true
                            if (removed > 0) {
                                slog('I', "output buffer reclaimed: trough of the last 1 s ${valley * 1000 / SR}ms above target ${floor * 1000 / SR}ms (pre-buffer ${livePrimeMs}ms), dropped ${removed * 1000 / SR}ms in the silent segment, remaining ${outRing.size() * 1000 / SR}ms")
                                trimLastMin = -1; trimWinMin = Int.MAX_VALUE; trimWinT = nowRd
                            }
                        }
                    }
                    var pk = 0
                    for (i in 0 until hop) { fxBuf[i] = if (i < k) ext[i] / 32768f else 0f; if (i < k) pk = maxOf(pk, kotlin.math.abs(ext[i].toInt())) }
                    if (fadeInNext && k > 0) { for (i in 0 until k) fxBuf[i] *= rampIn[i]; fadeInNext = false }
                    if (joinNext && k > 0) {
                        val n = minOf(k, declickN)
                        for (j in 0 until n) { val a = (j + 1f) / (n + 1); fxBuf[j] = lastExt * (1f - a) + fxBuf[j] * a }
                        joinNext = false
                    }
                    if (joinArm) joinNext = true
                    if (k < hop) {
                        val a = if (k > 0) fxBuf[k - 1] else lastExt
                        if (a != 0f) { val n = minOf(hop - k, declickN); for (j in 0 until n) fxBuf[k + j] = a * (n - 1 - j) / n }
                    }
                    if (linkRx) {
                        // round7 N6: on underrun / re-pre-buffering pad with comfort noise (based on the noise floor of recently received sound, -72~-50 dBFS), not pure silence, to reduce AGC / noise-reduction twitching on the other side's VoIP
                        if (k == hop) {
                            var e2 = 0.0; for (i in 0 until hop) { val x = ext[i] / 32768.0; e2 += x * x }
                            val db = (10 * Math.log10(e2 / hop + 1e-12)).toFloat()
                            cnFloorDb = if (db < cnFloorDb) maxOf(db, cnFloorDb - 3f) else minOf(db, cnFloorDb + 0.05f)
                            cnRun = 0
                        } else if (rxEverPrimed) {
                            val amp = Math.pow(10.0, cnFloorDb.coerceIn(-72f, -50f) / 20.0).toFloat() * 1.7f
                            for (i in k until hop) {
                                cnLp += 0.35f * ((cnRnd.nextFloat() * 2f - 1f) - cnLp)
                                val fin = if (cnRun < declickN) (cnRun + 1f) / declickN else 1f
                                fxBuf[i] += cnLp * amp * fin; cnRun++
                            }
                            cnSamples += hop - k
                        }
                    }
                    lastExt = fxBuf[hop - 1]
                    if (k == hop) { aiTrk.push(fxBuf, 0, hop); if (aiTrk.voiced) aiPitch.learn(micmask.core.F0Habits.st(aiTrk.f0)) }
                    if (pk > VOICED_PEAK) lastVoicedNs = System.nanoTime()
                    val aiSt = if (liveRvcHere) tuneFormant else 0f; seek(FloatArray(4) { micmask.core.FormantEnvShifter.DEF_HZ[it] * Math.pow(2.0, aiSt / 12.0).toFloat() })
                    // the privacy protections (Maximum privacy, Mask redundant traits, Hide from speech analytics, pause shuffle) on the AI voice;
                    // a bypass when they are all off
                    try {
                        shaper.begin(fxBuf, hop, 0f)
                        if (shaper.grainMs != shGrain) { shGrain = shaper.grainMs; shifter = PitchShifter(SR, shGrain) }
                        if (shaper.shifts(1f)) for (i in 0 until hop) fxBuf[i] = shifter.process(fxBuf[i], shaper.ratio(1f))
                        shaper.process(fxBuf, hop)
                    } catch (t: Exception) { if (!stumble(t)) throw t; java.util.Arrays.fill(fxBuf, 0f); shGrain = -1 }
                    var m2 = 0.0; for (i in 0 until hop) { val x = mic[i] / 32768.0; m2 += x * x }
                    if (micLvl.feed(kotlin.math.sqrt(m2 / hop).toFloat())) sinceSpeech = 0 else sinceSpeech++
                    finish(fxBuf, mic, hop, missing = !held && k < hop && sinceSpeech < 150, ready = if (held) outRing.size() >= prime else k == hop, score = liveRvcHere && !linkRx)
                    for (i in 0 until hop) {
                        val v = outF.pcm16(fxBuf[i])
                        tapBuf[i] = v.toShort()
                        val lo = (v and 0xff).toByte(); val hi = ((v shr 8) and 0xff).toByte()
                        val o = i * FRAME_BYTES
                        outBytes[o] = lo; outBytes[o + 1] = hi; outBytes[o + 2] = lo; outBytes[o + 3] = hi
                    }
                    val tw0 = System.nanoTime()
                    if (!writeOutLive(outBytes, tapBuf)) break
                    wrMax = maxOf(wrMax, System.nanoTime() - tw0)
                    val now = System.nanoTime()
                    if (linkRx) rxMinFrames += hop
                    if (now - statT >= 1_000_000_000L) secStat(now)
                    // round7 N6: Link receive logs one consumption-rate measurement line per minute (injection actually written / wall clock)
                    if (linkRx && now - rxMinT >= 60_000_000_000L) {
                        val wallMs = (now - rxMinT) / 1_000_000
                        val dropMs = (liveDropSamples - rxMinDrop0) * 1000 / SR
                        val wrMs = rxMinFrames * 1000 / SR - dropMs
                        val rs = rxRate
                        slog('I', "Link receive: in the last ${wallMs / 1000} s injection wrote ${wrMs}ms / wall clock ${wallMs}ms = ${"%.3f".format(wrMs.toDouble() / wallMs)}; " +
                            "monotonic clock cadence restarts ${rxResync - rxMinResync}, skipped ${(rxSkipNs - rxMinSkipNs) / 1_000_000}ms; dropped on write failure ${dropMs}ms; burst trimming ${(rxTrimS - rxMinTrimS) * 1000 / SR}ms; " +
                            "underruns ${underruns - rxMinUnder0}, comfort noise ${cnSamples * 1000 / SR}ms; current catch-up ${"%.3f".format(rs.ratio)} (input ${rs.consumedIn * 1000 / SR}ms → output ${rs.produced * 1000 / SR}ms)")
                        rxMinT = now; rxMinFrames = 0; rxMinDrop0 = liveDropSamples; rxMinUnder0 = underruns; rxMinResync = rxResync; rxMinSkipNs = rxSkipNs; rxMinTrimS = rxTrimS; cnSamples = 0
                    }
                    continue
                }
                var e = 0.0
                val ratio = Math.pow(2.0, liveSemis / 12.0).toFloat()
                for (i in 0 until hop) {
                    val x0 = inBuf[i] / 32768f
                    e += x0 * x0   // level (for detection) still taken from the raw microphone
                    fxBuf[i] = mic[i] / 32768f
                }
                val sp = speech
                // Speech mode: the mic only feeds the recogniser; the target hears the synthetic voice (or silence), never the mic
                try {
                if (sp != null) { sp.feed(mic, hop); sp.read(fxBuf, hop); seek(micmask.core.FormantEnvShifter.DEF_HZ) } else {
                shaper.begin(fxBuf, hop, liveSemis)
                if (shaper.grainMs != shGrain) { shGrain = shaper.grainMs; shifter = PitchShifter(SR, shGrain) }
                // Vibrato / jitter / intonation move the pitch every sample, so bypass is decided per block (no clicks around ratio 1)
                if (shaper.shifts(ratio)) for (i in 0 until hop) fxBuf[i] = shifter.process(fxBuf[i], shaper.ratio(ratio))
                shaper.process(fxBuf, hop); seek(shaper.formantHz)
                }
                } catch (t: Exception) { if (!stumble(t)) throw t; java.util.Arrays.fill(fxBuf, 0f); shGrain = -1 }
                finish(fxBuf, mic, hop, missing = false, ready = true, score = true)
                for (i in 0 until hop) {
                    val v = outF.pcm16(fxBuf[i])
                    tapBuf[i] = v.toShort()
                    val lo = (v and 0xff).toByte(); val hi = ((v shr 8) and 0xff).toByte()
                    val o = i * FRAME_BYTES
                    outBytes[o] = lo; outBytes[o + 1] = hi; outBytes[o + 2] = lo; outBytes[o + 3] = hi
                }
                liveLevelDb = (10 * Math.log10(e / hop + 1e-12)).toFloat()
                liveFrames++
                val tw1 = System.nanoTime()
                if (!writeOutLive(outBytes, tapBuf)) break
                wrMax = maxOf(wrMax, System.nanoTime() - tw1)
                // round7 N13: normal voice changing previously had no per-second stats at all (one could not see semitones 0 / target not opening the mic / injection not being drained)
                val nowN = System.nanoTime()
                if (nowN - statT >= 1_000_000_000L) secStat(nowN)
            }
        } catch (t: Throwable) {
            if (t is OutOfMemoryError && running) {
                oomRestart = true
                slog('E', "liveLoop out of memory (heap ${heapLine()}): ${t.message}")
            } else {
                lastError = describe(t)
                slog('E', "liveLoop", t)
            }
        } finally {
            watchdogStop.set(true)
            watchdog?.interrupt()
            curRec = null; loop.reset(); bleeper?.stop(); bleeper = null; alarm?.stop(); alarm = null
            a11yThread?.interrupt(); a11yThread = null
            if (a11yOn) a11yBoost(false)
            runCatching { rec?.stop() }
            runCatching { aec?.release() }; runCatching { ns?.release() }; aec = null; ns = null; sysAecOn = false
            if (softAec?.ready == true) runCatching { aecReport("at the stop") }
            runCatching { softAec?.release() }; softAec = null; aecPrevRef.clear(); aecDuck.reset()
            runCatching { rec?.release() }
            btRestore("voice changing stopped")
        }
    }

    /**
     * Voice changing ended by itself (error, out of memory): keep the microphone taken over and send silence until the user stops (TX_DISARM)
     * or starts again, instead of handing the recording apps the real voice.
     */
    private fun holdSilence() {
        phase = "HOLD"; leakFlag = false; sfx = null; said.stop()
        slog('E', "voice changing ended by itself ($lastError): sending silence until stopped, the apps do not get the real microphone")
        runCatching { engine?.stop() }; speech?.stop()
        val mono = ShortArray(SR / 100); val fb = FloatArray(mono.size); val bytes = ByteArray(CHUNK_BYTES)
        var next = System.nanoTime(); val gen = armGen
        while (running && gen == armGen) {
            val ok = runCatching {
                bridgeOut(mono, fb, 0)
                for (i in mono.indices) {
                    val v = mono[i].toInt(); val o = i * FRAME_BYTES
                    bytes[o] = v.toByte(); bytes[o + 1] = (v shr 8).toByte(); bytes[o + 2] = bytes[o]; bytes[o + 3] = bytes[o + 1]
                }
                writeOutLive(bytes, mono)
            }.getOrDefault(false)
            // the injection track may be what broke: the registered policy alone keeps the real microphone away, so just try again later
            if (!ok) next += 1_000_000_000L
            next += 10_000_000L
            val d = next - System.nanoTime()
            if (d > 0) java.util.concurrent.locks.LockSupport.parkNanos(d) else if (d < -100_000_000L) next = System.nanoTime()
        }
    }

    // ------------------------------------------------------------ injection track

    /** The way that has been built successfully in this process (manual-LL / manual-NO / src), preferred next time */
    @Volatile private var trackWay: String? = null
    @Volatile private var lastTrackErr = ""

    /**
     * Build the injection track. Two ways:
     *  - src: AudioPolicy.createAudioTrackSource(mix). When it builds the AudioTrack internally it does not pass a Context,
     *    on Android 17 (measured on OnePlus PMS110, Redmi 24117RK2CC) it throws Cannot create AudioTrack in the shell process.
     *  - manual: build by hand the way createAudioTrackSource does, but with a Context (AudioTrack.Builder.setContext, API 34+):
     *    public setUsage(USAGE_VIRTUAL_SOURCE) + addTag("addr=<mix registration>"), format taken from the mix's format,
     *    buffer max(minBuf, 2x10ms), LOW_LATENCY first then NONE (idea from SR-Voiceover-Roulette, MIT).
     *    Reflective setSystemUsage(VIRTUAL_SOURCE) reports Invalid system usage 15 on Android 17, so the public setUsage is used.
     * Android 17+ tries manual first then src; 34-36 try src first (existing behaviour) then manual; older versions only have src.
     */
    private fun newInjectTrack(pol: Any, mix: Any): AudioTrack? {
        lastTrackErr = ""
        val ways = ArrayList<String>()
        val manualOk = Build.VERSION.SDK_INT >= 34
        if (Build.VERSION.SDK_INT >= 37) { if (manualOk) ways += listOf("manual-LL", "manual-NO"); ways += "src" }
        else { ways += "src"; if (manualOk) ways += listOf("manual-LL", "manual-NO") }
        trackWay?.let { w -> if (ways.remove(w)) ways.add(0, w) }
        val errs = ArrayList<String>()
        for (w in ways) {
            val t = runCatching { if (w == "src") srcTrack(pol, mix) else manualTrack(mix, w == "manual-LL") }
                .onFailure { errs += "$w: ${describe(it)}" }.getOrNull()
            if (t != null && t.state == AudioTrack.STATE_INITIALIZED) {
                if (trackWay != w) slog('I', "injection track build method: $w" + if (errs.isEmpty()) "" else " (earlier failures: ${errs.joinToString("; ")})")
                trackWay = w
                return t
            }
            if (t != null) { errs += "$w: state=${t.state}"; runCatching { t.release() } }
        }
        lastTrackErr = errs.joinToString("; ")
        slog('E', "injection track build failed: $lastTrackErr")
        return null
    }

    /** getRegistration / setContext go through reflection; to be safe, open up hidden APIs (the shell process is generally not restricted anyway) */
    private val hiddenApiOnce by lazy {
        runCatching {
            val vm = Class.forName("dalvik.system.VMRuntime")
            val rt = vm.getMethod("getRuntime").invoke(null)
            vm.getMethod("setHiddenApiExemptions", Array<String>::class.java).invoke(rt, arrayOf("L"))
        }
        Unit
    }

    private fun srcTrack(pol: Any, mix: Any): AudioTrack? {
        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        return polCls.getMethod("createAudioTrackSource", mixCls).invoke(pol, mix) as AudioTrack?
    }

    private fun manualTrack(mix: Any, lowLatency: Boolean): AudioTrack {
        val c = shellCtx ?: throw IllegalStateException("no Context")
        hiddenApiOnce
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val reg = mixCls.getMethod("getRegistration").invoke(mix) as String?
        if (reg.isNullOrEmpty()) throw IllegalStateException("couldn't get the mix registration")
        val mf = mixCls.getMethod("getFormat").invoke(mix) as AudioFormat
        val ch = if (mf.channelCount == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val tf = AudioFormat.Builder().setSampleRate(mf.sampleRate).setChannelMask(ch).setEncoding(mf.encoding).build()
        val ab = android.media.AudioAttributes.Builder().setUsage(USAGE_VIRTUAL_SOURCE)
        android.media.AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
            .invoke(ab, if (reg.startsWith("addr=")) reg else "addr=$reg")
        val minBuf = AudioTrack.getMinBufferSize(tf.sampleRate, ch, tf.encoding)
        val bps = if (tf.encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        val buf = maxOf(minBuf, tf.sampleRate / 100 * (if (ch == AudioFormat.CHANNEL_OUT_MONO) 1 else 2) * bps * 2)
        val b = AudioTrack.Builder().setAudioAttributes(ab.build()).setAudioFormat(tf)
            .setBufferSizeInBytes(buf).setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(if (lowLatency) AudioTrack.PERFORMANCE_MODE_LOW_LATENCY else AudioTrack.PERFORMANCE_MODE_NONE)
        AudioTrack.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, c)
        return b.build()
    }

    // ---- round7 N3: after a game takes over, 'stuck -> rebuild the injection track' is done synchronously in the injection thread, and new AudioTrack blocks for about 9 s before throwing
    // Cannot create AudioTrack (League of Legends mobile log: breaks for 10 s every time). Changed to build the track in the background with a 1.5 s limit; on timeout / failure directly re-register the injection policy.
    // When the foreground is a game, or track building failed / timed out within the last 60 s, on the first stall re-register directly and no longer rebuild the track.
    /** Background injection track rebuild in progress: injection writes are dropped directly meanwhile (voice changing does not end) */
    @Volatile private var trackRebuilding = false
    /** +1 for each background rebuild; a track that finishes building late after a timeout abandonment is invalidated by generation */
    @Volatile private var trackGen = 0
    /** Moment of the latest track build failure / timeout (0 = none) */
    @Volatile private var trackFailNs = 0L
    private val TRACK_REBUILD_WAIT_MS = 1500L

    /** Whether the foreground is a game (app category = game, or a known game package that takes over audio) */
    private fun fgGame(): String? = runCatching {
        val pkg = fgPkg().takeIf { it != "?" && it.isNotBlank() } ?: return null
        if (pkg in KNOWN_GAMES) return pkg
        val ai = shellCtx?.packageManager?.getApplicationInfo(pkg, 0) ?: return null
        @Suppress("DEPRECATION")
        if ((Build.VERSION.SDK_INT >= 26 && ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) || (ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0) pkg else null
    }.getOrNull()
    private val KNOWN_GAMES = setOf("com.tencent.lolm", "com.tencent.tmgp.sgame", "com.tencent.tmgp.pubgmhd", "com.tencent.ig", "com.tencent.tmgp.cf",
        "com.tencent.tmgp.speedmobile", "com.miHoYo.Yuanshen", "com.miHoYo.hkrpg", "com.netease.party", "com.netease.dwrg", "com.tencent.jkchess")

    /**
     * Rebuild the injection track in the background, waiting at most [waitMs]: returns true when built; returns false on failure / timeout (a track that finishes late after a timeout is also invalidated and released).
     * The caller is in the injection thread, and during the wait [trackRebuilding] is true and writes are dropped directly.
     */
    private fun rebuildTrackTimed(waitMs: Long): Boolean {
        val pol = policy ?: return false
        val mix = mixObj ?: return false
        val g = ++trackGen
        trackRebuilding = true
        runCatching { track?.stop() }; runCatching { track?.release() }; track = null
        val done = java.util.concurrent.CountDownLatch(1)
        val ok = java.util.concurrent.atomic.AtomicBoolean(false)
        val t0 = System.nanoTime()
        Thread({
            try {
                val t = runCatching { newInjectTrack(pol, mix) }.getOrNull()
                val late = g != trackGen || !running || policy !== pol
                if (t == null || t.state != AudioTrack.STATE_INITIALIZED || late) {
                    runCatching { t?.release() }
                    if (late && t != null) slog('W', "injection track finished building late (${(System.nanoTime() - t0) / 1_000_000}ms, already switched to re-take-over), releasing")
                } else { t.play(); track = t; ok.set(true) }
            } finally { done.countDown() }
        }, "micmask-track-rebuild").apply { isDaemon = true; start() }
        val inTime = runCatching { done.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!inTime) { trackGen++; slog('W', "injection track rebuild not finished within ${waitMs}ms (system track building is stuck), giving up waiting") }
        trackRebuilding = false
        if (ok.get()) { slog('W', "injection track rebuilt (${(System.nanoTime() - t0) / 1_000_000}ms)"); return true }
        trackFailNs = System.nanoTime()
        return false
    }

    /** When the injection track becomes invalid (system audio service restart, etc.) rebuild one from the same policy; returns false on failure */
    private fun rebuildTrack(): Boolean = runCatching {
        val pol = policy ?: return false
        val mix = mixObj ?: return false
        runCatching { track?.stop() }; runCatching { track?.release() }
        val t = newInjectTrack(pol, mix)
        if (t == null || t.state != AudioTrack.STATE_INITIALIZED) { runCatching { t?.release() }; track = null; false }
        else { t.play(); track = t; slog('W', "injection track rebuilt"); true }
    }.getOrElse { slog('W', "injection track rebuild failed", it); false }

    // ---- phone15: call takeover v2 (Douyin push-to-talk)
    /**
     * Package names of target apps that open the mic by themselves (they start recording after entering call mode without waiting for us to withdraw the injection). Seed + learning at runtime, stored in self_open.txt under the model directory.
     * Learning condition: in call mode, with the injection policy present and not being withdrawn (cycling=false), the target starts recording.
     */
    private val selfOpeners: MutableSet<String> by lazy {
        val f = java.io.File(MODEL_DIR, "self_open.txt")
        java.util.Collections.synchronizedSet(LinkedHashSet<String>(SELF_OPEN_SEED).apply {
            runCatching { if (f.isFile) f.readLines().map { it.trim() }.filter { it.isNotEmpty() && it.length < 200 }.take(50).forEach { add(it) } }
        })
    }
    /** Package names of target apps currently recording (excluding ourselves); empty if unavailable */
    private fun recordingTargets(): List<Pair<Int, String>> = runCatching {
        if (cable != null) return emptyList()   // the one who listens is on another phone
        val list = am?.activeRecordingConfigurations ?: return emptyList()
        val c = android.media.AudioRecordingConfiguration::class.java
        val gu = c.getMethod("getClientUid")
        val pm = shellCtx?.packageManager
        list.mapNotNull { r ->
            val u = gu.invoke(r) as Int
            if (u < 10000 || u == callerUid || u == Process.myUid() || u == ShellAudioRecord.REC_UID || telephonyRec(r)) return@mapNotNull null
            if (!scopeAll && u !in targetUids) return@mapNotNull null
            val pkg = (runCatching { c.getMethod("getClientPackageName").invoke(r) as String? }.getOrNull()) ?: runCatching { pm?.getNameForUid(u) }.getOrNull()
                ?: targetAppPkgs[CloneUids.appId(u)] ?: ""
            u to pkg.substringBefore(':')
        }
    }.getOrDefault(emptyList())
    /** Whether the foreground target is known to open the mic by itself (the foreground check goes through binder, only called when needed) */
    private fun fgSelfOpener(): String? = runCatching { fgTarget()?.takeIf { it in selfOpeners } }.getOrNull()
    /** Record 'the target opened the mic by itself': with learn=true add the package name to selfOpeners and persist it */
    private fun noteSelfOpen(why: String, learn: Boolean) {
        if (!learn) return
        for ((_, pkg) in recordingTargets()) {
            if (pkg.isEmpty() || pkg in selfOpeners) continue
            selfOpeners += pkg
            runCatching { java.io.File(MODEL_DIR, "self_open.txt").writeText(selfOpeners.joinToString("\n")) }
            slog('I', "call takeover: remembered that $pkg opens the mic by itself after entering a call ($why), will not withdraw the injection first in the future")
        }
    }

    /**
     * phone15: injection 'cross-talk' detection + fast re-take-over.
     * old-dy log (vivo V2329A, Douyin src=7): the shell also records the real mic with src=7 (call / echo cancellation), and the two VOICE_COMMUNICATION recordings share one input stream,
     *  - when Douyin opens the mic while the injection policy is registered -> both are routed to the injection channel (device=25 REMOTE_SUBMIX): the shell records its own injected output (loopback), and voice changing is 'ineffective';
     *  - when the mic is opened with the policy withdrawn -> both are on the body mic (device=15) and Douyin records the original voice; after re-registering the policy -> Douyin=25, shell=15, normal (the 18:03:04 case).
     * So: when the target is recording and the shell itself is routed into the injection channel, or (in call mode) the target is still on the real mic -> immediately re-register the policy once (build the new one first, then withdraw the old one,
     * writes switch to the new track in between, so the old channel only holds silence rather than the original voice; only if building the new one fails fall back to withdraw-then-build). At most 2 times per target mic open, at least 1.5 s apart.
     * (Inferred: AudioPolicyManager only re-evaluates the routing of already-recording clients when a policy is registered / unregistered; when an input is shared by the same source, the later-opened one decides the device of the whole input)
     */
    @Volatile private var retakeCount = 0
    @Volatile private var leakSinceNs = 0L
    @Volatile private var leakFlag = false
    /** 12-19: not in a call, the target is still on the real mic after 2 re-takeovers and the notice was given (cleared when the target opens the mic again) */
    @Volatile private var micPinnedWarned = false
    @Volatile private var retakeLastNs = 0L
    private fun routeCheck(inCall: Boolean, ownRec: android.media.AudioRecord?) {
        if (policy == null || cycling || !running) return
        val now = System.nanoTime()
        val all = runCatching { am?.activeRecordingConfigurations }.getOrNull() ?: return
        val tg = runCatching {
            val gu = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
            all.filter { val u = gu.invoke(it) as Int; u >= 10000 && u != callerUid && u != Process.myUid() && u != ShellAudioRecord.REC_UID && (scopeAll || u in targetUids) && !telephonyRec(it) }
        }.getOrNull() ?: return
        if (tg.isEmpty()) { leakSinceNs = 0L; leakFlag = false; return }
        val sub = android.media.AudioDeviceInfo.TYPE_REMOTE_SUBMIX
        val realMic = setOf(android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26)
        // round7 N5: the routedDevice of a recording built via 'compat recording' (native_setup) may be unobtainable -> use the device of this device's session in the system recording list
        val ownDev = runCatching { ownRec?.routedDevice?.type }.getOrNull()
            ?: ownRec?.let { r -> runCatching { all.firstOrNull { it.clientAudioSessionId == r.audioSessionId }?.audioDevice?.type }.getOrNull() }
        val tgOnMic = tg.any { runCatching { it.audioDevice?.type }.getOrNull() in realMic }
        // Real-voice leak: a target hears the real mic, unsilenced, for 2 s straight (the fast re-take-overs below did not fix it) → status leak=1 → the app warns
        val hearsMic = tg.any { runCatching { it.audioDevice?.type in realMic && !it.isClientSilenced }.getOrDefault(false) }
        if (!hearsMic || muted && am?.isMicrophoneMute == true) { leakSinceNs = 0L; leakFlag = false }
        else if (leakSinceNs == 0L) leakSinceNs = now
        else if (!leakFlag && now - leakSinceNs >= 2_000_000_000L) { leakFlag = true; slog('W', "real-voice leak: target still on the real mic after 2 s ${recDetail()}") }
        // alpha.18: the own recording being routed into the injection channel = the own side and the target both use source 7 (call), sharing one VOIP_TX input (AOSP 14 AudioPolicyManager::getInputForDevice:
        // when that input config cannot open another stream it reuses the input already recording), and the device of the whole input is decided by the highest-priority client (the target) -> injection device 25.
        // Re-registering the policy does not solve it (old-dy / douyin-silent2 measured it grabbing once every 1.5 s, the target being rerouted repeatedly, and a 6 s Douyin recording playing back only about 2 s),
        // so change to only rebuilding the own recording and swapping out source 7 (leaving the injection policy and track alone); only if the own side is no longer source 7 and still cross-talks (at most 2 times per target mic open) fall back to re-registering the policy
        if (ownRec != null && liveSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && ownLoopReq == 0 &&
            (ownDev == sub || (voipShareKnown() && tg.any { it.clientAudioSource == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION }))) {
            if (now - ownLoopLastNs >= 1_500_000_000L) {
                ownLoopLastNs = now; ownLoopTries++
                ownLoopReq = if (ownDev == sub) 1 else 2
            }
            return
        }
        // round7 N5: even when the own side is not source 7 (e.g. vivo + compat recording + raw microphone src=1) it can still share an input with the target and be routed into the injection channel (device 25) together.
        // First only rebuild the own recording with a recording source different from the target's (9 unprocessed -> 6 voice recognition), and only if it still cross-talks after the switch fall back to the re-registration below
        if (ownRec != null && ownDev == sub && liveSource != android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION && !micShareGaveUp && ownLoopReq == 0) {
            if (now - ownLoopLastNs >= 1_500_000_000L) { ownLoopLastNs = now; ownLoopTries++; ownLoopReq = 3 }
            return
        }
        // round16 item 11 (vivo): 0.3 s after the own side switched away from the shared source 7, the target is still recording -> re-register the policy once, so the target reopens from the shared call input onto the injection channel.
        // Do not trust the device number the target reports (with a shared input, reporting 25 may actually be on the body mic, and Douyin's first recording was entirely original voice)
        val sr0 = shareRetakeNs
        if (vivoDev && sr0 != 0L && now - sr0 >= 300_000_000L) {
            shareRetakeNs = 0L
            if (now - sr0 <= 3_000_000_000L && retakeCount < 2) {
                retakeCount++; retakeLastNs = now; ownOnlyNs = 0L; ownOnlyLogged = true
                quickRetake("our recording left the shared call input (source 7), but the target [${tgDevs()}] still hangs on it (the device it reports can't be trusted); registering the injection policy again so that the target reopens into the injection channel (no. $retakeCount) ${recDetail()}")
                return
            }
        }
        // round8 P0-a (vivo): within 2 s after only rebuilding the own recording (source switch), the target (not muted) is moved to the real mic by the system -> take over again immediately, not limited to in-call
        // (selftest-silent 09:28:31: after the own source 1 -> 9 rebuild Douyin moved from device 25 to 15 with audio mode 0, and alpha.19 only took over during calls -> recorded the original voice)
        val oo = ownOnlyNs
        if (vivoDev && oo != 0L) {
            if (now - oo > 2_000_000_000L) ownOnlyNs = 0L
            else {
                if (!ownOnlyLogged && now - oo > 300_000_000L) { ownOnlyLogged = true; slog('I', "target device after source switch [$ownOnlyTgDev] → [${tgDevs()}] (uid:device, 25=injection channel 15=body mic)") }
                val gs = android.media.AudioRecordingConfiguration::class.java.getMethod("isClientSilenced")
                val moved = tg.any { runCatching { it.audioDevice?.type }.getOrNull() in realMic && gs.invoke(it) != true }
                if (moved && retakeCount < 2) {
                    ownOnlyNs = 0L; ownOnlyLogged = true
                    retakeCount++; retakeLastNs = now
                    slog('I', "target device after source switch [$ownOnlyTgDev] → [${tgDevs()}]")
                    quickRetake("the target moved to the real microphone after our rebuild (no. $retakeCount) ${recDetail()}")
                    return
                }
            }
        }
        // 12-19 (Xiaomi + Bluetooth headset + recording in Douyin: the target stayed on the body mic; not handled outside calls → the real voice throughout): outside calls, too, take over again if the target (not muted) is on the real mic,
        // at most twice each time the target opens the mic; still on the real mic after two → log + notice in the status line (mostly the system or the target app chose the input device itself, which the injection policy can't change)
        val gsl = runCatching { android.media.AudioRecordingConfiguration::class.java.getMethod("isClientSilenced") }.getOrNull()
        // an app the kill switch keeps silent because it is still on the real microphone has to be taken over too
        val tgOnMicLive = tg.any { runCatching { it.audioDevice?.type }.getOrNull() in realMic && (runCatching { gsl?.invoke(it) }.getOrNull() != true ||
            runCatching { guardHeld(android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid").invoke(it) as Int) }.getOrDefault(false)) }
        if (!inCall && tgOnMicLive && retakeCount >= 2 && !micPinnedWarned && now - retakeLastNs >= 1_500_000_000L) {
            micPinnedWarned = true
            slog('W', "not in a call: the target [${tgDevs()}] is still on the real microphone after two takeovers; most likely the system or the app chose the input device itself (for example with a Bluetooth headset connected), the injection can't take over ${recDetail()}")
            micHint = "目标应用被系统固定到机身麦，变声接管不了：可先断开蓝牙耳机，或改用进程内供音"
        }
        if (retakeCount >= 2 || now - retakeLastNs < 1_500_000_000L) return
        val why = when {
            ownDev == sub -> "our recording was routed into the injection channel (it recorded our own output), and source $liveSource is no longer a call source"
            inCall && tgOnMic -> "the target app is still on the real microphone during the call (not injected)"
            !inCall && tgOnMicLive && !vivoDev -> "not in a call: the target app is on the real microphone (not injected, no. ${retakeCount + 1})"
            else -> return
        }
        retakeCount++; retakeLastNs = now
        quickRetake("$why ${recDetail()}")
    }
    /** Fast re-take-over: build the new policy + new injection track and switch writes over first, then withdraw the old policy; only if the new one cannot be built fall back to 'withdraw then build' */
    private fun quickRetake(why: String) {
        if (cycling) return
        val c = shellCtx; val m = am
        if (c == null || m == null || !running) return
        val gen = armGen
        val t0 = System.nanoTime()
        slog('W', "fast re-take-over: $why")
        val oldPol = policy; val oldTrack = track; val oldMix = mixObj
        policy = null   // buildAndRegister calls unregister() on the current policy when it fails, so detach the old one first to avoid withdrawing it by mistake
        val err = runCatching { buildAndRegister(targetUids, c, m) }.getOrElse { describe(it) }
        if (err == null && gen == armGen && running) {
            // the new track is already in track, injection writes immediately go to the new channel; the old track / old policy are withdrawn afterwards
            runCatching { Thread.sleep(30) }
            runCatching { oldTrack?.stop() }; runCatching { oldTrack?.release() }
            if (oldPol != null) runCatching {
                AudioManager::class.java.getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy")).invoke(m, oldPol)
            }.onFailure { slog('W', "fast re-take-over: failed to withdraw the old policy", it) }
            slog('I', "fast re-take-over done (build then withdraw, ${(System.nanoTime() - t0) / 1_000_000}ms)${recDetail()}")
            return
        }
        // Build-then-withdraw does not work (the system does not allow registering a duplicate policy of the same kind, etc.): restore the old one, then do 'withdraw -> rebuild immediately'
        slog('W', "fast re-take-over: build-then-withdraw failed (${err ?: "stopped"}), withdrawing first and rebuilding immediately")
        if (policy != null && policy !== oldPol) unregister()
        policy = oldPol; track = oldTrack; mixObj = oldMix
        if (!running || gen != armGen) return
        cycling = true
        try {
            runCatching { track?.stop() }; runCatching { track?.release() }; track = null
            unregister()
            var e2: String? = null
            for (i in 0 until 3) {
                if (!running || gen != armGen) return
                e2 = buildAndRegister(targetUids, c, m)
                if (e2 == null) break
                unregister(); Thread.sleep(100)
            }
            if (e2 != null) { slog('E', "fast re-take-over failed: $e2"); lastError = e2; running = false; phase = "IDLE" }   // the app must see it: the apps have the real microphone again
            else slog('I', "fast re-take-over done (withdraw then rebuild, ${(System.nanoTime() - t0) / 1_000_000}ms)${recDetail()}")
        } finally { if (gen == armGen) cycling = false }
    }

    /** Re-take-over in progress after call start (the injection policy is temporarily withdrawn); writes to the injection track are dropped meanwhile */
    @Volatile private var cycling = false
    @Volatile private var armGen = 0

    /**
     * 2.1.1-alpha.3: start voice changing first and then make a WeChat voice call: on vivo V2415A WeChat's call recording (source 7) never appears and the other side hears nothing;
     * starting voice changing during a call is taken over within 1 s (measured). So when no other app's recording is seen 2 s after entering call mode: withdraw the policy -> wait for the other side to open the mic (<= 3 s) -> re-register.
     * Done only once per call; on normal devices the target recording appears as usual and this is not triggered
     */
    private fun cyclePolicy(why: String? = null) {
        if (shmActive) return   // in-process feeding has no policy to withdraw
        if (cycling) return
        cycling = true
        val gen = armGen
        Thread({
            try {
                slog('W', (why ?: "in call mode and still no target app recording") + " ${recDetail()}, withdrawing the injection to let the other side open the mic first, then taking over again")
                runCatching { track?.stop() }; runCatching { track?.release() }
                track = null
                unregister()
                val t0 = System.nanoTime()
                // phone15: polling 100 -> 20 ms, wait after seeing the other side open the mic 200 -> 50 ms: while withdrawn the other side records the original voice, so the sooner we reconnect the better
                while (running && !appRecording() && System.nanoTime() - t0 < 3_000_000_000L) Thread.sleep(20)
                val seen = appRecording()
                if (seen) noteSelfOpen("microphone opened after the removal", learn = false)
                Thread.sleep(50)
                if (!running || gen != armGen) return@Thread
                val c = shellCtx; val m = am
                // alpha.9: a registration failure no longer ends voice changing immediately, retry 2 times at 0.3 s intervals (the injected sound is discarded while withdrawn, so the sooner we reconnect the better)
                var err: String? = null
                for (i in 0 until 3) {
                    if (!running || gen != armGen) return@Thread
                    err = if (c == null || m == null) "no Context" else buildAndRegister(targetUids, c, m)
                    if (err == null) break
                    slog('W', "re-take-over attempt #${i + 1} failed: $err")
                    unregister()
                    Thread.sleep(300)
                }
                if (err != null) { slog('E', "re-take-over failed: $err"); lastError = err; running = false; phase = "IDLE" }
                else slog('I', "re-take-over done (withdrawn for ${(System.nanoTime() - t0) / 1_000_000}ms, ${if (seen) "the other side opened the mic" else "still no recording from the other side"})${recDetail()}")
            } catch (t: Throwable) { slog('E', "re-take-over error", t) } finally { if (gen == armGen) cycling = false }
        }, "micmask-recycle").apply { isDaemon = true; start() }
    }

    // ---- in-process feeding: once per second check the reader side (target app processes), log I on connect / exit, log detail (M) every 5 s
    private val shmSeen = HashMap<Int, String>()
    private var shmIdleSec = 0
    private var shmIdleWarned = false
    private var shmTick = 0
    private fun shmReport(targetRecs: Int) = runCatching {
        val cs = ShmSink.consumers()
        val now = cs.filter { it.alive }.associateBy { it.pid }
        for ((pid, c) in now) if (pid !in shmSeen) slog('I', "feeding: ${c.pkg} connected (pid $pid, ${c.stageText()}, hook=${c.hooks()}${if (c.error != 0) ", err=${c.error}" else ""})")
        for ((pid, pkg) in shmSeen) if (pid !in now) slog('I', "feeding: $pkg (pid $pid) exited")
        shmSeen.clear(); for ((pid, c) in now) shmSeen[pid] = c.pkg
        val reading = cs.any { it.alive && it.lastReadAgoMs in 0..1500 }
        // round10 P1: find by uid the targets that 'are recording but no process of the same uid reads the shared audio' (the main process started before the whitelist took effect is such a case), name the package and put it on the UI status line
        val servedUids = cs.filter { it.alive && it.lastReadAgoMs in 0..1500 }.map { it.uid }.toSet()
        val unserved = if (targetRecs > 0) recordingTargets().filter { it.first !in servedUids } else emptyList()
        if (targetRecs > 0 && (!reading || unserved.isNotEmpty())) {
            if (++shmIdleSec >= 5 && !shmIdleWarned) {
                shmIdleWarned = true
                val who = unserved.distinct().joinToString(", ") { "${it.second.ifEmpty { "?" }}(uid ${it.first})" }.ifEmpty { "?" }
                slog('W', "feeding: $who is recording but not reading the shared audio for ${shmIdleSec}s${recDetail()} -- it is not in the module whitelist, was started before the whitelist took effect (the app needs a restart: Settings > in-process feeding target apps can restart it in one tap), or Zygisk is not in effect; connected processes: " +
                    cs.joinToString("; ") { it.line() }.ifEmpty { "none" })
                val pk = unserved.map { it.second }.filter { it.isNotEmpty() }.distinct()
                if (pk.isNotEmpty()) micHint = ZYG_HINT_PREFIX + pk.joinToString(", ")
            }
        } else {
            shmIdleSec = 0
            if (reading && unserved.isEmpty()) { shmIdleWarned = false; if (micHint.startsWith(ZYG_HINT_PREFIX)) micHint = "" }
        }
        if (++shmTick >= 5) { shmTick = 0; cs.filter { it.alive }.forEach { slog('M', "feeding ${it.line()}") } }
    }.onFailure { slog('W', "failed to read feeding status: ${it.message}") }

    /** Write to the injection track; on a write failure rebuild once and write again, and if it still fails return false (end voice changing) */
    private fun writeOut(b: ByteArray): Boolean {
        if (!CpuPin.qualcomm) return writeOutLegacy(b)
        if (cycling || trackRebuilding || !running) return true
        var t = track ?: return cycling || trackRebuilding || !running
        var failed = 0
        val written = writePcmFully(b.size, { offset, count ->
            if (cycling || trackRebuilding || !running) count else writePcmOnCurrentTrack(t, { track }, AudioTrack.ERROR_DEAD_OBJECT) { active ->
                t = active
                active.write(b, offset, count)
            }.also {
                failed = it
                if (it in 1 until count) slog('W', "short injection write $it/$count bytes, writing the rest")
            }
        }, {
            val w = failed
            slog('W', "AudioTrack.write=$w, trying to rebuild the injection track")
            if (cycling || trackRebuilding || !running || !rebuildTrack()) false else track?.let { t = it; true } ?: false
        })
        if (cycling || trackRebuilding || !running) return true
        if (written != b.size) { lastError = "AudioTrack.write=$written"; return false }
        return true
    }

    private fun writeOutLegacy(b: ByteArray): Boolean {
        if (cycling) return true
        var t = track ?: return cycling
        var w = t.write(b, 0, b.size)
        if (w < 0 && cycling) return true
        if (w < 0) {
            slog('W', "AudioTrack.write=$w, trying to rebuild the injection track")
            if (!rebuildTrack()) { lastError = "AudioTrack.write=$w"; return false }
            t = track ?: return false
            w = t.write(b, 0, b.size)
            if (w < 0) { lastError = "AudioTrack.write=$w"; return false }
        }
        return true
    }

    // ---- injection write for live voice changing (2.1.1-alpha.6): non-blocking with a timeout, rebuild the injection track when stuck
    /** Non-0 = start time of writing to the injection track / rebuilding the injection track (the watchdog uses it to tell 'cannot write' from 'cannot read') */
    @Volatile private var outBusySinceNs = 0L
    @Volatile private var wdWriteLogged = false
    /** Hint for the app status line (empty = none): non-empty when the injection channel is stuck */
    @Volatile private var outHint = ""
    /** Whether this voice-changing session uses non-blocking writes; falls back to blocking writes when the system does not support it (old behaviour) */
    @Volatile private var nbWrite = true
    private var stallT0 = 0L
    private var stallDropBytes = 0L
    private var stallActT = 0L
    private var stallActs = 0
    private var stallSnapLogged = false

    // ---- round7 N11: when the target is not recording the system pauses consuming the injection track (on site uid=2000 usage=15 state=2), which used to be treated as 'stuck' and rebuilt every second
    /** Target recording count updated by the watchdog every 200 ms (-1 = unknown) */
    @Volatile private var tgtRecNow = -1
    /** 12-19: when the watchdog last saw the target recording (0 = never) */
    @Volatile private var tgtRecSeenNs = 0L
    /** Start time of idle dropping (target not recording, injection not being drained) / bytes dropped; 0 = not idle dropping */
    private var idleT0 = 0L
    private var idleDropBytes = 0L
    /** Start point of continuously filling the buffer again within a stuck segment (recovery hysteresis: only continuously filling for >= [STALL_RECOVER_NS] counts as recovered) */
    private var stallOkSince = 0L
    private val STALL_RECOVER_NS = 3_000_000_000L
    /** Samples dropped in this voice-changing session because they could not be written to the injection track (mono sample count; stuck / idle / rebuilding all count) */
    @Volatile private var liveDropSamples = 0L

    /** Called each time live voice changing starts */
    private fun resetLiveWrite() {
        nbWrite = true; stallT0 = 0L; stallDropBytes = 0L; stallActT = 0L; stallActs = 0; stallSnapLogged = false
        outBusySinceNs = 0L; wdWriteLogged = false; outHint = ""
        idleT0 = 0L; idleDropBytes = 0L; stallOkSince = 0L; tgtRecNow = -1
    }

    /**
     * Write to the injection track (for live voice changing): WRITE_NON_BLOCKING, poll briefly if not everything is written, waiting at most [WRITE_WAIT_MS] per call;
     * if still not fully written -> drop the rest of these 10 ms and enter the 'stuck' state (afterwards wait only [STALL_WAIT_MS] each time, and the main loop keeps running at the mic cadence); any single complete write leaves the stuck state.
     * Stuck for more than 1 s -> log audio mode / current playback configurations / foreground app, and rebuild the injection track; still stuck 3 s after the rebuild -> re-register the injection policy (cyclePolicy);
     * afterwards rebuild again every 5 s. Log a line when writing recovers. Returns false = end voice changing (consistent with the old writeOut: write error and rebuild failure).
     * When non-blocking writes are unsupported (ERROR_BAD_VALUE / unsupported mode) this voice-changing session falls back to blocking writes.
     */
    @Volatile private var muted = false
    private fun writeOutLive(b: ByteArray, mono: ShortArray): Boolean {
        cable?.let { it.write(mono, mono.size, muted); return true }
        if (muted) { java.util.Arrays.fill(b, 0); java.util.Arrays.fill(mono, 0) }
        if (shmActive) { ShmSink.write(mono, 0, mono.size); return true }
        if (cycling || trackRebuilding) { liveDropSamples += b.size / FRAME_BYTES; return true }
        if (!nbWrite) {
            outBusySinceNs = System.nanoTime()
            try { return writeOut(b) } finally { outBusySinceNs = 0L }
        }
        val recoverHandoff = CpuPin.qualcomm
        var t = track ?: return cycling || (recoverHandoff && (trackRebuilding || !running))
        val t0 = System.nanoTime()
        val stalled = stallT0 != 0L
        val idle = tgtRecNow == 0
        // The target opened the mic and was idle-dropping before: the track holds old sound from before the mic opened -> clear it then write (the first sentence carries no old tail)
        if (!idle && idleT0 != 0L) {
            runCatching { t.pause(); t.flush(); t.play() }
            slog('I', "target mic open: ending idle (the injection channel was not drained for ${(t0 - idleT0) / 1_000_000}ms, dropped ${idleDropBytes / FRAME_BYTES * 1000 / SR}ms, not counted as stuck), old data in the injection track cleared")
            idleT0 = 0L; idleDropBytes = 0L
        }
        val waitNs = (if (stalled || idle) STALL_WAIT_MS else WRITE_WAIT_MS) * 1_000_000L
        var off = 0
        var rebuilt = false
        outBusySinceNs = t0
        try {
            while (off < b.size) {
                val w = try {
                    if (recoverHandoff) {
                        writePcmOnCurrentTrack(t, { track }, AudioTrack.ERROR_DEAD_OBJECT) { active ->
                            t = active
                            active.write(b, off, b.size - off, AudioTrack.WRITE_NON_BLOCKING)
                        }
                    } else t.write(b, off, b.size - off, AudioTrack.WRITE_NON_BLOCKING)
                } catch (e: IllegalArgumentException) { AudioTrack.ERROR_BAD_VALUE }
                if (w < 0) {
                    if (recoverHandoff && (cycling || trackRebuilding || !running)) {
                        liveDropSamples += (b.size - off) / FRAME_BYTES
                        return true
                    }
                    if (cycling) return true
                    if (w == AudioTrack.ERROR_BAD_VALUE && off == 0) {
                        nbWrite = false
                        slog('W', "injection track does not support non-blocking writes ($w), this voice-changing session falls back to blocking writes")
                        return writeOut(b)
                    }
                    if (recoverHandoff && rebuilt) { lastError = "AudioTrack.write=$w (still failing after the rebuild)"; return false }
                    rebuilt = true
                    slog('W', "AudioTrack.write=$w, trying to rebuild the injection track")
                    if (!rebuildTrack()) { lastError = "AudioTrack.write=$w"; return false }
                    t = track ?: return false
                    continue
                }
                off += w
                if (off >= b.size) break
                if (System.nanoTime() - t0 >= waitNs) break
                java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L)
            }
        } finally { outBusySinceNs = 0L }
        val now = System.nanoTime()
        if (off >= b.size) {
            if (stallT0 != 0L) {
                // Recovery hysteresis: after a rebuild the new track fills its buffer first, which would be mistaken for 'recovery' (previously it was always '#1' and rebuilt every second); only 3 s of continuous full writes counts
                if (stallOkSince == 0L) stallOkSince = now
                if (now - stallOkSince >= STALL_RECOVER_NS) {
                    slog('I', "injection write recovered: stuck for ${(stallOkSince - stallT0) / 1_000_000}ms, dropped ${stallDropBytes / FRAME_BYTES * 1000 / SR}ms of audio, handled $stallActs times (full writes for 3 s in a row)")
                    stallT0 = 0L; stallDropBytes = 0L; stallActs = 0; stallActT = 0L; stallSnapLogged = false; outHint = ""; stallOkSince = 0L
                }
            }
            return true
        }
        liveDropSamples += (b.size - off) / FRAME_BYTES
        if (idle) {
            // round7 N11: target not recording -> the system not draining injected sound is normal idle: drop silently, do not log stuck, do not rebuild; the previous stuck segment is invalidated
            if (idleT0 == 0L) idleT0 = t0
            idleDropBytes += (b.size - off).toLong()
            if (stallT0 != 0L) { stallT0 = 0L; stallDropBytes = 0L; stallActs = 0; stallActT = 0L; stallSnapLogged = false; stallOkSince = 0L; outHint = "" }
            return true
        }
        // not fully written: drop the rest
        stallOkSince = 0L
        if (stallT0 == 0L) stallT0 = t0
        stallDropBytes += (b.size - off).toLong()
        val dur = now - stallT0
        if (dur >= 1_000_000_000L) {
            if (!stallSnapLogged) {
                stallSnapLogged = true
                slog('W', "injection write stuck for ${dur / 1_000_000}ms (the injection track no longer drains sound, not a mic problem): ${audioSnapshot()}")
            }
            val gap = if (stallActs == 0) 0L else 5_000_000_000L   // round7 N11: at least 5 s between two actions within the same stuck segment
            if (now - stallActT >= gap) {
                stallActT = now; stallActs++
                outHint = "注入通道不再取声音（可能被游戏或系统接管），正在重建"
                val game = if (stallActs == 1) fgGame() else null
                val recentFail = trackFailNs != 0L && now - trackFailNs < 60_000_000_000L
                if (stallActs == 2) {
                    slog('W', "injection write stuck for ${dur / 1_000_000}ms, still stuck after rebuilding the injection track → re-registering the injection policy")
                    cyclePolicy("writing to the injection is stuck, removing it and taking over again")
                } else if (stallActs == 1 && (game != null || recentFail)) {
                    // round7 N3: game takeover / track building just failed: rebuilding the track will most likely stall for a long time and then fail, so re-register directly
                    slog('W', "injection write stuck for ${dur / 1_000_000}ms → re-registering the injection policy directly (${if (game != null) "foreground is game $game" else "track building failed within 60 s"}, skipping the track rebuild)")
                    stallActs = 2
                    cyclePolicy("writing to the injection is stuck (${if (game != null) "game takeover" else "creating the track has just failed"}), removing it and taking over again")
                } else {
                    slog('W', "injection write stuck for ${dur / 1_000_000}ms → rebuilding the injection track (#$stallActs, background limit ${TRACK_REBUILD_WAIT_MS}ms)")
                    outBusySinceNs = now
                    val ok = try { rebuildTrackTimed(TRACK_REBUILD_WAIT_MS) } finally { outBusySinceNs = 0L }
                    if (!ok) { slog('W', "injection track rebuild failed / timed out → re-registering the injection policy"); cyclePolicy("rebuilding the injection track failed, removing it and taking over again") }
                }
            }
        }
        return true
    }

    /** Scene when stuck: audio mode, current playback configurations (usage/uid/state), recording sessions, foreground app */
    private fun audioSnapshot(): String = runCatching {
        val m = am ?: return@runCatching ""
        val mode = runCatching { m.mode }.getOrDefault(-99)
        val pc = android.media.AudioPlaybackConfiguration::class.java
        fun g(o: Any, n: String) = runCatching { pc.getMethod(n).invoke(o) }.getOrNull()
        val plays = runCatching {
            m.activePlaybackConfigurations.take(12).joinToString(prefix = "[", postfix = "]") { c ->
                val a = c.audioAttributes
                "uid=${g(c, "getClientUid")} usage=${a.usage} content=${a.contentType} state=${g(c, "getPlayerState")} type=${g(c, "getPlayerType")}"
            }
        }.getOrDefault("?")
        " mode=$mode playing=$plays recording=${recDetail()} foreground=${fgPkg()} injection method=${trackWay ?: "?"}"
    }.getOrDefault("")

    @Synchronized
    private fun disarm(why: String) {
        // arm() re-arms through here: the speech session TX_LIVE_START just installed must survive that
        if (why != "re-arm") { speech?.stop(); speech = null; pendingSpeech?.stop(); pendingSpeech = null; take = null }
        if (!running && policy == null && !shmActive) return
        micGuard.down(why)   // the protected apps go silent first, then the injection goes
        running = false
        setMonitor(false)
        synchronized(capLock) { capturePreview?.finish("cancelled"); capturePreview = null; previewOrigin = null }
        sfx = null; said.stop()
        // Voice changing stops: release the captured backing track (AudioPolicy), pause the imported one; the app sends them again at the next start
        if (accSrc != 0 || accCap != null) { runCatching { accCap?.stop() }; accCap = null; accSw = null; accSrc = 0; accPlayer.pause() }
        accTap.stop()
        slog('I', "DISARM ($why)")
        clearSessionTier("voice changing stopped")
        micHint = ""
        startSeq.incrementAndGet()   // exitstuck: invalidate inference starts still queued / loading (if stop is pressed during a model reload, it will not start after loading finishes either)
        engine?.stop()
        val w = worker
        worker = null
        if (w != null && w !== Thread.currentThread()) runCatching { w.join(500) }
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        cable?.let { it.close(); cable = null; shmActive = false; slog('I', "cable closed") }
        if (shmActive) { ShmSink.close(); shmActive = false; slog('I', "in-process feeding stopped (target apps switch back to the real mic)") }
        unregister()
        phase = "IDLE"
    }

    /** On injection failure write system audio related logcat and the audio hardening state into the log (only the shell can read audioserver's log) */
    private var diagDumped = 0
    private fun dumpAudioDiag() {
        if (diagDumped >= 2) return
        diagDumped++
        fun run(vararg cmd: String, max: Int): List<String> = runCatching {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readLines()
            p.waitFor(); out.takeLast(max)
        }.getOrElse { listOf(" (${cmd.joinToString(" ")} failed: ${it.message})") }
        val re = Regex("AudioFlinger|AudioPolicy|APM_|AudioTrack|AudioHardening|audio_hw|AudioSystem|MicMask", RegexOption.IGNORE_CASE)
        val lc = run("logcat", "-d", "-v", "threadtime", "-t", "1500", max = 1500).filter { re.containsMatchIn(it) }.takeLast(80)
        slog('W', "system audio diagnostics (on injection failure): sdk=${Build.VERSION.SDK_INT} related logcat ${lc.size} lines\n" + lc.joinToString("\n"))
        if (Build.VERSION.SDK_INT >= 37) {
            val hd = run("sh", "-c", "dumpsys audio | grep -i -m 20 -E 'hardening|AudioHardening'", max = 20)
            slog('W', "audio hardening state (Android 17): \n" + hd.joinToString("\n"))
        }
    }

    private fun unregister() {
        val p = policy ?: return
        policy = null
        micGuard.down("injection withdrawn")
        runCatching {
            val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
            AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(am, p)
        }.onFailure { slog('W', "unregisterAudioPolicy failed", it) }
    }

    /** Whether the target uid is recording now (the shell process can see clientUid) */
    /** Recording count of other apps (excluding the shell itself and MicMask; when the system hides uids all are counted) */
    /** All current recording sessions: uid, package name, recording source, whether muted by the system (for troubleshooting QQ's 'the microphone has no sound' hint) */
    private fun recDetail(): String = runCatching {
        val list = am?.activeRecordingConfigurations ?: return ""
        val c = android.media.AudioRecordingConfiguration::class.java
        fun g(o: Any, m: String) = runCatching { c.getMethod(m).invoke(o) }.getOrNull()
        val pm = shellCtx?.packageManager
        list.joinToString(prefix = "[", postfix = "]") { r ->
            val uid = g(r, "getClientUid") as? Int ?: -1
            val pkg = g(r, "getClientPackageName") ?: runCatching { pm?.getNameForUid(uid) }.getOrNull()
            val dev = (g(r, "getAudioDevice") as? android.media.AudioDeviceInfo)?.type
            // The session number tells several recordings of one uid apart; device 25 (REMOTE_SUBMIX) = connected to the injection channel
            "uid=$uid $pkg src=${g(r, "getClientAudioSource")} muted=${g(r, "isClientSilenced")} device=$dev" +
                (if (dev == android.media.AudioDeviceInfo.TYPE_REMOTE_SUBMIX) "(injection channel)" else "") + " session=${g(r, "getClientAudioSessionId")}"
        }
    }.getOrDefault("")

    private fun recCount(): Int = runCatching {
        val list = am?.activeRecordingConfigurations ?: return 0
        val getUid = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
        // round7 N15: manual targets only count ARMED uids (previously non-target recordings such as an input method also counted as 'target recording' and triggered the 'target mic open' backlog trim); when the system hides uids (-1) count as before
        list.count { TargetOpenRules.countRecording(getUid.invoke(it) as Int, scopeAll, targetUids,
            callerUid, Process.myUid(), ShellAudioRecord.REC_UID, telephonyRec(it)) }
    }.getOrDefault(0)

    /**
     * Whether the target is recording. Match by uid first; if the system hides the uid (all -1),
     * fall back: if the number of recording sessions increased after ARM, assume the target started recording.
     */
    private fun isTargetRecording(): Boolean {
        val m = am ?: return false
        return runCatching {
            val list = m.activeRecordingConfigurations
            val getUid = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientUid")
            val us = list.map { getUid.invoke(it) as Int }
            when {
                scopeAll && us.any { it >= 10000 && it != callerUid } -> { trigger = "auto"; true }
                us.any { it in targetUids } -> { trigger = "uid"; true }
                us.none { it >= 10000 } && list.size > baseRecCount -> { trigger = "count"; true }
                else -> false
            }
        }.getOrDefault(false)
    }

    // ---- performance info (the shell identity can read /proc/stat and thermal; the app process cannot on Android 8+) ----
    private var cpuPrevIdle = 0L; private var cpuPrevTotal = 0L
    private fun cpuPct(): Float = runCatching {
        val f = java.io.File("/proc/stat").bufferedReader().use { it.readLine() }.trim().split(Regex("\\s+")).drop(1).map { it.toLong() }
        val idle = f[3] + f.getOrElse(4) { 0 }; val total = f.sum()
        val di = idle - cpuPrevIdle; val dt = total - cpuPrevTotal
        cpuPrevIdle = idle; cpuPrevTotal = total
        if (dt <= 0) -1f else (100f * (dt - di) / dt)
    }.getOrDefault(-1f)
    private val procWatch by lazy { com.taocrypt.micmask.ProcWatch.onPhone() }
    private var selfCpu = 0L; private var selfAt = 0L
    /** This process (the AI runs here) since the last call, in percent of all cores */
    private fun selfPct(): Float {
        val c = android.os.Process.getElapsedCpuTime(); val t = android.os.SystemClock.elapsedRealtime(); val dc = c - selfCpu; val dt = t - selfAt; val first = selfAt == 0L
        selfCpu = c; selfAt = t
        return if (first || dt <= 0) -1f else dc * 100f / (dt * Runtime.getRuntime().availableProcessors())
    }
    /** CPU temperature for the floating window: only valid CPU/SoC sensors count (see [zoneTemp]), returns -1 if none */
    private fun cpuTemp(): Float = zoneTemp(cpuOnly = true)?.first ?: -1f

    // ---- temperature validity (2.1.1-alpha.9): TB323FU's thermal_zone has cpu-hw-trip-0=105 (trigger threshold) and pmih010x-ibat-lvl1=146 (current level),
    // which used to be picked up by the max over all zones, jumping between 105/146. Now threshold / level nodes are excluded, only -20~120 °C counts, and a long-unchanging high value is excluded as a constant
    private val tempBadName = Regex("trip|lvl|limit|crit|ibat|vbat|ocp|bcl|thresh|shutdown|cdev", RegexOption.IGNORE_CASE)
    private val tempCpuName = Regex("cpu|soc|tsens|apc|cluster|gold|silver|prime|mtktscpu|aoss", RegexOption.IGNORE_CASE)
    private fun tempValid(name: String, c: Float): Boolean = c >= -20f && c <= 120f && c != 0f && !tempBadName.containsMatchIn(name)
    /** zone path -> (last reading, consecutive unchanged count); >= 90 °C and unchanged 6 times in a row (about 1 minute) -> treated as a constant */
    private val zoneSame = HashMap<String, Pair<Float, Int>>()
    /** Read thermal_zone: CPU/SoC types take the max first, otherwise the max of other valid nodes (no fallback when cpuOnly); returns (°C, source name), null if there is no valid value */
    private fun zoneTemp(cpuOnly: Boolean = false): Pair<Float, String>? {
        fun rd(path: String) = runCatching { java.io.File(path).readText().trim() }.getOrNull()
        var cpu: Pair<Float, String>? = null; var other: Pair<Float, String>? = null
        java.io.File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty().forEach { z ->
            val raw = rd("${z.path}/temp")?.toFloatOrNull() ?: return@forEach
            val c = if (raw > 1000f || raw < -1000f) raw / 1000f else raw
            val name = rd("${z.path}/type") ?: z.name
            if (!tempValid(name, c)) return@forEach
            if (!cpuOnly) synchronized(zoneSame) {
                val prev = zoneSame[z.path]
                val n = if (prev != null && prev.first == c) prev.second + 1 else 0
                zoneSame[z.path] = c to n
                if (c >= 90f && n >= 6) return@forEach
            }
            if (tempCpuName.containsMatchIn(name)) { if (cpu == null || c > cpu!!.first) cpu = c to name }
            else if (other == null || c > other!!.first) other = c to name
        }
        return cpu ?: if (cpuOnly) null else other
    }
    private fun selfRssMb(): Int = runCatching {
        java.io.File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toInt() / 1024
    }.getOrDefault(-1)

    /**
     * End-to-end processing latency of the floating mixer (ms): [capture block (measured config 10 ms), mic backlog (measured), AI block (approx.: block length + crossfade; -1 if not AI),
     * output buffer (measured, current depth of the injection ring buffer), capture hardware (approx., fixed estimate 10 ms)]. kX-level per-sample processing adds no latency (0 ms).
     */
    private fun latencyParts(): IntArray {
        val blk = 10
        val micMs = runCatching { micRing.size() * 1000 / SR }.getOrDefault(0)
        val outMs = runCatching { outRing.size() * 1000 / SR }.getOrDefault(0)
        val e = engine
        val ai = if (e != null && liveRvcHere && engineState == "运行") runCatching { e.BLOCK * 10 + com.taocrypt.micmask.LiveRvc.XF_FR * 10 }.getOrDefault(-1) else -1
        return intArrayOf(blk, micMs, ai, outMs, 10)
    }

    /** Automatic timeout bypass: bits last reported to the app; trip / recovery logs are written here (Binder thread, no string building on the audio thread) */
    @Volatile private var fxOffLast = 0
    private fun fxAutoOffPoll(): Int {
        val e = engine
        // GTCRN's trip log is written by the LiveRvc capture thread itself
        for (g in arrayOf(fx.guardRn, fx.guardEq, jds.guard, kxs.guard)) if (g.takeReport())
            slog('W', "Too slow, bypassed: ${g.describeTrip()}; the sound goes on, switch the module off and on again to retry")
        val bits = fx.autoOffBits() or jds.autoOffBits() or (if (e?.gtGuard?.bypassed == true) OverrunGuard.BIT_GTCRN else 0) or (if (kxs.guard.bypassed) OverrunGuard.BIT_KX else 0)
        val cleared = fxOffLast and bits.inv()
        if (cleared != 0) slog('I', "Bypass cleared: bits=$cleared (the module was switched on again)")
        fxOffLast = bits
        return bits
    }

    private fun status(): String {
        val total = pcm.size
        val pos = playPos.coerceAtLeast(0)
        val mic = micRing.stats()
        val output = outRing.stats()
        return listOf(
            "phase=$phase",
            "uid=${Process.myUid()}/rec${ShellAudioRecord.REC_UID}",
            "perm=${if (hasRoutingPermission()) 1 else 0}",
            "sink=${if (cable != null) "cable" else if (shmActive) "shm" else "policy"}",
            "cable=${cable?.state.orEmpty()}",
            "target=${if (scopeAll) "auto" else targetUids.joinToString(",")}",
            "trig=$trigger",
            "recs=${recCount()}",
            "seenRec=${if (targetSeenRecording) 1 else 0}",
            "pos=$pos",
            "total=$total",
            "live=${"%.0f".format(liveLevelDb)}dB/${liveFrames}",
            "ext=${if (liveExternal) 1 else 0}",
            "outBuf=${outRing.size()}",
            "under=$underruns",
            "eng=${engine?.takeIf { engineState == "运行" }?.stats() ?: engineState}",
            "bench=${engine?.benchSummary ?: ""}",
            "proc=${engine?.takeIf { engineState == "运行" }?.procs ?: ""}",
            "perf=${engine?.takeIf { engineState == "运行" }?.perf() ?: ""}",
            "anon=${anon.score.takeIf { !it.isNaN() }?.let { "%.2f".format(java.util.Locale.ROOT, it) } ?: ""}",
            "aist=${aiPitch.median.takeIf { liveExternal && !it.isNaN() }?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: ""}",
            "sp=${speech?.state?.replace('|', '/') ?: ""}",
            speech?.last.let { l -> "spN=${l?.seq ?: 0}|spL=${l?.lang.orEmpty()}|spT=${l?.text.orEmpty().replace('|', '/').replace('\n', ' ')}|spO=${l?.out.orEmpty().replace('|', '/').replace('\n', ' ')}|spW=${l?.why.orEmpty()}" },
            "gen=$engGen",
            "micQueued=${mic.queued}", "micLost=${mic.overwritten}", "pendingAudioSamples=${pendingAtMixer(mic, output)}",
            "engineBuild=${BuildConfig.VERSION_CODE}",
            "stuck=${if (engineStuck) 1 else 0}",
            "recPath=$recPath",
            "mic=$micHint",
            "echo=${if (echoFlag) 1 else 0}",
            "leak=${if (leakFlag) 1 else 0}",
            "bleep=${bleeper?.state.orEmpty()}",
            alarm.let { a -> "alarm=${a?.state.orEmpty()}|alarmN=${a?.news.orEmpty()}|alarmQ=${if (a?.quiet == true) 1 else 0}" },
            // per-app voices: the app that is recording now (the UI switches voices by it)
            "app=${if (phase == "LIVE") recordingTargets().map { it.second }.firstOrNull { it.isNotEmpty() }.orEmpty() else ""}",
            "slow=${slowApps.statusValue()}",
            "note=${outHint.ifEmpty { if (tuneFocus != 0) focus.note else "" }.ifEmpty { engine?.tierNote.orEmpty() }}",
            "fxoff=${fxAutoOffPoll()}",
            "mdir=${modelDirErr.orEmpty().replace('|', '/')}",
            "err=$lastError",
        ).joinToString("|")
    }

    private fun readAll(pfd: ParcelFileDescriptor): ByteArray =
        pfd.use { FileInputStream(it.fileDescriptor).use { s -> s.readBytes() } }

    private fun describe(t: Throwable): String {
        val c = generateSequence(t) { it.cause }.last()
        return "${c.javaClass.simpleName}: ${c.message ?: ""}"
    }

    /** Package name disguised as com.android.shell, to match uid 2000 (same approach as GameMicLab) */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        private val isShell = ShellAudioRecord.REC_UID == 2000
        override fun getPackageName(): String = if (isShell) "com.android.shell" else super.getPackageName()
        override fun getOpPackageName(): String = if (isShell) "com.android.shell" else super.getOpPackageName()
        override fun getAttributionSource(): AttributionSource {
            if (!isShell || Build.VERSION.SDK_INT < 31) return super.getAttributionSource()
            return AttributionSource.Builder(ShellAudioRecord.REC_UID).setPackageName("com.android.shell").build()
        }
        override fun getApplicationContext(): Context = this
    }
}
