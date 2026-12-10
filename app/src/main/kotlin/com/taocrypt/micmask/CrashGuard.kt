package com.taocrypt.micmask

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Startup crash guard (2.1.1-alpha.17):
 *  - Boot marker: MainActivity.onCreate writes crash/boot (with the pid) and deletes it 5 seconds after the first frame is drawn; if it is still there on the next launch, the last launch exited during startup.
 *    On API 30+, ApplicationExitInfo is then used to check the exit reason of that pid (CRASH / CRASH_NATIVE / ANR / a voluntary exit with status≠0,
 *    the latter being how a Go runtime panic exits); the user swiping it away or system cleanup does not count; API 26–29 have no exit reason, so a leftover marker counts.
 *  - 2 consecutive startup crashes → safe mode is entered automatically this time; it can also be chosen from the crash prompt / the desktop long-press shortcut "Start in safe mode" (crash/safe_once, used once).
 *    Safe mode: does not auto-start the Tailscale plugin, does not restore the floating window, and Link does not auto-connect / receive.
 *  - Uncaught Java exception: the crash report is written synchronously. Native crash / ANR / abnormal exit: on the next launch (or in the :crash process) the reason and a
 *    tombstone / traces summary (getTraceInputStream) are taken from ApplicationExitInfo and written into the crash report together with the tail of the recent log.
 *  - The crash report is kept in three places: files/crash/ (for in-app export), Android/data/<package>/files/crash/ (no permission needed),
 *    Download/MicMask/crash-*.txt (API 29+ via MediaStore, no permission needed, visible in any file manager).
 *  - Component markers [enter] / [leave]: before a high-risk step such as loading a plugin, crash/comp-<name> is written synchronously and deleted on completion; if the process dies in between, the next launch knows who it was.
 *
 * This only uses the Android framework and java.*, never touches the engine / injection / plugins / Compose, so both the main process and the :crash process can call it safely.
 */
object CrashGuard {
    const val COMP_TAILSCALE = "tailscale"

    /** Whether this process is in safe mode (decided by the main process in MainActivity.onCreate) */
    @Volatile var safeMode = false; private set
    /** Safe mode was entered automatically because of 2 consecutive startup crashes */
    @Volatile var autoSafe = false; private set
    @Volatile private var decided = false
    @Volatile private var appCtx: Context? = null

    private val tsName = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private fun now(fmt: String = "yyyy-MM-dd HH:mm:ss") = SimpleDateFormat(fmt, Locale.US).format(Date())

    fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, "crash").apply { mkdirs() }
    private fun f(ctx: Context, n: String) = File(dir(ctx), n)
    private fun write(file: File, s: String) = runCatching {
        java.io.FileOutputStream(file).use { o -> o.write(s.toByteArray(Charsets.UTF_8)); o.fd.sync() }
    }
    private fun read(file: File): String? = runCatching { if (file.isFile) file.readText() else null }.getOrNull()

    // ------------------------------------------------------------ main process entry

    /** Called first by MicMaskApp.onCreate (main process): installs the uncaught-exception recorder and sorts out the last exit (does not decide safe mode, see [onLaunch]) */
    fun onAppCreate(ctx: Context) {
        appCtx = ctx.applicationContext
        runCatching { installJavaHandler(ctx.applicationContext) }
        runCatching { collectExits(ctx.applicationContext) }
    }

    /**
     * Called first by MainActivity.onCreate (before setContent). Returns true = should go to the crash prompt page first (:crash process), and the caller finishes.
     * Also decides whether this process is in safe mode and writes a new boot marker.
     */
    fun onLaunch(ctx: Context): Boolean = runCatching {
        val c = ctx.applicationContext
        val boot = f(c, "boot")
        // The main UI is created again in the same process (back from the prompt page, a recreation other than rotation): only add the boot marker
        if (decided) { if (!boot.exists()) write(boot, "pid=${Process.myPid()} t=${System.currentTimeMillis()} ver=${verName(c)}"); return@runCatching false }
        decided = true
        val prev = read(boot)
        var streak = read(f(c, "streak"))?.trim()?.toIntOrNull() ?: 0
        val crashed = prev != null && prevBootCrashed(c, prev)
        streak = if (crashed) streak + 1 else 0
        write(f(c, "streak"), streak.toString())
        if (f(c, "safe_once").let { it.exists() && it.delete() }) safeMode = true
        if (streak >= 2) { safeMode = true; autoSafe = true }
        if (safeMode) L.w("Safe mode start: ${if (autoSafe) "entered automatically after $streak consecutive startup crashes" else "chosen by the user"}; this time plugins are not auto-started, the floating window is not restored, Link does not auto-connect")
        val prompt = crashed && !f(c, "prompted_${prev.hashCode()}").exists()
        if (prompt) {
            write(f(c, "prompted_${prev.hashCode()}"), "1")
            dir(c).listFiles()?.filter { it.name.startsWith("prompted_") && System.currentTimeMillis() - it.lastModified() > 7 * 86400_000L }?.forEach { it.delete() }
            write(f(c, "pending"), JSON(prev, streak))
            boot.delete()          // going to the prompt page is not a crash, do not let the next launch misjudge it
            return@runCatching true
        }
        write(boot, "pid=${Process.myPid()} t=${System.currentTimeMillis()} ver=${verName(c)}")
        false
    }.getOrDefault(false)

    private fun JSON(prev: String, streak: Int) = org.json.JSONObject().put("boot", prev).put("streak", streak).put("autoSafe", autoSafe).toString()

    /** Called after the first frame is drawn: deletes the boot marker after 5 seconds (plugins and other background init often crash only after the first frame, leave some margin) */
    fun onFirstFrame(ctx: Context) {
        val c = ctx.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { f(c, "boot").delete(); write(f(c, "streak"), "0") }
        }, 5000)
    }

    /** The prompt page's "Start in safe mode" or the shortcut: use safe mode once next time (the main process's next onLaunch) */
    fun requestSafeOnce(ctx: Context) { write(f(ctx, "safe_once"), now()) }
    fun pending(ctx: Context): org.json.JSONObject? = read(f(ctx, "pending"))?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
    fun clearPending(ctx: Context) { f(ctx, "pending").delete() }

    private fun prevBootCrashed(c: Context, prev: String): Boolean {
        val pid = Regex("pid=(\\d+)").find(prev)?.groupValues?.get(1)?.toIntOrNull() ?: return true
        if (Build.VERSION.SDK_INT < 30) return true
        val am = c.getSystemService(ActivityManager::class.java) ?: return true
        val r = runCatching { am.getHistoricalProcessExitReasons(c.packageName, pid, 1).firstOrNull() }.getOrNull() ?: return true
        return isCrash(r.reason, r.status)
    }

    private fun isCrash(reason: Int, status: Int): Boolean = Build.VERSION.SDK_INT >= 30 && (reason == ApplicationExitInfo.REASON_CRASH ||
        reason == ApplicationExitInfo.REASON_CRASH_NATIVE || reason == ApplicationExitInfo.REASON_ANR ||
        reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE ||
        (reason == ApplicationExitInfo.REASON_EXIT_SELF && status != 0))

    // ------------------------------------------------------------ component markers

    /** Before a high-risk step (written to disk synchronously): if the process dies before [leave], [diedIn] returns true next time */
    fun enter(ctx: Context, comp: String, what: String) { write(f(ctx, "comp-$comp"), "${now()} pid=${Process.myPid()} $what") }
    fun leave(ctx: Context, comp: String) { f(ctx, "comp-$comp").delete() }
    /** Last time the process died midway through a high-risk step in [comp] (returns the marker content and clears it) */
    fun diedIn(ctx: Context, comp: String): String? = f(ctx, "comp-$comp").let { m -> read(m)?.also { m.delete() } }

    // ------------------------------------------------------------ Java exceptions

    private fun installJavaHandler(c: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, ex ->
            runCatching {
                val sw = StringWriter(); ex.printStackTrace(PrintWriter(sw))
                val body = buildString {
                    append("类型：Java 未捕获异常\n线程：").append(th.name).append('\n')
                    append("组件：").append(componentOf(sw.toString())).append('\n')
                    append("摘要：").append(ex.javaClass.name).append(": ").append(ex.message ?: "").append('\n')
                    append("\n--- 堆栈 ---\n").append(sw.toString().take(48_000))
                }
                write(f(c, "java-last.txt"), "${now()}\n$body")
                saveReport(c, "java", body)
            }
            prev?.uncaughtException(th, ex)
        }
    }

    // ------------------------------------------------------------ exit reasons (native crash / ANR / abnormal exit)

    /** Write the abnormal exits added since the last look into crash reports (called once when the main process starts and once when the :crash process opens, de-duplicated by timestamp) */
    @Synchronized
    fun collectExits(c: Context): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val am = c.getSystemService(ActivityManager::class.java) ?: return emptyList()
        val seenF = f(c, "seen_exit")
        val seen = read(seenF)?.trim()?.toLongOrNull() ?: (System.currentTimeMillis() - 3 * 86400_000L)
        val list = runCatching { am.getHistoricalProcessExitReasons(c.packageName, 0, 16) }.getOrDefault(emptyList())
            .filter { it.timestamp > seen }.sortedBy { it.timestamp }
        if (list.isEmpty()) return emptyList()
        write(seenF, list.maxOf { it.timestamp }.toString())
        val out = ArrayList<String>()
        for (r in list) {
            if (!isCrash(r.reason, r.status)) continue
            // The injection service (Shizuku shell) is not a process of this uid, so here it can only be the app's own processes (main / :ts / :crash)
            val trace = runCatching { r.traceInputStream?.use { readCapped(it, 2 shl 20) } }.getOrNull()
            val summary = when {
                trace == null -> ""
                r.reason == ApplicationExitInfo.REASON_ANR -> String(trace, Charsets.UTF_8).lineSequence().take(120).joinToString("\n")
                else -> tombstoneStrings(trace)
            }
            val javaLast = if (r.reason == ApplicationExitInfo.REASON_CRASH) read(f(c, "java-last.txt")) else null
            val comp = componentOf(summary + (javaLast ?: "") + (r.description ?: ""))
            val body = buildString {
                append("类型：").append(exitName(r.reason)).append(if (r.reason == ApplicationExitInfo.REASON_EXIT_SELF) "（status=${r.status}，Go 运行时 panic 等会这样退出）" else "").append('\n')
                append("进程：").append(r.processName).append(" pid=").append(r.pid).append('\n')
                append("时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(r.timestamp))).append('\n')
                append("组件：").append(comp).append('\n')
                append("系统描述：").append(r.description ?: "（无）").append('\n')
                append("status=").append(r.status).append(" importance=").append(r.importance).append(" pss=").append(r.pss / 1024).append("MB rss=").append(r.rss / 1024).append("MB\n")
                signalLine(summary)?.let { append("信号：").append(it).append('\n') }
                if (javaLast != null) append("\n--- Java 异常（同次）---\n").append(javaLast.take(24_000)).append('\n')
                if (summary.isNotEmpty()) append("\n--- ").append(if (r.reason == ApplicationExitInfo.REASON_ANR) "ANR traces（前 120 行）" else "tombstone 摘要（可读字符串）").append(" ---\n").append(summary).append('\n')
                else if (r.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) append("\n（系统没有提供 tombstone：Android 12 以下或厂商关闭）\n")
            }
            out += body
            // The Java crash already had its report written (with the full stack) in the uncaught-exception recorder, not repeated here
            if (r.reason == ApplicationExitInfo.REASON_CRASH && javaLast != null) continue
            saveReport(c, if (r.reason == ApplicationExitInfo.REASON_ANR) "anr" else "native", body)
        }
        return out
    }

    private fun readCapped(ins: java.io.InputStream, max: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384)
        while (o.size() < max) { val n = ins.read(b); if (n < 0) break; o.write(b, 0, n) }
        return o.toByteArray()
    }

    /** The tombstone is protobuf: no parsing library, extract readable strings (signal names, abort messages, stack frame function names / library paths), de-duplicated in order, first 160 */
    fun tombstoneStrings(b: ByteArray): String {
        val out = LinkedHashSet<String>(); val sb = StringBuilder()
        fun flush() { if (sb.length >= 5) out += sb.toString().trim(); sb.setLength(0) }
        var i = 0
        while (i < b.size && out.size < 400) {
            val x = b[i].toInt() and 0xff
            if (x in 0x20..0x7e) sb.append(x.toChar()) else flush()
            i++
        }
        flush()
        // Preferred: signal / abort / this app's and the plugins' libraries
        val pri = out.filter { s -> s.startsWith("SIG") || s.contains("abort", true) || s.contains("micmask") || s.contains("fatal", true) || s.contains("panic", true) || s.contains("Cause", true) }
        return (pri + out.filterNot { it in pri }).take(160).joinToString("\n")
    }

    private fun signalLine(s: String): String? = Regex("\\b(SIG[A-Z]{2,6})\\b").find(s)?.value?.let { sig ->
        val code = Regex("\\b((SEGV|BUS|ILL|FPE|SI|TRAP)_[A-Z_]+)\\b").find(s)?.value
        if (code != null) "$sig $code" else sig
    }

    /** Guess the component involved from the stack / tombstone strings */
    fun componentOf(s: String): String = when {
        s.contains("libmicmask_tailscale") || s.contains("micmask.ts.") || s.contains("LinkTailscale") || s.contains("tailscale", true) -> "Tailscale 插件"
        s.contains("libmicmask_vocoder") || s.contains("NeonVocoder") -> "NEON 声码器"
        s.contains("libQnn") || s.contains("Qnn") -> "QNN NPU"
        s.contains("onnxruntime") -> "ONNX Runtime"
        s.contains("alkove", true) -> "声纹聚焦（Alkove）"
        s.contains("aec3", true) || s.contains("webrtc", true) -> "软件回声消除（AEC3）"
        s.contains("micmask.link.") -> "传音"
        s.contains("micmask.inject.") -> "注入"
        s.contains("micmask.ui2.") || s.contains("androidx.compose") -> "界面"
        else -> "未知"
    }

    fun exitSnapshot(c: Context): String {
        if (Build.VERSION.SDK_INT < 30) return "系统版本未提供退出历史"
        return try {
            val am = c.getSystemService(ActivityManager::class.java) ?: return "系统退出记录不可用"
            val exits = am.getHistoricalProcessExitReasons(c.packageName, 0, 8)
            exits.joinToString("\n") { r ->
                "timeMs=${r.timestamp} process=${r.processName} pid=${r.pid} reason=${r.reason} status=${r.status}"
            }.ifEmpty { "系统未返回本应用的退出记录" }
        } catch (e: RuntimeException) { "读取本应用退出历史失败 ${e.javaClass.simpleName}" }
    }

    private fun exitName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "Java 崩溃"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "原生崩溃"
        ApplicationExitInfo.REASON_ANR -> "无响应（ANR）"
        ApplicationExitInfo.REASON_EXIT_SELF -> "异常退出"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "初始化失败"
        else -> "原因 $r"
    }

    // ------------------------------------------------------------ writing crash reports to disk

    /** Write a crash report (with device info and the tail of the recent log): private directory + Android/data + Download/MicMask (API 29+). Returns the location to show the user */
    fun saveReport(c: Context, kind: String, body: String): List<String> {
        val name = "crash-${tsName.format(Date())}-$kind.txt"
        val text = buildString {
            append("MicMask 崩溃报告\n")
            append("记录时间：").append(now("yyyy-MM-dd HH:mm:ss Z")).append('\n')
            append("版本：").append(verName(c)).append('\n')
            append("设备：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append("ABI：").append(Build.SUPPORTED_ABIS.joinToString(",")).append("\n\n")
            append(body).append('\n')
            append("\n--- 最近日志（尾部）---\n").append(logTail(c, 200)).append('\n')
            tsTail(c)?.let { append("\n--- Tailscale 插件进程 stderr / 日志（尾部）---\n").append(it).append('\n') }
        }
        val where = ArrayList<String>()
        val d = dir(c)
        runCatching { File(d, name).writeText(text); where += "files/crash/$name" }
        d.listFiles()?.filter { it.name.startsWith("crash-") }?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
        runCatching {
            val ext = File(c.getExternalFilesDir(null) ?: throw IllegalStateException("no ext"), "crash").apply { mkdirs() }
            File(ext, name).writeText(text)
            ext.listFiles()?.filter { it.name.startsWith("crash-") }?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
            where += "Android/data/${c.packageName}/files/crash/$name"
        }
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MicMask")
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("insert")
            c.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            where += "下载/MicMask/$name"
        }
        runCatching { write(f(c, "last_report"), (listOf(name) + where).joinToString("\n")) }
        return where
    }

    fun lastReport(c: Context): Pair<String, List<String>>? = read(f(c, "last_report"))?.lines()?.filter { it.isNotBlank() }
        ?.takeIf { it.isNotEmpty() }?.let { it.first() to it.drop(1) }

    private fun logTail(c: Context, lines: Int): String = runCatching {
        val lf = File(c.filesDir, "logs").listFiles()?.filter { it.name.startsWith("micmask-") && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        // The current session file may be freshly created and nearly empty: take the latest two
        lf.take(2).reversed().joinToString("\n") { f -> "## ${f.name}\n" + tail(f, lines) }
    }.getOrDefault("（读不到日志）")

    private fun tsTail(c: Context): String? = listOf("tailscale-stderr.log", "tailscale-plugin.log").mapNotNull { n ->
        File(File(c.filesDir, "logs"), n).takeIf { it.isFile && it.length() > 0 }?.let { "## $n\n" + tail(it, 80) }
    }.joinToString("\n").ifEmpty { null }

    fun tail(f: File, lines: Int): String = runCatching {
        java.io.RandomAccessFile(f, "r").use { raf ->
            val len = raf.length(); val start = maxOf(0L, len - 64 * 1024)
            raf.seek(start); val b = ByteArray((len - start).toInt()); raf.readFully(b)
            String(b, Charsets.UTF_8).lines().takeLast(lines).joinToString("\n")
        }
    }.getOrDefault("")

    fun verName(c: Context): String = runCatching {
        c.packageManager.getPackageInfo(c.packageName, 0).let { "${it.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it)})" }
    }.getOrDefault("?")

    fun versionCode(c: Context): Long = runCatching {
        androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(c.packageManager.getPackageInfo(c.packageName, 0))
    }.getOrDefault(0L)
}
