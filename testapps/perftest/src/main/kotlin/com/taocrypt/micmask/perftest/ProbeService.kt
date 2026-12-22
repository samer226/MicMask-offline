package com.taocrypt.micmask.perftest

import android.app.Service
import android.content.Intent
import android.os.IBinder
import java.io.File

/** App process test: runs in a separate :probe process and writes results to a file line by line; it kills itself after each item, so a crash does not affect the UI */
class ProbeService : Service() {
    // Bound with bindService(BIND_IMPORTANT): the process gets foreground scheduling together with the foreground Activity and is not pushed onto the little cores
    // The Binder it returns lets the screen's process use linkToDeath: it knows at once when this process dies (since qnntest-9, instead of polling /proc/<pid>)
    override fun onBind(intent: Intent?): IBinder? { if (intent != null) run(intent); return android.os.Binder() }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { if (intent != null) run(intent); return START_NOT_STICKY }
    private fun run(intent: Intent) {
        // The DSP side finds the skel through ADSP_LIBRARY_PATH, which must be set in this process
        runCatching { android.system.Os.setenv("ADSP_LIBRARY_PATH", "${applicationInfo.nativeLibraryDir};/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp", true) }
        val logFile = File(intent.getStringExtra("log") ?: return)
        val model = intent.getStringExtra("model"); val tier = intent.getStringExtra("tier") ?: "cpu"
        val q9 = intent.getBooleanExtra("q9", false)
        Thread(null, {
            val w = logFile.bufferedWriter()
            val out: (String) -> Unit = { synchronized(w) { w.write(it); w.newLine(); w.flush() } }
            // uncaught Java exceptions (other threads included) also go into the log, then the process dies as usual
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { th, e ->
                runCatching { out("  uncaught exception (thread ${th.name}): $e"); e.stackTrace.take(8).forEach { out("    at $it") } }
                prev?.uncaughtException(th, e)
            }
            try {
                out("PID|${android.os.Process.myPid()}")
                out("  [:probe] start ${model?.let { File(it).name } ?: "header"} · $tier")
                if (model == null) { Probe.header(out, "app process"); if (q9) LiteRtProbe.header(out, applicationInfo.nativeLibraryDir) }
                else if (q9) LiteRtProbe.runOne9(File(model), tier, applicationInfo.nativeLibraryDir, filesDir, out)
                else if (Probe.TIERS6.any { it.first == tier } && intent.getBooleanExtra("q6", false)) Probe.runOne6(File(model), tier, intent.getStringExtra("qnn"), intent.getStringExtra("qnn_noprep"), out)
                else Probe.runOne(File(model), tier, out)
            } catch (t: Throwable) { out("exception: $t"); t.stackTrace.take(8).forEach { out("  at $it") } }
            out("END"); w.close()
            android.os.Process.killProcess(android.os.Process.myPid())
        }, "probe", 64L * 1024 * 1024).start()   // 64 MB of thread stack: rules out a stack overflow from the recursion when building the graph of a large model
    }
}
