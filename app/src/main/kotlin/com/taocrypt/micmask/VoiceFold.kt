package com.taocrypt.micmask

/**
 * Fold when there are too many local voices (pure logic, easy to unit-test).
 *
 * Threshold: fold only above [FOLD_ABOVE] = 8; once folded, show the first [SHOW] = 6 + "Expand all".
 * - One voice card is about 72 dp (including spacing); on a phone screen, minus the top status card and the "Local voices" title, about 6 fit;
 *   more would push "Import model" and "Model repository" below the first screen, so 6 are kept after folding.
 * - With 7 or 8 there are only 1–2 extra cards, folding costs an extra tap and isn't worth it; so folding starts at 9, hiding at least 3.
 * - If the selected voice is ranked after the 6th, it is swapped into the 6th slot and shown too (the real order is unchanged), so the current voice is always visible.
 * - Pinned voices already sort first, so they naturally fall within the shown range.
 */
object VoiceFold {
    const val FOLD_ABOVE = 8
    const val SHOW = 6

    fun folds(total: Int): Boolean = total > FOLD_ABOVE

    /** Voices to show when folded (same order as [all]); returns [all] when not folded / already expanded */
    fun <T> visible(all: List<T>, selected: T?, expanded: Boolean): List<T> {
        if (expanded || !folds(all.size)) return all
        val head = all.take(SHOW)
        if (selected == null || selected in head || selected !in all) return head
        return all.take(SHOW - 1) + selected
    }

    /**
     * Drag reorder: (old position, new position) in the displayed list → (old position, new position) in the full list; the displayed list is a subsequence of the full list.
     * When dragging down onto the slot of the "extra-shown selected voice", it lands at the position of the visible voice just before it (it won't jump to a far-away real position).
     */
    fun <T> fullMove(all: List<T>, shown: List<T>, from: Int, to: Int): Pair<Int, Int> {
        val f = shown.getOrNull(from)?.let { all.indexOf(it) } ?: return -1 to -1
        var t = shown.getOrNull(to)?.let { all.indexOf(it) } ?: return -1 to -1
        val injected = shown.size >= 2 && to == shown.lastIndex && all.indexOf(shown.last()) != shown.lastIndex
        if (injected && to > from) t = all.indexOf(shown[to - 1])
        return f to t
    }
}
