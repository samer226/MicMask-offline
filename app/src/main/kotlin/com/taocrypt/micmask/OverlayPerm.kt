package com.taocrypt.micmask

import android.app.AppOpsManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import com.taocrypt.micmask.L

/**
 * round8 (alpha.20): "Display over other apps" permission check.
 * User report (Xiaomi 25102RKBEC, HyperOS / Android 17, alpha.19): already allowed in the system, yet opening the performance overlay still asked for the permission, with no overlay entries at all in the log.
 * Hypothesis: on Xiaomi / HyperOS Settings.canDrawOverlays may return a stale value (not refreshed after returning from the settings page), or appops is MODE_ALLOWED while canDrawOverlays is still false.
 * Now three checks; passing any one counts as having the permission, and every check is logged:
 *  1. Settings.canDrawOverlays;
 *  2. AppOpsManager OPSTR_SYSTEM_ALERT_WINDOW (unsafeCheckOpNoThrow / checkOpNoThrow) = MODE_ALLOWED;
 *  3. If the first two both fail and we are on the main thread: directly addView a 1×1 transparent TYPE_APPLICATION_OVERLAY window; success (removed immediately) counts as having the permission.
 */
object OverlayPerm {
    @Volatile private var lastLine = ""
    @Volatile private var lastNs = 0L

    /** appops result: 0 allowed / 1 ignored / 2 denied / 3 default (follows canDrawOverlays) / -1 unreadable */
    fun appOps(ctx: Context): Int = runCatching {
        val ao = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        if (Build.VERSION.SDK_INT >= 29) ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, Process.myUid(), ctx.packageName)
        else ao.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, Process.myUid(), ctx.packageName)
    }.getOrDefault(-1)

    /** Add a 1×1 transparent overlay window and remove it again: success = the system actually allows it (main thread only) */
    fun probe(ctx: Context): Pair<Boolean, String> {
        if (Looper.myLooper() != Looper.getMainLooper()) return false to "not on the main thread, not tried"
        val c = ctx.applicationContext
        val wm = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val v = View(c)
        val p = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT).apply { alpha = 0f; title = "MicMask overlay probe" }
        return try {
            wm.addView(v, p)
            runCatching { wm.removeViewImmediate(v) }
            true to "worked"
        } catch (t: Throwable) {
            false to "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /**
     * Whether overlays can be shown. [why] goes into the log (who is checking). With [tryAdd]=false no addView probe is done (state read only, e.g. periodic sync)
     */
    fun granted(ctx: Context, why: String, tryAdd: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        val cd = runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)
        val ops = appOps(ctx)
        var add = "not tried"
        val ok = when {
            cd -> true
            ops == AppOpsManager.MODE_ALLOWED -> true
            tryAdd -> probe(ctx).also { add = it.second }.first
            else -> false
        }
        val line = "floating window permission check [$why]: canDrawOverlays=$cd appops=${opsName(ops)} addView=$add → ${if (ok) "allowed" else "not allowed"} (${Build.MANUFACTURER}/${Build.MODEL} sdk=${Build.VERSION.SDK_INT})"
        val now = System.nanoTime()
        // Log the same result only once per 10 s (overlay sync calls this often)
        if (line != lastLine || now - lastNs > 10_000_000_000L) { lastLine = line; lastNs = now; if (ok) L.i(line) else L.w(line) }
        return ok
    }

    private fun opsName(m: Int) = when (m) { 0 -> "0 allowed"; 1 -> "1 ignored"; 2 -> "2 denied"; 3 -> "3 default"; 4 -> "4 foreground only"; -1 -> "not readable"; else -> "$m" }
}
