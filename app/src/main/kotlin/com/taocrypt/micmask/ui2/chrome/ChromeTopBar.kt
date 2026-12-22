// MicMask's top bar ("Settings → Appearance → Top bar → Blurred top bar"): transparent bar + a strip of progressive blur that fades in when content scrolls under it + round glass back button at the top left.
// Design inspired by the subpage top bar of katiusu/NetPilot (Apache-2.0; AppTopAppBar / the quick actions page), whose effect comes from miuix-glass's GlassTopAppBar.
// The gradient of the strip (smootherstep opacity of TopAppBarBandBrush, BandOverhang 10dp), the color steps over the progressive blur and
// the layout "measure the foreground first, then spread the strip over its height + overhang" are adapted from GlassTopAppBar.kt of miuix-glass in compose-miuix-ui/miuix 0.9.5,
// Copyright 2026 compose-miuix-ui contributors, Apache License 2.0 (full text in notices/Apache-2.0.txt).
// The blur is done by chrisbanes/haze (Apache-2.0): a real blur on Android 12+, a half-transparent gradient on older versions. MicMask is released under GPL-3.0.
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.taocrypt.micmask.tr
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.max

private val BandOverhang = 10.dp
private val BandBlurRadius = 28.dp
private val BackButtonSize = 44.dp

/** Opacity curve of the strip's overhang: 0.9 × (1 − smootherstep(t)), 17 stops */
private val BandStops = List(17) { it / 16f }
private val BandOpacities = BandStops.map { t -> 0.90f * (1f - t * t * t * (t * (t * 6f - 15f) + 10f)) }

private fun bandFadeBrush(color: Color): Brush =
    Brush.verticalGradient(*BandStops.zip(BandOpacities).map { (s, a) -> s to color.copy(alpha = color.alpha * a) }.toTypedArray())

private fun bandScrimBrush(color: Color): Brush = Brush.verticalGradient(
    0f to color.copy(alpha = 0.56f), 0.25f to color.copy(alpha = 0.48f), 0.5f to color.copy(alpha = 0.34f),
    0.75f to color.copy(alpha = 0.16f), 0.9f to color.copy(alpha = 0.05f), 1f to Color.Transparent,
)

/**
 * Blurred top bar.
 * @param hazeState hazeSource state of the page content (null = no blur, only the gradient)
 * @param large true for the large Miuix title (the four home sections), false for the small title (subpages)
 * @param contentScrolled whether content has scrolled under the bar; with the large title the strip also follows how far it is folded
 * @param onBack if not null, the round glass back button is shown at the top left
 */
@Composable
fun ChromeTopBar(
    title: String,
    hazeState: HazeState?,
    scrollBehavior: ScrollBehavior?,
    large: Boolean,
    contentScrolled: () -> Boolean,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val surface = MiuixTheme.colorScheme.surface
    val scrolled by remember(contentScrolled) { derivedStateOf { contentScrolled() } }
    val fade by animateFloatAsState(if (scrolled) 1f else 0f, tween(ChromeMotion.BAND_FADE_MS, easing = LinearEasing), label = "topBand")
    val band: () -> Float = if (large && scrollBehavior != null) {
        { max(scrollBehavior.state.collapsedFraction.coerceIn(0f, 1f), fade) }
    } else {
        { fade }
    }
    val fadeBrush = remember(surface) { bandFadeBrush(surface) }
    val scrimBrush = remember(surface) { bandScrimBrush(surface) }
    val nav: @Composable () -> Unit = {
        if (onBack != null) ChromeBackButton(onBack, hazeState, Modifier.padding(start = 12.dp))
    }
    Layout(
        modifier = modifier,
        content = {
            Box(
                Modifier
                    .graphicsLayer { alpha = band() }
                    .then(
                        if (hazeState != null) Modifier.hazeEffect(hazeState) {
                            backgroundColor = surface
                            blurRadius = BandBlurRadius
                            noiseFactor = 0f
                            progressive = HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f)
                            fallbackTint = HazeTint(fadeBrush)
                        } else Modifier.background(fadeBrush)
                    )
                    .drawWithContent {
                        drawContent()
                        if (hazeState != null) drawRect(scrimBrush)
                    },
            )
            Box {
                if (large) TopAppBar(title = title, color = Color.Transparent, scrollBehavior = scrollBehavior, navigationIcon = nav)
                else SmallTopAppBar(title = title, color = Color.Transparent, scrollBehavior = scrollBehavior, navigationIcon = nav)
            }
        },
    ) { measurables, constraints ->
        val fg = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val w = constraints.constrainWidth(fg.width)
        val h = constraints.constrainHeight(fg.height)
        val bandH = h + BandOverhang.roundToPx()
        val bg = measurables[0].measure(Constraints.fixed(w, bandH))
        layout(w, h) {
            bg.placeRelative(0, 0)
            fg.placeRelative(0, 0)
        }
    }
}

/** Colors of a soft glass surface (shared by bottom bar, side rail, back button and drop-down popups) */
internal object SoftGlass {
    @Composable fun isDark(): Boolean = MiuixTheme.colorScheme.background.luminance() < 0.5f

    /** half-transparent color over the blur */
    @Composable fun tint(): Color = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = if (isDark()) 0.58f else 0.66f)

    /** solid color without a real blur (below Android 12) */
    @Composable fun fallback(): Color = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f)

    /** "soft light" border around the edge: brighter at the top, darker at the bottom */
    @Composable fun stroke(): Brush = if (isDark())
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.05f)))
    else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.40f)))

    val ShadowAmbient = Color.Black.copy(alpha = 0.10f)
    val ShadowSpot = Color.Black.copy(alpha = 0.16f)
}

/** Round glass back button (44dp capsule + soft light border + spring press), after the top left of NetPilot's subpages */
@Composable
fun ChromeBackButton(onClick: () -> Unit, hazeState: HazeState?, modifier: Modifier = Modifier) {
    val surface = MiuixTheme.colorScheme.surface
    val tint = SoftGlass.tint()
    val fallback = SoftGlass.fallback()
    val stroke = SoftGlass.stroke()
    val src = remember { MutableInteractionSource() }
    Box(
        modifier
            .springPress()
            .size(BackButtonSize)
            .shadow(6.dp, CircleShape, clip = false, ambientColor = SoftGlass.ShadowAmbient, spotColor = SoftGlass.ShadowSpot)
            .clip(CircleShape)
            .then(
                if (hazeState != null) Modifier.hazeEffect(hazeState) {
                    backgroundColor = surface
                    blurRadius = 16.dp
                    tints = listOf(HazeTint(tint))
                    fallbackTint = HazeTint(fallback)
                } else Modifier.background(fallback)
            )
            .border(0.8.dp, stroke, CircleShape)
            .clickable(src, indication = null, role = Role.Button, onClickLabel = tr("返回"), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(MiuixIcons.ChevronBackward, tr("返回"), tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp).graphicsLayer { translationX = -1.dp.toPx() })
    }
}


/**
 * Height taken by the top bar when subpage content reaches under the blurred top bar (0 = the content starts below the bar, old layout).
 * Pages whose content scrolls under the top bar put a [ChromeTopSpacer] at the start of the scrolling column.
 */
val LocalChromeTopInset = compositionLocalOf { 0.dp }

@Composable
fun ChromeTopSpacer() {
    val h = LocalChromeTopInset.current
    if (h > 0.dp) Spacer(Modifier.height(h))
}
