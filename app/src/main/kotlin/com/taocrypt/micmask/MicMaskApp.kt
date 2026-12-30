package com.taocrypt.micmask

import android.app.Application
import android.os.Build

/** App entry, named in the manifest (the Shizuku shell process is started via app_process and never creates an Application) */
class MicMaskApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) return
        // The crash guard is installed first: uncaught-exception recorder + tidying up the last native crash / ANR (framework APIs only, will not drag down startup)
        runCatching { CrashGuard.onAppCreate(this) }
        // Leftovers of alpha.28's random-name atomic writes in the model directory (profile-*.tmp); cleaned once in the background
        Thread({ runCatching { sweepAtomicLeftovers(ModelStore.internalDir(this)) } }, "sweep-tmp").start()
        // Kill switch: before anything can start voice changing, also from the tile or the widget
        runCatching { com.taocrypt.micmask.inject.GuardClient.start(this, Prefs.main(this).getString(com.taocrypt.micmask.inject.GuardClient.KEY, "").orEmpty()) }
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) getProcessName()
        else runCatching { java.io.File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n') }.getOrNull()
        return name == null || name == packageName
    }
}
