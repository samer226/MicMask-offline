package com.taocrypt.micmask

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.kx.KxRack
import com.taocrypt.micmask.kx.KxUi
import com.taocrypt.micmask.skin.SkinParam
import com.taocrypt.micmask.skin.SkinRes
import com.taocrypt.micmask.skin.SkinStore
import com.taocrypt.micmask.skin.SkinVideo
import com.taocrypt.micmask.skin.SkinView
import kotlin.math.abs
import kotlin.math.log10

/**
 * kX rack floating mixer (follows the floating window approach of [LiveFloatService]; permission check uses OverlayPerm):
 * ball → compact state (master switch, rack switching, a few main parameters, levels) → expanded rack page (per-plugin parameters); appearance is decided by the .mkxs skin (built-in skin by default).
 * Draggable by blank areas or the ball, position can be locked; when collapsed to the ball or the screen is off, all animations / videos and level polling pause.
 * Actions go through MainViewModel.current (same as the voice changing floating window; prompts to open the app when the app process is gone).
 */
class KxMixerService : Service() {
    companion object {
        @Volatile var running = false; private set
        fun toggle(ctx: Context, on: Boolean) {
            runCatching { ctx.startService(Intent(ctx, KxMixerService::class.java).setAction(if (on) "show" else "hide")) }.onFailure { L.w("KxMixerService：${it.message}") }
        }
        private const val BALL = 0; private const val COMPACT = 1; private const val RACK = 2
        val SKIN_KEYS = setOf("skin_cur", "skin_lowpower", "km_scale")
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var root: FrameLayout? = null
    private var ball: View? = null
    private var panel: FrameLayout? = null
    private var skinView: SkinView? = null
    private var video: SkinVideo? = null
    private var res: SkinRes? = null
    private var mode = BALL
    /** whether the last build placed the small square or the panel (window position changes only on switching) */
    private var lastPlaced = -1
    private var locked = false
    private var screenOn = true
    private val poll = HandlerThread("kx-mixer-poll").apply { start() }
    private val ph = Handler(poll.looper)
    @Volatile private var meterIn = 0f
    @Volatile private var meterOut = 0f
    @Volatile private var loadPct = 0f
    /** display values refreshed about once per 1 s (load window average / peak, end-to-end latency items) to avoid jumping numbers; level meters are still polled every 80 ms */
    @Volatile private var meterRaw: FloatArray? = null
    private var shownLoad = -1f; private var shownPeak = -1f; private var shownLat: FloatArray? = null; private var shownBypass = false
    private var shownT = 0L
    /** expanded page: search text, collapsed set of this rack (stored in Prefs km_fold_<rack id>), plugin whose "Restore" menu is showing */
    private var query = ""
    private var folded: MutableSet<Int> = HashSet(); private var foldRack = ""
    private var restoreOpen = -1
    private val mqPaused = HashSet<String>()
    private var lastRev = -1; private var lastCur = ""; private var lastOn = false

    private val prefs get() = Prefs.main(applicationContext)
    private val prefL = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k != null && k in SKIN_KEYS) h.post { if (root != null) loadSkin() } }
    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { screenOn = i?.action != Intent.ACTION_SCREEN_OFF; applyPlaying() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }   // recreated by the system: do not pop up by itself (restored from the kX master switch when the app is opened)
        I18n.init(applicationContext)
        if (intent.action == "hide") { remove(); stopSelf(); return START_NOT_STICKY }
        if (root == null) {
            if (!FloatingPlayService.canDraw(this, "floating kX Rack")) { stopSelf(); return START_NOT_STICKY }
            add()
        }
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() { remove(); running = false; poll.quitSafely(); super.onDestroy() }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun vm(): MainViewModel? = MainViewModel.current

    private fun add() {
        wm = getSystemService(WindowManager::class.java)
        val p = prefs
        lp = WindowManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = p.getInt("km_x", dp(8f)); y = p.getInt("km_y", dp(260f)) }
        locked = p.getBoolean("km_lock", false)
        mode = p.getInt("km_mode", COMPACT).coerceIn(BALL, RACK)
        val r = FrameLayout(this)
        root = r
        // test14: while typing inside the panel (WATCH_OUTSIDE_TOUCH), tap outside the panel → close the IME, become non-focusable again
        r.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && imeOn && KxSearchInput.shown == 0) { endEdit(); true } else false }
        ball = makeBall()
        r.addView(ball)
        wm.addView(r, lp)
        OverlayShy.listen(shyL); OverlayShy.apply(wm, r, lp)
        p.registerOnSharedPreferenceChangeListener(prefL)
        runCatching { registerReceiver(screenRx, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }) }
        loadSkin()
        h.post(tick)
    }

    private val shyL: () -> Unit = { if (root != null) OverlayShy.apply(wm, root, lp) }

    private fun remove() {
        OverlayShy.unlisten(shyL)
        KxSearchInput.close()
        h.removeCallbacks(tick); ph.removeCallbacksAndMessages(null)
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefL) }
        runCatching { unregisterReceiver(screenRx) }
        res?.setPlaying(false); res?.release(); res = null
        root?.let { runCatching { wm.removeView(it) } }
        root = null; panel = null; skinView = null; video = null; ball = null
    }

    /**
     * test10: collapsed it is a rounded square on the screen edge (only the two corners facing inward are rounded, the outer side touches the edge), self-drawn icon (three horizontal lines = mixer).
     * Follows the finger while dragged; after release it animates for about 180 ms to the nearest left / right edge and never stays mid-screen; vertical position avoids status / navigation bars,
     * stored with the edge in km_ball_side (0 left 1 right) / km_ball_y, separate from the expanded panel position (km_x / km_y).
     * Style: can be overridden by the skin's styles.types.ball (color / gradient / stroke / shadow / radius / iconColor / image / states.normal|pressed / size [width, height] / opacity).
     */
    private var ballSide = 0
    private var ballAnim: android.animation.ValueAnimator? = null
    private fun ballStyle(): com.taocrypt.micmask.skin.SkinStyle {
        val def = com.taocrypt.micmask.skin.SkinStyle(color = 0xE61C1C1E.toInt(), radius = 12f, stroke = com.taocrypt.micmask.skin.SkinStroke(1f, 0x33FFFFFF),
            iconColor = 0xFFFFFFFF.toInt(), size = floatArrayOf(26f, 56f))
        return res?.loaded?.r?.styles?.types?.get("ball")?.over(def) ?: def
    }
    private fun ballW() = dp((ballStyle().size?.getOrNull(0) ?: 26f).coerceIn(16f, 64f))
    private fun ballH() = dp((ballStyle().size?.getOrNull(1) ?: 56f).coerceIn(24f, 120f))
    private inner class BallView : View(this@KxMixerService) {
        var pressedNow = false
        private val fillP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val strokeP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
        private val path = android.graphics.Path()
        private val rf = android.graphics.RectF()
        override fun onDraw(c: android.graphics.Canvas) {
            val y = ballStyle(); val d = resources.displayMetrics.density
            val op = y.opacity ?: 1f
            fun al(col: Int) = ((((col ushr 24) * op).toInt().coerceIn(0, 255)) shl 24) or (col and 0xFFFFFF)
            rf.set(0f, 0f, width.toFloat(), height.toFloat())
            val rad = ((y.radius ?: 12f) * d).coerceAtMost(minOf(width, height) / 2f)
            // on the left edge → right corners rounded; on the right edge → left corners rounded
            val rr = if (ballSide == 0) floatArrayOf(0f, 0f, rad, rad, rad, rad, 0f, 0f) else floatArrayOf(rad, rad, 0f, 0f, 0f, 0f, rad, rad)
            path.reset(); path.addRoundRect(rf, rr, android.graphics.Path.Direction.CW)
            val img = y.states?.get(if (pressedNow) "pressed" else "normal") ?: y.states?.get("normal") ?: y.image
            val im = img?.let { res?.image(it.path) }
            if (im != null) {
                c.save(); c.clipPath(path)
                com.taocrypt.micmask.skin.SkinDraw.image(c, im, img.slice, rf, fillP.apply { shader = null; alpha = (op * 255).toInt() }, d)
                c.restore()
            } else {
                y.shadow?.let { sh -> fillP.setShadowLayer(sh.blur * d, sh.dx * d, sh.dy * d, sh.color) } ?: fillP.clearShadowLayer()
                val g = y.gradient
                fillP.shader = if (g != null && g.colors.size >= 2) {
                    if (g.type == "radial") android.graphics.RadialGradient(rf.centerX(), rf.centerY(), maxOf(rf.width(), rf.height()) / 2f, g.colors.map { al(it) }.toIntArray(), null, android.graphics.Shader.TileMode.CLAMP)
                    else { val a = Math.toRadians(g.angle.toDouble()); val dx = (Math.cos(a) * rf.width() / 2).toFloat(); val dy = (Math.sin(a) * rf.height() / 2).toFloat()
                        android.graphics.LinearGradient(rf.centerX() - dx, rf.centerY() - dy, rf.centerX() + dx, rf.centerY() + dy, g.colors.map { al(it) }.toIntArray(), null, android.graphics.Shader.TileMode.CLAMP) }
                } else null
                fillP.color = al(y.color ?: 0xE61C1C1E.toInt())
                c.drawPath(path, fillP); fillP.shader = null
                if (pressedNow) { fillP.color = 0x33FFFFFF; c.drawPath(path, fillP) }
                y.stroke?.let { sk -> strokeP.strokeWidth = sk.width * d; strokeP.color = al(sk.color); c.drawPath(path, strokeP) }
                // self-drawn icon: three horizontal lines of different lengths (mixer fader image), shifted toward the screen inside
                strokeP.strokeWidth = 2f * d; strokeP.strokeCap = android.graphics.Paint.Cap.ROUND; strokeP.color = al(y.iconColor ?: y.textColor ?: 0xFFFFFFFF.toInt())
                val cx = rf.centerX() + (if (ballSide == 0) 1f else -1f) * d; val w = minOf(rf.width() * 0.5f, 10f * d)
                val lens = floatArrayOf(1f, 0.6f, 0.85f)
                for (k in 0..2) { val yy = rf.centerY() + (k - 1) * 6f * d; val l = w * lens[k]; c.drawLine(cx - l / 2, yy, cx + l / 2, yy, strokeP) }
                strokeP.strokeCap = android.graphics.Paint.Cap.BUTT
            }
        }
    }

    private fun makeBall(): View = BallView().apply {
        layoutParams = FrameLayout.LayoutParams(ballW(), ballH())
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var longFired = false
        val longRun = Runnable { longFired = true; runCatching { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }; vm()?.setKxMixer(false) ?: toggle(applicationContext, false) }
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { ballAnim?.cancel(); sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false; longFired = false; pressedNow = true; invalidate()
                    h.postDelayed(longRun, android.view.ViewConfiguration.getLongPressTimeout().toLong()) }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && abs(e.rawX - sx) + abs(e.rawY - sy) > dp(6f)) { moved = true; h.removeCallbacks(longRun) }
                    if (moved && !locked) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = clampBallY(oy + (e.rawY - sy).toInt()); root?.let { r -> runCatching { wm.updateViewLayout(r, lp) } } }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    h.removeCallbacks(longRun); pressedNow = false; invalidate()
                    if (!longFired && !moved && e.actionMasked == MotionEvent.ACTION_UP) setMode(COMPACT)
                    else if (moved && !locked) snapBall(true)
                }
            }
            true
        }
    }
    /** top and bottom margins taken by status / navigation bars */
    private fun barInsets(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val i = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            return i.top to i.bottom
        }
        val sb = resources.getIdentifier("status_bar_height", "dimen", "android").takeIf { it != 0 }?.let { resources.getDimensionPixelSize(it) } ?: dp(24f)
        val nb = resources.getIdentifier("navigation_bar_height", "dimen", "android").takeIf { it != 0 }?.let { resources.getDimensionPixelSize(it) } ?: dp(48f)
        return sb to nb
    }
    private fun clampBallY(y: Int): Int { val (_, sh) = screen(); val (t, b) = barInsets(); return y.coerceIn(t, maxOf(t, sh - b - ballH())) }
    /** snap to the nearest left / right edge; with [anim] a 180 ms decelerating animation; after snapping remember the edge and vertical position */
    private fun snapBall(anim: Boolean) {
        val r = root ?: return
        val (sw, _) = screen(); val w = ballW()
        val side = if (lp.x + w / 2 < sw / 2) 0 else 1
        val tx = if (side == 0) 0 else sw - w
        val ty = clampBallY(lp.y)
        if (side != ballSide) { ballSide = side; ball?.invalidate() }
        val save = { prefs.edit().putInt("km_ball_side", ballSide).putInt("km_ball_y", lp.y).apply() }
        ballAnim?.cancel()
        if (!anim || tx == lp.x) { lp.x = tx; lp.y = ty; runCatching { wm.updateViewLayout(r, lp) }; save(); return }
        val x0 = lp.x; val y0 = lp.y
        ballAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { va -> val f = va.animatedValue as Float; lp.x = (x0 + (tx - x0) * f).toInt(); lp.y = (y0 + (ty - y0) * f).toInt(); root?.let { rr -> runCatching { wm.updateViewLayout(rr, lp) } } }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { save() } })
            start()
        }
    }
    /** enter small square state: place by the remembered edge / height; on leaving move back to the panel position */
    private fun placeBall() {
        ballSide = prefs.getInt("km_ball_side", 0).coerceIn(0, 1)
        val (sw, _) = screen()
        ball?.layoutParams = FrameLayout.LayoutParams(ballW(), ballH())
        lp.x = if (ballSide == 0) 0 else sw - ballW()
        lp.y = clampBallY(prefs.getInt("km_ball_y", prefs.getInt("km_y", dp(260f))))
        ball?.invalidate()
    }
    private fun placePanel() { lp.x = prefs.getInt("km_x", dp(8f)); lp.y = prefs.getInt("km_y", dp(260f)) }

    private fun screen(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { it.width() to it.height() } else resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    private fun move(x: Int, y: Int) {
        val r = root ?: return
        val (sw, sh) = screen()
        val w = r.width.takeIf { it > 0 } ?: dp(44f); val hh = r.height.takeIf { it > 0 } ?: dp(44f)
        lp.x = x.coerceIn(-(w - dp(44f)).coerceAtLeast(0), maxOf(0, sw - dp(44f))); lp.y = y.coerceIn(0, maxOf(0, sh - minOf(hh, dp(60f))))
        runCatching { wm.updateViewLayout(r, lp) }
    }
    private fun savePos() { prefs.edit().putInt("km_x", lp.x).putInt("km_y", lp.y).apply() }
    /** after expanding, pull the whole block back inside the screen */
    private fun clamp() {
        val r = root ?: return
        r.post {
            val (sw, sh) = screen()
            val nx = lp.x.coerceIn(0, maxOf(0, sw - r.width)); val ny = lp.y.coerceIn(0, maxOf(0, sh - r.height))
            if (nx != lp.x || ny != lp.y) { lp.x = nx; lp.y = ny; runCatching { wm.updateViewLayout(r, lp) } }
        }
    }

    // ———— skin ————
    private var loading = false
    private fun loadSkin() {
        if (loading) return
        loading = true
        Thread {
            val r = runCatching {
                val store = SkinStore(applicationContext)
                val l = store.load()
                SkinRes(l, SkinStore.builtin(applicationContext).r.styles.types, store.lowPower)
            }.onFailure { L.e("Floating mixer: failed to read skin", it) }.getOrNull()
            h.post {
                loading = false
                if (root == null) { r?.release(); return@post }
                res?.setPlaying(false); res?.release()
                res = r
                r?.onFrame = { skinView?.invalidate() }
                build()
            }
        }.start()
    }

    private fun setMode(m: Int) {
        if (m == mode && (m == BALL || panel != null)) return
        setFocusable(false)
        mode = m; prefs.edit().putInt("km_mode", m).apply()
        build()
    }

    /** rebuild the panel for the current mode (compact / rack page each use one layout in the skin; if the skin has no rack layout use the built-in default skin's) */
    private fun build() {
        val r = root ?: return
        if (imeOn) setFocusable(false)   // rebuilding replaces the search row: close the input UI first
        skinView?.let { mqPaused.clear(); mqPaused.addAll(it.marqueePaused) }
        panel?.let { r.removeView(it) }; panel = null; skinView = null; video = null; searchShow = null; searchClear = null
        val rs = res
        ball?.visibility = if (mode == BALL || rs == null) View.VISIBLE else View.GONE
        if (mode == BALL || rs == null) placeBall() else if (lastPlaced == BALL) placePanel()
        lastPlaced = if (mode == BALL || rs == null) BALL else mode
        runCatching { wm.updateViewLayout(r, lp) }
        if (mode != BALL && rs != null) {
            val key = if (mode == RACK) "rack" else "compact"
            val (lay, useRes) = rs.loaded.r.layouts[key]?.let { it to rs } ?: run {
                val b = SkinStore.builtin(applicationContext); (b.r.layouts[key] ?: b.r.layouts.getValue("compact")) to SkinRes(b, b.r.styles.types, true)
            }
            val scale = prefs.getFloat("km_scale", 1f).coerceIn(0.7f, 1.6f)
            val sv = SkinView(this, useRes, lay, host, scale)
            sv.marqueePaused = mqPaused
            // test19: SkinBgFrame: the video background is not measured, panel height is decided by the skin content only (fixes video backgrounds stretching the panel)
            val pn = com.taocrypt.micmask.skin.SkinBgFrame(this)
            val rad = (lay.bg?.style?.over(useRes.fallback("background"))?.radius ?: 14f) * resources.displayMetrics.density * scale
            pn.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, rad) } }
            pn.clipToOutline = true
            lay.bg?.video?.let { path ->
                useRes.loaded.file(path)?.let { f ->
                    val v = SkinVideo(this, f, useRes.maxFps, SkinStore(applicationContext).lowPower, lay.bg?.fit)
                    video = v
                    pn.addBg(v)
                }
            }
            pn.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (mode == RACK) {
                // test10: search / sort toolbar placed inside the panel (covering the top of the skin list area, the list gives up that height), no longer floating outside the panel
                // test13: position computed with the measurement scale (SkinView is not laid out yet; the old code got an all-zero rect → search row of width 0, invisible, while the list gave up height and left a blank),
                // afterwards corrected once per the actual rect on every SkinView layout change
                val g = com.taocrypt.micmask.skin.SkinGeom.searchBar(lay, resources.displayMetrics.density, scale)
                if (g != null && g[2] > 0f && g[3] > 0f) {
                    val bar = searchBar(scale)
                    sv.listTopInset = g[3]
                    pn.addView(bar, FrameLayout.LayoutParams(g[2].toInt(), g[3].toInt()).apply { leftMargin = g[0].toInt(); topMargin = g[1].toInt() })
                    sv.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        val lb = android.graphics.RectF()
                        if ((v as com.taocrypt.micmask.skin.SkinView).listBounds(lb) && lb.width() > 0f) {
                            val p0 = bar.layoutParams as FrameLayout.LayoutParams
                            if (p0.width != lb.width().toInt() || p0.leftMargin != lb.left.toInt() || p0.topMargin != lb.top.toInt()) {
                                p0.width = lb.width().toInt(); p0.leftMargin = lb.left.toInt(); p0.topMargin = lb.top.toInt(); bar.post { bar.layoutParams = p0 }
                            }
                        }
                    }
                }
            }
            r.addView(pn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            panel = pn; skinView = sv
            clamp()
        }
        applyPlaying()
    }

    /**
     * test14 (user, 12-24): search changed to typing directly in the panel search box: tapping it temporarily removes FLAG_NOT_FOCUSABLE from the panel window
     * (adds NOT_TOUCH_MODAL + WATCH_OUTSIDE_TOUCH, touches outside the panel still go to the app below), showSoftInput after the window actually gets focus;
     * the IME 'Search' key, back key, tap outside the panel, collapsing the search row / changing mode / rebuilding the panel call [endEdit] to become non-focusable again.
     * test10 on vivo OriginOS had a case of 'no IME focus even with NOT_FOCUSABLE removed', so if the window has no focus within [EDIT_FOCUS_TIMEOUT_MS]
     * it falls back to the separate input UI of test11 ([KxSearchInput]: transparent Activity / focusable small floating window); the text is still passed back character by character.
     */
    private var imeOn = false
    private var editWaiting: Runnable? = null
    private val EDIT_FOCUS_TIMEOUT_MS = 900L
    private fun imm() = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
    private fun setFocusable(on: Boolean) {
        if (on) { openInput(); return }
        endEdit()
    }
    /** restore the panel window (NOT_FOCUSABLE, remove ALT_FOCUSABLE_IM / NOT_TOUCH_MODAL / WATCH_OUTSIDE_TOUCH), close the IME and the fallback input UI */
    private fun endEdit() {
        editWaiting?.let { h.removeCallbacks(it) }; editWaiting = null
        if (KxSearchInput.shown != 0 || KxSearchInput.sink != null) KxSearchInput.close()
        (searchShow as? android.widget.EditText)?.let { e -> runCatching { imm()?.hideSoftInputFromWindow(e.windowToken, 0) }; e.clearFocus(); e.isActivated = false; e.isFocusableInTouchMode = false; e.isFocusable = false }
        imeOn = false
        val r = root ?: return
        val F = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE; val A = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        val M = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL; val O = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        val want = ((lp.flags or F) and (A or M or O).inv())
        if (want != lp.flags) { lp.flags = want; lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED; runCatching { wm.updateViewLayout(r, lp) } }
    }
    private val inputSink = object : KxSearchInput.Sink {
        override fun onText(s: String) { h.post { if (query != s) { query = s; restoreOpen = -1; searchShow?.text = s; searchClear?.invalidate(); skinView?.invalidate() } } }
        override fun onClosed() { h.post { imeOn = false; searchShow?.isActivated = false } }
    }
    private fun openInput() {
        val r = root ?: return
        val e = searchShow as? android.widget.EditText
        if (e == null) { fallbackInput("no field"); return }
        if (imeOn && e.hasFocus()) { runCatching { imm()?.showSoftInput(e, 0) }; return }
        imeOn = true; e.isActivated = true
        val F = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE; val A = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        val M = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL; val O = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        lp.flags = (lp.flags and (F or A).inv()) or M or O
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        runCatching { wm.updateViewLayout(r, lp) }
        e.isFocusableInTouchMode = true; e.isFocusable = true
        e.requestFocus(); e.setSelection(e.text?.length ?: 0)
        val t0 = android.os.SystemClock.uptimeMillis()
        val tryShow = object : Runnable { override fun run() {
            if (!imeOn || searchShow !== e) return
            if (e.hasWindowFocus()) { editWaiting = null; e.requestFocus(); runCatching { imm()?.showSoftInput(e, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }; return }
            if (android.os.SystemClock.uptimeMillis() - t0 >= EDIT_FOCUS_TIMEOUT_MS) { editWaiting = null; fallbackInput("window focus timeout"); return }
            h.postDelayed(this, 60L)
        } }
        editWaiting = tryShow
        h.postDelayed(tryShow, 30L)
    }
    /** the panel window cannot get focus: become non-focusable again and use the separate input UI (test11 path) */
    private fun fallbackInput(why: String) {
        L.i("Floating mixer search: in-panel input unavailable ($why), using the separate input UI")
        endEdit()
        imeOn = true; searchShow?.isActivated = true
        KxSearchInput.open(this, query, inputSink)
    }

    /** whether the search row of the expanded page is expanded (collapsed only the fold header remains: 'Search' + current sort marker + sort button; always expanded when there is search text); stored in km_search_open */
    private var searchOpen: Boolean
        get() = query.isNotEmpty() || prefs.getBoolean("km_search_open", true)
        set(v) { prefs.edit().putBoolean("km_search_open", v).apply() }
    /** sort: 0 = default order (rack load order), 1 = plugin name ascending, 2 = descending; stored per rack in km_sort_<rack id> */
    private fun sortMode(): Int = com.taocrypt.micmask.kx.KxSort.get(prefs, rackId())
    private fun setSortMode(m: Int) = com.taocrypt.micmask.kx.KxSort.put(prefs, rackId(), m)
    private fun sortLabel(m: Int = sortMode()) = when (m) { com.taocrypt.micmask.kx.KxSort.ASC -> tr("名称正序"); com.taocrypt.micmask.kx.KxSort.DESC -> tr("名称倒序"); else -> tr("默认顺序") }
    private var searchShow: android.widget.TextView? = null
    private var searchClear: View? = null

    /**
     * search row inside the expanded page panel (one strip at the top of the list area, the list gives up the height):
     *  expanded: [▾ collapse] [search box (tap to open the separate input UI) + ×] [sort button right next to the input box]
     *  collapsed: [▸ expand] ["Search plugins" + current sort marker] [sort button]
     * sort cycles default order → name ascending → name descending, with a toast of the current sort. Style can be overridden by the skin's styles.types.search (color / stroke / radius / textColor / fontSize / iconColor).
     */
    private fun searchBar(scale: Float): View {
        val sy = com.taocrypt.micmask.skin.SkinGeom.searchStyle(res?.loaded?.r?.styles?.types)
        val ic = sy.iconColor ?: 0xE6FFFFFF.toInt()
        val tc = sy.textColor ?: 0xFFFFFFFF.toInt()
        val bar = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.setPadding(dp(4f * scale), dp(3f * scale), dp(4f * scale), dp(3f * scale))
        val btn = dp(30f * scale)
        val fieldBg = GradientDrawable().apply { cornerRadius = dp((sy.radius ?: 8f) * scale).toFloat(); setColor(sy.color ?: 0xF2202428.toInt())
            sy.stroke?.let { setStroke(dp(it.width).coerceAtLeast(1), it.color) } }
        // test14: a real input box: on tap the panel temporarily becomes focusable and the IME opens to type here (see [openInput]), non-focusable again afterwards
        val show = android.widget.EditText(this).apply {
            setText(query); hint = tr("搜索插件（名称 / 类别 / 拼音首字母）")
            textSize = (sy.fontSize ?: 13f) * scale; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(tc); setHintTextColor((tc and 0xFFFFFF) or 0xB3000000.toInt())
            background = fieldBg; setPadding(dp(8f * scale), 0, dp(28f * scale), 0); gravity = Gravity.CENTER_VERTICAL
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isFocusable = false; isFocusableInTouchMode = false; isClickable = true; isLongClickable = false
            setOnClickListener { openInput() }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    val t = s?.toString().orEmpty().replace("\n", "").take(40)
                    if (t != query) { query = t; restoreOpen = -1; searchClear?.invalidate(); skinView?.invalidate() }
                }
            })
            setOnEditorActionListener { _, _, _ -> endEdit(); true }
            setOnKeyListener { _, code, ev -> if (code == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP && imeOn) { endEdit(); true } else false }
        }
        searchShow = show
        val clear = IconView("@clear", ic).apply { setOnClickListener { if (query.isNotEmpty()) { query = ""; show.setText(""); restoreOpen = -1; invalidate(); skinView?.invalidate(); if (KxSearchInput.shown != 0) KxSearchInput.close() } } }
        searchClear = clear
        val field = FrameLayout(this)
        field.addView(show, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        field.addView(clear, FrameLayout.LayoutParams(dp(28f * scale), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
        // fold header: "Search plugins · current sort", tap to expand
        val head = android.widget.TextView(this).apply {
            textSize = (sy.fontSize ?: 13f) * scale; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(tc); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6f * scale), 0, dp(4f * scale), 0)
            isClickable = true
        }
        val toggle = IconView("@chev", ic).apply { contentDescription = tr("搜索") }
        // test16: sort icon back to 90% white (0xE6FFFFFF, ignores skin iconColor), lines back to the original thin width (1.8/24, same as ▾ / × in the row)
        val sort = IconView("@sort", 0xE6FFFFFF.toInt()).apply { contentDescription = tr("排序") }
        fun apply() {
            val open = searchOpen
            field.visibility = if (open) View.VISIBLE else View.GONE
            head.visibility = if (open) View.GONE else View.VISIBLE
            head.text = tr("搜索插件") + " · " + tr("排序：{0}", sortLabel())
            toggle.active = !open; toggle.invalidate()
            sort.contentDescription = tr("排序：{0}", sortLabel())
        }
        val flip = View.OnClickListener {
            val open = !searchOpen
            if (!open) { setFocusable(false); if (query.isNotEmpty()) { query = ""; show.setText(""); skinView?.invalidate() } }
            searchOpen = open
            apply()
        }
        toggle.setOnClickListener(flip); head.setOnClickListener(flip)
        sort.setOnClickListener {
            setSortMode(com.taocrypt.micmask.kx.KxSort.next(sortMode())); sort.invalidate(); apply(); skinView?.invalidate()
            toast(tr("排序：{0}", sortLabel()))
        }
        bar.addView(toggle, android.widget.LinearLayout.LayoutParams(btn, ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(field, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(2f) })
        bar.addView(head, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        bar.addView(sort, android.widget.LinearLayout.LayoutParams(btn, ViewGroup.LayoutParams.MATCH_PARENT).apply { leftMargin = dp(2f) })
        apply()
        return bar
    }
    /** small icon button (SkinIcons self-drawn; @clear drawn as ×; @sort drawn in three states by current sort: default = three equal lines, ascending = short to long + ↓, descending = long to short + ↑). With [active] draws a light round background (@chev has none: active = collapsed, draws ▸, otherwise ▾) */
    private inner class IconView(val name: String, val color: Int = 0xE6FFFFFF.toInt(), val stroke: Float = 1.8f) : View(this@KxMixerService) {
        var active = false
        private val pnt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; this.color = color }
        private val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = 0x33FFFFFF }
        init { isClickable = true }
        override fun onDraw(c: android.graphics.Canvas) {
            val r = android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat())
            val sq = minOf(width, height) * 0.9f
            if ((active && name != "@chev") || isPressed) c.drawRoundRect(r.centerX() - sq / 2, r.centerY() - sq / 2, r.centerX() + sq / 2, r.centerY() + sq / 2, sq / 4, sq / 4, bg)
            when (name) {
                "@clear" -> { if (query.isEmpty()) return; val d = minOf(width, height) * 0.18f; pnt.strokeWidth = d / 2.5f
                    c.drawLine(r.centerX() - d, r.centerY() - d, r.centerX() + d, r.centerY() + d, pnt); c.drawLine(r.centerX() - d, r.centerY() + d, r.centerX() + d, r.centerY() - d, pnt) }
                "@sort" -> {
                    val m = sortMode(); val u = minOf(width, height) / 24f; pnt.strokeWidth = stroke * u; pnt.color = color
                    val x0 = r.centerX() - 8f * u
                    val lens = when (m) { 1 -> floatArrayOf(5f, 8f, 11f); 2 -> floatArrayOf(11f, 8f, 5f); else -> floatArrayOf(10f, 10f, 10f) }
                    for (k in 0..2) { val yy = r.centerY() + (k - 1) * 5f * u; c.drawLine(x0, yy, x0 + lens[k] * u, yy, pnt) }
                    if (m != 0) {   // right-side arrow: forward ↓, reverse ↑
                        val ax = r.centerX() + 7f * u; val top = r.centerY() - 6f * u; val bot = r.centerY() + 6f * u
                        c.drawLine(ax, top, ax, bot, pnt)
                        if (m == 1) { c.drawLine(ax - 3f * u, bot - 3f * u, ax, bot, pnt); c.drawLine(ax + 3f * u, bot - 3f * u, ax, bot, pnt) }
                        else { c.drawLine(ax - 3f * u, top + 3f * u, ax, top, pnt); c.drawLine(ax + 3f * u, top + 3f * u, ax, top, pnt) }
                    }
                }
                "@chev" -> com.taocrypt.micmask.skin.SkinIcons.draw(c, if (active) "@chevronRight" else "@chevronDown", r, color, frac = 0.6f)
                else -> com.taocrypt.micmask.skin.SkinIcons.draw(c, name, r, color, frac = 0.55f)
            }
        }
        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    }

    private fun foldSet(): MutableSet<Int> {
        val id = vm()?.state?.value?.kxCur.orEmpty()
        if (id != foldRack) { foldRack = id; folded = prefs.getString("km_fold_$id", "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toHashSet(); restoreOpen = -1 }
        return folded
    }
    private fun saveFold() { prefs.edit().putString("km_fold_$foldRack", folded.joinToString(",")).apply() }

    /** Play animation / video and poll levels only when visible (expanded and screen on) */
    private fun visibleNow() = root != null && mode != BALL && screenOn && panel != null
    private fun applyPlaying() {
        val on = visibleNow() && !SkinStore(applicationContext).lowPower
        res?.setPlaying(on)
        video?.setPlaying(on)
    }

    private val tick = object : Runnable { override fun run() {
        if (root == null) return
        if (visibleNow()) {
            val st = vm()?.state?.value
            if (st != null && (st.kxRev != lastRev || st.kxCur != lastCur || st.kxOn != lastOn)) { lastRev = st.kxRev; lastCur = st.kxCur; lastOn = st.kxOn; pinsRack = "\u0000" }   // changing pinned params on the sound card page also does +kxRev → reread
            ph.post {
                val m = runCatching { MicInjector.kxMeter() }.getOrNull()
                if (m != null) { meterIn = m[0]; meterOut = m[1]; loadPct = m[2] } else { meterIn = 0f; meterOut = 0f; loadPct = 0f }
                meterRaw = m
                val now = android.os.SystemClock.uptimeMillis()
                if (now - shownT >= 1000L) {
                    shownT = now
                    shownLoad = m?.getOrNull(3)?.takeIf { it >= 0f } ?: m?.getOrNull(2) ?: -1f
                    shownPeak = m?.getOrNull(4) ?: -1f
                    shownBypass = (m?.getOrNull(5) ?: 0f) >= 1f
                    shownLat = m?.takeIf { it.size >= 11 }?.copyOfRange(6, 11)
                }
                h.post { skinView?.invalidate() }
            }
        }
        h.postDelayed(this, if (visibleNow()) 80 else 800)
    } }

    // ———— data source for the skin controls ————
    private fun rack(): KxRack? = vm()?.kxRack()
    private fun pv(slot: com.taocrypt.micmask.kx.KxSlot, idx: Int): SkinView.PV? {
        val p = slot.paramDefs.getOrNull(idx) ?: return null
        val v = slot.params.getOrElse(idx) { p.def }
        val sw = KxUi.isSwitch(p)
        return SkinView.PV(KxUi.label(p.name) { t, a -> tr(t, *a) }, KxUi.toPos(p, v), if (sw) (if (v != 0) tr("开") else tr("关")) else KxUi.value(p, v), sw, v != 0) { f ->
            val nv = KxUi.fromPos(p, f)
            if (idx in slot.params.indices && slot.params[idx] != nv) { slot.params[idx] = nv; vm()?.setKxParam(slot.pgm, idx, nv) }
            skinView?.invalidate()
        }
    }
    private fun ref(p: SkinParam): Pair<com.taocrypt.micmask.kx.KxSlot, Int>? {
        val r = rack() ?: return null
        return when (p) {
            is SkinParam.Slot -> r.slot(p.pgm)?.let { it to p.idx }
            is SkinParam.Main -> com.taocrypt.micmask.kx.KxPins.resolve(r, pins()).getOrNull(p.n)?.let { it.slot to it.idx }
        }
    }
    // ———— test10: pinned params on the home (compact) knobs ————
    private fun rackId() = vm()?.state?.value?.kxCur.orEmpty()
    private var pinsRack = "\u0000"; private var pinsCache: Array<Pair<Int, Int>?> = arrayOfNulls(4)
    private fun pins(): Array<Pair<Int, Int>?> { val id = rackId(); if (id != pinsRack) { pinsRack = id; pinsCache = com.taocrypt.micmask.kx.KxPins.get(prefs, id) }; return pinsCache }
    private fun savePins(p: Array<Pair<Int, Int>?>) { pinsCache = p; com.taocrypt.micmask.kx.KxPins.put(prefs, pinsRack, p); skinView?.invalidate() }
    /** Expanded page: which home knob a param is being picked for (-1 = none; entered by long-pressing a knob on the home view) */
    private var pinTarget = -1
    /** Expanded page: the param whose "Pin" menu is showing ("pgm:idx") */
    private var pinMenu: String? = null
    private fun toast(t: String) = runCatching { android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show() }
    private fun pinName(r: KxRack, pg: Int, ix: Int): String = r.slot(pg)?.let { s -> s.paramDefs.getOrNull(ix)?.let { KxUi.label(it.name) { t, a -> tr(t, *a) } + "（" + s.name + "）" } } ?: "?"
    private fun pinTo(pos: Int, pg: Int, ix: Int) {
        val p = pins().copyOf()
        for (i in p.indices) if (p[i]?.first == pg && p[i]?.second == ix) p[i] = null
        p[pos] = pg to ix; savePins(p); pinMenu = null; pinTarget = -1
        toast(tr("已固定到首页第 {0} 个旋钮", pos + 1))
    }

    private fun db01(x: Float): Float = if (x <= 1e-6f) 0f else ((20 * log10(x) + 60) / 60).coerceIn(0f, 1f)

    private val host = object : SkinView.Host {
        override fun param(p: SkinParam): SkinView.PV? = ref(p)?.let { (s, i) -> pv(s, i) }
        /** Long press on a home knob → open the expanded page with a 'pick a param for knob N' hint on top; long-press any param to replace it; the hint also allows unpinning */
        override fun longPressParam(p: SkinParam): Boolean {
            if (p !is SkinParam.Main || p.n !in 0 until com.taocrypt.micmask.kx.KxPins.N || rack() == null) return false
            pinTarget = p.n; pinMenu = null; query = ""; searchOpen = false
            setMode(RACK); skinView?.invalidate()
            return true
        }
        override fun longPressRow(row: SkinView.Row): Boolean {
            val k = (row as? SkinView.Row.Param)?.key ?: return false
            val (pg, ix) = k.split(':').let { (it[0].toIntOrNull() ?: return false) to (it[1].toIntOrNull() ?: return false) }
            if (pinTarget >= 0) { pinTo(pinTarget, pg, ix); return true }
            pinMenu = if (pinMenu == k) null else k
            skinView?.invalidate(); return true
        }
        override fun actionOn(a: String): Boolean? = when (a) { "kx.on" -> vm()?.state?.value?.kxOn == true; "mixer.lock" -> locked; else -> null }
        override fun act(a: String) {
            val vm = vm()
            when (a) {
                "kx.on" -> if (vm == null || vm.state.value.kxCur.isEmpty()) openApp() else vm.setKxOn(!vm.state.value.kxOn)
                "kx.next" -> vm?.stepKx(1)
                "kx.prev" -> vm?.stepKx(-1)
                "mixer.collapse" -> { setFocusable(false); setMode(BALL) }
                "mixer.expand" -> setMode(COMPACT)
                "mixer.rack" -> setMode(if (mode == RACK) COMPACT else RACK)
                "mixer.lock" -> { locked = !locked; prefs.edit().putBoolean("km_lock", locked).apply() }
                "mixer.app" -> openApp()
            }
            h.postDelayed({ skinView?.invalidate() }, 150)
        }
        override fun meter(m: String): Float = when (m) {
            "in" -> db01(meterIn); "out" -> db01(meterOut); "kx.load" -> ((if (shownLoad >= 0f) shownLoad else loadPct) / 100f).coerceIn(0f, 1f)
            "kx.gain" -> vm()?.state?.value?.kxGainDb?.takeIf { !it.isNaN() }?.let { ((it + 24f) / 48f).coerceIn(0f, 1f) } ?: 0f
            else -> 0f
        }
        override fun text(v: String, p: SkinParam?): String {
            val st = vm()?.state?.value
            return when (v) {
                "rack.name" -> st?.kxRacks?.firstOrNull { it.id == st.kxCur }?.name ?: tr("未导入机架")
                "param.name" -> p?.let { ref(it) }?.let { (s, i) -> s.paramDefs.getOrNull(i)?.name?.let { n -> KxUi.label(n) { t, a -> tr(t, *a) } } }.orEmpty()
                "param.value" -> p?.let { param(it) }?.text.orEmpty()
                "kx.gain" -> st?.kxGainDb?.takeIf { !it.isNaN() }?.let { tr("估计增益 {0} dB", fmtDb(it)) }.orEmpty()
                "kx.state" -> when {
                    st == null -> tr("打开 App 后可用")
                    st.kxCur.isEmpty() -> tr("先在声卡页导入 .kx")
                    st.kxGainHigh -> "⚠ " + tr("增益过高（估计 {0} dB）", fmtDb(st.kxGainDb))
                    !st.kxOn -> tr("已关闭")
                    !MicInjector.liveOn || !(st.liveMode == 2 || (st.liveMode == 0 && st.aiPostFx == AiPostFx.CARD)) -> tr("声卡模式下生效")
                    shownBypass || (st.fxAutoOff and com.taocrypt.micmask.inject.OverrunGuard.BIT_KX != 0) -> "⚠ " + tr("处理超时，已自动旁路（关掉总开关再打开可重试）")
                    else -> listOf(loadText(), latencyText()).filter { it.isNotEmpty() }.joinToString(" · ").let { tr("运行中") + if (it.isEmpty()) "" else " · $it" }
                }
                "kx.latency" -> latencyText()
                "kx.load" -> loadText()
                else -> ""
            }
        }
        override fun builtinText(t: String): String = when (t) {
            "@lock" -> if (locked) tr("已锁定") else tr("锁定位置")
            "@rack" -> "☰"
            "@collapse" -> "–"
            "@compact" -> tr("收起")
            "@app" -> tr("打开 App")
            else -> t
        }
        override fun rows(): List<SkinView.Row> {
            val r = rack() ?: return listOf(SkinView.Row.Title(tr("先在声卡页导入 .kx"), "", null, null))
            val out = ArrayList<SkinView.Row>()
            val fs = foldSet()
            val q = query.trim()
            // Search + sort (shares KxSort.view / KxSearch.matches with the sound card page's "Plugins" page)
            val shown = com.taocrypt.micmask.kx.KxSort.view(r.slots, q, sortMode(), com.taocrypt.micmask.kx.KxSort.collator(), { it.name }) { s, k -> com.taocrypt.micmask.kx.KxSearch.matches(s, k) { t -> tr(t) } }
            val pn = pins()
            if (pinTarget >= 0) {
                val cur = com.taocrypt.micmask.kx.KxPins.resolve(r, pn).getOrNull(pinTarget)
                out += SkinView.Row.Title(tr("为首页第 {0} 个旋钮选参数", pinTarget + 1), tr("长按下面任一参数") + (cur?.let { " · " + tr("当前：{0}", pinName(r, it.slot.pgm, it.idx)) } ?: ""), null, null, key = "pin-target")
                out += SkinView.Row.Actions(listOf(
                    SkinView.Act(tr("取消固定"), pn.getOrNull(pinTarget) != null) { val p = pn.copyOf(); p[pinTarget] = null; savePins(p); toast(tr("已取消固定（该位置自动选参数）")); pinTarget = -1; skinView?.invalidate() },
                    SkinView.Act(tr("完成"), true) { pinTarget = -1; skinView?.invalidate() },
                ))
            }
            // Top row: "Collapse all" / "Expand all" (merged into one toggle button: shows "Collapse all" when all are expanded, otherwise "Expand all") / restore the whole set to imported values
            val foldable = r.slots.filter { sl -> sl.paramDefs.any { it.name != "保留" && it.max > it.min } }.map { it.pgm }
            val collapseNext = com.taocrypt.micmask.kx.KxSort.foldAllNext(foldable, fs)
            out += SkinView.Row.Actions(listOf(
                SkinView.Act(if (collapseNext) tr("全部折叠") else tr("全部展开"), q.isEmpty() && foldable.isNotEmpty()) {
                    if (collapseNext) { fs.clear(); fs.addAll(foldable) } else fs.clear(); saveFold(); skinView?.invalidate() },
                SkinView.Act(tr("整套恢复导入值"), r.slots.any { !it.isImported() }) { vm()?.restoreKx(null, false); skinView?.invalidate() },
            ))
            if (shown.isEmpty()) out += SkinView.Row.Title(tr("没有匹配「{0}」的插件", q), "", null, null)
            for (s in shown) {
                val kind = when (KxUi.tailKind(s)) { KxUi.TAIL_REVERB -> tr("混响"); KxUi.TAIL_ECHO -> tr("回声"); else -> "" }
                val sub = listOf(kind, when (s.status) { KxRack.APPROX -> tr("近似"); KxRack.SKIP -> tr("跳过"); else -> "" }).filter { it.isNotEmpty() }.joinToString(" · ")
                // Plugins matched by the search expand automatically (the remembered collapse state is not changed)
                val isFolded = q.isEmpty() && s.pgm in fs
                val hasParams = s.paramDefs.any { it.name != "保留" && it.max > it.min }
                // Compute the target value only once: setKxMode changes the same slot.mode asynchronously on the kx-ui thread; the old code negated s.mode again after the click,
                // so if the background finished first, the UI state flipped back to 'running' and the next click became 'bypass → bypass' with no command sent (looked like bypass didn't work).
                out += SkinView.Row.Title(s.name, sub, if (s.status == KxRack.SKIP) null else s.mode == 0,
                    if (s.status == KxRack.SKIP) null else ({ val m = if (s.mode == 0) 1 else 0; s.mode = m; vm()?.setKxMode(s.pgm, m); skinView?.invalidate() }),
                    folded = if (hasParams && q.isEmpty()) isFolded else null,
                    fold = if (hasParams && q.isEmpty()) ({ if (!fs.remove(s.pgm)) fs += s.pgm; saveFold(); skinView?.invalidate() }) else null,
                    restore = if (hasParams && s.status != KxRack.SKIP) ({ restoreOpen = if (restoreOpen == s.pgm) -1 else s.pgm; skinView?.invalidate() }) else null,
                    key = s.pgm.toString())
                if (restoreOpen == s.pgm) out += SkinView.Row.Actions(listOf(
                    SkinView.Act(tr("恢复导入值"), !s.isImported()) { vm()?.restoreKx(s.pgm, false); restoreOpen = -1; skinView?.invalidate() },
                    SkinView.Act(if (s.defaults == null) tr("无插件默认值") else tr("恢复插件默认值"), s.defaults != null && !s.isDefault()) { vm()?.restoreKx(s.pgm, true); restoreOpen = -1; skinView?.invalidate() },
                ))
                if (!isFolded) s.paramDefs.forEachIndexed { i, p -> if (p.name != "保留" && p.max > p.min) pv(s, i)?.let { v ->
                    val key = "${s.pgm}:$i"
                    val at = com.taocrypt.micmask.kx.KxPins.indexOf(pn, s.pgm, i)
                    out += SkinView.Row.Param(v, if (com.taocrypt.micmask.kx.KxPins.pinnable(s, i)) key else null, at)
                    if (pinMenu == key) out += pinMenuRows(r, pn, s.pgm, i, at)
                } }
            }
            return out
        }
        /** Menu after long-pressing a param: pinned → unpin; free slot → pin to home (first free one); full → choose which one to replace */
        private fun pinMenuRows(r: KxRack, pn: Array<Pair<Int, Int>?>, pg: Int, ix: Int, at: Int): List<SkinView.Row> {
            val close = SkinView.Act(tr("取消"), true) { pinMenu = null; skinView?.invalidate() }
            if (at >= 0) return listOf(SkinView.Row.Actions(listOf(
                SkinView.Act(tr("取消固定"), true) { val p = pn.copyOf(); p[at] = null; savePins(p); pinMenu = null; toast(tr("已取消固定（该位置自动选参数）")) }, close)))
            val free = com.taocrypt.micmask.kx.KxPins.firstFree(pn)
            if (free >= 0) return listOf(SkinView.Row.Actions(listOf(SkinView.Act(tr("固定到首页"), true) { pinTo(free, pg, ix) }, close)))
            val names = (0 until com.taocrypt.micmask.kx.KxPins.N).joinToString(" · ") { i -> "${i + 1} " + pn[i]!!.let { pinName(r, it.first, it.second) } }
            return listOf(SkinView.Row.Title(tr("首页已固定满 4 个，选择替换哪一个"), names, null, null, key = "pin-full"),
                SkinView.Row.Actions((0 until com.taocrypt.micmask.kx.KxPins.N).map { i -> SkinView.Act(tr("替换 {0}", i + 1), true) { pinTo(i, pg, ix) } } + close))
        }
        private var dx0 = 0f; private var dy0 = 0f; private var x0 = 0; private var y0 = 0
        override fun drag(phase: Int, rawX: Float, rawY: Float) {
            if (locked) return
            when (phase) {
                0 -> { dx0 = rawX; dy0 = rawY; x0 = lp.x; y0 = lp.y }
                1 -> move(x0 + (rawX - dx0).toInt(), y0 + (rawY - dy0).toInt())
                else -> { clamp(); savePos() }
            }
        }
    }
    /** Load: average over a window of about 1 s (peak) */
    private fun loadText(): String {
        if (shownLoad < 0f) return ""
        return if (shownPeak >= 0f) tr("负载 {0}%（峰 {1}%）", shownLoad.toInt(), shownPeak.toInt()) else tr("负载 {0}%", shownLoad.toInt())
    }
    /**
     * End-to-end processing latency: capture block (10 ms, configured) + mic backlog (measured) + AI block (approx.) + kX stage (0 ms) + output buffer (measured) + capture hardware (about 10 ms).
     * Prefixed with 'approx.' when it includes estimates. Returns empty when an old injector process lacks this data.
     */
    private fun latencyText(): String {
        val l = shownLat ?: return ""
        if (l.any { it.isNaN() } || l[0] < 0f) return ""
        val total = l[0] + maxOf(0f, l[1]) + maxOf(0f, l[2]) + maxOf(0f, l[3]) + maxOf(0f, l[4])
        val est = l[2] > 0f || l[4] > 0f
        return tr("延迟 {0}{1} ms", if (est) tr("约 ") else "", total.toInt())
    }
    private fun fmtDb(v: Float) = (if (v >= 0) "+" else "") + String.format(java.util.Locale.ROOT, "%.1f", v)

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }
}
