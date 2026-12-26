package com.taocrypt.micmask.kx

/**
 * Sorting of the plugin list in the floating mixer (stored per rack in km_sort_<rack id>): 0 = default order (rack load order), 1 = plugin name ascending, 2 = plugin name descending.
 * The sort button cycles 0 → 1 → 2 → 0. Names are compared with Collator (Chinese by the rules of the current language), equal names keep load order.
 */
object KxSort {
    const val DEFAULT = 0; const val ASC = 1; const val DESC = 2
    fun next(m: Int) = (m.coerceIn(DEFAULT, DESC) + 1) % 3
    fun <T> apply(list: List<T>, mode: Int, cmp: Comparator<String>, name: (T) -> String): List<T> = when (mode) {
        ASC -> list.sortedWith { a, b -> cmp.compare(name(a), name(b)) }
        DESC -> list.sortedWith { a, b -> cmp.compare(name(b), name(a)) }
        else -> list
    }
    /** Sort memory key (shared by the floating mixer and the "Plugins" page of the sound card page) */
    fun key(rackId: String) = "km_sort_$rackId"
    fun get(p: android.content.SharedPreferences, rackId: String) = p.getInt(key(rackId), DEFAULT).coerceIn(DEFAULT, DESC)
    fun put(p: android.content.SharedPreferences, rackId: String, m: Int) { p.edit().putInt(key(rackId), m).apply() }
    /** Name comparison in the current language (Chinese by Collator rules) */
    fun collator(): Comparator<String> { val c = java.text.Collator.getInstance(java.util.Locale.getDefault()); return Comparator { a, b -> c.compare(a, b) } }
    /** Search + sort (shared by both places): [match] uses [KxSearch.matches], an empty search term does not filter */
    fun <T> view(list: List<T>, q: String, mode: Int, cmp: Comparator<String>, name: (T) -> String, match: (T, String) -> Boolean): List<T> {
        val k = q.trim()
        return apply(if (k.isEmpty()) list else list.filter { match(it, k) }, mode, cmp, name)
    }
    /** Combined "Collapse all" / "Expand all" button: shows "Collapse all" when all collapsible plugins are expanded (none collapsed), otherwise "Expand all" */
    fun foldAllNext(foldable: Collection<Int>, folded: Set<Int>): Boolean = foldable.none { it in folded }
}
