/*
 * MicMask — GPL-3.0-or-later
 *
 * App side of the module's anti-boot-hang self-rescue (2.1.4): reads the diagnostics the module hands over into the DE private directory (no root needed), detects rescue events,
 * restores item by item via su, and when exporting logs pulls the full diagnostics under /data/adb via su. Pure logic is in [ModuleRescueInfo].
 */
package com.taocrypt.micmask.inject

import android.content.Context
import com.taocrypt.micmask.L
import java.io.File
import java.util.concurrent.TimeUnit

object ModuleRescue {
    /** Directory written by the module's diag-export.sh: /data/user_de/0/<package name>/files/module-diag */
    fun deDir(ctx: Context): File = File(ctx.createDeviceProtectedStorageContext().filesDir, "module-diag")

    private fun read(f: File): String? = runCatching { if (f.isFile) f.readText() else null }.getOrNull()

    fun rescue(ctx: Context): ModuleRescueInfo.Rescue? = ModuleRescueInfo.parseRescue(read(File(deDir(ctx), "RESCUE.txt")))

    /** normal / soft / partial / hard; "" if the new module is not installed */
    fun mode(ctx: Context): String = ModuleRescueInfo.currentMode(ShmSink.status(), read(File(deDir(ctx), "state.txt")))

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("module_rescue", 0)

    /** Startup check: if there is an unseen rescue event and the module is still not fully restored, return it (and write a log line) */
    fun pending(ctx: Context): ModuleRescueInfo.Rescue? = runCatching {
        val r = rescue(ctx)
        val m = mode(ctx)
        val seen = prefs(ctx).getLong("seen_epoch", 0L)
        if (r == null || !ModuleRescueInfo.shouldPrompt(r, seen, m)) null else r.also { L.w("MicMask module self-rescue: ${r.time} the last boot did not complete, module downgraded to ${r.mode} (suspected cause ${r.reason}, manager ${r.manager}, snapshot ${r.incident.ifEmpty { "-" }}); current state $m") }
    }.getOrNull()

    fun markSeen(ctx: Context, r: ModuleRescueInfo.Rescue?) {
        if (r != null) prefs(ctx).edit().putLong("seen_epoch", r.epoch).apply()
    }

    private fun su(cmd: String, timeoutSec: Long = 15): String = runCatching {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = StringBuilder()
        val t = Thread { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }.apply { start() }
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) p.destroy()
        t.join(1000)
        out.toString().trim()
    }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message}" }

    /** Item-by-item restore: on success returns the new state (normal / partial), on failure returns null plus the reason (second item). Takes effect after rebooting the phone. */
    fun restore(kind: ModuleRescueInfo.Kind): Pair<String?, String> {
        val out = su(ModuleRescueInfo.restoreScript(kind))
        val m = ModuleRescueInfo.parseRestore(out)
        L.i("MicMask module rescue: restore $kind → ${m ?: "failed"} (${out.replace('\n', ' ').take(200)})")
        return m to out
    }

    /** For log export: via su, pack /data/adb/micmask/diag (and the KernelSU / APatch boot logs) into [out], at most [maxBytes]; returns null on failure */
    fun pullFull(out: File, maxBytes: Long = 16L shl 20): File? = runCatching {
        val p = ProcessBuilder("su", "-c", ModuleRescueInfo.PULL_SCRIPT).start()
        var n = 0L
        val t = Thread {
            runCatching {
                p.inputStream.use { ins -> out.outputStream().use { os ->
                    val buf = ByteArray(64 shl 10)
                    while (true) { val k = ins.read(buf); if (k < 0) break; if (n + k > maxBytes) break; os.write(buf, 0, k); n += k }
                } }
            }
        }.apply { start() }
        if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroy()
        t.join(2000)
        if (n > 0) out else { out.delete(); null }
    }.getOrNull()
}
