/*
 * MicMask — GPL-3.0-or-later
 *
 * In-process audio supply (Zygisk module): hard deny list of critical system processes. Kept in sync with the module loader (kDenyExact / kDenyPrefix in tools/magisk-module/native/loader.cpp):
 * The loader never loads into these processes, whatever the whitelist says; the app does not list them in the whitelist UI (already-selected ones are flagged in red) and also strips them when writing targets.txt.
 * Reason: in-process supply loads code into the target process and hooks audio capture reads; a crash in a resident system process means a boot hang / no way back to the launcher /
 * RescueParty repeated restarts leading to recovery mode with a "factory reset" prompt. These processes are not recording apps that need voice changing anyway.
 *
 * Pure logic (no Android dependency, no tr() calls), with JVM unit test ZygDenyTest.
 */
package com.taocrypt.micmask.inject

object ZygDeny {
    /** Exact match (package or process name) -> reason (for logs / docs, not shown in the UI) */
    val EXACT: Map<String, String> = linkedMapOf(
        "android" to "framework package (uid 1000)",
        "com.android.systemui" to "status bar / lock screen / navigation: a crash loop triggers RescueParty, which reboots into recovery mode",
        "com.android.settings" to "system settings: must open when something goes wrong",
        "com.android.phone" to "phone / baseband services",
        "com.android.server.telecom" to "call management",
        "com.android.permissioncontroller" to "permission dialogs (needed for the first screen after boot and for permissions)",
        "com.google.android.permissioncontroller" to "permission dialogs (GMS version)",
        "com.android.networkstack" to "network stack, always running",
        "com.google.android.networkstack" to "network stack, always running (GMS version)",
        "com.android.bluetooth" to "Bluetooth, always running",
        "com.android.nfc" to "NFC, always running",
        "com.android.se" to "secure element, always running",
        "com.google.android.gsf" to "Google Services Framework (always running)",
        "com.android.vending" to "Play Store (GMS always needs it)",
        // Launchers: crash loop = no way back to the launcher; the UI also filters dynamically by all HOME apps on this device (homePkgs)
        "com.android.launcher" to "launcher", "com.android.launcher2" to "launcher", "com.android.launcher3" to "launcher",
        "com.google.android.apps.nexuslauncher" to "launcher (Pixel)", "com.miui.home" to "launcher (Xiaomi)",
        "com.mi.android.globallauncher" to "launcher (Xiaomi international)", "com.oppo.launcher" to "launcher (OPPO)",
        "com.coloros.launcher" to "launcher (ColorOS)", "net.oneplus.launcher" to "launcher (OnePlus)",
        "com.bbk.launcher2" to "launcher (vivo)", "com.huawei.android.launcher" to "launcher (Huawei)",
        "com.hihonor.android.launcher" to "launcher (Honor)", "com.sec.android.app.launcher" to "launcher (Samsung)",
        "com.transsion.hilauncher" to "launcher (Transsion)", "com.zui.launcher" to "launcher (Lenovo ZUI)",
        "com.meizu.flyme.launcher" to "launcher (Meizu)",
    )

    /** Prefix match (all processes of that package) */
    val PREFIX: Map<String, String> = linkedMapOf(
        "com.google.android.gms" to "Google Play services and all its processes (.persistent / .unstable and so on)",
        "com.google.process." to "shared GMS processes (gapps / location and so on)",
        "com.android.providers." to "system content providers (media library, settings, contacts…), every app depends on them",
        "android.process." to "android.process.acore / android.process.media",
    )

    /** Package names of all launcher (HOME) apps on this device: filled in once at app start (used for UI filtering and for writing the whitelist) */
    @Volatile var homePkgs: Set<String> = emptySet()

    /** [name] is a package or process name (a.b.c / a.b.c:remote); true = critical system process that is not loaded into even if whitelisted */
    fun isCritical(name: String, home: Set<String> = homePkgs): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        // round5: allowlist entries may have a user (package@userId); decided by the package name
        val base = n.substringBefore(':').substringBefore('@')
        if (base in EXACT || n in EXACT || base in home) return true
        return PREFIX.keys.any { base.startsWith(it) }
    }

    /** Reason for a critical system process; null if it is not one */
    fun reason(name: String, home: Set<String> = homePkgs): String? {
        val base = name.trim().substringBefore(':').substringBefore('@')
        EXACT[base]?.let { return it }
        PREFIX.entries.firstOrNull { base.startsWith(it.key) }?.let { return it.value }
        return if (base in home) "launcher (HOME app of this phone)" else null
    }

    /** Strip critical system processes before writing targets.txt */
    fun allowed(pkgs: Collection<String>, home: Set<String> = homePkgs): List<String> = pkgs.filter { !isCritical(it, home) }

    /** Selected entries that are denied (for UI hints) */
    fun rejected(pkgs: Collection<String>, home: Set<String> = homePkgs): List<String> = pkgs.filter { isCritical(it, home) }
}
