package com.taocrypt.micmask.kx

/** Folding of the rack list on the sound card page: show only the first [limit], the selected item is always visible (replaces item number limit when it is beyond the first limit); returns the indices to show (original order kept) */
object KxRackListFold {
    const val CARD_N = 6
    const val LIST_N = 8
    fun visible(ids: List<String>, cur: String, limit: Int, all: Boolean): List<Int> {
        if (all || ids.size <= limit) return ids.indices.toList()
        val head = (0 until limit).toMutableList()
        val ci = ids.indexOf(cur)
        if (ci >= limit) { head.removeAt(head.size - 1); head += ci }
        return head
    }
}
