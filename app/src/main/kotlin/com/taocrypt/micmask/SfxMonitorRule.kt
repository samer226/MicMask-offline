package com.taocrypt.micmask

/**
 * How the user hears a sound effect while it is sent to the microphone (pure rule, does not call tr(), JVM unit test SfxMonitorRuleTest).
 *  - Voice changing on (injection live) + ear return on: the effect comes through the ear bus of the injection process' mixer (effect fader × effect to ear return × ear return master), so no second copy.
 *  - Voice changing on + ear return off + "play aloud while sending to mic" on: SpeakerSfx plays it, times the mixer's ear gain for effects ([com.taocrypt.micmask.inject.ConsoleMix.SfxMon]);
 *    at 0 or muted nothing is heard, and a moved fader takes effect at once.
 *  - Voice changing off: only the "play aloud while sending to mic" switch counts.
 */
object SfxMonitorRule {
    /** Whether the injection service's ear return contains sound effects: yes (the ConsoleMix ear bus, 0 dB by default) */
    const val MONITOR_HAS_SFX = true

    /**
     * [monSwitch] the "play aloud while sending to mic" switch for the current material (one each for sound pack / local audio);
     * [earMonitor] the live ear return switch; [injLive] the injection channel is running (sending to mic). Returns true = play an extra copy locally
     */
    fun playLocal(monSwitch: Boolean, earMonitor: Boolean, injLive: Boolean): Boolean =
        monSwitch && !(MONITOR_HAS_SFX && earMonitor && injLive)

    /** Gain of that extra copy: while voice changing runs, times the mixer's ear gain for effects [mixMon] */
    fun localGain(base: Float, injLive: Boolean, mixMon: Float): Float = if (injLive) base * mixMon.coerceIn(0f, 4f) else base

    /** For logging: how the effects are heard locally */
    fun localPath(monSwitch: Boolean, earMonitor: Boolean, injLive: Boolean): String = when {
        MONITOR_HAS_SFX && earMonitor && injLive -> "ear bus of the mixer (effect fader × effect to ear return × ear return master)"
        playLocal(monSwitch, earMonitor, injLive) -> if (injLive) "the app's media stream on the speaker (× the mixer's ear gain for effects)" else "the app's media stream on the speaker"
        else -> "none (no sound on the speaker while feeding the microphone)"
    }
}
