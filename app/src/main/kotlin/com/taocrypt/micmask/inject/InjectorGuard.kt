package com.taocrypt.micmask.inject

import android.os.Process
import java.io.File

/**
 * Singleton and cleanup record for the injection process (shell / root identity, Shizuku user service or auto-started ShellMain) (2.1.1 exitstuck).
 *
 * Background: the injection process is not an app process, so vivo "one-tap clean" / force-stopping the app does not end it. Previously it relied only on "app dies -> System.exit",
 * and once the exit got stuck (or the app started a new injection process without ending the old one), the old process kept holding the AudioPolicy injection and the user could only reboot the phone.
 *
 * This only does the part independent of any specific service:
 *  - [acquire]: keep only one injection process at a time, "newest wins" -- on finding an older injection process, first write a stop request (stop.<pid>, whose watchdog
 *    unregisters the policy, restores, and kills itself within 1 s), then SIGKILL on timeout; on finding one newer than itself, yield. Also holds a lock name via an abstract socket, for troubleshooting.
 *  - [stopRequested]: the stop request files the watchdog polls (written by the app via Shizuku / su, or by a new injection process).
 *  - [record]: appends cleanup records to [LOG]; the app imports its own log the next time it connects / starts (the app may already be gone, so it can only go to a file).
 */
object InjectorGuard {
    const val DIR = "/data/local/tmp/micmask-models"
    const val LOG = "$DIR/injector-cleanup.log"
    /** Stop request: DIR/stop.<pid> (stops only that process) or DIR/stop.all (modification time later than the process start -> stop) */
    const val STOP_PREFIX = "stop."
    const val LOCK_NAME = "com.taocrypt.micmask.injector.lock"

    @Volatile private var lock: android.net.LocalServerSocket? = null
    val startWallMs = System.currentTimeMillis()

    private val fmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)

    /** Append one cleanup record line (with time and this process's pid); when the file exceeds 64 KB keep only the second half */
    fun record(line: String) {
        runCatching {
            val f = File(LOG)
            f.parentFile?.mkdirs()
            if (f.length() > 64 * 1024) runCatching { val t = f.readText(); f.writeText(t.substring(t.length / 2)) }
            f.appendText(synchronized(fmt) { fmt.format(java.util.Date()) } + " [pid ${Process.myPid()} uid ${Process.myUid()}] " + line + "\n")
        }
    }

    /** All processes in /proc named <pkg>:injector (excluding itself) */
    fun scan(pkg: String): List<Int> {
        val me = Process.myPid()
        val name = "$pkg:injector"
        return (File("/proc").list() ?: emptyArray()).mapNotNull { it.toIntOrNull() }.filter { it != me }.filter { pid ->
            runCatching { File("/proc/$pid/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8) == name }.getOrDefault(false)
        }
    }

    /** Column 22 of /proc/<pid>/stat: process start time (clock ticks since boot), used for comparing age; -1 if unreadable */
    fun startTicks(pid: Int): Long = runCatching {
        val s = File("/proc/$pid/stat").readText()
        s.substring(s.lastIndexOf(')') + 2).split(' ')[19].toLong()
    }.getOrDefault(-1L)

    fun alive(pid: Int) = File("/proc/$pid").exists()

    /**
     * Singleton: returns true = this process continues as the injection process; false = a newer injection process exists and this process should exit.
     * [log] writes the service log (carried away via TX_LOG_DUMP after the app connects). Takes about 4 s at most.
     */
    fun acquire(pkg: String, log: (Char, String) -> Unit): Boolean {
        val me = Process.myPid()
        val myStart = startTicks(me)
        val deadline = System.currentTimeMillis() + 4000
        var killedAny = false
        while (true) {
            val others = scan(pkg)
            val newer = others.filter { val t = startTicks(it); t > myStart || (t == myStart && it > me) }
            if (newer.isNotEmpty()) {
                log('W', "injector singleton: a newer injection process exists $newer, this process (pid=$me) yields and exits")
                record("single instance: a newer injection process $newer is already there, this one leaves")
                return false
            }
            if (others.isNotEmpty()) {
                killedAny = true
                log('W', "injector singleton: found old injection process $others, sending a stop request first (it exits by itself after unregistering the injection and restoring)")
                for (p in others) runCatching { File(DIR, STOP_PREFIX + p).apply { parentFile?.mkdirs() }.writeText("singleton $me\n") }
                val t0 = System.currentTimeMillis()
                while (System.currentTimeMillis() - t0 < 2000 && others.any { alive(it) }) Thread.sleep(100)
                for (p in others) {
                    if (!alive(p)) {
                        log('I', "injector singleton: old injection process pid=$p exited by itself (${System.currentTimeMillis() - t0}ms)")
                        record("single instance: old injection process pid=$p left after the stop request")
                    } else {
                        val r = runCatching { android.system.Os.kill(p, android.system.OsConstants.SIGKILL); "sent" }.getOrElse { "失败：${it.message}" }
                        log('W', "injector singleton: old injection process pid=$p did not exit within 2 s, SIGKILL $r")
                        record("single instance: old injection process pid=$p did not answer the stop request, SIGKILL $r")
                    }
                    runCatching { File(DIR, STOP_PREFIX + p).delete() }
                }
                Thread.sleep(150)
            }
            if (lock == null) lock = runCatching { android.net.LocalServerSocket(LOCK_NAME) }.getOrNull()
            if (lock != null && scan(pkg).isEmpty()) break
            if (System.currentTimeMillis() > deadline) {
                log('W', "injector singleton: could not get the lock within 4 s / other injection processes remain ${scan(pkg)} (identity may differ so they cannot be killed), continuing startup")
                record("single instance: could not become the only one within 4 s (left: ${scan(pkg)}), starting anyway")
                break
            }
            Thread.sleep(200)
        }
        if (killedAny) log('I', "injector singleton: this process pid=$me now exclusive")
        return true
    }

    /** Watchdog poll: if there is a stop request aimed at this process or at all injection processes -> return a description of the source and delete the request file */
    fun stopRequested(): String? {
        val me = Process.myPid()
        val mine = File(DIR, STOP_PREFIX + me)
        if (mine.exists()) {
            val who = runCatching { mine.readText().trim() }.getOrDefault("").ifEmpty { "App" }
            runCatching { mine.delete() }
            return "stop request ($who)"
        }
        val all = File(DIR, STOP_PREFIX + "all")
        if (all.exists() && all.lastModified() >= startWallMs) return "request to stop all injection processes"
        return null
    }

    // ------------------------------------------------------------ callfail diagnostics: leave clues after the injection process crashes / is killed

    /** Start registration: DIR/inj.<pid>.start (content = start wall clock ms). Deleted on self-cleanup exit; if the next start finds "registered but process gone" = the last run ended abnormally */
    private fun startMark(pid: Int) = File(DIR, "inj.$pid.start")
    /** This process's stdout/stderr (including output the native library writes directly to fd 2) landing file */
    fun stdioFile(pid: Int) = File(DIR, "stdio.$pid.log")
    /** Crash / abnormal-end record (uncaught Java exception + the shell-side logcat snippet of the last process), imported and then deleted when the app connects / starts / exports logs */
    fun crashFile(pid: Int) = File(DIR, "crash-$pid.txt")

    fun markStart() { runCatching { File(DIR).mkdirs(); startMark(Process.myPid()).writeText("$startWallMs\n") } }
    /** Normal self-cleanup exit: delete the registration and stdio (no anomaly, nothing to keep) */
    fun markCleanExit() { runCatching { startMark(Process.myPid()).delete() }; runCatching { stdioFile(Process.myPid()).delete() } }

    /** Redirect fd 1/2 to [stdioFile] (untouched if already a regular file, e.g. ROOT autostart already wrote shellmain.log); returns a description (for the log) */
    fun redirectStdio(): String = runCatching {
        val cur = runCatching { android.system.Os.readlink("/proc/self/fd/2") }.getOrDefault("?")
        if (cur.startsWith("/data/")) return "kept $cur"
        val f = stdioFile(Process.myPid()); f.parentFile?.mkdirs()
        val fd = android.system.Os.open(f.path, android.system.OsConstants.O_WRONLY or android.system.OsConstants.O_CREAT or android.system.OsConstants.O_APPEND, "644".toInt(8))
        android.system.Os.dup2(fd, 1); android.system.Os.dup2(fd, 2); android.system.Os.close(fd)
        System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true))
        System.setErr(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), true))
        "was $cur → ${f.path}"
    }.getOrElse { "failed: ${it.javaClass.simpleName} ${it.message}" }

    /** Uncaught Java exception: append to [crashFile] (the process is about to die, the app imports it later) */
    fun writeJavaCrash(thread: String, stack: String) {
        runCatching {
            crashFile(Process.myPid()).appendText(synchronized(fmt) { fmt.format(java.util.Date()) } +
                " injection process pid=${Process.myPid()} uid=${Process.myUid()} uncaught exception (thread $thread):\n$stack\n")
        }
    }

    /**
     * Shell command to grab the logcat related to an injection process (the injection process runs as uid 2000 / the app can run it via Shizuku or su; shell has READ_LOGS).
     * Takes the main/system/crash/events buffers after [sinceWallMs], filtering by pid or keywords: tombstone (DEBUG / crash_dump), libc Fatal,
     * AndroidRuntime FATAL, lmkd kills, avc denied in the shell domain, Shizuku user service, kill signals. When [pid] <= 0, filter by keywords only.
     */
    fun crashLogCmd(pid: Int, sinceWallMs: Long, maxLines: Int = 300): String {
        val t = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date(sinceWallMs))
        val byPid = if (pid > 0) "(^|[^0-9.:])$pid([^0-9]|\$)|" else ""
        val re = byPid + "crash_dump|tombstone|DEBUG +:|libc +:.*(Fatal|abort|FORTIFY)|AndroidRuntime|FATAL EXCEPTION|lowmemorykiller|lmkd|killinfo|" +
            "avc: +denied.*u:r:(shell|su|magisk)|ShizukuServer|UserService|micmask:injector|SIGKILL|SIGSEGV|SIGABRT|SIGBUS"
        return "logcat -d -b main,system,crash,events -v threadtime -T '$t' 2>&1 | grep -E '$re' | tail -n $maxLines"
    }

    private fun exec(cmd: String, timeoutMs: Long = 6000): String = runCatching {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val out = StringBuilder()
        val r = Thread { runCatching { p.inputStream.bufferedReader().use { br -> br.forEachLine { if (out.length < 96 * 1024) out.append(it).append('\n') } } } }
        r.start(); r.join(timeoutMs)
        if (r.isAlive) { p.destroy(); out.append("(timeout ${timeoutMs}ms, cut off)\n") }
        out.toString().trimEnd()
    }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message}" }

    /**
     * At injection process start (background thread): find the previous injection process that ended without self-cleanup (crash / kill -9 by the system or user / killed by Shizuku),
     * write its shell-side logcat and the tail of stdout/stderr into [crashFile], so the app imports it into its own log when it connects. Returns the pid found.
     */
    fun capturePrevious(log: (Char, String) -> Unit): List<Int> {
        val me = Process.myPid()
        val found = ArrayList<Int>()
        val files = File(DIR).listFiles() ?: return found
        for (f in files) {
            val m = Regex("inj\\.(\\d+)\\.start").matchEntire(f.name) ?: continue
            val pid = m.groupValues[1].toInt()
            if (pid == me || alive(pid)) continue
            val started = runCatching { f.readText().trim().toLong() }.getOrDefault(f.lastModified())
            val lc = exec(crashLogCmd(pid, started - 1000))
            val so = stdioFile(pid).takeIf { it.exists() }?.let { s -> runCatching { s.readLines().takeLast(80).joinToString("\n") }.getOrDefault("") }.orEmpty()
            val n = lc.lines().count { it.isNotBlank() }
            runCatching {
                crashFile(pid).appendText(buildString {
                    append(synchronized(fmt) { fmt.format(java.util.Date()) }).append(" last injection process pid=").append(pid)
                    append(" started at ").append(synchronized(fmt) { fmt.format(java.util.Date(started)) })
                    append(" ended without cleaning up (crash / kill -9 / killed by the system; found by the new injection process pid=").append(me).append(")\n")
                    append("--- shell-side logcat (pid or keywords, ").append(n).append(" lines) ---\n").append(lc.ifBlank { "(no match, the log buffer may have moved on)" }).append('\n')
                    if (so.isNotBlank()) append("--- stdout/stderr (end) ---\n").append(so).append('\n')
                })
            }
            runCatching { f.delete() }; runCatching { stdioFile(pid).delete() }
            log('W', "last injection process pid=$pid ended abnormally (no self-cleanup), grabbed $n lines of shell-side logcat -> ${crashFile(pid).name} (imported into the log after the app connects)")
            record("the last injection process pid=$pid ended abnormally, $n logcat lines saved to ${crashFile(pid).name}")
            found += pid
        }
        // Quietly delete old stdio files of normal exits (no registration)
        files.filter { it.name.startsWith("stdio.") }.forEach { s ->
            val pid = s.name.removePrefix("stdio.").removeSuffix(".log").toIntOrNull() ?: return@forEach
            if (pid != me && !alive(pid) && !startMark(pid).exists()) runCatching { s.delete() }
        }
        return found
    }

    /** Whether the app main process is still alive: /proc/<pid> exists and the process name is the package name */
    fun appAlive(pid: Int, pkg: String): Boolean = runCatching {
        File("/proc/$pid/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8) == pkg
    }.getOrDefault(false)

    /** App process frozen by the system (cgroup v2 freezer, cached-app freezing): true / false / null (unreadable) */
    fun appFrozen(pid: Int, uid: Int): Boolean? = runCatching {
        val f = File("/sys/fs/cgroup/uid_$uid/pid_$pid/cgroup.freeze")
        if (!f.exists()) null else f.readText().trim() == "1"
    }.getOrNull()

    /**
     * round10 P0: judge via multiple paths whether the app is frozen, returning the evidence matched (for logs), null = not detected / unreadable.
     * Used only for diagnostics and as the basis for "do not exit when idle"; whether to withdraw injection during injection depends only on whether the app process / token still exists (vivo OriginOS and other proprietary freezers are often unreadable).
     *  1. cgroup v2: /sys/fs/cgroup/uid_x/pid_y/cgroup.freeze = 1, or find cgroup.freeze / cgroup.events with frozen 1 by the 0:: path in /proc/pid/cgroup;
     *  2. cgroup v1 freezer: the freezer path in /proc/pid/cgroup contains frozen, or freezer.state = FROZEN;
     *  3. main thread /proc/pid/wchan is do_freezer_trap / __refrigerator / freezer-related (inferred; OEM freezing often lands here too).
     */
    fun appFrozenWhy(pid: Int, uid: Int): String? {
        if (appFrozen(pid, uid) == true) return "cgroup.freeze=1"
        runCatching {
            for (line in File("/proc/$pid/cgroup").readLines()) {
                val parts = line.split(":", limit = 3)
                if (parts.size < 3) continue
                val ctl = parts[1]; val path = parts[2]
                if (ctl.isEmpty()) {
                    val d = File("/sys/fs/cgroup$path")
                    if (runCatching { File(d, "cgroup.freeze").readText().trim() == "1" }.getOrDefault(false)) return "cgroup v2 $path freeze=1"
                    if (runCatching { File(d, "cgroup.events").readLines().any { it.trim() == "frozen 1" } }.getOrDefault(false)) return "cgroup v2 $path frozen"
                } else if (ctl.split(",").contains("freezer")) {
                    if (path.contains("frozen", ignoreCase = true)) return "freezer v1 $path"
                    val st = runCatching { File("/sys/fs/cgroup/freezer$path/freezer.state").readText().trim() }.getOrNull()
                    if (st == "FROZEN" || st == "FREEZING") return "freezer v1 $path $st"
                }
            }
        }
        runCatching {
            val w = File("/proc/$pid/wchan").readText().trim()
            if (w.contains("freezer", true) || w.contains("refrigerator", true) || w.contains("frozen", true)) return "wchan=$w"
        }
        return null
    }
}
