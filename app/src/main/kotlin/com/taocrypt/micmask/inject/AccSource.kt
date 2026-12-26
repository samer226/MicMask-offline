package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioManager

/** test14: one backing track capture path (scrcpy method [AccCapture] / Quve method [AccCaptureQuve]), both running in the injector process and writing their own [FloatSpsc] */
interface AccSource {
    /** [AccCapPath] */
    val path: Int
    /** AccCapture.ST_* */
    val status: Int
    val note: String
    /** The phone still hears the original (system plays it aloud as usual / this path replays it); false = the console forces the captured backing into the monitor */
    val renderKept: Boolean
    /** Non-zero sound was captured since this start (auto fallback remembers 'the method that worked last time') */
    val heard: Boolean
    /** Binder / control thread: register and start capturing; returns the reason on failure */
    fun start(ctx: Context, audioManager: AudioManager, include: IntArray, exclude: IntArray): String?
    /** Injector thread: read one block; false = not capturing */
    fun read(dst: FloatArray, n: Int): Boolean
    fun stop()
}

/**
 * 'Are other apps playing media': read getActivePlaybackConfigurations, only started media / game / unknown usage playback, minus uids in [exclude]
 * (this process's monitor and the Quve method's replay AudioTrack are both USAGE_MEDIA, so isMusicActive would stay true); when [include] is non-empty only those uids.
 * Returns null when uid / state can't be read (@SystemApi reflection failed); the caller then falls back to isMusicActive.
 */
object AccPlayWatch {
    private const val PLAYER_STATE_STARTED = 2
    /** The capture thread runs a block every 10 ms and the query is a binder call: query at most once per 500 ms */
    class Throttle(private val q: () -> Boolean) {
        private var at = 0L; private var v = false
        fun get(now: Long): Boolean { if (now - at > 500_000_000L) { at = now; v = q() }; return v }
    }
    fun othersPlaying(am: AudioManager?, exclude: IntArray, include: IntArray): Boolean? = runCatching {
        val m = am ?: return null
        val list = m.activePlaybackConfigurations
        if (list.isEmpty()) return false
        val cls = android.media.AudioPlaybackConfiguration::class.java
        val gUid = cls.getMethod("getClientUid"); val gSt = cls.getMethod("getPlayerState")
        list.any { c ->
            val uid = gUid.invoke(c) as Int
            val st = gSt.invoke(c) as Int
            val u = c.audioAttributes.usage
            st == PLAYER_STATE_STARTED && u in CAPTURED_USAGES && uid !in exclude && (include.isEmpty() || uid in include)
        }
    }.getOrNull()
}
