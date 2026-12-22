package com.taocrypt.micmask.perftest

import java.io.File

/** Build without LiteRT (the default): the qnntest-9 tiers aren't available. To build with LiteRT: -PperftestLitert=true */
object LiteRtProbe {
    const val AVAILABLE = false
    const val VERSION_NAME = "no LiteRT"
    fun header(out: (String) -> Unit, libDir: String?) { out("LiteRT: not in this package (build with -PperftestLitert=true)") }
    fun runOne9(f: File, tier: String, libDir: String?, cacheRoot: File, out: (String) -> Unit) {
        out("  no LiteRT in this package, skipped"); out("RESULT|${f.name}|$tier|FAIL"); out("RESULT9|${f.name}|$tier|FAIL")
    }
}
