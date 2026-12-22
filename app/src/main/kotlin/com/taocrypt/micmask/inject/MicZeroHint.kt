package com.taocrypt.micmask.inject

/**
 * fb1840 (user logs, iQOO Pad5 Pro / MT8799): pure rules for whether to give a notice and whether to change the recording source while our recording is "all digital zero" (no Android API, JVM unit tests).
 *
 * The raw microphone used to give the notice "only pure silence recorded (the microphone may be muted by the system or occupied)" after 3 s of zeros in a row. On vivo tablets with the system's noise suppression / echo cancellation,
 * speech pauses steadily give zeros too although the system reports no mute; the notice kept coming back and users took it for "microphone occupied". Now it comes only if one of these holds:
 * - the system reports a mute (our recording or the target app is muted by the system) and it has been all zero for [SYS_ZERO_MS];
 * - a target app is recording and it has been all zero for [TGT_ZERO_MS] (a target that records while the user says nothing for that long is rare, so there is most likely no sound at all).
 * "source switch [own pure silence]" is stricter too: as before if the target is muted by the system (5 s for source 7, 2 s for others), otherwise only after [TGT_ZERO_MS] in a row.
 */
object MicZeroHint {
    /** If the system reports a mute, give the notice after this much time of zeros (3 s as before) */
    const val SYS_ZERO_MS = 3000L
    /** If the system reports no mute, give the notice / change the source only if the target records and it stays all zero this long */
    const val TGT_ZERO_MS = 8000L

    /** Original micHint text of the shell side (translated by the app with tr(), without ⚠ or other symbols) */
    const val TEXT_SYS = "麦克风被系统静音，采集到的是纯静音"
    const val TEXT_TGT = "目标应用在录音，但采集到的一直是纯静音"
    /** Our recording is muted by the system (was "microphone muted by the system (another app may be using it)"; the guess in brackets was removed, and the app doesn't add ⚠ either) */
    const val TEXT_MUTED = "麦克风被系统静音"

    enum class Why { NONE, SYS_SILENCED, TGT_REC_LONG }

    /**
     * [zeroMs] = how long our recording has been all zero; [ownSil] / [tgtSil] = the system reports our recording / the target as muted;
     * [tgtRecZeroMs] = the part of it during which the target app kept recording (0 if it isn't recording).
     */
    fun decide(zeroMs: Long, ownSil: Boolean, tgtSil: Boolean, tgtRecZeroMs: Long): Why = when {
        zeroMs >= SYS_ZERO_MS && (ownSil || tgtSil) -> Why.SYS_SILENCED
        tgtRecZeroMs >= TGT_ZERO_MS && zeroMs >= TGT_ZERO_MS -> Why.TGT_REC_LONG
        else -> Why.NONE
    }

    fun text(why: Why): String = when (why) {
        Why.SYS_SILENCED -> TEXT_SYS
        Why.TGT_REC_LONG -> TEXT_TGT
        Why.NONE -> ""
    }

    /** Whether this notice comes from this rule (shown by the app without ⚠) */
    fun isZeroHint(s: String): Boolean = s == TEXT_SYS || s == TEXT_TGT

    /** The app's status line shows this micHint without ⚠: the two about pure silence + muted by the system */
    fun noWarn(s: String): Boolean = isZeroHint(s) || s == TEXT_MUTED

    /**
     * How many seconds in a row "source switch [own pure silence]" needs (peak per second ≤ -100 dB, target recording, our recording not muted).
     * [v7] = the current source is the call source 7; [tgtSil] = the target is muted by the system (reported by the system, quick change as before).
     */
    fun ownDeadNeedSec(v7: Boolean, tgtSil: Boolean): Int {
        val base = if (v7) 5 else 2
        return if (tgtSil) base else maxOf(base, (TGT_ZERO_MS / 1000).toInt())
    }
}
