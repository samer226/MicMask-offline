package com.taocrypt.micmask

/**
 * test12: manual order and pinning for the skin / kX rack lists (pure logic, easy to unit test). Like local voices: pinned ones first (in pinning order), the rest in dragged order,
 * those with no recorded order (newly imported) go last, keeping their original relative order. Order and pins are stored in Prefs by id (<key>_order / <key>_pins, separated by \n).
 */
object ListArrange {
    fun arrange(ids: List<String>, order: List<String>, pins: List<String>): List<String> {
        val set = ids.toSet()
        val p = pins.filter { it in set }.distinct()
        val rank = HashMap<String, Int>().also { m -> order.forEachIndexed { i, s -> m.putIfAbsent(s, i) } }
        val rest = ids.filter { it !in p }.withIndex().sortedWith(compareBy({ rank[it.value] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
        return p + rest
    }

    /**
     * Drag: move [from] to [to] in the full sorted list, returns (new order, new pins). Moves only within one group (pinned / normal):
     * crossing the boundary stops at the edge of the group; dragging does not change the pinned state.
     */
    fun move(arranged: List<String>, pins: List<String>, from: Int, to: Int): Pair<List<String>, List<String>> {
        if (from !in arranged.indices || to !in arranged.indices || from == to) return arranged to pins.filter { it in arranged }
        val ps = pins.toSet()
        val nPin = arranged.count { it in ps }
        val id = arranged[from]
        val t = if (id in ps) to.coerceIn(0, nPin - 1) else to.coerceIn(nPin, arranged.lastIndex)
        val l = arranged.toMutableList(); l.removeAt(from); l.add(t, id)
        return l to l.filter { it in ps }
    }

    /** Pin / unpin: a newly pinned item goes last in the pinned group; after unpinning it returns to the front of the normal group */
    fun togglePin(arranged: List<String>, pins: List<String>, id: String): Pair<List<String>, List<String>> {
        val p = pins.filter { it in arranged }.toMutableList()
        val l = arranged.toMutableList()
        if (id in p) { p.remove(id); l.remove(id); l.add(p.size, id) }
        else if (id in l) { l.remove(id); l.add(p.size, id); p.add(id) }
        return l to p
    }

    /** Append (2), (3)… to duplicate names (case-insensitive) */
    fun uniqueName(base: String, taken: Set<String>): String {
        val t = taken.map { it.lowercase() }.toSet()
        if (base.lowercase() !in t) return base
        var k = 2; while ("$base ($k)".lowercase() in t) k++
        return "$base ($k)"
    }

    fun decode(s: String?): List<String> = s?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    fun encode(l: List<String>): String = l.joinToString("\n")
}
