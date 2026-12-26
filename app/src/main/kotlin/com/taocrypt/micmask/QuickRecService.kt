package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.taocrypt.micmask.ui2.MicMaskTheme
import kotlinx.coroutines.flow.MutableStateFlow
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * Quick recording (feat/meanvc2 P3): a system floating window that can be dragged (start / stop / timer / done / close); when finished the WAV goes back to the caller.
 * Reusable: Extract voice, "Add sound" of the sound packs and "Import" of the local audio all use it; [QuickRec.target] tells the callers apart, and the result reaches MainViewModel through [QuickRec.result].
 *
 * Recording sources:
 *  - microphone: AudioRecord (MIC) in the app process, 48 kHz mono 16 bit;
 *  - sound that other apps are playing (Android 10+): MediaProjection + AudioPlaybackCaptureConfiguration (media / game / unknown usage),
 *    the user has to allow "screen recording" (only the sound is taken, no picture). Apps that forbid capturing (allowAudioPlaybackCapture=false / setAllowedCapturePolicy,
 *    calls and other usages than MEDIA/GAME/UNKNOWN; Douyin does this, as measured) give all zeros; after 3 s of silence in a row the window says so in the error color and offers a "Use microphone" button,
 *    and a recording that is completely silent isn't handed back ("Done" is hidden, only "Record again" and "Use microphone" stay). "Use microphone" [switchToMic]: drops this recording, releases the MediaProjection,
 *    switches the source to the microphone and goes back to waiting (doesn't start by itself).
 *    At start / stop the audio being played (usage / contentType / capture policy) is logged. Recorded in stereo, written to disk as mono. Android 9 and older only have the microphone.
 * Foreground service type: microphone = microphone, system sound = mediaProjection (since Android 14 the service must already be a foreground service of this type before it gets the MediaProjection).
 * The floating window permission is checked with [FloatingPlayService.canDraw] (the three ways of OverlayPerm).
 *
 * Screen: ComposeView + the same Miuix theme as the app ([MicMaskTheme]: light / dark, dynamic color, main color and pure black follow the "Appearance" settings),
 * Miuix Card / Text / Button + Material Icons Outlined; a Service has no Activity, so [OverlayOwner] provides lifecycle and saved state for the view tree.
 * Dragging is handled by the outer [DragFrame]: it only takes over once the finger moved farther than the touch slop, so tapping a button doesn't drag.
 */
class QuickRecService : Service() {
    companion object {
        private const val EXTRA_SRC = "src"
        private const val EXTRA_TARGET = "target"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_CLOSE = "com.taocrypt.micmask.action.QUICKREC_CLOSE"
        private const val CH_ID = "micmask_quickrec"
        private const val CH_NAME = "快捷录音"
        private const val NOTI_ID = 0xA772
        const val SR = 48000
        /** at most 5 minutes */
        const val MAX_MS = 5 * 60_000L
        /** at least 1 second before it can be finished */
        const val MIN_MS = 1000L

        @Volatile var running = false; private set

        /** Starts the floating window. [src] 0 microphone / 1 sound of other apps (needs [code]/[data] = result of the screen recording permission) */
        fun start(ctx: Context, target: String, src: Int, code: Int = 0, data: Intent? = null) {
            val i = Intent(ctx, QuickRecService::class.java).putExtra(EXTRA_TARGET, target).putExtra(EXTRA_SRC, src)
            if (data != null) i.putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
            runCatching { ctx.startForegroundService(i) }.onFailure { L.w("quick recorder: start failed ${it.message}"); Toast.makeText(ctx, tr("快捷录音启动失败：{0}", it.message ?: ""), Toast.LENGTH_LONG).show() }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var root: View? = null
    private var owner: OverlayOwner? = null

    // State of the floating window (changed only on the main thread, Compose redraws by itself)
    /** 0 not started / 1 recording / 2 stopped */
    private var phase by mutableIntStateOf(0)
    private var timeText by mutableStateOf("00:00")
    private var hintText by mutableStateOf("")
    /** Hint line in the warning color (silence / too short / start failed) */
    private var hintWarn by mutableStateOf(false)
    private var doneOk by mutableStateOf(false)
    /** Recording other apps gave silence (3 s in a row while recording / peak 0 for the whole recording after stopping): show the "Use microphone" button */
    private var canSwitch by mutableStateOf(false)

    private var target = ""
    /** 0 microphone / 1 sound of other apps; Compose state (the title follows it), changed only on the main thread */
    private var src by mutableIntStateOf(0)
    private var projection: MediaProjection? = null
    @Volatile private var recording = false
    @Volatile private var recMs = 0L
    @Volatile private var peak = 0
    @Volatile private var silentMs = 0L
    /** Channels of this recording (system sound is recorded in stereo and written as mono; microphone mono) */
    private var recCh = 1
    /** Audio being played when the recording started (usage / contentType / capture policy); logged with the peak at the stop, to find out why a recording is all zero */
    private var playingAtStart = ""
    /** The notice about continuous silence was already logged (once per recording) */
    private var silentLogged = false
    private var th: Thread? = null
    private var out: File? = null
    /** test15: this floating-window recording mixes in the backing track (when the switch is on, the injection process is changing voice and a backing source is available); the mic source then takes the raw mic via the injection process (the app's mic is occupied by injection) */
    private var mixAcc by mutableStateOf(false)
    /** Backing return stream interrupted (voice change stopped / the injection process closed the tap) */
    @Volatile private var mixLost = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); L.init(applicationContext); I18n.init(applicationContext); running = true }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) { close(false); return START_NOT_STICKY }
        if (root != null) { Toast.makeText(this, tr("快捷录音悬浮窗已经开着"), Toast.LENGTH_SHORT).show(); return START_NOT_STICKY }
        target = intent?.getStringExtra(EXTRA_TARGET) ?: ""
        src = intent?.getIntExtra(EXTRA_SRC, 0) ?: 0
        if (src == 1 && Build.VERSION.SDK_INT < 29) src = 0
        mixAcc = QuickRec.mixPref(this) && QuickRec.mixBlock(src) == null
        try { startFg() } catch (t: Throwable) {
            L.e("quick recorder: starting the foreground service failed", t); Toast.makeText(this, tr("快捷录音启动失败：{0}", t.message ?: ""), Toast.LENGTH_LONG).show(); stopSelf(); return START_NOT_STICKY
        }
        if (src == 1) {
            val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
            @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
            projection = runCatching {
                (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data!!)
            }.onFailure { L.e("quick recorder: couldn't get the MediaProjection", it) }.getOrNull()
            if (projection == null) { Toast.makeText(this, tr("没有拿到录制授权，无法录其他 App 的声音"), Toast.LENGTH_LONG).show(); close(false); return START_NOT_STICKY }
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { L.i("quick recorder: the system stopped the MediaProjection"); h.post { if (recording) stopRec() } }
            }, h)
        }
        if (!FloatingPlayService.canDraw(this, "快捷录音")) {
            Toast.makeText(this, tr("请先授予「显示在其他应用上层」权限"), Toast.LENGTH_LONG).show(); close(false); return START_NOT_STICKY
        }
        addWindow()
        L.i("quick recorder: floating window shown (opened from $target, source ${if (src == 1) "the sound of other apps" else "the microphone"})")
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_ID, tr(CH_NAME), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val close = PendingIntent.getService(this, 2, Intent(this, QuickRecService::class.java).setAction(ACTION_CLOSE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_ID).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("快捷录音悬浮窗已开启"))
            .setContentText(if (src == 1) tr("录其他 App 正在播放的声音，录完点「完成」回到 MicMask") else tr("录麦克风，录完点「完成」回到 MicMask"))
            .addAction(Notification.Action.Builder(null, tr("关闭"), close).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            // Recording the system sound needs RECORD_AUDIO too, so declare microphone as well
            val type = if (src == 1) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTI_ID, n, type)
        } else startForeground(NOTI_ID, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addWindow() {
        val w = getSystemService(Context.WINDOW_SERVICE) as WindowManager; wm = w
        phase = 0; timeText = "00:00"; hintText = tr("点「开始」录音"); hintWarn = false; doneOk = false; canSwitch = false
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            val sp = Prefs.main(applicationContext); x = sp.getInt("qrec_x", dp(24)); y = sp.getInt("qrec_y", dp(200))
        }
        val o = OverlayOwner().also { it.create() }; owner = o
        val frame = DragFrame(this, w, p)
        frame.setViewTreeLifecycleOwner(o); frame.setViewTreeSavedStateRegistryOwner(o); frame.setViewTreeViewModelStoreOwner(o)
        frame.addView(ComposeView(this).apply { setContent { MicMaskTheme(this@QuickRecService) { Panel() } } },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        runCatching { w.addView(frame, p) }.onFailure {
            L.e("quick recorder: adding the floating window failed", it); Toast.makeText(this, tr("悬浮窗添加失败：{0}", it.message), Toast.LENGTH_LONG).show(); close(false); return
        }
        root = frame
    }

    /** Outer container: takes over as a drag only beyond the touch slop (the button inside gets CANCEL, so no accidental tap); remembers the position when released */
    @SuppressLint("ViewConstructor")
    private inner class DragFrame(ctx: Context, val w: WindowManager, val p: WindowManager.LayoutParams) : FrameLayout(ctx) {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var dx = 0f; private var dy = 0f; private var sx = 0; private var sy = 0; private var dragging = false
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = p.x; sy = p.y; dragging = false }
                MotionEvent.ACTION_MOVE -> if (!dragging && (abs(e.rawX - dx) > slop || abs(e.rawY - dy) > slop)) dragging = true
            }
            return dragging
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = p.x; sy = p.y }
                MotionEvent.ACTION_MOVE -> { dragging = true; p.x = sx + (e.rawX - dx).toInt(); p.y = sy + (e.rawY - dy).toInt(); runCatching { w.updateViewLayout(this, p) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) Prefs.main(applicationContext).edit().putInt("qrec_x", p.x).putInt("qrec_y", p.y).apply()
                    dragging = false
                }
            }
            return true
        }
    }

    /** Content of the floating window: a Miuix card like in the app */
    @Composable
    private fun Panel() {
        val cs = MiuixTheme.colorScheme
        val shape = RoundedCornerShape(16.dp)
        val summary = cs.onSurfaceVariantSummary
        val recRed = Color(0xFFE5484D)
        // 8dp outside for the shadow
        Box(Modifier.padding(8.dp)) {
            Card(Modifier.width(232.dp).shadow(6.dp, shape).border(0.5.dp, cs.dividerLine, shape), cornerRadius = 16.dp,
                insideMargin = PaddingValues(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 12.dp)) {
                // Title line: recording dot + source + close
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (phase == 1) {
                        val t = rememberInfiniteTransition(label = "dot")
                        val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dotA")
                        Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(recRed))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text((if (src == 1) tr("录其他 App 的声音") else tr("录麦克风")) + (if (mixAcc) " · " + tr("混入伴奏") else ""), Modifier.weight(1f), fontSize = 13.sp, color = summary, maxLines = 1)
                    IconButton(onClick = { close(false) }, minWidth = 36.dp, minHeight = 36.dp) {
                        Icon(Icons.Outlined.Close, tr("关闭"), Modifier.size(18.dp), tint = summary)
                    }
                }
                PanelBody {
                    Text(timeText, Modifier.fillMaxWidth(), fontSize = 30.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        color = if (phase == 1) cs.primary else cs.onSurface,
                        style = MiuixTheme.textStyles.main.copy(fontFeatureSettings = "tnum"))
                    Text(hintText, Modifier.fillMaxWidth().padding(top = 2.dp), fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center,
                        color = if (hintWarn) cs.error else summary)
                    // Silence from another app: a secondary button "Use microphone" below the hint line
                    if (canSwitch && src == 1) {
                        PanelBtn(Icons.Outlined.Mic, tr("改用麦克风"), false, true, Modifier.fillMaxWidth().padding(top = 8.dp)) { switchToMic() }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = if (canSwitch && src == 1) 8.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val recPrimary = phase != 2 || !doneOk
                        when (phase) {
                            1 -> PanelBtn(Icons.Outlined.Stop, tr("停止"), true, true, Modifier.weight(1f)) { stopRec() }
                            2 -> PanelBtn(Icons.Outlined.Refresh, tr("重录"), recPrimary, true, Modifier.weight(1f)) { startRec() }
                            else -> PanelBtn(Icons.Outlined.Mic, tr("开始"), true, true, Modifier.weight(1f)) { startRec() }
                        }
                        // If the recording of other apps is silent after stopping: no "Done", only "Record again" and the "Use microphone" above
                        if (!(phase == 2 && canSwitch && src == 1))
                            PanelBtn(Icons.Outlined.Check, tr("完成"), phase == 2 && doneOk, doneOk && phase != 1, Modifier.weight(1f)) { finish() }
                    }
                }
            }
        }
    }

    /** Right margin in line with the close button of the title (the card has only 6dp at its end, filled up to 14dp for the content) */
    @Composable
    private fun PanelBody(content: @Composable () -> Unit) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(end = 8.dp)) { content() }
    }

    @Composable
    private fun PanelBtn(icon: ImageVector, text: String, primary: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
        val colors = if (primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors()
        Button(onClick = onClick, modifier = modifier, enabled = enabled, colors = colors, minWidth = 0.dp, minHeight = 38.dp,
            insideMargin = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            val fg = when {
                !enabled -> if (primary) MiuixTheme.colorScheme.disabledOnPrimaryButton else MiuixTheme.colorScheme.disabledOnSecondaryVariant
                primary -> MiuixTheme.colorScheme.onPrimary
                else -> MiuixTheme.colorScheme.onSecondaryVariant
            }
            Icon(icon, null, Modifier.size(18.dp), tint = fg)
            Spacer(Modifier.width(4.dp))
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
        }
    }

    /**
     * Recording the system sound (MediaProjection): only USAGE_MEDIA / GAME / UNKNOWN can be matched, since the system lets AudioPlaybackCapture capture only these three;
     * other usages (call, alarm, notification, navigation, assistant and so on) aren't captured even with addMatchingUsage (and some system versions throw IllegalArgumentException), so they aren't added.
     * Channels: the system sound is recorded in stereo (as scrcpy and others do, to avoid mono submix problems of some ROMs), mixed to mono after reading and then written; mono as a fallback if that fails.
     */
    @SuppressLint("MissingPermission")
    private fun buildRecord(ch: Int): AudioRecord {
        val mask = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SR).setChannelMask(mask).build()
        val min = AudioRecord.getMinBufferSize(SR, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(SR / 5 * ch)
        val b = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(min * 2)
        val pj = projection
        if (src == 1 && pj != null && Build.VERSION.SDK_INT >= 29) {
            b.setAudioPlaybackCaptureConfig(AudioPlaybackCaptureConfiguration.Builder(pj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build())
        } else b.setAudioSource(MediaRecorder.AudioSource.MIC)
        return b.build()
    }

    /** System sound: stereo first, mono if it can't be built / isn't initialized; microphone always mono */
    private fun openRecord(): AudioRecord {
        if (src == 1) {
            val st = runCatching { buildRecord(2) }.onFailure { L.w("quick recorder: creating the stereo AudioRecord failed (${it.message}), using mono") }.getOrNull()
            if (st != null && st.state == AudioRecord.STATE_INITIALIZED) { recCh = 2; return st }
            st?.release()
        }
        recCh = 1
        return buildRecord(1)
    }

    /** Audio being played now: usage / contentType / capture policy (a non-system app gets anonymized copies without the package name, but the attributes are there) */
    private fun playingDesc(): String = runCatching {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val l = am.activePlaybackConfigurations
        if (l.isEmpty()) "none" else l.joinToString("; ") { c ->
            val a = c.audioAttributes
            val cap = if (Build.VERSION.SDK_INT >= 29) when (a.allowedCapturePolicy) {
                AudioAttributes.ALLOW_CAPTURE_BY_ALL -> "capture allowed"
                AudioAttributes.ALLOW_CAPTURE_BY_SYSTEM -> "only the system may capture"
                AudioAttributes.ALLOW_CAPTURE_BY_NONE -> "capture forbidden"
                else -> "capture policy ${a.allowedCapturePolicy}"
            } else "-"
            "usage=${usageName(a.usage)} content=${a.contentType} $cap"
        }
    }.getOrElse { "couldn't be read: ${it.message}" }

    private fun usageName(u: Int): String = when (u) {
        AudioAttributes.USAGE_UNKNOWN -> "UNKNOWN"; AudioAttributes.USAGE_MEDIA -> "MEDIA"; AudioAttributes.USAGE_GAME -> "GAME"
        AudioAttributes.USAGE_VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"; AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> "VOICE_COMM_SIGNALLING"
        AudioAttributes.USAGE_ALARM -> "ALARM"; AudioAttributes.USAGE_NOTIFICATION -> "NOTIFICATION"; AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> "RINGTONE"
        AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY -> "ACCESSIBILITY"; AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "NAVIGATION"
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "SONIFICATION"; AudioAttributes.USAGE_ASSISTANT -> "ASSISTANT"
        else -> u.toString()
    }

    private fun startRec() {
        if (recording) return
        // With the backing track: check again that voice changing still runs and there is a source (it may have stopped since the window opened)
        if (mixAcc && QuickRec.mixBlock(src) != null) {
            if (src == 0) { hintText = QuickRec.mixBlock(src) ?: ""; hintWarn = true; return }
            mixAcc = false
        }
        // Backing track + microphone: no AudioRecord of the app, both come from the same block of the injection process (so they are aligned)
        val viaInj = mixAcc && src == 0
        val rec: AudioRecord? = if (viaInj) { recCh = 1; null } else {
            val r = runCatching { openRecord() }.getOrElse { L.e("quick recorder: creating the AudioRecord failed", it); hintText = tr("录音启动失败：{0}", it.message ?: ""); hintWarn = true; return }
            if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); hintText = tr("录音启动失败：麦克风可能被占用"); hintWarn = true; return }
            r
        }
        val mix = mixAcc
        mixLost = false
        val dir = File(cacheDir, "quickrec").apply { mkdirs(); listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() } }
        val f = File(dir, tr("快捷录音") + " " + java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date()) + ".wav")
        out = f; recMs = 0; peak = 0; silentMs = 0; silentLogged = false; recording = true
        val ch = recCh
        playingAtStart = if (src == 1) playingDesc() else ""
        phase = 1; doneOk = false; canSwitch = false; timeText = "00:00"; hintWarn = false
        hintText = if (src == 1) tr("正在录其他 App 的声音…") else tr("正在录麦克风…")
        th = Thread({
            var bytes = 0L
            val inj = com.taocrypt.micmask.inject.MicInjector
            try {
                if (mix) {
                    val r = inj.accRecStart(MAX_MS + 15_000L, viaInj)
                    if (r == null) { mixLost = true; L.w("Quick record: the injection process does not support / refused returning the backing track (old version or voice change stopped)") }
                    else L.i("Quick record: mix in backing track on (${if (viaInj) "real microphone + backing track through the injection process" else "backing track through the injection process"}, backing source ${r.second}, estimated delay ${r.first}ms, inferred)")
                }
                if (mix && viaInj && mixLost) return@Thread
                RandomAccessFile(f, "rw").use { raf ->
                    raf.setLength(0); raf.write(ByteArray(44))
                    // Reads 20 ms at a time; in stereo buf is interleaved by frame (L R L R…) and mixed to mono before writing
                    val blk = if (viaInj) SR / 5 else SR / 50
                    val buf = ShortArray(SR / 50 * ch); val mono = ShortArray(blk); val bb = ByteArray(blk * 2)
                    // Sound of other apps + backing track: the backing track arrives at its own pace, so it goes through a small FIFO
                    val fifo = if (mix && !viaInj) com.taocrypt.micmask.inject.ShortRing(SR) else null
                    val accB = ShortArray(SR / 50)
                    var idleMs = 0L
                    rec?.startRecording()
                    while (recording && recMs < MAX_MS) {
                        var n: Int
                        var pk: Int
                        if (viaInj) {
                            val c = inj.accRecPull(blk)
                            if (c == null || (!c.on && c.acc.isEmpty())) { mixLost = true; L.w("quick recorder: the backing track stopped coming (${c?.stopReason ?: "binder"})"); break }
                            n = c.acc.size
                            if (n == 0) { idleMs += 20; if (idleMs > 2000) { mixLost = true; L.w("quick recorder: no sound from the injection process for 2 s, stopping"); break }; Thread.sleep(20); continue }
                            idleMs = 0
                            pk = com.taocrypt.micmask.inject.AccRecMix.mix(c.mic ?: ShortArray(n), c.acc, n, mono, n)
                        } else {
                            val r = rec!!
                            val got = r.read(buf, 0, buf.size)
                            if (got <= 0) { if (got < 0) { L.w("quick recorder: read=$got"); break }; continue }
                            n = got / ch
                            if (n == 0) continue
                            for (i in 0 until n) mono[i] = if (ch == 2) ((buf[2 * i].toInt() + buf[2 * i + 1].toInt()) shr 1).toShort() else buf[i]
                            if (fifo != null && !mixLost) {
                                val c = inj.accRecPull(SR / 10)
                                if (c == null || !c.on) { mixLost = true; L.w("quick recorder: the backing track stopped coming, recording goes on without it") }
                                else if (c.acc.isNotEmpty()) fifo.write(c.acc, 0, c.acc.size)
                            }
                            val k = if (fifo != null) fifo.read(accB, 0, minOf(n, fifo.size())) else 0
                            pk = com.taocrypt.micmask.inject.AccRecMix.mix(mono, if (k > 0) accB else null, k, mono, n)
                            // Peak and silence are still judged by what was recorded (the backing track doesn't count as "something was recorded")
                            if (ch == 2) { pk = 0; for (i in 0 until n * 2) { val a = abs(buf[i].toInt()); if (a > pk) pk = a } }
                            else if (k > 0) { pk = 0; for (i in 0 until n) { val a = abs(buf[i].toInt()); if (a > pk) pk = a } }
                        }
                        for (i in 0 until n) { val v = mono[i].toInt(); bb[2 * i] = (v and 0xff).toByte(); bb[2 * i + 1] = ((v shr 8) and 0xff).toByte() }
                        raf.write(bb, 0, n * 2); bytes += n * 2
                        if (pk > peak) peak = pk
                        silentMs = if (pk < 4) silentMs + n * 1000L / SR else 0
                        recMs = bytes / 2 * 1000 / SR
                        if (viaInj) Thread.sleep(20)
                    }
                    wavHeader(raf, bytes)
                }
            } catch (t: Throwable) { L.e("quick recorder: error in the recording thread", t) }
            finally {
                rec?.let { runCatching { it.stop() }; it.release() }
                if (mix) runCatching { inj.accRecStop() }
            }
            if (recMs >= MAX_MS) h.post { if (recording) stopRec() }
            else if (mix && viaInj && mixLost) h.post { if (recording) { stopRec(); hintText = tr("变声已停止，伴奏回传中断，录音已停止"); hintWarn = true } }
        }, "quickrec").apply { start() }
        tick()
        L.i("quick recorder: recording → ${f.name} (${if (src == 1) "the sound of other apps" else "the microphone"}, ${SR / 1000}k ${if (ch == 2) "stereo→mono" else "mono"}${if (mix) ", with the backing track" else ""})")
        if (src == 1) L.i("quick recorder: playing at the start: $playingAtStart")
    }

    /** Fills in the 44-byte WAV header (PCM 16 bit mono [SR]) */
    private fun wavHeader(raf: RandomAccessFile, pcm: Long) {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + pcm).toInt()); b.put("WAVEfmt ".toByteArray()); b.putInt(16)
        b.putShort(1); b.putShort(1); b.putInt(SR); b.putInt(SR * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(pcm.toInt())
        raf.seek(0); raf.write(b.array())
    }

    private fun tick() {
        if (!recording) return
        val s = recMs / 1000
        timeText = "%02d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
        // 3 s of silence in a row (blocks of 20 ms, each peak < 4) → hint line in the error color
        if (src == 1 && silentMs >= 3000) {
            hintText = tr("没有录到声音：抖音等 App 禁止录制，可切换到麦克风录音"); hintWarn = true; canSwitch = true
            if (!silentLogged) { silentLogged = true; L.w("quick recorder: silent for ${silentMs}ms, playing right now: ${playingDesc()}") }
        }
        else if (src == 1) { hintText = tr("正在录其他 App 的声音…"); hintWarn = false; canSwitch = false }
        h.postDelayed({ tick() }, 200)
    }

    private fun stopRec() {
        if (!recording) return
        recording = false
        runCatching { th?.join(1500) }; th = null
        val ok = recMs >= MIN_MS
        // Whole recording of other apps silent (peak < 4, 0 as measured when capturing is forbidden): can't be finished, offer "Use microphone"
        val silentAll = src == 1 && peak < 4
        phase = 2; doneOk = ok && !silentAll; canSwitch = silentAll
        val s = recMs / 1000
        timeText = "%02d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
        hintWarn = !ok || peak < 4
        hintText = when {
            !ok -> tr("太短了，至少录 1 秒")
            silentAll -> tr("没有录到声音：抖音等 App 禁止录制，可切换到麦克风录音")
            peak < 4 -> tr("录到的全是静音：正在播放的 App 可能禁止录制它的声音，重录或改用麦克风")
            else -> tr("已录 {0} 秒，点「完成」回到 MicMask", s)
        }
        if (src == 1) L.i("quick recorder: stopped after ${recMs}ms, peak $peak (${recCh} channels); playing at the start: $playingAtStart; playing at the stop: ${playingDesc()}")
        else L.i("quick recorder: stopped after ${recMs}ms, peak $peak")
    }

    /**
     * "Use microphone": stops and drops the current recording (deletes the temporary WAV, hands nothing back), releases the MediaProjection, switches the source to the microphone, leaves only microphone as the foreground service type,
     * and the window goes back to waiting for "Start". Doesn't start recording by itself. (The callers have no "preferred source" setting; it is chosen in the dialog each time, so only this service's source changes.)
     */
    private fun switchToMic() {
        if (src != 1) return
        val reasonMs = if (recording) silentMs else recMs
        if (recording) { recording = false; runCatching { th?.join(1500) }; th = null }
        out?.delete(); out = null
        L.i("quick recorder: the user switched to the microphone (reason: silent for ${reasonMs}ms)")
        // Clear projection before stop: recording is already false in the onStop callback, so stopRec isn't called again
        val pj = projection; projection = null
        runCatching { pj?.stop() }.onFailure { L.w("quick recorder: releasing the MediaProjection failed ${it.message}") }
        src = 0
        // startForeground again: only microphone as type, and the notification talks about the microphone
        runCatching { startFg() }.onFailure { L.w("quick recorder: updating the foreground service after switching to the microphone failed ${it.message}") }
        recMs = 0; peak = 0; silentMs = 0; silentLogged = false; playingAtStart = ""
        phase = 0; timeText = "00:00"; doneOk = false; canSwitch = false
        hintText = tr("已切换到麦克风，点开始录音"); hintWarn = false
    }

    private fun finish() {
        if (recording) stopRec()
        val f = out
        if (f == null || !f.isFile || recMs < MIN_MS) return
        if (peak < 4) { Toast.makeText(this, tr("录到的全是静音，没有交回：正在播放的 App 可能禁止录制它的声音"), Toast.LENGTH_LONG).show(); return }
        QuickRec.result.value = QuickRec.Result(target, f, src, recMs)
        L.i("quick recorder: done, handing back to $target (${f.name} ${recMs}ms)")
        // Back to the caller: bring MicMask to the front (with the floating window permission an Activity may be started from the background)
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            .onFailure { L.w("quick recorder: returning to MicMask failed ${it.message}") }
        close(true)
    }

    private fun close(delivered: Boolean) {
        recording = false
        runCatching { th?.join(1500) }; th = null
        if (!delivered) out?.delete()
        root?.let { r -> runCatching { wm?.removeView(r) } }; root = null
        owner?.destroy(); owner = null
        runCatching { projection?.stop() }; projection = null
        h.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { running = false; if (root != null) close(false); super.onDestroy() }
}

/** Agreement with the callers of quick recording and its result (singleton in the app process) */
object QuickRec {
    const val TARGET_MV2 = "mv2"
    const val TARGET_SFX = "sfx"
    const val TARGET_LOCAL = "local"
    /** round5: "Floating recorder" of the file page; the recording becomes the file to convert */
    const val TARGET_FILE = "file"
    class Result(val target: String, val file: File, val src: Int, val ms: Long)
    val result = MutableStateFlow<Result?>(null)
    /** Intent for the screen recording permission (only used to get a MediaProjection for the sound) */
    fun captureIntent(ctx: Context): Intent = (ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent()
    val playbackSupported get() = Build.VERSION.SDK_INT >= 29

    /** test15: floating-window recording "Mix in backing track" switch (off by default) */
    private const val PREF_MIX = "qrec_mix_acc"
    fun mixPref(ctx: Context): Boolean = Prefs.main(ctx).getBoolean(PREF_MIX, false)
    fun setMixPref(ctx: Context, on: Boolean) { Prefs.main(ctx).edit().putBoolean(PREF_MIX, on).apply() }
    /**
     * Whether mixing in the backing track is possible now: null = yes, otherwise the reason (shown when greyed out). The backing track exists only in the injection process's live voice change: it must be on, with the mixer backing source set to capture or import.
     * When [src] = 1 (record another app's sound) and the backing source is capture, the recording already contains this playback; mixing it in would duplicate it, so don't.
     */
    fun mixBlock(src: Int = 0): String? {
        val st = MainViewModel.current?.state?.value
        return when {
            st == null || !st.liveOn || !com.taocrypt.micmask.inject.MicInjector.liveOn -> tr("需要先开始变声（伴奏在注入进程里）")
            st.accSrc == 0 -> tr("调音台伴奏来源为「关」：在声卡页调音台选抓取或导入")
            src == 1 && st.accSrc == 1 -> tr("伴奏来自抓取播放，录其他 App 的声音时已包含，不再混入")
            else -> null
        }
    }
}

/** Host for lifecycle / saved state / ViewModelStore of the ComposeView in a Service: driven by creating and destroying the floating window */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val reg = LifecycleRegistry(this)
    private val ssc = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    override val lifecycle: Lifecycle get() = reg
    override val savedStateRegistry: SavedStateRegistry get() = ssc.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store
    fun create() {
        ssc.performAttach(); ssc.performRestore(null)
        reg.handleLifecycleEvent(Lifecycle.Event.ON_CREATE); reg.handleLifecycleEvent(Lifecycle.Event.ON_START); reg.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    fun destroy() {
        if (reg.currentState == Lifecycle.State.DESTROYED || reg.currentState == Lifecycle.State.INITIALIZED) return
        reg.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE); reg.handleLifecycleEvent(Lifecycle.Event.ON_STOP); reg.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}
