package com.taocrypt.micmask.inject

import com.taocrypt.micmask.tr

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import micmask.core.Resampler
import micmask.core.Wav
import com.taocrypt.micmask.BuildConfig
import com.taocrypt.micmask.L
import com.taocrypt.micmask.Prefs
import rikka.shizuku.Shizuku
import java.io.File
import kotlin.math.roundToInt

/**
 * App side: starts [InjectorService] via Shizuku (shell identity) and "injects" the voice to send directly into the target app's microphone.
 * No playback through the speaker, unaffected by Bluetooth headsets, and the target app does not need to be in a foreground floating window.
 */
object MicInjector {

    const val DEFAULT_TARGET = "com.tencent.mobileqq,com.tencent.mm"
    private const val REQ_CODE = 7301

    enum class Phase { IDLE, CONNECTING, WAITING, PLAYING, TAIL, LIVE, ERROR }

    @Volatile var binder: IBinder? = null
        private set
    @Volatile var phase: Phase = Phase.IDLE
        private set
    @Volatile var lastMessage: String = ""
        private set

    /** State change callback (UI / floating ball) */
    @Volatile var onPhase: ((Phase, String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val pendingAfterBind = ArrayList<() -> Unit>()
    private var bindAttempt = 0

    // ------------------------------------------------------------ Shizuku

    /** Find which packages have PLAY_AUDIO set to ignore/deny (which leaves the app with no sound at all). MicMask itself never writes appops; this is only a self-check */
    fun mutedByAppOps(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (mode in listOf("ignore", "deny")) {
            val r = shell("cmd appops query-op PLAY_AUDIO $mode 2>&1 || appops query-op PLAY_AUDIO $mode 2>&1")
            if (r.startsWith("ERR")) throw IllegalStateException(r)
            r.lines().map { it.trim() }.filter { Regex("^[A-Za-z][\\w.]*\\.[\\w.]+$").matches(it) }.forEach { out += it to mode }
        }
        return out.distinctBy { it.first }
    }

    /** Run a self-check once when voice changing starts, log only */
    fun auditPlayAudio() {
        if (local) { L.i("Audio self-check: in system-privilege mode the app may not query other apps' appops, skipping"); return }
        if (!shizukuPermitted()) return
        val m = mutedByAppOps()
        if (m.isNotEmpty()) L.w("Audio self-check: PLAY_AUDIO is denied for these apps, so they get no sound at all (not written by MicMask): ${m.joinToString { "${it.first}=${it.second}" }}; can be restored in one tap at Settings → Audio restore")
        else L.i("Audio self-check: no app has PLAY_AUDIO denied")
    }

    /**
     * One-tap restore: stops injection (unregisters AudioPolicy, restores the real mic) and sets every PLAY_AUDIO that was set to ignore/deny back to allow.
     * Returns the result for the user to see. Needs Shizuku.
     */
    fun repairAudio(app: Context): String {
        if (local) { runCatching { stopLive() }; return tr("已停止变声并还原麦克风（系统权限模式无法检查其他应用是否被禁止播放声音）") }
        if (!shizukuPermitted()) return if (rootMode) tr("需要 Root 授权才能还原") else tr("需要 Shizuku 授权才能还原")
        runCatching { stopLive() }
        // The comment always said "clean up leftover injection processes" but it was never done before: keep the one currently connected, end the rest (exitstuck)
        val connected = binder?.pingBinder() == true
        if (!connected || injPid > 0) runCatching { sweepInjectors(app, "音频还原", keep = if (connected) injPid else -1) }
        val m = mutedByAppOps()
        L.i("Audio restore: apps with PLAY_AUDIO denied ${m.ifEmpty { null }?.joinToString { "${it.first}=${it.second}" } ?: "none"}")
        val fixed = ArrayList<String>(); val failed = ArrayList<String>()
        for ((pkg, _) in m) {
            val r = shell("cmd appops set $pkg PLAY_AUDIO allow 2>&1 || appops set $pkg PLAY_AUDIO allow 2>&1")
            val now = shell("cmd appops get $pkg PLAY_AUDIO 2>&1")
            L.i("Audio restore: $pkg → ${r.ifEmpty { "ok" }} now=${now.replace('\n', ';')}")
            if (now.contains("ignore") || now.contains("deny")) failed += pkg else fixed += pkg
        }
        val names = { l: List<String> -> l.joinToString(", ") { p -> runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p) } }
        return when {
            m.isEmpty() -> tr("已停止变声并还原麦克风；没有应用被禁止播放声音")
            failed.isEmpty() -> tr("已恢复 {0} 的声音，请把它们彻底关掉再打开", names(fixed))
            else -> tr("已恢复 {0}；{1} 改不回来，请在系统设置里检查", names(fixed).ifEmpty { tr("无") }, names(failed))
        }
    }

    /** In ROOT mode: su is available; in Shizuku mode: the Shizuku service is running */
    fun shizukuRunning(): Boolean = if (local) true else if (rootMode) rootOk else runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    // ------------------------------------------------------------ ROOT mode (2.1-alpha.8)
    /**
     * Without Shizuku: commands run via su, and the injection process takes the self-start path (app_process runs ShellMain, su 2000 drops it to shell identity,
     * the binder is handed back via ShellBinderProvider). Recording as uid 0 gets the target app muted by the system (seen on realme/Xiaomi), so dropping privileges is preferred.
     */
    @Volatile var rootMode = false
    /** Result of the last su check (updated by checkRoot) */
    @Volatile var rootOk = false
        private set
    /** Blocking: runs su -c id once (the first time it pops up the Magisk/KernelSU grant dialog); do not call on the main thread */
    /**
     * alpha.10 (user, 12-15 17:01): nearly all recent reports of phones stuck while starting (in fastboot) after flashing the module are "below Android 13 + Magisk Alpha".
     * Returns true below Android 13 if Magisk Alpha is found: the Alpha manager is installed (io.github.vvb2060.magisk; not found if it is hidden under another name),
     * or `magisk -v` contains alpha when root is already granted (doesn't open the su dialog itself). Blocking, don't call on the main thread.
     */
    fun magiskAlphaRisk(ctx: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 33) return false
        val pkg = runCatching { ctx.packageManager.getPackageInfo("io.github.vvb2060.magisk", 0); true }.getOrDefault(false)
        val v = if (!pkg && rootOk) suExec("magisk -v 2>/dev/null; echo; magisk -V 2>/dev/null").trim() else ""
        val alpha = pkg || v.contains("alpha", ignoreCase = true)
        if (alpha) L.w("module risk notice: Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}) + Magisk Alpha (${if (pkg) "manager package name" else "magisk -v: ${v.replace("\n", " ")}"})")
        return alpha
    }

    fun checkRoot(): Boolean {
        val out = runCatching {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val done = p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) { p.destroy(); "timeout" } else p.inputStream.bufferedReader().readText().trim()
        }.getOrElse { "ERR ${it.message}" }
        rootOk = out.contains("uid=0")
        L.i("ROOT check: ${if (rootOk) "obtained" else "not obtained"} ($out)")
        if (rootOk) L.i("ROOT environment: " + suExec("for d in /data/adb/magisk /data/adb/ksu /data/adb/ap; do [ -e \$d ] && echo -n \"\$d \"; done; su -v 2>&1 | head -1; echo; su 2000 -c id 2>&1 | head -1; getenforce").replace("\n", " | "))
        return rootOk
    }
    /**
     * round10 P1 (module 2.0): apps in the in-process audio-feed whitelist that are running and whose main process started before being added to the whitelist (Zygisk only reads the whitelist at fork, so these main processes were not loaded).
     * addedAt: package name → time it was added to the whitelist (System.currentTimeMillis). Needs root; returns empty if unreadable.
     */
    fun zygStaleRunning(addedAt: Map<String, Long>): List<String> {
        if (addedAt.isEmpty()) return emptyList()
        val pkgs = addedAt.keys.filter { it.matches(Regex("[A-Za-z0-9_.]+")) }
        if (pkgs.isEmpty()) return emptyList()
        val out = suExec("for n in ${pkgs.joinToString(" ")}; do for p in \$(pidof \$n 2>/dev/null); do echo \"P|\$n|\$(cat /proc/\$p/stat 2>/dev/null)\"; done; done; echo \"U|\$(cut -d' ' -f1 /proc/uptime)\"")
        val up = out.lineSequence().firstOrNull { it.startsWith("U|") }?.removePrefix("U|")?.trim()?.toDoubleOrNull() ?: return emptyList()
        val tck = runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK) }.getOrDefault(100L).coerceAtLeast(1L)
        val now = System.currentTimeMillis()
        // Hooked target processes: ask the injection service first (it can read /dev/micmask/stat), otherwise read directly in the app process
        val hooked = HashSet<Int>()
        Regex("\\(pid (\\d+)\\) hooked").findAll(runCatching { zygConsumers() }.getOrDefault("")).forEach { m -> m.groupValues[1].toIntOrNull()?.let { hooked += it } }
        if (hooked.isEmpty()) runCatching { if (ShmSink.available()) ShmSink.consumers().filter { it.stage == 3 && it.alive }.forEach { hooked += it.pid } }
        val res = LinkedHashSet<String>()
        for (l in out.lineSequence().filter { it.startsWith("P|") }) {
            val a = l.split('|', limit = 3); if (a.size < 3) continue
            // /proc/pid/stat: comm is in parentheses, and the 20th field after it (22nd overall) is the start time (clock ticks since boot)
            val tail = a[2].substringAfterLast(')').trim().split(' ')
            val st = tail.getOrNull(19)?.toLongOrNull() ?: continue
            val startWall = now - ((up - st.toDouble() / tck) * 1000).toLong()
            val added = addedAt[a[1]] ?: continue
        // round11: apps already connected (the shared stats slot has this pid and it is hooked) are not flagged; added time 0 = selected before the upgrade, time unknown, treated as already in effect
            val pid = a[2].trim().substringBefore(' ').toIntOrNull()
            if (pid != null && pid in hooked) continue
            if (added > 0 && startWall < added - 2000) res += a[1]
        }
        L.i("In-process audio feed: checked ${pkgs.size} running targets → need restart: ${res.joinToString().ifEmpty { "none" }}")
        return res.toList()
    }
    /** round10: end these apps via root (am force-stop); returns the failure description (null = success) */
    fun forceStopPkgs(pkgs: Collection<String>): String? {
        val ok = pkgs.filter { it.matches(Regex("[A-Za-z0-9_.]+")) }
        if (ok.isEmpty()) return null
        val out = suExec(ok.joinToString("; ") { "am force-stop $it" } + "; echo MM_OK")
        L.i("In-process audio feed: one-tap restart (am force-stop) ${ok.joinToString()} → ${out.replace("\n", " ").take(200)}")
        return if (out.contains("MM_OK")) null else out.take(200)
    }
    private fun suExec(cmd: String): String = runCatching {
        val p = ProcessBuilder("su", "-c", cmd).start()
        val out = p.inputStream.bufferedReader().readText() + p.errorStream.bufferedReader().readText()
        p.waitFor(); out.trim()
    }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message}" }

    /** The user chose "Normal mode" in settings: even if Shizuku is authorized, work in speaker playback mode */
    @Volatile var forceNormal = false
    /** Setting "Compatibility recording": the shell side skips the regular AudioRecord and forces the native_setup fallback (for testing/troubleshooting) */
    @Volatile var recCompat = false
    /** Scope: true = auto-detect (any app recording with the mic / call etc. source is taken over, no need to pick an app), false = only the "target app" */
    @Volatile var scopeAuto = false
    fun loadScope(sp: android.content.SharedPreferences) {
        // Existing users keep manual (they picked a target app); new installs default to auto
        scopeAuto = sp.getBoolean("scope_auto", sp.getString("qqInjectTarget", null) == null)
    }

    fun notReadyMsg(): String = if (privMode) tr("系统权限不可用：请确认已刷入 MicMask 系统权限模块并重启手机")
        else if (rootMode) tr("没有获取到 Root 权限，请在 Magisk / KernelSU / APatch 里允许 MicMask")
        else if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) tr("还没授权 Shizuku") else tr("Shizuku 没有运行")

    /** Whether voice changing goes through Shizuku injection (authorized and the user did not choose Normal mode) */
    fun shizukuGranted(): Boolean = cableMode || !forceNormal && shizukuPermitted()

    /** Whether Shizuku itself is authorized (ignoring the user's chosen mode; used by audio restore / self-check / the authorization page) */
    fun shizukuPermitted(): Boolean = if (local) true else if (rootMode) rootOk else runCatching {
        shizukuRunning() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestShizuku(ctx: Context? = null, onResult: (Boolean) -> Unit) {
        val appC = ctx?.applicationContext ?: appCtx
        if (local) { onResult(true); return }
        if (rootMode) { Thread { onResult(checkRoot()) }.start(); return }
        if (!shizukuRunning()) { onResult(false); return }
        if (shizukuPermitted()) { onResult(true); return }
        val l = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQ_CODE) return
                Shizuku.removeRequestPermissionResultListener(this)
                // alpha.32: Shizuku was re-authorized (most likely switched to the official build) → clear the "third-party compat build" record, re-detect next time
                if (grantResult == PackageManager.PERMISSION_GRANTED) appC?.let { app -> runCatching { if (shizukuCompatStore(app).get() != null) { clearShizukuCompat(app); L.i("MicInjector Shizuku re-authorized: clearing the 'third-party Shizuku compat build' record, re-detecting next time") } } }
                onResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(l)
        Shizuku.requestPermission(REQ_CODE)
    }

    private val conn: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binder = service
            val pg = runCatching { ping() }.getOrDefault("")
            // the root Shizuku user service is uid 0: self-start via su 2000 instead (tried only once; on failure the fast-self-start watchdog falls back)
            if (pg.startsWith("uid=0 ") && rootAsShell && !selfLaunched && appCtx != null) {
                L.i("MicInjector injection service is root ($pg), self-starting with shell identity instead")
                binder = null
                val app = appCtx!!
                selfLaunched = true
                Thread {
                    runCatching { Shizuku.unbindUserService(args(app), conn, true) }
                    selfLaunch(app)
                    Thread.sleep(8000)
                    if (binder?.pingBinder() != true) {
                        L.w("MicInjector su 2000 self-start did not hand back the binder: " + shell("tail -n 20 /data/local/tmp/micmask-models/shellmain.log"))
                        rootAsShell = false; selfLaunched = false
                        main.post { doBind(app) }
                    }
                }.start()
                return
            }
            // 2.1.4-alpha.9: if the build id of the injection process differs from this app's (an old one is still alive after an update and was connected again; Shizuku doesn't restart it for a test build
            // with the same versionCode) → don't use it: let it clean up and leave, remove what is left and start it again in the current mode. At most one restart per app process, to avoid a loop
            if (service != null && service !is InjectorService && !buildRestarted) {
                val theirs = runCatching { buildIdOf(service) }.getOrNull()
                if (theirs != InjectorService.BUILD_ID) {
                    restartStale(service, "injection process has another version (process: ${theirs ?: "old, didn't say"}, app: ${InjectorService.BUILD_ID})")
                    return
                }
            }
            val prev = binder
            binder = service
            // alpha.32: whether this connection went through the Shizuku user service (the compat build's launcher is only on this path)
            connSelf = nextConnSelf || service is InjectorService; nextConnSelf = false
            // exitstuck: the new injection process's log sequence starts from 0; before, the previous process's sequence was kept, so the new process's logs only appeared after exceeding the old sequence (in the log it looked like "no new process")
            shellSeq = 0L
            injPid = -1
            connWallMs = System.currentTimeMillis(); connElapsed = android.os.SystemClock.elapsedRealtime(); deadNoted = false; lastTx = 0
            if (service != null && service !is InjectorService) {
                // Register the app main process pid and a token: when the app is cleaned up / force-stopped / no longer manages it, the injection process unregisters injection, restores and exits by itself
                runCatching {
                    call(InjectorService.TX_GUARD, { it.writeInt(1); it.writeInt(android.os.Process.myPid()); it.writeStrongBinder(appToken) }) { r ->
                        if (r.dataAvail() >= 8 && r.readInt() == InjectorService.GUARD_MAGIC) injPid = r.readInt()
                    }
                }
                if (prev != null && prev !== service && runCatching { prev.pingBinder() }.getOrDefault(false)) {
                    // Both connection paths handed back a binder (e.g. after the fast self-start timed out and fell back to Shizuku, the self-started process hands one back late): keep only the new one, let the old one clean itself up and exit
                    L.w("MicInjector another injection service is still alive, letting the old one unregister injection and exit")
                    Thread { exitInjector(prev, "replaced by a new injection service") }.start()
                }
            }
            L.i("MicInjector injection service connected: $pg${if (injPid > 0) " pid=$injPid" else ""}")
            appCtx?.let { app -> Thread { importGuardLog(app) }.start() }
            startShellLogPump()
            GuardClient.wake()
            bindAttempt = 0
            val todo = synchronized(pendingAfterBind) { pendingAfterBind.toList().also { pendingAfterBind.clear() } }
            todo.forEach { it() }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            binder = null
            GuardClient.lost()
            noteDisconnect()
            setPhase(Phase.IDLE, tr("注入服务断开"))
        }
    }

    private fun args(ctx: Context) = Shizuku.UserServiceArgs(
        ComponentName(ctx.packageName, InjectorService::class.java.name)
    ).daemon(false)  // with daemon in 1.10, upgrades got stuck connecting; changed back
        .processNameSuffix("injector")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private fun ensureBound(ctx: Context, then: () -> Unit) {
        if (binder?.pingBinder() == true) { then(); return }
        if (!shizukuPermitted()) {
            setPhase(Phase.ERROR, notReadyMsg())
            return
        }
        // alpha.32: if this device is remembered as a third-party Shizuku compat build and self-start does not work either → no longer start the injection process (entry points that do not go through the UI's toggleLive, such as recording voice changing and sending models)
        if (shizukuCompatBlocked(ctx)) {
            setPhase(Phase.ERROR, tr("启动失败：{0}", tr("当前 Shizuku 不是官方版")))
            main.post { onShizukuCompat?.invoke(true) }
            return
        }
        val first = synchronized(pendingAfterBind) { pendingAfterBind.add(then); pendingAfterBind.size == 1 }
        if (!first) return   // already connecting, queued
        setPhase(Phase.CONNECTING, tr("正在启动注入服务…"))
        bindAttempt = 0; selfLaunched = false
        val app = ctx.applicationContext
        appCtx = app
        if (local) {
            // System-privilege mode: the app itself has MODIFY_AUDIO_ROUTING, the injection service is instantiated directly in the app process, no shell process is started
            Thread { startLocal(app) }.start()
            return
        }
        if (rootMode) {
            // ROOT mode: does not touch Shizuku, cleans up leftover processes then self-starts directly
            staleCleared = true
            Thread { killStaleInjector(app); main.post { startRoot(app) } }.start()
            return
        }
        if (!staleCleared) {
            // After an app restart the injection service left by the previous process may not have fully exited, and binding directly would hang (1.13 log: stuck loading after a restart, fine only after re-authorizing)
            staleCleared = true
            L.i("MicInjector cold start: cleaning up the old injection service first peek=${runCatching { Shizuku.peekUserService(args(app), conn) }.getOrDefault(-99)}")
            Thread {
                runCatching { Shizuku.unbindUserService(args(app), conn, true) }.onFailure { L.w("cleaning up the old service: ${it.message}") }
                killStaleInjector(app)
                main.post { startConnect(app) }
            }.start()
        } else startConnect(app)
    }
    @Volatile private var appCtx: Context? = null
    private fun selfPref(app: Context) = app.getSharedPreferences("live", 0)

    /** If self-start succeeded last time → self-start directly (saves the 5 s wait for Shizuku); if it does not work, fall back to Shizuku */
    private fun startConnect(app: Context) {
        // alpha.32: a third-party Shizuku compat build was recognized (its user-service launcher crashes the injection process) → use self-start instead and skip its user service
        val compat = shizukuCompatCheck(app) == ShizukuCompatGate.Check.SELF
        if (!compat && !selfPref(app).getBoolean("self_ok", false)) { doBind(app); return }
        val attempt = ++bindAttempt
        selfLaunched = true
        L.i(if (compat) "MicInjector third-party Shizuku compat build: self-starting the injection process (not using its user service)" else "MicInjector fast start: self-starting the injection process directly (it succeeded last time)")
        Thread { selfLaunch(app) }.start()
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun check() {
            if (binder?.pingBinder() == true || bindAttempt != attempt) return
            val waited = (android.os.SystemClock.elapsedRealtime() - t0) / 1000
            // Compat build: self-start is the only way, wait a bit longer (the first self-start may need to verify the dex); for the ordinary fast self-start, if 8 s is not enough, fall back to the Shizuku user service
            if (waited >= (if (compat) 25 else 8)) {
                Thread { L.w("MicInjector self-start log: " + shell("tail -n 20 /data/local/tmp/micmask-models/shellmain.log")) }.start()
                selfPref(app).edit().putBoolean("self_ok", false).apply()
                selfLaunched = false
                if (compat && ShizukuCompatGate.onSelfFailed(shizukuCompatStore(app), shizukuCompatKey(app))) {
                    // The compat build's user service is known to crash the injection process, and self-start does not work either: no more fallback, remember it and show the explanation
                    L.w("MicInjector third-party Shizuku compat build: self-start did not hand back the binder in ${waited}s, remembering it (${shizukuCompatKey(app)}); from now on, tapping start in this mode shows the explanation directly and no longer starts injection")
                    synchronized(pendingAfterBind) { pendingAfterBind.clear() }
                    setPhase(Phase.ERROR, tr("启动失败：{0}", tr("当前 Shizuku 不是官方版")))
                    main.post { onShizukuCompat?.invoke(true) }
                    return
                }
                L.w("MicInjector fast self-start did not hand back the binder in ${waited}s, falling back to the Shizuku user service")
                doBind(app)
            } else main.postDelayed({ check() }, 1000)
        }
        main.postDelayed({ check() }, 1000)
    }
    private var staleCleared = false

    /** Called when switching Shizuku/ROOT: disconnect the current injection service and bring it up again in the new mode next time */
    fun resetBackend() {
        val b = binder
        binder = null; staleCleared = false; selfLaunched = false; rootAsShell = true; bindAttempt++
        synchronized(pendingAfterBind) { pendingAfterBind.clear() }
        if (b != null) { expectExit("changing the run mode"); L.i("MicInjector switching run mode: disconnecting the current injection service") }
        // The system-privilege mode service is in this process: there is no process to kill, first unregister the policy and restore the real mic (in shell mode b is a BinderProxy and never gets here)
        if (b is InjectorService) runCatching { val d = Parcel.obtain(); val r = Parcel.obtain(); try { b.transact(InjectorService.TX_DISARM, d, r, 0) } finally { d.recycle(); r.recycle() } }
        appCtx?.let { app -> Thread { killStaleInjector(app) }.start() }
    }

    /** ROOT mode start: first self-start via su 2000 with reduced privileges; if no binder is handed back within 12 s, self-start with root identity instead (the target app may be muted; logged) */
    private fun startRoot(app: Context) {
        val attempt = ++bindAttempt
        selfLaunched = true
        setPhase(Phase.CONNECTING, tr("正在启动注入服务（Root）…"))
        Thread { selfLaunch(app) }.start()
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun check() {
            if (binder?.pingBinder() == true || bindAttempt != attempt) return
            val waited = (android.os.SystemClock.elapsedRealtime() - t0) / 1000
            if (waited < 12) { main.postDelayed({ check() }, 1000); return }
            Thread { L.w("MicInjector Root self-start did not hand back the binder in ${waited}s (dropped privileges=${rootAsShell}): " + shell("tail -n 30 /data/local/tmp/micmask-models/shellmain.log")) }.start()
            if (rootAsShell) {
                L.w("MicInjector su 2000 privilege drop failed, starting the injection process with root identity instead (on some devices the target app gets muted by the system)")
                rootAsShell = false
                startRoot(app)
            } else {
                synchronized(pendingAfterBind) { pendingAfterBind.clear() }
                selfLaunched = false
                setPhase(Phase.ERROR, tr("Root 模式启动注入服务失败，请导出日志反馈"))
            }
        }
        main.postDelayed({ check() }, 1000)
    }

    /** Hand over to ShellMain for death monitoring: when the app process is gone, the shell side exits by itself */
    val appToken = android.os.Binder()
    @Volatile private var selfLaunched = false

    /** The binder handed back by ShellMain, equivalent to onServiceConnected */
    fun onShellBinder(b: android.os.IBinder): Boolean {
        // Not accepted: ShellBinderProvider replies null, the self-started process (which has not registered any injection yet) exits right away and leaves no orphan
        if (binder?.pingBinder() == true) { L.w("MicInjector an injection service already exists, rejecting the self-started process's binder (it will exit by itself)"); return false }
        L.i("MicInjector self-started injection process handed back the binder")
        appCtx?.let { selfPref(it).edit().putBoolean("self_ok", true).apply() }
        runCatching { b.linkToDeath({ main.post { if (binder === b) conn.onServiceDisconnected(null) } }, 0) }
        nextConnSelf = true
        if (!privMode && !rootMode) appCtx?.let { app ->
            when {
                ShizukuCompatGate.onSelfOk(shizukuCompatStore(app), shizukuCompatKey(app)) -> L.w("MicInjector third-party Shizuku compat build: the self-started injection process handed back the binder late after timing out, revoking the 'self-start does not work either' record, continuing with self-start")
                shizukuCompatCheck(app) == ShizukuCompatGate.Check.SELF -> L.i("MicInjector third-party Shizuku compat build: the self-started injection process handed back the binder (bypassing the compat build's user service worked)")
            }
        }
        main.post { conn.onServiceConnected(null, b) }
        return true
    }

    /** Without the Shizuku UserService, use newProcess to start app_process running ShellMain */
    private fun selfLaunch(app: Context) {
        val apk = app.applicationInfo.sourceDir
        val pkg = app.packageName
        val dir = "/data/local/tmp/micmask-models"
        val logF = "$dir/shellmain.log"
        val run = "CLASSPATH='$apk' exec app_process -Djava.class.path='$apk' /system/bin --nice-name=$pkg:injector com.taocrypt.micmask.inject.ShellMain $pkg"
        // Shizuku started as root: the injection process uses su 2000 to drop to a real shell identity.
        // Recording as uid 0 keeps the target app (TT Voice, seen on realme/Xiaomi) muted by the system; devices started via adb (uid 2000) work normally.
        val root = rootAsShell && shell("id -u") == "0"
        val cmd = if (root)
            "rm -rf /data/local/tmp/andrvc-models; mkdir -p $dir; chown -R 2000:2000 $dir; " +
            "printf '%s\\n' \"$run\" > $dir/start.sh; chown 2000:2000 $dir/start.sh; " +
            "setsid nohup su 2000 -c 'sh $dir/start.sh' >$logF 2>&1 </dev/null &"
        else "rm -rf /data/local/tmp/andrvc-models; mkdir -p $dir; " +
            "setsid nohup sh -c \"$run\" >$logF 2>&1 </dev/null &"
        // exitstuck: keep only one injection process at a time. A new process also cleans up on startup (InjectorGuard); here the app side cleans first and logs it
        sweepInjectors(app, "before starting a new injection process")
        L.i("MicInjector self-starting the injection process (bypassing the Shizuku user service)${if (root) ", root → su 2000 dropped to shell" else ""}")
        L.i("MicInjector self-start result: ${shell(cmd).ifEmpty { "sent" }}")
    }

    /** Debug switch: under root, drop the injection process to shell (2000). If the drop fails (no binder handed back within 8 s) it is turned off automatically and falls back to the root user service */
    @Volatile var rootAsShell = true

    // ------------------------------------------------------------ system-privilege mode (priv-app)
    /**
     * For devices that are already ROOT but whose shell lacks MODIFY_AUDIO_ROUTING (seen on Xiaomi Android 11): flash the module in tools/magisk-module,
     * which mounts MicMask as /product/priv-app and grants MODIFY_AUDIO_ROUTING / CAPTURE_AUDIO_OUTPUT in privapp-permissions
     * (idea from VirtuMic's systemless-overlay-module, MIT). After that the app process can register AudioPolicy itself,
     * the injection service [InjectorService] is instantiated directly in the app process, and transactions use the same binder interface (a local Binder, transact calls onTransact directly).
     * It is true only when [privGranted] is true and the user chose (or was automatically given, the first time) system-privilege mode; when false, Shizuku / ROOT / Normal mode are unchanged by a single line.
     */
    @Volatile var privMode = false
    /** Cable to another phone (see [CableOut]): the voice changer runs in the app itself and injects nothing, so it needs no permission but the microphone */
    @Volatile var cableMode = false
    /** The voice changer's service lives in the app process */
    val local get() = privMode || cableMode
    /** The cable was pulled out (true) or is back (false) */
    @Volatile var onCable: ((Boolean) -> Unit)? = null
    @Volatile private var cableGone = false
    @Volatile private var localSvc: InjectorService? = null

    // ------------------------------------------------------------ in-process audio feed (the module's Zygisk part)

    /** Environment variable set by the module's Zygisk loader when the MicMask process starts (value = version of the Zygisk part); null = the Zygisk part is not in effect */
    fun zygiskVersion(): String? = runCatching { android.system.Os.getenv("MICMASK_ZYGISK") }.getOrNull()?.takeIf { it.isNotBlank() }
    /**
     * round11: the module build number matching this app version (= module.prop versionCode = MICMASK_ZYGISK set by the loader).
     * 4 since 2.1.4 (start-up rescue + start-up diagnosis + key processes always refused), 5 since 2.1.4-alpha.9 (in-process feeding filters app clones by "package@user", targets_fmt=2), 6: ByteDance apps don't start the built-in ShadowHook, JNI is hooked instead and the app's own copy borrowed (bytedance/android-inline-hook#109). MM_MODULE_BUILD in micmask_shm.h is the build number in the shared memory header; the layout is unchanged, so it stays 3 and only appears in the log.
     */
    const val MODULE_BUILD = 6
    /**
     * round11: the module on the phone does not match the app version (mostly the module was not re-flashed after upgrading the app) → returns a hint for the user; matching / module not installed → null.
     * Basis: MICMASK_ZYGISK set by the loader (the Zygisk part actually loaded), and module_code written by post-fs-data (old modules lack this line). It does not change after boot, computed once and cached.
     */
    val zygModuleMismatch: String? by lazy {
        runCatching {
            val zyg = zygiskVersion()
            val present = ShmSink.present()
            val code = if (present) ShmSink.moduleCode() else null
            val got = when {
                zyg != null && zyg != MODULE_BUILD.toString() -> "Zygisk $zyg"
                present && code == null -> ShmSink.moduleName().ifEmpty { "?" }
                present && code != MODULE_BUILD -> "versionCode $code"
                else -> null
            }
            got?.let { tr("模块版本与 App 不一致（手机上的模块：{0}，App 需要：{1}）：请重新刷入与 App 同版本的模块并重启", it, MODULE_BUILD) }
        }.getOrNull()
    }
    /** In-process audio feed is usable: the Zygisk loader is in effect + the shared channel exists */
    fun zygAvailable(): Boolean = zygiskVersion() != null && ShmSink.present()
    /** Reason when unusable (log / UI) */
    fun zygUnavailableWhy(): String = when {
        // 2.1.4: the module did not finish the last boot and automatically turned off the in-process audio feed (zygisk → zygisk.off)
        ShmSink.status().lineSequence().any { it == "mode=soft" || it == "mode=partial" } && zygiskVersion() == null ->
            tr("上次开机异常，模块已自动关闭进程内供音：到「设置 → 运行模式 → 模块自救」里恢复")
        zygiskVersion() == null && !ShmSink.present() -> tr("没有检测到新版 MicMask 模块（需刷入含进程内供音的模块并重启）")
        zygiskVersion() == null -> tr("模块已装但 Zygisk 没有生效：请在 Magisk 开启 Zygisk，KernelSU / APatch 需装 Zygisk Next 等")
        !ShmSink.present() -> tr("Zygisk 已生效但共享通道 /dev/micmask 不存在：请重启手机")
        else -> ""
    }
    /** The user enabled the in-process audio feed (Settings "Run mode") */
    @Volatile var zygMode = false
    /** Target app whitelist for the in-process audio feed (separate from the AudioPolicy "target app", empty by default) */
    @Volatile var zygTargets: Set<String> = emptySet()
    /** The feed method actually used by the latest live voice changing (log / status line): "shm" / "policy" / "" */
    @Volatile var sinkNow = ""

    /** Write the whitelist: the app writes /dev/micmask/targets.txt directly, and if that fails goes through the injection service; returns null = success */
    fun pushZygTargets(): String? {
        // 2.1.4: critical system processes (SystemUI, launcher, GMS…) are not written into the whitelist (the module loader also rejects them hard)
        val text = TargetSpec.zygText(ZygDeny.allowed(zygTargets))
        val direct = ShmSink.writeTargets(text) ?: return null
        if (binder == null) return direct
        return runCatching {
            call(InjectorService.TX_SINK, { it.writeInt(2); it.writeString(text) }) { r -> if (r.readInt() == InjectorService.SINK_MAGIC) r.readString() else tr("注入服务版本过旧") }
        }.getOrElse { it.message ?: direct }
    }

    /** Read the reader-side status (one target process per line); empty when the service does not support it */
    fun zygConsumers(): String = runCatching {
        call(InjectorService.TX_SINK, { it.writeInt(3) }) { r -> if (r.readInt() == InjectorService.SINK_MAGIC) r.readString().orEmpty() else "" }
    }.getOrDefault("")

    /** Choose the feed method before starting live voice changing (called on the injection service thread): if the in-process feed conditions are not met, fall back to AudioPolicy and log the reason */
    private fun selectSink() {
        if (cableMode) { runCatching { call(InjectorService.TX_SINK, { it.writeInt(1); it.writeInt(2); it.writeString(null) }) { } }; sinkNow = "cable"; return }
        val want = zygMode
        val why = when {
            !want -> null
            !zygAvailable() -> zygUnavailableWhy()
            ZygDeny.allowed(zygTargets).isEmpty() -> tr("进程内供音的目标应用白名单为空")
            else -> null
        }
        val wantShm = want && why == null
        val text = if (wantShm) TargetSpec.zygText(ZygDeny.allowed(zygTargets)) else null
        if (wantShm) ShmSink.writeTargets(text!!)?.let { L.w("In-process audio feed: the app failed to write the whitelist directly ($it), handing it to the injection service") }
        val res = runCatching {
            call(InjectorService.TX_SINK, { it.writeInt(1); it.writeInt(if (wantShm) 1 else 0); it.writeString(text) }) { r ->
                if (r.readInt() != InjectorService.SINK_MAGIC) null else (r.readInt() to r.readString())
            }
        }.getOrNull()
        sinkNow = when {
            res == null -> { if (want) L.w("In-process audio feed: the injection service is too old (does not know the feed method), falling back to AudioPolicy injection"); "policy" }
            res.first == 1 -> {
                L.i("Feed method: in-process audio feed (module Zygisk ${zygiskVersion()}), targets: ${zygTargets.sorted().joinToString()}")
                zygModuleMismatch?.let { L.w("In-process audio feed: $it") }
                // round5: only the loader of the new module understands the allowlist with users (package@userId); an old module only knows bare package names = loaded for all users of the package
                if (zygTargets.any { it.contains('@') } && !ShmSink.status().lineSequence().any { it.trim() == "targets_fmt=2" })
                    L.w("in-process feed: the module on the phone can't tell users apart (no targets_fmt=2 in its status), so ticked apps load it in every clone; flash the module of this version again to change that")
                "shm"
            }
            else -> { if (want) L.w("In-process audio feed unavailable, falling back to AudioPolicy injection: ${why ?: res.second ?: "?"}"); "policy" }
        }
    }

    /** Whether the app itself has been granted MODIFY_AUDIO_ROUTING by the system (only when the system-privilege module is installed and it becomes a priv-app) */
    fun privGranted(ctx: Context): Boolean = android.os.Build.VERSION.SDK_INT >= 29 &&
        ctx.checkSelfPermission("android.permission.MODIFY_AUDIO_ROUTING") == PackageManager.PERMISSION_GRANTED

    private fun startLocal(app: Context) {
        try {
            if (!cableMode && !privGranted(app)) { synchronized(pendingAfterBind) { pendingAfterBind.clear() }; setPhase(Phase.ERROR, notReadyMsg()); return }
            if (localSvc == null) {
                val ex = if (cableMode) "cable mode" else privHiddenApi()
                val cap = app.checkSelfPermission("android.permission.CAPTURE_AUDIO_OUTPUT") == PackageManager.PERMISSION_GRANTED
                val ai = app.applicationInfo
                L.i("MicInjector system-privilege mode: uid=${android.os.Process.myUid()} routing permission=yes CAPTURE_AUDIO_OUTPUT=${if (cap) "yes" else "no"} " +
                    "system app=${(ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0} updated=${(ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0} hidden API=$ex apk=${ai.sourceDir}")
                localSvc = InjectorService(app, true)
            }
            val s = localSvc!!
            main.post { conn.onServiceConnected(null, s) }
        } catch (t: Throwable) {
            L.e("MicInjector failed to start the injection service in system-privilege mode", t)
            synchronized(pendingAfterBind) { pendingAfterBind.clear() }
            setPhase(Phase.ERROR, tr("启动注入服务失败：{0}", t.message))
        }
    }

    /**
     * Lift this process's hidden-API restrictions (AudioSystem.setA11yServicesUids etc. are not SystemApi).
     * The module already added the package to hidden-api-whitelisted-app (effective for system apps); this is only a fallback: meta-reflection on Android 9~10. Returns a description for the log
     */
    private fun privHiddenApi(): String {
        val direct = runCatching {
            val vm = Class.forName("dalvik.system.VMRuntime")
            val rt = vm.getMethod("getRuntime").invoke(null)
            vm.getMethod("setHiddenApiExemptions", Array<String>::class.java).invoke(rt, arrayOf("L"))
        }
        if (direct.isSuccess) return "opened up"
        val meta = runCatching {
            val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDm = Class::class.java.getDeclaredMethod("getDeclaredMethod", String::class.java, arrayOf<Class<*>>()::class.java)
            val vm = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val getRt = getDm.invoke(vm, "getRuntime", null) as java.lang.reflect.Method
            val setEx = getDm.invoke(vm, "setHiddenApiExemptions", arrayOf(Array<String>::class.java)) as java.lang.reflect.Method
            setEx.invoke(getRt.invoke(null), arrayOf("L") as Any)
        }
        return if (meta.isSuccess) "opened up (meta-reflection)" else "not opened up (${direct.exceptionOrNull()?.javaClass?.simpleName}; relies on the module's allowlist)"
    }

    /** System-privilege mode: run a command as the app itself (no shell/root permission, only for diagnostics) */
    private fun localExec(cmd: String): String = runCatching {
        val p = ProcessBuilder("sh", "-c", cmd).start()
        val out = p.inputStream.bufferedReader().readText() + p.errorStream.bufferedReader().readText()
        p.waitFor(); out.trim()
    }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message}" }

    /** For the settings page: run one command as shell (or root) and return the output */
    fun shellCmd(cmd: String): String = shell(cmd)

    /** Run a command as shell via Shizuku (newProcess is private in API 13, called by reflection) */
    private fun shell(cmd: String): String = if (local) localExec(cmd) else if (rootMode) suExec(cmd) else shizukuSh(cmd)
    private fun shizukuOk() = runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    /** For the kill switch ([GuardClient]): Shizuku or root, whichever is there, whatever the run mode ([shell] only has the app's own rights in system-privilege mode) */
    fun guardShellOk() = rootOk || shizukuOk()
    fun guardSh(cmd: String): String = if (rootOk && (rootMode || !shizukuOk())) suExec(cmd) else if (shizukuOk()) shizukuSh(cmd) else "ERR no shell"
    /** Hands the protected apps to the injection process, which applies them at once → states, noted modes; null = none connected, or it didn't answer */
    fun guardCall(spec: String, copy: String): Pair<Map<GuardApp, MicGuard.State>, String>? = if (binder == null) null else runCatching {
        call(InjectorService.TX_MIC_GUARD, { it.writeString(spec); it.writeString(copy) }) { r ->
            if (r.dataAvail() < 4 || r.readInt() != InjectorService.MIC_GUARD_MAGIC) null else MicGuard.decode(r.readString().orEmpty()) to r.readString().orEmpty()
        }
    }.getOrNull()

    private fun shizukuSh(cmd: String): String = runCatching {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        val out = p.inputStream.bufferedReader().readText() + p.errorStream.bufferedReader().readText()
        p.waitFor(); out.trim()
    }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message}" }

    /**
     * After an app restart, the ":injector" shell process left by the previous process is sometimes still alive and Shizuku's remove cannot clear it,
     * so the new binding waits forever for the callback (1.15 log: failed to connect 3 times, fine only after re-authorizing). Clean it up directly by process name.
     */
    private fun killStaleInjector(app: Context) { sweepInjectors(app, "cold start / mode change") }

    /** pid of the current injection process (reported by the injection process when it registers with TX_GUARD; -1 = unknown or old version) */
    @Volatile var injPid = -1
        private set
    private val sweepLock = Any()

    /**
     * Clean up injection processes (exitstuck): find all <package>:injector processes (except [keep]), first write a stop request (DIR/stop.<pid>,
     * the injection process watchdog unregisters injection and restores the accessibility uid within ≤0.5 s, then kills itself), and if still alive after 2.5 s, kill -9 (AudioPolicy is unregistered by the system when the process dies).
     * Every pid, reason and result is logged. Needs Shizuku / Root; system-privilege mode has no separate process and returns directly. Returns a summary for the user.
     */
    fun sweepInjectors(app: Context?, why: String, keep: Int = -1): String = synchronized(sweepLock) {
        if (local) return tr("系统权限模式没有独立的注入进程")
        if (!shizukuPermitted()) return if (rootMode) tr("需要 Root 授权才能结束注入进程") else tr("需要 Shizuku 授权才能结束注入进程")
        val pkg = app?.packageName ?: BuildConfig.APPLICATION_ID
        val dir = InjectorGuard.DIR
        val ps = shell("ps -A -o PID,USER,NAME | grep -F '$pkg:injector' | grep -v grep")
        if (ps.startsWith("ERR")) { L.w("cleaning up injection processes [$why]: process query failed $ps"); return tr("查不到进程：{0}", ps) }
        val rows = ps.lines().mapNotNull { l -> l.trim().split(Regex("\\s+")).takeIf { it.size >= 2 }?.let { a -> a[0].toIntOrNull()?.let { it to a[1] } } }
        val pids = rows.filter { it.first != keep }.map { it.first }
        if (pids.isEmpty()) {
            L.i("cleaning up injection processes [$why]: no${if (keep > 0) " (keeping current pid=$keep) " else ""}other injection processes")
            importGuardLog(app)
            return tr("没有残留的注入进程")
        }
        expectExit("cleaning up the injection process [$why]")
        L.w("cleaning up injection processes [$why]: found ${rows.filter { it.first != keep }.joinToString { "pid=${it.first}(${it.second})" }}${if (keep > 0) ", keeping current pid=$keep" else ""}; sending stop requests first")
        shell("mkdir -p $dir; for p in ${pids.joinToString(" ")}; do echo app-sweep > $dir/stop.\$p; done")
        val t0 = android.os.SystemClock.elapsedRealtime()
        var left = pids
        while (left.isNotEmpty() && android.os.SystemClock.elapsedRealtime() - t0 < 2500) {
            Thread.sleep(250)
            val alive = shell("for p in ${left.joinToString(" ")}; do [ -d /proc/\$p ] && echo \$p; done").lines().mapNotNull { it.trim().toIntOrNull() }.toSet()
            left = left.filter { it in alive }
        }
        val graceful = pids - left.toSet()
        if (graceful.isNotEmpty()) L.i("cleaning up injection processes [$why]: $graceful unregistered injection and exited by themselves after receiving the stop request (${android.os.SystemClock.elapsedRealtime() - t0}ms)")
        if (left.isNotEmpty()) {
            val r = shell("kill -9 ${left.joinToString(" ")} 2>&1")
            Thread.sleep(200)
            val still = shell("for p in ${left.joinToString(" ")}; do [ -d /proc/\$p ] && echo \$p; done").lines().mapNotNull { it.trim().toIntOrNull() }
            L.w("cleaning up injection processes [$why]: $left did not exit within 2.5 s (old version or stuck), kill -9 sent ${r.ifEmpty { "ok" }}${if (still.isNotEmpty()) "; still alive: $still" else ""}")
        }
        shell("rm -f ${pids.joinToString(" ") { "$dir/stop.$it" }}")
        importGuardLog(app)
        if (keep < 0 || injPid in pids) { injPid = -1 }
        return tr("已结束 {0} 个注入进程", pids.size)
    }

    /**
     * Import the cleanup records the injection process left in files (records of it cleaning itself up and exiting when the app was gone), cleared after import;
     * callfail: then import the crash records crash-<pid>.txt (uncaught Java exceptions, shell-side logcat of an injection process that ended abnormally last time), deleted after import.
     * Called when the app connects to the injection service, on the startup check, on cleanup, and before exporting logs.
     */
    fun importGuardLog(app: Context?) {
        if (local || !shizukuPermitted()) return
        val f = InjectorGuard.LOG
        val t = shell("[ -s $f ] && cat $f && : > $f")
        if (t.isNotBlank() && !t.startsWith("ERR")) t.lines().filter { it.isNotBlank() }.takeLast(100).forEach { L.i("injection process cleanup record: $it") }
        val dir = InjectorGuard.DIR
        val c = shell("for f in $dir/crash-*.txt; do [ -s \"\$f\" ] && { echo \"=== \$f\"; tail -n 400 \"\$f\"; }; rm -f \"\$f\"; done")
        if (c.isNotBlank() && !c.startsWith("ERR")) L.w("injection process crash / abnormal exit records (shell side):\n" + c.lines().takeLast(500).joinToString("\n"))
    }

    // ------------------------------------------------------------ callfail: injection process death diagnosis (app side)

    /** Time of this connection (wall clock / boot clock), the latest app → injection service transaction code and its start time */
    @Volatile private var connWallMs = 0L
    @Volatile private var connElapsed = 0L
    @Volatile private var lastTx = 0
    @Volatile private var lastTxAt = 0L
    @Volatile private var deadNoted = false
    /** Set when the app itself makes the injection process exit / cleans up (a disconnect within the next 5 s is not treated as abnormal) */
    @Volatile private var expectExitUntil = 0L
    @Volatile private var expectWhy = ""
    private fun expectExit(why: String) { expectWhy = why; expectExitUntil = android.os.SystemClock.elapsedRealtime() + 5000 }

    /** Transaction code → name (the TX_* constants in InjectorService's companion object, fetched once by reflection) */
    private val txNames: Map<Int, String> by lazy {
        runCatching {
            InjectorService::class.java.declaredFields.filter { it.name.startsWith("TX_") && java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
                .associate { it.isAccessible = true; it.getInt(null) to it.name }
        }.getOrDefault(emptyMap())
    }
    private fun txName(code: Int) = if (code == 0) "(none)" else txNames[code] ?: "TX#$code"

    /** transact in call() threw DeadObjectException: record which transaction it was (logged in detail only once per connection) */
    private fun noteDead(code: Int, e: Throwable) {
        if (deadNoted) return
        deadNoted = true
        val since = if (connElapsed > 0) android.os.SystemClock.elapsedRealtime() - connElapsed else -1
        L.w("MicInjector call ${txName(code)} failed: ${e.javaClass.simpleName}${e.message?.let { " ($it)" } ?: ""} -- the injection process is gone (pid=$injPid, ${since}ms after connecting)")
    }

    /** Injection service disconnected: record the scene; if it was not ended by the app, grab shell-side logcat / stdio / /proc in the background to work out how it went away */
    private fun noteDisconnect() {
        val now = android.os.SystemClock.elapsedRealtime()
        val pid = injPid
        val expected = now < expectExitUntil
        val since = if (connElapsed > 0) now - connElapsed else -1
        L.w("MicInjector injection service disconnect details: pid=$pid ${since}ms after connecting, last call=${txName(lastTx)}(${if (lastTxAt > 0) "${now - lastTxAt}ms ago" else "-"})" +
            (if (expected) " expected ($expectWhy)" else " not ended by the app"))
        if (expected || local || connWallMs == 0L) return
        val since0 = connWallMs - 5000
        connWallMs = 0L
        val app = appCtx
        val viaShizuku = !connSelf && !rootMode
        Thread({ diagnoseDeath(app, pid, since0, viaShizuku) }, "injector-death").apply { isDaemon = true; start() }
    }

    private fun diagnoseDeath(app: Context?, pid: Int, sinceWallMs: Long, viaShizuku: Boolean = false) {
        runCatching {
            Thread.sleep(1200)   // time for crash_dump / tombstoned to finish writing and lmkd to log
            val dir = InjectorGuard.DIR
            val proc = if (pid > 0) shell("if [ -d /proc/$pid ]; then echo still there; grep -E '^(Name|State|PPid|Uid)' /proc/$pid/status; else echo gone; fi").replace('\n', ' ') else "pid unknown (died before TX_GUARD)"
            val lc = shell(InjectorGuard.crashLogCmd(pid, sinceWallMs))
            val so = if (pid > 0) shell("tail -n 60 $dir/stdio.$pid.log 2>/dev/null") else ""
            val n = lc.lines().count { it.isNotBlank() && !it.startsWith("ERR") }
            L.w("MicInjector injection process death diagnosis: pid=$pid /proc: $proc\n--- shell-side logcat ($n lines) ---\n" + lc.ifBlank { "(no match: no tombstone / lmkd / avc record; perhaps kill -9, or the log buffer has moved on)" } +
                (if (so.isNotBlank() && !so.startsWith("ERR")) "\n--- injection process stdout/stderr (end) ---\n$so" else ""))
            // alpha.32: an injection process started via the Shizuku user service died with the signature of a third-party compat build → remember it, use self-start next time (show the explanation if self-start does not work either)
            if (viaShizuku && app != null && ShizukuCompatGate.isCompatDeath(lc + "\n" + so)) onCompatDeath(app)
            // the app has already captured it: delete its start registration and stdio, so the next injection process does not capture again
            if (pid > 0) shell("rm -f $dir/inj.$pid.start $dir/stdio.$pid.log")
            importGuardLog(app)
        }.onFailure { L.w("MicInjector injection process death diagnosis failed: ${it.message}") }
    }

    /** Whether this app process has already restarted the injection process because of a different build id (only once) */
    @Volatile private var buildRestarted = false

    /**
     * Makes an old injection process clean up and leave, then starts it again in the current mode (used when BUILD_ID differs, and when the mixer's answer has the wrong magic).
     * At most once per app process ([buildRestarted]), so it can't loop.
     */
    private fun restartStale(service: IBinder, why: String) {
        buildRestarted = true
        binder = null
        L.w("MicInjector $why: asking the old one to leave and starting again")
        val app = appCtx
        Thread {
            exitInjector(service, "the injection process has another version than the app")
            if (app != null) {
                if (!rootMode) runCatching { Shizuku.unbindUserService(args(app), conn, true) }
                sweepInjectors(app, "injection process version mismatch")
                main.post { selfLaunched = false; setPhase(Phase.CONNECTING, tr("正在启动注入服务…")); if (rootMode) startRoot(app) else startConnect(app) }
            }
        }.start()
    }

    /** Build id reported by the injection process (TX_GUARD op 5); an old one doesn't know op 5 → null */
    private fun buildIdOf(b: IBinder): String? {
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInt(5)
            if (!b.transact(InjectorService.TX_GUARD, d, r, 0)) return null
            r.readException()
            if (r.dataAvail() < 8 || r.readInt() != InjectorService.GUARD_MAGIC) return null
            r.readInt()
            return if (r.dataAvail() > 0) r.readString() else null
        } finally { d.recycle(); r.recycle() }
    }

    /** Make an injection process clean itself up and exit (TX_GUARD EXIT); an old version that does not recognize it gets TX_DISARM */
    private fun exitInjector(b: IBinder, why: String) {
        expectExit(why)
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInt(2); d.writeString(why)
            b.transact(InjectorService.TX_GUARD, d, r, 0)
            r.readException()
            if (r.dataAvail() >= 8 && r.readInt() == InjectorService.GUARD_MAGIC) { L.i("MicInjector injection process pid=${r.readInt()} cleaned itself up and exited: $why"); return }
        } catch (t: Throwable) { L.w("MicInjector asking the injection process to exit failed: ${t.message}") } finally { d.recycle(); r.recycle() }
        runCatching { val d2 = Parcel.obtain(); val r2 = Parcel.obtain(); try { b.transact(InjectorService.TX_DISARM, d2, r2, 0) } finally { d2.recycle(); r2.recycle() } }
    }

    /**
     * At app startup: injection processes left by the previous app process are orphans (normally they exit by themselves when the app dies); clean them up and import the cleanup records.
     * Waits up to about 8 s for the Shizuku binder / Root check to be ready; if the user has already started connecting to the injection service in the meantime, do nothing (the connection flow cleans up by itself).
     */
    fun startupSweep(app: Context) {
        if (local || forceNormal) return
        Thread {
            var n = 0
            while (n++ < 32 && !shizukuPermitted()) Thread.sleep(250)
            if (!shizukuPermitted()) { L.i("startup check of injection processes: no ${if (rootMode) "Root" else "Shizuku"} authorization, skipping"); return@Thread }
            val go = java.util.concurrent.CountDownLatch(1)
            var run = false
            main.post {
                run = !staleCleared && binder == null && synchronized(pendingAfterBind) { pendingAfterBind.isEmpty() }
                if (run) staleCleared = true
                go.countDown()
            }
            go.await(2, java.util.concurrent.TimeUnit.SECONDS)
            if (run) { sweepInjectors(app, "checking for leftovers when the app starts"); runCatching { restoreFocusLeftovers() }.onFailure { L.w("audio focus guard: restoring at app start failed: ${it.message}") } }
            else L.i("startup check of injection processes: already connecting to the injection service, leaving cleanup to the connection flow")
        }.start()
    }

    /**
     * round11 P1-c: setting "Clear source-switch records". If an injection process is running, have it delete them (also clearing the in-memory records); then delete the files again as shell (Shizuku / root) or inside the app process (system-privilege mode),
     * so it can be cleared even when no injection process is running. Returns the result for the user.
     */
    fun clearSwitchRecords(app: Context): String {
        val names = listOf("tgt_silence_fail.txt", "voip_silence.txt")
        val viaSvc = if (binder == null) null else runCatching {
            call(InjectorService.TX_GUARD, { it.writeInt(4) }) { r -> if (r.dataAvail() >= 8 && r.readInt() == InjectorService.GUARD_MAGIC) { r.readInt(); if (r.dataAvail() > 0) r.readString() else null } else null }
        }.getOrNull()
        // System-privilege mode: the injection service is in the app process, the records are in no_backup/injector-models
        runCatching { names.forEach { File(File(app.noBackupFilesDir, "injector-models"), it).delete() } }
        val viaShell = if (!local && shizukuPermitted()) runCatching {
            shell("rm -f " + names.joinToString(" ") { "/data/local/tmp/micmask-models/$it" } + " && echo ok").trim()
        }.getOrNull() else null
        runCatching { clearShellNoRoute(app) }
        runCatching { clearShizukuCompat(app) }
        L.i("clear source-switch records: injection process=${viaSvc ?: "not connected/old version"} shell=${viaShell ?: "unavailable"}")
        return if (viaSvc != null || viaShell?.endsWith("ok") == true || local) tr("已重置换源，下次变声重新判定")
            else tr("没有 Shizuku / Root 授权，无法重置换源")
    }

    /** Privacy wipe: the injection process's own log and its copy of the focus voiceprint. False = the shell folder couldn't be reached */
    fun wipeShellTraces(app: Context): Boolean {
        val names = listOf("shellmain.log", "alkove/voiceprint.json")
        runCatching { names.forEach { File(File(app.noBackupFilesDir, "injector-models"), it).delete() } }   // system-privilege mode
        if (local) return true
        if (!shizukuPermitted()) return false
        return runCatching { shell("rm -f " + names.joinToString(" ") { "/data/local/tmp/micmask-models/$it" } + " && echo ok").trim().endsWith("ok") }.getOrDefault(false)
    }

    /** Setting "Stop injection": first make the current one clean itself up and exit, then clear all injection processes (including stuck ones) */
    fun forceKillAll(app: Context): String {
        livePollOwner.set(null)
        liveOn = false; perfLine = ""; perfDetail = ""; clearFxAutoOff(); kxSig = 0; mixSig = 0; speechState = ""; speechSeq = 0
        val b = binder
        if (b != null && b !is InjectorService) exitInjector(b, "forced stop by the user")
        else if (b is InjectorService) runCatching { call(InjectorService.TX_DISARM) { } }
        val r = sweepInjectors(app, "forced stop by the user")
        setPhase(Phase.IDLE, tr("已停止注入，真麦克风已还原"))
        return r
    }

    /** Binding watchdog: if not connected within 8 s, forcibly remove the old service process (including long-lived processes left by old versions) and bind again */
    private fun doBind(app: Context) {
        val attempt = ++bindAttempt
        L.i("MicInjector binding the injection service, attempt ${attempt} version=${BuildConfig.VERSION_CODE}")
        runCatching { logShizukuServer(app) }
        runCatching { Shizuku.bindUserService(args(app), conn) }
            .onFailure { L.e("bindUserService", it); setPhase(Phase.ERROR, tr("启动注入服务失败：{0}", it.message)); return }
        // The first time a shell process starts after a fresh install/upgrade it must compile and verify the dex of the whole APK, which can take far longer than 5 s.
        // 1.15~1.17 removed and retried every 5 s, which kills the starting process over and over → it never connects.
        // Now: as long as the process exists, keep waiting (up to 40 s); rebind only when there is not even a process.
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun check(n: Int) {
            if (binder?.pingBinder() == true || bindAttempt != attempt) return
            Thread {
                val ps = shell("ps -A -o PID,NAME,S | grep -F '${app.packageName}:injector' | grep -v grep").replace('\n', ';')
                val waited = (android.os.SystemClock.elapsedRealtime() - t0) / 1000
                main.post {
                    if (binder?.pingBinder() == true || bindAttempt != attempt) return@post
                    L.i("MicInjector waiting for the injection service ${waited}s process: ${ps.ifEmpty { "none" }}")
                    when {
                        waited >= 30 || (ps.isEmpty() && waited >= 12 && selfLaunched) -> {
                            L.w("MicInjector injection service did not connect (attempt ${attempt}, ${waited}s)")
                            synchronized(pendingAfterBind) { pendingAfterBind.clear() }
                            setPhase(Phase.ERROR, tr("注入服务连不上：请在 Shizuku 里停止再启动服务后重试"))
                            Thread { val sl = shell("tail -n 40 /data/local/tmp/micmask-models/shellmain.log"); L.w("MicInjector self-start log: $sl"); val spid = Regex("pid=(\\d+)").find(sl)?.groupValues?.get(1); if (spid != null) L.w("MicInjector self-started process system log:\n" + shell("logcat -d -t 2000 | grep -E ' $spid |$spid\\]|pid=$spid|pid $spid|\\($spid\\)' | tail -n 60")); L.w("MicInjector system log:\n" + shell("logcat -d -t 400 | grep -i -E 'shizuku|micmask|injector|app_process|UserService|AndroidRuntime' | tail -n 80")) }.start()
                        }
                        ps.isEmpty() && waited >= 4 && !selfLaunched -> {
                            L.w("MicInjector Shizuku did not start the injection process within ${waited}s, switching to self-start")
                            selfLaunched = true
                            runCatching { Shizuku.unbindUserService(args(app), conn, true) }
                            Thread { selfLaunch(app) }.start()
                            main.postDelayed({ check(n + 1) }, 2500)
                        }
                        else -> {
                            if (n == 1) setPhase(Phase.CONNECTING, tr("首次启动注入服务较慢，请稍等…"))
                            main.postDelayed({ check(n + 1) }, 2500)
                        }
                    }
                }
            }.start()
        }
        main.postDelayed({ check(0) }, 2500)
    }

    // ------------------------------------------------------------ public API

    /** uid of the target app; -1 if not installed */
    fun uidOf(ctx: Context, pkg: String): Int = runCatching {
        ctx.packageManager.getApplicationInfo(pkg, 0).uid
    }.getOrDefault(-1)

    /** round5: appId of a package (also found if it is only installed in a clone and not in the main space: MATCH_UNINSTALLED_PACKAGES); -1 if not found */
    fun appIdOf(ctx: Context, pkg: String): Int {
        val u = uidOf(ctx, pkg).takeIf { it >= 0 }
            ?: runCatching { ctx.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).uid }.getOrDefault(-1)
        return if (u < 0) -1 else CloneUids.appId(u)
    }
    /** The user the app itself runs in ("main space") */
    fun myUserId(): Int = CloneUids.userId(android.os.Process.myUid())

    /** round5: parsed target setting: uids to send to the injection side, user filter (appId → allowed users, null = no limit), entries that weren't found */
    class Targets(val uids: IntArray, val filter: Map<Int, Set<Int>?>, val missing: List<String>)

    /** Target setting (comma-separated: package / package@userId, see [TargetSpec]) → uid list + user filter */
    fun resolveTargets(ctx: Context, spec: String): Targets {
        val me = myUserId()
        val uids = LinkedHashSet<Int>(); val filter = LinkedHashMap<Int, Set<Int>?>(); val missing = ArrayList<String>()
        for ((pkg, users) in TargetSpec.userFilter(TargetSpec.tokens(spec))) {
            val aid = appIdOf(ctx, pkg)
            if (aid < 0) { missing += pkg; continue }
            if (users == null) {
                // Old setting (bare package name): the uid of the main space; the injection side adds all clones by package (as before round5)
                uids += uidOf(ctx, pkg).takeIf { it >= 0 } ?: CloneUids.uidOf(me, aid)
                filter[aid] = null
            } else {
                users.sorted().forEach { uids += CloneUids.uidOf(it, aid) }
                filter[aid] = if (filter.containsKey(aid) && filter[aid] == null) null else (filter[aid].orEmpty() + users)
            }
        }
        return Targets(uids.toIntArray(), filter, missing)
    }

    /** Sends the user filter (for the next arm); an old injection service that doesn't know it ignores it */
    private fun sendTargetUsers(filter: Map<Int, Set<Int>?>) {
        runCatching { call(InjectorService.TX_TARGET_USERS, { p ->
            p.writeInt(filter.size)
            filter.forEach { (aid, us) -> p.writeInt(aid); if (us == null) p.writeInt(-1) else { p.writeInt(us.size); us.forEach { p.writeInt(it) } } }
        }) { } }.onFailure { L.w("MicInjector sending the target user filter failed: ${it.message}") }
    }

    /** The app cuts the target uids to the limit of the injection side ([TargetWire.MAX]): logs it and shows a toast */
    private fun clampUids(app: Context, uids: IntArray): IntArray {
        val (keep, cut) = TargetWire.clamp(uids)
        if (cut > 0) {
            L.w("MicInjector ${uids.size} target uids, over the limit of ${TargetWire.MAX}, only taking over the first ${keep.size} ($cut dropped)")
            main.post { android.widget.Toast.makeText(app, tr("目标应用太多（{0} 个），只接管前 {1} 个；建议改用「自动识别」", uids.size, keep.size), android.widget.Toast.LENGTH_LONG).show() }
        }
        return keep
    }

    /** round5: installed apps of each user except the main one, for the clones in "Chosen apps". [UserApps.kind]: see [CloneUids.userKind] */
    class UserApps(val id: Int, val kind: Int, val pkgs: List<String>)

    /**
     * Asks the injection service first (shell / root can look across users, MIUI dual apps 999 included), then adds the users of the same profile group with LauncherApps (work profile, AOSP clone profile).
     * Only the latter if the injection service isn't connected. Blocking, not on the main thread.
     */
    fun userApps(ctx: Context): List<UserApps> {
        val me = myUserId()
        val m = LinkedHashMap<Int, Pair<Int, LinkedHashSet<String>>>()
        // Permission granted but the injection service isn't connected yet: connect (at most 4 s); users outside the profile group, such as MIUI dual apps 999, can only be found by the injection service
        if (binder == null && shizukuGranted()) runCatching {
            val l = java.util.concurrent.CountDownLatch(1)
            ensureBound(ctx.applicationContext) { l.countDown() }
            l.await(4, java.util.concurrent.TimeUnit.SECONDS)
        }
        if (binder != null) runCatching {
            call(InjectorService.TX_USER_APPS, { it.writeInt(me) }) { r ->
                if (r.dataAvail() >= 8 && r.readInt() == InjectorService.USER_APPS_MAGIC) {
                    repeat(r.readInt()) {
                        val id = r.readInt(); val flags = r.readInt(); val type = r.readString(); val name = r.readString()
                        val n = r.readInt(); val pk = LinkedHashSet<String>(); repeat(n) { r.readString()?.let { pk += it } }
                        m[id] = CloneUids.userKind(id, me, flags, type, name) to pk
                    }
                }
            }
        }.onFailure { L.w("MicInjector asking the injection service for cloned apps failed: ${it.message}") }
        runCatching {
            val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
            val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
            for (h in um.userProfiles) {
                val id = h.hashCode(); if (id == me) continue
                val type = if (android.os.Build.VERSION.SDK_INT >= 35) runCatching { la.getLauncherUserInfo(h)?.userType }.getOrNull() else null
                val pk = la.getActivityList(null, h).map { it.applicationInfo.packageName }
                val cur = m[id]
                if (cur == null) m[id] = CloneUids.userKind(id, me, 0, type, null) to LinkedHashSet(pk)
                else cur.second += pk
            }
        }.onFailure { L.w("MicInjector asking LauncherApps for profile apps failed: ${it.message}") }
        return m.map { (id, v) -> UserApps(id, v.first, v.second.toList()) }
    }

    /**
     * Load [wav] and take over the target app's microphone. It plays automatically when the target starts recording, and the real mic is restored automatically when the recording ends.
     * Returns immediately; the result goes through [onPhase].
     */
    fun inject(ctx: Context, wav: File, targetPkg: String, timeoutMs: Long = 60_000L) {
        val app = ctx.applicationContext
        val tg = resolveTargets(app, targetPkg)
        val uids = if (scopeAuto) IntArray(0) else clampUids(app, tg.uids)
        if (uids.isEmpty() && !scopeAuto) { setPhase(Phase.ERROR, tr("没找到目标 App：{0}", targetPkg)); return }
        ensureBound(app) {
            Thread {
                try {
                    val raw = toPcm48kStereo(app, wav)
                    val loaded = loadPcm(app, raw)
                    raw.delete()
                    if (loaded <= 0) { setPhase(Phase.ERROR, tr("语音装载失败")); return@Thread }
                    if (!scopeAuto) sendTargetUsers(tg.filter)
                    GuardClient.check()   // the injection process has to know the protected apps before it feeds them
                    val err = arm(uids, timeoutMs, auto = true)
                    if (err != null) { setPhase(Phase.ERROR, err); return@Thread }
                    setPhase(Phase.WAITING, tr("已接管麦克风（{0} 个 App），现在去按住说话", uids.size))
                    pollUntilIdle()
                } catch (t: Throwable) {
                    L.e("MicInjector injection failed", t)
                    setPhase(Phase.ERROR, tr("注入失败：{0}", t.message))
                }
            }.start()
        }
    }

    // ------------------------------------------------------------ live voice changing

    @Volatile var liveOn = false
        private set

    // Each poll owns its lifetime even when a new session sets liveOn again.
    private val livePollOwner = java.util.concurrent.atomic.AtomicReference<Any?>()

    /** Start live voice changing: real mic → pitch change → continuous injection into [targetPkg] (comma-separated for several). [status] is the callback for running-state text. */
    fun startLive(ctx: Context, targetPkg: String, semis: Float, source: Int, external: Boolean = false, primeMs: Int = 100, rvcInShell: Boolean = false, speech: Boolean = false, status: (String) -> Unit) {
        val app = ctx.applicationContext
        // round5: a target may have a user (package@userId, clones ticked per user); a bare package name of the old settings = main space + all clones
        val tg = resolveTargets(app, targetPkg)
        if (tg.missing.isNotEmpty() && !scopeAuto) L.i("MicInjector these target apps are not installed on this phone: ${tg.missing.joinToString()}")
        val uids0 = if (scopeAuto) IntArray(0) else tg.uids
        // round7 N12: system apps (system phone com.android.phone / incallui etc., uid < 10000) cannot be taken over by injection; filter them on the app side first and give a plain-language hint
        val sys = uids0.filter { CloneUids.appId(it) < 10000 }
        val uids = clampUids(app, uids0.filter { CloneUids.appId(it) >= 10000 }.toIntArray())
        if (sys.isNotEmpty()) L.w("MicInjector the targets contain system apps uid=${sys.joinToString()} (such as the system phone), which cannot be voice-changed, skipped")
        if (uids.isEmpty() && !scopeAuto && !cableMode) {
            val msg = if (sys.isNotEmpty()) tr("系统电话（运营商通话）等系统应用不能变声，只支持微信、QQ、游戏等网络语音") else tr("没找到目标 App：{0}", targetPkg)
            L.w("MicInjector live voice changing not started: $msg")
            status(tr("启动失败：{0}", msg)); return
        }
        if (!shizukuGranted()) { status(notReadyMsg()); return }
        // alpha.32: if this device's shell is remembered as lacking the audio routing permission (same device + same authorization mode + same version) → no longer start injection and show the explanation (entry points such as Link receiving that do not go through the UI's toggleLive)
        if (shellRouteBlocked(app)) {
            L.i("MicInjector live voice changing not started: remembered that this device's shell has no MODIFY_AUDIO_ROUTING (${routeGateMode()}), no longer starting injection")
            main.post { onShellNoRoute?.invoke() }
            status(tr("启动失败：{0}", tr("这台手机的系统不允许 Shizuku / adb 注入麦克风"))); return
        }
        if (shizukuCompatBlocked(app)) {
            L.i("MicInjector live voice changing not started: remembered that this device is a third-party Shizuku compat build and self-start does not work either (${shizukuCompatKey(app)}), no longer starting injection")
            main.post { onShizukuCompat?.invoke(true) }
            status(tr("启动失败：{0}", tr("当前 Shizuku 不是官方版"))); return
        }
        // System-privilege mode records the real mic inside the app process and needs the app's own recording permission (in Shizuku/ROOT mode the shell records, not needed)
        if (local && app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status(tr(if (cableMode) "需要麦克风权限才能录音" else "系统权限模式需要录音权限：请在系统设置里允许 MicMask 使用麦克风")); return
        }
        ensureBound(app) {
            Thread {
                selectSink()
                runCatching { GuardClient.check() }   // the injection process has to know the protected apps before it feeds them
                if (!scopeAuto) sendTargetUsers(tg.filter)
                val err = runCatching {
                    sendMuted()   // before the start: a muted restart must not let a moment of voice through
                    startFx?.let { putFx(it(), -1) }   // fails → no start
                    startBleep?.let { b -> putBleep(b())?.let { return@runCatching it } }
                    startAlarm?.let { a -> putAlarm(a())?.let { return@runCatching it } }
                    call(InjectorService.TX_LIVE_START, {
                        // round5: the head (uid list + semis / recording source / AI flag) is always encoded by TargetWire; the injection side reads all n
                        TargetWire.writeLiveHead(ParcelWire(it), TargetWire.LiveHead(uids, semis, source or (if (recCompat) InjectorService.REC_COMPAT_FLAG else 0) or (if (speech) InjectorService.SPEECH_FLAG else 0), external, primeMs, rvcInShell))
                        writeTune(it)
                    }) { r -> r.readString() }
                }.getOrElse { it.message ?: tr("调用失败") }
                if (err != null) {
                    if (ShellRouteGate.isRoutingErr(err) && !privMode) rememberShellNoRoute(app)
                    main.post { status(tr("启动失败：{0}", err)) }; setPhase(Phase.ERROR, tr("实时变声启动失败：{0}", err)); return@Thread
                }
                recPathNow = ""; underNow = -1L; stuckFired = false; echoFired = false; slowNow = false; leakNow = false; bleepBad = false; alarmState = ""; alarmNews = ""; alarmQuiet = false; alarmLine = ""; cableGone = false; appNow = ""
                latReset()
                val poll = Any()
                livePollOwner.set(poll)
                liveOn = true
                mutePref(app).edit().putBoolean("live", true).apply()
                var lastBench = ""
                // The summary callback is taken once at the start: benchReporter stamps it with this session (a late summary of an old one isn't written); without one, the global onBench
                val reportBench = benchReporter?.invoke() ?: onBench
                setPhase(Phase.LIVE, tr("实时变声中"))
                var held = false
                while (liveOn && livePollOwner.get() === poll) {
                    keepMuted(app)
                    val s = status()
                    if (livePollOwner.get() !== poll) break
                    val kv = s.split("|").mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 } }
                        .associate { it[0] to it[1] }
                    if (kv["phase"] == "HOLD") {
                        if (!held) { held = true; L.w("MicInjector voice changing failed, the injection process sends silence until stopped"); main.post { onHold?.invoke() } }
                        perfLine = ""; perfDetail = ""; anonNow = null; aiSt = null; leakNow = false
                        main.post { status(tr("变声出错，现在只发送静音，对方听不到你的真实声音。按「停止」归还麦克风。") + kv["err"].orEmpty().let { if (it.isEmpty()) "" else "\n" + tr(it) }) }
                        Thread.sleep(300); continue
                    }
                    if (kv["phase"] != "LIVE") {
                        // stopLive() clears liveOn before disarming, so still-true here = it stopped without the user (error, shell died)
                        if (liveOn) { L.w("MicInjector voice changing stopped unexpectedly"); main.post { onUnexpectedStop?.invoke() } }
                        liveOn = false; perfLine = ""; perfDetail = ""; clearFxAutoOff(); kxSig = 0; mixSig = 0; anonNow = null; aiSt = null; speechState = ""; speechSeq = 0
                        if (appNow.isNotEmpty()) { appNow = ""; main.post { onTargetApp?.invoke("") } }
                        val e = kv["err"].orEmpty()
                        main.post { if (livePollOwner.get() === poll) status(if (e.isNotEmpty()) tr("已停止：{0}", e) else tr("已停止")) }
                        setPhase(if (e.isNotEmpty()) Phase.ERROR else Phase.IDLE, if (e.isNotEmpty()) e else tr("实时变声已停止"))
                        break
                    }
                    engGen = kv["gen"]?.toIntOrNull() ?: -1
                    (kv["fxoff"]?.toIntOrNull() ?: 0).let { fo -> if (fo != fxAutoOff) { fxAutoOff = fo; main.post { onFxAutoOff?.invoke(fo) } } }
                    engState = kv["eng"].orEmpty()
                    anonNow = kv["anon"]?.toFloatOrNull(); aiSt = kv["aist"]?.toFloatOrNull()
                    speechState = kv["sp"].orEmpty(); speechLang = kv["spL"].orEmpty(); speechText = kv["spT"].orEmpty(); speechOut = kv["spO"].orEmpty(); speechWhy = kv["spW"].orEmpty(); speechSeq = kv["spN"]?.toIntOrNull() ?: 0
                    noteCorrupt(engState)
                    // round7 R1: the injection process reports that inference loading is stuck (engineLock has made no progress for 30 s) → hand over to the UI to restart the injection process automatically (triggered once per voice-changing session)
                    // Speaker echo risk (judged by the shell, at most once per voice-changing session) → UI dialog / Toast ("don't show again" is managed by the UI)
                    val leak = kv["leak"] == "1"
                    if (leak && !leakNow) { L.w("MicInjector injection process reports a real-voice leak"); main.post { if (livePollOwner.get() === poll) onLeak?.invoke() } }
                    leakNow = leak
                    (kv["cable"] == "unplugged").let { if (it != cableGone) main.post { if (livePollOwner.get() === poll) onCable?.invoke(it) }; cableGone = it }
                    (kv["bleep"] == "error").let { if (it && !bleepBad) main.post { if (livePollOwner.get() === poll) onBleepError?.invoke() }; bleepBad = it }
                    alarmQuiet = kv["alarmQ"] == "1"
                    kv["alarmN"].orEmpty().let { if (it != alarmNews) { alarmNews = it; if (it.isNotEmpty()) main.post { if (livePollOwner.get() === poll) onAlarm?.invoke(it.substringAfter(':').split(',')) } } }
                    kv["alarm"].orEmpty().let { if (it != alarmState) { alarmState = it; if (it == "error" || it == "slow") main.post { if (livePollOwner.get() === poll) onAlarmBad?.invoke(it) } } }
                    val app = kv["app"].orEmpty()
                    if (app != appNow) { appNow = app; main.post { if (livePollOwner.get() === poll) onTargetApp?.invoke(app) } }
                    if (kv["echo"] == "1" && !echoFired) { echoFired = true; L.i("MicInjector injection process reports speaker echo risk"); main.post { if (livePollOwner.get() === poll) onEchoRisk?.invoke() } }
                    if (kv["stuck"] == "1" && !stuckFired) { stuckFired = true; L.w("MicInjector injection process reports inference loading stuck, restarting the injection process automatically"); main.post { if (livePollOwner.get() === poll) onEngineStuck?.invoke() } }
                    benchNow = kv["bench"].orEmpty(); procNow = kv["proc"].orEmpty()
                    kv["recPath"]?.takeIf { it.isNotEmpty() }?.let { recPathNow = it }
                    kv["under"]?.toLongOrNull()?.let { underNow = it }
                    kv["bench"]?.takeIf { it.isNotEmpty() && it != lastBench }?.let { b -> lastBench = b; reportBench?.invoke(b) }
                    perfOf(kv)
                    (";slow:1" in kv["perf"].orEmpty()).let { if (it && !slowNow) { L.w("MicInjector injection process reports that the AI voice is too slow for this phone"); main.post { if (livePollOwner.get() === poll) onTooSlow?.invoke() } }; slowNow = it }
                    main.post { if (livePollOwner.get() === poll) status((modeLabel ?: if (external) tr("AI 变声") else tr("普通变声")) + (if (kv["sink"] == "shm") tr(" · 进程内供音") else "") + tr(" · 麦电平 {0} · 目标在录={1} · 缓冲 {2} ms · 断流 {3}", kv["live"], kv["recs"], (kv["outBuf"]?.toIntOrNull() ?: 0) / 48, kv["under"]) + (kv["eng"]?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: statusExtra?.invoke()?.let { " · $it" } ?: "") +
                        // Original shell-side micHint text (for i18n_check): tr("没有收到麦克风数据，正在重建录音") tr("麦克风被系统静音，采集到的是纯静音") tr("目标应用在录音，但采集到的一直是纯静音") tr("麦克风被系统静音") tr("通话占用了降噪录音，已自动改用原始麦克风") tr("麦克风只录到静音，正在换录音方式") tr("麦克风只录到静音：请检查系统的麦克风权限/隐私开关，或在设置里换录音方式")
                        // alpha.18 source-switch hints: tr("目标被系统静音，已切换方案：原始麦克风 + 无障碍登记") tr("目标被系统静音，已切换方案：无障碍录音") tr("目标被系统静音，已切换方案：未处理录音 + 无障碍登记") tr("目标被系统静音，已切换方案：原始麦克风") tr("目标仍被系统静音：已试过的录音方式都无法解除") tr("本机录音被路由进注入通道，已改用原始麦克风")
                        // round11(alpha.23): tr("蓝牙耳机麦没有声音，正在重建") tr("蓝牙耳机麦没有声音（系统没建立通话链路），已改用手机麦")
                        // round9(alpha.21): tr("此机系统录音机在本机开麦时会被系统静音，请用传音（电脑发送变声、手机只接收注入）") tr("此应用在本机开麦时会被系统静音（换录音方式无效），请用传音（电脑发送变声、手机只接收注入）")
                        (if (sinkNow == "shm") zygModuleMismatch?.let { "\n⚠ $it" } ?: "" else "") +
                        (kv["mic"]?.takeIf { it.isNotEmpty() }?.let { (if (MicZeroHint.noWarn(it)) "\n" else "\n⚠ ") + if (it.startsWith(InjectorService.ZYG_HINT_PREFIX)) tr("{0} 在录音但没有接入进程内供音：需重启这些应用（设置›进程内供音目标应用 可一键重启）", it.removePrefix(InjectorService.ZYG_HINT_PREFIX)) else tr(it) + (if (it.contains("请用传音")) tr("（若是误判，如换了耳机 / 升级了系统：设置›其他›重置换源）") else "") } ?: "") +
                        // More micHint texts of the shell: tr("目标应用被系统固定到机身麦，变声接管不了：可先断开蓝牙耳机，或改用进程内供音") tr("蓝牙耳机已断开，输入已回退自动") tr("本机录音被路由进注入通道，已换录音方式") tr("运营商电话不支持变声") tr("无障碍录音输入偏低，已开自动增益") tr("麦克风被系统静音，正在重新接管")
                        // Original shell-side note text (2.1.1-alpha.6, for i18n_check): tr("注入通道不再取声音（可能被游戏或系统接管），正在重建") tr("声纹聚焦：本机性能不足，已降级") tr("声纹聚焦没有工作：旁人的声音没有被去除") tr("此音色缺标准档（0.3 s）模型，已按 0.5 s 块长运行，延迟偏高；可重新下载该音色") tr("此音色缺省电档（0.5 s）模型，已按标准档运行")
                        (kv["note"]?.takeIf { it.isNotEmpty() }?.let { "\n⚠ " + tr(it) } ?: "")) }
                    Thread.sleep(300)
                }
                mutePref(app).edit().putBoolean("live", false).apply()
            }.start()
        }
    }

    /** round7 R1: handling when inference loading is stuck (UI setting: restart the injection process and restart voice changing) */
    @Volatile var onEngineStuck: (() -> Unit)? = null
    /** Speaker echo risk (speaker playback + target recording continuously + other apps playing): callback at most once per voice-changing session */
    @Volatile var onEchoRisk: (() -> Unit)? = null
    /** Main thread: the AI voice can't keep up and has nothing lighter to switch to by itself; again after it recovered or got another setting */
    @Volatile var onTooSlow: (() -> Unit)? = null
    @Volatile private var slowNow = false
    /** Main thread: a target app has been hearing the real mic (not our injection) for 2 s; fires once per episode */
    @Volatile var onLeak: (() -> Unit)? = null
    /** Per-app voices: the recording app changed (package, "" = none) */
    @Volatile var onTargetApp: ((String) -> Unit)? = null
    /** Main thread: live voice changing ended without the user stopping it, so recording apps now get the real voice */
    @Volatile var onUnexpectedStop: (() -> Unit)? = null
    /** Main thread: voice changing failed; the apps get silence until the user stops */
    @Volatile var onHold: (() -> Unit)? = null
    @Volatile private var leakNow = false
    @Volatile private var appNow = ""
    /** Modules the injection process bypassed because they took too long (OverrunGuard.BIT_*, 0 = none); a change calls [onFxAutoOff] on the main thread */
    @Volatile var fxAutoOff = 0; private set
    @Volatile var onFxAutoOff: ((Int) -> Unit)? = null
    private fun clearFxAutoOff() { if (fxAutoOff != 0) { fxAutoOff = 0; main.post { onFxAutoOff?.invoke(0) } } }

    // ------------------------------------------------------------ memory of the shell lacking audio routing permission (alpha.32)

    /** Callback (main thread) when "the shell has no MODIFY_AUDIO_ROUTING" is detected for the first time, or is blocked again after being remembered; the UI shows an explanation */
    @Volatile var onShellNoRoute: (() -> Unit)? = null

    private fun routeStore(ctx: Context) = object : ShellRouteGate.Store {
        private val sp = com.taocrypt.micmask.Prefs.main(ctx)
        override fun get(): String? = sp.getString(ShellRouteGate.PREF, null)
        override fun set(v: String?) { if (v == null) sp.edit().remove(ShellRouteGate.PREF).apply() else sp.edit().putString(ShellRouteGate.PREF, v).apply() }
    }

    /** Current authorization mode (priv / root / shizuku, plus +shm when the in-process audio feed is on), consistent with the logic of [selectSink] */
    fun routeGateMode(): String = ShellRouteGate.mode(privMode, rootMode, zygMode && zygTargets.isNotEmpty() && zygAvailable())

    private fun routeGateKey(): String = ShellRouteGate.key(android.os.Build.FINGERPRINT.orEmpty(), routeGateMode(), BuildConfig.VERSION_CODE)

    /** Returns true if the shell is remembered as lacking audio routing permission in the current mode; if the record is invalidated (mode change / upgrade / system upgrade), it is cleared and one log line written */
    fun shellRouteBlocked(ctx: Context): Boolean {
        if (cableMode) return false
        val key = routeGateKey()
        val store = routeStore(ctx.applicationContext ?: ctx)
        val old = store.get()
        return when (ShellRouteGate.check(store, key)) {
            ShellRouteGate.Check.BLOCKED -> true
            ShellRouteGate.Check.CLEARED -> { L.i("MicInjector authorization mode or version changed ($old → $key), clearing the 'shell has no audio routing permission' record, re-detecting"); false }
            ShellRouteGate.Check.NONE -> false
        }
    }

    private fun rememberShellNoRoute(ctx: Context) {
        val key = routeGateKey()
        if (!ShellRouteGate.gated(routeGateMode())) return
        ShellRouteGate.remember(routeStore(ctx.applicationContext ?: ctx), key)
        L.w("MicInjector remembered: this device's shell has no MODIFY_AUDIO_ROUTING ($key); from now on, tapping start in this mode shows the explanation directly and no longer starts injection; it is re-detected after changing authorization mode or upgrading the app")
        main.post { onShellNoRoute?.invoke() }
    }

    /** Cleared along with the setting "Reset source switching" (gives the user a manual entry to re-detect) */
    fun clearShellNoRoute(ctx: Context) { ShellRouteGate.clear(routeStore(ctx.applicationContext ?: ctx)) }

    // ------------------------------------------------------------ third-party Shizuku compat build (alpha.32)

    /** Callback (main thread) when a compat build is recognized: false = just recognized, self-start will be used next time (the UI prompts to tap again); true = self-start does not work either, show the explanation */
    @Volatile var onShizukuCompat: ((blocked: Boolean) -> Unit)? = null
    /** The next onServiceConnected comes from self-start (ShellBinderProvider); whether the current connection comes from self-start / inside the app process */
    @Volatile private var nextConnSelf = false
    @Volatile private var connSelf = false

    private fun shizukuCompatStore(ctx: Context) = object : ShellRouteGate.Store {
        private val sp = com.taocrypt.micmask.Prefs.main(ctx.applicationContext ?: ctx)
        override fun get(): String? = sp.getString(ShizukuCompatGate.PREF, null)
        override fun set(v: String?) { if (v == null) sp.edit().remove(ShizukuCompatGate.PREF).apply() else sp.edit().putString(ShizukuCompatGate.PREF, v).apply() }
    }

    /** Install stamp of the official Shizuku manager (versionCode@install/update time; not installed = none): the key changes after switching to the official build, invalidating the record */
    private fun shizukuManagerStamp(ctx: Context): String = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ShizukuCompatGate.OFFICIAL_PKG, 0)
        "${if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()}@${pi.lastUpdateTime}"
    }.getOrDefault("none")

    private fun shizukuCompatKey(ctx: Context): String = ShizukuCompatGate.key(android.os.Build.FINGERPRINT.orEmpty(),
        ShizukuCompatGate.mode(privMode, rootMode), BuildConfig.VERSION_CODE, shizukuManagerStamp(ctx))

    private fun shizukuCompatCheck(ctx: Context): ShizukuCompatGate.Check {
        val store = shizukuCompatStore(ctx)
        val old = store.get()
        val key = shizukuCompatKey(ctx)
        return ShizukuCompatGate.check(store, key).also {
            if (it == ShizukuCompatGate.Check.CLEARED) L.i("MicInjector authorization mode, app version or Shizuku changed ($old → $key), clearing the 'third-party Shizuku compat build' record, re-detecting")
        }
    }

    /** Returns true if this device is remembered as a third-party Shizuku compat build and self-start does not work either (same device + Shizuku mode + same version + same Shizuku manager) */
    fun shizukuCompatBlocked(ctx: Context): Boolean = !local && !rootMode && shizukuCompatCheck(ctx) == ShizukuCompatGate.Check.BLOCKED

    private fun onCompatDeath(ctx: Context) {
        val key = shizukuCompatKey(ctx)
        val store = shizukuCompatStore(ctx)
        val before = ShizukuCompatGate.check(store, key)
        val now = ShizukuCompatGate.onCompatDeath(store, key)
        if (now == ShizukuCompatGate.Check.SELF && before != ShizukuCompatGate.Check.SELF) {
            L.w("MicInjector recognized a third-party Shizuku compat build (its launcher UserServiceStarter exits after handing over the binder because it cannot read moe.shizuku.api.BinderContainer, which ends the injection process): remembering ($key), next time the injection process is self-started to bypass its user service; if self-start does not work either, the explanation is shown")
            main.post { onShizukuCompat?.invoke(false) }
        } else L.i("MicInjector injection process ended with the signature of a third-party Shizuku compat build (recorded phase: $now)")
    }

    fun clearShizukuCompat(ctx: Context) { ShizukuCompatGate.clear(shizukuCompatStore(ctx)) }

    @Volatile private var shzInfoLogged = false
    /** Diagnostics: Shizuku server info (a compat build can copy these values; not used for judging, only logged; once per app process) */
    private fun logShizukuServer(ctx: Context) {
        if (shzInfoLogged) return
        shzInfoLogged = true
        val v = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
        val patch = runCatching { Shizuku.getServerPatchVersion() }.getOrDefault(-1)
        val uid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
        val se = runCatching { Shizuku.getSELinuxContext() }.getOrNull() ?: "?"
        L.i("MicInjector Shizuku server: version=$v patch=$patch uid=$uid selinux=$se official manager(${ShizukuCompatGate.OFFICIAL_PKG})=${shizukuManagerStamp(ctx)}")
    }
    @Volatile private var echoFired = false
    @Volatile private var stuckFired = false
    /** round7 N14: notify the UI when the injection process reports "model file corrupted: <file name>" (reported only once per file) */
    @Volatile var onModelCorrupt: ((String) -> Unit)? = null
    private val corruptSeen = java.util.Collections.synchronizedSet(HashSet<String>())
    fun noteCorrupt(text: String?) {
        val name = Regex("Model file damaged: ([^,\\s]+)").find(text ?: return)?.groupValues?.get(1) ?: return
        if (corruptSeen.add(name)) { L.w("MicInjector model file damaged: $name"); main.post { onModelCorrupt?.invoke(name) } }
    }

    /**
     * round7 R1: inference loading stuck → make the current injection process clean itself up and exit, and clear all injection processes; afterwards the UI restarts voice changing (which starts a new injection process).
     * Blocking call, not on the main thread.
     */
    fun recycleStuck(app: Context, why: String) {
        livePollOwner.set(null)
        liveOn = false; perfLine = ""; perfDetail = ""; clearFxAutoOff(); kxSig = 0; mixSig = 0; speechState = ""; speechSeq = 0
        val b = binder
        binder = null
        if (b != null && b !is InjectorService) exitInjector(b, why) else if (b is InjectorService) runCatching { val d = Parcel.obtain(); val r = Parcel.obtain(); try { b.transact(InjectorService.TX_DISARM, d, r, 0) } finally { d.recycle(); r.recycle() } }
        if (!local) sweepInjectors(app, why)
        setPhase(Phase.IDLE, tr("推理卡住，已重启注入服务"))
    }

    /** Performance summary for the status line (latency approx. / real-time factor, see perfOf for the definition) and the per-stage details when expanded; empty in non-AI mode */
    @Volatile var perfLine = ""
    @Volatile var perfDetail = ""
    /** latency-help: block length / real-time factor (-1 = no inference block) / latency approx. of the latest status, and "smooth / slow" (null = no data) */
    @Volatile var perfBlk = 0L
    @Volatile var perfRtf = -1f
    @Volatile var perfEst = 0L
    @Volatile var perfFluent: Boolean? = null
    /** latency-help: latency statistics of this voice-changing session (kept after stopping until the next start), accumulated separately for app foreground / background */
    val latStats = com.taocrypt.micmask.LatencyStats()
    @Volatile private var latFg: Boolean? = null
    private fun latFeed(blk: Long, est: Long, rtf: Float, p: Map<String, Long>, kv: Map<String, String>) {
        val fg = com.taocrypt.micmask.AppFg.fg
        val now = System.currentTimeMillis()
        val prev = latFg
        if (prev != null && prev != fg) L.i("latency stats ${if (prev) "foreground→background" else "background→foreground"}: foreground=${com.taocrypt.micmask.LatencyAdvisor.phase(latStats.phase(true))} background=${com.taocrypt.micmask.LatencyAdvisor.phase(latStats.phase(false))}")
        latFg = fg
        latStats.add(now, fg, est, rtf, p["drop"] ?: -1L, kv["under"]?.toLongOrNull() ?: -1L)
        perfBlk = blk; perfRtf = rtf; perfEst = est
        perfFluent = if (rtf < 0f) null else com.taocrypt.micmask.LatencyAdvisor.fluent(rtf, latStats.recentDrops(now))
    }
    /** Clear the foreground/background statistics when a new live voice-changing session starts */
    private fun latReset() { latStats.reset(); latFg = null; perfBlk = 0L; perfRtf = -1f; perfEst = 0L; perfFluent = null }
    /** 2.1.4-alpha.2: the target app reported by the injection service as "many dropped blocks and frequency-throttled" (status field slow=), null if none */
    @Volatile var slowApp: com.taocrypt.micmask.SlowAppInfo? = null
    private var slowLogged = ""
    /** Package name → app name (falls back to the package name if unavailable) */
    private val labelCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun appLabel(pkg: String): String = labelCache[pkg] ?: runCatching {
        val pm = appCtx?.packageManager ?: return pkg
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    }.getOrDefault(pkg).also { labelCache[pkg] = it }
    private fun perfOf(kv: Map<String, String>) {
        val sa = com.taocrypt.micmask.SlowAppInfo.parse(kv["slow"])
        slowApp = sa
        val sk = kv["slow"].orEmpty()
        if (sk != slowLogged) { slowLogged = sk; if (sa != null) L.w("throttle hint: ${sa.pkg} dropped blocks while recording in the foreground ${sa.dropPct}%, big cores about ${sa.bigMhz} MHz (${sa.freqPct}% of peak), scheduler=${if (sa.sched27) "27 version" else "PR #3"}") else L.i("throttle hint: cleared") }
        val slowTail = sa?.let { " · " + tr("{0} 录音时被限频，点「延迟太高？」", appLabel(it.pkg)) }.orEmpty()
        val p = kv["perf"].orEmpty().split(";").mapNotNull { it.split(":", limit = 2).takeIf { a -> a.size == 2 } }.associate { it[0] to (it[1].toLongOrNull() ?: 0L) }
        val ob = (kv["outBuf"]?.toIntOrNull() ?: 0) / 48
        val blk = p["blk"] ?: 0L
        if (blk <= 0L) { perfLine = ""; perfDetail = ""; perfRtf = -1f; perfFluent = null; return }
        if ((p["n"] ?: 0L) == 0L) {
            latFeed(blk, 0L, -1f, p, kv)
            perfLine = tr("等待说话… · 块长 {0} ms", blk) + slowTail
            perfDetail = tr("输出缓冲 {0} ms · 断流 {1} · 麦电平 {2} · 目标在录 {3}", ob, kv["under"], kv["live"], kv["recs"])
            return
        }
        val feat = p["feat"] ?: 0L; val syn = p["syn"] ?: 0L; val lag = p["lag"] ?: 0L
        val work = p["work"] ?: maxOf(feat, syn)
        // 2.1.4-alpha.2: when the 27-version scheduler drops blocks while full in flight, correct by "processed / demand" (an old service does not report wn/wdrop → the old definition)
        val rtf = com.taocrypt.micmask.LatencyAdvisor.effectiveRtf(work, blk, p["wn"] ?: 0L, p["wdrop"] ?: 0L)
        val pending = kv["pendingAudioSamples"]?.toLongOrNull()?.takeIf { it >= 0 }
        // ui/merge-29: the first line returns to alpha.27's plain-language definition "latency approx. · real-time factor", but computed with PR #3's new data:
        // latency approx. = block length + block-ready-to-push + pending-to-mixer (when an old service does not report pending, output buffer is used instead); real-time factor = stage load ÷ block length. The new detail items go in the first line of the expanded details
        // after-212a6: "pending to the mixer" is "recorded − played" computed from the start point when the mic opens, which already includes block length and processing time, so adding blk+lag counts it twice (vivo showed 1100 in testing,
        // after a hot switch the generation does not match and it falls back to the output-buffer definition showing 700-odd, which looks like "hot switching reduces latency"). Unified as block length + ready-to-push + output buffer, same definition for cold start and hot switch
        // The formant "envelope (experimental)" adds 30 ms algorithm latency before the push (fmLat, 0 when not reported while bypassed)
        val fmLat = p["fmLat"] ?: 0L
        val est = blk + lag + ob.toLong() + fmLat
        latFeed(blk, est, rtf, p, kv)
        perfLine = tr("延迟约 {0} ms · 实时率 {1}", est, "%.2f".format(rtf)) + (if (rtf > 0.9f) " ⚠" else "") + slowTail
        perfDetail = listOf(
            if (pending != null) tr("至混音器待播 {0} ms · 阶段负载 {1} ms（{2}×块长）", pending / 48, work, "%.2f".format(rtf))
            else tr("阶段负载 {0} ms · 块长 {1} ms", work, blk),
            tr("特征 {0} / {1} ms（中位/p95）", feat, p["fp95"]),
            tr("合成 {0} / {1} ms（中位/p95）", syn, p["sp95"]),
            tr("块就绪至推送 {0} / {1} ms（中位/p95）· 块长 {2} ms", lag, p["lp95"], blk),
            if (fmLat > 0L) tr("共振峰（包络）算法延迟 {0} ms，已计入延迟约", fmLat) else "",
            tr("超预算 {0}/{1} 块 · 丢块 {2} · 静音块 {3}", p["over"], p["n"], p["drop"], p["gated"]),
            p["st"]?.let { tr("细化 {0} 步（最多 3 步，少一步更省力）", it) }.orEmpty(),
            if ((p["wdrop"] ?: 0L) > 0L) tr("最近 {0} 次放行丢了 {1} 块，实时率按处理不过来的比例计", (p["wn"] ?: 0L) + (p["wdrop"] ?: 0L), p["wdrop"] ?: 0L) else "",
            tr("输出缓冲 {0} ms · 断流 {1} · 麦电平 {2} · 目标在录 {3}", ob, kv["under"], kv["live"], kv["recs"]),
            kv["micQueued"]?.toLongOrNull()?.let { tr("输入排队 {0} ms · 本次采集覆盖 {1} ms", it / 48, (kv["micLost"]?.toLongOrNull() ?: 0) / 48) }.orEmpty(),
            tr("延迟约 = 块长 + 块就绪至推送 + 输出缓冲；实时率 = 阶段负载 ÷ 块长，接近 1 会断音"),
            sa?.let { tr("{0} 在前台录音时丢块 {1}%，大核约 {2} MHz（峰值的 {3}%），像是系统给它限了频", appLabel(it.pkg), it.dropPct, it.bigMhz, it.freqPct) }.orEmpty(),
        ).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Extra status (time cost of the real-time RVC engine, etc.) */
    @Volatile var statusExtra: (() -> String)? = null
    /** Benchmark summary reported by the engine after live voice changing starts (recorded once per voice, shown on the status line) */
    @Volatile var onBench: ((String) -> Unit)? = null
    /** Called once per start of live voice changing (linkRx included), returns the speed test summary callback of that session; takes precedence over [onBench] */
    @Volatile var benchReporter: (() -> (String) -> Unit)? = null
    /** Engine generation in the injection service's latest status (-1 = old service does not report), engine state, benchmark summary; used when hot-switching voice to wait for the new voice to really take effect */
    @Volatile var engGen = -1
    @Volatile var engState = ""
    @Volatile var benchNow = ""
    /** LiveRvc.procs of the running AI voice, empty when none runs */
    @Volatile var procNow = ""
    /** Basic mode anonymity meter (voiceprint similarity of output vs. mic), null until measured */
    @Volatile var anonNow: Float? = null
    /** How high the AI voice usually is (semitones re 100 Hz), null = no AI voice or not heard yet */
    @Volatile var aiSt: Float? = null
    /** Speech mode, from the injection process's status: state (loading / listening / speaking / error:…) and the latest sentence */
    @Volatile var speechState = ""; @Volatile var speechSeq = 0; @Volatile var speechLang = ""; @Volatile var speechText = ""; @Volatile var speechOut = ""; @Volatile var speechWhy = ""

    /** Speech mode: hand the model files (path relative to the speech folder → file) to the injection process, then [cfg]
     *  (null = off). Binds the injection service like [sendLiveModels]. Blocking; the first hand-over of large models can take minutes */
    fun sendSpeech(ctx: Context, files: List<Pair<String, File>>, cfg: String?): String? {
        if (binder?.pingBinder() != true && !shizukuPermitted()) return notReadyMsg()
        var err: String? = tr("未连接")
        val done = java.util.concurrent.CountDownLatch(1)
        val ph0 = errSeq
        ensureBound(ctx.applicationContext) { Thread {
            err = runCatching {
                putSpeechFiles(files)?.let { return@runCatching it }
                call(InjectorService.TX_SPEECH, { p -> p.writeInt(2); p.writeString(cfg.orEmpty()) }) { it.readString() }
            }.getOrElse { it.message ?: tr("调用失败") }
            done.countDown()
        }.start() }
        val until = System.nanoTime() + 600_000_000_000L
        while (!done.await(250, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (errSeq != ph0) return lastErr.ifEmpty { tr("注入服务启动失败") }
            if (System.nanoTime() > until) return tr("传模型超时")
        }
        return err
    }

    private fun putSpeechFiles(files: List<Pair<String, File>>): String? {
        for (batch in files.chunked(64)) {
            val pfds = batch.map { (rel, f) -> rel to android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }
            val e = try {
                call(InjectorService.TX_SPEECH, { p -> p.writeInt(1); p.writeInt(pfds.size); pfds.forEach { (r, fd) -> p.writeString(r); p.writeFileDescriptor(fd.fileDescriptor) } }) { it.readString() }
            } finally { pfds.forEach { runCatching { it.second.close() } } }
            if (e != null) return e
        }
        return null
    }

    /** Words to bleep out (none = off), whether laughs and coughs go too, the [files] of the models needed like in [sendSpeech], and whether a [tone] takes the words' place */
    class Bleep(val files: List<Pair<String, File>>, val words: List<String>, val tone: Boolean, val sounds: Boolean)
    /** Asked at every start, before the audio runs; fails → no start */
    @Volatile var startBleep: (() -> Bleep)? = null
    /** The word spotter failed, the others hear silence */
    @Volatile var onBleepError: (() -> Unit)? = null
    @Volatile private var bleepBad = false
    fun putBleep(b: Bleep): String? = putSpeechFiles(b.files) ?:
        call(InjectorService.TX_SPEECH, { p -> p.writeInt(4); p.writeString(b.words.joinToString("\n")); p.writeInt(if (b.tone) 1 else 0); p.writeInt(if (b.sounds) 1 else 0) }) { it.readString() }

    /** Background alarm: [mode] 0 off, 1 warn, 2 mute; [kinds] = names of [com.taocrypt.micmask.speech.Telltale], comma-separated */
    class Alarm(val files: List<Pair<String, File>>, val mode: Int, val kinds: String)
    /** Asked at every start, like [startBleep] */
    @Volatile var startAlarm: (() -> Alarm)? = null
    /** Main thread: these kinds of sound have begun / the alarm has failed ("error") or can't keep up ("slow") */
    @Volatile var onAlarm: ((List<String>) -> Unit)? = null
    @Volatile var onAlarmBad: ((String) -> Unit)? = null
    /** The others hear silence because of a sound in the background */
    @Volatile var alarmQuiet = false; private set
    /** The last alarm as the screens show it ("Siren heard, 14:02"), "" = none in this session */
    @Volatile var alarmLine = ""
    /** The same and whether the others hear silence right now */
    fun alarmText(): String = if (alarmLine.isEmpty() || !alarmQuiet) alarmLine else alarmLine + " · " + tr("对方现在听到静音")
    @Volatile private var alarmNews = ""; @Volatile private var alarmState = ""
    fun putAlarm(a: Alarm): String? = putSpeechFiles(a.files) ?:
        call(InjectorService.TX_ALARM, { p -> p.writeInt(a.mode); p.writeString(a.kinds) }) { it.readString() }.let { if (it == "ok") null else tr("背景声警报没有生效：{0}", it.orEmpty()) }

    fun speechSay(text: String) { runCatching { call(InjectorService.TX_SPEECH, { p -> p.writeInt(3); p.writeString(text) }) { } } }
    /** Recording path of this live voice-changing session (shell status recPath=), underrun count (under=); for statistics, ""/-1 if unavailable */
    @Volatile var recPathNow = ""
    @Volatile var underNow = -1L
    /** Mode name shown in the status bar (AI voice changing / Basic Voice / Virtual Sound Card), set by the UI at startup */
    @Volatile var modeLabel: String? = null

    /** Hand the model file descriptors to the shell process (it cannot read the app's private directory), mmap on the shell side */
    fun sendLiveModels(ctx: Context, names: List<String>): String? {
        val files = names.mapNotNull { n -> com.taocrypt.micmask.ModelStore.locate(ctx, n)?.let { n to it } }
        if (files.isEmpty()) return tr("没有模型")
        // Not connected to the injection service and no Shizuku / Root permission either: ensureBound will not call back, so do not wait 90 s for a "model transfer timeout"
        if (binder?.pingBinder() != true && !shizukuPermitted()) return notReadyMsg() + tr("（性能测试要在 Shizuku 或 ROOT 模式下进行）")
        var err: String? = tr("未连接")
        val done = java.util.concurrent.CountDownLatch(1)
        val ph0 = errSeq
        ensureBound(ctx.applicationContext) { Thread {
            err = runCatching {
                val pfds = files.map { (n, f) -> n to android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }
                try {
                    call(InjectorService.TX_LIVE_MODELS, { p ->
                        p.writeInt(pfds.size); pfds.forEach { (n, fd) -> p.writeString(com.taocrypt.micmask.ModelStore.canonicalName(n)); p.writeFileDescriptor(fd.fileDescriptor) }
                    }) { r -> r.readString() }
                } finally { pfds.forEach { runCatching { it.second.close() } } }
            }.getOrElse { it.message ?: tr("调用失败") }
            done.countDown()
        }.start() }
        // The first time about 360 MB of models must be copied into the shell directory; if the injection service fails to start (reports ERROR), return that reason immediately
        // alpha.10 (user screenshot 12-15: "sending the models timed out" twice in a row about 70 s after going to the background):
        // 1. the time limit grows with the total size of the models (from 90 s, copying estimated at 4 MB/s, at most 300 s);
        // 2. while the system freezes / slows down the app this wait stands still too, and nanoTime jumps over the limit after waking up → false alarm. If a single wait is clearly too long (>2 s), the lost time is added to the limit;
        // 3. another 5 s after the limit, so that it doesn't count as a timeout if the injection service has just finished copying
        val totalMb = files.sumOf { it.second.length() } shr 20
        var until = System.nanoTime() + (90L + totalMb / 4).coerceAtMost(300L) * 1_000_000_000L
        var last = System.nanoTime(); var frozenMs = 0L
        while (!done.await(250, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (errSeq != ph0) return lastErr.ifEmpty { tr("注入服务启动失败") }
            val now = System.nanoTime()
            val gap = now - last; last = now
            if (gap > 2_000_000_000L) { until += gap; frozenMs += gap / 1_000_000 }
            if (now > until) {
                if (done.await(5, java.util.concurrent.TimeUnit.SECONDS)) break
                L.w("MicInjector sending the models timed out: ${files.size} models, ${totalMb}MB in all, app frozen for about ${frozenMs}ms meanwhile, binder=${binder?.pingBinder()}")
                return tr("传模型超时：注入服务长时间没有回应。请回到 App 前台再点开始；仍不行请重新激活 Shizuku（或重启手机）后再试。")
            }
        }
        if (frozenMs > 0) L.i("MicInjector app frozen for about ${frozenMs}ms while sending the models, waiting time extended")
        return err?.let { modelDirHuman(it) }
    }

    /** round5: the injection process can't create /data/local/tmp/micmask-models (the screen used to show only "ENOENT") → plain words, the original text stays in the log */
    fun modelDirHuman(err: String): String {
        if (!ModelDirDiag.isModelDirError(err)) return err
        L.w("MicInjector model folder of the injection service not usable: $err")
        return tr("注入服务没法在手机的 /data/local/tmp 里建立模型文件夹，模型传不过去（不是导入的模型坏了）。请重启手机、重新激活 Shizuku 后再试，或改用 Root 模式；仍不行请导出日志反馈。详情：{0}", ModelDirDiag.extract(err))
    }

    /**
     * Benchmark: after handing the models to the shell, re-measure and pick the tier, returning a summary; blocking call, not on the main thread.
     * [tier] / [voc] / [feat] / [syn] apply only to this one benchmark (the global tune parameters are not changed), for the benchmark and background thread search to specify temporarily
     */
    fun liveBench(ctx: Context, names: List<String>, tier: Int = tuneTier, voc: Int = tuneVoc, feat: Int = tuneFeat, syn: Int = tuneSyn): String {
        sendLiveModels(ctx, names)?.let { return "失败：$it" }
        return (runCatching { call(InjectorService.TX_LIVE_BENCH, { d -> writeTune(d, tier, voc, feat, syn) }) { r -> r.readString() } ?: "" }.getOrElse { "失败：${it.message}" }).also { noteCorrupt(it) }
    }

    fun calibrate(ctx: Context, names: List<String>, semitones: Float) = calibration(ctx, names, semitones, clear = false)
    fun clearCalibration(ctx: Context, names: List<String>, semitones: Float) = calibration(ctx, names, semitones, clear = true)

    private fun calibration(ctx: Context, names: List<String>, semitones: Float, clear: Boolean): String {
        if (liveOn) return "失败：stop voice changing first"
        sendLiveModels(ctx, names)?.let { return "失败：$it" }
        return runCatching {
            call(InjectorService.TX_RVC_CALIBRATE, { d ->
                d.writeInt(if (clear) 1 else 0)
                d.writeFloat(semitones)
                writeTune(d)
            }) { r -> r.readString() } ?: "失败：the test service returned no result"
        }.getOrElse { "失败：${it.message}" }
    }

    /** External mode: pull the real mic PCM (48k mono), returns an empty array if none */
    fun livePull(max: Int): ShortArray {
        val bytes = runCatching { call(InjectorService.TX_LIVE_PULL, { it.writeInt(max) }) { r -> r.createByteArray() } }
            .getOrNull() ?: return ShortArray(0)
        return ShortArray(bytes.size / 2) { i -> ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
    }

    /** External mode: push the processed PCM (48k mono) */
    fun livePush(pcm: ShortArray) {
        val bytes = ByteArray(pcm.size * 2)
        for (i in pcm.indices) { val v = pcm[i].toInt(); bytes[2 * i] = v.toByte(); bytes[2 * i + 1] = (v shr 8).toByte() }
        runCatching { call(InjectorService.TX_LIVE_PUSH, { it.writeByteArray(bytes) }) { } }
    }


    /** Change voice during voice changing: first send the new synthesizer with [sendLiveModels], then call this to make the shell restart inference; returns whether it took effect */
    /** Current engine generation: ask the status directly once, without waiting for polling */
    fun engGenNow(): Int {
        val kv = status().split("|").mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 } }.associate { it[0] to it[1] }
        kv["eng"]?.let { engState = it }
        kv["bench"]?.let { benchNow = it }
        return kv["gen"]?.toIntOrNull()?.also { engGen = it } ?: -1
    }

    fun reloadLive(): Boolean = liveOn && runCatching { call(InjectorService.TX_LIVE_RELOAD) { r -> r.readInt() == 1 } }.getOrDefault(false)

    fun setLiveSemis(semis: Float) {
        if (!liveOn) return
        runCatching { call(InjectorService.TX_LIVE_SET, { it.writeFloat(semis) }) { } }
    }

    /** (ms since the last sound output, output buffer ms); null if not connected */
    fun outState(): Pair<Int, Int>? = if (!liveOn) null else runCatching {
        call(InjectorService.TX_OUT_STATE) { r -> r.readInt() to r.readInt() }
    }.getOrNull()

    class SysStat(val cpu: Float, val temp: Float, val rssMb: Int, val underruns: Long, val gpu: Int, val self: Float)
    /** Requires the injection service to be connected (live voice changing is on or just stopped); returns null on failure */
    fun sysStat(): SysStat? = runCatching {
        call(InjectorService.TX_SYS_STAT) { r -> SysStat(r.readFloat(), r.readFloat(), r.readInt(), r.readLong(), if (r.dataAvail() > 0) r.readInt() else -1, if (r.dataAvail() > 0) r.readFloat() else -1f) }
    }.getOrNull()

    /** All processes as the injection process sees them; null when it isn't connected or is too old */
    internal fun procs(): List<com.taocrypt.micmask.ProcWatch.Row>? = if (binder?.pingBinder() != true) null else runCatching { call(InjectorService.TX_PROCS) { com.taocrypt.micmask.ProcWatch.read(it) } }.getOrNull()
    /** Starts the injection process without changing any voice. Blocking; null = connected, otherwise the reason */
    fun connect(ctx: Context): String? {
        if (binder?.pingBinder() != true && !shizukuPermitted()) return notReadyMsg()
        val done = java.util.concurrent.CountDownLatch(1); val ph0 = errSeq
        ensureBound(ctx.applicationContext) { done.countDown() }
        val until = System.nanoTime() + 60_000_000_000L
        while (!done.await(250, java.util.concurrent.TimeUnit.MILLISECONDS)) if (errSeq != ph0 || System.nanoTime() > until) return lastErr.ifEmpty { tr("注入服务启动失败") }
        if (phase == Phase.CONNECTING) setPhase(Phase.IDLE, tr("变声进程已启动"))   // no session follows that would change it
        return null
    }

    /** Advanced real-time AI parameters (set by MainViewModel from prefs) */
    @Volatile var tuneTier = 0
    @Volatile var tuneGate = -50f
    @Volatile var tuneFeat = 3
    @Volatile var tuneSyn = 4
    @Volatile var tunePin = true
    @Volatile var tuneIdx = 0.3f
    /** Silent-segment protection (RVC protect) 0..0.5, 0.5 = off; default 0.33 */
    @Volatile var tuneProtect = 0.33f
    /** Vocoder 0=auto 1=ORT whole graph 2=NEON fp16 3=NPU; +4 = HuBERT on NPU; +8 = FCPE for pitch */
    @Volatile var tuneVoc = 0
    @Volatile var tuneRms = 0f
    @Volatile var tuneFormant = 0f
    /** Formant algorithm 0 = PSOLA (default) 1 = envelope (experimental, LiveRvc.FORMANT_ENV) */
    @Volatile var tuneFormantAlgo = 0
    @Volatile var tunePl = false
    @Volatile var tuneDnIn = false
    /** Input denoise algorithm: 0 = AI denoise GTCRN (default) 1 = light (TorchGate spectral gate); keep original 0..100 (%, GTCRN only) */
    @Volatile var tuneDnAlgo = 0
    @Volatile var tuneDnDry = 25
    @Volatile var tuneDnOut = false
    /** Input microphone 0=auto (use the headset mic if there is one) 1=device mic 2=headset mic (USB/wired) */
    @Volatile var tuneMic = 0
    /** Voiceprint gate: switch, threshold, enrolled voiceprint embedding (null = not enrolled, the shell side does not block) */
    @Volatile var tuneVpOn = false
    @Volatile var tuneVpThr = com.taocrypt.micmask.SpeakerGate.DEFAULT_THR
    @Volatile var tuneVpEmb: FloatArray? = null
    /** Software echo cancellation (WebRTC AEC3) 0=off 1=on; default off */
    @Volatile var tuneAec = 0
    /** Voiceprint focus (Alkove) 0=off 1=on (mutually exclusive with the voiceprint gate, the app side guarantees only one is on); voiceprint JSON (null = not registered, follows the nearest voice) */
    @Volatile var tuneFocus = 0
    @Volatile var tuneFocusPrint: String? = null
    /** Automatically take over again during calls (cyclePolicy of 2.1.1-alpha.3): default on */
    @Volatile var tuneCallRecycle = true
    /** ADPF target (rt-overload): true = block length × 60% (default), false = whole block (alpha.27/28 behavior) */
    @Volatile var tuneAdpf = true
    /** alpha.31 scheduling diagnostics (RvcSched.pack: scheduling mode + input backlog handling + NPU overload fall back to NEON); 0 = not sent (the shell uses auto + platform defaults) */
    @Volatile var tuneSched = 0
    /** 2.1.4-alpha.2: the Bluetooth mic holds the call link only while the target is recording (only takes effect when the input channel = Bluetooth headset); default off */
    @Volatile var tuneBtLazy = false
    /** First-sentence buffer protection (PR #9, experimental, default off; takes effect only on Snapdragon) */
    @Volatile var tuneFirstSpeechGuard = false
    /** MeanVC2 high-frequency restoration switch / engine (BweSr.liveMode: 0 off, 1 automatic, 2 LavaSR, 3 NovaSR); a change while running is sent live by pushTune */
    @Volatile var tuneBwe = 0
    /** Refinement steps of cloned voices: 0 automatic, 1–3 fixed; a change while running is sent by [pushTune] */
    @Volatile var tuneMv2Steps = 0
    /** Input noise reduction still takes one int in the settings: 0 = off, 1 = light (what an old shell does for anything but 0), 2 + percent of the original kept = GTCRN */
    private fun dnInCode(): Int = if (!tuneDnIn) 0 else if (tuneDnAlgo == 1) 1 else 2 + tuneDnDry.coerceIn(0, 100)
    private fun writeTune(d: android.os.Parcel, tier: Int = tuneTier, voc: Int = tuneVoc, feat: Int = tuneFeat, syn: Int = tuneSyn) { d.writeInt(tier); d.writeFloat(tuneGate); d.writeInt(feat); d.writeInt(syn); d.writeInt(if (tunePin) 1 else 0); d.writeFloat(tuneIdx); d.writeInt(voc); d.writeFloat(tuneRms); d.writeFloat(tuneFormant); d.writeInt(if (tunePl) 1 else 0); d.writeInt(dnInCode()); d.writeInt(if (tuneDnOut) 1 else 0); d.writeInt(tuneMic)
        // Voiceprint gate (appended at the end; an old shell stops reading at tuneMic, compatible)
        val e = tuneVpEmb
        d.writeInt(if (tuneVpOn) 1 else 0); d.writeFloat(tuneVpThr); d.writeInt(e?.size ?: 0); e?.forEach { d.writeFloat(it) }
        // Software echo cancellation (AEC3): appended after the voiceprint gate; an old shell stops after reading the voiceprint section and ignores this field
        d.writeInt(tuneAec)
        // Voiceprint focus (Alkove): appended after AEC; an old shell stops after reading aecMode and ignores this section. The JSON is always sent (regardless of the switch), and the shell persists it accordingly
        d.writeInt(tuneFocus); d.writeString(tuneFocusPrint)
        // Automatic re-takeover during calls: appended after voiceprint focus; an old shell stops after reading the focus section and ignores this field (treated as on)
        d.writeInt(if (tuneCallRecycle) 1 else 0)
        // Silent-segment protection: appended after call takeover; an old shell stops after reading call takeover and ignores this field
        d.writeFloat(tuneProtect)
        // ADPF target (rt-overload): appended after silent-segment protection; an old shell stops after reading protection and ignores this field
        d.writeInt(if (tuneAdpf) 1 else 0)
        // Scheduling diagnostics (alpha.31): appended after ADPF; an old shell stops after reading ADPF and ignores this field
        d.writeInt(tuneSched)
        // On-demand holding (2.1.4-alpha.2): appended after scheduling diagnostics; an old shell stops after reading scheduling diagnostics and ignores this field
        d.writeInt(if (tuneBtLazy) 1 else 0)
        // Formant algorithm (2.1.4-alpha.3 draft): appended after on-demand holding; an old shell stops after reading on-demand holding and ignores this field (= PSOLA)
        d.writeInt(tuneFormantAlgo)
        // First-sentence buffer protection (PR #9, experimental): appended after the formant algorithm; an old shell stops after reading the formant algorithm and ignores this field (= off)
        d.writeInt(if (tuneFirstSpeechGuard) 1 else 0)
        // MeanVC2 high-frequency restoration switch / engine: appended after the first-sentence buffer guard; an old shell stops reading after the guard and ignores this field (goes by the model files it received)
        d.writeInt(tuneBwe)
        d.writeInt(tuneMv2Steps)
    }
    /** Progress / result of enrolling the voiceprint gate during voice changing (TX_VP_ENROLL reply); see InjectorService.TX_VP_ENROLL for state */
    class VpEnroll(val state: Int, val sec: Int, val levelDb: Float, val err: Int, val detail: String,
                   val consistency: Float = 0f, val windows: Int = 0, val emb: FloatArray? = null)
    /** op: 1 start 0 cancel 2 query. Returns null if the injection service is too old (does not recognize this transaction) */
    fun vpEnroll(op: Int, secs: Int = 0): VpEnroll? = runCatching {
        call(InjectorService.TX_VP_ENROLL, { d -> d.writeInt(op); if (op == 1) d.writeInt(secs) }) { r ->
            if (r.dataAvail() < 4 || r.readInt() != InjectorService.VP_ENROLL_MAGIC) null
            else {
                val st = r.readInt(); val sec = r.readInt(); val lv = r.readFloat(); val err = r.readInt(); val det = r.readString().orEmpty()
                if (st == 3) {
                    val c = r.readFloat(); val w = r.readInt(); val n = r.readInt()
                    VpEnroll(st, sec, lv, err, det, c, w, if (n in 1..1024) FloatArray(n) { r.readFloat() } else null)
                } else VpEnroll(st, sec, lv, err, det)
            }
        }
    }.getOrNull()

    /**
     * after-211: get the similarity measured in the shell after the current voiceprint enrollment (TX_VP_ENROLL op=3). Returns null if the injection service is too old or voice changing is not running
     */
    fun vpScores(): List<Float>? = runCatching {
        call(InjectorService.TX_VP_ENROLL, { d -> d.writeInt(3) }) { r ->
            if (r.dataAvail() < 4 || r.readInt() != InjectorService.VP_ENROLL_MAGIC) return@call null
            val st = r.readInt(); r.readInt(); r.readFloat(); r.readInt(); r.readString()
            if (st == 3) { r.readFloat(); r.readInt(); val n = r.readInt(); if (n in 1..1024) repeat(n) { r.readFloat() } }
            if (r.dataAvail() < 8 || r.readInt() != InjectorService.VP_SCORES_MAGIC) return@call null
            val n = r.readInt()
            if (n !in 0..1024) null else List(n) { r.readFloat() }
        }
    }.getOrNull()

    fun pushTune() {
        if (!liveOn) return
        runCatching { call(InjectorService.TX_LIVE_TUNE, { d -> writeTune(d) }) { } }
    }

    /** round7 N9: when the injection process is running (Link receive injection / send tap point) but not voice changing, also push the parameters over (currently used for the input microphone);
     *  on the shell side with no engine, readTune only updates the fields and does not reload */
    fun pushTuneIfAlive() {
        if (liveOn) return pushTune()
        val b = binder ?: return
        if (!runCatching { b.pingBinder() }.getOrDefault(false)) return
        runCatching { call(InjectorService.TX_LIVE_TUNE, { d -> writeTune(d) }) { } }
    }

    /** postFx: after-211 AI post-processing source (0 none / 1 Basic voice / 2 sound card), -1 = not AI mode; appended after the parameters, the injection process only uses it for logging */
    fun setFx(a: FloatArray, postFx: Int = -1, jdsp: JdspCfg? = null) {
        if (!liveOn) return
        runCatching { putFx(a, postFx, jdsp) }
    }
    private fun putFx(a: FloatArray, postFx: Int, jdsp: JdspCfg? = null) = call(InjectorService.TX_LIVE_FX, { d -> d.writeInt(a.size); a.forEach { d.writeFloat(it) }; d.writeInt(postFx); (jdsp ?: JdspCfg()).write(d); d.writeLong(voiceSeed?.invoke() ?: 0L) }) { }
    /** The secret seed of the contact whose voice is in use (null = none), sent after the voice settings; an old injection process doesn't read it */
    @Volatile var voiceSeed: (() -> Long?)? = null

    /** Signature of the kX rack last loaded into the injection process (0 after a restart or stop, the next sendFx loads it again) */
    @Volatile var kxSig = 0
    /** kX rack: op 1 load (data = image, null / empty = unload), 2 parameter commands, 3 switch (data[0]). Returns the int the injection process answers, -1 on failure */
    fun kx(op: Int, data: IntArray?): Int {
        if (!liveOn) return -1
        return runCatching { call(InjectorService.TX_KX, { d -> d.writeInt(op); if (op == 3) d.writeInt(data?.getOrNull(0) ?: 0) else { val a = data ?: IntArray(0); d.writeInt(a.size); a.forEach { d.writeInt(it) } } }) { r -> r.readInt() } }.getOrDefault(-1)
    }
    /** Levels for the floating mixer: peak into and out of the kX rack, load % (time of the last block / 10 ms); null when it isn't running or the injection process is old */
    fun kxMeter(): FloatArray? = if (!liveOn || kxSig == 0) null else runCatching { call(InjectorService.TX_KX, { d -> d.writeInt(4) }) { r ->
        val on = r.readInt(); val ns = r.readLong(); r.readLong(); r.readInt(); val a = r.readFloat(); val b = r.readFloat()
        // [3] average load % over 1 s, [4] peak %, [5] bypassed because it took too long (1/0), [6..10] parts of the delay in ms (capture block, microphone backlog, AI block (about, -1 none), output buffer, capture hardware (about)); -1 from an old injection process
        val ext = FloatArray(8) { -1f }
        if (r.dataAvail() >= 12) { ext[0] = r.readFloat(); ext[1] = r.readFloat(); ext[2] = r.readInt().toFloat() }
        val lat = FloatArray(5) { -1f }
        for (i in 0 until 5) if (r.dataAvail() >= 4) lat[i] = r.readInt().toFloat()
        if (on == 0) floatArrayOf(0f, 0f, 0f, 0f, 0f, ext[2]) + lat else floatArrayOf(a, b, ns / 100_000f, ext[0], ext[1], ext[2]) + lat } }.getOrNull()
    /**
     * Parts of the delay for the mixer's info line (ms: capture block, microphone backlog, AI block (about, -1 none), output buffer, capture hardware (about)).
     * Same source as the floating kX mixer, but works without a kX rack; null when voice changing is off or the injection process is old.
     */
    fun chainLatency(): FloatArray? = if (!liveOn) null else runCatching { call(InjectorService.TX_KX, { d -> d.writeInt(4) }) { r ->
        r.readInt(); r.readLong(); r.readLong(); r.readInt(); r.readFloat(); r.readFloat()
        if (r.dataAvail() >= 12) { r.readFloat(); r.readFloat(); r.readInt() } else return@call null
        val lat = FloatArray(5) { -1f }
        for (i in 0 until 5) if (r.dataAvail() >= 4) lat[i] = r.readInt().toFloat()
        lat } }.getOrNull()
    fun kxStat(): LongArray? = if (!liveOn) null else runCatching { call(InjectorService.TX_KX, { d -> d.writeInt(4) }) { r -> longArrayOf(r.readInt().toLong(), r.readLong(), r.readLong(), r.readInt().toLong()) } }.getOrNull()

    // ---- mixer / backing track (TX_MIX) ----
    /** Mixer and backing track were sent to this injection session (0 after a stop or restart, the next sendFx sends everything again) */
    @Volatile var mixSig = 0
    private fun mixOk(r: Parcel) = r.dataAvail() >= 4 && r.readInt() == InjectorService.MIX_MAGIC
    /** Mixer parameters (ConsoleMix.P_*); false = the injection process is too old */
    fun mixSet(p: FloatArray): Boolean = liveOn && runCatching { call(InjectorService.TX_MIX, { d -> d.writeInt(1); d.writeInt(p.size); p.forEach { d.writeFloat(it) } }) { mixOk(it) } }.getOrDefault(false)
    /** Why the last [mixMeter] was null ([MIX_OK] / [MIX_CONN] / [MIX_FAIL] / [MIX_OLD]): connecting, reading failed or really an old version */
    @Volatile var lastMixErr = MIX_OK; private set
    const val MIX_OK = 0
    /** Voice changing not started, binder not connected yet, or the injection process died (DeadObject) */
    const val MIX_CONN = 1
    /** Any other exception of transact or of reading the answer */
    const val MIX_FAIL = 2
    /** An answer with the wrong magic = the injection process doesn't know TX_MIX op 2 (old version) */
    const val MIX_OLD = 3
    @Volatile private var mixWarnAt = 0L

    /** Levels and state of the backing track; when null, [lastMixErr] says why */
    fun mixMeter(): MixMeter? {
        if (!liveOn) { lastMixErr = MIX_CONN; return null }
        val b = binder
        if (b == null || phase == Phase.CONNECTING) { lastMixErr = MIX_CONN; return null }
        var old = false
        val res = runCatching { call(InjectorService.TX_MIX, { d -> d.writeInt(2) }) { r ->
            if (!mixOk(r)) { old = true; return@call null }
            val m = FloatArray(5) { r.readFloat() }
            MixMeter(m, r.readInt(), r.readInt(), r.readInt() == 1, r.readInt(), r.readInt(), r.readInt() == 1, r.readInt(), r.readInt() == 1, r.readString().orEmpty(),
                if (r.dataAvail() >= 4) r.readInt() else -1,
                if (r.dataAvail() >= 4) r.readInt() else AccCapPath.NONE, if (r.dataAvail() >= 4) r.readInt() else AccCapMode.AUTO)
        } }
        val e = res.exceptionOrNull()
        when {
            e != null -> {
                lastMixErr = if (e is android.os.DeadObjectException || binder == null) MIX_CONN else MIX_FAIL
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - mixWarnAt >= 10_000L) { mixWarnAt = now; L.w("MicInjector reading the mixer failed (${if (lastMixErr == MIX_CONN) "connecting to the injection service" else "exception"}): ${e.javaClass.simpleName}: ${e.message}") }
            }
            old -> {
                lastMixErr = MIX_OLD
                // same as for a different BUILD_ID: only once per app process, so it can't loop
                if (!buildRestarted && b !is InjectorService && binder === b) restartStale(b, "wrong magic in the mixer's answer (the injection process doesn't know TX_MIX, old version)")
            }
            else -> lastMixErr = MIX_OK
        }
        return res.getOrNull()
    }
    /** Imported backing track: 48k mono s16le file (null = unload); returns the number of samples, -1 on failure */
    fun accLoad(f: File?): Int = if (!liveOn) -1 else runCatching {
        if (f == null) call(InjectorService.TX_MIX, { d -> d.writeInt(3); d.writeInt(0) }) { if (mixOk(it)) it.readInt() else -1 }
        else ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            call(InjectorService.TX_MIX, { d -> d.writeInt(3); d.writeFileDescriptor(pfd.fileDescriptor) }) { if (mixOk(it)) it.readInt() else -1 }
        }
    }.getOrDefault(-1)
    /** Backing track: 0 unload, 1 play, 2 pause, 3 jump (v = ms), 4 loop (v > 0.5), 5 volume */
    fun accCtl(cmd: Int, v: Float = 0f): Boolean = liveOn && runCatching { call(InjectorService.TX_MIX, { d -> d.writeInt(4); d.writeInt(cmd); d.writeFloat(v) }) { mixOk(it) } }.getOrDefault(false)
    /** Source of the backing track: 0 off, 1 captured ([uids] empty = all media; [mode] = AccCapMode), 2 imported. Returns null = worked, otherwise the reason */
    fun accSource(src: Int, uids: IntArray = IntArray(0), mode: Int = AccCapMode.AUTO): String? = if (!liveOn) tr("没在变声") else runCatching {
        call(InjectorService.TX_MIX, { d -> d.writeInt(5); d.writeInt(src); if (src == 1) { d.writeInt(uids.size); uids.forEach { d.writeInt(it) }; d.writeInt(mode) } }) { r ->
            if (!mixOk(r)) tr("注入服务版本过旧，请在 设置 → 其他 点「停止注入」后重新开始") else if (r.readInt() == 1) null else r.readString() ?: "?"
        }
    }.getOrElse { it.message ?: it.javaClass.simpleName }

    /** "Keep the backing track playing" (TX_MIX op 9); returns how many apps the injection process has changed, -1 with an old one or when voice changing is off */
    fun focusGuard(on: Boolean): Int = if (!liveOn) -1 else runCatching {
        call(InjectorService.TX_MIX, { d -> d.writeInt(9); d.writeInt(if (on) 1 else 0) }) { r -> if (mixOk(r) && r.dataAvail() >= 4) r.readInt() else -1 }
    }.getOrDefault(-1)

    /** Experiment: turn off the system's noise reduction / echo cancellation in the other app's recording (TX_MIX op 10); false with an old injection process or when voice changing is off */
    fun preprocOff(on: Boolean): Boolean = liveOn && runCatching {
        call(InjectorService.TX_MIX, { d -> d.writeInt(10); d.writeInt(if (on) 1 else 0) }) { r -> mixOk(r) }
    }.getOrDefault(false)

    /**
     * At app start, after the injection processes were cleaned up: puts back the TAKE_AUDIO_FOCUS values an injection process left behind when it was killed, then deletes the record.
     */
    private fun restoreFocusLeftovers() {
        if (privMode) return
        val path = "/data/local/tmp/micmask-models/" + FocusRules.FILE
        val txt = shell("cat $path 2>/dev/null")
        if (txt.isBlank() || txt.startsWith("ERR")) return
        val l = FocusLedger.parse(txt)
        if (l.isEmpty()) { shell("rm -f $path"); return }
        for ((pkg, m) in l) { val r = shell(FocusRules.setCmd(pkg, m)); L.i("audio focus guard: at app start, $pkg ${FocusRules.OP} back to $m${if (r.isNotEmpty()) " ($r)" else ""}") }
        shell("rm -f $path")
    }

    /** Recording with the backing track in the floating window: start ([withMic] = also the raw microphone). Returns (estimated delay of the backing track in ms, its source), null when voice changing is off or the injection process is old */
    fun accRecStart(maxMs: Long, withMic: Boolean): Pair<Int, Int>? = if (!liveOn) null else runCatching {
        call(InjectorService.TX_MIX, { d -> d.writeInt(6); d.writeInt(maxMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()); d.writeInt(if (withMic) 1 else 0) }) { r ->
            if (!mixOk(r) || r.dataAvail() < 12 || r.readInt() != 1) null else r.readInt() to r.readInt()
        }
    }.getOrNull()
    /** One piece of the backing track (as long as the microphone part, aligned to the sample); [on] = false: the injection process has stopped it ([stopReason] see AccRecTap.STOP_*) */
    class AccRecChunk(val on: Boolean, val stopReason: Int, val delayMs: Int, val mic: ShortArray?, val acc: ShortArray)
    fun accRecPull(max: Int): AccRecChunk? = if (!liveOn) null else runCatching {
        call(InjectorService.TX_MIX, { d -> d.writeInt(7); d.writeInt(max) }) { r ->
            if (!mixOk(r) || r.dataAvail() < 16) return@call null
            val on = r.readInt() == 1; val why = r.readInt(); val dms = r.readInt(); val hasMic = r.readInt() == 1
            fun sh(b: ByteArray?): ShortArray { val x = b ?: ByteArray(0); return ShortArray(x.size / 2) { i -> ((x[2 * i].toInt() and 0xff) or (x[2 * i + 1].toInt() shl 8)).toShort() } }
            val mic = if (hasMic) sh(r.createByteArray()) else null
            AccRecChunk(on, why, dms, mic, sh(r.createByteArray()))
        }
    }.getOrNull()
    fun accRecStop() { if (liveOn) runCatching { call(InjectorService.TX_MIX, { d -> d.writeInt(8) }) { } } }

    /** The voice settings to start with. Sent before the audio runs: a new injection process has none, and would pass on the real voice until the first [setFx] */
    @Volatile var startFx: (() -> FloatArray)? = null

    /** Voice pack: hand a 48k mono s16le file to the injection process to mix into the microphone channel. [how] = [Said.LOOP], [Said.VOICE], [Said.NOISE], [Said.WOMAN]. Returns the sample count, -1 on failure */
    fun playSfx(f: File, gain: Float, how: Int): Int = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            call(InjectorService.TX_SFX_PLAY, { d -> d.writeFileDescriptor(pfd.fileDescriptor); d.writeFloat(gain); d.writeInt(how) }) { it.readInt() }
        }
    }.getOrDefault(-1)

    fun stopSfx() { runCatching { call(InjectorService.TX_SFX_STOP) { } } }

    /**
     * Controls for the sound playing in the injection process: op 0 = state only / 1 = jump to sample arg / 2 = volume (thousandths) / 3 = repeat.
     * Returns [position, length, repeat], length 0 = nothing playing; null if the service is too old for this call or not connected.
     */
    fun sfxCtl(op: Int, arg: Int = 0): IntArray? = runCatching {
        call(InjectorService.TX_SFX_CTL, { it.writeInt(op); it.writeInt(arg) }) { p ->
            if (p.dataAvail() >= 16 && p.readInt() == InjectorService.SFX_CTL_MAGIC) intArrayOf(p.readInt(), p.readInt(), p.readInt()) else null
        }
    }.getOrNull()

    /** Talk first, send later: records the plain microphone in the injection process, [secs] at most. False = no session */
    fun takeStart(secs: Int) = liveOn && runCatching { call(InjectorService.TX_TAKE, { it.writeInt(1); it.writeInt(secs) }) { it.readInt() == 1 } }.getOrDefault(false)
    fun takeDrop() { runCatching { call(InjectorService.TX_TAKE, { it.writeInt(-1) }) { } } }
    /** Ends it and fetches it (48 kHz mono); null = the session ended meanwhile */
    fun takeStop(): ShortArray? = runCatching {
        val out = java.io.ByteArrayOutputStream()
        while (true) { val part = call(InjectorService.TX_TAKE, { it.writeInt(0); it.writeInt(out.size() / 2) }) { it.createByteArray() }; if (part == null || part.isEmpty()) break; out.write(part) }
        takeDrop()
        ShortArray(out.size() / 2).also { java.nio.ByteBuffer.wrap(out.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
    }.onFailure { L.w("MicInjector fetching the recorded sentence failed: ${it.message}") }.getOrNull()

    /** Hands over the recordings for cover ([kind] 0) or talk time (1); 48k mono s16le. Returns see [InjectorService.TX_CLIPS] */
    fun sendClips(kind: Int, files: List<File>): IntArray? = runCatching {
        val fds = files.take(64).mapNotNull { f -> runCatching { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull() }
        try { call(InjectorService.TX_CLIPS, { d -> d.writeInt(1); d.writeInt(kind); d.writeInt(fds.size); fds.forEach { d.writeFileDescriptor(it.fileDescriptor) } }) { r -> IntArray(3) { r.readInt() } } }
        finally { fds.forEach { runCatching { it.close() } } }
    }.onFailure { L.w("Handing over the recordings failed: ${it.message}") }.getOrNull()
    /** [toggle] = start a cover recording, or let the one playing end at its next pause */
    fun cover(toggle: Boolean): IntArray? = if (!liveOn) null else runCatching { call(InjectorService.TX_CLIPS, { it.writeInt(if (toggle) 2 else 0) }) { r -> IntArray(3) { r.readInt() } } }.getOrNull()

    /** Looper in the injection process: [op] = Looper.OP_*; returns state, loop ms, position ms, undo bits ([InjectorService.TX_LOOP]), null when there is no live voice */
    fun loop(op: Int, scatter: Int, depth: Int): IntArray? = if (!liveOn) null else runCatching {
        call(InjectorService.TX_LOOP, { it.writeInt(op); it.writeInt(scatter); it.writeInt(depth) }) { r -> IntArray(4) { r.readInt() } } }.getOrNull()

    /**
     * Panic mute: target apps get silence, and the phone's microphone is switched off for every app, so one that is on the real microphone hears nothing either.
     * Kept across restarts of voice changing, and of this app, until turned off
     */
    @Volatile var muted = false
        private set
    private val muteLock = Any()
    /** "on" = Mute is on, "live" = voice changing is running (still true at the next app start = the app died meanwhile) */
    private fun mutePref(app: Context) = app.getSharedPreferences("mute", 0)

    /** Returns false if Android did not switch the phone's microphone */
    fun setMuted(app: Context, on: Boolean): Boolean = synchronized(muteLock) {
        muted = on
        mutePref(app).edit().putBoolean("on", on).apply()
        if (binder != null) runCatching { sendMuted() }
        phoneMic(app, on)
    }
    private fun sendMuted() = call(InjectorService.TX_LIVE_MUTE, { it.writeInt(if (muted) 1 else 0) }) { }

    private fun phoneMic(app: Context, off: Boolean): Boolean = runCatching {
        val am = app.getSystemService(android.media.AudioManager::class.java)
        if (am.isMicrophoneMute != off) am.isMicrophoneMute = off
        am.isMicrophoneMute == off
    }.onFailure { L.w("MicInjector phone microphone off=$off failed: $it") }.getOrDefault(false)

    /** For the kill switch, for a moment: the phone's microphone off or on again, unless Mute keeps it off. Returns whether that changed anything */
    fun micOff(app: Context, off: Boolean): Boolean = synchronized(muteLock) {
        !muted && runCatching { app.getSystemService(android.media.AudioManager::class.java).isMicrophoneMute }.getOrDefault(off) != off && phoneMic(app, off)
    }

    /** Call apps switch the microphone back on when a call starts. shortcut: checked every 0.3 s while voice changing runs, listen for ACTION_MICROPHONE_MUTE_CHANGED if that gap matters */
    private fun keepMuted(app: Context) = synchronized(muteLock) { if (muted) phoneMic(app, true) }

    /**
     * At app start, before anything connects to the injection process. Mute is still on if the microphone is still off. Returns true if the app died while changing
     * the voice and an app is recording now: then Mute is switched on, because the old injection process (silence until then) ends as soon as this app connects
     */
    fun restoreMuted(app: Context): Boolean {
        if (liveOn) return false   // only the screen was reopened, voice changing never stopped
        val p = mutePref(app); val am = app.getSystemService(android.media.AudioManager::class.java)
        val died = p.getBoolean("live", false) && runCatching { am.activeRecordingConfigurations.isNotEmpty() }.getOrDefault(false)
        p.edit().putBoolean("live", false).apply()
        muted = p.getBoolean("on", false) && am.isMicrophoneMute
        return died && !muted && setMuted(app, true)
    }

    /** Monitor volume 0..1 (kept in sync by the app from the pref monitor_vol); sent once right after the monitor is switched on */
    @Volatile var monVol = 1f

    fun setMonitor(on: Boolean) {
        if (!liveOn) return
        runCatching { call(InjectorService.TX_LIVE_MONITOR, { it.writeInt(if (on) 1 else 0) }) { } }
        if (on) setMonitorVolume(monVol)
    }

    /** Monitor volume: a transaction of its own, TX_LIVE_MONVOL (float 0..1), instead of TX_LIVE_MONITOR (so it can't switch the monitor on / off by mistake). An old injection service ignores it */
    fun setMonitorVolume(v: Float) {
        monVol = v.coerceIn(0f, 1f)
        if (!liveOn) return
        runCatching { call(InjectorService.TX_LIVE_MONVOL, { it.writeFloat(monVol) }) { } }
    }

    /** Returns [tail ms, playback duration ms] (meaningful only for sec=0); reads 0 when an old shell service does not reply */
    fun capturePreview(sec: Int): IntArray {
        if (!liveOn) return intArrayOf(0, 0)
        return runCatching { call(InjectorService.TX_LIVE_CAPTURE, { it.writeInt(sec) }) { r ->
            if (r.dataAvail() >= 8) intArrayOf(r.readInt(), r.readInt(), if (r.dataAvail() >= 4) r.readInt() else 0)
            else intArrayOf(0, 0) } }.getOrDefault(intArrayOf(0, 0))
    }

    /**
     * Stop live voice changing. [app] non-null = the user pressed "Stop" (main button / floating window / notification): after DISARMing the current injection process,
     * clean up all other injection processes (orphans) in the background; if DISARM of the current process fails or it is not connected, end it too (exitstuck).
     * Internal switches (restarting voice changing after settings change, Link, etc.) do not pass [app] and keep the current process, avoiding reloading the models every time.
     */
    fun stopLive(app: Context? = null) {
        livePollOwner.set(null)
        liveOn = false; perfLine = ""; perfDetail = ""; clearFxAutoOff(); kxSig = 0; mixSig = 0; speechState = ""; speechSeq = 0
        val b = binder
        val ok = b != null && runCatching { call(InjectorService.TX_DISARM) { }; true }.getOrDefault(false)
        GuardClient.wake()
        setPhase(Phase.IDLE, tr("实时变声已停止，真麦克风已还原"))
        if (app != null && !local && !forceNormal) {
            val keep = if (ok) injPid.takeIf { it > 0 } else -1
            if (ok && keep == null) return   // the current injection process is an old version (does not report pid): cannot tell which one it is, leave it alone
            Thread { runCatching { sweepInjectors(app, if (ok) "stop: cleaning up other injection processes" else if (b == null) "stop: injection service not connected, ending all injection processes" else "stop: the current injection service doesn't answer, ending all of them", keep ?: -1) } }.start()
        }
    }

    fun stop() {
        runCatching { call(InjectorService.TX_DISARM) { } }
        setPhase(Phase.IDLE, tr("已还原真麦克风"))
    }

    val active: Boolean get() = phase == Phase.WAITING || phase == Phase.PLAYING || phase == Phase.CONNECTING

    fun ping(): String = runCatching {
        call(InjectorService.TX_PING) { r -> tr("uid={0} 路由权限={1}", r.readInt(), if (r.readInt() == 1) tr("有") else tr("无")) }
    }.getOrElse { tr("未连接") }

    fun status(): String = runCatching { call(InjectorService.TX_STATUS) { it.readString() ?: "" } }
        .getOrElse { tr("未连接") }

    // ------------------------------------------------------------ internals

    private fun pollUntilIdle() {
        while (true) {
            Thread.sleep(200)
            val s = status()
            val kv = s.split("|").mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 } }
                .associate { it[0] to it[1] }
            when (kv["phase"]) {
                "PLAYING", "LEAD" -> if (phase != Phase.PLAYING) setPhase(Phase.PLAYING, tr("正在注入…"))
                // The voice has finished playing and the target is still recording: keep padding noise floor to hold the takeover, waiting for the user to let go; the UI treats it as finished
                "TAIL" -> if (phase != Phase.TAIL) setPhase(Phase.TAIL, tr("播放完毕，可以松手发送了"))
                "WAITING" -> {}
                else -> {
                    val err = kv["err"].orEmpty()
                    if (err.isNotEmpty()) setPhase(Phase.ERROR, tr("注入中断：{0}", err))
                    else setPhase(Phase.IDLE, if (kv["seenRec"] == "1") tr("已注入（触发={0}），真麦克风已还原", kv["trig"])
                        else tr("等了 60 秒没看到目标录音，已还原（recs={0}）", kv["recs"]))
                    return
                }
            }
        }
    }

    private fun arm(uids: IntArray, timeoutMs: Long, auto: Boolean): String? = call(InjectorService.TX_ARM, {
        it.writeInt(uids.size); uids.forEach { u -> it.writeInt(u) }
        it.writeInt(if (auto) 1 else 0); it.writeLong(timeoutMs)
    }) { r -> r.readString() }

    // ------------------------------------------------------------ self-check

    /**
     * Injection self-check: take this app itself as the target, inject a 1 kHz test tone, then record 3 seconds with AudioRecord to see what was recorded.
     * Tests both the VOICE_COMMUNICATION (commonly used by QQ/WeChat voice) and MIC audio sources.
     * The result text is called back into [done] (main thread).
     */
    fun selfTest(ctx: Context, done: (String) -> Unit) {
        val app = ctx.applicationContext
        if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            done(tr("自检需要录音权限，先在「变声」页录一次音授权")); return
        }
        if (!shizukuPermitted()) { done(notReadyMsg()); return }
        main.postDelayed({ if (binder == null) done(if (rootMode) tr("注入服务 10 秒没连上（Root 自启失败）") else tr("注入服务 10 秒没连上（Shizuku 拉起失败）")) }, 10_000)
        ensureBound(app) {
            Thread {
                val sb = StringBuilder()
                sb.append(tr("服务：")).append(ping()).append('\n')
                for ((name, src) in listOf(
                    "VOICE_COMMUNICATION" to android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    "MIC" to android.media.MediaRecorder.AudioSource.MIC,
                )) {
                    sb.append(name).append(": ").append(runCatching { testOnce(app, src) }
                        .getOrElse { tr("出错 {0}", it.message) }).append('\n')
                }
                runCatching { call(InjectorService.TX_DISARM) { } }
                phase = Phase.IDLE
                val r = sb.toString().trim()
                L.i("MicInjector self-check result:\n$r")
                main.post { done(r) }
            }.start()
        }
    }

    private fun testOnce(app: Context, source: Int): String {
        val sr = 48000
        // 2.5 s 1 kHz test tone (-12 dBFS)
        val n = sr * 5 / 2
        val pcm = ByteArray(n * 4)
        for (i in 0 until n) {
            val v = (Math.sin(2 * Math.PI * 1000.0 * i / sr) * 8000).toInt()
            val lo = (v and 0xff).toByte(); val hi = ((v shr 8) and 0xff).toByte()
            pcm[i * 4] = lo; pcm[i * 4 + 1] = hi; pcm[i * 4 + 2] = lo; pcm[i * 4 + 3] = hi
        }
        val f = File(app.cacheDir, "selftest.pcm").apply { writeBytes(pcm) }
        loadPcm(app, f); f.delete()
        val err = arm(intArrayOf(android.os.Process.myUid()), 8000L, auto = true)
        if (err != null) return tr("ARM 失败：{0}", err)
        Thread.sleep(200)
        val minBuf = android.media.AudioRecord.getMinBufferSize(sr,
            android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        @Suppress("MissingPermission")
        val rec = android.media.AudioRecord(source, sr, android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sr / 5 * 2))
        if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) {
            call(InjectorService.TX_DISARM) { }; return tr("AudioRecord 初始化失败")
        }
        val buf = ShortArray(sr * 3)
        var got = 0
        rec.startRecording()
        val dev = runCatching { rec.routedDevice?.let { "${it.type}/${it.productName}" } }.getOrNull() ?: "?"
        while (got < buf.size) {
            val r = rec.read(buf, got, minOf(2048, buf.size - got))
            if (r <= 0) break
            got += r
        }
        rec.stop(); rec.release()
        val st = status()
        call(InjectorService.TX_DISARM) { }
        Thread.sleep(300)
        // Skip the first 0.4 s, compute the overall energy and the 1 kHz energy ratio (Goertzel)
        val from = minOf(got, sr * 2 / 5)
        var e = 0.0
        for (i in from until got) e += buf[i].toDouble() * buf[i]
        val cnt = (got - from).coerceAtLeast(1)
        val rms = Math.sqrt(e / cnt)
        val db = if (rms < 1e-9) -120.0 else 20 * Math.log10(rms / 32768.0)
        val k = 2 * Math.cos(2 * Math.PI * 1000.0 / sr)
        var s1 = 0.0; var s2 = 0.0
        for (i in from until got) { val s0 = buf[i] + k * s1 - s2; s2 = s1; s1 = s0 }
        val pTone = (s1 * s1 + s2 * s2 - k * s1 * s2) * 2 / cnt / cnt
        val ratio = if (e <= 0) 0.0 else (pTone / (e / cnt)).coerceIn(0.0, 1.0)
        val verdict = when {
            db < -70 -> tr("录到静音 → 麦克风被接管了，但注入的声音没进来")
            ratio > 0.4 -> tr("✅ 录到了测试音，注入可用")
            else -> tr("❌ 录到的是真实环境声 → 没被接管")
        }
        return tr("{0}（%.0f dBFS，测试音占比 %.0f%%，设备 {1}，{2}）", verdict, dev, st).format(db, ratio * 100)
    }

    private fun loadPcm(ctx: Context, f: File): Int {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            return call(InjectorService.TX_LOAD, { it.writeFileDescriptor(pfd.fileDescriptor); it.writeFloatArray(OutFilter.saved(Prefs.main(ctx))) }) { it.readInt() }
        }
    }

    private fun <T> call(code: Int, reader: (Parcel) -> T): T = call(code, {}, reader)

    private fun <T> call(code: Int, writer: (Parcel) -> Unit, reader: (Parcel) -> T): T {
        val b = binder ?: throw IllegalStateException(tr("注入服务未连接"))
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            writer(d)
            lastTx = code; lastTxAt = android.os.SystemClock.elapsedRealtime()
            val ok = try { b.transact(code, d, r, 0) } catch (e: android.os.DeadObjectException) { noteDead(code, e); throw e }
            if (!ok && code == InjectorService.TX_RVC_CALIBRATE)
                throw IllegalStateException(tr("注入服务还是旧版本，不支持人声测速：请在 设置 → 其他 点「停止注入」后再测"))
            r.readException()
            return reader(r)
        } finally { d.recycle(); r.recycle() }
    }

    /** WAV → 48k stereo PCM16LE raw data (written to cache) */
    private fun toPcm48kStereo(ctx: Context, wav: File): File {
        val d = Wav.read(wav)
        val mono = OutFilter(48000).also { it.set(OutFilter.saved(Prefs.main(ctx)).also { p ->
            // converted clips have been through the output stage; only the compressor, the other microphone and the search for formants in what is left of them would change them again
            if (wav.parentFile?.name == "clips") { p[FxChain.P_OUT_COMP] = 0f; p[FxChain.P_SIM] = 0f
                if (wav.nameWithoutExtension.endsWith(OutFilter.Formants.inside(p).mark)) OutFilter.Formants().toArray().copyInto(p, FxChain.P_FMT) } }) }
            .offline(if (d.sampleRate == 48000) d.samples else Resampler.convert(d.samples, d.sampleRate, 48000))
        val out = ByteArray(mono.size * 4)
        var o = 0
        for (x in mono) {
            val s = (x.coerceIn(-1f, 1f) * 32767f).roundToInt()
            val lo = (s and 0xff).toByte(); val hi = ((s shr 8) and 0xff).toByte()
            out[o++] = lo; out[o++] = hi; out[o++] = lo; out[o++] = hi
        }
        val f = File(ctx.cacheDir, "inject_${System.currentTimeMillis()}.pcm")
        f.writeBytes(out)
        return f
    }

    // ------------------------------------------------------------ shell log relay

    @Volatile private var shellSeq = 0L
    @Volatile private var logPump: Thread? = null

    /** Every second, move the logs in the injection service (shell process) into the app log file */
    private fun startShellLogPump() {
        if (logPump?.isAlive == true) return
        logPump = Thread({
            while (binder != null) {
                pullShellLogs()
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            }
        }, "shell-log").apply { isDaemon = true; start() }
    }

    fun pullShellLogs() {
        runCatching {
            call(InjectorService.TX_LOG_DUMP, { it.writeLong(shellSeq) }) { r ->
                val next = r.readLong(); val lines = r.createStringArray() ?: emptyArray()
                shellSeq = next
                for (l in lines) L.shell(l)
            }
        }
    }

    /** Incremented each time ERROR is entered (blocking calls such as sendLiveModels use it to return early) */
    @Volatile private var errSeq = 0
    @Volatile private var lastErr = ""
    private fun setPhase(p: Phase, msg: String) {
        if (p == Phase.ERROR) { lastErr = msg; errSeq++ }
        phase = p
        lastMessage = msg
        L.i("MicInjector [$p] $msg")
        main.post { onPhase?.invoke(p, msg) }
    }
}
