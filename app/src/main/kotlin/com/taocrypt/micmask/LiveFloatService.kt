package com.taocrypt.micmask

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.ui2.cardPresets
import com.taocrypt.micmask.ui2.pitchPresets
import kotlin.math.abs

/**
 * Live voice-changing floating window: collapsed it is a small ball (color = running state, text = current mode), expanded it is a panel:
 * performance (CPU / temperature / memory / process / underruns) · three-mode switch · presets of the current mode · start / stop · ear monitor; tap the ball to expand / collapse, double-tap to open the app, long-press to close the window.
 * Operations go through MainViewModel.current (works while the app process is alive; when the Activity has been reclaimed it prompts to open the app).
 */
class LiveFloatService : Service() {
    companion object {
        private const val CH = "micmask_live_float"; private const val NID = 0xA772
        @Volatile var running = false; private set
        fun toggle(ctx: Context, on: Boolean) {
            val i = Intent(ctx, LiveFloatService::class.java).setAction(if (on) "show" else "hide")
            runCatching { ctx.startService(i) }.onFailure { L.w("LiveFloatService: ${it.message}") }
        }
        private val MODES get() = listOf("AI", tr("普通"), tr("声卡"))
        private const val ACCENT = 0xFF3482FF.toInt()
        private val FAV = "★"
        private const val RING_OFF = 0x66FFFFFF
        val LOOK_KEYS = setOf("lf_ball_dp", "lf_ball_alpha", "lf_panel_scale", "lf_panel_alpha", "lf_autohide", "lf_panel_w", "lf_panel_h")
        private const val RING_BUSY = 0xFFFF9F0A.toInt()
        /** The microphone is off (ring, badge and buttons) */
        private const val MUTE_RED = 0xFFE5484D.toInt()
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private lateinit var lp: WindowManager.LayoutParams
    private var expanded = false
    private lateinit var ball: android.widget.FrameLayout
    private lateinit var ring: GradientDrawable
    private var muteBadge: TextView? = null
    private var dockRight = false
    private var homeY = 0
    /** Appearance (adjustable on the settings page): ball diameter in dp, ball opacity, control window scale, control window opacity */
    private var ballDp = 45; private var ballAlpha = 0.9f; private var ps = 0.85f; private var panelAlpha = 1f
    private fun sdp(v: Int) = (v * ps * resources.displayMetrics.density).toInt()
    private val prefL = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k != null && k in LOOK_KEYS) h.post { if (root != null) { val ex = expanded; remove(); add(); running = true; if (ex) setExpanded(true) } }
    }
    private lateinit var panel: LinearLayout
    private lateinit var stat: TextView
    private lateinit var modeRow: LinearLayout
    /** Touch pad (basic mode): shown by the "Pad" chip */
    private lateinit var padView: View
    private var padOn = false
    private lateinit var presetRow: LinearLayout
    /** Basic mode: the contacts, each with a voice of their own */
    private lateinit var contactRow: LinearLayout
    /** after-211: when "Post" is on in AI mode, list the matching Basic Voice / Sound Card presets under the voice */
    private lateinit var postRow: LinearLayout
    private lateinit var postWrap: LinearLayout
    private var lastPostKey = ""
    /** Basic mode (no Shizuku) record-and-play button: hold to record, release to convert and play through the speaker, swipe up to cancel */
    private lateinit var recBtn: TextView
    private lateinit var playBtn: TextView
    private lateinit var recRow: LinearLayout
    private lateinit var talkBtn: TextView
    private lateinit var sfxRow: LinearLayout
    /** The "Sound pack" subtitle and spacing: when all sound packs are off (and no sound is playing) it is hidden together with sfxRow, leaving no blank space (2.1.1-alpha.27) */
    private val sfxHead = ArrayList<View>()
    private var lastSfxKey = ""
    /** What the mode row looked like when last built (it used to be rebuilt every second) */
    private var lastModeKey = ""
    private var lastPresetKey = ""
    private var lastStatT = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // No intent = Android restarted the service after killing the app. The user hasn't opened it, so no bubble appears by itself; opening the app brings it back (lf_on is kept)
        if (intent == null) {
            L.note(applicationContext, "Floating window service restarted by Android, ignored (flags=$flags startId=$startId)")
            stopSelf(); return START_NOT_STICKY
        }
        I18n.init(applicationContext)
        if (intent.action == "hide") { Prefs.main(applicationContext).edit().putBoolean("lf_on", false).apply(); remove(); stopSelf(); return START_NOT_STICKY }
        // No separate notification: while the floating window is visible the process itself counts as foreground-perceptible; during voice changing the LiveService persistent notification provides "Open floating window"
        runCatching { getSystemService(NotificationManager::class.java).deleteNotificationChannel(CH) }
        if (root == null) {
            if (!FloatingPlayService.canDraw(this)) { stopSelf(); return START_NOT_STICKY }
            add()
        }
        running = true
        LiveService.refresh(applicationContext)
        return START_NOT_STICKY
    }

    override fun onDestroy() { Prefs.main(applicationContext).unregisterOnSharedPreferenceChangeListener(prefL); remove(); running = false; super.onDestroy() }

    private fun foreground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, tr("变声悬浮窗"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val hide = PendingIntent.getService(this, 2, Intent(this, LiveFloatService::class.java).setAction("hide"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("变声悬浮窗")).setContentText(tr("点小球展开：切换模式、预设、看性能"))
            .addAction(Notification.Action.Builder(null, tr("关闭悬浮窗"), hide).build()).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(NID, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val R1 = 6
    private val R2 = 16
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun add() {
        wm = getSystemService(WindowManager::class.java)
        val p = Prefs.main(applicationContext)
        lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // SPLIT_TOUCH: while a button is held in another app (e.g. long-press to record in WeChat), a second finger can still tap the floating window
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = p.getInt("lf_x", dp(8)); y = p.getInt("lf_y", dp(200)) }

        dockRight = p.getBoolean("lf_right", false); homeY = lp.y
        ballDp = p.getInt("lf_ball_dp", 45).coerceIn(32, 80); ballAlpha = p.getFloat("lf_ball_alpha", 0.9f).coerceIn(0.2f, 1f)
        ps = p.getFloat("lf_panel_scale", 0.85f).coerceIn(0.7f, 1.5f); panelAlpha = p.getFloat("lf_panel_alpha", 1f).coerceIn(0.3f, 1f)
        lastSfxKey = ""; lastPresetKey = ""; lastModeKey = ""; 
        p.unregisterOnSharedPreferenceChangeListener(prefL); p.registerOnSharedPreferenceChangeListener(prefL)
        // Ball = app icon + status color ring (gray = not started, blue = voice changing, orange = AI still outputting)
        ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x00000000); setStroke(dp(3), RING_OFF) }
        ball = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ballDp), dp(ballDp)); alpha = ballAlpha
            background = ring; setPadding(dp(3), dp(3), dp(3), dp(3)); elevation = dp(6).toFloat()
            addView(android.widget.ImageView(this@LiveFloatService).apply {
                setImageResource(R.drawable.float_logo); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // Badge "muted", also visible while the window is folded to a bubble
            val badge = TextView(this@LiveFloatService).apply {
                text = tr("静音"); setTextColor(Color.WHITE); textSize = 8f; typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false
                gravity = Gravity.CENTER; background = round(MUTE_RED, 6); setPadding(dp(3), dp(1), dp(3), dp(1)); visibility = View.GONE
            }
            muteBadge = badge
            addView(badge, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        stat = TextView(this).apply { setTextColor(0xFFAAAAAA.toInt()); textSize = 10f * ps; typeface = Typeface.MONOSPACE; text = tr("读取中…") }
        modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        contactRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, sdp(8), 0, 0) }
        postRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lastPostKey = ""
        postWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(space(6))
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(postRow) })
        }
        recBtn = recButton()
        playBtn = playButton()
        talkBtn = talkButton().apply { visibility = View.GONE }
        padView = touchPad().apply { visibility = if (padOn) View.VISIBLE else View.GONE }
        recRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
            addView(recBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = sdp(8) })
            addView(playBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(8); marginStart = sdp(6) })
        }
        sfxRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Bottom bar: performance info at bottom left (can wrap, fills the remaining width), scaling tools A− / A+ / ⤡ at bottom right
        // The start / stop button was removed: tap the running mode button to stop; "Open app" and "Close" became double-tap / long-press on the ball
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.END or Gravity.BOTTOM
            addView(scaleBtn("A−", -0.05f)); addView(scaleBtn("A+", 0.05f)); addView(resizeHandle())
        }
        val bottomWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.CENTER_VERTICAL
            addView(stat, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        relayBottom = null
        val pw = panelW(); val ph = panelH()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // after-211: the mode row can scroll horizontally (buttons are no longer squeezed flat when the window is dragged narrow); default width / double-tap restore still follow the full row of button widths (fitDefaultWidth)
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true
                (modeRow.parent as? ViewGroup)?.removeView(modeRow); addView(modeRow) })
            addView(padView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sdp(120)).apply { topMargin = sdp(8) })
            addView(recRow)
            addView(talkBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(8) })
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(contactRow) })
            addView(space(8)); addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(presetRow) })
            addView(postWrap)
            sfxHead.clear()
            listOf(space(8), TextView(this@LiveFloatService).apply { text = tr("音效包"); setTextColor(0xFF999999.toInt()); textSize = 11f * ps }, space(2))
                .forEach { v -> sfxHead += v; addView(v) }
            addView(sfxRow)
        }
        bodyScroll = android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(body) }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = round(0xE61C1C1E.toInt(), 10); setPadding(sdp(12), sdp(10), sdp(12), sdp(10)); alpha = panelAlpha
            layoutParams = LinearLayout.LayoutParams(pw, ph).apply { topMargin = dp(6) }
            addView(bodyScroll, scrollLp(ph))
            addView(space(8)); addView(bottomWrap)
        }
        root = LinearLayout(this).apply {
            layoutDirection = if (I18n.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            orientation = LinearLayout.VERTICAL; gravity = if (dockRight) Gravity.END else Gravity.START; addView(ball); addView(panel)
        }
        attachDrag(ball)
        wm.addView(root, lp)
        OverlayShy.listen(shyL); OverlayShy.apply(wm, root, lp)
        peeked = false
        root?.post { place(false) }
        tick(); scheduleHide()
    }

    /** after-211: the default width (never dragged manually / after double-tap restore) must fit the whole row of mode buttons (with "Post" added, 268dp is not enough and the last one got squeezed flat) */
    private fun fitDefaultWidth() {
        if (resizing || Prefs.main(applicationContext).getInt("lf_panel_w", 0) > 0) return
        val p = panel.layoutParams as? LinearLayout.LayoutParams ?: return
        modeRow.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val want = minOf(maxOf(dp(268), modeRow.measuredWidth + panel.paddingLeft + panel.paddingRight), screen().first - dp(8))
        val base = minOf(dp(268), screen().first - dp(8))
        val target = maxOf(base, want)
        if (p.width != target) { p.width = target; panel.layoutParams = p; root?.post { place(true) } }
    }

    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, sdp(h)) }

    /** Dragging "⤡" to scale: the bottom bar is not re-laid out meanwhile; relayBottom runs once after release */
    private var resizing = false
    private var relayBottom: (() -> Unit)? = null
    /** Bottom-right scale handle: after a long press, drag to scale the control window, release to save */
    private var bodyScroll: android.widget.ScrollView? = null
    /** Control window width and height (px): width defaults to 268dp, height 0 = follows the content */
    private fun panelW() = Prefs.main(applicationContext).getInt("lf_panel_w", 268).let { minOf(dp(it), screen().first - dp(8)) }
    /**
     * Height never set by hand (fits its content): above 78% of the screen it is capped and the rest scrolls inside the panel,
     * so the lower buttons no longer end up off the screen. Checked on opening and after turning the phone.
     */
    private fun capAutoHeight() {
        if (!::panel.isInitialized || Prefs.main(applicationContext).getInt("lf_panel_h", 0) > 0) return
        val l = panel.layoutParams as? LinearLayout.LayoutParams ?: return
        // Back to fitting the content first, then measure: with less content or after turning back it wouldn't stay at the old cap otherwise
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        if (l.height != wrap) { l.height = wrap; panel.layoutParams = l; bodyScroll?.layoutParams = scrollLp(wrap) }
        panel.post {
            val maxH = (screen().second * 0.78f).toInt()
            if (maxH > 0 && panel.height > maxH) { l.height = maxH; panel.layoutParams = l; bodyScroll?.layoutParams = scrollLp(maxH) }
            place(false)
        }
    }

    private fun panelH() = Prefs.main(applicationContext).getInt("lf_panel_h", 0).let { if (it <= 0) ViewGroup.LayoutParams.WRAP_CONTENT else minOf(dp(it), screen().second - dp(80)) }
    private fun scrollLp(ph: Int) = if (ph == ViewGroup.LayoutParams.WRAP_CONTENT) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(-1, 0, 1f)

    private var scaleToast: android.widget.Toast? = null
    /** Content scale: text / buttons grow and shrink together (0.7-1.5), the config is written and the window is rebuilt automatically while staying expanded */
    private fun scaleBtn(t: String, step: Float) = TextView(this).apply {
        // Pure text icons with no button background: saves space, on the same row as the bottom bar's "Start / Stop" tucked into the bottom right
        text = t; setTextColor(0xCCFFFFFF.toInt()); textSize = 13f * ps; gravity = Gravity.CENTER; includeFontPadding = false
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(sdp(5), sdp(6), sdp(5), sdp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener {
            // 5% each time, briefly show the current ratio on tap
            val n = (Math.round((ps + step) * 20) / 20f).coerceIn(0.7f, 1.5f)
            if (n != ps) Prefs.main(applicationContext).edit().putFloat("lf_panel_scale", n).apply()
            scaleToast?.cancel()
            scaleToast = android.widget.Toast.makeText(applicationContext,
                tr("内容缩放 {0}%", Math.round(n * 100)) + (if (n == ps) (if (step > 0) tr("（已最大）") else tr("（已最小）")) else ""), android.widget.Toast.LENGTH_SHORT).also { it.show() }
        }
    }

    /** After a long press on "⤡", drag: horizontal changes width, vertical changes height, aspect ratio is free; double-tap restores the default */
    private fun resizeHandle() = object : View(this) {
        // Self-drawn two-way diagonal arrow: the baseline / size of "⤡" in the font does not match A−/A+ and never lines up; here it is drawn centered on the height of an A
        val tp = android.graphics.Paint().apply { textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 13f * ps, resources.displayMetrics) }
        val fm = tp.fontMetrics
        val capH = android.graphics.Rect().also { tp.getTextBounds("A", 0, 1, it) }.height().toFloat()
        val padV = sdp(6); val padH = sdp(5)
        val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt(); style = android.graphics.Paint.Style.STROKE
            strokeWidth = capH * 0.13f; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        override fun onMeasure(wms: Int, hms: Int) {
            setMeasuredDimension((capH + padH * 2).toInt(), (fm.descent - fm.ascent + padV * 2).toInt())
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val cy = padV - fm.ascent - capH / 2; val cx = width / 2f; val r = capH / 2
            val a = r * 0.55f
            c.drawLine(cx - r, cy - r, cx + r, cy + r, pen)
            c.drawLine(cx - r, cy - r, cx - r + a, cy - r, pen); c.drawLine(cx - r, cy - r, cx - r, cy - r + a, pen)
            c.drawLine(cx + r, cy + r, cx + r - a, cy + r, pen); c.drawLine(cx + r, cy + r, cx + r, cy + r - a, pen)
        }
    }.apply {
        contentDescription = tr("调整窗口大小")
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(2) }
        var armed = false; var sx = 0f; var sy = 0f; var w0 = 0; var h0 = 0; var lastTap = 0L
        setOnClickListener {
            val now = SystemClock.uptimeMillis()
            if (now - lastTap < 350) {
                Prefs.main(applicationContext).edit().remove("lf_panel_w").remove("lf_panel_h").apply()
                // after-211: on restoring defaults the width is recomputed from the full row of mode buttons (including "Post")
                h.post { fitDefaultWidth() }
            }
            lastTap = now
        }
        setOnLongClickListener { armed = true; resizing = true; w0 = panel.width; h0 = panel.height
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); true }
        setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; false }
                MotionEvent.ACTION_MOVE -> if (armed) {
                    val (sw, sh) = screen()
                    val dx = (e.rawX - sx).toInt() * (if (dockRight) -1 else 1)
                    val nw = (w0 + dx).coerceIn(dp(180), sw - dp(8))
                    val nh = (h0 + (e.rawY - sy).toInt()).coerceIn(dp(120), sh - dp(80))
                    val l = panel.layoutParams as LinearLayout.LayoutParams
                    if (l.width != nw || l.height != nh) {
                        l.width = nw; l.height = nh; panel.layoutParams = l
                        bodyScroll?.layoutParams = scrollLp(nh)
                    }
                    true } else false
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (armed) {
                    armed = false; resizing = false; relayBottom?.invoke()
                    val d = resources.displayMetrics.density
                    Prefs.main(applicationContext).edit().putInt("lf_panel_w", (panel.layoutParams.width / d).toInt())
                        .putInt("lf_panel_h", (panel.layoutParams.height / d).toInt()).apply()
                    root?.post { place(true) }
                    true } else false
                else -> false
            }
        }
    }

    /** First-level buttons (mode / start-stop / ear monitor) use small corner radius R1, second-level buttons (presets / sound effects, etc.) use pill radius R2 */
    private fun chip(text: String, bg: Int, r: Int = R2, onLong: (() -> Unit)? = null, onClick: () -> Unit) = TextView(this).apply {
        if (onLong != null) setOnLongClickListener { onLong(); h.postDelayed({ refresh(true) }, 150); true }
        this.text = text; setTextColor(Color.WHITE); textSize = 13f * ps; gravity = Gravity.CENTER
        background = round(bg, r); setPadding(sdp(12), sdp(6), sdp(12), sdp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = sdp(6) }
        setOnClickListener { onClick(); h.postDelayed({ refresh(true) }, 150) }
    }

    private fun attachDrag(v: View) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        // Tap to expand / collapse (executed only after the double-tap timeout); double-tap opens the app; long-press closes the floating window
        var longFired = false; var lastUp = 0L
        val dbl = android.view.ViewConfiguration.getDoubleTapTimeout().toLong()
        val singleRun = Runnable { setExpanded(!expanded) }
        val longRun = Runnable {
            longFired = true
            runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
            h.post { vm()?.setLiveFloat(false) ?: toggle(applicationContext, false) }
        }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { cancelHide(); if (peeked) unpeek(); dockAnim?.cancel(); sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                    longFired = false; h.postDelayed(longRun, android.view.ViewConfiguration.getLongPressTimeout().toLong()); true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!moved && abs(dx) + abs(dy) > dp(6)) { moved = true; h.removeCallbacks(longRun) }
                    if (moved) {
                        // When expanded the whole window moves together without collapsing; clamped on screen by the whole window size
                        val (w, hh) = screen(); val r = root
                        val rw = r?.width?.takeIf { it > 0 } ?: ball.width; val rh = r?.height?.takeIf { it > 0 } ?: ball.height
                        // Only the ball is required to stay on screen, the panel may temporarily extend off screen; after release it snaps to the edge and the whole thing is pulled back on screen
                        val bw = ball.width
                        val minX = if (dockRight) -(rw - bw) else 0; val maxX = if (dockRight) w - rw else w - bw
                        val nx = (ox + dx.toInt()).coerceIn(minX, maxOf(minX, maxX)); val ny = (oy + dy.toInt()).coerceIn(0, maxOf(0, hh - rh))
                        if (nx != lp.x || ny != lp.y) { lp.x = nx; lp.y = ny; r?.let { runCatching { wm.updateViewLayout(it, lp) } } }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    h.removeCallbacks(longRun)
                    if (longFired) { /* long press already closed the floating window */ }
                    else if (!moved) {
                        if (e.action == MotionEvent.ACTION_UP) {
                            val t = e.eventTime
                            if (t - lastUp <= dbl) { h.removeCallbacks(singleRun); lastUp = 0L; openApp() }
                            else { lastUp = t; h.postDelayed(singleRun, dbl) }
                        }
                    }
                    else {
                        // Edge snapping: snap to the nearest left / right edge by the center of the ball
                        val (w, _) = screen()
                        val rw = root?.width?.takeIf { it > 0 } ?: ball.width
                        val cx = lp.x + if (dockRight) rw - ball.width / 2 else ball.width / 2
                        dockRight = cx > w / 2
                        homeY = lp.y
                        root?.gravity = if (dockRight) Gravity.END else Gravity.START
                        Prefs.main(applicationContext).edit().putBoolean("lf_right", dockRight).putInt("lf_y", homeY).apply()
                        root?.post { place(true) }
                    }
                    scheduleHide()
                    true
                }
                else -> false
            }
        }
    }

    // After a few seconds collapsed, half-hide at the screen edge; a touch restores it
    private var peeked = false
    private val hideRun = Runnable { peek() }
    private fun autoHide() = Prefs.main(applicationContext).getBoolean("lf_autohide", true)
    private fun cancelHide() = h.removeCallbacks(hideRun)
    private fun scheduleHide() { cancelHide(); if (!expanded && autoHide()) h.postDelayed(hideRun, 3000) }
    private fun peek() {
        val r = root ?: return
        if (expanded || peeked) return
        peeked = true
        val (w, _) = screen()
        val bw = ball.width
        val tx = if (dockRight) w - bw / 2 else -bw / 2
        dockAnim?.cancel()
        val x0 = lp.x
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> lp.x = (x0 + (tx - x0) * (a.animatedValue as Float)).toInt(); if (root != null) runCatching { wm.updateViewLayout(r, lp) } }
            start()
        }
        ball.animate().alpha(ballAlpha * 0.55f).setDuration(240).start()
    }
    private fun unpeek() {
        peeked = false
        ball.animate().alpha(ballAlpha).setDuration(150).start()
        place(true)
    }

    private fun setExpanded(on: Boolean) {
        expanded = on
        cancelHide(); if (peeked) { peeked = false; ball.alpha = ballAlpha }
        panel.visibility = if (on) View.VISIBLE else View.GONE
        panel.alpha = 0f; if (on) panel.animate().alpha(1f).setDuration(160).start()
        refresh(true)
        root?.post { if (on) capAutoHeight(); place(false) }
        scheduleHide()
    }

    /** Usable screen size (pixels) */
    private fun screen(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { it.width() to it.height() }
        else resources.displayMetrics.let { it.widthPixels to it.heightPixels }

    private var dockAnim: android.animation.ValueAnimator? = null
    /** Edge snapping + clamp inside the screen: when on the right the whole window is right-aligned (the panel expands to the left); if it does not fit when expanded it moves up; when collapsed it returns to the original position */
    private fun place(animate: Boolean) {
        val r = root ?: return
        val (w, hh) = screen()
        val rw = if (r.width > 0) r.width else ball.width
        val rh = if (r.height > 0) r.height else ball.height
        val tx = if (dockRight) maxOf(0, w - rw) else 0
        val ty = (if (expanded) homeY else homeY).coerceIn(0, maxOf(0, hh - rh))
        dockAnim?.cancel()
        if (!animate) { lp.x = tx; lp.y = ty; runCatching { wm.updateViewLayout(r, lp) }; return }
        val x0 = lp.x; val y0 = lp.y
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> val f = a.animatedValue as Float
                lp.x = (x0 + (tx - x0) * f).toInt(); lp.y = (y0 + (ty - y0) * f).toInt()
                if (root != null) runCatching { wm.updateViewLayout(r, lp) } }
            start()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig); root?.post { capAutoHeight(); place(false) }
    }

    // Poll the output state quickly during AI voice changing to color the ring
    private var outVoiced = false
    private var lastClip = false
    private val fast = object : Runnable { override fun run() {
        val st = vm()?.state?.value
        val ai = (st?.liveOn == true) && st.liveMode == 0
        outVoiced = ai && (MicInjector.outState()?.let { it.first in 0..250 } ?: false)
        paintRing(st?.liveOn == true)
        val clip = expanded && (st?.recording == true || st?.clipBusy == true || st?.qqPlaying == true)
        if (clip || clip != lastClip) paintRec(st)
        lastClip = clip
        h.postDelayed(this, if (ai) 120 else if (clip) 200 else 600)
    } }
    private fun paintRing(on: Boolean) {
        val muted = on && vm()?.state?.value.let { it?.micOff == true || it?.liveMuted == true }
        ring.setStroke(dp(3), when { muted -> MUTE_RED; outVoiced -> RING_BUSY; on -> ACCENT; else -> RING_OFF })
        muteBadge?.visibility = if (muted) View.VISIBLE else View.GONE
    }

    private fun vm(): MainViewModel? = MainViewModel.current

    /** Up/down = pitch, left/right = voice size (left bigger), like the basic page's pad; springs back unless Hold is on there */
    private fun touchPad(): View = object : View(this) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1).toFloat() }
        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val hgt = height.toFloat()
            paint.color = 0x22FFFFFF; c.drawRoundRect(0f, 0f, w, hgt, dp(10).toFloat(), dp(10).toFloat(), paint)
            paint.color = 0x55FFFFFF; c.drawLine(w / 2, 0f, w / 2, hgt, paint); c.drawLine(0f, hgt / 2, w, hgt / 2, paint)
            val st = vm()?.state?.value ?: return
            paint.color = ACCENT; c.drawCircle((st.bendFmt / 24f + 0.5f) * w, (0.5f - st.bendPitch / 24f) * hgt, dp(7).toFloat(), paint)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val vm = vm() ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)   // the panel's scroll view must not take the drag
                    vm.setBend((0.5f - (e.y / height).coerceIn(0f, 1f)) * 24f, ((e.x / width).coerceIn(0f, 1f) - 0.5f) * 24f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> vm.releaseBend()
            }
            invalidate(); return true
        }
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private val loop = object : Runnable { override fun run() { refresh(false); h.postDelayed(this, 1000) } }
    private fun tick() { h.post(loop); h.post(fast) }

    private fun refresh(force: Boolean) {
        if (root == null) return
        val vm = vm()
        val st = vm?.state?.value
        val on = st?.liveOn == true
        // Basic mode (no Shizuku, not changing voice): the floating window switches to the record-and-play UI -- modes are only AI / Basic, hold to record, release to convert and play through the speaker
        val speaker = st?.speakerMode == true && !on
        val mode = (st?.liveMode ?: 0).let { if (speaker) minOf(it, 1) else it }
        paintRing(on)
        if (!expanded) return
        // Performance: once per second
        val now = System.currentTimeMillis()
        if (force || now - lastStatT >= 900) { lastStatT = now; stat.text = statText() }
        val later = st?.sendLater == true
        recRow.visibility = if (speaker || later) View.VISIBLE else View.GONE; playBtn.visibility = if (later) View.GONE else View.VISIBLE
        if (speaker || later) paintRec(st)
        talkBtn.visibility = if (on && !later && st?.ptt == true) View.VISIBLE else View.GONE; paintTalk(st)
        if (mode != 1 && padOn) { padOn = false; padView.visibility = View.GONE }
        // Mode buttons: rebuilt only when something they show has changed, not with every performance refresh (once per second), which disturbed the layout
        val shizuku = runCatching { MicInjector.shizukuGranted() }.getOrDefault(false)
        val modeKey = listOf(mode, on, speaker, System.identityHashCode(vm), st != null, st?.liveMonitor, st?.liveAec, st?.liveMuted, st?.ptt, padOn, st?.aiPostFx, shizuku, tr("耳返")).toString()
        if (force || modeKey != lastModeKey) {
            lastModeKey = modeKey
            modeRow.removeAllViews()
            if (speaker) {
                MODES.take(2).forEachIndexed { i, n ->
                    modeRow.addView(chip(n, if (mode == i) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.pickMode(i) })
                }
            } else MODES.forEachIndexed { i, n ->
                // Sound Card depends on Shizuku injection: not shown when not authorized (speaker playback mode)
                if (i == 2 && !shizuku) return@forEachIndexed
                val sel = st != null && mode == i
                modeRow.addView(chip(if (on && sel) "■ $n" else n, if (on && sel) ACCENT else if (sel) 0x553482FF else 0x33FFFFFF, R1) {
                    if (vm == null) openApp() else vm.startMode(i)
                })
            }
            if (!speaker) {
                // Ear monitor (placed after Sound Card): labelled only "ear monitor", the color shows on/off; meant for headphones, a speaker would feed back
                val mon = st?.liveMonitor == true
                modeRow.addView(chip(tr("耳返"), if (mon) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.requestLiveMonitor(!mon, fromFloat = true) })
                // Noise reduction (call recording source, with echo cancellation / noise reduction): toggling during voice changing automatically restarts once
                val aec = st?.liveAec == true
                modeRow.addView(chip(tr("降噪"), if (aec) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.toggleLiveAecAnywhere() })
                // Panic mute: red while on; the target apps get silence
                val muted = st?.liveMuted == true
                modeRow.addView(chip(tr("静音"), if (muted) 0xFFE5484D.toInt() else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.togglePanicMute() })
                modeRow.addView(chip(tr("按住说话"), if (st?.ptt == true) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.setPtt(st?.ptt != true) })
                if (mode == 1) modeRow.addView(chip(tr("触控板"), if (padOn) ACCENT else 0x33FFFFFF, R1) {
                    padOn = !padOn; padView.visibility = if (padOn) View.VISIBLE else View.GONE; refresh(true) })
                // after-211: the "Post" button in AI mode, each tap cycles Post (none) → Basic → Sound Card, taking effect immediately during voice changing
                if (mode == 0) {
                    val pf = st?.aiPostFx ?: 0
                    val name = if (pf == com.taocrypt.micmask.AiPostFx.CARD) tr("声卡") else if (pf == com.taocrypt.micmask.AiPostFx.NORMAL) tr("普通") else tr("后期")
                    modeRow.addView(chip(name, if (pf != 0) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.toggleAiPostFx() })
                }
            }
        }
        fitDefaultWidth()
        // Sound pack. Play / stop only repaints the buttons; the bar is rebuilt when its contents change, so the scroll positions stay
        val sk = "${st?.sounds?.joinToString(",") { it.id + (if (it.info?.fav == true) "*" else "") }}|${st?.packsOff}|${vm != null}|${st?.micOff}|${st?.coverOn}|${st?.coverCount}"
        if (sk != lastSfxKey || sfxRow.childCount == 0) { lastSfxKey = sk; rebuildSfx(vm, st) }
        paintSfx(st)
        // after-211: AI mode + Post (Basic / Sound Card): list another row of presets of the matching mode under the voice, tapping applies them to the AI output immediately
        val pf = if (mode == 0 && st?.speakerMode != true) st?.aiPostFx ?: 0 else 0
        val pm = when (pf) { com.taocrypt.micmask.AiPostFx.NORMAL -> 1; com.taocrypt.micmask.AiPostFx.CARD -> 2; else -> 0 }
        val psel = when (pm) { 2 -> st?.fxCardPreset; 1 -> st?.fxPreset; else -> null }.orEmpty()
        val pkey = "$pm|$psel|${st?.userPresets?.get(pm)?.size}"
        if (force || pkey != lastPostKey) {
            lastPostKey = pkey
            postRow.removeAllViews()
            postWrap.visibility = if (pm == 0 || vm == null || st == null) View.GONE else View.VISIBLE
            if (pm != 0 && vm != null && st != null) {
                postRow.addView(TextView(this).apply { text = if (pm == 2) tr("声卡") else tr("普通"); setTextColor(0xFFBBBBBB.toInt()); textSize = 10.5f * ps
                    setPadding(0, 0, sdp(6), 0); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_VERTICAL } })
                if (pm == 1) {
                    pitchPresets.forEach { p -> postRow.addView(chip((if (p.anon) "🛡 " else "") + tr(p.name), if (p.name == psel) ACCENT else 0x33FFFFFF) { vm.applyBuiltin(p) }) }
                    st.userPresets[1].orEmpty().forEach { p -> postRow.addView(chip("★" + p.name, if (p.name == psel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                } else {
                    cardPresets.forEach { (n, fx) -> postRow.addView(chip(tr(n), if (n == psel) ACCENT else 0x33FFFFFF) { vm.applyFxPreset(2, n, fx) }) }
                    st.userPresets[2].orEmpty().forEach { p -> postRow.addView(chip("★" + p.name, if (p.name == psel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                }
            }
        }
        // Presets: rebuilt only when the mode / selection changes
        val sel = when (mode) { 2 -> st?.fxCardPreset; 1 -> st?.fxPreset; else -> st?.liveVoice }.orEmpty()
        val key = "$mode|$sel|${st?.userPresets?.get(mode)?.size}|${st?.liveVoices?.size}|${if (mode == 1) st?.expr?.encode() + st?.contacts?.joinToString("\n", "|") { it.name } + st?.contact?.seed else ""}"
        if (force || key != lastPresetKey) {
            // Basic mode: after switching voice / preset, reconvert the retained original recording with the new parameters, no need to re-record
            if (lastPresetKey.isNotEmpty() && key != lastPresetKey && st?.speakerMode == true && mode <= 1) vm?.clipReconvertIfStale(mode)
            lastPresetKey = key
            presetRow.removeAllViews(); contactRow.removeAllViews()
            contactRow.visibility = if (mode == 1 && vm != null && !st?.contacts.isNullOrEmpty()) View.VISIBLE else View.GONE
            if (vm == null || st == null) { presetRow.addView(chip(tr("先打开 App"), 0x33FFFFFF) { openApp() }); return }
            when (mode) {
                0 -> st.liveVoices.forEach { v -> presetRow.addView(chip(vm.voiceLabel(v) + if (vm.isCompatVoice(v)) tr("·兼容") else "", if (v == sel) ACCENT else 0x33FFFFFF) { vm.setLiveVoice(v) }) }
                1 -> {
                    contactRow.addView(TextView(this).apply { text = tr("联系人"); setTextColor(0xFFBBBBBB.toInt()); textSize = 10.5f * ps; setPadding(0, 0, sdp(6), 0)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_VERTICAL } })
                    contactRow.addView(chip(tr("不指定"), if (st.contact == null) ACCENT else 0x33FFFFFF) { vm.pickContact(null) })
                    st.contacts.forEach { c -> contactRow.addView(chip(c.name, if (c == st.contact) ACCENT else 0x33FFFFFF) { vm.pickContact(c) }) }
                    pitchPresets.forEach { p -> presetRow.addView(chip((if (p.anon) "🛡 " else "") + tr(p.name), if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.applyBuiltin(p) }) }
                    st.userPresets[1].orEmpty().forEach { p -> presetRow.addView(chip("★" + p.name, if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                    // Emotion quick picks (tap again to turn off); styles and conditions are on the app's pitch page
                    val ex = st.expr
                    com.taocrypt.micmask.inject.Expression.EMOTIONS.forEach { e ->
                        presetRow.addView(chip(e.emoji, if (e.key == ex.emo) ACCENT else 0x33FFFFFF) { vm.setExpr(ex.copy(emo = if (e.key == ex.emo) "" else e.key)) }
                            .apply { contentDescription = tr(e.key) })
                    }
                }
                else -> {
                    cardPresets.forEach { (n, fx) -> presetRow.addView(chip(tr(n), if (n == sel) ACCENT else 0x33FFFFFF) { vm.applyFxPreset(2, n, fx) }) }
                    st.userPresets[2].orEmpty().forEach { p -> presetRow.addView(chip("★" + p.name, if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                }
            }
        }
    }

    /** Buttons of the sound bar: sound, button, name. A favourite is there twice. Play / stop repaints them in place */
    private val sfxChips = ArrayList<Triple<String, TextView, String>>()
    private var sfxStop: View? = null
    /** Horizontal scroll position of every group, kept when the bar is rebuilt */
    private val sfxScrollX = HashMap<String, Int>()
    private val sfxScrolls = HashMap<String, HorizontalScrollView>()

    private fun rebuildSfx(vm: MainViewModel?, st: UiState?) {
        sfxScrolls.forEach { (k, v) -> sfxScrollX[k] = v.scrollX }
        val y = bodyScroll?.scrollY ?: 0
        sfxRow.removeAllViews(); sfxChips.clear(); sfxScrolls.clear(); sfxStop = null; seekRow = null
        if (vm == null || st == null) return
        fun line(c: View) = LinearLayout(this).apply { setPadding(0, sdp(2), 0, sdp(2)); addView(c) }
        val shown = st.sounds.filter { it.pack !in st.packsOff }
        if (st.sounds.isEmpty()) sfxRow.addView(chip(tr("去 App 导入素材"), 0x33FFFFFF) { openApp() })
        // The progress bar of local audio sits in the same row as "stop", so it takes no extra space
        sfxStop = line(chip(tr("■ 停止音效"), MUTE_RED) { vm()?.stopSound() }).also {
            it.gravity = Gravity.CENTER_VERTICAL; it.addView(buildSeekRow(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            it.visibility = View.GONE; sfxRow.addView(it)
        }
        if (st.coverCount > 0) sfxRow.addView(line(chip(if (st.coverOn) tr("■ 结束掩护") else tr("现在掩护"), if (st.coverOn) MUTE_RED else 0x33FFFFFF) { vm()?.coverNow() }))
        if (st.micOff || shown.any { SoundBoard.isSpoken(it.pack) && !SoundBoard.isExpr(it.pack) })
            sfxRow.addView(line(chip(if (st.micOff) tr("🎙 麦克风关：只发常用语") else tr("🎙 麦克风开"), if (st.micOff) MUTE_RED else 0x33FFFFFF) { vm()?.setMicOff(!st.micOff) }))
        // One small title and one row that scrolls sideways per group
        (st.sounds.filter { it.info?.fav == true }.map { FAV to it } + shown.map { it.pack to it }).groupBy({ it.first }, { it.second }).forEach { (pack, list) ->
            val title = if (pack == FAV) tr("收藏") else SoundBoard.packLabel(pack)
            sfxRow.addView(TextView(this).apply { text = "▍$title"; setTextColor(0xFFBBBBBB.toInt()); textSize = 10.5f * ps; setPadding(0, sdp(4), 0, sdp(3)) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            list.forEach { so ->
                val name = SoundBoard.label(so)
                val c = chip(name, 0x33FFFFFF, onLong = { vm()?.playSoundSpeaker(so.id) }) { vm()?.playSound(so.id) }
                sfxChips += Triple(so.id, c, name); row.addView(c)
            }
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
            sfxScrolls[pack] = hs
            sfxRow.addView(hs)
            sfxScrollX[pack]?.let { x -> hs.post { hs.scrollTo(x, 0) } }
        }
        bodyScroll?.let { b -> b.post { b.scrollTo(0, y) } }
    }

    /**
     * Progress bar for local audio, shown only while one plays, to the right of "stop" in the same row; drag to jump.
     * Follows the real position every 250 ms (not while dragging).
     */
    private var seekRow: LinearLayout? = null
    private lateinit var seekBar: SeekBar
    private lateinit var seekTime: TextView
    private var seekDragging = false
    private var seekTickOn = false
    private val seekTick = object : Runnable { override fun run() {
        seekTickOn = false
        val st = vm()?.state?.value
        if (!expanded || seekRow?.visibility != View.VISIBLE || st?.sfxPlaying == null) return
        if (!seekDragging) vm()?.sfxProgress()?.let { r ->
            seekBar.max = maxOf(1, r[1]); seekBar.progress = r[0].coerceIn(0, r[1])
            seekTime.text = "${mmss(r[0])} / ${mmss(r[1])}"
        }
        seekTickOn = true; h.postDelayed(this, 250)
    } }
    private fun mmss(samples: Int): String { val sec = samples / SoundBoard.SR; return "%d:%02d".format(sec / 60, sec % 60) }
    private fun buildSeekRow(): LinearLayout {
        seekTime = TextView(this).apply { setTextColor(0xFFAAAAAA.toInt()); textSize = 10f * ps; typeface = Typeface.MONOSPACE; text = "0:00 / 0:00" }
        seekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            thumbTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x55FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) { if (fromUser) seekTime.text = "${mmss(v)} / ${mmss(sb.max)}" }
                override fun onStartTrackingTouch(sb: SeekBar) { seekDragging = true; cancelHide() }
                override fun onStopTrackingTouch(sb: SeekBar) {
                    seekDragging = false
                    if (sb.max > 1) vm()?.sfxSeekTo(sb.progress.toFloat() / sb.max)
                    scheduleHide()
                }
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            addView(seekBar, LinearLayout.LayoutParams(0, dp(32), 1f)); addView(seekTime)
        }.also { seekRow = it }
    }

    private fun paintSfx(st: UiState?) {
        val playing = st?.sfxPlaying
        sfxChips.forEach { (id, c, name) ->
            val on = id == playing; val t = (if (on) "▶ " else "") + name
            if (c.text.toString() != t) { c.text = t; c.background = round(if (on) ACCENT else 0x33FFFFFF, R2) }
        }
        sfxStop?.visibility = if (playing != null) View.VISIBLE else View.GONE
        // Only local audio has the progress bar, the built-in sounds are short
        val local = playing != null && st?.sounds?.firstOrNull { it.id == playing }?.pack == SoundBoard.PACK_LOCAL
        seekRow?.let { r ->
            if ((r.visibility == View.VISIBLE) != local) {
                r.visibility = if (local) View.VISIBLE else View.GONE
                if (local) { seekBar.progress = 0; seekTime.text = "0:00 / 0:00" }
            }
            if (local && !seekTickOn) { seekTickOn = true; h.post(seekTick) }
        }
        // All sound packs off: the whole bar (title, spacing, content) is hidden until a pack is turned on, a sound plays, or there is a button that must stay in reach
        val hide = st != null && st.sounds.isNotEmpty() && st.sounds.none { it.pack !in st.packsOff || it.info?.fav == true } && playing == null && !st.micOff && st.coverCount == 0
        sfxHead.forEach { it.visibility = if (hide) View.GONE else View.VISIBLE }
        sfxRow.visibility = if (hide) View.GONE else View.VISIBLE
    }

    private fun paintRec(st: UiState?) {
        if (!::recBtn.isInitialized) return
        val rec = st?.recording == true; val busy = st?.clipBusy == true; val playing = st?.qqPlaying == true
        recBtn.text = when {
            st == null -> tr("先打开 App")
            busy -> "${st.clipStage} ${Math.round(st.clipProgress * 100)}%"
            recCancel -> tr("松开取消")
            rec -> (if (st.sendLater) tr("录音中 %d:%02d · 松手发送，上滑取消") else tr("录音中 %d:%02d · 松手转换，上滑取消")).format(st.recElapsedMs / 60000, st.recElapsedMs / 1000 % 60)
            st.sendLater -> tr("按住 说一句（现在听不到你）")
            else -> tr("按住 录一句")
        }
        recBtn.background = round(when { recCancel -> 0xFFE5484D.toInt(); rec -> ACCENT; busy -> 0x22FFFFFF; else -> 0x33FFFFFF }, R2)
        if (::playBtn.isInitialized) {
            val has = st?.qqPendingName != null && !busy && !rec
            playBtn.text = if (playing) "■" else "▶"
            playBtn.alpha = if (has || playing) 1f else 0.35f
            playBtn.background = round(if (playing) ACCENT else 0x33FFFFFF, R2)
        }
    }

    private var recCancel = false
    /** Basic-mode floating window: manually play / stop the latest conversion result */
    private fun playButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(16), sdp(12), sdp(16), sdp(12)); text = "▶"
        setOnClickListener {
            cancelHide()
            val vm = vm(); val st = vm?.state?.value
            when {
                vm == null || st == null -> openApp()
                st.qqPlaying -> vm.stopQqLoop()
                st.clipBusy || st.recording -> {}
                st.qqPendingName == null -> android.widget.Toast.makeText(applicationContext, tr("还没有录音，先按住录一句"), android.widget.Toast.LENGTH_SHORT).show()
                else -> vm.clipPlay(st.liveMode.coerceAtMost(1))
            }
            h.postDelayed({ paintRec(vm()?.state?.value) }, 80); scheduleHide()
        }
    }
    private fun paintTalk(st: UiState?) {
        val held = st?.talking == true
        talkBtn.text = if (held) tr("● 正在说话，松开就停") else tr("按住说话（现在听不到你）"); talkBtn.background = round(if (held) 0xFFE5484D.toInt() else ACCENT, R1)
    }
    /** Hold to talk. A view of its own, not a chip: those are made anew every second, which would let go of the button */
    private fun talkButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(12), sdp(14), sdp(12), sdp(14))
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { cancelHide(); v.parent?.requestDisallowInterceptTouchEvent(true); runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }; vm()?.talk(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { vm()?.talk(false); h.postDelayed({ paintTalk(vm()?.state?.value) }, 350); scheduleHide() }
            }
            paintTalk(vm()?.state?.value); true
        }
    }
    private fun recButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(12), sdp(12), sdp(12), sdp(12))
        var y0 = 0f; var active = false
        setOnTouchListener { v, e ->
            val vm = vm(); val st = vm?.state?.value
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelHide(); active = false; recCancel = false
                    when {
                        vm == null || st == null -> openApp()
                        st.clipBusy -> {}
                        !st.sendLater && !vm.hasMicPermission() -> { android.widget.Toast.makeText(applicationContext, tr("需要麦克风权限才能录音"), android.widget.Toast.LENGTH_SHORT).show(); openApp() }
                        else -> { y0 = e.rawY; active = true; v.parent?.requestDisallowInterceptTouchEvent(true)
                            runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }; vm.clipStart(st.liveMode.coerceAtMost(1)) }
                    }
                    h.postDelayed({ paintRec(vm()?.state?.value) }, 80)
                }
                MotionEvent.ACTION_MOVE -> if (active) { val c = y0 - e.rawY > dp(72); if (c != recCancel) { recCancel = c; paintRec(st) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (active && vm != null) {
                        val cur = st?.liveMode?.coerceAtMost(1) ?: 0
                        if (recCancel || e.actionMasked == MotionEvent.ACTION_CANCEL) vm.clipCancel() else vm.clipStop(cur, autoPlay = false)
                    }
                    active = false; recCancel = false
                    h.postDelayed({ paintRec(vm()?.state?.value) }, 80); scheduleHide()
                }
            }
            true
        }
    }

    private fun statText(): String {
        val am = getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val avail = mi.availMem / (1 shl 20); val total = mi.totalMem / (1 shl 20)
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val ss = if (MicInjector.liveOn) MicInjector.sysStat() else null
        val cpu = ss?.cpu?.takeIf { it >= 0 }?.let { "%.0f%%".format(it) } ?: "—"
        val temp = ss?.temp?.takeIf { it > 0 }?.let { "%.0f℃".format(it) } ?: if (bat > 0) tr("电池%.0f℃").format(bat / 10f) else "—"
        val rss = ss?.rssMb?.takeIf { it > 0 }?.let { "${it}M" } ?: "—"
        // One line: no line breaks inside a segment (non-breaking space), wrapping between segments only when the width is insufficient
        val segs = mutableListOf("CPU $cpu", temp, tr("内存 %.1f/%.1fG").format(avail / 1024f, total / 1024f) + if (mi.lowMemory) " ⚠" else "")
        if (ss != null) { segs += tr("进程 {0}", rss); segs += tr("断流 {0}", ss.underruns) } else segs += tr("未开始变声")
        // Inside each segment, non-breaking spaces + word joiners (U+2060) glue it together, and lines wrap only between segments, avoiding splits such as "pro/cess 624M"
        return (if (ss != null && MicInjector.alarmLine.isNotEmpty()) "⚠ ${MicInjector.alarmText()}\n" else "") + segs.joinToString("  ") { seg -> seg.replace(' ', '\u00A0').toList().joinToString("\u2060") }
    }

    private val shyL: () -> Unit = { if (root != null) OverlayShy.apply(wm, root, lp) }

    private fun remove() {
        vm()?.talk(false)   // the window can close under the finger
        OverlayShy.unlisten(shyL)
        h.removeCallbacksAndMessages(null); seekTickOn = false
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null; running = false
        LiveService.refresh(applicationContext)
    }
}
