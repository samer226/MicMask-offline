package com.taocrypt.micmask

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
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
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.taocrypt.micmask.inject.AccCapMode
import com.taocrypt.micmask.inject.AccCapPath
import com.taocrypt.micmask.inject.AccCapture
import com.taocrypt.micmask.inject.ConsoleMix
import com.taocrypt.micmask.inject.MixMeter
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * test14 (user, 12-24): separate floating window for the mixer (independent of the kX floating panel [KxMixerService]; both can be open).
 * Collapsed it is a square tab on the screen edge (same as kX: only the two corners facing inward are rounded, snaps to the left or right edge after dragging, avoids system bars at top and bottom),
 * distinguished from kX: skin color background (teal by default, changes with the mixer skin since test18, never dark gray) + self-drawn 'three vertical faders' icon (kX is dark gray + horizontal lines), on the right edge by default, position stored separately (cm_ball_side / cm_ball_y).
 * Tap the square to expand, long-press to close; expanded panel: draggable title bar (cm_x / cm_y), two pages:
 *  1. Main: three channel strips voice / SFX·TTS / backing track + send / monitor buses (faders, levels, M mute, double-tap a fader to reset), segment selector above for 'channel / send to Send / send to monitor';
 *  2. Backing track: source (off / capture / import), capture status and method, import list (tap to switch), ⏮ play/pause ⏭, loop mode, progress, volume, alignment fine tuning;
 *  3. SFX (test19): sounds imported in the Sound Pack, card / list views (cm_sfx_view), tap an item to send to mic, tap again to stop, long-press to play on the speaker only (same as the main voice changing floating window), see [ConsoleSfx].
 * All actions go through [MainViewModel.current] (same as the kX floating panel; prompts to open the app when the app process is gone). While the panel is shown and the screen is on, levels are polled every 100 ms.
 * Plain View implementation (no Compose; the floating window needs no lifecycle host).
 */
class ConsoleFloatService : Service() {
    companion object {
        @Volatile var running = false; private set
        fun toggle(ctx: Context, on: Boolean) {
            runCatching { ctx.startService(Intent(ctx, ConsoleFloatService::class.java).setAction(if (on) "show" else "hide")) }.onFailure { L.w("ConsoleFloatService：${it.message}") }
        }
        /** test17: mixer skin changed in the app → the running floating window rereads and redraws */
        fun skinChanged(ctx: Context) {
            if (running) runCatching { ctx.startService(Intent(ctx, ConsoleFloatService::class.java).setAction("skin")) }
        }
        private const val HOT = 0xFFE5533D.toInt()
        private const val OK = 0xFF3DBF6E.toInt()
    }

    /**
     * test17: mixer skin (.mkxs, see [com.taocrypt.micmask.skin.ConsoleSkin]): square background / stroke / icon (different for each built-in skin, all distinct from kX dark gray), accent color, panel background etc.
     * The current skin id is stored in Prefs cm_skin; after switching from the in-app mixer card or the skin button in the panel title bar, [applySkin] rebuilds the panel.
     */
    private var sk = com.taocrypt.micmask.skin.ConsoleSkin.BUILTIN[0]
    private val BALL_COLOR get() = sk.ball
    private val ACCENT get() = sk.accent
    private val PANEL_BG get() = sk.panel
    private val TRACK get() = sk.track
    private val TXT get() = sk.text
    private val SUB get() = sk.sub
    private val ON_ACCENT get() = sk.onAccent
    /** test17: lock (Prefs cm_locked): neither the panel title bar nor the side square can be dragged, long-press on the square does not close either (against accidental touches); controls work as usual */
    private var locked = false
    @Volatile private var lat: FloatArray? = null
    private var latT = 0L

    private val h = Handler(Looper.getMainLooper())
    private val poll = HandlerThread("console-float-poll").apply { start() }
    private val ph = Handler(poll.looper)
    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var root: FrameLayout? = null
    private var ball: BallView? = null
    private var panel: View? = null
    private var expanded = false
    private var page = 0
    /** what the channel strips on the Main page change: 0 channel fader, 1 send to Send, 2 send to monitor */
    private var edit = 0
    private var ballSide = 1
    private var screenOn = true
    @Volatile private var meter: MixMeter? = null
    private val prefs get() = Prefs.main(applicationContext)
    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { screenOn = i?.action != Intent.ACTION_SCREEN_OFF; h.post { applyBgPlaying() } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        I18n.init(applicationContext)
        if (intent.action == "hide") { remove(); stopSelf(); return START_NOT_STICKY }
        if (intent.action == "skin") { if (root != null) applySkin(); return START_NOT_STICKY }
        if (root == null) {
            if (!FloatingPlayService.canDraw(this, "floating mixer")) { stopSelf(); return START_NOT_STICKY }
            add()
        }
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() { remove(); running = false; poll.quitSafely(); super.onDestroy() }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun vm(): MainViewModel? = MainViewModel.current
    private fun st(): UiState? = vm()?.state?.value
    /** test20: backing track capture usage notice (overlay dialog): "I understand" → remember and [onOk]; cancel / back = no switch */
    private fun capNotice(onOk: () -> Unit) {
        runCatching {
            val d = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(AccCapNotice.title()).setMessage(AccCapNotice.text())
                .setNegativeButton(tr("取消"), null)
                .setPositiveButton(tr("我已了解")) { _, _ -> AccCapNotice.ack(this); onOk() }
                .create()
            d.window?.setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            d.show()
        }.onFailure { L.w("Backing track capture usage notice dialog failed to open: ${it.message}"); android.widget.Toast.makeText(this, tr("请先在 App 调音台里切换到「抓取播放」并确认使用须知"), android.widget.Toast.LENGTH_LONG).show() }
    }
    private fun needApp(): Boolean { if (vm() != null) return false; android.widget.Toast.makeText(this, tr("请先打开 MicMask"), android.widget.Toast.LENGTH_SHORT).show(); return true }

    private fun add() {
        wm = getSystemService(WindowManager::class.java)
        lp = WindowManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        page = ConsoleSfx.page(prefs.getInt(ConsoleSfx.PAGE_KEY, 0))
        sk = ConsoleSkins.store(applicationContext).load(prefs.getString("cm_skin", "").orEmpty())
        locked = prefs.getBoolean("cm_locked", false)
        val r = FrameLayout(this); root = r
        val b = BallView(); ball = b
        r.addView(b, FrameLayout.LayoutParams(dp(26f), dp(56f)))
        placeBall()
        wm.addView(r, lp)
        OverlayShy.listen(shyL); OverlayShy.apply(wm, r, lp)
        runCatching { registerReceiver(screenRx, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }) }
        h.post(tick)
    }
    private val shyL: () -> Unit = { if (root != null) OverlayShy.apply(wm, root, lp) }

    private fun remove() {
        OverlayShy.unlisten(shyL)
        h.removeCallbacksAndMessages(null); ph.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenRx) }
        root?.let { runCatching { wm.removeView(it) } }
        root = null; ball = null; panel = null; bgVideo = null; bgLayer = null; releaseBg()
    }

    // ———— side square ————
    private inner class BallView : View(this@ConsoleFloatService) {
        var pressedNow = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val path = android.graphics.Path(); private val rf = RectF()
        init {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var longFired = false
            val longRun = Runnable { longFired = true; runCatching { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }; vm()?.setConsoleFloat(false) ?: toggle(applicationContext, false) }
            val lockedDown = { e: MotionEvent -> sx = e.rawX; sy = e.rawY; moved = false; longFired = false; pressedNow = true; invalidate() }
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> if (locked) lockedDown(e) else { ballAnim?.cancel(); sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false; longFired = false; pressedNow = true; invalidate()
                        h.postDelayed(longRun, android.view.ViewConfiguration.getLongPressTimeout().toLong()) }
                    MotionEvent.ACTION_MOVE -> if (locked) { if (abs(e.rawX - sx) + abs(e.rawY - sy) > dp(6f)) moved = true } else {
                        if (!moved && abs(e.rawX - sx) + abs(e.rawY - sy) > dp(6f)) { moved = true; h.removeCallbacks(longRun) }
                        if (moved) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = clampBallY(oy + (e.rawY - sy).toInt()); update() }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        h.removeCallbacks(longRun); pressedNow = false; invalidate()
                        if (!longFired && !moved && e.actionMasked == MotionEvent.ACTION_UP) expand(true)
                        else if (moved && !locked) snapBall(true)
                    }
                }
                true
            }
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            rf.set(0f, 0f, width.toFloat(), height.toFloat())
            val rad = 12f * d
            val rr = if (ballSide == 0) floatArrayOf(0f, 0f, rad, rad, rad, rad, 0f, 0f) else floatArrayOf(rad, rad, 0f, 0f, 0f, 0f, rad, rad)
            path.reset(); path.addRoundRect(rf, rr, android.graphics.Path.Direction.CW)
            fill.color = BALL_COLOR; c.drawPath(path, fill)
            if (pressedNow) { fill.color = 0x33FFFFFF; c.drawPath(path, fill) }
            line.strokeWidth = 1f * d; line.color = sk.ballStroke; c.drawPath(path, line)
            // self-drawn icon: three vertical faders (vertical lines + small blocks at different heights), distinct from the three horizontal lines of the kX square
            val cx = rf.centerX() + (if (ballSide == 0) 1f else -1f) * d
            line.strokeWidth = 1.6f * d; line.color = sk.ballIcon
            val top = rf.centerY() - 9f * d; val bot = rf.centerY() + 9f * d
            val knob = floatArrayOf(0.3f, 0.7f, 0.45f)
            for (k in 0..2) {
                val x = cx + (k - 1) * 5f * d
                c.drawLine(x, top, x, bot, line)
                val y = top + (bot - top) * knob[k]
                fill.color = sk.ballIcon; c.drawRoundRect(x - 2.2f * d, y - 1.5f * d, x + 2.2f * d, y + 1.5f * d, 1f * d, 1f * d, fill)
            }
        }
    }
    private var ballAnim: android.animation.ValueAnimator? = null
    private fun update() { root?.let { r -> runCatching { wm.updateViewLayout(r, lp) } } }
    private fun screen(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { it.width() to it.height() } else resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    private fun barInsets(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val i = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            return i.top to i.bottom
        }
        return dp(24f) to dp(48f)
    }
    private fun clampBallY(y: Int): Int { val (_, sh) = screen(); val (t, b) = barInsets(); return y.coerceIn(t, maxOf(t, sh - b - dp(56f))) }
    private fun placeBall() {
        ballSide = prefs.getInt("cm_ball_side", 1).coerceIn(0, 1)
        val (sw, _) = screen()
        lp.x = if (ballSide == 0) 0 else sw - dp(26f)
        lp.y = clampBallY(prefs.getInt("cm_ball_y", dp(360f)))
        ball?.invalidate()
    }
    private fun snapBall(anim: Boolean) {
        val (sw, _) = screen(); val w = dp(26f)
        val side = if (lp.x + w / 2 < sw / 2) 0 else 1
        val tx = if (side == 0) 0 else sw - w
        val ty = clampBallY(lp.y)
        if (side != ballSide) { ballSide = side; ball?.invalidate() }
        val save = { prefs.edit().putInt("cm_ball_side", ballSide).putInt("cm_ball_y", lp.y).apply() }
        ballAnim?.cancel()
        if (!anim || tx == lp.x) { lp.x = tx; lp.y = ty; update(); save(); return }
        val x0 = lp.x; val y0 = lp.y
        ballAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { va -> val f = va.animatedValue as Float; lp.x = (x0 + (tx - x0) * f).toInt(); lp.y = (y0 + (ty - y0) * f).toInt(); update() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { save() } })
            start()
        }
    }

    // ———— panel ————
    private fun expand(on: Boolean) {
        val r = root ?: return
        if (on == expanded) return
        expanded = on
        panel?.let { r.removeView(it) }; panel = null
        if (on) {
            ball?.visibility = View.GONE
            val p = buildPanel(); panel = p
            r.addView(p, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            lp.x = prefs.getInt("cm_x", dp(12f)); lp.y = prefs.getInt("cm_y", dp(200f)); update()
            applyBgPlaying()
            r.post { val (sw, sh) = screen(); val nx = lp.x.coerceIn(0, maxOf(0, sw - r.width)); val ny = lp.y.coerceIn(0, maxOf(0, sh - r.height)); if (nx != lp.x || ny != lp.y) { lp.x = nx; lp.y = ny; update() } }
        } else {
            bgVideo = null; bgLayer = null; bgImg?.setPlaying(false)
            ball?.visibility = View.VISIBLE
            placeBall(); update()
        }
    }

    private val refreshers = ArrayList<() -> Unit>()
    private fun tv(text: String, size: Float = 12f, color: Int = TXT, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
        if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private fun chip(text: String, onClick: () -> Unit) = tv(text, 12f).apply {
        gravity = Gravity.CENTER; setPadding(dp(9f), dp(4f), dp(9f), dp(4f)); setOnClickListener { onClick() }
        background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat(); setColor(TRACK) }
    }
    private fun setChipOn(v: TextView, on: Boolean) { (v.background as? GradientDrawable)?.setColor(if (on) ACCENT else TRACK); v.setTextColor(if (on) ON_ACCENT else TXT) }

    // ———— test19: panel background (solid / image / animated image / MP4) ————
    /** decoded background image of the current skin (cached by skin id, not re-decoded on expand / collapse); video background creates a new [SkinVideo] each time the panel is built */
    private var bgImg: com.taocrypt.micmask.skin.SkinImage? = null
    private var bgImgKey = ""
    private var bgVideo: com.taocrypt.micmask.skin.SkinVideo? = null
    private var bgLayer: View? = null
    private fun bgKey() = if (sk.hasBg) "${sk.id}|${sk.bgName}|${sk.bgData!!.size}" else ""
    private fun lowPower() = prefs.getBoolean("skin_lowpower", false)
    private fun isMp4() = sk.bgName?.lowercase()?.endsWith(".mp4") == true
    /** animated backgrounds play only while the panel is expanded and the screen is on; paused when collapsed / screen off (saves power) */
    private fun applyBgPlaying() {
        val on = expanded && screenOn && panel != null
        bgVideo?.setPlaying(on); bgImg?.setPlaying(on)
    }
    private fun releaseBg() { bgImg?.release(); bgImg = null; bgImgKey = "" }
    private fun ensureBgImage() {
        val key = bgKey()
        if (!sk.hasBg || isMp4()) { if (bgImgKey != "") releaseBg(); return }
        if (key == bgImgKey) return
        releaseBg(); bgImgKey = key
        val data = sk.bgData!!; val name = sk.bgName!!; val lp0 = lowPower()
        ph.post {
            val img = com.taocrypt.micmask.skin.SkinImage.decode(data, "img/$name", 30, lp0)
            h.post {
                if (bgImgKey != key) { img?.release(); return@post }
                bgImg = img; img?.onFrame = { bgLayer?.invalidate() }
                bgLayer?.invalidate(); applyBgPlaying()
            }
        }
    }
    /** background layer: image cover-cropped + opacity, then a darkening layer on top (for video only the darkening is drawn, the video is one layer below); not part of panel measurement */
    private inner class ConsoleBgLayer : com.taocrypt.micmask.skin.SkinBgFrame.BgLayer(this@ConsoleFloatService) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        override fun onDraw(c: Canvas) {
            val img = bgImg
            if (img != null && !isMp4() && img.w > 0 && img.h > 0) {
                val r = com.taocrypt.micmask.skin.SkinGeom.fit(width.toFloat(), height.toFloat(), img.w.toFloat(), img.h.toFloat(), "cover")
                dst.set(r[0], r[1], r[2], r[3]); p.alpha = (sk.bgOpacity.coerceIn(0f, 1f) * 255).toInt()
                c.save(); c.clipRect(0f, 0f, width.toFloat(), height.toFloat()); img.draw(c, dst, p); c.restore()
            }
            if (sk.bgDim > 0.001f) c.drawColor(((sk.bgDim.coerceIn(0f, 1f) * 255).toInt() shl 24))
        }
    }

    /** panel = [SkinBgFrame] (base color + background layer + content); panel size is decided by the content only, the background (including MP4) does not stretch the panel */
    private fun buildPanel(): View {
        val content = buildContent()
        val pn = com.taocrypt.micmask.skin.SkinBgFrame(this)
        val rad = dp(sk.radius).toFloat()
        bgVideo = null; bgLayer = null
        if (sk.hasBg) {
            pn.background = GradientDrawable().apply { cornerRadius = rad; setColor(PANEL_BG) }
            pn.outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, rad) } }
            pn.clipToOutline = true
            if (isMp4()) runCatching {
                val f = java.io.File(java.io.File(cacheDir, "console_bg").apply { mkdirs() }, sk.id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".mp4")
                if (!f.isFile || f.length() != sk.bgData!!.size.toLong()) f.writeBytes(sk.bgData!!)
                val v = com.taocrypt.micmask.skin.SkinVideo(this, f, 30, lowPower(), "cover")
                v.alpha = sk.bgOpacity.coerceIn(0f, 1f)
                bgVideo = v; pn.addBg(v)
            }.onFailure { L.w("Mixer video background failed: ${it.message}") }
            val layer = ConsoleBgLayer(); bgLayer = layer; pn.addBg(layer)
            ensureBgImage()
            // with a background the content layer only draws the stroke (base color at the bottom, image in the middle)
            content.background = GradientDrawable().apply { cornerRadius = rad; setColor(0); setStroke(dp(1f), sk.stroke) }
        } else releaseBg()
        // test21: content wrapped in a PopHost; the small popup from long-pressing the Reverb / ducking key is layered over the content (same panel, same Window)
        val host = PopHost(); host.addView(content)
        popLayer?.let { host.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
        pn.addView(host, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return pn
    }

    private fun buildContent(): View {
        refreshers.clear()
        buildPop()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(sk.radius).toFloat(); setColor(PANEL_BG); setStroke(dp(1f), sk.stroke) }
            setPadding(dp(10f), dp(8f), dp(10f), dp(10f))
        }
        // title bar: drag to move the panel; two page segments; collapse
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = tv(tr("调音台"), 14f, TXT, bold = true)
        val pMain = chip(tr("主控")) { setPage(0) }
        val pAcc = chip(tr("伴奏")) { setPage(1) }
        val pSfx = chip(tr("音效")) { setPage(ConsoleSfx.PAGE_SFX) }
        for (c in listOf(pMain, pAcc, pSfx)) c.setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
        val min = chip("—") { expand(false) }
        // test17: lock (against dragging / accidental touches, state persisted) and skin (tap to switch to the next one)
        val lockB = HeadIcon("@lock", tr("锁定位置")) { setLocked(!locked) }
        val skinB = HeadIcon("@skin", tr("切换皮肤")) { nextSkin() }
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(lockB, LinearLayout.LayoutParams(dp(28f), dp(26f)).apply { leftMargin = dp(4f) })
        head.addView(skinB, LinearLayout.LayoutParams(dp(28f), dp(26f)).apply { leftMargin = dp(2f) })
        head.addView(pMain, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6f) })
        head.addView(pAcc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4f) })
        head.addView(pSfx, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4f) })
        head.addView(min, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8f) })
        dragBy(head)
        col.addView(head)
        val status = tv("", 11f, SUB).apply { setPadding(0, dp(4f), 0, dp(4f)) }
        col.addView(status)
        val body = FrameLayout(this)
        val main = mainPage(); val acc = accPage(); val sfx = sfxPage()
        body.addView(main); body.addView(acc); body.addView(sfx)
        col.addView(body, LinearLayout.LayoutParams(dp(292f), ViewGroup.LayoutParams.WRAP_CONTENT))
        val showPage = {
            main.visibility = if (page == 0) View.VISIBLE else View.GONE
            acc.visibility = if (page == 1) View.VISIBLE else View.GONE
            sfx.visibility = if (page == ConsoleSfx.PAGE_SFX) View.VISIBLE else View.GONE
            setChipOn(pMain, page == 0); setChipOn(pAcc, page == 1); setChipOn(pSfx, page == ConsoleSfx.PAGE_SFX)
        }
        pageApply = showPage; showPage()
        refreshers += {
            val s = st(); val mt = meter
            lockB.on = locked; lockB.invalidate()
            status.text = when {
                s == null -> tr("请先打开 MicMask")
                !s.liveOn -> tr("开始变声后生效；设置会保存")
                mt == null -> com.taocrypt.micmask.ConsoleQuick.meterNullText()
                else -> ConsoleQuick.infoLine(s, lat, mt)   // test17: mode · chain latency · backing track delay
            }
        }
        return col
    }
    private var pageApply: () -> Unit = {}
    private fun setLocked(v: Boolean) {
        locked = v; prefs.edit().putBoolean("cm_locked", v).apply()
        android.widget.Toast.makeText(this, if (v) tr("已锁定：面板和侧边方块不能拖动") else tr("已解锁"), android.widget.Toast.LENGTH_SHORT).show()
        refreshNow()
    }
    private fun nextSkin() {
        val all = ConsoleSkins.store(applicationContext).list()
        val i = all.indexOfFirst { it.id == sk.id }
        val n = all[(i + 1).mod(all.size)]
        prefs.edit().putString("cm_skin", if (n.id == com.taocrypt.micmask.skin.ConsoleSkin.DEFAULT_ID) "" else n.id).apply()
        applySkin()
        android.widget.Toast.makeText(this, tr("皮肤：{0}", ConsoleSkins.label(n)), android.widget.Toast.LENGTH_SHORT).show()
    }
    /** reread the current skin and redraw (square + panel); test18: square background / stroke / icon all come from the skin, redrawn immediately even when collapsed */
    private fun applySkin() {
        sk = ConsoleSkins.store(applicationContext).load(prefs.getString("cm_skin", "").orEmpty())
        ball?.let { it.invalidate(); if (!expanded) update() }
        val r = root ?: return
        if (expanded) { panel?.let { r.removeView(it) }; val p = buildPanel(); panel = p; r.addView(p, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)); refreshNow(); applyBgPlaying() }
        else if (!sk.hasBg) releaseBg()
    }

    /** test17: small title bar icon button (lock reuses the kX skin vector icon @lock; @skin = self-drawn palette) */
    private inner class HeadIcon(val name: String, desc: String, val onTap: () -> Unit) : View(this@ConsoleFloatService) {
        var on = false
        private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rf = RectF()
        init { contentDescription = desc; isClickable = true; setOnClickListener { onTap() } }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            rf.set(0f, 0f, width.toFloat(), height.toFloat())
            pt.style = Paint.Style.FILL; pt.color = if (on) ACCENT else TRACK
            c.drawRoundRect(rf, 8f * d, 8f * d, pt)
            val fg = if (on) ON_ACCENT else TXT
            if (name == "@skin") {
                // palette: outer ring + three color dots (accent color / square color / text color)
                pt.style = Paint.Style.STROKE; pt.strokeWidth = 1.4f * d; pt.color = fg
                val cx = rf.centerX(); val cy = rf.centerY(); val r = minOf(rf.width(), rf.height()) * 0.3f
                c.drawCircle(cx, cy, r, pt)
                pt.style = Paint.Style.FILL
                val dots = intArrayOf(ACCENT or 0xFF000000.toInt(), BALL_COLOR or 0xFF000000.toInt(), fg)
                for (k in 0..2) { val a = Math.toRadians(-90.0 + k * 120.0); pt.color = dots[k]; c.drawCircle(cx + (r * 0.5f * Math.cos(a)).toFloat(), cy + (r * 0.5f * Math.sin(a)).toFloat(), 1.8f * d, pt) }
            } else com.taocrypt.micmask.skin.SkinIcons.draw(c, name, rf, fg, on, 0.62f)
        }
    }
    private fun setPage(p: Int) { hidePop(); page = ConsoleSfx.page(p); prefs.edit().putInt(ConsoleSfx.PAGE_KEY, page).apply(); pageApply(); refreshNow() }

    private fun dragBy(v: View) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> if (!locked) {
                    if (!moved && abs(e.rawX - sx) + abs(e.rawY - sy) > dp(6f)) moved = true
                    if (moved) { val (sw, sh) = screen(); lp.x = (ox + (e.rawX - sx).toInt()).coerceIn(-dp(200f), sw - dp(60f)); lp.y = (oy + (e.rawY - sy).toInt()).coerceIn(0, sh - dp(60f)); update() }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (moved) prefs.edit().putInt("cm_x", lp.x).putInt("cm_y", lp.y).apply()
            }
            true
        }
    }

    // ———— test21: small popup on long-press of a quick key (settings for Reverb / Talk-over ducking) ————
    /** size measured by content only; popups (child views from the 2nd on) are remeasured EXACTLY at content size, without stretching the panel */
    private inner class PopHost : FrameLayout(this@ConsoleFloatService) {
        override fun onMeasure(ws: Int, hs: Int) {
            val c = getChildAt(0) ?: return super.onMeasure(ws, hs)
            measureChild(c, ws, hs)
            val w = View.resolveSize(c.measuredWidth, ws); val hh = View.resolveSize(c.measuredHeight, hs)
            setMeasuredDimension(w, hh)
            for (i in 1 until childCount) { val v = getChildAt(i); if (v.visibility != View.GONE)
                v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY)) }
        }
    }
    /** popup: translucent scrim (tap it = close) + card (skin colors); one block per [popSecs] entry, only one shown according to [popKind] */
    private var popLayer: FrameLayout? = null
    private var popCard: LinearLayout? = null
    private var popTitle: TextView? = null
    private val popSecs = HashMap<Int, View>()
    private val popTitles = HashMap<Int, String>()
    /** quick keys that can open / close the popup by long-press: touches on them pass through the scrim to the key itself (long-press again to close, tap toggles as usual) */
    private val popAnchors = ArrayList<View>()
    private var popKind = -1
    private var popAnchorOf: (Int) -> View? = { null }
    private fun buildPop() {
        popSecs.clear(); popTitles.clear(); popAnchors.clear(); popKind = -1
        val layer = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = dp(sk.radius).toFloat(); setColor(0x40000000) }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat(); setColor(PANEL_BG or 0xFF000000.toInt()); setStroke(dp(1f), ACCENT) }
            setPadding(dp(8f), dp(6f), dp(8f), dp(8f)); elevation = dp(6f).toFloat()
        }
        val title = tv("", 12f, ACCENT, bold = true).apply { setPadding(dp(2f), 0, 0, dp(4f)) }
        card.addView(title)
        layer.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply { leftMargin = dp(8f); rightMargin = dp(8f) })
        val loc = IntArray(2)
        fun inside(v: View, e: MotionEvent): Boolean { v.getLocationOnScreen(loc); return e.rawX >= loc[0] && e.rawX < loc[0] + v.width && e.rawY >= loc[1] && e.rawY < loc[1] + v.height }
        layer.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                if (popAnchors.any { it.isShown && inside(it, e) }) return@setOnTouchListener false
                hidePop()
            }
            true
        }
        popLayer = layer; popCard = card; popTitle = title
    }
    /** add a block to the popup ([kind] matches the quick key id) */
    private fun addPopSec(kind: Int, title: String, sec: View) {
        sec.visibility = View.GONE; popSecs[kind] = sec; popTitles[kind] = title
        popCard?.addView(sec, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    /** long-press a quick key: long-press the same one again = close, another = switch to its block */
    private fun togglePop(kind: Int) { if (popKind == kind) hidePop() else showPop(kind) }
    private fun showPop(kind: Int) {
        val layer = popLayer ?: return; val card = popCard ?: return
        popKind = kind
        popSecs.forEach { (k, v) -> v.visibility = if (k == kind) View.VISIBLE else View.GONE }
        popTitle?.text = popTitles[kind].orEmpty()
        // card placed below the trigger key (if it does not fit, against the panel bottom)
        val a = popAnchorOf(kind)
        val host = layer.parent as? View
        if (a != null && host != null) {
            val la = IntArray(2); val lh = IntArray(2); a.getLocationOnScreen(la); host.getLocationOnScreen(lh)
            (card.layoutParams as FrameLayout.LayoutParams).topMargin = (la[1] - lh[1] + a.height + dp(4f)).coerceAtLeast(dp(4f))
            card.requestLayout()
            card.post { val over = card.bottom - (host.height - dp(4f)); if (over > 0) { (card.layoutParams as FrameLayout.LayoutParams).topMargin = maxOf(dp(4f), card.top - over); card.requestLayout() } }
        }
        layer.visibility = View.VISIBLE
        refreshNow()
    }
    private fun hidePop() { popKind = -1; popLayer?.visibility = View.GONE }

    /** first page: channel strips */
    private fun mainPage(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // test17: quick switches (virtual sound card / monitor / Noise Reduction / Reverb / ducking; test20 removed the 'Sound Pack' jump key), same set as the in-app mixer card (ConsoleQuick)
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val qs = HashMap<Int, TextView>()
        for (it in ConsoleQuick.items(st() ?: UiState())) {
            val c = chip(it.label) { val v = vm(); if (v == null) needApp() else { ConsoleQuick.toggle(v, it.id, fromFloat = true); h.postDelayed({ refreshNow() }, 60) } }
            c.textSize = 11f; c.setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
            qs[it.id] = c
            // test21: long-press Reverb / ducking key to open / close the settings popup (lock only affects dragging; long-press works here as usual)
            if (it.id == ConsoleQuick.Q_REV || it.id == ConsoleQuick.Q_DUCK) {
                popAnchors += c
                c.setOnLongClickListener { _ -> runCatching { c.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }; togglePop(it.id); true }
            }
            quick.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (quick.childCount > 0) leftMargin = dp(4f) })
        }
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(quick) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f) })
        refreshers += { val s = st(); if (s != null) for (it in ConsoleQuick.items(s)) qs[it.id]?.let { v -> setChipOn(v, it.on) } }
        popAnchorOf = { k -> qs[k] }
        // test19: "Echo amount" (0–100 %, same as the app card; − / + steps of 5 %, tap the value to return to the default 50 %); test20: the row below selects where it applies
        // test21: these no longer stay on the panel; they are in the popup opened by long-pressing the Reverb key (adjustable even when off, used next time it is on)
        val echoSec = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val echoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8f), 0, dp(6f), 0)
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat(); setColor((TRACK and 0xFFFFFF) or (((TRACK ushr 24) / 2) shl 24)) } }
        val echoV = tv("", 11f, TXT).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val setEcho = { a: Float -> val v = vm(); if (v == null) needApp() else { ConsoleQuick.setEchoAmt(v, a); echoV.text = "${ConsoleEcho.pct(a)}%" } }
        val echoBar = ThinBar(dp(2.5f).toFloat(), dp(5f).toFloat(), 100) { p, _ -> setEcho(p / 100f) }
        fun echoStep(t: String, k: Int) = tv(t, 12f, TXT).apply { gravity = Gravity.CENTER
            setOnClickListener { val a = ConsoleEcho.step(echoBar.value / 100f, k); echoBar.value = ConsoleEcho.pct(a); setEcho(a) }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(TRACK) } }
        echoV.setOnClickListener { echoBar.value = ConsoleEcho.pct(ConsoleEcho.DEFAULT); setEcho(ConsoleEcho.DEFAULT) }
        echoRow.addView(tv(tr("回荡程度"), 11f), LinearLayout.LayoutParams(dp(58f), ViewGroup.LayoutParams.WRAP_CONTENT))
        echoRow.addView(echoStep("−", -1), LinearLayout.LayoutParams(dp(20f), dp(20f)))
        echoRow.addView(echoBar, LinearLayout.LayoutParams(0, dp(26f), 1f).apply { leftMargin = dp(2f); rightMargin = dp(2f) })
        echoRow.addView(echoStep("+", 1), LinearLayout.LayoutParams(dp(20f), dp(20f)))
        echoRow.addView(echoV, LinearLayout.LayoutParams(dp(40f), ViewGroup.LayoutParams.WRAP_CONTENT))
        echoSec.addView(echoRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4f) })
        // test20: where Reverb applies (compact segments: after effect chain / after kX / after JamesDSP / after mix) + "Monitor too" when after mix
        val posRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val posChips = ConsoleQuick.echoPosLabels().mapIndexed { i, t ->
            chip(t) { val v = vm(); if (v == null) needApp() else { ConsoleQuick.setEchoPos(v, i); h.postDelayed({ refreshNow() }, 60) } }.also { c ->
                // test21: width adapts to text length (wrap_content + padding), not equal
                c.textSize = 10f; c.setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
                posRow.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) leftMargin = dp(3f) })
            }
        }
        val monChip = chip(tr("耳返也加")) { val v = vm(); val s = st(); if (v == null || s == null) needApp() else { ConsoleQuick.setEchoMon(v, !ConsoleQuick.echoMon(s)); h.postDelayed({ refreshNow() }, 60) } }
            .apply { textSize = 10f; setPadding(dp(5f), dp(3f), dp(5f), dp(3f)) }
        posRow.addView(monChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4f) })
        // with unequal option widths the total may exceed the popup: put in a horizontal scroll (swipe sideways on narrow screens / in English)
        echoSec.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(posRow) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        echoSec.addView(tv(tr("再次长按按键或点浮层外关闭"), 10f, SUB).apply { setPadding(dp(2f), dp(5f), 0, 0) })
        addPopSec(ConsoleQuick.Q_REV, tr("回荡"), echoSec)
        // test21: ducking amount of Talk-over ducking (-3 … -30 dB, default -12, same as the app card; slider right = more ducking, − / + steps of 1 dB, tap the value to return to default), in the popup opened by long-pressing the ducking key
        val dLo = com.taocrypt.micmask.inject.Ducker.DEPTH_MIN; val dHi = com.taocrypt.micmask.inject.Ducker.DEPTH_MAX; val dDef = com.taocrypt.micmask.inject.Ducker.DEPTH_DEFAULT
        val duckSec = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val duckRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8f), 0, dp(6f), 0)
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat(); setColor((TRACK and 0xFFFFFF) or (((TRACK ushr 24) / 2) shl 24)) } }
        val duckV = tv("", 11f, TXT).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val setDuck = { d: Float -> val v = vm(); if (v == null) needApp() else { val x = d.coerceIn(dLo, dHi).roundToInt().toFloat(); v.setMix(ConsoleMix.P_DUCK_DB, x); duckV.text = "${x.roundToInt()} dB" } }
        val duckBar = ThinBar(dp(2.5f).toFloat(), dp(5f).toFloat(), (dHi - dLo).roundToInt()) { p, _ -> setDuck(dHi - p) }
        fun duckStep(t: String, k: Int) = tv(t, 12f, TXT).apply { gravity = Gravity.CENTER
            setOnClickListener { duckBar.value = duckBar.value + k; setDuck(dHi - duckBar.value) }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(TRACK) } }
        duckV.setOnClickListener { duckBar.value = (dHi - dDef).roundToInt(); setDuck(dDef) }
        duckRow.addView(tv(tr("压低"), 11f), LinearLayout.LayoutParams(dp(58f), ViewGroup.LayoutParams.WRAP_CONTENT))
        duckRow.addView(duckStep("−", -1), LinearLayout.LayoutParams(dp(20f), dp(20f)))
        duckRow.addView(duckBar, LinearLayout.LayoutParams(0, dp(26f), 1f).apply { leftMargin = dp(2f); rightMargin = dp(2f) })
        duckRow.addView(duckStep("+", 1), LinearLayout.LayoutParams(dp(20f), dp(20f)))
        duckRow.addView(duckV, LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.WRAP_CONTENT))
        duckSec.addView(duckRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        duckSec.addView(tv(tr("说话时自动压低伴奏，停下约半秒后慢慢恢复"), 10f, SUB).apply { setSingleLine(false); maxLines = 2; setPadding(dp(2f), dp(5f), 0, 0) })
        duckSec.addView(tv(tr("再次长按按键或点浮层外关闭"), 10f, SUB).apply { setPadding(dp(2f), dp(3f), 0, 0) })
        addPopSec(ConsoleQuick.Q_DUCK, tr("说话闪避"), duckSec)
        refreshers += {
            val s = st()
            if (popKind == ConsoleQuick.Q_DUCK && s != null && !duckBar.dragging) {
                val d = s.mix.getOrElse(ConsoleMix.P_DUCK_DB) { dDef }.coerceIn(dLo, dHi)
                duckBar.value = (dHi - d).roundToInt(); duckV.text = "${d.roundToInt()} dB"
            }
        }
        refreshers += {
            val s = st(); val v = vm()
            val on = popKind == ConsoleQuick.Q_REV && s != null && v != null
            if (on && !echoBar.dragging) { val a = ConsoleQuick.echoAmt(v!!); echoBar.value = ConsoleEcho.pct(a); echoV.text = "${ConsoleEcho.pct(a)}%" }
            if (on) { val p = ConsoleQuick.echoPos(s!!); posChips.forEachIndexed { i, c -> setChipOn(c, i == p) }
                monChip.visibility = if (p == com.taocrypt.micmask.inject.EchoRack.POS_BUS) View.VISIBLE else View.GONE; setChipOn(monChip, ConsoleQuick.echoMon(s)) }
        }
        val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val segs = listOf(tr("通道"), tr("送发送"), tr("送耳返")).mapIndexed { i, t -> chip(t) { edit = i; refreshNow() }.also { seg.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(4f) }) } }
        col.addView(seg)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6f), 0, 0) }
        val names = listOf(tr("人声"), tr("音效"), tr("伴奏"), tr("发送"), tr("耳返"))
        for (k in 0 until 5) {
            val strip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val name = tv(names[k], 11f).apply { gravity = Gravity.CENTER }
            val fader = FaderView()
            val value = tv("", 10f, SUB).apply { gravity = Gravity.CENTER }
            val mute = if (k < 3) chip("M") { val s = st() ?: return@chip; val i = ConsoleMix.idx(k, ConsoleMix.O_MUTE); vm()?.setMix(i, if (s.mix[i] > 0.5f) 0f else 1f); refreshNow() } else null
            fun param(): Int = if (k < 3) ConsoleMix.idx(k, when (edit) { 1 -> ConsoleMix.O_SEND; 2 -> ConsoleMix.O_MON; else -> ConsoleMix.O_FADER }) else if (k == 3) ConsoleMix.P_SEND_MASTER else ConsoleMix.P_MON_MASTER
            fader.onDb = { db -> if (!needApp()) { vm()?.setMix(param(), db); value.text = dbLabel(db) } }
            strip.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            strip.addView(fader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(128f)))
            strip.addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (mute != null) strip.addView(mute, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) })
            else strip.addView(View(this), LinearLayout.LayoutParams(1, dp(24f)))
            row.addView(strip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (k == 3) leftMargin = dp(6f) })
            refreshers += {
                val s = st()
                if (s != null && !fader.dragging) { val db = s.mix.getOrElse(param()) { 0f }; fader.db = db; value.text = dbLabel(db) }
                fader.peak = meter?.peaks?.getOrNull(k) ?: 0f; fader.invalidate()
                if (mute != null && s != null) { val on = s.mix.getOrElse(ConsoleMix.idx(k, ConsoleMix.O_MUTE)) { 0f } > 0.5f; (mute.background as? GradientDrawable)?.setColor(if (on) HOT else TRACK) }
            }
        }
        col.addView(row)
        val hint = tv("", 10f, SUB).apply { setPadding(0, dp(4f), 0, 0); setSingleLine(false); maxLines = 2 }
        col.addView(hint)
        refreshers += {
            segs.forEachIndexed { i, v -> setChipOn(v, i == edit) }
            hint.text = when (edit) { 1 -> tr("正在调：各通道送进「发送」总线的电平（对方听到）"); 2 -> tr("正在调：各通道送进「耳返」总线的电平（本机耳机）"); else -> tr("正在调：通道推子（同时作用于两条总线）。M = 静音，双击推子复位") }
        }
        return col
    }

    /** second page: backing track */
    private fun accPage(): View {
        val sv = ScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(col)
        val srcRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val srcs = listOf(tr("关"), tr("抓取播放"), tr("导入文件")).mapIndexed { i, t ->
            chip(t) { if (!needApp()) {
                val go = { if (i == 1 && st()?.accSrc != 1) android.widget.Toast.makeText(this, tr("请佩戴耳机：外放的伴奏会被麦克风再录一次。"), android.widget.Toast.LENGTH_SHORT).show(); vm()?.setAccSrc(i); refreshNow() }
                // test20: the first switch to 'capture' confirms the backing track capture usage notice first (system dialog over the floating window; cancel = no switch)
                if (i == 1 && st()?.accSrc != 1 && !AccCapNotice.acked(this)) capNotice { go() } else go()
            } }
                .also { srcRow.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(4f) }) }
        }
        col.addView(srcRow)
        val info = tv("", 11f, SUB).apply { setSingleLine(false); maxLines = 3; setPadding(0, dp(6f), 0, dp(4f)) }
        col.addView(info)
        // import: list + controls
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6f), 0, 0) }
        // test15: playback controls changed to icon buttons (same AccIcons as the in-app mixer card), progress bar on its own row (thin track + small dot, current / total time at both ends)
        val prev = IconBtn(com.taocrypt.micmask.ui2.AccIcons.PREV, tr("上一首"), dp(28f)) { vm()?.stepAcc(-1); refreshNow() }
        val play = IconBtn(com.taocrypt.micmask.ui2.AccIcons.PLAY, tr("播放"), dp(32f)) { val v = vm() ?: return@IconBtn; v.accCtl(if (v.accPlay(meter)?.playing == true) 2 else 1); refreshNow() }
        val next = IconBtn(com.taocrypt.micmask.ui2.AccIcons.NEXT, tr("下一首"), dp(28f)) { vm()?.stepAcc(1); refreshNow() }
        val loop = IconBtn(com.taocrypt.micmask.ui2.AccIcons.LOOP_OFF, "", dp(28f)) { val s = st() ?: return@IconBtn; vm()?.setAccLoopMode(AccLoop.next(s.accLoopMode)); refreshNow() }
        for (v in listOf(prev, play, next)) ctl.addView(v, LinearLayout.LayoutParams(v.sz, v.sz).apply { rightMargin = dp(6f) })
        ctl.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        ctl.addView(loop, LinearLayout.LayoutParams(loop.sz, loop.sz))
        col.addView(ctl)
        val progRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2f), 0, dp(2f)) }
        val posT = tv("0:00", 10f, SUB); val lenT = tv("0:00", 10f, SUB)
        var seekLen = 1
        val prog = ThinBar(dp(2f).toFloat(), dp(3f).toFloat(), 1000) { p, done -> if (done) vm()?.accCtl(3, p / 1000f * seekLen) }
        progRow.addView(posT); progRow.addView(prog, LinearLayout.LayoutParams(0, dp(18f), 1f).apply { leftMargin = dp(6f); rightMargin = dp(6f) }); progRow.addView(lenT)
        col.addView(progRow)
        // test17: volume / alignment fine tuning grouped on a light background (distinct from the progress bar above): fixed-width label, − slider +, fixed-width right-aligned value;
        // fine tuning is a centered slider (0 in the middle, filled from the middle outward), tap the value to zero it; − / + steps of 5 % (volume) / 5 ms (fine tuning)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8f), dp(2f), dp(6f), dp(2f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat(); setColor((TRACK and 0xFFFFFF) or (((TRACK ushr 24) / 2) shl 24)) } }
        col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) })
        fun seekRow(label: String, max: Int, center: Boolean, step: Int, onSet: (Int) -> Unit, onZero: (() -> Unit)?): Pair<ThinBar, TextView> {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val l = tv(label, 11f); val v = tv("", 11f, TXT).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; if (onZero != null) setOnClickListener { onZero() } }
            val sb = ThinBar(dp(2.5f).toFloat(), dp(5f).toFloat(), max, center) { p, _ -> onSet(p) }
            fun stepBtn(t: String, d: Int) = tv(t, 12f, TXT).apply { gravity = Gravity.CENTER; setOnClickListener { sb.value = sb.value + d; onSet(sb.value) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(TRACK) } }
            r.addView(l, LinearLayout.LayoutParams(dp(52f), ViewGroup.LayoutParams.WRAP_CONTENT))
            r.addView(stepBtn("−", -step), LinearLayout.LayoutParams(dp(20f), dp(20f)))
            r.addView(sb, LinearLayout.LayoutParams(0, dp(26f), 1f).apply { leftMargin = dp(2f); rightMargin = dp(2f) })
            r.addView(stepBtn("+", step), LinearLayout.LayoutParams(dp(20f), dp(20f)))
            r.addView(v, LinearLayout.LayoutParams(dp(54f), ViewGroup.LayoutParams.WRAP_CONTENT))
            box.addView(r)
            return sb to v
        }
        val (vol, volT) = seekRow(tr("音量"), 150, false, 5, { p -> vm()?.accCtl(5, p / 100f) }, null)
        val (trim, trimT) = seekRow(tr("对齐微调"), ConsoleMix.TRIM_MS * 2 / 5, true, 1, { p -> vm()?.setMix(ConsoleMix.P_ACC_TRIM, p * 5f - ConsoleMix.TRIM_MS) },
            { vm()?.setMix(ConsoleMix.P_ACC_TRIM, 0f); refreshNow() })
        var listSig = ""
        refreshers += {
            val s = st(); val mt = meter
            srcs.forEachIndexed { i, v -> setChipOn(v, s?.accSrc == i) }
            val src = s?.accSrc ?: 0
            info.text = when {
                s == null -> ""
                src == 1 -> {
                    val way = if (mt?.capPath == AccCapPath.QUVE) tr("Quve 方式") else if (mt?.capPath == AccCapPath.SCRCPY) tr("scrcpy 方式") else ""
                    val st0 = when {
                        mt == null -> if (s.liveOn) ConsoleQuick.meterNullText() else tr("开始变声后开始抓取")
                        mt.capStatus == AccCapture.ST_FAIL -> tr("抓取失败：{0}", mt.capNote)
                        mt.capStatus == AccCapture.ST_SILENT -> tr("有媒体在播放但抓不到声音：该 App 可能禁止被捕获（或有版权保护），也可能不在抓取范围")
                        mt.capStatus == AccCapture.ST_RUN -> if (mt.renderKept) tr("抓取中：本机照常播放原声") else tr("抓取中：本机原声已被接走，改由耳返播放")
                        else -> ""
                    }
                    listOf(st0, if (way.isEmpty()) "" else if (mt?.capMode == AccCapMode.AUTO) tr("抓取方式：自动（当前 {0}）", way) else tr("抓取方式：{0}", way)).filter { it.isNotEmpty() }.joinToString("\n")
                }
                src == 2 -> if (s.accItems.isEmpty()) tr("还没有导入伴奏：在 App 声卡页调音台「伴奏 → 导入文件」里添加") else if (!s.liveOn) tr("没在变声：在本机预览播放（对方听不到），开始变声后自动切到变声里接着播") else if (mt == null) ConsoleQuick.meterNullText() else ""
                else -> tr("伴奏关闭")
            }
            val imp = src == 2 && s != null && s.accItems.isNotEmpty()
            list.visibility = if (imp) View.VISIBLE else View.GONE; ctl.visibility = list.visibility; progRow.visibility = list.visibility
            vol.parent.let { (it as View).visibility = list.visibility }
            trim.parent.let { (it as View).visibility = if (src != 0) View.VISIBLE else View.GONE }
            box.visibility = if (src != 0) View.VISIBLE else View.GONE
            if (imp && s != null) {
                val sig = s.accItems.joinToString(",") { it.id } + "|" + s.accCur
                if (sig != listSig) {
                    listSig = sig; list.removeAllViews()
                    s.accItems.take(30).forEachIndexed { i, item ->
                        val cur = item.id == s.accCur
                        val row = tv((if (cur) "▶ " else "${i + 1}. ") + item.name, 12f, if (cur) ACCENT else TXT).apply {
                            setPadding(dp(6f), dp(4f), dp(6f), dp(4f)); setOnClickListener { if (!cur) { vm()?.selectAcc(item.id); refreshNow() } }
                            if (cur) background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat(); setColor((ACCENT and 0xFFFFFF) or 0x26000000) }
                        }
                        list.addView(row)
                    }
                }
                prev.visibility = if (s.accItems.size > 1) View.VISIBLE else View.GONE; next.visibility = prev.visibility
                // test16: when not voice changing, show the state of the in-app local preview
                val ps = vm()?.accPlay(mt)
                val playing = ps?.playing == true
                play.set(if (playing) com.taocrypt.micmask.ui2.AccIcons.PAUSE else com.taocrypt.micmask.ui2.AccIcons.PLAY, if (playing) tr("暂停") else tr("播放"), primary = true)
                loop.set(com.taocrypt.micmask.ui2.AccIcons.loopKind(s.accLoopMode), com.taocrypt.micmask.ui2.accLoopLabel(s.accLoopMode), on = s.accLoopMode != AccLoop.ONE)
                val len = (ps?.lenMs?.takeIf { it > 0 } ?: s.accLenMs)
                seekLen = len.coerceAtLeast(1)
                val pms = if (prog.dragging) prog.value * seekLen / 1000 else (ps?.posMs ?: 0)
                posT.text = fmt(pms); lenT.text = fmt(len)
                if (!prog.dragging) prog.value = (pms.toLong() * 1000 / seekLen).toInt().coerceIn(0, 1000)
                if (!vol.dragging) vol.value = (s.accVol * 100).roundToInt(); volT.text = "${(s.accVol * 100).roundToInt()}%"
            }
            if (s != null) { val tr0 = s.mix.getOrElse(ConsoleMix.P_ACC_TRIM) { 0f }; if (!trim.dragging) trim.value = ((tr0 + ConsoleMix.TRIM_MS) / 5f).roundToInt(); trimT.text = (if (tr0 > 0) "+" else "") + "${tr0.roundToInt()} ms" }
        }
        return sv.apply { layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240f)) }
    }

    /**
     * test19: third page 'SFX': sounds imported in the Sound Pack ([UiState.sounds]; like the main voice changing floating window, groups hidden from the floating window are not listed).
     * Top: count · card / list toggle (cm_sfx_view, shared with the app card) · "■ Stop" while sending to mic; small group headings + cards (3 per row) or list.
     * Tap an item = [MainViewModel.playSound] (send to mic, tap the same again to stop), long-press = [MainViewModel.playSoundSpeaker] (speaker only), same as the main voice changing floating window;
     * the item being sent has an accent color background. All colors come from the current mixer skin; lock only affects dragging, taps work here as usual.
     */
    private fun sfxPage(): View {
        val sv = ScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(col)
        var view = ConsoleSfx.view(prefs.getInt(ConsoleSfx.VIEW_KEY, ConsoleSfx.VIEW_GRID))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val count = tv("", 11f, SUB)
        val stop = chip(tr("■ 停止")) { vm()?.stopSound(); h.postDelayed({ refreshNow() }, 60) }
        val viewB = chip("") {}
        top.addView(count, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(stop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4f) })
        top.addView(viewB)
        col.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4f) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        val items = HashMap<String, TextView>()
        var sig: String? = null
        fun paint(playing: String?) {
            items.forEach { (id, v) ->
                val on = id == playing
                (v.background as? GradientDrawable)?.setColor(if (on) ACCENT else TRACK)
                v.setTextColor(if (on) ON_ACCENT else TXT)
            }
            stop.visibility = if (playing != null) View.VISIBLE else View.GONE
        }
        fun item(e: ConsoleSfx.Entry, grid: Boolean): TextView = tv(if (grid) e.name else "${e.name}  ·  ${e.dur}", 12f).apply {
            gravity = if (grid) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(8f), dp(if (grid) 9f else 6f), dp(8f), dp(if (grid) 9f else 6f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat(); setColor(TRACK) }
            setOnClickListener { val v = vm(); if (v == null) needApp() else { v.playSound(e.id); h.postDelayed({ refreshNow() }, 60) } }
            setOnLongClickListener { val v = vm(); if (v == null) needApp() else { v.playSoundSpeaker(e.id); h.postDelayed({ refreshNow() }, 60) }; true }
        }
        fun rebuild(s: UiState?) {
            list.removeAllViews(); items.clear()
            if (s == null) { list.addView(tv(tr("请先打开 MicMask"), 12f, SUB)); count.text = ""; return }
            val secs = ConsoleSfx.sections(s.sounds, s.sfxPlaying, s.packsOff, hideOff = true)
            count.text = tr("音效包 {0} 个", secs.sumOf { it.entries.size })
            when (ConsoleSfx.empty(s.sounds, s.packsOff, hideOff = true)) {
                ConsoleSfx.Empty.NO_SOUNDS -> {
                    list.addView(tv(tr("还没有音效：在 App「音效包」页添加 mp3 音效或导入 .mim3 音效包"), 12f, SUB).apply { setSingleLine(false); maxLines = 3; setPadding(0, dp(6f), 0, dp(6f)) })
                    list.addView(chip(tr("去导入音效")) { openSfxImport() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    return
                }
                ConsoleSfx.Empty.ALL_HIDDEN -> {
                    list.addView(tv(tr("音效包的分组都关了「在悬浮窗显示」：在 App「音效包」页打开分组开关"), 12f, SUB).apply { setSingleLine(false); maxLines = 3; setPadding(0, dp(6f), 0, dp(6f)) })
                    list.addView(chip(tr("去音效包")) { openSfxImport() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    return
                }
                ConsoleSfx.Empty.NONE -> {}
            }
            val grid = view == ConsoleSfx.VIEW_GRID
            for (sec in secs) {
                list.addView(tv("▍" + (if (sec.preset) tr("预设音效") else sec.pack) + tr(" {0} 个", sec.entries.size), 10.5f, SUB).apply { setPadding(0, dp(4f), 0, dp(3f)) })
                if (grid) sec.entries.chunked(ConsoleSfx.GRID_COLS).forEach { rowE ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    rowE.forEachIndexed { i, e -> val v = item(e, true); items[e.id] = v
                        row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(4f) }) }
                    repeat(ConsoleSfx.GRID_COLS - rowE.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(4f) }) }
                    list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4f) })
                } else sec.entries.forEach { e -> val v = item(e, false); items[e.id] = v
                    list.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(3f) }) }
            }
            list.addView(tv(tr("点一下送进麦克风，再点停止；长按只外放"), 10.5f, SUB).apply { setSingleLine(false); setPadding(0, dp(2f), 0, 0) })
        }
        fun setViewLabel() { viewB.text = if (view == ConsoleSfx.VIEW_GRID) tr("▦ 卡片") else tr("☰ 列表") }
        setViewLabel()
        viewB.setOnClickListener { view = ConsoleSfx.nextView(view); prefs.edit().putInt(ConsoleSfx.VIEW_KEY, view).apply(); setViewLabel(); sig = null; refreshNow() }
        refreshers += {
            if (page == ConsoleSfx.PAGE_SFX) {
                val s = st()
                // the view may also have been changed from the app card: check Prefs on every refresh
                val pv = ConsoleSfx.view(prefs.getInt(ConsoleSfx.VIEW_KEY, view))
                if (pv != view) { view = pv; setViewLabel() }
                val k = if (s == null) "" else ConsoleSfx.signature(s.sounds, s.packsOff, view)
                if (k != sig) { sig = k; rebuild(s) }
                paint(s?.sfxPlaying)
            }
        }
        return sv.apply { layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240f)) }
    }
    /** empty state 'Go import': open the app's Sound Pack page (Sound Pack section) */
    private fun openSfxImport() {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SFX, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun fmt(ms: Int): String { val s = ms.coerceAtLeast(0) / 1000; return "%d:%02d".format(s / 60, s % 60) }
    private fun dbLabel(db: Float): String = if (db <= ConsoleMix.OFF_DB) "-∞" else (if (db > 0) "+" else "") + if (db == db.roundToInt().toFloat()) "${db.roundToInt()}" else "%.1f".format(db)

    /** vertical fader + level bar on the right; drag to change dB, double-tap to reset to 0 dB (conversion same as MixFader on the sound card page) */
    private inner class FaderView : View(this@ConsoleFloatService) {
        var db = 0f; var peak = 0f; var dragging = false
        var onDb: (Float) -> Unit = {}
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private var lastTap = 0L
        private fun pos(d: Float) = ((d.coerceIn(ConsoleMix.OFF_DB, ConsoleMix.MAX_DB) - ConsoleMix.OFF_DB) / (ConsoleMix.MAX_DB - ConsoleMix.OFF_DB))
        private fun fromPos(x: Float): Float { val d = ConsoleMix.OFF_DB + x.coerceIn(0f, 1f) * (ConsoleMix.MAX_DB - ConsoleMix.OFF_DB); return if (abs(d) < 0.6f) 0f else (d * 2).roundToInt() / 2f }
        private var sy = 0f; private var sp = 0f
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val top = dp(8f).toFloat(); val bot = height - dp(8f).toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastTap < 300L) { lastTap = 0L; db = 0f; onDb(0f); invalidate(); return true }
                    lastTap = now; sy = e.y; sp = pos(db); dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> { val nv = (sp - (e.y - sy) / (bot - top)).coerceIn(0f, 1f); val nd = fromPos(nv); if (nd != db) { db = nd; onDb(nd); invalidate() } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return true
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val top = 8f * d; val bot = height - 8f * d
            val cx = width / 2f - 4f * d
            p.strokeWidth = 4f * d; p.color = TRACK; c.drawLine(cx, top, cx, bot, p)
            val y = bot - (bot - top) * pos(db)
            p.color = ACCENT; c.drawLine(cx, y, cx, bot, p)
            val y0 = bot - (bot - top) * pos(0f)
            p.strokeWidth = 1f * d; p.color = SUB; c.drawLine(cx - 8f * d, y0, cx - 5f * d, y0, p)
            p.color = TXT; c.drawRoundRect(cx - 9f * d, y - 4f * d, cx + 9f * d, y + 4f * d, 3f * d, 3f * d, p)
            val mx = cx + 14f * d
            val pdb = if (peak <= 1e-6f) -100f else 20f * log10(peak)
            val f = ((pdb + 60f) / 60f).coerceIn(0f, 1f)
            p.strokeWidth = 3f * d; p.color = TRACK; c.drawLine(mx, top, mx, bot, p)
            if (f > 0f) { p.color = if (pdb > -3f) HOT else OK; c.drawLine(mx, bot, mx, bot - (bot - top) * f, p) }
        }
    }

    /** test15: round icon button (AccIcons self-drawn); [primary] = solid accent fill, [on] = highlight for loop-type buttons */
    private inner class IconBtn(var kind: Int, desc: String, val sz: Int, val onTap: () -> Unit) : View(this@ConsoleFloatService) {
        private var primary = false; private var on = false
        private val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = desc; isClickable = true; setOnClickListener { onTap() } }
        fun set(k: Int, desc: String, primary: Boolean = false, on: Boolean = false) {
            if (k != kind || primary != this.primary || on != this.on) { kind = k; this.primary = primary; this.on = on; invalidate() }
            contentDescription = desc
        }
        override fun onDraw(c: Canvas) {
            val r = minOf(width, height) / 2f
            bg.color = if (primary) ACCENT else if (isPressed) 0x55FFFFFF else TRACK
            c.drawCircle(width / 2f, height / 2f, r, bg)
            val fg = if (primary) ON_ACCENT else if (on) ACCENT else TXT
            com.taocrypt.micmask.ui2.AccIcons.draw(c, kind, width / 2f, height / 2f, r * 2f * 0.62f, fg)
        }
        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    }

    /** test15: thin slider (track [trackW], dot radius [thumbR], 0..[max]); [dragging] while dragged, callback (value, released) */
    private inner class ThinBar(val trackW: Float, val thumbR: Float, val max: Int, val center: Boolean = false, val onSet: (Int, Boolean) -> Unit) : View(this@ConsoleFloatService) {
        var value = 0; set(v) { val n = v.coerceIn(0, max); if (n != field) { field = n; invalidate() } }
        var dragging = false; private set
        private val pt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeCap = android.graphics.Paint.Cap.ROUND }
        private fun pad() = thumbR + dp(1f)
        private fun at(x: Float): Int { val w = (width - 2 * pad()).coerceAtLeast(1f); return (((x - pad()) / w).coerceIn(0f, 1f) * max).roundToInt() }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); value = at(e.x); onSet(value, false) }
                MotionEvent.ACTION_MOVE -> { value = at(e.x); onSet(value, false) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { value = at(e.x); dragging = false; onSet(value, true) }
            }
            return true
        }
        override fun onDraw(c: Canvas) {
            val y = height / 2f; val x0 = pad(); val x1 = width - pad(); val xv = x0 + (x1 - x0) * value / max.coerceAtLeast(1)
            pt.strokeWidth = trackW; pt.color = TRACK; c.drawLine(x0, y, x1, y, pt)
            val xs = if (center) (x0 + x1) / 2f else x0
            if (center) { pt.strokeWidth = 1f * resources.displayMetrics.density; pt.color = SUB; c.drawLine(xs, y - thumbR * 0.9f, xs, y + thumbR * 0.9f, pt); pt.strokeWidth = trackW }
            pt.color = ACCENT; c.drawLine(xs, y, xv, y, pt)
            pt.style = android.graphics.Paint.Style.FILL; c.drawCircle(xv, y, thumbR, pt); pt.style = android.graphics.Paint.Style.STROKE
        }
    }

    private fun refreshNow() { for (r in refreshers) r() }
    private val tick = object : Runnable { override fun run() {
        if (root == null) return
        if (expanded && screenOn && panel != null) {
            ph.post {
                meter = runCatching { if (vm() != null) com.taocrypt.micmask.inject.MicInjector.mixMeter() else null }.getOrNull()
                // test17: chain latency read about once per second (for the info line, same measure as the floating kX mixer)
                val now = android.os.SystemClock.uptimeMillis()
                if (now - latT >= 1000L) { latT = now; lat = runCatching { if (vm() != null) com.taocrypt.micmask.inject.MicInjector.chainLatency() else null }.getOrNull() }
                h.post { if (expanded) refreshNow() }
            }
            h.postDelayed(this, 100L)
        } else h.postDelayed(this, 500L)
    } }
}
