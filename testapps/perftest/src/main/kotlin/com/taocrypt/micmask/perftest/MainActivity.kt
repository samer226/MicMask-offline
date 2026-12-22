package com.taocrypt.micmask.perftest

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.system.Os
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.io.File

/**
 * How to test:
 * 1. "Copy the models from MicMask": uses Shizuku to copy the models the real app has already handed to the shell (/data/local/tmp/micmask-models) into this app's folder;
 *    without the real app, or if the AI voice was never used, pick the .onnx files yourself with "Choose model files" (several at once is fine).
 * 2. "Test in the app process" and "Test in the shell process" each run CPU / GPU / NPU once.
 * 3. "Copy log", then send it to the developer.
 * perftest-1.1: fixed status bar at the top (Idle / Running: <test> · mm:ss so far · check n/m / Finished / Failed: <reason>, in different colors, refreshed every second);
 *   buttons that would get in the way are disabled while a test runs; a toast when it finishes or fails, plus a local notification if the app is in the background (needs the notification permission on Android 13+; if refused, only the toast). The tests themselves are the same.
 * perftest-1.0 (formerly qnntest-9c): module / folder / package renamed to perftest (testapps/perftest, com.taocrypt.micmask.perftest), version numbers start again;
 *   qnntest-N below are past test rounds, and "qnntest-N" on the buttons is only the name of a test.
 * qnntest-9c: the two buttons at the top are now just "Export log" and "Copy log"; the scrolling button area takes about 3/5 of the height, the log about 2/5 (2/3 of its size in 9b).
 * qnntest-9b: "Export log" and "Copy log" stay in one row at the top; new: "1''. Import a model archive (zip)", unpacked as a stream into the model folder.
 * qnntest-9: "11" and "12", Dimensity NPU through LiteRT CompiledModel + MediaTek NeuroPilot. Import the matching <name>.onnx, <name>.tflite and <name>.onnx.inputs with 1'.
 * qnntest-4: "4. qnntest-4 app process" tests only what dec_rewrite.py makes (*_dec_*, *_synth_rw) and hubert_f32_static,
 *    tiers CPU / NPU fp16 / NPU fp16 whole graph / NPU fp16 whole graph + context cache. Import the <model>.onnx.inputs next to the model along with it.
 */
class MainActivity : Activity() {
    private lateinit var log: TextView
    private val sb = StringBuilder()
    private val all = java.util.Collections.synchronizedList(ArrayList<String>())
    private val modelDir by lazy { File(getExternalFilesDir(null), "models").also { it.mkdirs() } }
    private val libDir by lazy { applicationInfo.nativeLibraryDir }
    private val adsp by lazy { "$libDir;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp" }
    @Volatile private var busy = false
    @Volatile private var stopReq = false             // perftest-1.2: Stop
    @Volatile private var curProc: Process? = null    // the current shell child process (killed by Stop / when the time is up)

    // ---------- perftest-1.1: status bar / notice when finished ----------
    private lateinit var status: TextView
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var runName = ""
    @Volatile private var runT0 = 0L
    @Volatile private var runProg = ""
    @Volatile private var runShizuku = false          // this task uses Shizuku (counts as failed if the Shizuku binder dies)
    private val runFails = java.util.Collections.synchronizedList(ArrayList<String>())
    private val busyBtns = ArrayList<Button>()       // buttons disabled while a test runs (all but Copy log)
    private var pendingName = ""                     // text of the button tapped last, used as the name of the test
    @Volatile private var visible = false
    private val tick = object : Runnable {
        override fun run() { if (busy) { renderRunning(); ui.postDelayed(this, 1000) } }
    }
    private val shizukuDead = Shizuku.OnBinderDeadListener { if (busy && runShizuku) noteFail("Shizuku disconnected (binder died)") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // QNN HTP's skel library is in the app's lib folder, the DSP looks for it through ADSP_LIBRARY_PATH
        runCatching { Os.setenv("ADSP_LIBRARY_PATH", adsp, true) }
        // qnntest-9b: in portrait, 16 buttons pushed "Export log" at the bottom off the screen (they were placed directly in a vertical LinearLayout that doesn't scroll, and the log took the height that was left).
        // Now: one fixed row at the top, "Export log | Copy log" (WRAP_CONTENT, no weight, so it isn't pushed out on small screens either),
        // qnntest-9c: the other buttons are in a scrolling area (weight 3, about 3/5 of the height), with the log below (weight 2, about 2/5 of the height, 2/3 of 9b).
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 48, 24, 24) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun mk(t: String, f: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener {
            if (busy && busyBtns.any { b -> b === it }) { Toast.makeText(this@MainActivity, "A test is already running: $runName", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            pendingName = t; f()
        } }
        fun btn(t: String, f: () -> Unit) = mk(t, f).also { list.addView(it); busyBtns.add(it) }
        fun topBtn(t: String, f: () -> Unit) = mk(t, f).also { top.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        topBtn("Export log") { exportLogs() }.also { busyBtns.add(it) }
        topBtn("Stop") { requestStop() }
        topBtn("Copy log") {
            // The clipboard goes through binder, about 1 MB at a time: if it is too long, only the last 800k characters are kept (Export log has everything)
            val t = synchronized(sb) { sb.toString() }.let { if (it.length > 800_000) "(the beginning was cut; use Export log for the full log)\n" + it.takeLast(800_000) else it }
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("qnn", t))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }
        btn("1. Copy the models from MicMask (needs Shizuku)") { copyFromMicMask() }
        btn("1'. Choose model files (.onnx, several at once)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }, 1)
        }
        btn("1''. Import a model archive (zip, unpacked into the model folder)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 3)
        }
        btn("2. Test in the app process (CPU / GPU / NPU)") { appTest() }
        btn("3. Test in the shell process (needs Shizuku)") { shellTest() }
        btn("4. qnntest-4: vocoder/hubert fp16 (app process)") { appTest({ tasks4() }, 600_000L, true) }
        btn("5. qnntest-4: same (shell process, needs Shizuku)") { shellTest({ tasks4() }, true) }
        btn("6a. Import the QNN package (zip, stands in for a download when needed)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 2)
        }
        btn("6. qnntest-6: external QNN (app process)") { appTest({ tasks6() }, 600_000L, true, q6 = true) }
        btn("7. qnntest-6: external QNN (shell process, needs Shizuku)") { shellTest6() }
        btn("8. qnntest-7: NNAPI + GPU (app process)") { appTest({ tasks7() }, 600_000L, true) }
        btn("9. qnntest-7: NNAPI + GPU (shell process, needs Shizuku)") { shellTest({ tasks7() }, true) }
        btn("10. qnntest-8: stress test of the tiers 0.3 / 0.25 / 0.2 s (shell process, needs Shizuku, about 4 minutes)") { tierStress() }
        btn("11. qnntest-9: Dimensity NPU · LiteRT (app process)") { appTest({ tasks9() }, 900_000L, q9 = true) }
        btn("12. qnntest-9: same (shell process, needs Shizuku)") { shellTest9() }
        log = TextView(this).apply { textSize = 11f; setTextIsSelectable(true) }
        status = TextView(this).apply { textSize = 13f; setPadding(16, 10, 16, 10); maxLines = 3; setTextColor(0xFFFFFFFF.toInt()) }
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // perftest-1.1: the status bar is right below the buttons at the top, not in the scrolling area
        root.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 8; bottomMargin = 8 })
        setStatus("Idle", COLOR_IDLE)
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3f))
        root.addView(ScrollView(this).apply { addView(log) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f))
        setContentView(root)
        out("${Probe.VERSION} (perftest-1.0 = the old qnntest-9c; 1.1 adds the status bar / notice when finished; 1.2 adds Stop and a time limit for each shell check; 1.3 keeps the screen responding after a hang and can export the last log) · model folder: $modelDir (has ${(models() + tflites()).joinToString { it.name }.ifEmpty { "none" }})")
        out("Note: keep the screen on and the app in the foreground during the test; it takes about 1–3 minutes.")
        if (runMarker.isFile) {
            val what = runCatching { runMarker.readLines().firstOrNull() }.getOrNull() ?: "?"
            out("⚠ The last run of $what didn't end normally (the app was stopped or hung). Its full output was kept; just tap Export log to include it (last-run.log / shell-raw/).")
            runCatching { runLogFile.copyTo(prevLogFile, true); runMarker.delete() }
            runOnUiThread { setStatus("The last run of $what didn't end normally: tap Export log and send it to the developer", COLOR_FAIL) }
        }
        runCatching { Shizuku.addBinderDeadListener(shizukuDead) }
        // Android 13+: notifications need a run-time permission; refusing is fine, then there is only a toast at the end
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            runCatching { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED)
            out("No notification permission: only a toast when the test ends (no notification while the app is in the background). The test isn't affected.")
    }

    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { visible = false; super.onStop() }
    override fun onDestroy() { runCatching { Shizuku.removeBinderDeadListener(shizukuDead) }; ui.removeCallbacks(tick); super.onDestroy() }

    private fun mmss(ms: Long): String { val s = ms / 1000; return "%02d:%02d".format(s / 60, s % 60) }
    private fun setStatus(t: String, color: Int) { status.text = t; status.setBackgroundColor(color) }
    private fun renderRunning() {
        if (!busy) return
        setStatus("Running: $runName · ${mmss(System.currentTimeMillis() - runT0)} so far" + (runProg.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""), COLOR_RUN)
    }
    /** Progress while running (check n/m, percent and so on), shown at the next refresh a second later; also refreshed once right away */
    private fun prog(p: String) { runProg = p; ui.post { renderRunning() } }
    private fun prog(i: Int, n: Int) = prog("check $i/$n")
    /** Notes a failure (timeout / process died / shell exited unexpectedly / import failed…); the task still runs to its end and the status then shows "Failed" */
    private fun noteFail(reason: String) { runFails.add(reason) }
    private fun setButtonsEnabled(e: Boolean) = busyBtns.forEach { it.isEnabled = e; it.alpha = if (e) 1f else 0.5f }

    private fun finishRun(name: String, elapsed: Long, err: Throwable?, fails: List<String>) = runOnUiThread {
        busy = false
        ui.removeCallbacks(tick)
        setButtonsEnabled(true)
        val ok = err == null && fails.isEmpty()
        val msg = if (stopReq && err == null) "Stopped: $name · took ${mmss(elapsed)}" + (if (fails.isNotEmpty()) " · ${fails.first()}" else "") else if (ok) "Finished: $name · took ${mmss(elapsed)}" else {
            val why = err?.let { "error ${it.javaClass.simpleName}${it.message?.let { m -> ": " + m.take(80) } ?: ""}" }
                ?: (fails.first() + if (fails.size > 1) " (${fails.size} in all)" else "")
            "Failed: $why · $name · took ${mmss(elapsed)}"
        }
        setStatus(msg, if (ok) COLOR_DONE else COLOR_FAIL)
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (!visible) notifyDone(if (ok) "Test finished" else "Test failed", msg, ok)
    }

    /** Notification when finished while the app is in the background; without the permission (refused on Android 13+) or if sending fails nothing happens, there is the toast */
    private fun notifyDone(title: String, text: String, ok: Boolean) = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return@runCatching
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(NOTIFY_CH, "Notice when a test is finished", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java)
        val pi = android.app.PendingIntent.getActivity(this, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(this, NOTIFY_CH)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle("MicMask speed test · $title").setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(1, n)
    }

    companion object {
        private const val REQ_NOTIFY = 9
        const val LOG_VIEW_CHARS = 60_000
        const val SH_UI_LINES = 400          // most lines one shell child process passes on to the screen / log; anything beyond goes only to the shell-raw file
        const val SH_RAW_MAX = 20_000_000L   // at most 20 MB per shell-raw file
        const val RC_TIMEOUT = -1001
        const val RC_STOPPED = -1002
        /** time limit for each check of 12 (shell · LiteRT): header 60 s; the NPU tiers take about 4 s to compile the first time and 2 s for 20 runs, they get 180 s; the CPU tiers take 6–8 s for 20 runs, they get 120 s */
        fun shellTimeout9(tier: String) = when { tier == "header" -> 60_000L; tier.contains("npu") -> 180_000L; else -> 120_000L }
        private const val NOTIFY_CH = "perftest_done"
        private const val COLOR_IDLE = 0xFF616161.toInt()   // gray
        private const val COLOR_RUN = 0xFF1565C0.toInt()    // blue: running
        private const val COLOR_DONE = 0xFF2E7D32.toInt()   // green: finished
        private const val COLOR_FAIL = 0xFFC62828.toInt()   // red: failed
    }

    /**
     * perftest-1.3: with 1.2 on a real phone, after 12 got stuck at 4/13 the whole app stopped reacting (even Stop and Export). Presumably the shell child process printed a huge amount of output,
     * and one runOnUiThread per line + setting the whole text with log.text = sb (longer and longer) kept the main thread busy. Now:
     *  - the output first goes into sb (locked) and at once into run.log (after a forced stop, Export log still includes the full output of the last run the next time);
     *  - the screen is refreshed at most every 300 ms and shows only the last LOG_VIEW_CHARS characters.
     */
    private fun out(s: String) {
        all.add(s)
        synchronized(sb) { sb.append(s).append('\n') }
        runCatching { synchronized(runLogLock) { runLog?.apply { write(s); write("\n"); flush() } } }
        if (!uiDirty) { uiDirty = true; ui.postDelayed(flushUi, 300) }
    }
    @Volatile private var uiDirty = false
    private val flushUi = Runnable {
        uiDirty = false
        val t = synchronized(sb) { if (sb.length > LOG_VIEW_CHARS) "(only the last ${LOG_VIEW_CHARS / 1000}k characters are shown here; Export log has everything)\n" + sb.substring(sb.length - LOG_VIEW_CHARS) else sb.toString() }
        log.text = t
    }
    private val runLogLock = Any()
    private var runLog: java.io.Writer? = null
    private val runLogFile by lazy { File(filesDir, "run.log") }
    private val prevLogFile by lazy { File(filesDir, "run-prev.log") }
    private val runMarker by lazy { File(filesDir, "run.running") }
    private val shellRawDir by lazy { File(filesDir, "shell-raw") }
    private fun models() = Probe.MODEL_NAMES.map { File(modelDir, it) }.filter { it.isFile } +
        (modelDir.listFiles()?.filter { it.isFile && it.name.endsWith(".onnx") && it.name !in Probe.MODEL_NAMES } ?: emptyList())
    private fun tflites() = modelDir.listFiles()?.filter { it.isFile && it.name.endsWith(".tflite") }.orEmpty()

    /** Everything that takes long (tests, imports, exports) goes through here: only one at a time; the status bar shows Running / Finished / Failed (perftest-1.1) */
    private fun bg(name: String = pendingName, shizuku: Boolean = false, f: () -> Unit) {
        if (busy) { Toast.makeText(this, "A test is already running: $runName", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val nm = name.ifEmpty { "task" }
        runName = nm; runT0 = System.currentTimeMillis(); runProg = ""; runShizuku = shizuku; runFails.clear(); stopReq = false
        setButtonsEnabled(false); ui.removeCallbacks(tick); ui.post(tick)
        if (!nm.startsWith("Export log")) runCatching {
            synchronized(runLogLock) {
                runLog?.close()
                if (runLogFile.isFile && runLogFile.length() > 0) runLogFile.copyTo(prevLogFile, true)
                runLog = java.io.OutputStreamWriter(java.io.FileOutputStream(runLogFile, false), Charsets.UTF_8)
            }
            if (!nm.startsWith("Export log")) shellRawDir.listFiles()?.forEach { it.delete() }
            runMarker.writeText("$nm\n${System.currentTimeMillis()}")
            out("== Start: $nm · ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())} ==")
        }
        Thread {
            var err: Throwable? = null
            try { f() } catch (t: Throwable) { err = t; out("Error: $t") } finally {
                val el = System.currentTimeMillis() - runT0
                val fails = synchronized(runFails) { runFails.toList() }
                runCatching { runMarker.delete() }
                finishRun(nm, el, err, fails)   // busy is cleared on the main thread so that the end of the last task doesn't overwrite the state of a new one
            }
        }.start()
    }

    private fun shizukuOk(): Boolean {
        val ok = runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!ok) {
            out("Shizuku isn't running or not allowed, asking for permission…")
            if (busy) noteFail("Shizuku isn't running or not allowed")
            else runOnUiThread { setStatus("Failed: Shizuku isn't running or not allowed · ${pendingName.ifEmpty { "task" }} (allow it, then tap again)", COLOR_FAIL) }
            runCatching { if (Shizuku.pingBinder()) Shizuku.requestPermission(7) }
        }
        return ok
    }

    /** Runs a command as shell (newProcess is private in API 13, called by reflection), callback per line */
    private fun newShProc(cmd: String): Process {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
    }

    /**
     * Runs a command as shell, callback per line. perftest-1.2: with timeoutMs > 0 it is killed when the time is up (returns RC_TIMEOUT); Stop kills it too (returns RC_STOPPED).
     * How: destroy() the outer sh, then pkill ShellProbe on the shell side (app_process is a child of sh, destroy doesn't always take it along).
     * 1.1 and earlier had no time limit: if 12 got stuck at check 4/13 on some models (the first NPU run in the shell process), it waited forever.
     */
    private fun sh(cmd: String, timeoutMs: Long = 0L, rawName: String? = null, line: (String) -> Unit): Int {
        if (stopReq) return RC_STOPPED
        // 1.3: another toybox timeout around it on the shell side (so the child is killed even if the client's binder call hangs too)
        val wrapped = if (timeoutMs > 0) "if command -v timeout >/dev/null 2>&1; then timeout -s KILL ${timeoutMs / 1000 + 15} sh -c ${shq(cmd)}; else sh -c ${shq(cmd)}; fi" else cmd
        val p = newShProc(wrapped)
        curProc = p
        val raw = rawName?.let { n -> runCatching { shellRawDir.mkdirs(); File(shellRawDir, n).bufferedWriter() }.getOrNull() }
        val reader = Thread {
            var n = 0; var rawBytes = 0L; var last: String? = null; var rep = 0
            val tail = java.util.ArrayDeque<String>()
            fun emit(x: String) { if (n < SH_UI_LINES) line(x) else { tail.addLast(x); if (tail.size > 40) tail.removeFirst() }; n++ }
            runCatching { p.inputStream.bufferedReader().forEachLine { l ->
                if (raw != null && rawBytes < SH_RAW_MAX) runCatching { raw.write(l); raw.write("\n"); rawBytes += l.length + 1 }
                // repeated lines (differing only in numbers) are merged
                val key = l.replace(Regex("[0-9]+"), "#")
                if (key == last) { rep++; return@forEachLine }
                if (rep > 0) { emit("    (last line repeated $rep times)"); rep = 0 }
                last = key; emit(l)
                if (n == SH_UI_LINES) line("    …too much output from this check (>$SH_UI_LINES lines), the rest goes only into the export, shell-raw/${rawName ?: "?"}")
            } }
            if (rep > 0) emit("    (last line repeated $rep times)")
            if (n > SH_UI_LINES) { line("    …${n - SH_UI_LINES - tail.size} lines left out, last ${tail.size} lines:"); tail.forEach(line) }
            runCatching { raw?.close() }
        }.apply { isDaemon = true; start() }
        val t0 = System.currentTimeMillis()
        var rc: Int? = null
        while (rc == null) {
            if (runCatching { p.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)) { rc = runCatching { p.exitValue() }.getOrDefault(-1); break }
            if (stopReq) { killShell(p); rc = RC_STOPPED }
            else if (timeoutMs > 0 && System.currentTimeMillis() - t0 > timeoutMs) { killShell(p); rc = RC_TIMEOUT }
        }
        reader.join(3000)
        curProc = null
        return rc ?: -1
    }

    private fun shq(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun killShell(p: Process) {
        runCatching { p.destroy() }
        runCatching { newShProc("pkill -9 -f 'com.taocrypt.micmask.perftest.ShellProbe'; true").waitFor(5, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /** Stop: shell tests kill the current child process at once and skip the rest; tests in the app process stop after the current check (or its time limit) */
    private fun requestStop() {
        if (!busy) { Toast.makeText(this, "No test is running", Toast.LENGTH_SHORT).show(); return }
        stopReq = true
        out("== Stop tapped: ending the current check, skipping the rest ==")
        prog("Stopping…")
        Thread { curProc?.let { killShell(it) } }.start()
    }

    private fun copyFromMicMask() {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            out("Copying the models from ${Probe.MM_DIR}…")
            val files = Probe.MODEL_NAMES.joinToString(" ") { "'${Probe.MM_DIR}/$it'" }
            sh("for f in $files; do [ -f \"\$f\" ] && cp \"\$f\" '$modelDir/' && echo \"copied \$(basename \$f)\"; done; ls -l '$modelDir'") { out(it) }
            val m = models()
            out(if (m.isEmpty()) "No models found: start the AI voice once in MicMask (it hands the models to the shell), or use Choose model files" else "Ready: ${m.joinToString { it.name }}")
        }
    }

    @Deprecated("simple test app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2 && resultCode == RESULT_OK && data?.data != null) { importPack(data.data!!); return }
        if (requestCode == 3 && resultCode == RESULT_OK && data?.data != null) { importModelZip(data.data!!); return }
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        fun nameOf(u: android.net.Uri) = runCatching { contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow("_display_name")) else null } }.getOrNull()
        // perftest-1.2: a zip among several chosen files is no longer copied as it is into the model folder (with 1.1 a 355 MB zip was left on a real phone); a single chosen zip is unpacked as with "1''"
        val zips = uris.filter { nameOf(it)?.endsWith(".zip", true) == true }
        if (zips.size == 1 && uris.size == 1) { importModelZip(zips[0]); return }
        val files = uris - zips.toSet()
        if (zips.isNotEmpty()) out("Skipped ${zips.size} zip (${zips.joinToString { nameOf(it) ?: "?" }}): for archives use 1''. Import a model archive")
        if (files.isEmpty()) return
        bg("Import model files (${files.size})") {
            files.forEachIndexed { i, u ->
                prog("file ${i + 1}/${files.size}")
                val name = nameOf(u) ?: "model_${System.nanoTime()}.onnx"
                contentResolver.openInputStream(u)?.use { i -> File(modelDir, name).outputStream().use { i.copyTo(it) } }
                out("Imported $name")
            }
        }
    }

    /**
     * qnntest-9b: importing a model archive. ZipInputStream unpacks it as a stream (never all in memory; store / deflate both work); each entry is first written to <name>.part and then renamed over a file with the same name.
     * Only the file name is used (folders are cut off, against zip slip); folders, __MACOSX/ and hidden files starting with . are skipped. The log shows each file's name, size and progress, and the list of the model folder at the end.
     */
    private fun importModelZip(u: android.net.Uri) = bg("Import a model archive") {
        val q = runCatching { contentResolver.query(u, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) null else {
                val ni = c.getColumnIndex("_display_name"); val si = c.getColumnIndex("_size")
                (if (ni >= 0) c.getString(ni) else null) to (if (si >= 0 && !c.isNull(si)) c.getLong(si) else -1L)
            }
        } }.getOrNull()
        val zipName = q?.first ?: u.lastPathSegment ?: "?"
        val total = q?.second ?: -1L
        out("Importing model archive $zipName (${if (total > 0) "%.1f MB".format(total / 1e6) else "size unknown"}) → $modelDir")
        val ins0 = contentResolver.openInputStream(u) ?: run { out("Can't open $zipName"); noteFail("Can't open $zipName"); return@bg }
        var nread = 0L
        val counting = object : java.io.FilterInputStream(java.io.BufferedInputStream(ins0, 1 shl 20)) {
            override fun read(): Int = super.read().also { if (it >= 0) nread++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) nread += it }
            override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) nread += it }
        }
        fun pct() = if (total > 0) " · %.0f%% in all".format(nread * 100.0 / total) else " · %.1f MB read".format(nread / 1e6)
        var n = 0; var bytes = 0L; val t0 = System.currentTimeMillis()
        try {
            java.util.zip.ZipInputStream(counting).use { z ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val e = z.nextEntry ?: break
                    val raw = e.name.replace('\\', '/')
                    val name = raw.substringAfterLast('/')
                    if (e.isDirectory || name.isEmpty()) continue
                    if (raw.startsWith("__MACOSX/") || raw.contains("/__MACOSX/") || name.startsWith(".") || name == "Thumbs.db") { out("  skipped $raw"); continue }
                    val dst = File(modelDir, name); val tmp = File(modelDir, "$name.part")
                    val size = e.size
                    prog("file ${n + 1} $name${pct()}")
                    out("  unpacking $name (${if (size >= 0) "%.1f MB".format(size / 1e6) else "size unknown"})${if (dst.exists()) " · replaces a file with the same name" else ""}")
                    var w = 0L; var nextLog = 50_000_000L
                    tmp.outputStream().use { o ->
                        while (true) {
                            val k = z.read(buf); if (k < 0) break
                            o.write(buf, 0, k); w += k
                            if (w >= nextLog) { prog("file ${n + 1} $name${pct()}"); out("    $name " + "%.0f / %s MB".format(w / 1e6, if (size >= 0) "%.0f".format(size / 1e6) else "?") + pct()); nextLog += 50_000_000L }
                        }
                    }
                    if (size >= 0 && w != size) { tmp.delete(); throw java.io.IOException("$name has the wrong length: $w B written, $size B according to the zip") }
                    if (dst.exists()) dst.delete()
                    if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
                    n++; bytes += w
                    out("    done $name $w B${pct()}")
                }
            }
            out("Archive imported: $n files, %.1f MB, took %.1f s".format(bytes / 1e6, (System.currentTimeMillis() - t0) / 1000.0))
        } catch (t: Throwable) {
            out("Importing the archive failed ($n files done): $t")
            noteFail("importing the archive failed: ${t.javaClass.simpleName}${t.message?.let { ": " + it.take(60) } ?: ""}")
            modelDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        }
        out("Model folder $modelDir:")
        modelDir.listFiles()?.sortedBy { it.name }?.forEach { out("  ${it.name}  ${it.length()} B") }
    }

    private fun tasks(): List<Pair<File?, String>> = listOf<Pair<File?, String>>(null to "header") +
        models().filter { !Probe.isQ4Model(it.name) }.flatMap { m -> Probe.TIERS.map { m to it.first } }

    /** qnntest-4: first the rewritten vocoders (notail → with tail → whole synthesizer), then the originals for comparison and hubert */
    private fun tasks4(): List<Pair<File?, String>> {
        val order = listOf("_dec_rw_notail", "_dec_rw.", "_synth_rw", "_dec_f32", "hubert_f32")
        val ms = models().filter { Probe.isQ4Model(it.name) }.sortedBy { m -> order.indexOfFirst { m.name.contains(it) }.let { if (it < 0) 99 else it } }
        if (ms.isEmpty()) { out("No qnntest-4 models: import *_dec_rw*.onnx (with .onnx.inputs) or hubert_f32_static.onnx with Choose model files"); noteFail("no models to test") }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS4.map { m to it.first } }
    }
    private fun tierName(t: String) = (Probe.TIERS + Probe.TIERS4 + Probe.TIERS6 + Probe.TIERS7 + Probe.TIERS9).first { it.first == t }.second

    /**
     * App process: one :probe process per check; the log file it writes is followed.
     * qnntest-9 fix: crashes are now detected through the binder's death notice (linkToDeath) instead of checking /proc/<pid> over and over.
     * With 7c (realme RMX5060, Android 15) the whole app group was "process crashed (no output)" while the header was fine; judging by the code this was a false alarm of the old check:
     * this app can't see /proc/<pid> of :probe (with hidepid / if the process can't be dumped, not even the same uid can), so after 800 ms it was taken for a crash,
     * while the header finished within 800 ms and wasn't affected. Now every check prints whether /proc/<pid> is visible, to confirm this on real phones; after a real crash the system's
     * ApplicationExitInfo is read (reason, signal, summary of the tombstone of native crashes).
     */
    private fun appTest(list: (() -> List<Pair<File?, String>>)? = null, timeoutMs: Long = 180_000L, q4: Boolean = false, q6: Boolean = false, q9: Boolean = false) = bg {
        if (q6 && !File(appQnn, "libQnnHtp.so").isFile) { out("The QNN package isn't imported yet: tap 6a. Import the QNN package first"); noteFail("QNN package not imported yet"); return@bg }
        val start = all.size
        val lst = list?.invoke() ?: tasks(); var idx = 0   // 1.1: the task list is made inside bg (missing models are noted in the status of this run)
        for ((m, tier) in lst) {
            if (stopReq) break
            prog(++idx, lst.size)
            if (m != null) out("-- ${m.name} · ${tierName(tier)}")
            val f = File(cacheDir, "probe.log"); f.delete()
            val dead = java.util.concurrent.atomic.AtomicBoolean(false)
            val conn = object : android.content.ServiceConnection {
                override fun onServiceConnected(n: android.content.ComponentName?, b: android.os.IBinder?) {
                    runCatching { b?.linkToDeath({ dead.set(true) }, 0) }.onFailure { dead.set(true) }
                }
                override fun onServiceDisconnected(n: android.content.ComponentName?) { dead.set(true) }
            }
            // a different action every time, so that onBind is always called (the binder of the same Intent would be cached)
            val it = Intent(this, ProbeService::class.java).setAction("run${System.nanoTime()}").putExtra("log", f.path).putExtra("model", m?.path).putExtra("tier", tier)
                .putExtra("q6", q6).putExtra("q9", q9).putExtra("qnn", appQnn.path).putExtra("qnn_noprep", appQnnNoPrep.path)
            bindService(it, conn, BIND_AUTO_CREATE or BIND_IMPORTANT or BIND_ABOVE_CLIENT)
            var read = 0; var pid = 0; var done = false; var ended = false; val t0 = System.currentTimeMillis(); var deadSince = 0L
            fun drain() {
                val lines = if (f.exists()) f.readLines() else emptyList()
                for (l in lines.drop(read)) when {
                    l.startsWith("PID|") -> { pid = l.substring(4).toInt(); out("  [:probe] pid $pid · /proc/$pid visible to the screen's process: ${File("/proc/$pid").exists()}") }
                    l == "END" -> { done = true; ended = true }
                    else -> out(l)
                }
                read = lines.size
            }
            while (!done) {
                Thread.sleep(200)
                drain()
                if (!done && dead.get()) {
                    if (deadSince == 0L) deadSince = System.currentTimeMillis()
                    else if (System.currentTimeMillis() - deadSince > 600) {   // time for the last lines to reach the disk
                        drain()
                        if (!ended) {
                            out("  :probe process died (no END written)")
                            noteFail(":probe process died (${m?.name ?: "header"}${if (m != null) " · " + tierName(tier) else ""})")
                            exitReason(pid)
                            if (m != null) out("RESULT|${if (q9) m.name.removeSuffix(".tflite") else m.name}|$tier|CRASH")
                        }
                        done = true
                    }
                }
                if (!done && System.currentTimeMillis() - t0 > timeoutMs) {
                    out("  timeout after ${timeoutMs / 1000}s"); noteFail("timeout after ${timeoutMs / 1000}s (${m?.name ?: "header"}${if (m != null) " · " + tierName(tier) else ""})"); if (m != null) out("RESULT|${if (q9) m.name.removeSuffix(".tflite") else m.name}|$tier|TIMEOUT"); done = true
                    if (pid != 0) runCatching { android.os.Process.killProcess(pid) }
                }
            }
            runCatching { unbindService(conn) }
            // wait until the :probe of the last check has really exited before starting the next, so that two processes don't fight over CPU / memory
            val w0 = System.currentTimeMillis()
            while (!dead.get() && System.currentTimeMillis() - w0 < 5000) Thread.sleep(100)
            if (!dead.get() && pid != 0) runCatching { android.os.Process.killProcess(pid) }
            Thread.sleep(300)
        }
        when {
            q9 -> Probe.summary9(all.drop(start), "app process")
            q4 -> Probe.summary4(all.drop(start))
            else -> Probe.summary(all.drop(start))
        }.forEach(::out)
    }

    /** Why the process ended, as recorded by the system (API 30+); for native crashes also the readable strings of the tombstone (signal, abort message, names of libraries/functions on the stack) */
    private fun exitReason(pid: Int) {
        if (android.os.Build.VERSION.SDK_INT < 30) { out("  (API < 30, the reason for the exit can't be read)"); return }
        runCatching {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val list = am.getHistoricalProcessExitReasons(packageName, pid, 1)
            val e = list.firstOrNull() ?: run { out("  the system has no exit record for pid $pid"); return }
            out("  why it exited: reason=${e.reason} status=${e.status} importance=${e.importance} pss=${e.pss / 1024}MB rss=${e.rss / 1024}MB description=${e.description}")
            out("  (reason: 4=CRASH(Java) 5=CRASH_NATIVE 6=ANR 3=LOW_MEMORY 2=SIGNALED 1=EXIT_SELF 13=OTHER 10=USER_REQUESTED)")
            e.traceInputStream?.use { ins ->
                val bytes = ins.readBytes()
                val strs = Regex("[\\x20-\\x7e]{6,}").findAll(String(bytes, Charsets.ISO_8859_1)).map { it.value }
                    .filter { s -> Regex("(?i)signal|SIG|abort|\\.so|Exception|Error|fault|backtrace|litert|onnx|neuron|apu").containsMatchIn(s) }.distinct().take(40).toList()
                out("  tombstone/trace summary (${bytes.size} B):")
                strs.forEach { out("    $it") }
            }
        }.onFailure { out("  reading why it exited failed: $it") }
    }

    // ---------------- qnntest-6 ----------------
    /** the package is unpacked to the external folder (the shell can read it); the app process loads from the internal files/qnn (external storage isn't executable), the shell from /data/local/tmp */
    private val packDir by lazy { File(getExternalFilesDir(null), "qnnpack") }
    private val appQnn by lazy { File(filesDir, "qnn") }
    private val appQnnNoPrep by lazy { File(filesDir, "qnn_noprep") }
    private val shQnn = "/data/local/tmp/micmask-qnn"
    private val shQnnNoPrep = "/data/local/tmp/micmask-qnn-noprep"

    private fun importPack(u: android.net.Uri) = bg("Import the QNN package", shizuku = true) {
        packDir.deleteRecursively(); packDir.mkdirs()
        var n = 0L
        contentResolver.openInputStream(u)?.use { ins ->
            java.util.zip.ZipInputStream(ins).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = File(e.name).name
                    if (e.isDirectory || !name.endsWith(".so")) continue
                    File(packDir, name).outputStream().use { z.copyTo(it) }
                    n += File(packDir, name).length(); prog("%.1f MB unpacked".format(n / 1e6)); out("  unpacked $name ${File(packDir, name).length() / 1024} KB")
                }
            }
        }
        for ((dir, noPrep) in listOf(appQnn to false, appQnnNoPrep to true)) {
            dir.deleteRecursively(); dir.mkdirs()
            packDir.listFiles()?.filter { !(noPrep && it.name == "libQnnHtpPrepare.so") }?.forEach { it.copyTo(File(dir, it.name), true) }
        }
        out("QNN package imported: %.1f MB in all → ${appQnn.path} (version without the compiler ${appQnnNoPrep.path})".format(n / 1e6))
        if (Shizuku.pingBinder()) shellCopy()
    }

    private fun shellCopy(): Boolean {
        if (!shizukuOk()) return false
        sh("rm -rf $shQnn $shQnnNoPrep; mkdir -p $shQnn $shQnnNoPrep && cp '${packDir.path}'/*.so $shQnn/ && cp '${packDir.path}'/*.so $shQnnNoPrep/ && rm -f $shQnnNoPrep/libQnnHtpPrepare.so && chmod 755 $shQnn $shQnnNoPrep && chmod 644 $shQnn/*.so $shQnnNoPrep/*.so && echo \"QNN folder on the shell side ready: \$(ls $shQnn | wc -l) libraries\"") { out(it) }
        return true
    }

    /** qnntest-7: hubert / rmvpe / vocoder × CPU and WebGPU */
    private fun tasks7(): List<Pair<File?, String>> {
        val order = listOf("hubert_f32", "hubert_dyn8", "rmvpe", "_dec_rw_notail", "_dec_rw.", "atri48_stream_fp32")
        val ms = models().filter { m -> order.any { m.name.contains(it) } }.sortedBy { m -> order.indexOfFirst { m.name.contains(it) } }
        if (ms.isEmpty()) { out("No models: first copy them from MicMask with 1, or import hubert_f32_static.onnx, *_dec_rw*.onnx with 1'"); noteFail("no models to test") }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS7.map { m to it.first } }
    }

    private fun tasks6(): List<Pair<File?, String>> {
        val order = listOf("_dec_rw_notail", "atri48_dec_rw", "_dec_rw.")
        val ms = models().filter { m -> m.name.contains("_dec_rw") }.sortedBy { m -> order.indexOfFirst { m.name.contains(it) }.let { if (it < 0) 99 else it } }
        if (ms.isEmpty()) { out("No vocoder models: import the *_dec_rw*.onnx of qnntest-4 (with .onnx.inputs) with Choose model files"); noteFail("no models to test") }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS6.map { m to it.first } }
    }

    private fun shellTest6() {
        if (!shizukuOk()) return
        if (!File(packDir, "libQnnHtp.so").isFile) { out("The QNN package isn't imported yet: tap 6a. Import the QNN package first"); setStatus("Failed: QNN package not imported yet · $pendingName", COLOR_FAIL); return }
        bg(shizuku = true) {
            shellCopy()
            val start = all.size
            val apk = applicationInfo.sourceDir
            // LD_LIBRARY_PATH is only for ORT itself; Probe.useQnnDir loads the QNN libraries from /data/local/tmp by absolute path
            val base = "export LD_LIBRARY_PATH='$libDir'; export MICMASK_QNN_DIR='$shQnn'; export MICMASK_QNN_NOPREP='$shQnnNoPrep'; " +
                "CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin com.taocrypt.micmask.perftest.ShellProbe"
            val lst = tasks6(); var idx = 0
            for ((m, tier) in lst) {
                if (stopReq) break
                prog(++idx, lst.size)
                if (m != null) out("-- ${m.name} · ${tierName(tier)} (shell)")
                val rc = sh(if (m == null) "$base header" else "$base '${m.path}' $tier q6") { out(it) }
                if (rc != 0 && m != null) { out("  shell process exited unexpectedly, rc=$rc"); out("RESULT|${m.name}|$tier|CRASH"); noteFail("shell process exited unexpectedly, rc=$rc (${m.name} · ${tierName(tier)})") }
            }
            Probe.summary4(all.drop(start)).forEach(::out)
        }
    }

    private fun shellTest(list: (() -> List<Pair<File?, String>>)? = null, q4: Boolean = false) {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            val start = all.size
            val apk = applicationInfo.sourceDir
            val base = "export LD_LIBRARY_PATH='$libDir'; export ADSP_LIBRARY_PATH='$adsp'; " +
                "CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin com.taocrypt.micmask.perftest.ShellProbe"
            val lst = list?.invoke() ?: tasks(); var idx = 0   // 1.1: the task list is made inside bg (missing models are noted in the status of this run)
            for ((m, tier) in lst) {
                if (stopReq) break
                prog(++idx, lst.size)
                if (m != null) out("-- ${m.name} · ${tierName(tier)} (shell)")
                val rc = sh(if (m == null) "$base header" else "$base '${m.path}' $tier") { out(it) }
                if (rc != 0 && m != null) { out("  shell process exited unexpectedly, rc=$rc"); out("RESULT|${m.name}|$tier|CRASH"); noteFail("shell process exited unexpectedly, rc=$rc (${m.name} · ${tierName(tier)})") }
            }
            (if (q4) Probe.summary4(all.drop(start)) else Probe.summary(all.drop(start))).forEach(::out)
        }
    }

    // ---------------- qnntest-9 ----------------
    /**
     * Export: everything shown on the screen in this run (app / shell groups, summary lines) + device details + parts of logcat, packed as a zip and sent through the system's share sheet.
     *   log.txt       full log of the screen
     *   summary.txt   summary of each group and the one-line summary, all RESULT lines
     *   device.txt    model / SoC / Android / versions of ORT and LiteRT / the app's native library folder / whether MediaTek's vendor libraries exist
     *   logcat-app.txt   logcat of this app's uid (with the :probe process; tags litert / tflite / onnxruntime and so on)
     *   logcat-shell.txt logcat taken as shell while Shizuku is running (with the tests in the shell process and the system's neuron / apusys / crash lines)
     */
    private fun exportLogs() = bg("Export log") {
        val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val dir = File(cacheDir, "export").also { d -> d.mkdirs(); d.listFiles()?.forEach { it.delete() } }
        val zf = File(dir, "perftest-${android.os.Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "_")}-$ts.zip")
        val text = synchronized(all) { all.joinToString("\n") }
        val lines = text.lines()
        val keys = Regex("(?i)litert|tflite|onnxruntime|neuron|apusys|apuware|mtk_nn|mvpu|qnntest|perftest|probe|DEBUG|tombstone|FATAL|lowmemory|libc")
        fun logcat(cmd: List<String>): String = runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val o = p.inputStream.bufferedReader().readLines().filter { keys.containsMatchIn(it) }.takeLast(20_000).joinToString("\n")
            p.waitFor(); o
        }.getOrElse { "couldn't read it: $it" }
        val dev = buildString {
            appendLine("exported $ts · ${Probe.VERSION} · package $packageName ${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()}")
            appendLine("model ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (${android.os.Build.DEVICE}) · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}) · fingerprint ${android.os.Build.FINGERPRINT}")
            if (android.os.Build.VERSION.SDK_INT >= 31) appendLine("SoC ${android.os.Build.SOC_MANUFACTURER} ${android.os.Build.SOC_MODEL}")
            appendLine("hardware ${android.os.Build.HARDWARE} · board ${android.os.Build.BOARD} · ABI ${android.os.Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("ORT ${runCatching { ai.onnxruntime.OrtEnvironment.getEnvironment().version }.getOrElse { "?" }} · ${LiteRtProbe.VERSION_NAME}")
            appendLine("nativeLibraryDir $libDir: ${File(libDir).list()?.sorted()?.joinToString() ?: "?"}")
            for (n in listOf("libneuronusdk_adapter.mtk.so", "libneuronusdk_adapter.9.mtk.so", "libneuron_adapter_mgvi.so", "libneuron_sys_util.mtk.so", "libapuwareutils_v2.mtk.so"))
                appendLine("  /vendor/lib64/$n exists=${File("/vendor/lib64/$n").exists()}")
            appendLine("Model folder $modelDir:" + (modelDir.listFiles()?.sortedBy { it.name }?.joinToString { "${it.name}(${it.length()})" } ?: "?"))
        }
        val summary = lines.filter { it.startsWith("==") || it.startsWith("qnntest-") || it.startsWith("perftest-") || it.contains("summary") || it.startsWith("RESULT") || it.contains(" · ") && it.contains(": ") && !it.startsWith(" ") }.joinToString("\n")
        prog("reading logcat")
        val appCat = logcat(listOf("logcat", "-d", "-v", "threadtime"))
        var shellCat = "Shizuku isn't running or not allowed: no logcat from the shell side"
        if (runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) {
            val b = StringBuilder()
            runCatching { sh("logcat -d -v threadtime | grep -i -E '${keys.pattern.removePrefix("(?i)")}' | tail -n 20000") { b.append(it).append('\n') } }
                .onFailure { b.append("couldn't read it: $it") }
            shellCat = b.toString()
        }
        prog("packing the zip")
        java.util.zip.ZipOutputStream(zf.outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            put("log.txt", text); put("summary.txt", summary); put("device.txt", dev); put("logcat-app.txt", appCat); put("logcat-shell.txt", shellCat)
            // 1.3: full output of the last run (can be exported after reopening the app when it hung / was stopped) + raw output of the shell child processes
            if (prevLogFile.isFile) runCatching { z.putNextEntry(java.util.zip.ZipEntry("last-run.log")); prevLogFile.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            shellRawDir.listFiles()?.sortedBy { it.name }?.forEach { f -> runCatching { z.putNextEntry(java.util.zip.ZipEntry("shell-raw/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
        }
        out("packed ${zf.name} (%.1f KB)".format(zf.length() / 1024.0))
        val uri = android.net.Uri.parse("content://${ExportProvider.AUTHORITY}/${zf.name}")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, zf.name)
            clipData = ClipData.newRawUri(zf.name, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runOnUiThread { startActivity(Intent.createChooser(send, "Export the speed test log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
    }

    /** models with a .tflite (in the order vocoder notail → with tail → hubert) × four tiers; missing .onnx / .inputs files are reported during the test */
    private fun tasks9(): List<Pair<File?, String>> {
        val order = listOf("_dec_rw_notail", "_dec_rw.", "hubert_f32")
        val ms = tflites().sortedBy { m -> order.indexOfFirst { m.name.contains(it) }.let { if (it < 0) 99 else it } }
        if (ms.isEmpty()) { out("No .tflite models: import <name>.tflite + <name>.onnx + <name>.onnx.inputs with 1' (see the test notes)"); noteFail("no .tflite models") }
        ms.forEach { t ->
            val b = t.path.removeSuffix(".tflite")
            if (!File("$b.onnx").isFile || !File("$b.onnx.inputs").isFile) out("Note: ${t.name} has no .onnx or .onnx.inputs of the same name, the SNR / ORT tiers will fail")
        }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS9.map { m to it.first } }
    }

    private fun shellTest9() {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            val start = all.size
            val apk = applicationInfo.sourceDir
            val base = "export LD_LIBRARY_PATH='$libDir'; export MICMASK_LIBDIR='$libDir'; export MICMASK_LRTCACHE=/data/local/tmp/micmask-lrtcache; export TMPDIR=/data/local/tmp; " +
                "CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin com.taocrypt.micmask.perftest.ShellProbe"
            val lst = tasks9(); var idx = 0
            var npuHung = false   // 1.2: after one NPU timeout in the shell process the other NPU tiers are skipped (they would hang as well; saves waiting 3 minutes each)
            for ((m, tier) in lst) {
                if (stopReq) break
                prog(++idx, lst.size)
                val nm = m?.name?.removeSuffix(".tflite")
                if (m != null) out("-- ${m.name} · ${tierName(tier)} (shell)")
                if (m != null && npuHung && tier.contains("npu")) { out("  skipped: the NPU already timed out in the shell process"); out("RESULT|$nm|$tier|SKIP"); continue }
                val to = shellTimeout9(tier)
                val t1 = System.currentTimeMillis()
                val rc = sh(if (m == null) "$base header q9" else "$base '${m.path}' $tier q9", to, "12-%02d-${nm ?: "header"}-$tier.txt".format(idx)) { out(it) }
                when {
                    rc == RC_STOPPED -> { out("  stopped (this check isn't complete)"); if (m != null) out("RESULT|$nm|$tier|STOP") }
                    rc == RC_TIMEOUT -> {
                        out("  timeout: no result after ${to / 1000} s, the shell process was killed (the last line above is where it got stuck)")
                        if (m != null) out("RESULT|$nm|$tier|TIMEOUT")
                        noteFail("timeout after ${to / 1000} s (${m?.name ?: "header"} · ${tierName(tier)}, shell)")
                        if (tier.contains("npu")) npuHung = true
                    }
                    rc != 0 && m != null -> { out("  shell process exited unexpectedly, rc=$rc"); out("RESULT|$nm|$tier|CRASH"); noteFail("shell process exited unexpectedly, rc=$rc (${m.name} · ${tierName(tier)})") }
                    else -> if (m != null) out("  (this check took %.1f s in the shell)".format((System.currentTimeMillis() - t1) / 1000.0))
                }
            }
            Probe.summary9(all.drop(start), "shell process").forEach(::out)
        }
    }

    /** qnntest-8: unpacks the synthesizers with random weights from assets/tier, copies missing feature models from MicMask first, then stress-tests the three tiers in the shell process at real-time pace */
    private fun tierStress() {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            val tierDir = File(getExternalFilesDir(null), "tier").also { it.mkdirs() }
            for (n in assets.list("tier").orEmpty()) {
                val dst = File(tierDir, n)
                if (!dst.isFile) assets.open("tier/$n").use { i -> dst.outputStream().use { i.copyTo(it) } }
            }
            if (!File(modelDir, "hubert_dyn8.onnx").isFile || !File(modelDir, "rmvpe_q8.onnx").isFile) {
                out("First copying the feature models from ${Probe.MM_DIR}…")
                sh("for f in hubert_dyn8.onnx rmvpe_q8.onnx; do [ -f '${Probe.MM_DIR}'/\$f ] && cp '${Probe.MM_DIR}'/\$f '$modelDir/' && echo copied \$f; done") { out(it) }
            }
            out("Starting the stress test: keep the screen on; you can switch to another app meanwhile to see how it does in the background; don't stop Shizuku before the end.")
            val apk = applicationInfo.sourceDir
            val cmd = "export LD_LIBRARY_PATH='$libDir'; CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin " +
                "com.taocrypt.micmask.perftest.ShellProbe stress '$modelDir' '$tierDir' 60 4 3"
            val rc = sh(cmd) { out(it) }
            if (rc != 0) { out("shell process exited unexpectedly, rc=$rc"); noteFail("shell process exited unexpectedly, rc=$rc") }
            out("Stress test finished, tap Copy log and send it to the developer.")
        }
    }
}
