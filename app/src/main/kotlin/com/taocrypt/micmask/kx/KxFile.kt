package com.taocrypt.micmask.kx

/**
 * kX 'save settings' file (.kx): GBK-encoded INI. In [pgm_N]: guid / name / flag / p0..pn / conn_<input register of this plugin>=<source pgm> <source register>,
 * in [microcode] mc_i = the i-th pgm executed. The file contains no microcode itself, it only references plugins by GUID.
 */
class KxPgm(val id: Int, val guid: String, val name: String, val flag: Int, val params: IntArray, val conns: Map<Int, KxSrc>)

class KxDoc(val device: String, val pgms: List<KxPgm>, val order: List<Int>) {
    /** Plugins sorted in execution order (those not listed in [microcode] go last) */
    val ordered: List<KxPgm> get() {
        val byId = pgms.associateBy { it.id }
        val out = order.mapNotNull { byId[it] }.toMutableList()
        pgms.forEach { if (it !in out) out += it }
        return out
    }
}

object KxFile {
    const val MAX_BYTES = 2 shl 20

    private fun num(s: String): Long? {
        val t = s.trim()
        return runCatching { if (t.startsWith("0x") || t.startsWith("0X")) t.substring(2).toLong(16) else if (t.startsWith("-0x")) -t.substring(3).toLong(16) else t.toLong() }.getOrNull()
    }

    fun decode(bytes: ByteArray): String {
        // BOM / UTF-8 are recognised first, otherwise GBK (default encoding kX saves with on Chinese systems)
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        val utf8 = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        if (utf8 != null) return utf8
        return String(bytes, charset("GBK"))
    }

    fun parse(bytes: ByteArray): KxDoc {
        require(bytes.size <= MAX_BYTES) { "too large" }
        return parseText(decode(bytes))
    }

    fun parseText(text: String): KxDoc {
        val secs = LinkedHashMap<String, LinkedHashMap<String, String>>()
        var cur: LinkedHashMap<String, String>? = null
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith(";")) continue
            if (l.startsWith("[") && l.endsWith("]")) { cur = LinkedHashMap(); secs[l.substring(1, l.length - 1).trim().lowercase()] = cur; continue }
            val eq = l.indexOf('=')
            if (eq > 0 && cur != null) cur[l.substring(0, eq).trim().lowercase()] = l.substring(eq + 1).trim()
        }
        val pgms = ArrayList<KxPgm>()
        for ((k, v) in secs) {
            if (!k.startsWith("pgm_")) continue
            val id = k.substring(4).toIntOrNull() ?: continue
            val guid = v["guid"]?.lowercase() ?: continue
            if (!Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(guid)) continue
            var n = 0; while (v.containsKey("p$n")) n++
            val ps = IntArray(n) { (num(v["p$it"]!!) ?: 0L).toInt() }
            val conns = HashMap<Int, KxSrc>()
            for ((ck, cv) in v) if (ck.startsWith("conn_")) {
                val reg = runCatching { ck.substring(5).toInt(16) }.getOrNull() ?: continue
                val f = cv.split(Regex("\\s+"))
                if (f.size < 2) continue
                val src = num(f[0])?.toInt() ?: continue; val sn = num(f[1])?.toInt() ?: continue
                conns[reg] = KxSrc(if (src < 0) -1 else src, sn)
            }
            pgms += KxPgm(id, guid, v["name"].orEmpty().take(64), (num(v["flag"] ?: "3") ?: 3L).toInt(), ps, conns)
            if (pgms.size > 255) break
        }
        val mc = secs["microcode"].orEmpty()
        val order = mc.entries.filter { it.key.startsWith("mc_") }.sortedBy { it.key.substring(3).toIntOrNull() ?: 0 }.mapNotNull { num(it.value)?.toInt() }
        val device = secs["general"]?.get("device_0").orEmpty()
        // test13: in conn_xx=-1 0xN, N is the chip's raw physical register number (not kX's 0x2xxx number), converted according to the chip in [General] device_0
        val k1 = is10k1(device)
        val fixed = pgms.map { pg ->
            if (pg.conns.values.none { it.pgm < 0 && it.num in 0 until 0x2000 }) pg
            else KxPgm(pg.id, pg.guid, pg.name, pg.flag, pg.params, pg.conns.mapValues { (_, c) -> if (c.pgm < 0) KxSrc(-1, physReg(c.num, k1)) else c })
        }
        return KxDoc(device, fixed, order)
    }

    /** device_0 looks like 「SB0350 10k2 [c000]」 or 「SB0060 10k1 [b000]」; 10k1 only when it says 10k1, everything else (including unreadable) is 10k2 */
    fun is10k1(device: String): Boolean = Regex("(?i)\\b10k1\\b").containsMatchIn(device)

    /**
     * Raw physical register number → kX number (per kX dsp.h: KX_FX 10k2 0x00–0x3f / 10k1 0x00–0x0f; KX_IN 10k2 0x40+ / 10k1 0x10+;
     * KX_OUT 10k2 0x60+ / 10k1 0x20+). Values that are already kX numbers (≥ 0x2000) or outside these ranges are returned unchanged.
     */
    fun physReg(n: Int, k1: Boolean): Int = when {
        n >= 0x2000 || n < 0 -> n
        k1 && n < 0x10 -> KxConst.KX_FX(n)
        k1 && n < 0x20 -> KxConst.KX_IN(n - 0x10)
        k1 && n < 0x30 -> KxConst.KX_OUT(n - 0x20)
        !k1 && n < 0x40 -> KxConst.KX_FX(n)
        !k1 && n < 0x60 -> KxConst.KX_IN(n - 0x40)
        !k1 && n < 0x80 -> KxConst.KX_OUT(n - 0x60)
        else -> n
    }
}
