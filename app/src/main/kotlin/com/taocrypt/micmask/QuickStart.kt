package com.taocrypt.micmask

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.taocrypt.micmask.inject.MicInjector

/** Starting and stopping the voice changer from outside the app: [LiveTile] in the quick settings and [LiveWidget] on the home screen */
object QuickStart {
    val on get() = MainViewModel.current?.state?.value?.liveOn == true || MicInjector.liveOn

    /**
     * When a start was asked for while the app was closed. Kept in this process and never read from an Intent: any app may open [MainActivity], and none of them
     * may switch the voice changer. A start is all that ever waits here; a stop would let the real voice through.
     */
    @Volatile private var askedAt = 0L
    fun take(now: Long = SystemClock.elapsedRealtime()): Boolean { val t = askedAt; askedAt = 0L; return t != 0L && now - t < WAIT_MS }
    internal fun ask(now: Long = SystemClock.elapsedRealtime()) { askedAt = now }
    private const val WAIT_MS = 15_000L

    fun toggle(act: Activity) {
        val vm = MainViewModel.current
        if (on) { vm?.stopAll() ?: run { MicInjector.stopLive(act.applicationContext); LiveService.stop(act.applicationContext) }; return }
        if (vm == null) ask() else { vm.toggleLive(); if (vm.state.value.liveOn) return }   // didn't start: the app says why
        act.startActivity(Intent(act, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    fun intent(ctx: Context): Intent = Intent(ctx, QuickStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    fun pending(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 20, intent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** The tile asks for itself whenever it is seen; widgets have to be told */
    fun refreshWidgets(ctx: Context) {
        val m = AppWidgetManager.getInstance(ctx) ?: return
        val ids = m.getAppWidgetIds(ComponentName(ctx, LiveWidget::class.java))
        if (ids.isNotEmpty()) m.updateAppWidget(ids, views(ctx))
    }

    private fun views(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_live).apply {
        val now = on
        setTextViewText(R.id.widget_state, if (now) MicInjector.modeLabel ?: tr("实时变声") else "MicMask")
        setTextViewText(R.id.widget_action, if (now) tr("停止") else tr("开始变声"))
        setInt(R.id.widget_root, "setBackgroundResource", if (now) R.drawable.widget_on else R.drawable.widget_off)
        setContentDescription(R.id.widget_root, "MicMask: " + if (now) tr("停止") else tr("开始变声"))
        setOnClickPendingIntent(R.id.widget_root, pending(ctx))
    }
}

/** Nothing to see: Android lets an app start recording and foreground services only from the screen, and this puts it there for a moment */
class QuickStartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L.init(applicationContext); I18n.init(applicationContext)
        L.i("UI tile / widget: ${if (QuickStart.on) "stop" else "start"}")
        runCatching { QuickStart.toggle(this) }.onFailure { L.e("tile / widget", it) }
        finish()
    }
}

class LiveTile : TileService() {
    override fun onStartListening() { paint() }

    private fun paint() {
        I18n.init(applicationContext)
        val t = qsTile ?: return; val on = QuickStart.on
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) MicInjector.modeLabel ?: tr("实时变声") else tr("已关")
        t.updateTile()
    }

    /** Only on an unlocked phone: a tap in a pocket must not end the voice change in the middle of a call */
    override fun onClick() { if (isLocked) unlockAndRun { open() } else open() }

    @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
    private fun open() {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(QuickStart.pending(this)) else startActivityAndCollapse(QuickStart.intent(this))
    }
}

class LiveWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) { I18n.init(ctx.applicationContext); QuickStart.refreshWidgets(ctx) }
}
