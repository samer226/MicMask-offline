package com.taocrypt.micmask.link

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import com.taocrypt.micmask.CrashGuard
import com.taocrypt.micmask.L
import com.taocrypt.micmask.tr
import com.taocrypt.micmask.ts.TsInterfaces
import com.taocrypt.micmask.ts.TsLinkAdapter
import com.taocrypt.micmask.ts.TsNode
import com.taocrypt.micmask.ts.TsPeer
import com.taocrypt.micmask.ts.TsPlugin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Remote connection (Tailscale, experimental) UI state */
data class TsUi(
    val enabled: Boolean = false,
    val phase: Int = LinkTailscale.OFF,
    val message: String = "",
    val progress: Float = -1f,
    val loginUrl: String? = null,
    val ips: List<String> = emptyList(),
    val selfName: String = "",
    val tailnet: String = "",
    val peers: List<TsPeer> = emptyList(),
    val pluginVersion: String = "",
    val health: List<String> = emptyList(),
    /** Hint to show even when the switch is off (e.g. plugin auto-disabled after a crash) */
    val notice: String = "",
)

/**
 * Phone-side "Remote connection (Tailscale, experimental)" (round 5, same approach as the desktop DeskTailscale):
 *  - The plugin is **downloaded online, not bundled**: per the manifest.json of the GitHub Release "[PLUGIN_TAG]", the android-arm64-v8a .so is downloaded into the app's private directory
 *    (filesDir/plugins/tailscale/<version>/), with the same download order as in-app updates (user mirror / direct connection and candidate mirror speed test), verified by the SHA-256 and size in the manifest,
 *    and verified once more before loading; the manifest prefers a direct GitHub connection, and when that fails at least two mirrors must return exactly the same manifest. When the Release is not published (404) the hint "plugin not released yet" is shown.
 *  - Login: the node gives a login.tailscale.com URL, opened in the system browser; a self-hosted Headscale (control server address) is also supported. Telemetry upload is off (plugin default).
 *  - Android cannot enumerate network interfaces in Go: after startup and on every network change the java.net interface list is handed to the plugin (setInterfaces).
 *  - Joining the shared protocol: once online, the plugin-side shared [TsLinkAdapter] is set as [TsBridge.current] -> the local tailnet address is merged into "local addresses" and the QR code,
 *    the receive port is exposed to the tailnet via expose, and when sending to a tailnet address the local port dialed by the plugin is used; the sender card lists devices in the tailnet (the tailnet has no multicast, so mDNS cannot find them).
 *  - The node runs inside the app process and is kept alive by the Link foreground service; when the app is frozen / killed the tailnet connection drops (see "Android notes" in plugins/tailscale/README.md).
 *  - 2.1.1-alpha.17: the plugin .so is loaded only in the separate process :ts ([TsService] / [RemoteTsNode]), so a plugin crash no longer takes the app down;
 *    alpha.16 loaded it in the main process, where any Go runtime problem crashed the whole app, and auto-loading at startup made it crash on every launch.
 */
@SuppressLint("StaticFieldLeak")
object LinkTailscale {
    /** Plugin Release tag (change here when publishing the plugin, kept consistent with the desktop DeskTailscale.PLUGIN_TAG; while that Release does not exist the UI shows "plugin not released yet") */
    const val PLUGIN_TAG = "ts-plugin-v0.1.1"
    const val MANIFEST_GH = "https://github.com/Taocrypt/MicMask/releases/download/$PLUGIN_TAG/manifest.json"
    const val TERMS = "https://tailscale.com/terms"
    const val PRIVACY = "https://tailscale.com/privacy-policy"

    const val OFF = 0; const val CHECKING = 1; const val NOT_PUBLISHED = 2; const val DOWNLOADING = 3; const val STARTING = 4
    const val NEEDS_LOGIN = 5; const val RUNNING = 6; const val ERROR = 7
    /** The switch is on, but the node was not auto-started this launch (safe mode / this version has not confirmed the plugin runs correctly); tap "Start" */
    const val PAUSED = 8

    private val _state = MutableStateFlow(TsUi())
    val state: StateFlow<TsUi> = _state
    private fun upd(f: (TsUi) -> TsUi) { synchronized(this) { _state.value = f(_state.value) } }

    @Volatile private var app: Context? = null
    @Volatile private var node: TsNode? = null
    /** Plugin host in the :ts process (2.1.1-alpha.17: the plugin is no longer loaded into the main process) */
    @Volatile private var remote: RemoteTsNode? = null
    @Volatile private var adapter: TsLinkAdapter? = null
    @Volatile private var gen = 0
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private fun log(m: String) = L.i("Link: Tailscale: $m")
    private fun prefs() = app?.let { com.taocrypt.micmask.Prefs.main(it) }

    val consented: Boolean get() = prefs()?.getBoolean("ts_consent", false) ?: false
    fun setConsented(v: Boolean) { prefs()?.edit()?.putBoolean("ts_consent", v)?.apply() }
    val controlUrl: String get() = prefs()?.getString("ts_control", "") ?: ""
    fun setControlUrl(v: String) { prefs()?.edit()?.putString("ts_control", v.trim())?.apply() }
    private val dir: File get() = File(app!!.filesDir, "plugins/tailscale").apply { mkdirs() }
    private val stateDir get() = File(dir, "state")

    /** Whether it is usable on this device (only arm64 phones have a plugin build) */
    fun supported(): Boolean = TsPlugin.platformId() != null

    /**
     * App startup (LinkHub.init). Since 2.1.1-alpha.17:
     *  - If the last plugin load / start crashed the process (component marker left by the :ts process) -> automatically turn off the switch and show a hint;
     *  - In safe mode, or if this app version + this plugin have not been confirmed to run correctly (ts_ok) -> do not auto-start, only show "Start";
     *    this path is taken when a new version is installed over one with the plugin from alpha.16, so the app can always be opened (no need to clear data);
     *  - Otherwise start in the :ts process after a 3 s delay (no native library is loaded on the main process startup path).
     */
    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        var on = prefs()?.getBoolean("ts_on", false) ?: false
        CrashGuard.diedIn(ctx, CrashGuard.COMP_TAILSCALE)?.let { m ->
            L.w("Link: Tailscale: the last plugin crashed during load / start ($m), remote connection turned off automatically")
            if (on) { prefs()?.edit()?.putBoolean("ts_on", false)?.putString("ts_ok", "")?.apply(); on = false }
            val why = TsProc.lastPanic(ctx.filesDir)?.let { reasonText(it) }
            upd { it.copy(notice = if (why != null) tr("Tailscale 插件上次崩溃，已自动关闭远程连接。原因：{0}", why) else tr("Tailscale 插件上次在加载时崩溃，已自动关闭远程连接。可在「设置 › 日志」导出日志发给开发者；插件更新后再打开。")) }
            toastLater(tr("Tailscale 插件上次崩溃，已自动关闭远程连接"))
        }
        upd { it.copy(enabled = on) }
        val inst = TsPlugin.installed(dir)
        if (!on || inst == null) return
        val okKey = "${CrashGuard.versionCode(ctx)}:${inst.sha256}"
        when {
            CrashGuard.safeMode -> upd { it.copy(phase = PAUSED, message = tr("安全模式：本次没有自动启动插件")) }
            prefs()?.getString("ts_ok", "") != okKey -> {
                log("this version has not yet confirmed the plugin runs correctly, not auto-starting (tap \"Start\")")
                upd { it.copy(phase = PAUSED, message = tr("App 已更新：为安全起见没有自动启动插件，点「启动」")) }
            }
            else -> { val g = ++gen; Thread({ runCatching { Thread.sleep(3000); if (g == gen) bringUp(g, false) }.onFailure { fail(g, it) } }, "mm-ts").apply { isDaemon = true; start() } }
        }
    }

    /** Plain-language explanation of known crash causes (other cases show the panic line as is) */
    private fun reasonText(panic: String): String = when {
        "no safe place found to store log state" in panic -> tr("插件找不到可写的日志目录（{0}）。本版本已在启动插件前准备好目录，点「重试」；仍失败请导出日志", panic)
        else -> panic
    }

    private fun toastLater(m: String) {
        val c = app ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching { android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show() } }, 1500)
    }

    /** The :ts process died (plugin crash / killed by the system): the main process is unaffected; if it died during load / start the switch is turned off automatically */
    private fun onHostDied(r: RemoteTsNode) {
        if (remote !== r) return
        remote = null
        val ctx = app ?: return
        val inLoad = CrashGuard.diedIn(ctx, CrashGuard.COMP_TAILSCALE)
        L.w("Link: Tailscale: plugin process exited${if (inLoad != null) " (during load / start: $inLoad)" else ""}")
        val wasOn = _state.value.enabled
        gen++
        node = null
        dropAdapter(); unwatchNet()
        LinkHub.refreshIps()
        // Round 6: read the last panic line of :ts's stderr to give a specific cause (measured in alpha.17: logpolicy "no safe place found to store log state")
        val why = TsProc.lastPanic(ctx.filesDir)
        if (why != null) L.w("Link: Tailscale: plugin crash cause: $why")
        val whyUi = why?.let { reasonText(it) }
        if (inLoad != null) {
            prefs()?.edit()?.putBoolean("ts_on", false)?.putString("ts_ok", "")?.apply()
            upd { TsUi(enabled = false, pluginVersion = it.pluginVersion, notice = if (whyUi != null) tr("Tailscale 插件崩溃，已自动关闭远程连接（App 没有受影响）。原因：{0}", whyUi)
                else tr("Tailscale 插件加载时崩溃，已自动关闭远程连接（App 没有受影响）。可在「设置 › 日志」导出日志发给开发者。")) }
            if (wasOn) toastLater(tr("Tailscale 插件崩溃，已自动关闭远程连接"))
        } else if (wasOn) upd { it.copy(phase = ERROR, progress = -1f, loginUrl = null, message = if (whyUi != null) tr("插件崩溃：{0}。点「重试」重新启动", whyUi) else tr("插件进程意外退出（可能崩溃）。点「重试」重新启动")) }
        // The system takes a while to record the exit reason: assemble a crash report shortly after (including the tail of :ts's stderr)
        Thread({ runCatching { Thread.sleep(2000); CrashGuard.collectExits(ctx) } }, "mm-ts-exit").apply { isDaemon = true; start() }
    }

    /** Get (starting if needed) the :ts process and load the plugin */
    private fun host(inst: TsPlugin.Installed): TsNode {
        val ctx = app ?: throw IllegalStateException("not initialized")
        val r = remote?.takeIf { !it.dead } ?: RemoteTsNode.connect(ctx) { remote?.let { onHostDied(it) } }.also { remote = it }
        log("loading plugin ${inst.file.name} (${inst.version}) in the separate process :ts")
        r.load(inst)
        return r
    }

    /** tailnet address or name (rules are in the shared adapter layer) */
    fun isTailnet(host: String): Boolean = TsLinkAdapter.isTailnet(host, _state.value.peers)

    /** User turns the switch on (explanation already accepted): download the plugin if not installed, then start the node */
    fun enable() {
        if (app == null) return
        prefs()?.edit()?.putBoolean("ts_on", true)?.apply()
        upd { it.copy(enabled = true, phase = CHECKING, message = tr("正在检查插件…"), notice = "") }
        val g = ++gen
        Thread({ runCatching { bringUp(g, true) }.onFailure { fail(g, it) } }, "mm-ts").apply { isDaemon = true; start() }
    }

    /** Turn off: stop the node (keep login state and plugin, so next time there is no need to download / log in again) */
    fun disable() {
        prefs()?.edit()?.putBoolean("ts_on", false)?.apply(); gen++
        val b = node
        dropAdapter(); unwatchNet()
        upd { TsUi(enabled = false, pluginVersion = it.pluginVersion) }
        LinkHub.refreshIps()
        if (b != null) Thread({ runCatching { b.stop() }.onFailure { log("stop error: ${it.message}") }; log("已停止（登录状态保留）") }, "mm-ts-stop").apply { isDaemon = true; start() }
    }

    /** Log out of the tailnet and delete the plugin and state files (the loaded .so is only removed from disk after an app restart) */
    fun logoutAndRemove() {
        val b = node
        disable()
        setConsented(false)
        Thread({
            runCatching { b?.logout(true) }.onFailure { log("logout error: ${it.message}") }
            // End the :ts process: the loaded .so is unloaded with it; after deleting the file, turning the switch on again re-downloads, no app restart needed
            remote?.let { r -> remote = null; r.kill() }
            node = null
            runCatching { TsPlugin.uninstall(dir, keepState = false) }
            log("logged out and deleted plugin files")
        }, "mm-ts-logout").apply { isDaemon = true; start() }
    }

    private fun fail(g: Int, t: Throwable) {
        if (g != gen) return
        upd { it.copy(phase = ERROR, progress = -1f, message = t.message ?: t.javaClass.simpleName) }
        L.w("Link: Tailscale: error: ${t.javaClass.simpleName}: ${t.message}")
    }

    private fun dropAdapter() {
        TsBridge.current = TsBridge.None
        adapter?.clear(); adapter = null
    }

    class NotPublished : Exception("not published")

    private fun bringUp(g: Int, allowDownload: Boolean) {
        val ctx = app ?: return
        var b: TsNode? = node?.takeIf { remote?.dead == false }
        if (b == null) {
            val have = TsPlugin.installed(dir)
            if (have != null && !allowDownload) b = host(have)
            else {
                upd { it.copy(phase = CHECKING, message = tr("正在检查插件…")) }
                val m = try { fetchManifest() } catch (e: NotPublished) {
                    if (have != null) null else {
                        if (g == gen) upd { it.copy(phase = NOT_PUBLISHED, message = tr("插件尚未发布（{0}）。发布后再打开这个开关即可下载。", PLUGIN_TAG)) }
                        log("manifest 404: plugin not released yet"); return
                    }
                }
                if (g != gen) return
                b = if (m == null) host(have!!) else {
                    val a = m.forThisDevice() ?: throw IllegalStateException(tr("插件没有这台手机的版本（{0}，只支持 64 位 arm64）", System.getProperty("os.arch") ?: "?"))
                    if (have != null && have.version == m.version && have.sha256 == a.sha256) host(have) else {
                        upd { it.copy(phase = DOWNLOADING, progress = 0f, message = tr("正在测速…")) }
                        val order = runCatching { kotlinx.coroutines.runBlocking { com.taocrypt.micmask.update.Updater.plan(ctx, a.urls.first()) } }.getOrDefault(listOf(null))
                        val urls = (order.map { com.taocrypt.micmask.update.Updater.mirrorUrl(it, a.urls.first()) } + a.urls).distinct()
                        log("downloading plugin ${a.file} (${a.size} bytes, sha256 ${a.sha256.take(12)}…), ${urls.size} sources")
                        upd { it.copy(message = tr("正在下载插件（约 {0} MB）…", "%.1f".format(a.size / 1048576.0))) }
                        val inst = TsPlugin.install(dir, m, a.copy(urls = urls), { done, total -> upd { it.copy(progress = if (total > 0) done.toFloat() / total else -1f) } }, { g == gen })
                        log("plugin downloaded and SHA-256 verified: ${inst.file.name} (${inst.version})")
                        host(inst)
                    }
                }
            }
        }
        if (g != gen) return
        node = b
        val ver = runCatching { b.pluginVersion }.getOrDefault("?")
        runCatching { b.setLogFile(File(ctx.filesDir, "logs/tailscale-plugin.log").also { it.parentFile?.mkdirs() }.path) }
        upd { it.copy(phase = STARTING, progress = -1f, pluginVersion = ver, message = tr("正在启动节点…")) }
        val host = TsLinkAdapter.hostName(LinkHub.deviceName(), "micmask-phone")
        // Give the interface list once before starting: the plugin's netmon uses the real list from the start, without the synthetic interface that "dials 8.8.8.8 to guess the egress address"
        runCatching { b.setInterfaces(TsInterfaces.currentJson()) }
        val url = b.start(stateDir.path, host, null, controlUrl.ifBlank { null }, ephemeral = false, waitMs = 15_000)
        runCatching { b.setInterfaces(TsInterfaces.currentJson()) }
        watchNet(b)
        log("node started (plugin $ver, hostname $host${if (controlUrl.isNotBlank()) ", control server $controlUrl" else ""}, telemetry upload off)" + (if (url != null) "，需要登录" else ""))
        poll(g, b)
    }

    /** On network changes hand the interface list to the plugin (Go cannot enumerate it by itself on Android) */
    private fun watchNet(b: TsNode) {
        val cm = app?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        unwatchNet()
        val cb = object : ConnectivityManager.NetworkCallback() {
            private fun push() { runCatching { b.setInterfaces(TsInterfaces.currentJson()) }; LinkHub.refreshIps() }
            override fun onAvailable(network: Network) = push()
            override fun onLost(network: Network) = push()
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = push()
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); netCb = cb }.onFailure { log("network listener registration failed: ${it.message}") }
    }

    private fun unwatchNet() {
        val cb = netCb ?: return; netCb = null
        runCatching { (app?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(cb) }
    }

    /** Status polling: every 2 s before login, every 5 s once online (including peers) */
    private fun poll(g: Int, b: TsNode) {
        var wasRunning = false
        var okMarked = false
        while (g == gen) {
            val st = runCatching { b.status(withPeers = true) }.getOrElse { fail(g, it); return }
            if (g != gen) return
            if (!okMarked && (st.running || st.loginUrl != null)) {
                okMarked = true
                // This app version + this plugin run correctly: only then is the node auto-started on later app launches
                runCatching { val ctx = app!!; TsPlugin.installed(dir)?.let { prefs()?.edit()?.putString("ts_ok", "${CrashGuard.versionCode(ctx)}:${it.sha256}")?.apply() } }
            }
            val peers = st.peers.sortedWith(compareByDescending<TsPeer> { it.online }.thenBy { it.name })
            upd { it.copy(ips = st.ips, selfName = st.self ?: "", tailnet = st.tailnet ?: "", health = st.health, peers = peers) }
            when {
                st.running -> {
                    upd { it.copy(phase = RUNNING, loginUrl = null, message = "") }
                    if (!wasRunning) { wasRunning = true; onRunning(b) }
                }
                st.loginUrl != null -> upd { it.copy(phase = NEEDS_LOGIN, loginUrl = st.loginUrl, message = tr("需要登录 Tailscale：点「在浏览器中登录」")) }
                else -> upd { it.copy(phase = STARTING, message = st.error ?: tr("正在连接控制服务器（{0}）…", st.state)) }
            }
            if (wasRunning && !st.running) { wasRunning = false; dropAdapter(); LinkHub.refreshIps(); log("went offline (${st.state})") }
            try { Thread.sleep(if (!st.running) 2000 else 5000) } catch (_: InterruptedException) { return }
        }
    }

    private fun onRunning(b: TsNode) {
        dropAdapter()
        val a = TsLinkAdapter(b, running = { _state.value.phase == RUNNING }, ips = { _state.value.ips }, peers = { _state.value.peers }, log = { log(it) })
        adapter = a
        TsBridge.current = a
        val s = _state.value
        log("online: tailnet ${s.tailnet.ifEmpty { "?" }}, this device ${s.ips.joinToString()} (${s.selfName}), peers ${s.peers.size}")
        LinkHub.refreshIps()
        // Receive is already on (port listening before the plugin): expose once more; afterwards, when receive is turned on the shared protocol's MmLinkServer.start calls expose
        if (LinkHub.state.value.rxOn && LinkHub.proto == LinkHub.PROTO_MM)
            runCatching { if (a.expose(MmLink.DEFAULT_PORT)) log("port ${MmLink.DEFAULT_PORT} exposed to the tailnet (TCP + UDP)") }.onFailure { log("exposing port failed: ${it.message}") }
    }

    // ------------------------------------------------------------ manifest

    private fun get(url: String, timeoutMs: Int): Pair<Int, String> {
        if (com.taocrypt.micmask.Offline.BUILD) com.taocrypt.micmask.Offline.deny()
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "MicMask-Android/${com.taocrypt.micmask.BuildConfig.VERSION_NAME}")
        try {
            val code = c.responseCode
            if (code != 200) return code to ""
            if (c.contentType?.startsWith("text/html") == true) return -2 to ""
            return code to c.inputStream.use { ins -> val o = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); while (o.size() < (1 shl 20)) { val n = ins.read(buf); if (n < 0) break; o.write(buf, 0, n) }; String(o.toByteArray(), Charsets.UTF_8) }
        } finally { c.disconnect() }
    }

    /** Fetch the manifest directly from GitHub; 404 = not published. When the direct connection fails, two different mirrors must give the same content (prevents a single mirror from tampering with sha256) */
    private fun fetchManifest(gh: String = MANIFEST_GH): TsPlugin.Manifest {
        val ctx = app!!
        val direct = runCatching { get(gh, 8000) }
        direct.getOrNull()?.let { (code, body) ->
            if (code == 200) return TsPlugin.parseManifest(body)
            if (code == 404) throw NotPublished()
        }
        log("direct manifest fetch failed (${direct.exceptionOrNull()?.message ?: "HTTP " + direct.getOrNull()?.first}), using mirrors instead (two mirrors must agree)")
        val got = ConcurrentHashMap<String, String>()
        val mirrors = (com.taocrypt.micmask.update.Updater.userMirrors(ctx) +
            runCatching { kotlinx.coroutines.runBlocking { com.taocrypt.micmask.update.Updater.mirrorCandidates(ctx) } }.getOrDefault(com.taocrypt.micmask.update.Updater.BUILTIN_MIRRORS)).distinct()
        val ts = mirrors.map { m -> Thread({ runCatching { get(com.taocrypt.micmask.update.Updater.mirrorUrl(m, gh), 8000) }.getOrNull()?.let { (c, b) -> if (c == 200 && b.isNotBlank()) got[m] = b else if (c == 404) got[m] = "404" } }, "mm-ts-mf").apply { isDaemon = true; start() } }
        ts.forEach { it.join(10_000) }
        val best = got.values.groupingBy { it }.eachCount().maxByOrNull { it.value }
        if (best != null && best.value >= 2) { if (best.key == "404") throw NotPublished(); return TsPlugin.parseManifest(best.key) }
        throw IllegalStateException(tr("取不到插件清单：GitHub 直连不通，镜像结果不足以确认（{0} 个镜像有响应）", got.size))
    }
}
