package com.taocrypt.micmask.ui2

import org.junit.Assert.assertEquals
import org.junit.Test

/** test13: drag sorting follows the finger: swap as soon as the neighbor's center line is crossed, and correct the offset by the height of the crossed row (no visual jump) */
class ReorderMathTest {
    @Test fun followAndSwapAtMidline() {
        val h = intArrayOf(100, 100, 100, 100)
        assertEquals(0 to 49f, ReorderMath.settle(h.copyOf(), 0, 49f))      // center line not crossed: no swap, offset unchanged (follows the finger)
        assertEquals(1 to -49f, ReorderMath.settle(h.copyOf(), 0, 51f))     // crossed: move to 1, 100 subtracted from the offset
        assertEquals(3 to 10f, ReorderMath.settle(h.copyOf(), 0, 310f))     // several rows crossed at once
        assertEquals(0 to -20f, ReorderMath.settle(h.copyOf(), 2, -220f))
        assertEquals(0 to -500f, ReorderMath.settle(h.copyOf(), 0, -500f))  // no more swaps at the top
    }
    @Test fun unequalHeights() {
        val h = intArrayOf(40, 200, 60)
        // Drag number 0 (40 high) down by 101: crosses the center line (100) of the 200-high row
        val (i, off) = ReorderMath.settle(h, 0, 101f)
        assertEquals(1, i); assertEquals(-99f, off, 0f)
        // Visual position unchanged: old top 0 + 101 = new top 200 + (-99)
        assertEquals(101f, 200f + off, 0f)
    }
    @Test fun indexAt() {
        val h = intArrayOf(30, 40, 50)
        assertEquals(0, ReorderMath.indexAt(h, 0f)); assertEquals(1, ReorderMath.indexAt(h, 30f)); assertEquals(2, ReorderMath.indexAt(h, 119f)); assertEquals(-1, ReorderMath.indexAt(h, 120f))
    }
}
