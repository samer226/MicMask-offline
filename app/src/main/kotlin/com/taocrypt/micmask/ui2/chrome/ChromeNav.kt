// MicMask's bottom bar in soft glass and its side rail for wide screens.
// Design inspired by "Bottom bar style → Soft glass" and "Side bar style → Left panel" of katiusu/NetPilot (Apache-2.0; drawn there by miuix-glass's
// GlassNavigationBar / GlassNavigationRail). Driving the left and right (top and bottom) edges of the indicator with two springs, "fast front edge, slow back edge", and the sizes are
// adapted from GlassNavigationBar.kt of miuix-glass in compose-miuix-ui/miuix 0.9.5, Copyright 2026 compose-miuix-ui contributors,
// Apache License 2.0 (full text in notices/Apache-2.0.txt); the test for wide screens (width ≥ 840dp, or width ≥ 600dp and height/width < 1.2) is from NetPilot's
// shouldShowSplitPane (Apache-2.0). The background blur uses chrisbanes/haze (Apache-2.0): a real blur on Android 12+, a half-transparent color on older versions.
// The rest was written for MicMask and is released under GPL-3.0.
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

data class ChromeNavItem(val icon: ImageVector, val label: String)

object ChromeNavDefaults {
    val BarHeight: Dp = 60.dp
    val BarMaxWidth: Dp = 420.dp
    val BarPaddingH: Dp = 8.dp
    val IndicatorInset: Dp = 4.dp
    val RailWidth: Dp = 168.dp
    val RailMargin: Dp = 12.dp
    val RailItemHeight: Dp = 52.dp
    val RailPadding: Dp = 8.dp
    /** Width taken by the side rail (what the content leaves free on the left) */
    val RailReserved: Dp get() = RailMargin * 2 + RailWidth
}

/** Wide screen: width ≥ 840dp, or width ≥ 600dp and height/width < 1.2 (tablets, open foldables, landscape) */
@Composable
fun isWideScreen(): Boolean {
    val c = LocalConfiguration.current
    val w = c.screenWidthDp.toFloat()
    val h = c.screenHeightDp.toFloat()
    if (w <= 0f) return false
    return w >= 840f || (w >= 600f && h / w < 1.2f)
}

/** Soft glass surface: blur (Android 12+) + half-transparent color + soft light border + raised shadow */
@Composable
internal fun Modifier.softGlassSurface(hazeState: HazeState?, shape: Shape, elevation: Dp = 14.dp, blur: Dp = 24.dp, tint: Color = SoftGlass.tint()): Modifier {
    val surface = MiuixTheme.colorScheme.surface
    val fallback = SoftGlass.fallback()
    val stroke = SoftGlass.stroke()
    return this
        .shadow(elevation, shape, clip = false, ambientColor = SoftGlass.ShadowAmbient, spotColor = SoftGlass.ShadowSpot)
        .clip(shape)
        .then(
            if (hazeState != null) Modifier.hazeEffect(hazeState) {
                backgroundColor = surface
                blurRadius = blur
                noiseFactor = 0.03f
                tints = listOf(HazeTint(tint))
                fallbackTint = HazeTint(fallback)
            } else Modifier.background(fallback)
        )
        .border(0.8.dp, stroke, shape)
}

@Composable
private fun indicatorColor(): Color = MiuixTheme.colorScheme.primary.copy(alpha = if (SoftGlass.isDark()) 0.20f else 0.12f)

@Composable
private fun itemColor(selected: Boolean): Color {
    val c by animateColorAsState(if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
        tween(160), label = "navItemColor")
    return c
}

/**
 * Bottom bar in soft glass: a floating capsule; behind the selected item is an indicator capsule that slides with a spring and is stretched while moving.
 * [selectedIndex] is read through a lambda, so the whole bar isn't recomposed while swiping between pages.
 */
@Composable
fun SoftGlassBottomBar(
    items: List<ChromeNavItem>,
    selectedIndex: () -> Int,
    onClick: (Int) -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val density = LocalDensity.current
    var barW by remember { mutableIntStateOf(0) }
    val left = remember { Animatable(0f) }
    val right = remember { Animatable(0f) }
    val sel = selectedIndex().coerceIn(0, items.lastIndex)
    val padH = with(density) { ChromeNavDefaults.BarPaddingH.toPx() }
    val inset = with(density) { ChromeNavDefaults.IndicatorInset.toPx() }
    LaunchedEffect(sel, barW, items.size) {
        if (barW <= 0) return@LaunchedEffect
        val slot = (barW - 2 * padH) / items.size
        val tl = padH + sel * slot
        val tr = padH + (sel + 1) * slot
        if (right.value <= left.value) {
            left.snapTo(tl); right.snapTo(tr)
        } else {
            val toRight = tl > left.value
            launch { left.animateTo(tl, ChromeMotion.edge(!toRight)) }
            launch { right.animateTo(tr, ChromeMotion.edge(toRight)) }
        }
    }
    val ind = indicatorColor()
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .widthIn(max = ChromeNavDefaults.BarMaxWidth)
            .fillMaxWidth()
            .height(ChromeNavDefaults.BarHeight)
            .softGlassSurface(hazeState, shape)
            .onSizeChanged { barW = it.width }
            .drawBehind {
                val w = right.value - left.value
                if (w > 0f) drawRoundRect(ind, topLeft = Offset(left.value, inset), size = Size(w, size.height - 2 * inset),
                    cornerRadius = CornerRadius((size.height - 2 * inset) / 2f))
            },
    ) {
        Row(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = ChromeNavDefaults.BarPaddingH)) {
            items.forEachIndexed { i, item ->
                val src = remember { MutableInteractionSource() }
                val c = itemColor(i == sel)
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .springPress(minScale = 0.88f)
                        .clickable(src, indication = null, role = Role.Tab) { onClick(i) }
                        .semantics { selected = i == sel },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(item.icon, item.label, tint = c, modifier = Modifier.size(24.dp))
                    Text(item.label, fontSize = 11.sp, lineHeight = 13.sp, color = c, maxLines = 1, overflow = TextOverflow.Clip,
                        fontWeight = if (i == sel) FontWeight.Medium else FontWeight.Normal)
                }
            }
        }
    }
}

/** Side rail for wide screens (left panel): vertical card in soft glass, icon + text, the indicator slides with springs at its top and bottom edge */
@Composable
fun SoftGlassRail(
    items: List<ChromeNavItem>,
    selectedIndex: () -> Int,
    onClick: (Int) -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val density = LocalDensity.current
    val top = remember { Animatable(0f) }
    val bottom = remember { Animatable(0f) }
    val sel = selectedIndex().coerceIn(0, items.lastIndex)
    val pad = with(density) { ChromeNavDefaults.RailPadding.toPx() }
    val itemH = with(density) { ChromeNavDefaults.RailItemHeight.toPx() }
    LaunchedEffect(sel) {
        val tt = pad + sel * itemH
        val tb = pad + (sel + 1) * itemH
        if (bottom.value <= top.value) {
            top.snapTo(tt); bottom.snapTo(tb)
        } else {
            val down = tt > top.value
            launch { top.animateTo(tt, ChromeMotion.edge(!down)) }
            launch { bottom.animateTo(tb, ChromeMotion.edge(down)) }
        }
    }
    val ind = indicatorColor()
    val shape = chromeShape(28.dp)   // uiround2: corners with continuous curvature
    val ix = with(density) { 6.dp.toPx() }
    Column(
        modifier
            .width(ChromeNavDefaults.RailWidth)
            .softGlassSurface(hazeState, shape)
            .drawBehind {
                val h = bottom.value - top.value
                if (h > 0f) drawRoundRect(ind, topLeft = Offset(ix, top.value), size = Size(size.width - 2 * ix, h),
                    cornerRadius = CornerRadius(h / 2f))
            }
            .padding(vertical = ChromeNavDefaults.RailPadding),
    ) {
        items.forEachIndexed { i, item ->
            val src = remember { MutableInteractionSource() }
            val c = itemColor(i == sel)
            Row(
                Modifier.fillMaxWidth().height(ChromeNavDefaults.RailItemHeight)
                    .springPress(minScale = 0.94f)
                    .clickable(src, indication = null, role = Role.Tab) { onClick(i) }
                    .semantics { selected = i == sel }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(item.icon, item.label, tint = c, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(14.dp))
                Text(item.label, fontSize = 15.sp, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (i == sel) FontWeight.Medium else FontWeight.Normal)
            }
        }
    }
}
