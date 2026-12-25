package com.taocrypt.micmask

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Logging: logcat (TAG = MicMask) + files (one session file per launch) + in-memory ring buffer (viewed inside the app).
 *
 * - Files: files/logs/micmask-yyyyMMdd-HHmmss.log, 8 MB per file at most, up to 12 kept
 * - Files are written on a separate thread so the real-time chain is never blocked
 * - [exportToDownloads] zips all logs into "Download/MicMask" so they are easy to send to the developer
 */
object L {
    const val TAG = "MicMask"
    private const val MAX_FILE = 8L shl 20
    private const val KEEP_FILES = 12
    private const val RING = 4000

    var enabled: Boolean = true

    /** The shell process has no files directory: logs are handed to the injection service's ring buffer */
    @Volatile var sink: ((Char, String) -> Unit)? = null

    @Volatile private var dir: File? = null
    @Volatile private var file: File? = null
    private val q = LinkedBlockingQueue<String>(20000)
    private val ring = ArrayDeque<Entry>(RING)
    @Volatile private var seq = 0L
    /** +1 on every line written; the viewer uses it to tell whether there are new logs */
    @Volatile var version = 0L; private set

    /** One log entry. cat = category (voice changing / injection / TTS / audio / model / UI / service / system / other) */
    class Entry(val seq: Long, val time: String, val level: Char, val cat: String, val thread: String, val msg: String) {
        fun line() = "$time $level [$thread] {$cat} $msg"
    }

    val CATS = listOf("Voice", "Injection", "TTS", "Audio", "Models", "Screens", "Service", "System", "Other")
    private val catCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun catOf(cls: String): String = catCache.getOrPut(cls) {
        val n = cls.substringAfterLast('.').substringBefore('$')
        when {
            n in setOf("LiveRvc", "VcEngine", "Recorder", "RvcEngine") || n.startsWith("Rvc") -> "Voice"
            n in setOf("MicInjector", "InjectorService", "ShellMain") -> "Injection"
            n.startsWith("Tts") || n == "RefFeatureStore" -> "TTS"
            n in setOf("SoundBoard", "SpeakerSfx", "HeadsetLoopTest", "VoiceSender", "FloatingPlayService") || n.contains("Audio") -> "Audio"
            n.startsWith("Model") -> "Models"
            n == "MainViewModel" || n == "MainActivity" || cls.contains(".ui") -> "Screens"
            n.endsWith("Service") -> "Service"
            n == "L" -> "System"
            else -> "Other"
        }
    }
    private fun callerCat(): String {
        for (f in Throwable().stackTrace) { val c = f.className; if (c != "com.taocrypt.micmask.L" && !c.startsWith("com.taocrypt.micmask.L$") && !c.startsWith("java.") && !c.startsWith("dalvik.")) return catOf(c) }
        return "Other"
    }
    @Volatile private var dropped = 0L
    private val tsFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }

    @Synchronized
    fun init(ctx: Context) {
        if (dir != null) return
        val d = File(ctx.applicationContext.filesDir, "logs").apply { mkdirs() }
        dir = d
        d.listFiles()?.filter { it.name.endsWith(".log") }?.sortedByDescending { it.lastModified() }
            ?.drop(KEEP_FILES - 1)?.forEach { it.delete() }
        newFile()
        Thread({ writerLoop() }, "micmask-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
        i(header(ctx))
        // Crash: write to the file synchronously, then hand back to the system
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, ex ->
            runCatching {
                e("crash [${th.name}]", ex)
                file?.let { f -> FileWriter(f, true).use { w -> while (true) { val l = q.poll() ?: break; w.write(l); w.write("\n") } } }
            }
            prev?.uncaughtException(th, ex)
        }
        // Foreground/background switches, page creation and destruction
        (ctx.applicationContext as? android.app.Application)?.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            var started = 0
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) { sys('I', "screen created ${a.javaClass.simpleName}") }
            override fun onActivityStarted(a: android.app.Activity) { AppFg.fg = true; if (started++ == 0) sys('I', "app back in the foreground") }
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) { if (--started <= 0) { started = 0; AppFg.fg = false; sys('I', "app went to the background") } }
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) { sys('I', "screen closed ${a.javaClass.simpleName}") }
        })
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            // phone15: also record importance (foreground / foreground service / background... when killed), pss/rss, process name, status, to help tell who killed it (system power saving, vendor cleanup, low memory)
            val exits = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            // An app process that ended without a crash can leave a "compiling for the NPU" mark behind: that isn't a crash of the NPU
            runCatching {
                val crash = setOf(android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, android.app.ApplicationExitInfo.REASON_ANR)
                val pids = exits.filter { it.reason !in crash }.map { it.pid }.toSet()
                MtkVocoder.clearStaleMarks(listOfNotNull(java.io.File(ctx.filesDir, "models"), ctx.getExternalFilesDir(null)?.let { java.io.File(it, "models") }), pids, "normal end (closed by the user / reclaimed by the system)")
            }
            exits.forEach { r ->
                if (r.timestamp > System.currentTimeMillis() - 3 * 86400_000L)
                    sys(if (r.reason == android.app.ApplicationExitInfo.REASON_CRASH || r.reason == android.app.ApplicationExitInfo.REASON_ANR ||
                            r.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE) 'W' else 'I',
                        "last exit: ${exitName(r.reason)} ${SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(r.timestamp))} ${r.description ?: ""}" +
                            " | reason=${r.reason} process=${r.processName} pid=${r.pid} state then=${importanceName(r.importance)}(${r.importance})" +
                            " pss=${r.pss / 1024}MB rss=${r.rss / 1024}MB status=${r.status}")
            }
        }
    }

    /**
     * One line for a service recreated by the system in the background (floating window and so on) without a new session: written as usual if init was called; otherwise appended to the end of the newest session log,
     * or only to logcat if there is no log file at all. Creates no file and rotates nothing, so that a recreation doesn't push out one of the kept logs (round5).
     */
    fun note(ctx: Context, msg: String) {
        if (!enabled) return
        if (dir != null) { i(msg); return }
        Log.i(TAG, msg)
        runCatching {
            val d = File(ctx.applicationContext.filesDir, "logs")
            val f = d.listFiles()?.filter { it.name.endsWith(".log") }?.maxByOrNull { it.lastModified() } ?: return
            if (f.length() > MAX_FILE) return
            FileWriter(f, true).use { w -> w.write("${tsFmt.get()!!.format(Date())} I [${Thread.currentThread().name}] {System} $msg (pid ${Process.myPid()})\n") }
        }
    }

    private fun importanceName(i: Int) = when {
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "foreground"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "foreground service"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "perceptible"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "background service"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "cached in the background"
        else -> "ended"
    }

    private fun exitName(r: Int) = when (r) {
        android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        android.app.ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "killed, out of memory"
        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the user"
        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "left on its own"
        android.app.ApplicationExitInfo.REASON_SIGNALED -> "ended by a system signal"
        android.app.ApplicationExitInfo.REASON_OTHER -> "Other"
        android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission changed"
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "used too many resources"
        android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "a process it depends on died"
        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failed"
        11 -> "killed while frozen (FREEZER)"
        13 -> "package state changed"
        14 -> "package updated"
        else -> "reason $r"
    }

    private fun newFile() {
        val d = dir ?: return
        file = File(d, "micmask-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".log")
    }

    private fun header(ctx: Context): String {
        val pi = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        val ort = runCatching { ai.onnxruntime.OrtEnvironment.getEnvironment().version }.getOrDefault("?")
        return "===== session start ===== app=${pi?.versionName}(${pi?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) }}) " +
            "device=${Build.MANUFACTURER} ${Build.MODEL} soc=$soc cores=${Runtime.getRuntime().availableProcessors()} " +
            "android=${Build.VERSION.RELEASE}(api ${Build.VERSION.SDK_INT}) abi=${Build.SUPPORTED_ABIS.joinToString(",")} " +
            "ram=${Runtime.getRuntime().maxMemory() shr 20}MB ort=$ort pid=${Process.myPid()}"
    }

    private fun writerLoop() {
        var w: FileWriter? = null
        var cur: File? = null
        while (true) {
            val first = try { q.take() } catch (_: InterruptedException) { return }
            try {
                val f = file ?: continue
                if (f.exists() && f.length() > MAX_FILE) { newFile() }
                if (cur != file) { runCatching { w?.close() }; cur = file; w = FileWriter(cur, true) }
                w!!.write(first); w!!.write("\n")
                var n = 0
                while (n < 500) { val s = q.poll() ?: break; w!!.write(s); w!!.write("\n"); n++ }
                if (dropped > 0) { w!!.write("[log] queue full, $dropped lines dropped\n"); dropped = 0 }
                w!!.flush()
            } catch (t: Throwable) {
                Log.e(TAG, "log write", t)
            }
        }
    }

    private fun put(level: Char, msg: String, t: Throwable? = null, cat: String = callerCat(),
                    time: String = tsFmt.get()!!.format(Date()), thread: String = Thread.currentThread().name) {
        val full = if (t != null) msg + "\n" + Log.getStackTraceString(t) else msg
        val en = synchronized(ring) {
            if (ring.size >= RING) ring.removeFirst()
            Entry(++seq, time, level, cat, thread, full).also { ring.addLast(it); version++ }
        }
        if (dir != null && !q.offer(en.line())) dropped++
    }

    private fun sys(level: Char, msg: String) { if (enabled) { Log.i(TAG, msg); put(level, msg, cat = "System") } }

    /** A whole line moved over from the injection service (shell process): "MM-dd HH:mm:ss.SSS X [shell/thread] content" */
    fun shell(line: String) {
        if (!enabled) return
        val m = Regex("^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3}) (\\w) \\[([^\\]]*)\\] ([\\s\\S]*)$").find(line)
        if (m == null) { put('M', line, cat = "Injection"); return }
        val (tm, lv, th, msg) = m.destructured
        val cat = when {
            msg.contains("rvc", true) || msg.contains("inference", true) || msg.contains("engine", true) -> "Voice"
            else -> "Injection"
        }
        put(lv.firstOrNull() ?: 'I', msg, cat = cat, time = tm, thread = th)
    }

    private fun out(level: Char, msg: String, t: Throwable? = null): Boolean {
        val s = sink ?: return false
        s(level, if (t != null) msg + "\n" + Log.getStackTraceString(t) else msg); return true
    }
    fun d(msg: String) { if (enabled && !out('D', msg)) { Log.d(TAG, msg); put('D', msg) } }
    fun i(msg: String) { if (enabled && !out('I', msg)) { Log.i(TAG, msg); put('I', msg) } }
    fun w(msg: String) { if (enabled && !out('W', msg)) { Log.w(TAG, msg); put('W', msg) } }
    fun e(msg: String, t: Throwable? = null) { if (enabled && !out('E', msg, t)) { Log.e(TAG, msg, t); put('E', msg, t) } }

    /** Only goes to the file / ring buffer, not logcat (for high-frequency metrics) */
    fun m(msg: String) { if (enabled && !out('M', msg)) put('M', msg) }

    fun recent(n: Int = 300): List<String> = synchronized(ring) { ring.toList().takeLast(n).map { it.line() } }
    fun entries(): List<Entry> = synchronized(ring) { ring.toList() }
    /** Only clears the buffer used for in-app viewing; files are untouched */
    fun clearView() = synchronized(ring) { ring.clear(); version++ }

    /** Privacy wipe: switch to a fresh file, delete every other log and the in-app view. Returns files deleted */
    @Synchronized fun wipe(): Int {
        val d = dir ?: return 0
        // the writer thread moves to the new file on its next line; the name's seconds alone could equal the current file's
        val f = File(d, "micmask-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-w${System.nanoTime() % 100000}.log")
        file = f
        clearView()
        return deleteContents(d, keep = f)
    }

    /** Write the log files + this process's logcat into one zip stream (shared by export and feedback) */
    private fun writeZip(os: java.io.OutputStream, files: List<File>, logcatLines: Int, tailBytes: Long = 0L, report: String? = null,
                         extra: List<Pair<String, File>> = emptyList()) {
        ZipOutputStream(os).use { z ->
            // Title / problem description filled in by the user (dialog before export), placed first in the package
            if (report != null) {
                z.putNextEntry(ZipEntry("report.txt"))
                z.write(report.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            // 2.1.4: module boot diagnostics (module-diag/…)
            for ((name, f) in extra) runCatching {
                z.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            for (f in files) {
                z.putNextEntry(ZipEntry(f.name))
                f.inputStream().use { ins ->
                    // tailBytes>0: keep only the end of the file (last resort when the feedback attachment exceeds the limit)
                    if (tailBytes > 0 && f.length() > tailBytes) ins.skip(f.length() - tailBytes)
                    ins.copyTo(z)
                }
                z.closeEntry()
            }
            // Also attach this process's system logcat (including native crashes and system audio errors)
            if (logcatLines > 0) runCatching {
                z.putNextEntry(ZipEntry("logcat.txt"))
                z.write(collectLogcat(logcatLines).toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            // With Shizuku / root, add the state of the system's audio (recording sessions, injection rules, input threads, screen recorders) to find out why another app's recording hangs
            if (logcatLines > 0) runCatching {
                val st = collectAudioState(if (logcatLines >= 20000) 300_000 else 60_000)
                if (st.isNotEmpty()) {
                    z.putNextEntry(ZipEntry("audio-state.txt"))
                    z.write(st.toByteArray(Charsets.UTF_8))
                    z.closeEntry()
                }
            }
        }
    }

    /**
     * phone15: logcat.txt was often 0 lines (observed on vivo and other models). Inferred cause: a normal app can only read logs of its own uid, and some vendors disable the log buffer by default
     * (on vivo, dial *#*#112#*#* to turn on the "log switch"); previously stderr was mixed into the output, so an empty result gave no hint why.
     * round11 (rec3 triage P2): previously the shell-identity capture only ran when this process's log was empty, so recorder crashes, the module and Bluetooth problems were invisible. Now:
     *  1. This process: `logcat -d --pid=this process`; if empty, read without --pid what this uid can see;
     *  2. With Shizuku / root (the injection service's setup), **always** append a system logcat (main/system/crash), keeping only: this app, crashes (FATAL / DEBUG / tombstone),
     *     MicMaskZyg (module), audio (AudioFlinger / AudioPolicy / AudioRecord / AudioService / AudioDeviceBroker…), Bluetooth (BtHelper / SCO / HFP / LE Audio),
     *     ActivityManager / lmkd, and the package names in the in-process audio supply whitelist;
     *  3. If none of that is available, write down the reason and the relevant system properties instead of leaving an empty file.
     */
    private fun collectLogcat(lines: Int): String {
        val sb = StringBuilder()
        fun run(vararg cmd: String): Triple<Int, String, String> = runCatching {
            val p = ProcessBuilder(*cmd).start()
            val err = StringBuilder()
            val et = Thread { runCatching { err.append(p.errorStream.bufferedReader().readText()) } }.apply { start() }
            val out = p.inputStream.bufferedReader().readText()
            val done = p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)
            et.join(1000)
            if (!done) p.destroy()
            Triple(if (done) p.exitValue() else -1, out, err.toString().trim())
        }.getOrElse { Triple(-2, "", "${it.javaClass.simpleName}: ${it.message}") }
        val pid = Process.myPid()
        var own = false
        val a = run("logcat", "-d", "-v", "threadtime", "-t", "$lines", "--pid=$pid")
        if (a.second.isNotBlank()) { sb.append("# this process (logcat --pid=$pid):\n").append(a.second); own = true }
        else {
            sb.append("# logcat --pid=$pid is empty: exit=${a.first} stderr=${a.third.ifEmpty { "(none)" }}\n")
            val b = run("logcat", "-d", "-v", "threadtime", "-t", "$lines")
            if (b.second.isNotBlank()) { sb.append("# now without --pid (logs this app can see):\n").append(b.second); own = true }
            else sb.append("# logcat (without --pid) is empty too: exit=${b.first} stderr=${b.third.ifEmpty { "(none)" }}\n")
        }
        if (!sb.endsWith("\n")) sb.append('\n')
        val inj = com.taocrypt.micmask.inject.MicInjector
        val canShell = runCatching { inj.shizukuRunning() }.getOrDefault(false)
        val sh = if (!canShell) "ERR no Shizuku / root" else runCatching {
            val pkg = BuildConfig.APPLICATION_ID
            val keys = mutableListOf(" $pid ", pkg.replace(".", "\\."), "MicMask", "FATAL", "AndroidRuntime", " DEBUG ", "[Tt]ombstone", "crash_dump", "libc ",
                "AudioFlinger", "AudioPolicy", "AudioRecord", "AudioService", "AudioDeviceBroker", "AudioSystem", "APM_", "audio_hw", "BtHelper", "[Bb]luetooth.*([Ss]co|SCO|[Hh]fp|HFP|[Hh]eadset|LeAudio|LE_AUDIO)",
                "ActivityManager", "lmkd", "LowMemoryKiller", "ApplicationExitInfo",
                // Screen recorder that hangs after "record sound" and leaves no file: screen recording / video / encoder and muxer chain
                "MediaRecorder", "StagefrightRecorder", "AudioSource", "MPEG4Writer", "MediaMuxer", "MediaCodec", "CCodec", "Codec2", "ACodec",
                "[Ss]creen[Rr]ecord", "[Ss]mart[Ss]hot", "RecordService", "MediaProjection", "AudioPlaybackCapture", "RemoteSubmix", "r_submix")
            // Same: every line of the audio and codec services and of screen recorders (matched by the PID column; any process with record / screen / smartshot in its name)
            runCatching {
                inj.shellCmd("ps -A -o PID,NAME 2>/dev/null | grep -iE 'audioserver|media\\.(codec|swcodec)|mediaserver|record|screen|smartshot' | grep -v micmask")
                    .lineSequence().mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() }.distinct().take(20)
                    .forEach { keys += " $it " }
            }
            // Package names in the in-process audio supply whitelist (keep only legal package-name characters; escape dots)
            com.taocrypt.micmask.inject.TargetSpec.pkgs(inj.zygTargets).filter { t -> t.isNotEmpty() && t.all { it.isLetterOrDigit() || it == '.' || it == '_' } }.take(30).forEach { keys += it.replace(".", "\\.") }
            val pat = keys.joinToString("|")
            inj.shellCmd("logcat -d -b main -b system -b crash -v threadtime -t 30000 | grep -E '$pat' | tail -n 4000")
        }.getOrElse { "ERR ${it.message}" }
        if (sh.isNotBlank() && !sh.startsWith("ERR")) {
            sb.append("\n# system logcat (read as shell through Shizuku/root, filtered: this app, crashes, MicMaskZyg, audio, Bluetooth, ActivityManager/lmkd, allowlisted package names):\n").append(sh).append('\n')
            return sb.toString()
        }
        sb.append("# system logcat not included: ${sh.take(200).ifEmpty { "(no output)" }}\n")
        if (own) return sb.toString()
        val props = listOf("persist.sys.log.ctrl", "persist.log.tag", "log.tag", "persist.logd.size", "ro.logd.kernel", "persist.vivo.log.enable", "sys.vivo.log", "ro.vivo.product.release.name")
            .joinToString(" ") { k -> "$k=${run("getprop", k).second.trim().ifEmpty { "-" }}" }
        sb.append("# probably: the system keeps no logs for this app (some phone makers turn logs off by default; on vivo/iQOO, dial *#*#112#*#*, turn the log switch on, reproduce the problem and export again). Related properties: $props\n")
        return sb.toString()
    }

    /**
     * Snapshot of the system's audio state (only with Shizuku / root, otherwise "" and not in the zip). Run as shell:
     *  - dumpsys media.audio_policy (recording clients, AudioPolicy injection rules / mixes, inputs), dumpsys media.audio_flinger (input threads and clients)
     *  - the recording parts of dumpsys audio, screen recorder / codec processes (ps), screen recorders' foreground services (only those packages)
     * At most [cap] bytes each; Bluetooth / device MAC addresses masked except for the last two parts. Taken at export, so an export during the hang shows who still holds the recording.
     */
    private fun collectAudioState(cap: Int): String {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!runCatching { inj.shizukuRunning() }.getOrDefault(false)) return ""
        val mac = Regex("(?i)\\b([0-9a-f]{2}[:-]){3}([0-9a-f]{2})[:-]([0-9a-f]{2}[:-][0-9a-f]{2})\\b")
        fun sec(title: String, cmd: String): String {
            val out = runCatching { inj.shellCmd(cmd) }.getOrElse { "ERR ${it.message}" }.replace(mac, "XX:XX:XX:XX:\$3")
            val body = if (out.length > cap) out.take(cap) + "\n… (cut, ${out.length} characters originally)" else out
            return "===== $title =====\n# $cmd\n${body.ifBlank { "(no output)" }}\n\n"
        }
        val sb = StringBuilder()
        sb.append("# State of the system's audio (read as shell through Shizuku/root, at export ")
            .append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())).append(")\n\n")
        sb.append(sec("screen recorder / audio / codec processes", "ps -A -o PID,PPID,UID,S,NAME 2>/dev/null | grep -iE 'audioserver|media\\.(codec|swcodec)|mediaserver|record|screen|smartshot|micmask'"))
        sb.append(sec("screen recorders' foreground services", "dumpsys activity services 2>/dev/null | grep -iE -A4 'ServiceRecord.*(record|screen|smartshot)' | head -n 120"))
        sb.append(sec("dumpsys audio (recording)", "dumpsys audio 2>/dev/null | grep -iE -B1 -A12 'record|capture' | head -n 400"))
        sb.append(sec("dumpsys media.audio_policy", "dumpsys media.audio_policy 2>/dev/null"))
        sb.append(sec("dumpsys media.audio_flinger", "dumpsys media.audio_flinger 2>/dev/null"))
        return sb.toString()
    }

    private fun flushQueue() {
        val t0 = System.currentTimeMillis()
        while (q.isNotEmpty() && System.currentTimeMillis() - t0 < 2000) Thread.sleep(20)
    }


    /**
     * 2.1.4: module boot diagnostics are exported with the logs.
     *  - The summary and log bundle that the module's diag-export.sh hands to the app's DE private directory files/module-diag/ (RESCUE.txt, state.txt, boots.txt, last-boots.tgz,
     *    incident-latest.tgz, exported_at), no root needed; with [small]=true only the text summaries are included (feedback attachments have a size limit)
     *  - With [full]=true and that directory present (module 2.1.4 or later installed), also pull the full diagnostics from /data/adb/micmask/diag via su (including the boot logs KernelSU / APatch provide)
     *    -> module-diag/full-diag.tgz (<= 16 MB); without root or if the grant is refused only the items above are included
     */
    private fun moduleDiag(ctx: Context, full: Boolean, small: Boolean = false): List<Pair<String, File>> {
      val de = runCatching { com.taocrypt.micmask.inject.ModuleRescue.deDir(ctx) }.getOrNull()
      if (de == null || !de.isDirectory) return emptyList()
      return runCatching {
        val list = de.listFiles()?.filter { it.isFile && (!small || !it.name.endsWith(".tgz")) }?.sortedBy { it.name }
            ?.map { "module-diag/${it.name}" to it }?.toMutableList() ?: mutableListOf()
        if (full) {
            val f = File(ctx.cacheDir, "module-full-diag.tgz").apply { delete() }
            val got = com.taocrypt.micmask.inject.ModuleRescue.pullFull(f)
            if (got != null) list += "module-diag/full-diag.tgz" to got
            i("module diagnosis: DE folder ${list.size - (if (got != null) 1 else 0)} files; full diagnosis (su) ${if (got != null) "${got.length() / 1024}KB" else "not available (no root or not allowed)"}")
        }
        list
      }.getOrDefault(emptyList())
    }

    /**
     * Feedback attachment: generate the log zip into cache/feedback/, guaranteed not to exceed [maxBytes].
     * If it is too big, drop from the oldest log first; if even the newest one alone is still too big, keep only its tail.
     */
    fun zipForFeedback(ctx: Context, maxBytes: Long): File {
        val d = dir ?: throw IllegalStateException("the log isn't initialized")
        flushQueue()
        val out = File(ctx.cacheDir, "feedback").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            .let { File(it, "micmask-logs-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip") }
        val all = d.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
        var n = all.size
        var logcat = 20000
        val md = moduleDiag(ctx, full = false, small = true)
        while (true) {
            out.outputStream().use { writeZip(it, all.take(n).reversed(), logcat, extra = md) }
            if (out.length() <= maxBytes) break
            when {
                logcat > 2000 -> logcat = 2000
                n > 1 -> n--
                else -> {
                    var tail = 4L shl 20
                    while (true) {
                        out.outputStream().use { writeZip(it, all.take(1), 0, tail) }
                        if (out.length() <= maxBytes || tail < (64L shl 10)) break
                        tail /= 2
                    }
                    break
                }
            }
        }
        i("feedback log: ${out.name} ${out.length() / 1024}KB (${minOf(n, all.size)}/${all.size} log files)")
        return out
    }

    /** Export file name cleanup: remove characters illegal in file systems and control characters, squeeze whitespace, limit length; returns null if empty after cleaning (the caller uses the default timestamp name) */
    fun safeExportName(title: String): String? = LogExportCheck.safeExportName(title)

    /**
     * Export and share (Settings > Logs > Export): the user first fills in "Title" and "The specific problem you ran into", and optionally the "QQ" number.
     * The cleaned title becomes the zip file name (empty uses micmask-logs-time); both are written to report.txt in the package, and a marker line is appended to the end of the current log,
     * then a copy is saved to "Download/MicMask" as before. Returns the zip under cache/logshare/ (shared via FileProvider) and the path in the download directory (null on failure).
     */
    fun exportForShare(ctx: Context, title: String, problem: String, quick: Boolean = false, qq: String = "", kind: String = ""): Pair<File, String?> {
        val d = dir ?: throw IllegalStateException("the log isn't initialized")
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val base = LogExportCheck.exportBaseName(title, kind, ts)
        val name = "$base.zip"
        val t = title.trim(); val pb = problem.trim(); val q = qq.trim()
        // callfail: first import the crash / abnormal-exit records the injection process left in the shell directory into the log (skipped if Shizuku / Root is unavailable)
        runCatching { com.taocrypt.micmask.inject.MicInjector.importGuardLog(ctx.applicationContext) }
        // The marker line goes into the current log (at the end), so it is easy to find the moment the user described the problem in a long log
        // quick = quick export (skips the form); both the marker line and report.txt say so, so the developer knows there is no user description
        val none = if (quick) "(quick export, not filled in)" else "(not filled in)"
        // latency-help: attach the latest latency self-check and the foreground / background latency statistics
        val lat = runCatching { LatencyProbe.exportText() }.getOrDefault("")
        if (lat.isNotEmpty()) i(lat.replace('\n', ' '))
        i("===== log exported by the user: title=${t.ifEmpty { none }} problem=${pb.replace('\n', ' ').take(200).ifEmpty { none }}${if (q.isNotEmpty()) " QQ=$q" else ""}${if (kind.isNotEmpty()) " type=$kind" else ""} =====")
        flushQueue()
        val report = buildString {
            append("MicMask log export\n")
            append("Time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())).append('\n')
            append("Version: ").append(runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { "${it.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it)})" } }.getOrDefault("?")).append('\n')
            append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append("\nTitle: ").append(t.ifEmpty { none }).append('\n')
            append("\nProblem:\n").append(pb.ifEmpty { none }).append('\n')
            if (q.isNotEmpty()) append("\nQQ: ").append(q).append('\n')
            if (kind.isNotEmpty()) append("\nType of problem: ").append(kind).append('\n')
            if (lat.isNotEmpty()) append("\n").append(lat).append('\n')
        }
        val files = d.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: emptyList()
        val outDir = File(ctx.cacheDir, "logshare").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(outDir, name)
        val md = moduleDiag(ctx, full = true)
        out.outputStream().use { writeZip(it, files, 20000, report = report, extra = md) }
        val saved = runCatching {
            // round5 lint NewApi: MediaStore.Downloads is API 29; on Android 8 / 9 only share, don't save to the Downloads folder
            if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Android 9 and older can't save to the download folder directly")
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MicMask")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("无法在下载目录创建文件")
            ctx.contentResolver.openOutputStream(uri)!!.use { os -> out.inputStream().use { it.copyTo(os) } }
            "下载/MicMask/$name"
        }.onFailure { w("log export: saving to the download folder failed (${it.message}), sharing only") }.getOrNull()
        i("log exported: $name (${files.size} files, ${out.length() / 1024}KB)")
        return out to saved
    }

    /** Zip all logs into "Download/MicMask/micmask-logs-time.zip" and return the path shown to the user */
    fun exportToDownloads(ctx: Context): String {
        val d = dir ?: throw IllegalStateException("the log isn't initialized")
        runCatching { LatencyProbe.exportText() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { i(it.replace('\n', ' ')) }
        // Wait for the writer thread to drain the queue
        flushQueue()
        val name = "micmask-logs-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip"
        val files = d.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: emptyList()
        // round5 lint NewApi: MediaStore.Downloads is API 29
        if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Android 9 and older can't save to the download folder directly, use Share log instead")
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MicMask")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw IllegalStateException("无法在下载目录创建文件")
        val md = moduleDiag(ctx, full = true)
        ctx.contentResolver.openOutputStream(uri)!!.use { os -> writeZip(os, files, 20000, extra = md) }
        i("log exported: $name (${files.size} files)")
        return "下载/MicMask/$name"
    }
}
