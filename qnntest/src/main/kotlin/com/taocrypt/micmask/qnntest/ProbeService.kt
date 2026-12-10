package com.taocrypt.micmask.qnntest

import android.app.Service
import android.content.Intent
import android.os.IBinder
import java.io.File

/** App process test: runs in a separate :probe process and writes results to a file line by line; it kills itself after each item, so a crash does not affect the UI */
class ProbeService : Service() {
    // Bound with bindService(BIND_IMPORTANT): the process gets foreground scheduling together with the foreground Activity and is not pushed onto the little cores
    override fun onBind(intent: Intent?): IBinder? { if (intent != null) run(intent); return android.os.Binder() }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { if (intent != null) run(intent); return START_NOT_STICKY }
    private fun run(intent: Intent) {
        // The DSP side finds the skel through ADSP_LIBRARY_PATH, which must be set in this process
        runCatching { android.system.Os.setenv("ADSP_LIBRARY_PATH", "${applicationInfo.nativeLibraryDir};/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp", true) }
        val logFile = File(intent.getStringExtra("log") ?: return)
        val model = intent.getStringExtra("model"); val tier = intent.getStringExtra("tier") ?: "cpu"
        Thread {
            val w = logFile.bufferedWriter()
            val out: (String) -> Unit = { synchronized(w) { w.write(it); w.newLine(); w.flush() } }
            try {
                out("PID|${android.os.Process.myPid()}")
                if (model == null) Probe.header(out, "App 进程")
                else if (Probe.TIERS6.any { it.first == tier } && intent.getBooleanExtra("q6", false)) Probe.runOne6(File(model), tier, intent.getStringExtra("qnn"), intent.getStringExtra("qnn_noprep"), out)
                else Probe.runOne(File(model), tier, out)
            } catch (t: Throwable) { out("exception: $t") }
            out("END"); w.close()
            android.os.Process.killProcess(android.os.Process.myPid())
        }.start()
    }
}
