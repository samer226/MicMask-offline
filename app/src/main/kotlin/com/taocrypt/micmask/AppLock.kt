package com.taocrypt.micmask

import android.app.KeyguardManager
import android.content.Context

/**
 * App lock (Settings → Privacy): MicMask asks for the phone's own screen lock (PIN, pattern, password or fingerprint) when it opens
 * and when it comes back after more than [GRACE_MS] out of sight. The state lives in the process, so turning the phone sideways
 * doesn't ask again but a restarted app always does.
 */
object AppLock {
    const val GRACE_MS = 30_000L
    /** -1 = locked (new process), 0 = unlocked and in sight, else when the app went out of sight (elapsedRealtime) */
    @Volatile var awayAt = -1L

    fun on(ctx: Context) = Prefs.main(ctx).getBoolean("app_lock", false)
    /** Whether screenshots, screen recording and the recent-apps picture are blocked (the lock implies it: the picture would show what it hides) */
    fun secure(ctx: Context) = Prefs.main(ctx).let { it.getBoolean("secure_screen", false) || it.getBoolean("app_lock", false) }
    /** The phone has a screen lock to check against */
    fun possible(ctx: Context) = ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun locked(away: Long, now: Long) = away == -1L || (away > 0 && now - away > GRACE_MS)
}
