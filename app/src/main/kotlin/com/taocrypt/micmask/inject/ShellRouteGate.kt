package com.taocrypt.micmask.inject

/**
 * Memory of "the current ROM's shell lacks the MODIFY_AUDIO_ROUTING permission" (measured on HUAWEI ADY-AL10 Android 12: 43 failed Start taps in 14 minutes).
 *
 * This failure is decided by the ROM (the shell uid 2000 has no audio routing permission, so [InjectorService.arm] cannot register an AudioPolicy); retrying will not help.
 * The first time it is hit, "device fingerprint | authorization mode | App version" is recorded; afterwards, with the same key, tapping Start shows the explanation directly and no longer starts the injection process.
 * If any part of the key changes (authorization mode switched, in-process audio feed toggled, App upgraded, system upgrade changed the fingerprint) the record is invalidated and cleared, and detection runs again next time.
 * Pure logic with no Android dependency; storage is delegated to [Store] (in the App it is a string in the main config prefs).
 */
object ShellRouteGate {
    /** prefs key */
    const val PREF = "shell_noroute"
    /** Title of the matching section in the manual FAQ (without ###); the App jumps to it via an anchor computed with Md.slug, so change both sides together when renaming */
    const val MANUAL_HEADING = "点开始提示「系统不允许 Shizuku / adb 注入麦克风」"
    const val MANUAL_HEADING_EN = "Start says \"the system does not allow Shizuku or adb to inject the microphone\""

    interface Store {
        fun get(): String?
        fun set(v: String?)
    }

    enum class Check { NONE, BLOCKED, CLEARED }

    /** Whether the error returned by the injection service is "the shell has no audio routing permission" (the server text is hardcoded in InjectorService.arm, not translated) */
    fun isRoutingErr(err: String?): Boolean = err != null && err.contains("MODIFY_AUDIO_ROUTING")

    /**
     * Authorization mode: priv / root / shizuku, plus +shm when in-process audio feed (which needs no routing permission) is on.
     * In system-permission mode the App has routing permission itself, so this error does not occur and nothing is blocked.
     */
    fun mode(priv: Boolean, root: Boolean, shm: Boolean): String =
        (if (priv) "priv" else if (root) "root" else "shizuku") + (if (shm) "+shm" else "")

    fun key(device: String, mode: String, versionCode: Int): String = "${device.replace('|', '_')}|$mode|$versionCode"

    /** Whether this mode can be blocked (system-permission mode is never blocked) */
    fun gated(mode: String): Boolean = !mode.startsWith("priv")

    fun remember(s: Store, key: String) { s.set(key) }

    fun clear(s: Store) { s.set(null) }

    /**
     * Whether it is remembered under the current key: match → BLOCKED; record exists but key changed → cleared and CLEARED returned; no record → NONE.
     * System-permission mode: an existing record is also cleared (the mode changed), but BLOCKED is never returned.
     */
    fun check(s: Store, key: String): Check {
        val v = s.get() ?: return Check.NONE
        if (v == key && gated(key.split('|').getOrElse(1) { "" })) return Check.BLOCKED
        s.set(null)
        return Check.CLEARED
    }
}
