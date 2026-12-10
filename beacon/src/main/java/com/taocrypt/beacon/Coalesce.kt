package com.taocrypt.beacon

import org.json.JSONObject

/**
 * Event coalescing (saves server D1 writes): events with the same name and identical props (both keys and values the same) are merged into one.
 *
 * - Keeps the first one's `t`; adds reserved fields to props: `_n` = count (present only when ≥2), `_te` = timestamp of the last one.
 *   The server counts by SUM(_n or 1) and uses `_te` to compute session end; the rest of the wire format is unchanged.
 * - Already merged events (carrying `_n` / `_te`) can be merged again with new events of the same group: counts add up, `_te` takes the max.
 * - Merges only within the same calendar day of the server (Beijing time, consistent with the server TZ), so counts across days are not attributed to the previous day.
 * - Built-in events in [EXCLUDED] are not merged: the server counts them separately by row count (slot/banner exposure and clicks, launch, crash).
 * - Events whose props already have [maxUserProps] or more keys are not merged: adding two more reserved keys would exceed the server LIMITS.props (10).
 * - Output keeps the original order (each group sits at the position of its first occurrence) and does not modify the passed objects.
 */
internal object Coalesce {
    const val COUNT = "_n"
    const val END = "_te"

    /** Server LIMITS.props (apps/api/src/ingest.ts) */
    const val SERVER_MAX_PROPS = 10

    /** Built-in events the server reads separately by row count: slotstats.ts / stats.ts aggregate with COUNT(*), SUM(name = …); $launch and $crash are low-volume, kept one row each */
    val EXCLUDED = setOf(
        "\$launch", "\$crash",
        "\$slot_view", "\$slot_click", "\$banner_view", "\$banner_click",
    )

    /** The server cuts days by Beijing time (stats.ts TZ = 8h) */
    private const val TZ_MS = 8 * 3600_000L
    private const val DAY_MS = 86_400_000L

    fun merge(events: List<JSONObject>, maxUserProps: Int = SERVER_MAX_PROPS - 2, excluded: Set<String> = EXCLUDED): List<JSONObject> {
        if (events.size < 2) return events
        val out = ArrayList<JSONObject>(events.size)
        val groups = HashMap<String, Int>() // merge key → out index
        var merged = false
        for (e in events) {
            val k = key(e, maxUserProps, excluded)
            val at = if (k == null) null else groups[k]
            if (k == null) { out.add(e); continue }
            if (at == null) { groups[k] = out.size; out.add(e); continue }
            out[at] = combine(out[at], e)
            merged = true
        }
        return if (merged) out else events
    }

    /** Returns null when it cannot be merged */
    internal fun key(e: JSONObject, maxUserProps: Int, excluded: Set<String>): String? {
        val n = e.optString("n", "")
        if (n.isEmpty() || n in excluded) return null
        val t = e.opt("t") as? Number ?: return null
        val p = e.optJSONObject("p") ?: JSONObject()
        val keys = ArrayList<String>()
        val it = p.keys()
        while (it.hasNext()) { val k = it.next(); if (k != COUNT && k != END) keys.add(k) }
        if (keys.size > maxUserProps) return null
        keys.sort()
        val sb = StringBuilder()
        sb.append(n.length).append(':').append(n).append('|').append((t.toLong() + TZ_MS).let { if (it >= 0) it / DAY_MS else (it - DAY_MS + 1) / DAY_MS })
        for (k in keys) {
            val v = canon(p.opt(k)) ?: return null
            sb.append('|').append(k.length).append(':').append(k).append('=').append(v.length).append(':').append(v)
        }
        return sb.toString()
    }

    /** Canonical form of a value: type + value. Numeric values do not distinguish Int/Long/Double (the server stores JSON, where 1 and 1.0 are the same) */
    private fun canon(v: Any?): String? {
        return when (v) {
            is String -> "s$v"
            is Boolean -> "b$v"
            is Number -> {
                val d = v.toDouble()
                if (v is Long || v is Int || v is Short || v is Byte) "n${v.toLong()}"
                else if (!d.isFinite()) null
                else if (d == Math.rint(d) && Math.abs(d) < 9.007199254740992E15) "n${d.toLong()}"
                else "n$d"
            }
            else -> null // JSONObject.NULL / nested object: not merged
        }
    }

    private fun count(e: JSONObject): Long = (e.optJSONObject("p")?.opt(COUNT) as? Number)?.toLong()?.coerceAtLeast(1) ?: 1L
    private fun end(e: JSONObject): Long {
        val t = (e.opt("t") as Number).toLong()
        val te = (e.optJSONObject("p")?.opt(END) as? Number)?.toLong() ?: t
        return maxOf(t, te)
    }

    private fun combine(a: JSONObject, b: JSONObject): JSONObject {
        val ta = (a.opt("t") as Number).toLong()
        val tb = (b.opt("t") as Number).toLong()
        val first = if (tb < ta) b else a // the queue is ordered by time itself; take the earlier one just in case
        val p = JSONObject(first.optJSONObject("p")?.toString() ?: "{}")
        p.put(COUNT, count(a) + count(b))
        p.put(END, maxOf(end(a), end(b)))
        return JSONObject().put("n", first.optString("n")).put("t", minOf(ta, tb)).put("p", p)
    }
}
