package com.taocrypt.micmask

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * test11: search input of the floating mixing console. The floating panel itself always keeps FLAG_NOT_FOCUSABLE (flags are no longer changed temporarily —— on vivo OriginOS and similar devices
 * a floating window often can't get IME focus even without NOT_FOCUSABLE, and the test10 approach did not work on real devices). Tapping the search box in the panel opens a separate, truly focusable input UI,
 * text is passed back to the panel character by character for filtering, and on close the panel flags stay as they were. Two paths:
 *  1. Preferred: a transparent dialog-style Activity ([KxSearchInputActivity], own taskAffinity, excludeFromRecents, noHistory),
 *     a normal Activity's window focus and IME are handled by the system like any app, most reliable; the app has the overlay permission, so starting an Activity from the background is not restricted by Android 10+.
 *  2. Fallback: if the Activity has not reached onResume within [ACT_TIMEOUT_MS] (e.g. vivo's 'display pop-up windows while in background' permission is off, or the system blocked it),
 *     instead addView a separate small TYPE_APPLICATION_OVERLAY input window without NOT_FOCUSABLE ([OverlayInput]), and call showSoftInput once it has window focus.
 */
object KxSearchInput {
    const val ACT_TIMEOUT_MS = 700L
    interface Sink { fun onText(s: String); fun onClosed() }
    @Volatile var sink: Sink? = null
    /** Current input UI: 0 none, 1 Activity, 2 overlay fallback */
    @Volatile var shown = 0
    internal var activity: Activity? = null
    private var overlay: OverlayInput? = null
    private val h = Handler(Looper.getMainLooper())
    private var pendingFallback: Runnable? = null

    fun open(ctx: Context, initial: String, s: Sink) {
        close()
        sink = s
        val app = ctx.applicationContext
        val started = runCatching {
            app.startActivity(Intent(app, KxSearchInputActivity::class.java).putExtra("q", initial)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        }.isSuccess
        val fb = Runnable { pendingFallback = null; if (shown == 0 && sink === s) openOverlay(app, initial) }
        pendingFallback = fb
        if (started) h.postDelayed(fb, ACT_TIMEOUT_MS) else h.post(fb)
    }
    private fun openOverlay(ctx: Context, initial: String) {
        val o = OverlayInput(ctx, initial)
        if (o.show()) { overlay = o; shown = 2 } else { sink?.onClosed(); sink = null }
    }
    /** Called when the panel is rebuilt / collapsed / the service ends: closes the input UI of either path */
    fun close() {
        pendingFallback?.let { h.removeCallbacks(it) }; pendingFallback = null
        activity?.finish(); activity = null
        overlay?.dismiss(); overlay = null
        if (shown != 0 || sink != null) { val s = sink; sink = null; shown = 0; s?.onClosed() }
    }
    internal fun onActivityResumed(a: Activity) { if (shown == 2 || sink == null) { a.finish(); return }; pendingFallback?.let { h.removeCallbacks(it) }; pendingFallback = null; activity = a; shown = 1 }
    internal fun onActivityGone(a: Activity) { if (activity === a) { activity = null; if (shown == 1) { shown = 0; val s = sink; sink = null; s?.onClosed() } } }
    internal fun onOverlayGone(o: OverlayInput) { if (overlay === o) { overlay = null; if (shown == 2) { shown = 0; val s = sink; sink = null; s?.onClosed() } } }

    /** Input card: one EditText row + "Done", shared by both paths */
    internal fun card(ctx: Context, initial: String, done: () -> Unit): Pair<View, EditText> {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(6f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat(); setColor(0xF2202428.toInt()); setStroke(dp(1f), 0x59FFFFFF) }
            elevation = dp(6f).toFloat()
        }
        val et = EditText(ctx).apply {
            setText(initial); setSelection(initial.length)
            hint = tr("搜索插件（名称 / 类别 / 拼音首字母）")
            setSingleLine(); textSize = 15f; setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xB3FFFFFF.toInt())
            background = null
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            setOnEditorActionListener { _, _, _ -> done(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, e: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, e: Int) {}
                override fun afterTextChanged(e: Editable?) { sink?.onText(e?.toString().orEmpty()) }
            })
        }
        row.addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(ctx).apply {
            text = tr("完成"); textSize = 14f; setTextColor(0xFF3482FF.toInt()); gravity = Gravity.CENTER
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f)); setOnClickListener { done() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row to et
    }

    /** Show the IME only after getting window focus; retry at 0 / 60 / 150 / 300 ms (showSoftInput is called only while this window has focus) */
    internal fun showIme(et: EditText) {
        val imm = et.context.getSystemService(InputMethodManager::class.java) ?: return
        val delays = longArrayOf(0, 60, 150, 300)
        delays.forEach { ms -> et.postDelayed({ if (et.isAttachedToWindow && et.hasWindowFocus()) { et.requestFocus(); imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) } }, ms) }
    }

    /** Fallback: a separate focusable overlay (without NOT_FOCUSABLE) at the top of the screen; closed by tapping outside / back / Done */
    internal class OverlayInput(private val ctx: Context, private val initial: String) {
        private val wm = ctx.getSystemService(WindowManager::class.java)
        private var root: View? = null
        fun show(): Boolean {
            val d = ctx.resources.displayMetrics.density
            var et: EditText? = null
            val box = object : FrameLayout(ctx) {
                override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                    if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) dismiss(); return true }
                    return super.dispatchKeyEvent(e)
                }
                override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) et?.let { showIme(it) } }
            }
            val (card, e) = card(ctx, initial) { dismiss() }
            et = e
            box.setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            box.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            box.setOnTouchListener { _, ev -> if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) dismiss(); false }
            val lp = WindowManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP; y = (48 * d).toInt()
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            }
            return runCatching { wm.addView(box, lp); root = box; e.requestFocus(); true }.getOrDefault(false)
        }
        fun dismiss() {
            val r = root ?: return
            root = null
            r.findFocus()?.let { f -> ctx.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(f.windowToken, 0) }
            runCatching { wm.removeView(r) }
            onOverlayGone(this)
        }
    }
}

/** Transparent dialog-style input Activity: card at the top; closed by tapping outside the card / back / Done; finishes on leaving the foreground (onPause), not kept in recent tasks */
class KxSearchInputActivity : Activity() {
    private var et: EditText? = null
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        I18n.init(applicationContext)
        if (KxSearchInput.sink == null) { finish(); return }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        val d = resources.displayMetrics.density
        val root = FrameLayout(this)
        root.setOnClickListener { finish() }
        val (card, e) = KxSearchInput.card(this, intent.getStringExtra("q").orEmpty()) { finish() }
        card.isClickable = true
        et = e
        root.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            leftMargin = (12 * d).toInt(); rightMargin = leftMargin; topMargin = (48 * d).toInt() })
        setContentView(root)
        e.requestFocus()
    }
    override fun onResume() { super.onResume(); if (!isFinishing) KxSearchInput.onActivityResumed(this) }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) et?.let { KxSearchInput.showIme(it) } }
    override fun onPause() { super.onPause(); et?.let { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }; finish() }
    override fun onDestroy() { KxSearchInput.onActivityGone(this); super.onDestroy() }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finish() }
    override fun finish() { super.finish(); overridePendingTransition(0, 0) }
}
