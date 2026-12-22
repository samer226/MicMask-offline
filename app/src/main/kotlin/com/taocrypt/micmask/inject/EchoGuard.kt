/*
 * MicMask — GPL-3.0-or-later
 *
 * Speaker echo ("echo relay": both devices on speaker, both people with the mic open → the other side's voice is picked up by the local mic, voice-changed and sent back,
 * with the pitch shifted once more on each round trip and getting ever shriller) decision logic. Only pure logic (no android.* dependency), for easy unit testing;
 * reading device / playback configs, changing gain and logging all live in InjectorService.
 *
 *  - [EchoPolicy.outKind]: AudioDeviceInfo type → speaker / earpiece / wired / Bluetooth / USB (for logs and decisions)
 *  - [EchoPolicy.sysAecBypass]: with recording source 7, software AEC3 is bypassed only when the system AcousticEchoCanceler is actually created and enabled
 *    (measured on vivo Android 16: system AEC creation failed with status −1, enabled=null, yet it used to be bypassed on the assumption that "source 7 already has system echo cancellation")
 *  - [EchoPolicy.agcMaxDb]: automatic gain cap of +6 dB on speaker (echo gets amplified together with the voice), other outputs stay at +30 dB
 *  - [EchoHint]: speaker + target keeps recording + another app is playing → prompt at most once per voice-changing session
 *  - [FocusGateFallback]: voiceprint focus degraded several times on speaker due to insufficient compute → if a voiceprint is enrolled, switch to the voiceprint gate
 */
package com.taocrypt.micmask.inject

object EchoPolicy {
    /** Automatic gain cap on speaker (dB) */
    const val AGC_MAX_SPEAKER_DB = 6f
    /** Automatic gain cap for other outputs (headphones etc.) (dB), same as the original SoftAgc default */
    const val AGC_MAX_DEFAULT_DB = 30f
    /** The prompt condition (speaker + target recording + another app playing) must hold continuously for this many seconds */
    const val HINT_SUSTAIN_S = 8
    /** Focus degraded this many times due to insufficient compute on speaker (within this voice-changing run) → switch to the voiceprint gate */
    const val FOCUS_DROPS_FOR_GATE = 2

    // AudioDeviceInfo.TYPE_* (numeric values, so unit tests do not depend on android.jar)
    const val T_EARPIECE = 1
    const val T_SPEAKER = 2
    const val T_WIRED_HEADSET = 3
    const val T_WIRED_HEADPHONES = 4
    const val T_BT_SCO = 7
    const val T_BT_A2DP = 8
    const val T_USB_DEVICE = 11
    const val T_USB_ACCESSORY = 12
    const val T_USB_HEADSET = 22
    const val T_HEARING_AID = 23
    const val T_SPEAKER_SAFE = 24
    const val T_BLE_HEADSET = 26
    const val T_BLE_SPEAKER = 27
    const val T_BLE_BROADCAST = 30
    /** AudioPlaybackConfiguration.PLAYER_STATE_STARTED */
    const val PLAYER_STARTED = 2

    enum class Out(val label: String) { SPEAKER("speaker"), EARPIECE("earpiece"), WIRED("wired"), BT("Bluetooth"), USB("USB"), OTHER("other"), UNKNOWN("unknown") }

    fun outKind(type: Int): Out = when (type) {
        T_SPEAKER, T_SPEAKER_SAFE -> Out.SPEAKER
        T_EARPIECE -> Out.EARPIECE
        T_WIRED_HEADSET, T_WIRED_HEADPHONES -> Out.WIRED
        T_BT_SCO, T_BT_A2DP, T_HEARING_AID, T_BLE_HEADSET, T_BLE_SPEAKER, T_BLE_BROADCAST -> Out.BT
        T_USB_DEVICE, T_USB_ACCESSORY, T_USB_HEADSET -> Out.USB
        else -> Out.OTHER
    }

    /**
     * When no actual route can be read (no ear monitoring, not in call mode), infer from the connected output devices: Bluetooth > USB > wired > speaker
     * (same priority as the system default media route; device list unreadable → unknown)
     */
    fun guessFromConnected(types: Collection<Int>): Out {
        if (types.isEmpty()) return Out.UNKNOWN
        val k = types.map(::outKind).toSet()
        return when {
            Out.BT in k -> Out.BT
            Out.USB in k -> Out.USB
            Out.WIRED in k -> Out.WIRED
            Out.SPEAKER in k -> Out.SPEAKER
            Out.EARPIECE in k -> Out.EARPIECE
            else -> Out.OTHER
        }
    }

    /** Recording source 7 (VOICE_COMMUNICATION) with system AEC created and enabled → bypass software AEC3; otherwise software AEC3 runs as usual */
    fun sysAecBypass(source: Int, sysAecOn: Boolean): Boolean = source == 7 && sysAecOn

    fun agcMaxDb(out: Out): Float = if (out == Out.SPEAKER) AGC_MAX_SPEAKER_DB else AGC_MAX_DEFAULT_DB

    /** Whether a playback config counts as "another app is playing": playback started, regular app uid (>= 10000), not ourselves */
    fun isOtherPlayer(uid: Int, state: Int, mine: Set<Int>): Boolean = state == PLAYER_STARTED && uid >= 10000 && uid !in mine
}

/** Speaker echo prompt: stepped once per second via [step]; returns true once the condition has held for [EchoPolicy.HINT_SUSTAIN_S] seconds (at most once per voice-changing run) */
class EchoHint(private val sustainS: Int = EchoPolicy.HINT_SUSTAIN_S) {
    var fired = false; private set
    private var sec = 0
    fun reset() { fired = false; sec = 0 }
    fun step(speaker: Boolean, targetRecording: Boolean, otherPlaying: Boolean): Boolean {
        if (fired) return false
        sec = if (speaker && targetRecording && otherPlaying) sec + 1 else 0
        if (sec >= sustainS) { fired = true; return true }
        return false
    }
}

/**
 * Fallback for insufficient voiceprint focus compute on speaker: focus was degraded in this voice-changing run for failing to keep up with real time (enrolled → nearest voice / bypass) at least
 * [EchoPolicy.FOCUS_DROPS_FOR_GATE] times, and still on speaker → if a voiceprint is enrolled, switch to the voiceprint gate ([Act.TO_GATE]),
 * if not, record it once ([Act.NO_PRINT]) and change nothing; no longer on speaker or focus turned off → restore ([Act.RESTORE]). Headphone users are unaffected.
 */
class FocusGateFallback(private val drops: Int = EchoPolicy.FOCUS_DROPS_FOR_GATE) {
    enum class Act { NONE, TO_GATE, NO_PRINT, RESTORE }
    var active = false; private set
    private var noPrintSaid = false
    fun reset() { active = false; noPrintSaid = false }
    fun step(speaker: Boolean, focusOn: Boolean, perfDrops: Int, gateReady: Boolean): Act {
        if (active) {
            if (!speaker || !focusOn) { active = false; return Act.RESTORE }
            return Act.NONE
        }
        if (!speaker || !focusOn || perfDrops < drops) return Act.NONE
        if (gateReady) { active = true; return Act.TO_GATE }
        if (!noPrintSaid) { noPrintSaid = true; return Act.NO_PRINT }
        return Act.NONE
    }
}
