// Spring animations and press feedback shared by MicMask's outer screen parts (top bar / bottom bar / side rail / drop-down popups).
// The spring parameters (conversion of damping + response time → stiffness and the values for each case) and the formula for the press scale are adapted from
// miuix-glass (GlassMotion.kt / GlassPress.kt) and miuix-ui (MiuixEasing.kt) of compose-miuix-ui/miuix 0.9.5,
// Copyright 2026 compose-miuix-ui contributors, Apache License 2.0 (full text in notices/Apache-2.0.txt).
// Design inspired by katiusu/NetPilot (Apache-2.0). MicMask is released under GPL-3.0.
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/** Springs of the outer screen parts (damping = damping ratio, response = response time in seconds; stiffness = (2π / response)²) */
object ChromeMotion {
    fun <T> springOf(damping: Float, response: Float, visibilityThreshold: T? = null): SpringSpec<T> {
        val k = (2.0 * PI / response).let { it * it }.toFloat()
        return spring(dampingRatio = damping, stiffness = k, visibilityThreshold = visibilityThreshold)
    }

    /** Indicator of bottom bar / side rail: fast front edge, slow back edge, so the capsule is stretched while moving and then contracts */
    fun <T> indicatorLead(): SpringSpec<T> = springOf(0.7f, 0.4f)
    fun <T> indicatorTrail(): SpringSpec<T> = springOf(0.75f, 0.5f)
    fun <T> edge(leading: Boolean): SpringSpec<T> = if (leading) indicatorLead() else indicatorTrail()

    /** press / release */
    fun <T> pressDown(): SpringSpec<T> = springOf(0.99f, 0.15f)
    fun <T> pressUp(): SpringSpec<T> = springOf(0.99f, 0.3f)

    /** Drop-down popup: size and center use two springs of different speed, so it opens along an arc */
    fun arcBounds(entering: Boolean): SpringSpec<Float> = if (entering) springOf(0.8f, 0.35f) else springOf(0.8f, 0.22f)
    fun arcPosition(entering: Boolean): SpringSpec<Float> = if (entering) springOf(0.8f, 0.22f) else springOf(0.8f, 0.35f)

    /** strip of the top bar appears / disappears */
    const val BAND_FADE_MS = 120

    /** Press scale: shrinks by the fixed [PRESS_INSET_DP], so small controls shrink more, but not below [PRESS_SCALE_MIN]; large areas (cards) not below [PRESS_SCALE_MIN_LARGE] */
    const val PRESS_INSET_DP = 10f
    const val PRESS_SCALE_MIN = 0.9f
    const val PRESS_SCALE_MIN_LARGE = 0.975f
    const val LARGE_SIDE_DP = 96f

    fun pressScale(shorterSidePx: Float, density: Float): Float {
        if (shorterSidePx <= 0f) return 1f
        val floor = if (shorterSidePx / density >= LARGE_SIDE_DP) PRESS_SCALE_MIN_LARGE else PRESS_SCALE_MIN
        return max((shorterSidePx - PRESS_INSET_DP * density) / shorterSidePx, floor)
    }
}

/**
 * Press feedback of buttons: shrinks with a spring when pressed, springs back when released, with a slight dark overlay (instead of Miuix's default, which only changes the color).
 * Provided to the whole screen as LocalIndication: Miuix Button / TextButton / clickable Card / Surface all read LocalIndication by default.
 * Only changes the drawing (not the layout), so touch areas and arrangement stay.
 */
class SpringPressIndication(private val overlay: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Instance(interactionSource, overlay)
    override fun hashCode(): Int = overlay.hashCode()
    override fun equals(other: Any?): Boolean = other is SpringPressIndication && other.overlay == overlay

    private class Instance(private val source: InteractionSource, private val overlay: Color) : Modifier.Node(), DrawModifierNode {
        private val scale = Animatable(1f)
        private val alpha = Animatable(0f)
        private var target = 1f
        private var job: Job? = null
        private var lastShorter = 0f

        override fun onAttach() {
            coroutineScope.launch {
                val presses = mutableListOf<PressInteraction.Press>()
                source.interactions.collect { i ->
                    when (i) {
                        is PressInteraction.Press -> presses.add(i)
                        is PressInteraction.Release -> presses.remove(i.press)
                        is PressInteraction.Cancel -> presses.remove(i.press)
                    }
                    animate(presses.isNotEmpty())
                }
            }
        }

        private fun animate(pressed: Boolean) {
            val t = if (pressed) ChromeMotion.pressScale(lastShorter, requireDensity().density) else 1f
            if (t == target && pressed == (alpha.targetValue > 0f)) return
            target = t
            job?.cancel()
            job = coroutineScope.launch {
                launch { alpha.animateTo(if (pressed) 1f else 0f, if (pressed) ChromeMotion.pressDown() else ChromeMotion.pressUp()) }
                scale.animateTo(t, if (pressed) ChromeMotion.pressDown() else ChromeMotion.pressUp())
            }
            invalidateDraw()
        }

        override fun ContentDrawScope.draw() {
            lastShorter = min(size.width, size.height)
            val s = scale.value
            val a = alpha.value
            if (s == 1f && a == 0f) { drawContent(); return }
            scale(s) {
                this@draw.drawContent()
                if (a > 0f) drawRect(overlay.copy(alpha = overlay.alpha * a))
            }
        }
    }
}

/**
 * Adds the spring press scale to clickable elements drawn here (back button, items of bottom bar / side rail, popup options).
 * Only watches the gesture without consuming it, so clicks still work together with clickable.
 */
fun Modifier.springPress(enabled: Boolean = true, minScale: Float = 0.9f): Modifier = if (!enabled) this else composed {
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (pressed) minScale else 1f,
        if (pressed) ChromeMotion.pressDown() else ChromeMotion.pressUp(), label = "springPress")
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                waitForUpOrCancellation(pass = PointerEventPass.Initial)
                pressed = false
            }
        }
        .graphicsLayer { scaleX = s; scaleY = s }
}

@Composable
internal fun rememberSpringPressIndication(overlay: Color): SpringPressIndication = remember(overlay) { SpringPressIndication(overlay) }
