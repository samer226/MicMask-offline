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
    /** Exact match (package or process name) -> reason (for logs / docs, Chinese, not translated in the UI) */
    val EXACT: Map<String, String> = linkedMapOf(
        "android" to "框架包（uid 1000）",
        "com.android.systemui" to "状态栏 / 锁屏 / 导航：崩溃循环会触发 RescueParty 重启并进恢复模式",
        "com.android.settings" to "系统设置：出问题时要能打开",
        "com.android.phone" to "电话 / 基带服务",
        "com.android.server.telecom" to "通话管理",
        "com.android.permissioncontroller" to "权限弹窗（开机首屏与授权依赖）",
        "com.google.android.permissioncontroller" to "权限弹窗（GMS 版）",
        "com.android.networkstack" to "网络栈常驻进程",
        "com.google.android.networkstack" to "网络栈常驻进程（GMS 版）",
        "com.android.bluetooth" to "蓝牙常驻进程",
        "com.android.nfc" to "NFC 常驻进程",
        "com.android.se" to "安全元件常驻进程",
        "com.google.android.gsf" to "Google 服务框架（常驻）",
        "com.android.vending" to "Play 商店（GMS 常驻依赖）",
        // Launchers: crash loop = no way back to the launcher; the UI also filters dynamically by all HOME apps on this device (homePkgs)
        "com.android.launcher" to "桌面", "com.android.launcher2" to "桌面", "com.android.launcher3" to "桌面",
        "com.google.android.apps.nexuslauncher" to "桌面（Pixel）", "com.miui.home" to "桌面（小米）",
        "com.mi.android.globallauncher" to "桌面（小米国际）", "com.oppo.launcher" to "桌面（OPPO）",
        "com.coloros.launcher" to "桌面（ColorOS）", "net.oneplus.launcher" to "桌面（一加）",
        "com.bbk.launcher2" to "桌面（vivo）", "com.huawei.android.launcher" to "桌面（华为）",
        "com.hihonor.android.launcher" to "桌面（荣耀）", "com.sec.android.app.launcher" to "桌面（三星）",
        "com.transsion.hilauncher" to "桌面（传音）", "com.zui.launcher" to "桌面（联想 ZUI）",
        "com.meizu.flyme.launcher" to "桌面（魅族）",
    )

    /** Prefix match (all processes of that package) */
    val PREFIX: Map<String, String> = linkedMapOf(
        "com.google.android.gms" to "Google Play 服务及其所有进程（.persistent / .unstable 等）",
        "com.google.process." to "GMS 共享进程（gapps / location 等）",
        "com.android.providers." to "系统内容提供者（媒体库、设置、通讯录…），各应用都依赖",
        "android.process." to "android.process.acore / android.process.media",
    )

    /** Package names of all launcher (HOME) apps on this device: filled in once at app start (used for UI filtering and for writing the whitelist) */
    @Volatile var homePkgs: Set<String> = emptySet()

    /** [name] is a package or process name (a.b.c / a.b.c:remote); true = critical system process that is not loaded into even if whitelisted */
    fun isCritical(name: String, home: Set<String> = homePkgs): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val base = n.substringBefore(':')
        if (base in EXACT || n in EXACT || base in home) return true
        return PREFIX.keys.any { base.startsWith(it) }
    }

    /** Reason for a critical system process; null if it is not one */
    fun reason(name: String, home: Set<String> = homePkgs): String? {
        val base = name.trim().substringBefore(':')
        EXACT[base]?.let { return it }
        PREFIX.entries.firstOrNull { base.startsWith(it.key) }?.let { return it.value }
        return if (base in home) "桌面（本机 HOME 应用）" else null
    }

    /** Strip critical system processes before writing targets.txt */
    fun allowed(pkgs: Collection<String>, home: Set<String> = homePkgs): List<String> = pkgs.filter { !isCritical(it, home) }

    /** Selected entries that are denied (for UI hints) */
    fun rejected(pkgs: Collection<String>, home: Set<String> = homePkgs): List<String> = pkgs.filter { isCritical(it, home) }
}
