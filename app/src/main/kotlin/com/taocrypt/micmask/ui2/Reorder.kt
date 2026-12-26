package com.taocrypt.micmask.ui2

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.abs

/** test13: pure logic of drag sorting (unit testable): using each row height, swap when the dragged item passes the middle of its neighbor; returns the position after swaps and the height to subtract from the offset */
object ReorderMath {
    /** row [i] (height table [h], in current order) offset [off] (px, positive = downward). Returns (new position, corrected offset); can cross several rows at once */
    fun settle(h: IntArray, i0: Int, off0: Float): Pair<Int, Float> {
        var i = i0; var off = off0
        while (true) {
            if (off > 0 && i < h.size - 1 && off > h[i + 1] / 2f) { off -= h[i + 1]; swap(h, i, i + 1); i++ }
            else if (off < 0 && i > 0 && -off > h[i - 1] / 2f) { off += h[i - 1]; swap(h, i, i - 1); i-- }
            else return i to off
        }
    }
    private fun swap(h: IntArray, a: Int, b: Int) { val t = h[a]; h[a] = h[b]; h[b] = t }
    /** find the row index by y coordinate [y] (relative to the list top); not on any row = -1 */
    fun indexAt(h: IntArray, y: Float): Int { var top = 0f; for (i in h.indices) { if (y >= top && y < top + h[i]) return i; top += h[i] }; return -1 }
}

/**
 * Drag-to-reorder for small lists (non-Lazy, fine for a few dozen items).
 * The gesture belongs to the whole list (its coordinates don't jump when rows swap), the dragged row follows the finger through graphicsLayer.translationY; crossing the middle of a neighbour swaps them and
 * takes that row's height off the offset; move events are consumed while dragging (the page behind doesn't scroll); on release a spring brings the row home, then onMove(from, to) is called once.
 * Dragging starts by holding ≡ ([row]'s handle) and moving, or by long-pressing the row and moving at once; a long press without moving = [onLongPress] (multi-select); a tap = [onTap].
 * A tap that a button in the row consumed doesn't count as onTap.
 */
@Composable
fun <T> ReorderList(items: List<T>, key: (T) -> Any, onMove: (Int, Int) -> Unit,
                    onTap: ((T) -> Unit)? = null, onLongPress: ((T) -> Unit)? = null,
                    row: @Composable (item: T, handle: Modifier, dragging: Boolean) -> Unit) {
    var list by remember(items) { mutableStateOf(items) }
    var dragKey by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var handleDown by remember { mutableStateOf<Any?>(null) }
    val heights = remember { mutableStateMapOf<Any, Int>() }
    val cur by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val keyOf by rememberUpdatedState(key)
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    fun buzz(c: Int) { runCatching { view.performHapticFeedback(c) } }
    val dropFx = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK
    fun hs(l: List<T>) = IntArray(l.size) { heights[keyOf(l[it])] ?: 0 }

    Column(Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val l0 = list
            val i0 = ReorderMath.indexAt(hs(l0), down.position.y)
            val onHandle = handleDown != null; handleDown = null
            if (i0 < 0) return@awaitEachGesture
            val k = keyOf(l0[i0])
            val slop = viewConfiguration.touchSlop
            // stage 1: before the long press timeout: release = tap; vertical move while on ≡ = drag; move elsewhere = leave to outer scrolling
            var res = 0   // 0 timeout (long press) 1 release 2 drag 3 give up
            var upConsumed = false
            val t = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull 3
                    if (!c.pressed) { upConsumed = c.isConsumed; return@withTimeoutOrNull 1 }
                    val dx = c.position.x - down.position.x; val dy = c.position.y - down.position.y
                    if (abs(dx) > slop || abs(dy) > slop) return@withTimeoutOrNull if (onHandle && abs(dy) >= abs(dx)) 2 else 3
                }
                @Suppress("UNREACHABLE_CODE") 3
            }
            res = t ?: 0
            when (res) {
                1 -> { if (!upConsumed) tap?.invoke(l0[i0]); return@awaitEachGesture }
                3 -> return@awaitEachGesture
            }
            if (res == 0) {
                // long press reached: vibrate once; then move = drag, release without moving = multi-select
                buzz(HapticFeedbackConstants.LONG_PRESS)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!c.pressed) { c.consume(); long?.invoke(l0[i0]); return@awaitEachGesture }
                    if (abs(c.position.y - down.position.y) > slop || abs(c.position.x - down.position.x) > slop) { c.consume(); break }
                    c.consume()
                }
            }
            // drag
            dragKey = k; offset = 0f
            if (res == 2) buzz(HapticFeedbackConstants.LONG_PRESS)
            val startY = down.position.y
            var shift = 0f
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) { c.consume(); break }
                c.consume()
                val l = list
                val i = l.indexOfFirst { keyOf(it) == k }
                if (i < 0) break
                val raw = c.position.y - startY - shift
                val h = hs(l)
                val (ni, off) = ReorderMath.settle(h, i, raw)
                if (ni != i) {
                    val m = l.toMutableList(); val x = m.removeAt(i); m.add(ni, x); list = m
                    shift += raw - off
                    buzz(HapticFeedbackConstants.CLOCK_TICK)
                }
                offset = off
            }
            val from = cur.indexOfFirst { keyOf(it) == k }; val to = list.indexOfFirst { keyOf(it) == k }
            buzz(dropFx)
            val start = offset
            scope.launch {
                val a = Animatable(start)
                a.animateTo(0f, spring(stiffness = 900f)) { offset = value }
                if (dragKey == k) { dragKey = null; offset = 0f }
            }
            if (from >= 0 && to >= 0 && from != to) move(from, to)
        }
    }) {
        for (it in list) {
            val k = key(it)
            key(k) {
                val dragging = dragKey == k
                // the handle only marks "pressed on ≡" (the Initial stage sees the press before the list's gesture), the gesture itself is handled on the list
                val handle = Modifier.pointerInput(k) {
                    awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); handleDown = k }
                }
                Box(Modifier.onSizeChanged { s -> heights[k] = s.height }
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { if (dragging) { translationY = offset; scaleX = 1.02f; scaleY = 1.02f; alpha = 0.92f } }) {
                    row(it, handle, dragging)
                }
            }
        }
    }
}
