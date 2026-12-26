package com.taocrypt.micmask

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.withFrameNanos
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {
    companion object {
        /** test19: 'go import' in the empty state of the mixing console overlay's "SFX" page → open the sound pack page (the sound pack section) */
        const val EXTRA_OPEN_SFX = "open_sfx"
    }

    private var vmRef: MainViewModel? = null

    /** App lock: what the window shows is covered until the phone's screen lock was entered (see [AppLock]) */
    private val locked = androidx.compose.runtime.mutableStateOf(false)
    private var asking = false
    private val unlock = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        asking = false
        if (r.resultCode == RESULT_OK) { AppLock.awayAt = 0; locked.value = false } else finish()
    }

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
        // Android 12+ draws the play icon on the start screen (splash_anim, about 1 s): once the first frame is ready it stays until 0.7 s (outline and fill done), at most 1.1 s;
        // with animations switched off in the system the icon shows its last frame and nothing waits. Android 11 and older: still icon, first frame or 0.8 s as before.
        val animIcon = android.os.Build.VERSION.SDK_INT >= 31 && android.animation.ValueAnimator.areAnimatorsEnabled()
        val minMs = if (animIcon) 700L else 0L
        val maxMs = if (animIcon) 1100L else 800L
        splash.setKeepOnScreenCondition {
            val el = SystemClock.uptimeMillis() - t0
            el < maxMs && (!firstFrame || el < minMs)
        }
        splash.setOnExitAnimationListener { p ->
            // Leaving: background and icon fade out together; with the animation the icon grows slightly, so an unfinished one ends smoothly too
            if (animIcon) runCatching {
                p.iconView.animate().scaleX(1.06f).scaleY(1.06f).setDuration(220)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
            p.view.animate().alpha(0f).setDuration(if (animIcon) 220 else 180)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction { p.remove() }.start()
        }
        enableEdgeToEdge()
        L.init(applicationContext)
        I18n.init(applicationContext)
        if (savedInstanceState == null) handleIntent(intent)
        if (AppLock.secure(this)) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        locked.value = AppLock.on(this) && AppLock.locked(AppLock.awayAt, SystemClock.elapsedRealtime())
        setContent {
            val vm: MainViewModel = viewModel()
            vmRef = vm
            val st by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(st.secureScreen || st.appLock) {
                if (st.secureScreen || st.appLock) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            androidx.compose.foundation.layout.Box {
                // locked: also hidden from screen readers, not only from the eye
                androidx.compose.foundation.layout.Box(if (locked.value) androidx.compose.ui.Modifier.clearAndSetSemantics { } else androidx.compose.ui.Modifier) {
                    com.taocrypt.micmask.ui2.V2App(vm)
                }
                if (locked.value) com.taocrypt.micmask.ui2.LockCover { askUnlock() }
            }
            LaunchedEffect(Unit) { withFrameNanos { }; firstFrame = true; CrashGuard.onFirstFrame(applicationContext); vm.startIfAsked() }
        }
        if (CrashGuard.safeMode) android.widget.Toast.makeText(this,
            tr("安全模式：本次未加载插件与实验功能、未自动连接。下次正常打开即恢复。"), android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: android.content.Intent?) {
        if (i?.getBooleanExtra(EXTRA_OPEN_SFX, false) == true) {
            i.removeExtra(EXTRA_OPEN_SFX)
            vmRef?.setSfxTab(0) ?: Prefs.main(applicationContext).edit().putInt("sfx_tab", 0).apply()
            com.taocrypt.micmask.ui2.PageJump.go(2)
            L.i("floating mixer: opening the sound pack page to import")
        }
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

    override fun onStart() {
        super.onStart()
        if (!AppLock.on(this)) { AppLock.awayAt = 0; locked.value = false; return }
        if (AppLock.locked(AppLock.awayAt, SystemClock.elapsedRealtime())) { locked.value = true; askUnlock() }
        else if (!locked.value) AppLock.awayAt = 0
    }

    override fun onStop() {
        super.onStop()
        // the unlock screen itself, and turning the phone, don't count as leaving
        if (!isChangingConfigurations && !asking && AppLock.awayAt == 0L) AppLock.awayAt = SystemClock.elapsedRealtime()
    }

    private fun askUnlock() {
        if (asking) return
        @Suppress("DEPRECATION")   // BiometricPrompt would need a new dependency; this one asks for the same screen lock, fingerprint included
        val i = getSystemService(android.app.KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(tr("MicMask 已锁定"), tr("用手机的锁屏方式解锁"))
        // shortcut: no screen lock any more (removed in the phone's settings) → nothing to check against, the app opens; Settings shows why
        if (i == null) { AppLock.awayAt = 0; locked.value = false; return }
        asking = true
        unlock.launch(i)
    }

    // Refresh state when returning from the system authorization page / accessibility settings
    override fun onResume() {
        super.onResume()
        vmRef?.refreshQqWatchState()
        vmRef?.refreshKeyTalk()
        vmRef?.refreshInjectState()
        vmRef?.refreshFloatingState()
        vmRef?.refreshLiveFloat()
    }
}

/** Files delivered by external share / open-with; cleared after the UI takes them */
object SharedIn {
    val uris = kotlinx.coroutines.flow.MutableStateFlow<List<android.net.Uri>>(emptyList())
    /** This batch of files came from sharing / opening via "Import to MicMask sound-effect pack" */
    @Volatile var toSfx = false
}
