package com.taocrypt.micmask.inject

import android.app.AppOpsManager
import android.content.Context
import com.taocrypt.micmask.AppFg
import com.taocrypt.micmask.L
import com.taocrypt.micmask.inject.MicGuard.State

/**
 * Kill switch "Never my real voice", the app's side (rules: [MicGuard]). While the injection process is connected it gets the list and does the work ([MicGuardHost]);
 * otherwise this object silences the apps through Shizuku or root. Checked at app start, when the injection process comes or goes, when Android or the user changes a microphone
 * permission (as long as MicMask is alive), and every 5 seconds while MicMask is on the screen.
 */
object GuardClient {
    /** The setting: protected apps, `package@user` comma-separated */
    const val KEY = "guard_apps"
    @Volatile private var app: Context? = null
    /** Protected apps, `package@user` comma-separated; empty = switched off */
    @Volatile private var spec = ""
    @Volatile var states: Map<GuardApp, State> = emptyMap(); private set
    /** Any thread: [states] changed */
    @Volatile var onChange: ((Map<GuardApp, State>) -> Unit)? = null
    /** Any thread: an app can't be protected. true = it was until now, so Mute has been switched on */
    @Volatile var onLost: ((Boolean) -> Unit)? = null
    val on get() = spec.isNotEmpty()

    private val own = MicGuard({ MicInjector.guardSh(it) })
    private val lock = Object()
    private var woken = false
    private var thread: Thread? = null
    /** Looked once for what an earlier MicMask left behind (uninstalled while this was on) */
    private var cleaned = false

    fun start(ctx: Context, spec: String) {
        app = ctx.applicationContext; this.spec = spec
        if (thread?.isAlive == true) { wake(); return }
        runCatching { ctx.applicationContext.getSystemService(AppOpsManager::class.java).startWatchingMode(AppOpsManager.OPSTR_RECORD_AUDIO, null) { _, pkg -> if ("$pkg@" in this.spec) wake() } }
            .onFailure { L.w("kill switch: Android doesn't report permission changes: $it") }
        thread = Thread({
            while (true) {
                runCatching { check() }.onFailure { L.w("kill switch: check failed: $it") }
                synchronized(lock) {
                    do { if (!woken) lock.wait(5000) } while (!woken && !AppFg.fg)
                    woken = false
                }
                Thread.sleep(300)   // our own changes are reported back too: one check for all of them
            }
        }, "mic-guard").apply { isDaemon = true; start() }
    }

    fun set(spec: String) { this.spec = spec; wake() }
    fun wake() = synchronized(lock) { woken = true; lock.notifyAll() }

    /** Applies the list and reads it back. Blocking, not on the main thread */
    @Synchronized
    fun check(): Map<GuardApp, State> {
        val a = app ?: return emptyMap()
        val sp = a.getSharedPreferences("mic_guard", 0)   // not in the backup: the noted modes belong to this phone
        val copy = sp.getString("notes", "").orEmpty()
        val want = spec.split(',').filter { it.isNotEmpty() && MicInjector.appIdOf(a, TargetSpec.pkgOf(it)) !in 0 until android.os.Process.FIRST_APPLICATION_UID }.joinToString(",")
        val r = if (want.isEmpty() && copy.isEmpty() && cleaned) emptyMap<GuardApp, State>() to "" else MicInjector.guardCall(want, copy) ?: when {
            // connected and at work, but no answer: only the injection process knows whether it is feeding
            MicInjector.binder?.pingBinder() == true && (MicInjector.liveOn || MicInjector.active) -> null
            !MicInjector.guardShellOk() -> null
            else -> own.apply(MicGuardRules.apps(want), emptySet(), copy) to own.notes
        }
        if (r != null) { cleaned = true; if (r.second != copy) sp.edit().putString("notes", r.second).commit() }
        val was = states
        val st = r?.first ?: MicGuardRules.apps(want).associateWith { State.UNKNOWN }
        states = st
        if (st != was) onChange?.invoke(st)
        val bad = st.filter { it.value == State.FAILED && was[it.key] != State.FAILED }.keys
        if (bad.isNotEmpty()) {
            val had = bad.any { was[it] in setOf(State.SILENT, State.OPEN, State.NO_PERMISSION) }
            if (had) MicInjector.setMuted(a, true)
            onLost?.invoke(had)
        }
        return st
    }

    /**
     * The injection process is gone. If it was feeding, the recording apps have the real microphone again: the phone's microphone goes off at once, then the apps are silenced
     * (the dead man's switch of [MicGuardHost] does it too, unless it died along), then it comes back on. If that isn't possible, Mute stays on.
     */
    fun lost() {
        val a = app ?: return
        if (!on) return
        if (!MicInjector.liveOn && !MicInjector.active && State.OPEN !in states.values) { wake(); return }
        val off = MicInjector.micOff(a, true)
        Thread({
            val safe = runCatching { check().values.none { it == State.FAILED || it == State.UNKNOWN || it == State.OPEN } }.getOrDefault(false)
            if (safe) { if (off) MicInjector.micOff(a, false) }
            else if (!MicInjector.muted) { MicInjector.setMuted(a, true); onLost?.invoke(true) }
        }, "mic-guard-lost").start()
    }
}
