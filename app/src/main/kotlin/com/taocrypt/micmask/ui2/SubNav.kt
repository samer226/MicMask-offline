package com.taocrypt.micmask.ui2

/**
 * uiround3: pure logic of the back stack of subpages (V2App keeps a List<String> with rememberSaveable; top = current subpage, empty = home).
 * - [push]: opening a page pushes it; nothing changes if it is on top already; if it is further down (such as About → Log → … → back to the entry of About), goes back to that level, so there are no loops.
 * - [pop]: removes the top and goes back to the page that opened it; empty = home.
 * The back button at the top left and the system's back (gesture / key) both use pop, so they lead to the same place.
 */
object SubNav {
    /** Limit as a precaution: normal use has two or three levels at most */
    const val MAX_DEPTH = 16

    fun push(stack: List<String>, page: String): List<String> {
        if (stack.lastOrNull() == page) return stack
        val i = stack.indexOf(page)
        if (i >= 0) return stack.subList(0, i + 1).toList()
        val next = stack + page
        return if (next.size > MAX_DEPTH) next.takeLast(MAX_DEPTH) else next
    }

    fun pop(stack: List<String>): List<String> = if (stack.isEmpty()) stack else stack.dropLast(1)
}
