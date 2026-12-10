package com.taocrypt.micmask

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {

    private var vmRef: MainViewModel? = null

    /** Keep the splash screen until the first frame is drawn, to avoid exposing a blank window */
    @Volatile private var firstFrame = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Previous launch crashed → go to the :crash process's prompt page first (export logs / safe mode / ignore); nothing is initialized here
        if (CrashGuard.onLaunch(applicationContext)) {
            super.onCreate(savedInstanceState)
            CrashActivity.open(this, "prompt")
            finish()
            return
        }
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val t0 = SystemClock.uptimeMillis()
        // Release when the first frame is ready or after at most 0.8 seconds
        splash.setKeepOnScreenCondition { !firstFrame && SystemClock.uptimeMillis() - t0 < 800 }
        splash.setOnExitAnimationListener { p ->
            // Exit: background and icon fade out together (same as GitHub), the icon doesn't linger on its own
            p.view.animate().alpha(0f).setDuration(180)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction { p.remove() }.start()
        }
        enableEdgeToEdge()
        L.init(applicationContext)
        I18n.init(applicationContext)
        if (savedInstanceState == null) handleIntent(intent)
        // Startup check: also runs when the switch is off, only for forced updates (Updater shows a dialog only when forced)
        if (!Offline.BUILD) com.taocrypt.micmask.update.Updater.check(applicationContext, silent = true)
        setContent {
            val vm: MainViewModel = viewModel()
            vmRef = vm
            com.taocrypt.micmask.ui2.V2App(vm)
            LaunchedEffect(Unit) { withFrameNanos { }; firstFrame = true; CrashGuard.onFirstFrame(applicationContext) }
        }
        if (CrashGuard.safeMode) android.widget.Toast.makeText(this,
            tr("安全模式：本次未加载插件与实验功能、未自动连接。下次正常打开即恢复。"), android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: android.content.Intent?) {
        if (i?.getBooleanExtra("open_update", false) == true) com.taocrypt.micmask.update.Updater.dialog.value = true
        // Coming in from QQ/WeChat/file manager "Share" or "Open with" (borrowed from mobile-rvc): hand off to the UI to route by file extension
        val uris = when (i?.action) {
            android.content.Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
            android.content.Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
            android.content.Intent.ACTION_VIEW -> listOfNotNull(i.data)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            // Round 6: the share / open-with target was "Import to MicMask sound-effect pack" (activity-alias .SfxImport) → import the sound-effect pack. round10 removed that alias (only "Import to MicMask" remains); kept here only for old shortcuts
            val toSfx = i?.component?.className?.endsWith(".SfxImport") == true
            L.i("Received share/open of ${uris.size} files type=${i?.type}${if (toSfx) " (import sound-effect pack)" else ""}")
            SharedIn.toSfx = toSfx; SharedIn.uris.value = uris; i?.action = null
        }
    }

    // Refresh state when returning from the system authorization page / accessibility settings
    override fun onResume() {
        super.onResume()
        vmRef?.refreshQqWatchState()
        vmRef?.refreshInjectState()
        vmRef?.refreshFloatingState()
        vmRef?.refreshLiveFloat()
        // Link "auto connect": on returning to the foreground, resume receiving / reconnect to the paired receiver (the switch is under Link "Advanced", on by default)
        if (!CrashGuard.safeMode && !Offline.BUILD) com.taocrypt.micmask.link.LinkHub.onForeground()
    }
}

/** Files delivered by external share / open-with; cleared after the UI takes them */
object SharedIn {
    val uris = kotlinx.coroutines.flow.MutableStateFlow<List<android.net.Uri>>(emptyList())
    /** This batch of files came from sharing / opening via "Import to MicMask sound-effect pack" */
    @Volatile var toSfx = false
}
