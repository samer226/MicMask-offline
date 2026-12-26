package com.taocrypt.micmask

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager

/**
 * test12: while a full-screen editing page inside the app (skin editor etc.) is open, this process's overlays (floating ball, kX mixing console side block) are temporarily hidden and ignore touches,
 * and are restored as before when the editing page closes. Counted: with several stacked pages, restored only when all are closed. Callbacks on the main thread only.
 */
object OverlayShy {
    private val main = Handler(Looper.getMainLooper())
    private var depth = 0
    private val ls = LinkedHashSet<() -> Unit>()
    val hidden get() = depth > 0
    fun push() = main.post { depth++; if (depth == 1) fire() }
    fun pop() = main.post { if (depth > 0) { depth--; if (depth == 0) fire() } }
    fun listen(l: () -> Unit) { ls += l }
    fun unlisten(l: () -> Unit) { ls -= l }
    private fun fire() { for (l in ls.toList()) runCatching { l() } }

    /** Hide / restore the overlay containing [root] by the current state: hidden = INVISIBLE + not touchable (the window stays, position is kept) */
    fun apply(wm: WindowManager, root: View?, lp: WindowManager.LayoutParams) {
        val r = root ?: return
        val nt = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        r.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        val f = if (hidden) lp.flags or nt else lp.flags and nt.inv()
        if (f != lp.flags) { lp.flags = f; if (r.isAttachedToWindow || r.parent != null) runCatching { wm.updateViewLayout(r, lp) } }
    }
}
