package com.taocrypt.micmask

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.taocrypt.micmask.inject.MicInjector

/** Foreground service: runs streaming RVC in the App process so it is not frozen by the system after switching to QQ/WeChat. */
class LiveService : Service() {

    companion object {
        private var pending: Pair<Triple<String, Float, (String) -> Unit>, Int>? = null
        private const val CH = "micmask_live"

        /**
         * round7 N12: startForegroundService was called but the service has not reached onStartCommand yet (startForeground not called).
         * stopService at this point makes the system throw ForegroundServiceDidNotStartInTimeException and the App crashes (OnePlus PJZ110: Basic Voice fails right at start, then repeated taps).
         */
        @Volatile private var starting = false
        @Volatile private var pendingStop = false

        fun start(ctx: Context, target: String, semis: Float, source: Int, status: (String) -> Unit) {
            pending = Triple(target, semis, status) to source
            if (!launch(ctx)) { pending = null; status(tr("启动失败：{0}", tr("请先打开 MicMask，再开始"))) }
        }

        /** Android 12+ refuses when the app has been off the screen for more than a few seconds */
        private fun launch(ctx: Context): Boolean {
            starting = true; pendingStop = false
            return runCatching { ctx.startForegroundService(Intent(ctx, LiveService::class.java)) }
                .onFailure { starting = false; L.w("LiveService: the system refused the foreground service: ${it.message}") }.isSuccess
        }

        fun stop(ctx: Context) {
            // startForeground not called yet: cannot stopService directly; note it, and let onStartCommand call startForeground first, then stopSelf
            if (starting) { pendingStop = true; pending = null; L.i("LiveService: stop received while starting, will stop after the foreground notification is posted"); return }
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }

        /** Basic Voice / sound card: only post the persistent notification (inference does not run in the App process) */
        fun notifyOnly(ctx: Context) {
            pending = null
            launch(ctx)
        }

        /** Notification "Stop" callback (set by the ViewModel, goes through the same stop flow as inside the App) */
        @Volatile var onStop: (() -> Unit)? = null
        @Volatile var running = false; private set

        /** Refresh the notification text and buttons after the floating window switch/mode changes */
        fun refresh(ctx: Context) {
            if (!running) return
            scheduleNotify(ctx.applicationContext)
        }

        /**
         * Debounced refresh: several notify calls in a short time get rate-limited by the system (about 5 per second) and the last one is dropped,
         * leaving the "enable/disable floating window" button on the old state. Post once after 300 ms and once more after 1200 ms.
         */
        private val ui by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
        private var appCtx: Context? = null
        private val doNotify = Runnable {
            val c = appCtx ?: return@Runnable
            if (running) runCatching { c.getSystemService(NotificationManager::class.java).notify(NID, build(c)) }
        }
        private val doNotifyLate = Runnable { doNotify.run() }

        private fun scheduleNotify(ctx: Context) {
            appCtx = ctx
            ui.removeCallbacks(doNotify); ui.removeCallbacks(doNotifyLate)
            ui.postDelayed(doNotify, 300)
            ui.postDelayed(doNotifyLate, 1200)
        }

        private const val NID = 42

        private fun build(ctx: Context): Notification {
            val mode = MicInjector.modeLabel ?: tr("实时变声")
            val open = PendingIntent.getActivity(ctx, 10, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(ctx, 11, Intent(ctx, LiveService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
            val b = Notification.Builder(ctx, CH)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(tr("{0} 运行中", mode))
                .setContentText(MicInjector.alarmLine.ifEmpty { tr("点「停止」结束，或回到 App 点当前模式的「停止」") })
                .setContentIntent(open)
                .setOngoing(true)
            val fl = PendingIntent.getService(ctx, 12, Intent(ctx, LiveService::class.java).setAction("float"), PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, if (LiveFloatService.running) tr("关闭悬浮窗") else tr("开启悬浮窗"), fl).build())
            b.addAction(Notification.Action.Builder(null, tr("停止"), stop).build())
            return b.build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        L.init(applicationContext)
        I18n.init(applicationContext)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, tr("实时变声"), NotificationManager.IMPORTANCE_LOW))
        // round7 N12: first thing, post the foreground notification (startForeground must be called as soon as possible after startForegroundService, otherwise it crashes)
        runCatching { goForeground() }.onFailure { L.w("LiveService: failed to post the foreground notification: ${it.message}") }
        starting = false
        if (pendingStop) {
            pendingStop = false; pending = null
            L.i("LiveService: stop was received before start, stopping right after the foreground notification is posted")
            stopSelf(); return START_NOT_STICKY
        }
        when (intent?.action) {
            "stop" -> {
                val f = onStop
                if (f != null) android.os.Handler(mainLooper).post { f() } else MicInjector.stopLive(applicationContext)
                stopSelf(); return START_NOT_STICKY
            }
            "float" -> {
                if (LiveFloatService.running) {
                    Prefs.main(applicationContext).edit().putBoolean("lf_on", false).apply()
                    LiveFloatService.toggle(applicationContext, false)
                } else if (FloatingPlayService.canDraw(this)) {
                    Prefs.main(applicationContext).edit().putBoolean("lf_on", true).apply()
                    LiveFloatService.toggle(applicationContext, true)
                } else {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                }
                return START_NOT_STICKY
            }
        }
        running = true
        // The floating window may be created before/after the notification: refresh once more after a delay; the button text follows LiveFloatService.running
        scheduleNotify(applicationContext)

        val p = pending ?: return START_NOT_STICKY
        pending = null
        val (target, semis, status) = p.first
        val source = p.second
        startWork(target, semis, status, source)
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val n = build(this)
        // System permission mode: the real mic is recorded in the App process, and going to the background needs a microphone-type foreground service so the system does not mute it (Android 11+).
        // Other modes still use only mediaPlayback (recording is in the shell process), not entered here
        if (Build.VERSION.SDK_INT >= 30 && MicInjector.local && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            runCatching { startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
                .onFailure { L.w("System permission mode: microphone foreground service failed to start (${it.message}), falling back to the media playback type; recording may be muted after switching to the background"); startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }
        } else if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NID, n)
    }

    private fun startWork(target: String, semis: Float, status: (String) -> Unit, source: Int) {
        Thread {
            val main = android.os.Handler(mainLooper)
            try {
                if (!MicInjector.shizukuGranted()) { main.post { status(MicInjector.notReadyMsg()) }; stopSelf(); return@Thread }
                main.post { status(tr("把模型交给注入服务…")) }
                val names = ModelStore.liveNames(applicationContext)
                val err = MicInjector.sendLiveModels(applicationContext, names)
                if (err != null) throw IllegalStateException(tr("传模型失败：{0}", err))
                // Inference runs in the shell process: when the App goes to the background the system throttles/freezes it (11~28 s stalls have appeared in the log), the shell process does not
                MicInjector.startLive(applicationContext, target, semis,
                    source, external = true,
                    primeMs = LivePrime.forTier(Prefs.main(applicationContext).getInt("ai_tier", 0)), rvcInShell = true) { msg ->
                    status(msg)
                    if (!MicInjector.liveOn) stopSelf()
                }
            } catch (t: Throwable) {
                L.e("LiveService", t)
                main.post { status(tr("启动失败：{0}", t.message)) }
                stopSelf()
            }
        }.start()
    }

    override fun onDestroy() {
        running = false
        runCatching { QuickStart.refreshWidgets(applicationContext) }
        super.onDestroy()
    }
}
