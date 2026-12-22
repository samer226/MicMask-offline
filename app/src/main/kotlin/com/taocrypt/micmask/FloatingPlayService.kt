package com.taocrypt.micmask

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * The **floating mini window** of "QQ voice relay" (foreground service).
 *
 * ## Why a floating window instead of making the user switch screens back and forth
 *
 * The speaker-output path has an unavoidable precondition: **QQ must stay in the foreground** (see the VoiceSender class header).
 * If the user switches back to this app to tap play, QQ goes to the background and pauses capture, so what gets recorded is silence.
 *
 * So the right way is: QQ in the foreground -> this app floats on top as a **small floating ball** ->
 * the user taps once to play, **with no screen switching**.
 *
 * This interaction form was learned from a similar product (Juxueli Voice Box) -- we learned only the interaction, not the principle:
 * its interaction is fine (floating window + one-tap play), but its claim of "reaching the microphone without speaker output" is fake
 * (reverse-engineering conclusions: no RECORD_AUDIO, no DSP library, 0 audio files in the APK, does not hold the microphone at runtime,
 * it just plays pre-recorded voice packs downloaded from the network). We borrow its **form** and use the **path** we verified to work.
 *
 * ## Permissions
 *
 * - `SYSTEM_ALERT_WINDOW` (floating window): `Settings.ACTION_MANAGE_OVERLAY_PERMISSION`
 *   guides the user to grant it manually; the app cannot grant it silently.
 * - Foreground service type: from Android 14, `mediaPlayback` must be declared and
 *   `FOREGROUND_SERVICE_MEDIA_PLAYBACK` requested, and the type must be passed to `startForeground`.
 *
 * ## Relationship with QQ
 *
 * The floating window **does not listen to QQ** (that would need accessibility); it is just a manual button.
 * The two complement each other: accessibility can trigger automatically but has version limits, while the floating window is an always-available fallback.
 *
 * ## Two pitfalls in the window parameters
 *
 * 1. Must use `TYPE_APPLICATION_OVERLAY` (API 26+). The old `TYPE_PHONE`
 *    is rejected by the system after Android 8, and some ROMs simply do not allow it.
 * 2. `FLAG_NOT_FOCUSABLE` must be added: otherwise the floating window steals focus,
 *    QQ's input box / record button gets no touches, and "hold to talk" simply stops working.
 */
class FloatingPlayService : Service() {

    companion object {
        const val ACTION_SHOW = "com.taocrypt.micmask.action.FLOATING_SHOW"
        const val ACTION_HIDE = "com.taocrypt.micmask.action.FLOATING_HIDE"

        private const val CH_ID = "micmask_floating"
        private const val CH_NAME = "变声悬浮窗"
        private const val NOTI_ID = 0xA771

        /** Floating ball diameter (dp) */
        private const val BALL_DP = 58
        private const val KEY_X = "float_x"
        private const val KEY_Y = "float_y"

        @Volatile
        var running = false
            private set

        /** One-tap switch: used by "Show floating window" on the settings page */
        fun toggle(ctx: Context, on: Boolean) {
            val i = Intent(ctx, FloatingPlayService::class.java)
                .setAction(if (on) ACTION_SHOW else ACTION_HIDE)
            runCatching {
                if (on) ctx.startForegroundService(i) else ctx.startService(i)
            }.onFailure { L.w("FloatingPlayService start failed: ${it.message}") }
        }

        /** Whether the floating window permission has been granted (when not granted, startForegroundService is silently rejected by the system) */
        // round8: canDrawOverlays + appops fallback + an addView probe on the main thread, logged on every check (HyperOS already allows it yet still prompts for the permission)
        fun canDraw(ctx: Context, why: String = "floating window"): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) OverlayPerm.granted(ctx, why)
            else true
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var ball: View? = null
    private var label: TextView? = null
    private var lp: WindowManager.LayoutParams? = null

    /** Animation job while playing (the breathing effect on the button) */
    private var pulse: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // round5: when recreated by the system (intent == null) don't show the small window by itself, write one line and leave; no new session log
        if (intent == null) {
            L.note(applicationContext, "floating window service recreated by the system, ignored (flags=$flags startId=$startId)")
            stopSelf(); return START_NOT_STICKY
        }
        L.init(applicationContext)
        when (intent.action) {
            ACTION_HIDE -> {
                removeBall()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startAsForeground()
                if (ball == null) {
                    if (!canDraw(this)) {
                        L.w("FloatingPlayService no floating window permission, cannot show")
                        Toast.makeText(this, tr("请先授予「显示在其他应用上层」权限"), Toast.LENGTH_LONG).show()
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    addBall()
                }
            }
        }
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------ foreground notification

    /**
     * Start the foreground service.
     *
     * WARNING: from Android 14 (API 34), `startForeground()` must be passed the service type explicitly,
     * otherwise it throws `MissingForegroundServiceTypeException`.
     * Here mediaPlayback is used (we do play audio).
     */
    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CH_ID, tr(CH_NAME), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, FloatingPlayService::class.java).setAction(ACTION_HIDE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CH_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("变声悬浮窗已开启"))
            .setContentText(tr("点悬浮球播放待发语音；不用时点这里关闭"))
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(null, tr("关闭悬浮窗"), stop).build()
            )
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTI_ID, n)
        }
    }

    // ------------------------------------------------------------ floating ball

    private fun addBall() {
        val w = wm ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager).also { wm = it }

        val size = (BALL_DP * resources.displayMetrics.density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE61B2430.toInt())
                setStroke((2 * resources.displayMetrics.density).toInt(), 0xFF5CE1E6.toInt())
            }
            elevation = 8f
        }

        label = TextView(this).apply {
            text = "▶"
            setTextColor(0xFF5CE1E6.toInt())
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        container.addView(
            label,
            LinearLayout.LayoutParams(size, size, 1f)
        )

        val params = WindowManager.LayoutParams(
            size, size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            // Do not steal focus (otherwise QQ's "hold to talk" gets no touches)
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val p = Prefs.main(applicationContext)
            x = p.getInt(KEY_X, 24)
            y = p.getInt(KEY_Y, 320)
        }

        container.setOnTouchListener(DragTapListener(params, w))
        container.setOnClickListener { onBallTapped() }

        // Playback state -> the button text changes accordingly
        val stateCb: (VoiceSender.State) -> Unit = { st ->
            handler.post {
                val l = label ?: return@post
                when (st) {
                    VoiceSender.State.PLAYING -> {
                        l.text = "■"
                        startPulse()
                    }
                    else -> {
                        stopPulse()
                        l.text = "▶"
                    }
                }
            }
        }
        val finishCb: () -> Unit = {
            handler.post {
                stopPulse()
                label?.text = "▶"
            }
        }
        VoiceSender.onState = stateCb
        VoiceSender.onFinished = finishCb
        myStateCb = stateCb
        myFinishCb = finishCb
        VoiceSender.bind(this)

        runCatching { w.addView(container, params) }
            .onFailure {
                L.e("FloatingPlayService failed to add the floating ball", it)
                Toast.makeText(this, tr("悬浮窗添加失败：{0}", it.message), Toast.LENGTH_LONG).show()
                stopSelf()
                return
            }
        ball = container
        lp = params
        L.i("FloatingPlayService floating ball shown at (${params.x}, ${params.y})")
    }

    /**
     * Tap the floating ball. **Tapping again while playing = stop**, otherwise play once.
     *
     * WARNING: sync its own state once before playing: `pendingFile` may have just been updated by another process/page,
     * and the floating window is resident, so it easily shows a stale value.
     */
    private fun onBallTapped() {
        if (VoiceSender.isPlaying) {
            VoiceSender.stop()
            stopPulse()
            label?.text = "▶"
            return
        }
        if (VoiceSender.pendingFile == null) {
            Toast.makeText(this, tr("还没有待发送语音，先去「合成」或「变声」页生成一条"), Toast.LENGTH_SHORT).show()
            return
        }
        val ok = VoiceSender.playNow(this)
        if (!ok) {
            Toast.makeText(this, tr("播放失败，看日志确认原因"), Toast.LENGTH_SHORT).show()
            return
        }
        val msg = when (VoiceSender.route) {
            VoiceSender.Route.INJECT -> tr("注入模式：现在按住 QQ 语音键")
            VoiceSender.Route.HEADSET -> tr("耳机模式播放")
            else -> tr("外放播放（注入开关没开）")
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        label?.text = "■"
        startPulse()
    }

    /** Make the button breathe slightly while playing, as visual feedback that "it is sounding" */
    private fun startPulse() {
        stopPulse()
        var up = true
        var i = 0
        lateinit var task: Runnable
        task = Runnable {
            val l = label ?: return@Runnable
            l.alpha = if (up) 0.45f else 1f
            up = !up
            i++
            if (i > 200) return@Runnable
            pulse = task
            handler.postDelayed(task, 420)
        }
        pulse = task
        handler.postDelayed(task, 420)
    }

    private fun stopPulse() {
        pulse?.let { handler.removeCallbacks(it) }
        pulse = null
        label?.alpha = 1f
    }

    /**
     * Combined "drag + tap" gesture listener.
     *
     * Why not take over taps separately with `setOnClickListener`: once an event is consumed in `onTouch`
     * (needed for dragging), `OnClickListener` is no longer triggered. So we judge it ourselves --
     * if the movement distance is below the threshold (8dp) and the time is short, it counts as a tap.
     */
    private inner class DragTapListener(
        private val params: WindowManager.LayoutParams,
        private val w: WindowManager,
    ) : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var downAt = 0L
        private var moved = false

        private val slopPx = (8 * resources.displayMetrics.density)

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    downAt = System.currentTimeMillis()
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slopPx || abs(dy) > slopPx) moved = true
                    if (moved) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        runCatching { w.updateViewLayout(v, params) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val quick = System.currentTimeMillis() - downAt < 400
                    if (!moved && quick) {
                        onBallTapped()
                    } else {
                        // Persist the position, so it stays in place next time
                        Prefs.main(this@FloatingPlayService).edit()
                            .putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
                    }
                    return true
                }
            }
            return false
        }
    }

    private var myStateCb: ((VoiceSender.State) -> Unit)? = null
    private var myFinishCb: (() -> Unit)? = null

    private fun removeBall() {
        stopPulse()
        // Remove only the two callbacks we installed.
        // WARNING: we cannot write `VoiceSender.onState = null` directly: it is a **global single slot**,
        // MainViewModel subscribes to the same field too, and a blunt null would leave the settings page's "Playing..." never updating.
        if (myStateCb != null) { VoiceSender.onState = null; myStateCb = null }
        if (myFinishCb != null) { VoiceSender.onFinished = null; myFinishCb = null }
        ball?.let { b -> runCatching { wm?.removeView(b) } }
        ball = null
        label = null
        L.i("FloatingPlayService floating ball removed")
    }

    override fun onDestroy() {
        running = false
        removeBall()
        handler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onCreate() {
        super.onCreate()
        // round5: L.init moved to the normal path of onStartCommand (no new session log when recreated by the system)
        I18n.init(applicationContext)
        running = true
    }
}
