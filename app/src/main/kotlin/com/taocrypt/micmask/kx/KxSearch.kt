package com.taocrypt.micmask.kx

/**
 * Plugin search on the expanded page of the floating mixer: matches by plugin type name (kX name / microcode name), instance name in the pack, Chinese type name and its English translation,
 * and the pinyin initials of the Chinese (case-insensitive, substring is a hit). Pure Kotlin, unit-testable.
 */
object KxSearch {
    /** Common kX plugin types → Chinese category name (the UI gets English through tr) */
    private val TYPE_ZH = listOf(
        Regex("(?i)reverb") to "混响", Regex("(?i)delay|echo") to "延迟回声", Regex("(?i)chorus") to "合唱", Regex("(?i)flang") to "镶边",
        Regex("(?i)phas") to "移相", Regex("(?i)\\beq|equali|shelf|parametric|tone|timbre") to "均衡", Regex("(?i)compress|comp\\b|dynamic") to "压缩",
        Regex("(?i)limit") to "限幅", Regex("(?i)gate") to "噪声门", Regex("(?i)gain|volume|amp\\b") to "增益", Regex("(?i)mix|mx6|fxbus") to "混音",
        Regex("(?i)wah") to "哇音", Regex("(?i)fuzz|drive|distort|tube") to "失真", Regex("(?i)pitch|shift") to "变调", Regex("(?i)3d|surround|stereo") to "立体声",
        Regex("(?i)^src$|source") to "输入源", Regex("(?i)noise") to "噪声", Regex("(?i)filter|lpf|hpf|bpf") to "滤波",
    )
    fun typeZh(name: String): String = TYPE_ZH.filter { it.first.containsMatchIn(name) }.joinToString(" ") { it.second }

    /** All text a plugin can be found by (lower case) */
    fun keys(s: KxSlot, tr: (String) -> String = { it }): List<String> {
        val type = listOfNotNull(s.def?.kxName, s.mc.name.takeIf { it.isNotBlank() }, s.name).joinToString(" ")
        val zh = typeZh(type)
        val base = listOf(type, s.instName, zh, zh.split(' ').joinToString(" ") { tr(it) }).filter { it.isNotBlank() }
        val py = base.map { initials(it) }.filter { it.isNotBlank() }
        return (base + py).map { it.lowercase() }
    }

    fun matches(s: KxSlot, q: String, tr: (String) -> String = { it }): Boolean {
        val k = q.trim().lowercase(); if (k.isEmpty()) return true
        val parts = k.split(Regex("\\s+"))
        val ks = keys(s, tr)
        return parts.all { p -> ks.any { it.contains(p) } || ks.any { it.replace(" ", "").contains(p) } }
    }

    // GB2312 level-1 Chinese characters are sorted by pinyin: boundaries of the initials (area codes), the classic method
    private val BOUND = intArrayOf(0xB0A1, 0xB0C5, 0xB2C1, 0xB4EE, 0xB6EA, 0xB7A2, 0xB8C1, 0xB9FE, 0xBBF7, 0xBFA6, 0xC0AC, 0xC2E8, 0xC4C3, 0xC5B6, 0xC5BE, 0xC6DA, 0xC8BB, 0xC8F6, 0xCBFA, 0xCDDA, 0xCEF4, 0xD1B9, 0xD4D1, 0xD7FA)
    private const val LETTERS = "abcdefghjklmnopqrstwxyz"
    private val GBK = runCatching { charset("GBK") }.getOrNull()

    /** Pinyin initials: Chinese to initials (GB2312 level-1 characters; level-2 / rare characters skipped), English and digits as is, everything else dropped. E.g. a Chinese word for reverb followed by ' Delay' → "hx delay" */
    fun initials(t: String): String {
        val b = StringBuilder()
        for (ch in t) {
            when {
                ch.code < 128 -> if (ch.isLetterOrDigit() || ch == ' ') b.append(ch.lowercaseChar())
                GBK != null && ch.code in 0x4E00..0x9FFF -> {
                    val e = ch.toString().toByteArray(GBK)
                    if (e.size == 2) {
                        val c = ((e[0].toInt() and 0xff) shl 8) or (e[1].toInt() and 0xff)
                        if (c in 0xB0A1..0xD7F9) { var i = BOUND.size - 1; while (i > 0 && c < BOUND[i]) i--; b.append(LETTERS[i]) }
                    }
                }
            }
        }
        return b.toString().trim()
    }
}
