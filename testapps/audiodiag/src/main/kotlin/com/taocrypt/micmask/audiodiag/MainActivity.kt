package com.taocrypt.micmask.audiodiag

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * MicMask audio injection diagnostics:
 *  1. The app process (foreground Activity) builds an ordinary USAGE_MEDIA AudioTrack as a baseline;
 *  2. Via Shizuku, starts app_process with shell identity to run [ShellDiag], batch-testing the various combinations of injection track;
 *  3. Optional: temporarily disable Android 17 audio hardening and test again; whether it succeeds or not, enable is restored afterwards;
 *  4. The report can be copied, shared as txt, or saved to Download/MicMask/; the very top of the report is a summary of the "working combinations".
 */
class MainActivity : Activity() {
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var hardenBox: CheckBox
    private val sb = StringBuilder()
    private val results = ArrayList<Triple<String, String, String>>() // round, id, status|description
    private val descs = LinkedHashMap<String, String>() // id → group｜description
    @Volatile private var summary = ""
    @Volatile private var busy = false
    private var savedUri: Uri? = null
    private val prefs by lazy { getSharedPreferences("diag", 0) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 48, 24, 24) }
        fun btn(t: String, parent: ViewGroup = root, f: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { f() } }
            .also { parent.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).takeIf { parent !== root } ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        root.addView(TextView(this).apply {
            textSize = 13f
            text = "Purpose: finding out why MicMask's injection channel (the AudioPolicy injection track) can't be created. Shizuku must be running and allowed. Takes about 2–4 minutes (about 48 checks, at most 15 seconds each); keep the screen on and this app in the foreground. This tool doesn't record and doesn't play anything you can hear."
        })
        hardenBox = CheckBox(this).apply {
            text = "Switch audio hardening off for a moment and test again\n⚠️ Changes a system setting for a moment: first runs cmd audio set-enable-hardening disable, and afterwards, whatever the result, cmd audio set-enable-hardening enable to restore it."
            textSize = 12f
        }
        root.addView(hardenBox)
        btn("Start") { start() }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(row)
        btn("Copy", row) { copy() }
        btn("Share txt", row) { share() }
        btn("Save to Download", row) { save()?.let { toast("Saved to Download/MicMask/") } }
        log = TextView(this).apply { textSize = 10.5f; setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE }
        scroll = ScrollView(this).apply { addView(log) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        out("Tap 'Start diagnosis'.")
        // The last diagnosis was killed midway and hardening was not restored: restore it first on entry
        if (prefs.getBoolean("hardeningPending", false)) Thread { restorePending() }.start()
    }

    private fun out(s: String) = runOnUiThread {
        sb.append(s).append('\n'); log.text = sb
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }
    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }

    // ------------------------------------------------------------------ Shizuku

    private fun shizukuOk(): Boolean {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!running) { toast("Shizuku isn't running"); out("Shizuku is not running: start the service in the Shizuku app first."); return false }
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!granted) {
            out("Requesting Shizuku permission; tap 'Start diagnosis' again once granted.")
            runCatching {
                Shizuku.addRequestPermissionResultListener(object : Shizuku.OnRequestPermissionResultListener {
                    override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                        Shizuku.removeRequestPermissionResultListener(this)
                        out(if (grantResult == PackageManager.PERMISSION_GRANTED) "Shizuku permission granted, you can start the diagnosis." else "Shizuku permission denied.")
                    }
                })
                Shizuku.requestPermission(17)
            }
        }
        return granted
    }

    /** Run a command as shell identity (newProcess is private in Shizuku API 13, called via reflection), callback per line, returns the exit code */
    private fun sh(cmd: String, timeoutMs: Long = 30_000, line: (String) -> Unit): Int {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
        val dog = Thread { try { Thread.sleep(timeoutMs); line("(timeout after ${timeoutMs / 1000}s, stopped)"); p.destroy() } catch (_: InterruptedException) {} }
        dog.isDaemon = true; dog.start()
        try { p.inputStream.bufferedReader().forEachLine(line) } catch (t: Throwable) { line("(error reading the output: $t)") }
        val rc = p.waitFor(); dog.interrupt(); return rc
    }
    private fun shText(cmd: String): String = StringBuilder().also { b -> runCatching { sh(cmd) { b.append(it).append('\n') } }.onFailure { b.append("(failed: $it)") } }.toString().trimEnd()

    // ------------------------------------------------------------------ flow

    private fun start() {
        if (busy) { toast("Still running, please wait"); return }
        if (!shizukuOk()) return
        busy = true; savedUri = null
        val harden = hardenBox.isChecked
        runOnUiThread { sb.setLength(0); log.text = "" }
        synchronized(results) { results.clear(); descs.clear() }
        summary = ""
        Thread {
            try { runDiag(harden) } catch (t: Throwable) { out("diagnosis error: ${android.util.Log.getStackTraceString(t)}") }
            finally {
                summary = runCatching { buildSummary() }.getOrElse { "(couldn't create the summary: $it)\n" }
                out("\nDiagnosis finished. You can 'Copy', 'Share txt' or 'Save to Download'.")
                runOnUiThread { log.text = report(); scroll.post { scroll.fullScroll(ScrollView.FOCUS_UP) } }
                busy = false
                toast("Finished")
            }
        }.start()
    }

    private fun runDiag(harden: Boolean) {
        out("MicMask audio injection diagnostic report (audiodiag ${packageManager.getPackageInfo(packageName, 0).versionName})")
        out("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
        out("")
        out("== Device ==")
        out("Model: ${Build.MANUFACTURER} ${Build.MODEL} (brand ${Build.BRAND}, device ${Build.DEVICE}, product ${Build.PRODUCT})")
        out("SoC: " + (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else "(API<31)") + "; hardware ${Build.HARDWARE}; board ${Build.BOARD}")
        out("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}, security patch ${Build.VERSION.SECURITY_PATCH})")
        out("ro.build.fingerprint: ${Build.FINGERPRINT}")
        out("ro.build.display.id: ${Build.DISPLAY}")
        out("")
        out("== Shizuku ==")
        out("Running: ${runCatching { Shizuku.pingBinder() }.getOrElse { "error $it" }}")
        out("Service version: ${runCatching { Shizuku.getVersion() }.getOrElse { "unavailable $it" }}; patch version: ${runCatching { Shizuku.getServerPatchVersion() }.getOrElse { "unavailable" }}")
        out("Service uid: ${runCatching { Shizuku.getUid() }.getOrElse { "unavailable $it" }} (2000=shell, 0=root)")
        out("This app authorized: ${runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrElse { false }}")
        out("SELinux context: ${runCatching { Shizuku.getSELinuxContext() }.getOrElse { "unavailable" }}")
        out("")
        out("== Permission check (shell side, dumpsys package com.android.shell) ==")
        out(shText("dumpsys package com.android.shell | grep -E 'MODIFY_AUDIO_ROUTING|CAPTURE_AUDIO_OUTPUT|RECORD_AUDIO|MODIFY_AUDIO_SETTINGS' | sed 's/^ *//' | sort -u | head -n 20").ifEmpty { "(no match)" })
        out("(checkPermission results inside the shell process are in the shell environment section below)")
        out("")

        val wxUid = runCatching { packageManager.getApplicationInfo("com.tencent.mm", 0).uid }.getOrNull()
        val targetUid = wxUid ?: applicationInfo.uid
        out("Target uid: $targetUid (${if (wxUid != null) "com.tencent.mm" else "WeChat not found, using this app's own uid"})")
        out("")

        // app process baseline
        out("### [APP-MEDIA] Baseline: ordinary USAGE_MEDIA AudioTrack in the app process (foreground Activity)")
        val app = appMediaTrack()
        out("  $app")
        record("normal", "APP-MEDIA|$app")
        out("")

        // round 1: normal
        runShell(targetUid, "normal")

        if (harden) {
            out("")
            out("================ Test again with audio hardening temporarily disabled ================")
            out("State before disabling (dumpsys audio | grep -i harden):")
            out(shText("dumpsys audio | grep -i -E 'harden' | head -n 30").ifEmpty { "(no match)" })
            prefs.edit().putBoolean("hardeningPending", true).commit()
            try {
                var rc = -1
                val o = StringBuilder()
                runCatching { rc = sh("cmd audio set-enable-hardening disable") { o.append(it).append('\n') } }.onFailure { o.append("Error: $it") }
                out("Ran cmd audio set-enable-hardening disable → rc=$rc ${o.toString().trim()}")
                out("State after disabling:")
                out(shText("dumpsys audio | grep -i -E 'harden' | head -n 30").ifEmpty { "(no match)" })
                runShell(targetUid, "hardening off")
            } finally {
                restoreHardening()
            }
        }

        // summary
        out("")
        out("================ Summary ================")
        synchronized(results) {
            for ((round, id, r) in results) out("[$round] $id → ${r.lineSequence().first().take(200)}")
            val ok = results.count { it.third.startsWith("OK") }
            val part = results.count { it.third.startsWith("PART") }
            out("Total ${results.size} items, succeeded $ok, initialized but write abnormal $part, failed/timed out ${results.size - ok - part}")
        }
    }

    private fun record(round: String, raw: String) {
        // raw = id|status|description
        val p = raw.split('|', limit = 3)
        synchronized(results) { results.add(Triple(round, p.getOrElse(0) { "?" }, p.drop(1).joinToString("｜"))) }
    }

    private fun runShell(targetUid: Int, round: String) {
        val apk = applicationInfo.sourceDir
        val cmd = "CLASSPATH='$apk' app_process -Djava.class.path='$apk' /system/bin --nice-name=micmask-audiodiag " +
            "com.taocrypt.micmask.audiodiag.ShellDiag $targetUid $packageName '$round' ${applicationInfo.uid}"
        var sawEnd = false
        val rc = runCatching {
            sh(cmd, timeoutMs = 1_200_000) { l ->
                when {
                    l.startsWith("RESULT|") -> record(round, l.removePrefix("RESULT|"))
                    l.startsWith("DESC|") -> l.removePrefix("DESC|").split('|', limit = 2).let { synchronized(results) { descs[it[0]] = it.getOrElse(1) { "" } } }
                    else -> out(l)
                }
                if (l.contains("ended ==")) sawEnd = true
            }
        }.getOrElse { out("failed to start the shell process: ${android.util.Log.getStackTraceString(it)}"); -1 }
        if (rc != 0 || !sawEnd) {
            out("shell process exit code $rc (${if (sawEnd) "ended normally" else "did not end normally"})")
            if (!sawEnd) record(round, "SHELL-EXIT|FAIL|the shell check process exited unexpectedly, rc=$rc")
        }
    }

    private fun restoreHardening() {
        var rc = -1
        val o = StringBuilder()
        runCatching { rc = sh("cmd audio set-enable-hardening enable") { o.append(it).append('\n') } }.onFailure { o.append("Error: $it") }
        out("Restore: ran cmd audio set-enable-hardening enable → rc=$rc ${o.toString().trim()}")
        out("State after restore:")
        out(shText("dumpsys audio | grep -i -E 'harden' | head -n 30").ifEmpty { "(no match)" })
        if (rc == 0) prefs.edit().putBoolean("hardeningPending", false).commit()
        else out("⚠️ The restore command did not return 0. The next time this app is opened it will retry automatically; you can also run manually in a shell: cmd audio set-enable-hardening enable")
    }

    private fun restorePending() {
        if (!runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) {
            out("⚠️ The last diagnosis temporarily disabled audio hardening but did not get to restore it. Start Shizuku and grant permission, then reopen this app; it will restore automatically.")
            return
        }
        out("The audio hardening temporarily disabled by the last diagnosis was not restored; restoring now:")
        restoreHardening()
    }

    private fun appMediaTrack(): String {
        var t: AudioTrack? = null
        return try {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val fmt = AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            t = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(3840)).build()
            val st = t.state
            if (st != AudioTrack.STATE_INITIALIZED) return "FAIL|state=$st not initialized"
            t.play()
            val w = t.write(ShortArray(48000 / 50 * 2), 0, 48000 / 50 * 2)
            Thread.sleep(60)
            "OK|state=$st playState=${t.playState} write=$w"
        } catch (e: Throwable) {
            "FAIL|" + android.util.Log.getStackTraceString(e).trimEnd().replace("\n", "\n    ")
        } finally { runCatching { t?.stop() }; runCatching { t?.release() } }
    }

    // ------------------------------------------------------------------ export

    private fun report(): String = if (summary.isEmpty()) sb.toString() else summary + "\n" + sb.toString()

    /** Summary at the very top of the report: working combinations (injection track initialized OK and writes fine), partial successes, usage comparison, per-round stats */
    private fun buildSummary(): String {
        val b = StringBuilder()
        val rs = synchronized(results) { ArrayList(results) }
        val ds = synchronized(results) { HashMap(descs) }
        fun inj(id: String) = id.startsWith("SRC-") || id.startsWith("MAN-")
        fun line(r: Triple<String, String, String>) = "  [${r.first}] ${r.second}\n      ${ds[r.second] ?: ""}\n      → ${r.third.lineSequence().first().take(200)}"
        b.append("================ Combinations that work (injection track initialized and writable) ================\n")
        val ok = rs.filter { inj(it.second) && it.third.startsWith("OK") }
        if (ok.isEmpty()) b.append("  None: no injection combination gave a track that can be written to.\n")
        else ok.forEach { b.append(line(it)).append('\n') }
        val part = rs.filter { inj(it.second) && it.third.startsWith("PART") }
        if (part.isNotEmpty()) {
            b.append("\n-- Initialized, but writing/playing failed --\n")
            part.forEach { b.append(line(it)).append('\n') }
        }
        b.append("\n-- usage comparison (AudioAttributes only) --\n")
        rs.filter { it.second.startsWith("ATTR-") }.forEach { b.append("  [${it.first}] ${it.second} (${if (it.second == "ATTR-SYS") "setSystemUsage by reflection" else "public setUsage"}) → ${it.third.lineSequence().first().take(200)}\n") }
        // hand-built items counted separately by usage
        for ((tok, name) in listOf("-SYS-" to "setSystemUsage", "-USG-" to "setUsage")) {
            val m = rs.filter { it.second.startsWith("MAN-") && it.second.contains(tok) }
            if (m.isNotEmpty()) b.append("  Hand-built with $name: ${m.size} checks, ${m.count { it.third.startsWith("OK") }} ok, ${m.count { it.third.startsWith("PART") }} partly\n")
        }
        b.append("\n-- Comparison checks --\n")
        rs.filter { it.second == "APP-MEDIA" || it.second.startsWith("S-MEDIA") }.forEach { b.append("  [${it.first}] ${it.second} → ${it.third.lineSequence().first().take(160)}\n") }
        b.append("\n-- Per round --\n")
        rs.groupBy { it.first }.forEach { (round, l) ->
            val n = l.count { inj(it.second) }
            b.append("  $round: $n injection combinations, ${l.count { inj(it.second) && it.third.startsWith("OK") }} ok, ${l.count { inj(it.second) && it.third.startsWith("PART") }} partly\n")
        }
        b.append("(full details below; the codes are explained in testapps/audiodiag/README.md)\n")
        return b.toString()
    }

    private fun copy() {
        var s = report()
        if (s.length > 400_000) { s = s.take(400_000) + "\n… (over 400,000 characters, the copy was cut; use Share txt for all of it)"; toast("The report is too long, copied only in part") }
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("MicMask audio check", s))
        toast("Copied")
    }

    /** Write to Download/MicMask/ (MediaStore, no storage permission needed), returns a content:// uri */
    private fun save(): Uri? = runCatching {
        if (busy) { toast("The check isn't finished yet"); return null }
        val name = "MicMask-audiodiag-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MicMask")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: error("MediaStore insert failed")
        contentResolver.openOutputStream(uri)!!.use { it.write(report().toByteArray()) }
        savedUri = uri
        uri
    }.getOrElse { toast("Saving failed: ${it.message}"); null }

    private fun share() {
        val uri = savedUri ?: save() ?: return
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "MicMask audio injection report")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "Share the report"))
    }
}
