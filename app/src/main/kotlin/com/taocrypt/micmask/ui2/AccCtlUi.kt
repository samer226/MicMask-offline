package com.taocrypt.micmask.ui2

import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * test15: backing track playback control icons (play / pause / previous / next / stop after playing / repeat one / repeat all), drawn with android.graphics:
 * the in-app mixer card (Compose, via nativeCanvas) and the floating mixer window (plain View) share the same drawing, so both look the same.
 */
object AccIcons {
    const val PLAY = 0; const val PAUSE = 1; const val PREV = 2; const val NEXT = 3
    const val LOOP_OFF = 4; const val LOOP_ONE = 5; const val LOOP_ALL = 6

    fun loopKind(m: Int) = when (m) { com.taocrypt.micmask.AccLoop.REPEAT_ONE -> LOOP_ONE; com.taocrypt.micmask.AccLoop.REPEAT_ALL -> LOOP_ALL; else -> LOOP_OFF }

    /** draws [kind] in color [color] inside a square of side [s] centered at ([cx],[cy]) */
    fun draw(c: ACanvas, kind: Int, cx: Float, cy: Float, s: Float, color: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = s * 0.075f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val u = s / 24f
        fun tri(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) = Path().apply { moveTo(cx + x0 * u, cy + y0 * u); lineTo(cx + x1 * u, cy + y1 * u); lineTo(cx + x2 * u, cy + y2 * u); close() }
        when (kind) {
            PLAY -> c.drawPath(tri(-5f, -8f, 8f, 0f, -5f, 8f), fill)
            PAUSE -> { c.drawRoundRect(cx - 6f * u, cy - 7f * u, cx - 2f * u, cy + 7f * u, u, u, fill); c.drawRoundRect(cx + 2f * u, cy - 7f * u, cx + 6f * u, cy + 7f * u, u, u, fill) }
            PREV -> { c.drawRoundRect(cx - 7f * u, cy - 6f * u, cx - 4.5f * u, cy + 6f * u, u, u, fill); c.drawPath(tri(6f, -6f, -3.5f, 0f, 6f, 6f), fill) }
            NEXT -> { c.drawRoundRect(cx + 4.5f * u, cy - 6f * u, cx + 7f * u, cy + 6f * u, u, u, fill); c.drawPath(tri(-6f, -6f, 3.5f, 0f, -6f, 6f), fill) }
            LOOP_OFF -> {   // →|: stop after playing
                c.drawLine(cx - 7f * u, cy, cx + 3f * u, cy, st)
                c.drawLine(cx - 0f * u, cy - 3.5f * u, cx + 3.5f * u, cy, st); c.drawLine(cx - 0f * u, cy + 3.5f * u, cx + 3.5f * u, cy, st)
                c.drawLine(cx + 7f * u, cy - 6f * u, cx + 7f * u, cy + 6f * u, st)
            }
            else -> {      // repeat: loop arrows with the top pointing right and the bottom pointing left; repeat one adds a "1" in the middle
                val p = Path().apply {
                    moveTo(cx - 7f * u, cy + 1f * u); lineTo(cx - 7f * u, cy - 4f * u); lineTo(cx + 6f * u, cy - 4f * u)
                    moveTo(cx + 7f * u, cy - 1f * u); lineTo(cx + 7f * u, cy + 4f * u); lineTo(cx - 6f * u, cy + 4f * u)
                }
                c.drawPath(p, st)
                c.drawPath(tri(4f, -7f, 8f, -4f, 4f, -1f), fill)
                c.drawPath(tri(-4f, 1f, -8f, 4f, -4f, 7f), fill)
                if (kind == LOOP_ONE) {
                    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = 8f * u; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
                    c.drawText("1", cx, cy + 3f * u, tp)
                }
            }
        }
    }
}

/** for in-app use: round icon button ([primary] = solid primary color background, otherwise light background; [on] = repeat-type highlight), [desc] accessibility description passed through tr() */
@Composable
internal fun AccIconBtn(kind: Int, desc: String, primary: Boolean = false, on: Boolean = false, btn: Dp = 32.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val bg = if (primary) cs.primary else cs.secondaryContainer
    val fg = when { !enabled -> cs.onSurfaceVariantSummary.copy(alpha = 0.5f); primary -> cs.onPrimary; on -> cs.primary; else -> cs.onSecondaryContainer }
    Box(Modifier.size(btn).clip(CircleShape).background(bg).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        val argb = fg.toArgb()
        Canvas(Modifier.fillMaxSize()) { drawIntoCanvas { AccIcons.draw(it.nativeCanvas, kind, size.width / 2, size.height / 2, minOf(size.width, size.height) * 0.62f, argb) } }
    }
}

/**
 * Playback progress bar (distinct from the [ThinSlider] for volume / fine tune): 2 dp thin track, 6 dp small dot thumb, current / total time at the left and right ends.
 * Dragging only calls [onDrag] (0..1, the UI follows the finger first), [onSeek] on release; a single tap jumps directly.
 */
@Composable
internal fun AccProgress(frac: Float, cur: String, total: String, enabled: Boolean, onDrag: (Float) -> Unit, onSeek: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val summary = cs.onSurfaceVariantSummary
    val drag by rememberUpdatedState(onDrag)
    val seek by rememberUpdatedState(onSeek)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(cur, fontSize = 11.sp, color = summary, maxLines = 1)
        val v = frac.coerceIn(0f, 1f)
        val active = if (enabled) cs.primary else summary.copy(alpha = 0.5f)
        val track = cs.secondaryContainer
        Canvas(Modifier.weight(1f).height(18.dp).padding(horizontal = 8.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                fun f(x: Float) = (x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                detectHorizontalDragGestures(onDragStart = { o -> drag(f(o.x)) }, onDragEnd = { seek() }, onDragCancel = { seek() }) { ch, _ -> ch.consume(); drag(f(ch.position.x)) }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { o -> drag((o.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)); seek() }
            }) {
            val y = size.height / 2; val th = 2.dp.toPx()
            drawLine(track, Offset(0f, y), Offset(size.width, y), strokeWidth = th, cap = StrokeCap.Round)
            drawLine(active, Offset(0f, y), Offset(size.width * v, y), strokeWidth = th, cap = StrokeCap.Round)
            drawCircle(active, radius = 3.dp.toPx(), center = Offset(size.width * v, y))
        }
        Text(total, fontSize = 11.sp, color = summary, maxLines = 1)
    }
}

