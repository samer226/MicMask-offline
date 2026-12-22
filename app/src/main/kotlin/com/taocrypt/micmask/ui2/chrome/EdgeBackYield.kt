// MicMask gives way to the back gesture: the horizontal paging of the home page (HorizontalPager) doesn't take horizontal drags in the system's back gesture areas at the left and right edge,
// so the system's back gesture gets them first. Idea from ui/util/PagerSwipeOverride.kt of katiusu/MiuixExample (Unlicense) and
// "decide who owns the gesture in the Initial pass" of miuix's PagerGestureUtils, written for MicMask (GPL-3.0):
// if the finger goes down inside the left / right area of WindowInsets.systemGestures, mostly horizontal movement of this gesture is consumed in the Initial pass,
// and the Pager's drag detection gives up when it sees consumed events; mostly vertical movement (scrolling a list) and taps aren't affected.
// With three-button navigation the gesture areas have width 0 and this modifier does nothing.
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.abs

/** Put it on the full-screen container around the HorizontalPager (same coordinates as the screen) */
@Composable
fun Modifier.yieldEdgeToSystemBack(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val ld = LocalLayoutDirection.current
    val g = WindowInsets.systemGestures
    val left = g.getLeft(density, ld)
    val right = g.getRight(density, ld)
    if (left <= 0 && right <= 0) return this
    return this.pointerInput(left, right) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val x = down.position.x
            val inEdge = (left > 0 && x < left) || (right > 0 && x > size.width - right)
            if (!inEdge) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            var acc = Offset.Zero
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                acc += c.positionChange()
                val ax = abs(acc.x)
                val ay = abs(acc.y)
                if (ay > slop && ay >= ax) break          // scrolling vertically: don't interfere any more
                if (ax > slop * 0.5f && ax > ay) c.consume()  // mostly horizontal: leave it to the system's back gesture, the Pager doesn't turn the page
            }
        }
    }
}
