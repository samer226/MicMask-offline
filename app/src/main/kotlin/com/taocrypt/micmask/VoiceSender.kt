package com.taocrypt.micmask

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Playback core of "QQ voice auto-send".
 *
 * ## Approach: **speaker playback -> the phone's built-in microphone** (zero root, works on any model)
 *
 * ```
 * Phone speaker ──air (about 10 cm)──▶ phone built-in microphone ──▶ QQ
 * ```
 *
 * Without root there is **no** virtual microphone API (verified on a real device: `dumpsys media.audio_policy` shows
 * only 5 physical input devices and no virtual device):
 * - `CAPTURE_AUDIO_OUTPUT` is `signature|privileged`, only system-signed apps can get it
 * - `AudioPlaybackCapture` explicitly excludes `USAGE_VOICE_COMMUNICATION` (calls / voice are exactly this category)
 * - Injecting a "press and hold / release" gesture into another app needs `INJECT_EVENTS`, also a signature permission
 *
 * So the only way is an **acoustic loopback**, and the sole factor deciding whether the loopback works is "how close the sound source is to the microphone":
 *
 * - ✅ **Phone speaker -> phone mic**: a few centimeters apart, unobstructed -> **works** (this class's default)
 * - ❌ **Bluetooth earphone speaker -> earphone mic**: the speaker faces the ear canal and the mic faces outward, separated by the ear shell ->
 *   **disproved by testing** (`HeadsetLoopTest` groups 1/2, loopback gain -1.8 / -16.8 dB,
 *   quieter during playback than in silence). A2DP and HFP/SCO are two independent links, the earphone does not interconnect them internally.
 *
 * ⚠️ So `Route.SPEAKER` (`USAGE_MEDIA` + `STREAM_MUSIC` raised to 60%) is **the one that works**;
 * `Route.HEADSET` is kept only for "playing to yourself", **in this mode QQ records silence**.
 *
 * In speaker mode we **do not** apply AEC/NS/AGC processing: that is on QQ's recording side, and we cannot turn off another app's session.
 *
 * ## Usage (more important than the implementation)
 *
 * **QQ must be kept in the foreground with system floating window / split screen**. If you switch to this app with the back key,
 * QQ goes to the background and pauses microphone capture, so the recording is just silence --
 * this is the real reason for "no sound at all in the QQ recording" (the official tutorials of similar no-root voice changers
 * also say explicitly that floating window / split screen is required, and it only works on models such as Xiaomi that support floating windows).
 *
 * ## Interaction: **one tap plays once** (no looping)
 *
 * Early versions used "loop playback for 20 seconds" to cover the uncertain quantity of "how long the user holds to talk".
 * Testing showed this was the wrong design:
 * - Looping **cannot be aligned with the user's action** -- QQ only takes the part from press to release,
 *   the extra looped part is all wasted, and it keeps sounding after release;
 * - Audio still playing after the user releases gets recorded into QQ's next recording (crosstalk);
 * - It is a white-noise source and very noisy.
 *
 * Now it is: **tap once -> play once -> stop when finished** ([playNow] in this class),
 * the user times it: press play first, then hold QQ's talk button, and the audio finishes just before release.
 *
 * This is exactly what similar products do -- a small floating button, tap once to play once
 * (see [FloatingPlayService]; the interaction is copied, its principle is not used at all).
 *
 * ## Why persist to disk
 *
 * `pendingFile` / `armed` were originally just in-memory variables. But the accessibility service is started by the system:
 * the user swipes the app away from recents -> process dies -> the system rebinds the service -> in the new process both values are
 * initial values, so "the switch is on but nothing plays". So the state is written to `qq_pending.txt`
 * and `restore()` is called once each time the service connects.
 */
object VoiceSender {

    /** Audio waiting to be sent (the result of the latest successful synthesis) */
    @Volatile
    var pendingFile: File? = null
        private set

    /** Whether auto-send is enabled (master switch) */
    @Volatile
    var armed: Boolean = false

    /** Playback state callback (for the UI to show "Sending...") */
    @Volatile
    var onState: ((State) -> Unit)? = null

    enum class State { IDLE, PLAYING, DONE, ERROR }

    /** Audio routing mode */
    enum class Route {
        /** Via Bluetooth / wired earphones -- ⚠️ disproved by testing: the earphone mic cannot pick up the speaker sound, QQ records silence */
        HEADSET,
        /** Phone speaker playback -- the only workable path without Shizuku */
        SPEAKER,
        /** Shizuku + AudioPolicy injection: directly take over the target app's microphone, no speaker playback (added in the test build) */
        INJECT,
    }

    /** Package name of the injection mode target app */
    @Volatile
    var injectTarget: String = com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET

    /** Current routing mode, defaults to speaker (the only workable one) */
    @Volatile
    var route: Route = Route.SPEAKER

    /** Name of the output device actually used in the latest playback (for the UI, to verify whether it really goes to the earphones) */
    @Volatile
    var lastOutputName: String = ""
        private set

    /** Name of the microphone device the system recognized in the latest playback (to verify whether the recording side switched to the earphone mic) */
    @Volatile
    var lastInputName: String = ""
        private set

    /**
     * Whether, in the latest playback, "the speaker produced no sound at all" because earphones are connected.
     *
     * The UI uses this value to show a prominent warning -- this is the pitfall users are most likely to hit and least likely to think of themselves.
     */
    @Volatile
    var lastBlockedByHeadset: Boolean = false
        private set

    private const val FILE = "qq_pending.txt"

    /**
     * Target volume step ratio for speaker playback.
     *
     * Why not max: a speaker at full volume "startles people" (user testing: 70% was still too loud),
     * and at close range it also more easily triggers limiting in the microphone / preamp, so the recording comes out muddy.
     * 60% balances "QQ can hear clearly" and "doesn't blast ears".
     */
    private const val TARGET_VOLUME_RATIO = 0.60f

    /** Fade-in duration (ms). Avoids the first frame being at full volume. */
    private const val FADE_IN_MS = 350L

    /** Fade-in step interval */
    private const val FADE_STEP_MS = 25L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mp: MediaPlayer? = null
    private var appCtx: Context? = null

    /** Auto-stop task for looped playback */
    private val stopTask = Runnable { stop() }

    /** Timestamp when loop mode is expected to stop (for the UI countdown), 0 = not playing */
    @Volatile
    var loopEndsAt: Long = 0L
        private set

    /** Original system volume that we raised before playback; -1 means untouched, no need to restore */
    private var restoreVolumeTo = -1

    /** Task used for the fade-in */
    private var fadeTask: Runnable? = null

    /**
     * Playback finished callback (called once whether it succeeded or failed).
     *
     * The floating window uses it to switch its button from "Stop" back to "Play", otherwise the button stays stuck on "Stop".
     */
    @Volatile
    var onFinished: (() -> Unit)? = null

    /**
     * Bind the Application context and restore the persisted state.
     * Entry points: MainViewModel initialization, QqWatchService.onServiceConnected.
     */
    @Synchronized
    fun bind(ctx: Context) {
        appCtx = ctx.applicationContext
        if (pendingFile == null) restore()
        syncRouteFromPrefs(ctx)
        L.i("VoiceSender bind: armed=$armed pending=${pendingFile?.name} route=$route")
    }

    /** Load one voice clip to send (called after successful synthesis) */
    @Synchronized
    fun arm(file: File?) {
        pendingFile = file
        persist()
        L.i("VoiceSender loaded voice to send: ${file?.absolutePath}")
    }

    @Synchronized
    fun clear() {
        pendingFile = null
        persist()
    }

    @Synchronized
    fun setArmedState(v: Boolean) {
        armed = v
        persist()
    }

    @Synchronized
    fun applyRoute(r: Route) {
        route = r
        persist()
        L.i("VoiceSender route = $r")
    }

    /**
     * Re-determine the route according to the switch on the settings page.
     * The floating window / accessibility service may be started by the system on its own while the app UI is not open,
     * and then the in-memory route is the default SPEAKER -- this is exactly the reason for "injection is on but it still plays through the speaker".
     */
    fun syncRouteFromPrefs(ctx: Context) {
        val sp = Prefs.main(ctx.applicationContext)
        route = when {
            sp.getBoolean("qqInjectMode", false) -> Route.INJECT
            sp.getBoolean("qqHeadsetMode", false) -> Route.HEADSET
            else -> Route.SPEAKER
        }
        sp.getString("qqInjectTarget", null)?.takeIf { it.isNotBlank() }?.let { injectTarget = it }
        com.taocrypt.micmask.inject.MicInjector.loadScope(sp)
    }

    val ready: Boolean get() = armed && pendingFile != null

    // ------------------------------------------------------------ device detection

    /** Whether an output device counts as "earphones" (Bluetooth / wired / USB, keeps the sound in the ears) */
    private fun isHeadsetOut(d: AudioDeviceInfo): Boolean =
        d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    /**
     * Whether a usable earphone output exists now (Bluetooth A2DP/SCO, wired, USB).
     *
     * Without earphones the earphone route "degrades" to speaker playback (the system falls back to the speaker when it finds no SCO),
     * and then AEC would cut the sound -- so the UI must first prompt the user to put on earphones.
     */
    fun hasHeadset(ctx: Context): Boolean = runCatching {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isHeadsetOut(it) }
    }.getOrDefault(false)

    /** Current earphone name (empty string if none), shown in the UI */
    fun headsetName(ctx: Context): String = runCatching {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return ""
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { isHeadsetOut(it) }
            ?.productName?.toString().orEmpty()
    }.getOrDefault("")

    /** Current input (microphone) device name -- used to verify which mic the recording side actually uses */
    fun inputName(ctx: Context): String = runCatching {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return ""
        val bt = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        bt?.productName?.toString() ?: tr("手机麦")
    }.getOrDefault("")

    // ------------------------------------------------------------ persistence

    private fun stateFile(): File? = appCtx?.getExternalFilesDir(null)?.let { File(it, FILE) }

    private fun persist() {
        val f = stateFile() ?: return
        runCatching {
            f.writeText(
                (if (armed) "1" else "0") + "\n" + (pendingFile?.absolutePath ?: "") +
                    "\n" + route.name
            )
        }.onFailure { L.w("VoiceSender failed to write state: ${it.message}") }
    }

    private fun restore() {
        val f = stateFile() ?: return
        val txt = runCatching { f.readText() }.getOrNull() ?: return
        val lines = txt.split("\n")
        armed = lines.getOrNull(0)?.trim() == "1"
        val p = lines.getOrNull(1)?.trim().orEmpty()
        pendingFile = if (p.isNotEmpty()) File(p).takeIf { it.exists() } else null
        lines.getOrNull(2)?.trim()?.let { r ->
            Route.entries.firstOrNull { it.name == r }?.let { route = it }
        }
    }

    // ------------------------------------------------------------ playback

    /**
     * **Play once and stop** (main entry).
     *
     * Usage: tap once -> immediately hold QQ's talk button -> it records this clip -> release to send.
     * When the audio ends [onFinished] is called, and the floating window uses it to switch its button back to "Play".
     */
    @Synchronized
    fun playNow(ctx: Context): Boolean = start(ctx, loop = false, seconds = 0)

    /**
     * Loop playback through the speaker, auto-stopping after `seconds` seconds.
     *
     * ⚠️ The main interaction **no longer uses this** (the user explicitly asked to remove looping, see the class KDoc).
     * It is kept for one scenario only: when the accessibility service triggers automatically, the user may not have switched to QQ yet
     * and it needs to sound a while longer to leave time to press and hold to talk. Manual operation always goes through [playNow].
     */
    @Synchronized
    fun playLoop(ctx: Context, seconds: Int): Boolean = start(ctx, loop = true, seconds = seconds)

    private fun start(ctx: Context, loop: Boolean, seconds: Int): Boolean {
        appCtx = ctx.applicationContext
        val f = pendingFile
        if (f == null) {
            L.w("VoiceSender no voice clip to send")
            onState?.invoke(State.ERROR)
            return false
        }
        if (!f.exists()) {
            L.w("VoiceSender the voice clip to send no longer exists: ${f.absolutePath}")
            onState?.invoke(State.ERROR)
            return false
        }

        stopInternal()

        syncRouteFromPrefs(ctx)
        L.i("VoiceSender start route=$route target=$injectTarget")
        if (route == Route.INJECT) return startInject(ctx, f)

        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val hasHs = hasHeadset(ctx)
        val useHeadset = route == Route.HEADSET

        // Volume policy: speaker playback is not maxed, only raised to 60%, and restored afterwards.
        // The earphone route leaves the volume untouched (earphones are loud enough already; maxing would blast the ears).
        var savedVolume = -1
        if (!useHeadset && am != null) {
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val target = (maxVol * TARGET_VOLUME_RATIO).toInt().coerceIn(1, maxVol)
            // Only raise the volume when "currently lower than the target"; if the user turned it up themselves, respect their choice
            if (before < target) {
                savedVolume = before
                runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
                L.i("VoiceSender[speaker] volume $before -> $target / $maxVol (${(TARGET_VOLUME_RATIO * 100).toInt()}%, restored after playback)")
            } else {
                L.i("VoiceSender[speaker] volume $before / $maxVol is already not below target $target, left unchanged")
            }
        }
        restoreVolumeTo = savedVolume

        val usage = if (useHeadset) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }
        L.i(
            "VoiceSender start: route=$route usage=$usage earphones=${if (hasHs) "yes(" + headsetName(ctx) + ")" else "none!"} " +
                "input=${inputName(ctx)}"
        )
        if (useHeadset && !hasHs) {
            L.w("VoiceSender ⚠️ earphone route selected but no earphones are present now → the sound will come out of the speaker and be suppressed by QQ's AEC")
        }
        // ⚠️ The most common reason speaker mode "doesn't work": Bluetooth earphones are still connected.
        // Then STREAM_MUSIC is routed to bt_a2dp, the sound goes into the earphones, not the air -> the phone mic cannot pick it up.
        // What the user sees is "it played, but QQ still has no sound", and it is very hard to guess by themselves that Bluetooth was not disconnected.
        var btBlocking = false
        if (!useHeadset && hasHs) {
            // Only "earphones grabbed the MUSIC stream" counts as blocking; wired/USB also grab it
            btBlocking = true
            L.w(
                "VoiceSender ⚠️⚠️ earphones are currently connected (" + headsetName(ctx) + "), " +
                    "speaker sound will be routed to the earphones instead of the speaker -- the phone mic cannot pick it up, QQ will record silence. " +
                    "Disconnect Bluetooth / unplug the earphones first and try again."
            )
        }

        return try {
            val p = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(
                            if (useHeadset) AudioAttributes.CONTENT_TYPE_SPEECH
                            else AudioAttributes.CONTENT_TYPE_MUSIC
                        )
                        .build()
                )
                setDataSource(f.absolutePath)
                isLooping = loop
                setOnCompletionListener {
                    L.i("VoiceSender playback finished")
                    if (!loop) {
                        loopEndsAt = 0L
                        restoreVolume()
                        onState?.invoke(State.DONE)
                        onFinished?.invoke()
                    }
                }
                setOnErrorListener { _, what, extra ->
                    L.e("VoiceSender playback failed what=$what extra=$extra")
                    loopEndsAt = 0L
                    restoreVolume()
                    onState?.invoke(State.ERROR)
                    onFinished?.invoke()
                    true
                }
                setVolume(0f, 0f)
                prepare()
                start()
            }
            mp = p
            fadeIn(p)

            // Record the actual output device (to verify it really went to the earphones and not the speaker).
            // ⚠️ Calling getRoutedDevice() right after start() often returns null --
            //    the audio path is not built yet. So poll briefly a few times and stop once we get it.
            lastInputName = inputName(ctx)
            lastOutputName = tr("未知")
            lastBlockedByHeadset = btBlocking
            mainHandler.post(object : Runnable {
                var tries = 0
                override fun run() {
                    val n = if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { p.getRoutedDevice()?.productName?.toString() }.getOrNull() else null
                    if (!n.isNullOrEmpty()) {
                        lastOutputName = n
                        L.i("VoiceSender actual output device resolved: $n")
                        return
                    }
                    if (tries++ < 12) mainHandler.postDelayed(this, 150)
                    else L.w("VoiceSender getRoutedDevice() stays null, cannot confirm the output device")
                }
            })

            // Explicitly turn off system audio effects (AEC / noise suppression / auto gain),
            // otherwise the system may cut our own played sound once more, making even earphones pointless
            val fxInfo = if (useHeadset) disableEffects(p.audioSessionId) else tr("外放模式未处理")

            L.i("VoiceSender actual output=${lastOutputName} input=${lastInputName} effects=$fxInfo")

            if (loop && seconds > 0) {
                loopEndsAt = System.currentTimeMillis() + seconds * 1000L
                mainHandler.removeCallbacks(stopTask)
                mainHandler.postDelayed(stopTask, seconds * 1000L)
                L.i("VoiceSender started looped speaker playback: ${f.name}, auto-stop after ${seconds} s")
            } else {
                loopEndsAt = 0L
                L.i("VoiceSender started speaker playback: ${f.name}")
            }
            onState?.invoke(State.PLAYING)
            true
        } catch (t: Throwable) {
            L.e("VoiceSender playback error", t)
            loopEndsAt = 0L
            restoreVolume()
            onState?.invoke(State.ERROR)
            onFinished?.invoke()
            false
        }
    }

    /**
     * Turn off AEC / NS / AGC on **this app's playback path**.
     *
     * ## Why not "iterate over session effects"
     *
     * In `android.jar`, `AudioEffect` is a public stub trimmed of @hide members:
     * `queryEffects()/getDescriptor()/setEnabled()` exist,
     * but `AudioEffect.create(...)`, `AudioEffect.EFFECT_TYPE_NULL`,
     * and `Equalizer.numberOfEffects/getEffect` are all @hide and fail at compile time with
     * `Unresolved reference` -- so that road is a dead end.
     *
     * ## The public equivalent
     *
     * Android provides three public factory classes whose `create(sessionId)` result can directly `setEnabled(false)`:
     * ```
     * AcousticEchoCanceler.create(id)
     * NoiseSuppressor.create(id)
     * AutomaticGainControl.create(id)
     * ```
     *
     * ⚠️ **Semantic boundary (important, do not misread)**: `create(sessionId)` only works for
     * sessions *you own* -- passing someone else's session returns `null`.
     * What is passed here is the `audioSessionId` of our own `MediaPlayer`, which is valid.
     * That is to say: this only guarantees **the path we play on is clean**,
     * and cannot turn off the AEC QQ itself attaches on QQ's recording path -- that belongs to QQ's session.
     *
     * With the earphone route AEC should not take effect anyway (AEC is designed for "speaker -> microphone",
     * earphones have no such acoustic loop); this is a guard against some vendor ROMs blindly attaching effects by usage.
     *
     * The return value looks like `"AEC=off/none NS=none AGC=none"` and is printed to the log for troubleshooting.
     */
    private fun disableEffects(sessionId: Int): String {
        if (sessionId == AudioManager.ERROR) return tr("session 无效")
        val parts = ArrayList<String>(3)

        fun off(name: String, created: AudioEffect?) {
            if (created == null) {
                parts.add(tr("{0}=无", name))
                return
            }
            val r = runCatching {
                created.setEnabled(false)
                created.release()
                true
            }.getOrDefault(false)
            parts.add(if (r) tr("{0}=关", name) else tr("{0}=失败", name))
        }

        off("AEC", runCatching { AcousticEchoCanceler.create(sessionId) }.getOrNull())
        off("NS", runCatching { NoiseSuppressor.create(sessionId) }.getOrNull())
        off("AGC", runCatching { AutomaticGainControl.create(sessionId) }.getOrNull())

        val s = parts.joinToString(" ")
        L.i("VoiceSender effects handling: $s (session=$sessionId)")
        return s
    }

    /** Whether this device supports these three kinds of effects (varies a lot between ROMs, the UI uses it for hints) */
    fun effectSupport(): String {
        val aec = runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)
        val ns = runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)
        val agc = runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)
        return "AEC=${if (aec) tr("支持") else tr("不支持")} NS=${if (ns) tr("支持") else tr("不支持")} " +
            "AGC=${if (agc) tr("支持") else tr("不支持")}"
    }

    /** Injection mode: hand over to MicInjector, state mapped back to onState / onFinished */
    private fun startInject(ctx: Context, f: File): Boolean {
        val inj = com.taocrypt.micmask.inject.MicInjector
        lastOutputName = if (com.taocrypt.micmask.inject.MicInjector.scopeAuto) tr("注入 → 自动识别") else tr("注入 → {0}", injectTarget)
        lastBlockedByHeadset = false
        inj.onPhase = { p, msg ->
            injectMessage = msg
            when (p) {
                com.taocrypt.micmask.inject.MicInjector.Phase.CONNECTING, com.taocrypt.micmask.inject.MicInjector.Phase.WAITING, com.taocrypt.micmask.inject.MicInjector.Phase.PLAYING -> onState?.invoke(State.PLAYING)
                com.taocrypt.micmask.inject.MicInjector.Phase.IDLE, com.taocrypt.micmask.inject.MicInjector.Phase.TAIL, com.taocrypt.micmask.inject.MicInjector.Phase.LIVE -> { onState?.invoke(State.DONE); onFinished?.invoke() }
                com.taocrypt.micmask.inject.MicInjector.Phase.ERROR -> { onState?.invoke(State.ERROR); onFinished?.invoke() }
            }
        }
        inj.inject(ctx, f, injectTarget)
        onState?.invoke(State.PLAYING)
        return true
    }

    /** Latest status text of injection mode (shown in the UI) */
    @Volatile
    var injectMessage: String = ""

    @Synchronized
    fun stop() {
        if (route == Route.INJECT) com.taocrypt.micmask.inject.MicInjector.stop()
        stopInternal()
        L.i("VoiceSender stopped")
    }

    private fun stopInternal() {
        mainHandler.removeCallbacks(stopTask)
        loopEndsAt = 0L
        fadeTask?.let { mainHandler.removeCallbacks(it) }
        fadeTask = null
        try { mp?.stop() } catch (_: Exception) {}
        try { mp?.release() } catch (_: Exception) {}
        mp = null
        restoreVolume()
        onState?.invoke(State.IDLE)
    }

    /**
     * Smoothly push the volume from 0 to 1 (about [FADE_IN_MS] ms).
     *
     * Using setVolume(1f,1f) directly would be at full amplitude from the first sample -- it sounds like "a sudden bang",
     * the user's own words were "it can easily startle people". Pushing up in 25 ms steps sounds natural.
     *
     * Number of steps = FADE_IN_MS / FADE_STEP_MS (14 steps in all, each about 1/14 of the volume).
     */
    private fun fadeIn(p: MediaPlayer) {
        val steps = (FADE_IN_MS / FADE_STEP_MS).toInt().coerceAtLeast(1)
        var i = 0
        lateinit var task: Runnable
        task = Runnable {
            if (mp !== p) return@Runnable          // already replaced / stopped
            i++
            val v = (i.toFloat() / steps).coerceIn(0f, 1f)
            runCatching { p.setVolume(v, v) }
            if (i < steps) mainHandler.postDelayed(task, FADE_STEP_MS)
            else fadeTask = null
        }
        fadeTask = task
        mainHandler.postDelayed(task, FADE_STEP_MS)
    }

    /** Restore the system volume that was raised before playback (do nothing if it was not raised) */
    private fun restoreVolume() {
        val v = restoreVolumeTo
        restoreVolumeTo = -1
        if (v < 0) return
        val am = appCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
        L.i("VoiceSender[speaker] volume restored to $v")
    }

    val isPlaying: Boolean
        get() = if (route == Route.INJECT) com.taocrypt.micmask.inject.MicInjector.active
        else runCatching { mp?.isPlaying == true }.getOrDefault(false)

    /** Remaining loop seconds (0 if not playing) */
    val loopLeftSec: Int
        get() {
            val e = loopEndsAt
            if (e == 0L) return 0
            return ((e - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
        }
}
