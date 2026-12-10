/*
 * MicMask — GPL-3.0-or-later
 *
 * Pure logic of the module's anti-bootloop rescue (2.1.4): parse the RESCUE.txt / state.txt / status the module hands to the app, decide whether to show a prompt,
 * and build the su commands for "per-item recovery". No Android dependency, no tr() calls; covered by the JVM unit test ModuleRescueTest.
 *
 * Module side (tools/magisk-module):
 *  - post-fs-data.sh: if the previous boot did not finish (stuck for >= 45 s, or the watchdog rebooted, or system_server / zygote restarted >= 2 times) ->
 *    from normal / partial, "soft-disable" to mode=soft (skip_mount + zygisk -> zygisk.off); if it fails again in soft -> mode=hard (disable)
 *  - diag-export.sh: copies RESCUE.txt, state.txt etc. into the app's DE private directory files/module-diag/
 *  - /dev/micmask/status has mode= (and rescue=<time> in soft / partial)
 */
package com.taocrypt.micmask.inject

object ModuleRescueInfo {
    const val MOD_DIR = "/data/adb/modules/micmask_privapp"
    const val DIAG_DIR = "/data/adb/micmask/diag"

    /** One rescue record (RESCUE.txt) */
    data class Rescue(
        val time: String,
        val epoch: Long,
        /** Level it was lowered to at rescue time: soft / hard */
        val mode: String,
        /** Guessed cause: privapp-allowlist / micmask-zygisk / zygisk-env / system_server-crash / watchdog-loop / unknown */
        val reason: String,
        val manager: String,
        val incident: String,
    )

    enum class Kind { PRIV, ZYG, ALL }

    fun kv(text: String): Map<String, String> = text.lineSequence().mapNotNull { l ->
        val i = l.indexOf('='); if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim()
    }.toMap()

    fun parseRescue(text: String?): Rescue? {
        if (text.isNullOrBlank()) return null
        val m = kv(text)
        val mode = m["mode"].orEmpty()
        if (mode != "soft" && mode != "hard") return null
        return Rescue(m["time"].orEmpty(), m["epoch"]?.toLongOrNull() ?: 0L, mode, m["reason"].orEmpty().ifEmpty { "unknown" },
            m["manager"].orEmpty(), m["incident"].orEmpty())
    }

    /**
     * Current module state: /dev/micmask/status (this boot, only while the module is running) takes priority, otherwise state.txt in the DE directory (exported after boot completes;
     * for a full disable it is exported by post-fs-data). normal / soft / partial / hard; if neither can be read -> "" (new module not installed).
     */
    fun currentMode(status: String?, stateTxt: String?): String {
        kv(status.orEmpty())["mode"]?.takeIf { it.isNotEmpty() }?.let { return it }
        return kv(stateTxt.orEmpty())["mode"].orEmpty()
    }

    /** Whether to show a prompt at startup: there is a rescue record newer than the last one read, and the module is still not normal (no prompt once the user has restored everything) */
    fun shouldPrompt(r: Rescue?, seenEpoch: Long, mode: String): Boolean =
        r != null && r.epoch > seenEpoch && mode != "normal" && mode != ""

    /** su script for per-item recovery; output contains MM_OK mode=<new state>, or MM_NOMOD if the module directory is missing. Takes effect after a reboot. */
    fun restoreScript(kind: Kind): String = buildString {
        append("M=$MOD_DIR; S=$DIAG_DIR/state; ")
        append("[ -d \$M ] || { echo MM_NOMOD; exit 0; }; ")
        append("rm -f \$M/disable; ")
        if (kind == Kind.PRIV || kind == Kind.ALL) append("rm -f \$M/skip_mount; ")
        if (kind == Kind.ZYG || kind == Kind.ALL) append("if [ -d \$M/zygisk.off ] && [ ! -d \$M/zygisk ]; then mv \$M/zygisk.off \$M/zygisk; fi; ")
        append("if [ ! -f \$M/skip_mount ] && [ ! -d \$M/zygisk.off ]; then m=normal; else m=partial; fi; ")
        append("if [ -f \$S ]; then sed -i \"s/^mode=.*/mode=\$m/; s/^fail=.*/fail=0/\" \$S; fi; ")
        append("echo MM_OK mode=\$m")
    }

    /** New state after recovery; failure -> null */
    fun parseRestore(out: String): String? = Regex("MM_OK mode=(\\w+)").find(out)?.groupValues?.get(1)

    /** Use su to bundle the full diagnostics (including the boot logs shipped with KernelSU / APatch) to stdout */
    const val PULL_SCRIPT = "cd /data/adb 2>/dev/null || exit 1; L=''; for p in micmask/diag ksu/log ap/log; do [ -e \$p ] && L=\"\$L \$p\"; done; " +
        "[ -n \"\$L\" ] || exit 1; tar -czf - \$L 2>/dev/null"
}
