/*
 * MicMask — GPL-3.0-or-later
 *
 * In-process feeding (module build 6 and later): ByteDance's apps. Same list as kByteFamily in tools/magisk-module/native/shpath.h
 * (ByteFamilyTest reads that header and compares).
 * These apps bring their own ShadowHook (inferred, not every package was checked), and a process can only have one (bytedance/android-inline-hook#109),
 * so the module doesn't start its built-in copy there: it first takes over Java recording only, and once the app's own ShadowHook is ready it borrows that for the other ways to record.
 * The app only uses the list to add a note to these apps under the in-process feeding targets.
 *
 * Plain logic (no Android, no tr()).
 */
package com.taocrypt.micmask.inject

object ByteFamily {
    /** Package prefixes: equal, or starting with it plus "." (same order as shpath.h) */
    val PREFIXES: List<String> = listOf(
        "com.ss.android",            // Douyin and its variants, Toutiao, Xigua, Dongchedi, Feishu …
        "com.bytedance",
        "com.zhiliaoapp",            // TikTok
        "com.larus",                 // Doubao
        "com.larksuite",             // Lark
        "com.dragon.read",           // Tomato Novel
        "com.xs.fm",                 // Tomato FM
        "com.lemon.lv",              // Jianying (CapCut)
        "com.phoenix.read",          // Hongguo Short Drama
    )

    /** [name] = package, process (a.b.c:remote) or list entry (a.b.c@userId) */
    fun isByteFamily(name: String): Boolean {
        val base = name.trim().substringBefore(':').substringBefore('@')
        if (base.isEmpty()) return false
        return PREFIXES.any { base == it || base.startsWith("$it.") }
    }
}
