package com.taocrypt.micmask

/**
 * Translates Chinese text that was put together outside the UI (the Shizuku shell process, exception messages, joined
 * status lines), where no single en.json key matches the whole string. Order:
 *  1. exact key;
 *  2. a templated key ("Imported {0} model files") matching the whole text; captured arguments are translated recursively;
 *  3. split on separators (newline, " · ", "；", "，", "：") and translate the parts that can be translated.
 * Untranslatable text is returned unchanged. Pure (no Android), results cached.
 */
class DynTr(private val en: Map<String, String>) {
    private class Tpl(val rx: Regex, val slots: List<Int>, val out: String)

    private val templates: List<Tpl> by lazy {
        en.entries.asSequence()
            .filter { (k, v) -> PH.containsMatchIn(k) && HAN.containsMatchIn(k) && v.isNotEmpty() }
            // most specific first: more literal text wins over a generic "{0}：{1}"
            .sortedByDescending { (k, _) -> PH.replace(k, "").length }
            .map { (k, v) ->
                val slots = ArrayList<Int>()
                val sb = StringBuilder("^")
                var last = 0
                for (m in PH.findAll(k)) {
                    sb.append(Regex.escape(k.substring(last, m.range.first)))
                    sb.append("(.+?)"); slots += m.groupValues[1].toInt()
                    last = m.range.last + 1
                }
                sb.append(Regex.escape(k.substring(last))).append('$')
                Tpl(Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL), slots, v)
            }.toList()
    }

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 1024
    }

    fun tr(s: String): String {
        if (s.isEmpty() || !HAN.containsMatchIn(s)) return s
        synchronized(cache) { cache[s] }?.let { return it }
        val r = translate(s, 0)
        synchronized(cache) { cache[s] = r }
        return r
    }

    private fun translate(s: String, depth: Int): String {
        if (!HAN.containsMatchIn(s)) return s
        en[s]?.takeIf { it.isNotEmpty() }?.let { return it }
        val lead = s.length - s.trimStart().length; val trail = s.length - s.trimEnd().length
        if (lead + trail > 0 && lead + trail < s.length) {
            val core = s.substring(lead, s.length - trail)
            en[core]?.takeIf { it.isNotEmpty() }?.let { return s.substring(0, lead) + it + s.substring(s.length - trail) }
        }
        if (depth > 3) return s
        for (t in templates) {
            val m = t.rx.matchEntire(s) ?: continue
            var out = t.out
            t.slots.forEachIndexed { gi, slot -> out = out.replace("{$slot}", translate(m.groupValues[gi + 1], depth + 1)) }
            return out
        }
        for ((sep, enSep) in SEPS) {
            if (!s.contains(sep)) continue
            val parts = s.split(sep)
            val tp = parts.map { translate(it, depth + 1) }
            if (tp != parts) return tp.joinToString(enSep)
        }
        return s
    }

    companion object {
        val HAN = Regex("[\\u4e00-\\u9fff]")
        private val PH = Regex("\\{(\\d+)\\}")
        private val SEPS = listOf("\n" to "\n", " · " to " · ", "；" to "; ", "。" to ". ", "，" to ", ", "：" to ": ")
    }
}
