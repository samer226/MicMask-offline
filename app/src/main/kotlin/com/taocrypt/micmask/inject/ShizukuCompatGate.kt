package com.taocrypt.micmask.inject

/**
 * Detection and memory of the third-party "Shizuku compatible build" (measured on vivo V2196A Android 15: the launcher com.adblanhe.cjd.shizukucompat.server.UserServiceStarter
 * hands the injection process's binder to the server, then reading the Bundle in sendBinder throws BadParcelableException:
 * ClassNotFoundException moe.shizuku.api.BinderContainer, followed by System.exit(1); the injection process is gone about 30~90 ms after connecting,
 * the App reports "model transfer failed: call failed", and tapping Start 13 times in a row gave the same result).
 *
 * This exception happens inside the compatible build's own launcher code (the class loader it uses to read the Bundle cannot find this class); the injection process cannot fix it:
 * Parcel unparcels a Parcelable with the Bundle's own class loader, not the thread contextClassLoader (inferred from reading the code).
 * The way around it is to skip its user service: use Shizuku's newProcess to self-start app_process running ShellMain (the existing "self-started injection process" path,
 * with the binder handed back via ShellBinderProvider), bypassing the compatible build's UserServiceStarter entirely.
 *
 * Stages:
 *  - First detected → [Check.SELF]: afterwards, in Shizuku mode, the self-started injection process is used;
 *  - Self-start also fails to hand back the binder → [Check.BLOCKED]: tapping Start shows the explanation directly and injection is no longer started;
 *  - If any part of the key (device fingerprint | authorization mode | App version | install stamp of the official Shizuku manager) changes → cleared ([Check.CLEARED]) and detected again next time.
 *    Installing the official Shizuku changes the install stamp; re-authorizing Shizuku and "reset source switch" also clear it.
 * Pure logic with no Android dependency; storage reuses [ShellRouteGate.Store] (in the App a string in the main config prefs, value "<stage>:<key>").
 */
object ShizukuCompatGate {
    /** prefs key */
    const val PREF = "shizuku_compat"
    /** Title of the matching section in the manual FAQ (without ###); the App jumps to it via an anchor computed with Md.slug, so change both sides together when renaming */
    const val MANUAL_HEADING = "提示「当前 Shizuku 不是官方版」"
    const val MANUAL_HEADING_EN = "\"Current Shizuku is not the official version\""
    /** Package name of the official Shizuku manager (RikkaApps) */
    const val OFFICIAL_PKG = "moe.shizuku.privileged.api"

    enum class Check { NONE, SELF, BLOCKED, CLEARED }

    private val cnfRe = Regex("ClassNotFoundException[^\\n]*moe\\.shizuku\\.api\\.BinderContainer")

    /** Whether the tail of the shell-side logcat / stdout-stderr captured when the injection process died shows the compatible build's signature */
    fun isCompatDeath(text: String?): Boolean =
        text != null && (text.contains("shizukucompat", ignoreCase = true) || cnfRe.containsMatchIn(text))

    /** Only Shizuku mode goes through its user service (ROOT / system-permission mode bypass Shizuku's launcher); in-process audio feed does not matter and is not part of the key */
    fun mode(priv: Boolean, root: Boolean): String = ShellRouteGate.mode(priv, root, false)

    fun gated(mode: String): Boolean = mode == "shizuku"

    fun key(device: String, mode: String, versionCode: Int, managerStamp: String): String =
        ShellRouteGate.key(device, mode, versionCode) + "|" + managerStamp.replace('|', '_')

    private const val SELF = "self"
    private const val BLOCK = "block"

    private fun parse(v: String): Pair<String, String>? {
        val i = v.indexOf(':')
        if (i <= 0) return null
        val st = v.substring(0, i)
        return if (st == SELF || st == BLOCK) st to v.substring(i + 1) else null
    }

    private fun modeOf(key: String) = key.split('|').getOrElse(1) { "" }

    /**
     * Stage under the current key: match → SELF / BLOCKED; record exists but key changed (or record corrupt) → cleared and CLEARED returned; no record → NONE.
     * Non-Shizuku mode: an existing record is also cleared (the mode changed), but SELF / BLOCKED is never returned.
     */
    fun check(s: ShellRouteGate.Store, key: String): Check {
        val v = s.get() ?: return Check.NONE
        val p = parse(v)
        if (p != null && p.second == key && gated(modeOf(key))) return if (p.first == BLOCK) Check.BLOCKED else Check.SELF
        s.set(null)
        return Check.CLEARED
    }

    /**
     * An injection process started via the Shizuku user service died with the compatible build's signature: no record → recorded as SELF (self-start next time), returns SELF;
     * already SELF / BLOCKED → unchanged, returns the existing stage; non-Shizuku mode → not recorded, returns NONE.
     */
    fun onCompatDeath(s: ShellRouteGate.Store, key: String): Check {
        if (!gated(modeOf(key))) return Check.NONE
        return when (val c = check(s, key)) {
            Check.SELF, Check.BLOCKED -> c
            else -> { s.set("$SELF:$key"); Check.SELF }
        }
    }

    /** In stage SELF, self-start also failed to hand back the binder → recorded as BLOCKED, returns true; other stages untouched, returns false */
    fun onSelfFailed(s: ShellRouteGate.Store, key: String): Boolean {
        if (check(s, key) != Check.SELF) return false
        s.set("$BLOCK:$key")
        return true
    }

    /** Self-start handed back the binder: BLOCKED (handed back late, after the self-start timed out) → back to SELF, returns true; other stages untouched, returns false */
    fun onSelfOk(s: ShellRouteGate.Store, key: String): Boolean {
        if (check(s, key) != Check.BLOCKED) return false
        s.set("$SELF:$key")
        return true
    }

    fun clear(s: ShellRouteGate.Store) { s.set(null) }
}
