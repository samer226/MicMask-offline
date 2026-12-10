package com.taocrypt.micmask.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.taocrypt.micmask.I18n
import com.taocrypt.micmask.L
import com.taocrypt.micmask.MainActivity
import com.taocrypt.micmask.R
import com.taocrypt.micmask.tr

/**
 * Link foreground service: network send/receive runs in the app process; it keeps the system from freezing it after switching to QQ/WeChat/games.
 * Types mediaPlayback (receive playback / injection) + microphone (when voice changing is off the app records the raw mic itself to send; added only with record permission);
 * if both are denied, fall back to dataSync (keeps only network send/receive alive).
 *
 * alpha.31 (fixes ForegroundServiceDidNotStartInTimeException, user log crash-1104: auto-connect failed after 7 ms → the foreground service was
 * stopService'd before startForeground, 6 crashes in 40 s):
 * - On every path of onCreate / onStartCommand the first thing is [ensureForeground] (including the stop action, repeated start, bad arguments);
 * - startForeground itself throws: step down the types one by one; if all fail, log and stopSelf, no crash;
 * - Start/stop goes through [LinkFgGate] (main thread): already in foreground → only a plain refresh intent; not yet in foreground → no stopService (it stops itself once in foreground);
 *   a stop right after reaching foreground is delayed 1.5 s; repeated short lives back off 1 s…30 s; no more repeated startForegroundService.
 */
class LinkService : Service() {
    companion object {
        private const val CH = "micmask_link"
        private const val NID = 43
        private const val ACTION_REFRESH = "refresh"
        private val main by lazy { Handler(Looper.getMainLooper()) }
        /** Read and written on the main thread only */
        private val gate = LinkFgGate()
        private var app: Context? = null
        private val timer = Runnable { app?.let { act(it, gate.onTimer(SystemClock.uptimeMillis())) } }

        fun start(ctx: Context) { val c = ctx.applicationContext; main.post { app = c; act(c, gate.onStartRequest(SystemClock.uptimeMillis())) } }
        fun stop(ctx: Context) { val c = ctx.applicationContext; main.post { app = c; act(c, gate.onStopRequest(SystemClock.uptimeMillis())) } }

        private fun act(c: Context, a: LinkFgGate.Action) {
            main.removeCallbacks(timer)
            when (a) {
                LinkFgGate.Action.START_FG -> runCatching { c.startForegroundService(Intent(c, LinkService::class.java)) }
                    .onFailure { gate.onForegroundFailed(SystemClock.uptimeMillis()); L.w("Link: foreground service failed to start ${it.message}") }
                // Already in foreground: a plain intent only refreshes the notification (with a foreground service the app is not in background, startService is allowed)
                LinkFgGate.Action.REFRESH -> runCatching { c.startService(Intent(c, LinkService::class.java).setAction(ACTION_REFRESH)) }
                    .onFailure { L.w("Link: failed to refresh the foreground notification ${it.message}") }
                LinkFgGate.Action.STOP -> runCatching { c.stopService(Intent(c, LinkService::class.java)) }
                LinkFgGate.Action.SCHEDULE -> {
                    val wait = (gate.timerAt - SystemClock.uptimeMillis()).coerceAtLeast(0)
                    if (gate.want && gate.backoffMs() > 0) L.i("Link: foreground service stopped quickly ${gate.shortLived} times in a row, starting again in ${wait}ms (backoff)")
                    main.postDelayed(timer, wait)
                }
                LinkFgGate.Action.NONE, LinkFgGate.Action.STOP_SELF -> {}
            }
        }
    }

    private var lastType = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // First thing: go to foreground (whatever onStartCommand brings next)
        ensureForeground("onCreate")
    }

    override fun onDestroy() {
        L.i("Link: foreground service stopped")
        val a = gate.onDestroyed(SystemClock.uptimeMillis())
        app?.let { act(it, a) }
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // First thing: go to foreground. Repeated start / stop action / bad arguments (null intent) all go to foreground first, then do anything else
        if (!ensureForeground("onStartCommand")) return START_NOT_STICKY
        runCatching {
            if (intent?.action == "stop") { LinkHub.stopSend(); LinkHub.stopReceive(); stopSelf(); return START_NOT_STICKY }
        }.onFailure { L.w("Link: failed to stop send/receive ${it.message}"); stopSelf(); return START_NOT_STICKY }
        // The gate says it is no longer needed (connection failed / closed after the start request): stop after going to foreground, so the system sees no timeout
        if (!gate.want) { L.i("Link: send/receive already ended when the foreground service started, stopping now"); stopSelf() }
        return START_NOT_STICKY
    }

    /** Go to foreground: on notification or type errors step down one level at a time; if all fail, log, stopSelf and return false (no throw, no crash) */
    private fun ensureForeground(from: String): Boolean {
        runCatching { L.init(applicationContext); I18n.init(applicationContext) }
        val n = runCatching { buildNotification() }.getOrElse { e ->
            L.w("Link: building the notification failed (${e.message}), using a simplified notification")
            runCatching { minimalNotification() }.getOrNull()
        }
        val type = if (n == null) null else startWithFallback(n)
        val now = SystemClock.uptimeMillis()
        if (type == null) {
            L.w("Link: foreground service failed to start with every type ($from), stopping the service")
            gate.onForegroundFailed(now)
            runCatching { stopSelf() }
            return false
        }
        if (type != lastType) { lastType = type; L.i("Link: foreground service $type ($from)") }
        if (gate.onForegroundUp(now) == LinkFgGate.Action.STOP_SELF && from == "onCreate") {
            // onStartCommand checks again right after this and calls stopSelf; just note it here
            L.i("Link: send/receive already ended when the foreground service reached foreground, will stop now")
        }
        return true
    }

    /** Try mediaPlayback|microphone (with record permission) → mediaPlayback → dataSync in turn; no type before Android 10. Returns the actual type, null if all fail */
    private fun startWithFallback(n: Notification): String? {
        if (Build.VERSION.SDK_INT < 29) return runCatching { startForeground(NID, n); "legacy" }
            .getOrElse { L.w("Link: foreground service failed to start: ${it.message}"); null }
        val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val tries = buildList {
            if (Build.VERSION.SDK_INT >= 30 && mic) add("mediaPlayback|microphone" to (ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE))
            add("mediaPlayback" to ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            add("dataSync" to ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
        if (!mic) L.i("Link: no record permission, foreground service without the microphone type")
        for ((name, t) in tries) {
            val r = runCatching { startForeground(NID, n, t) }
            if (r.isSuccess) return name
            L.w("Link: foreground service ($name) denied: ${r.exceptionOrNull()?.javaClass?.simpleName} ${r.exceptionOrNull()?.message}, stepping down")
        }
        return null
    }

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, tr("传音"), NotificationManager.IMPORTANCE_LOW))
    }

    private fun minimalNotification(): Notification {
        channel()
        return Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify).setContentTitle(tr("传音")).setOngoing(true).build()
    }

    private fun buildNotification(): Notification {
        channel()
        val open = PendingIntent.getActivity(this, 20, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 21, Intent(this, LinkService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val st = LinkHub.state.value
        val what = listOfNotNull(if (st.txOn) tr("发送中") else null, if (st.rxOn) tr("接收中") else null).joinToString(" · ").ifEmpty { tr("传音") }
        // Round 6: as an inference node the notification says "voice changing for X" (type is still mediaPlayback: the node streams the voice-changed result back as audio in real time)
        val node = st.vcServing.isNotEmpty() && st.vcNode
        val crypto = listOf(st.txCrypto, st.rxCrypto).firstOrNull { it.isNotEmpty() }
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(if (node) tr("正在为「{0}」变声", st.vcServing) else tr("传音 {0}", what))
            .setContentText(if (LinkHub.proto != LinkHub.PROTO_MM) tr("局域网明文传输，请只在可信网络使用")
                else if (crypto != null && crypto != tr("已加密")) tr("MicMask 自有协议，音频{0}", crypto) else tr("MicMask 自有协议，已加密"))
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, tr("停止"), stop).build())
            .build()
    }
}
