package com.taocrypt.micmask.inject

import android.os.Binder
import android.os.IBinder

/**
 * On HyperOS (Android 15, seen on a Xiaomi 24031PN0DC) AudioRecord.startRecording() in the injection process throws
 * "SecurityException: Given calling package android does not match caller's uid 2000", so live voice changing fails right at the start.
 * Stack: startRecording → com.miui.enterprise.RestrictionsHelper.hasRestriction → EnterpriseSettings.getInt
 * → Settings.Secure.getIntForUser → ContentResolver.acquireProvider("settings") → IActivityManager.getContentProvider.
 * The process is started by app_process (ActivityThread.systemMain): its Context has the package name "android" but its uid is 2000 (shell),
 * so the system's check "the calling package belongs to the calling uid" fails; besides, systemMain's ApplicationThread isn't registered, so acquireProvider wouldn't work anyway.
 *
 * What this does, only when startRecording throws exactly that (other phones aren't affected): getContentProviderExternal (the interface ShellMain already uses to hand over its binder, open to shell)
 * gets the settings IContentProvider and puts it into sProviderHolder.mContentProvider of Settings.Secure / Global / System; later reads of settings in this process
 * no longer go through acquireProvider. When reading, SettingsProvider doesn't check the package name for callers with uid < 10000 (from the AOSP code, not checked on HyperOS).
 * If it fails, everything is as before.
 */
object SettingsSeed {
    /** Token of the external provider reference, held as long as the process lives (never removed) */
    private val token = Binder()
    @Volatile private var done = false

    /** Result for the log, for example "Secure,Global,System seeded" or "skipped: …" */
    @Synchronized
    fun seed(): String {
        if (done) return "already seeded"
        return runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val amBinder = sm.getMethod("getService", String::class.java).invoke(null, "activity") as IBinder
            val am = Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, amBinder)!!
            val get = am.javaClass.methods.first { it.name == "getContentProviderExternal" }
            val userId = android.os.Process.myUid() / 100000
            val holder = when (get.parameterTypes.size) {
                4 -> get.invoke(am, "settings", userId, token, "micmask-settings")
                else -> get.invoke(am, "settings", userId, token)
            } ?: return "skipped: no settings provider"
            val provider = holder.javaClass.getField("provider").get(holder) ?: return "skipped: the settings provider is null"
            val ok = mutableListOf<String>()
            for (name in listOf("Secure", "Global", "System")) runCatching {
                val cls = Class.forName("android.provider.Settings\$$name")
                val f = cls.getDeclaredField("sProviderHolder").apply { isAccessible = true }
                val h = f.get(null) ?: return@runCatching
                val cp = h.javaClass.getDeclaredField("mContentProvider").apply { isAccessible = true }
                if (cp.get(h) == null) cp.set(h, provider)
                ok += name
            }
            done = ok.isNotEmpty()
            if (ok.isEmpty()) "skipped: Settings has no field with the provider cache" else "${ok.joinToString(",")} seeded"
        }.getOrElse { "skipped: ${it.javaClass.simpleName}: ${it.message}" }
    }

    /** Is what startRecording threw this very problem (package name android doesn't match the uid)? */
    fun isPkgUidMismatch(t: Throwable?): Boolean {
        var e = t
        while (e != null) {
            if (e is SecurityException && e.message?.contains("does not match caller's uid") == true) return true
            e = e.cause
        }
        return false
    }
}
