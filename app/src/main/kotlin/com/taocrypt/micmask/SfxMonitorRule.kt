package com.taocrypt.micmask

/**
 * 2.1.4-alpha.4: while sending to the mic, whether "play out loud while sending to mic" should play an extra copy in the App via the media stream for the user to hear (pure rule, does not call tr(), has a JVM unit test).
 *
 * Since alpha.58 the injection service's ear monitor / recording preview takes only the voice (InjectorService.voiceTap is before mixSfx), effects go only into the mic,
 * so effects cannot be heard even with the ear monitor on. The old logic "ear monitor on + sending to mic → skip local playback" left both sides hearing nothing (verified on a real device 12-08).
 * Now only the switch itself matters; [MONITOR_HAS_SFX] should be set to true only if the ear monitor ever really mixes in effects, in which case local playback must be skipped to avoid duplicates.
 */
object SfxMonitorRule {
    /** Whether the injection service's ear monitor contains effects: not since alpha.58 (voiceTap is before mixSfx) */
    const val MONITOR_HAS_SFX = false

    /**
     * [monSwitch] the "play out loud while sending to mic" switch for the current material (one each for sound pack / local audio);
     * [earMonitor] the live ear monitor switch; [injLive] the injection channel is running (sending to mic). Returns true = play an extra copy locally
     */
    fun playLocal(monSwitch: Boolean, earMonitor: Boolean, injLive: Boolean): Boolean =
        monSwitch && !(MONITOR_HAS_SFX && earMonitor && injLive)

    /** For logging: how the effects are heard locally */
    fun localPath(monSwitch: Boolean, earMonitor: Boolean, injLive: Boolean): String = when {
        playLocal(monSwitch, earMonitor, injLive) -> "the app's media stream on the speaker"
        monSwitch -> "ear monitor"
        else -> "none (no sound on the speaker while feeding the microphone)"
    }
}
