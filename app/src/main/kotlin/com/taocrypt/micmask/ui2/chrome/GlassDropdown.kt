// MicMask's drop-down selection (such as the one at the right of "Settings → Appearance → Light / dark"): a panel in soft glass grows out of the end of the row, size and position each with a spring,
// and fades out with a slight blur when closing. Can replace Miuix's WindowDropdownPreference directly (same parameter names).
// Design inspired by the drop-downs on the settings page of katiusu/NetPilot (Apache-2.0; GlassDropdownPreference / GlassDropdownPopup of miuix-glass);
// the animation parameters (arcBounds / arcPosition springs, 50 ms fade-in / 200 ms fade-out, blur when closing, 24dp panel corners) are adapted from
// GlassMotion.kt / GlassDropdownPopup.kt of miuix-glass in compose-miuix-ui/miuix 0.9.5, Copyright 2026 compose-miuix-ui contributors,
// Apache License 2.0 (full text in notices/Apache-2.0.txt). The blur behind the panel uses chrisbanes/haze (Apache-2.0). The rest was written for MicMask, GPL-3.0.
package com.taocrypt.micmask.ui2.chrome

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** haze state of the current page's content: the drop-down panel blurs the page behind it with this (null = no blur, solid panel) */
val LocalChromeHaze: ProvidableCompositionLocal<HazeState?> = staticCompositionLocalOf { null }

private val PanelMargin = 12.dp
private val PanelShadowPad = 16.dp
private val PanelCorner = 24.dp
private const val START_SCALE_X = 0.69f
private const val START_SCALE_Y = 0.2f
private const val EXIT_BLUR_DP = 30f

/**
 * Drop-down row with the same parameter names as Miuix's WindowDropdownPreference. A tap opens a soft glass panel at the end of the row.
 */
@Composable
fun GlassDropdownPreference(
    items: List<String>,
    selectedIndex: Int,
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    itemEnabled: ((Int) -> Boolean)? = null,
    startAction: @Composable (() -> Unit)? = null,
    onSelectedIndexChange: ((Int) -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val view = LocalView.current
    val on = enabled && items.isNotEmpty()
    val actionColor = if (on) MiuixTheme.colorScheme.onSurfaceVariantActions else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    Box(modifier) {
        BasicComponent(
            title = title,
            summary = summary,
            startAction = startAction,
            endActions = {
                items.getOrNull(selectedIndex)?.let { v ->
                    Text(v, Modifier.padding(end = 8.dp).align(Alignment.CenterVertically).weight(1f, fill = false),
                        fontSize = MiuixTheme.textStyles.body2.fontSize, color = actionColor, textAlign = TextAlign.End)
                }
                DropdownArrowEndAction(actionColor = actionColor)
            },
            onClick = { if (on) { expanded = true; dropdownHaptic(view, open = true) } },
            holdDownState = expanded,
            enabled = on,
        )
        GlassDropdownPopup(
            show = expanded && on,
            items = items,
            selectedIndex = selectedIndex,
            itemEnabled = itemEnabled,
            onDismiss = { expanded = false },
            onSelect = { i ->
                dropdownHaptic(view, open = false)
                expanded = false
                if (i != selectedIndex) onSelectedIndexChange?.invoke(i)
            },
        )
    }
}

/**
 * Haptics of the drop-down (uiround2): opening = CONTEXT_CLICK, choosing an option = VIRTUAL_KEY (exists in every version and can be felt on most phones).
 * Uses View.performHapticFeedback without FLAG_IGNORE_GLOBAL_SETTING, so nothing vibrates if the system's touch feedback is off.
 */
private fun dropdownHaptic(view: View, open: Boolean) {
    runCatching { view.performHapticFeedback(if (open) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.VIRTUAL_KEY) }
}

/** The panel opens at the top right corner of its anchor (the row); moves up if there is no room, scrolls if it is too tall */
private class EndAnchoredProvider(private val margin: Int, private val pad: Int, private val topLimit: Int, private val bottomLimit: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val rtl = layoutDirection == LayoutDirection.Rtl
        // The right edge of the panel (without the room for the shadow) lines up with the margin at the end of the row
        var x = if (rtl) anchorBounds.left + margin - pad else anchorBounds.right - margin - w + pad
        x = x.coerceIn(margin - pad, (windowSize.width - margin + pad - w).coerceAtLeast(margin - pad))
        var y = anchorBounds.top - pad
        val maxY = windowSize.height - bottomLimit - h + pad
        if (y > maxY) y = maxY
        if (y < topLimit - pad) y = topLimit - pad
        return IntOffset(x, y)
    }
}

@Composable
private fun GlassDropdownPopup(show: Boolean, items: List<String>, selectedIndex: Int, itemEnabled: ((Int) -> Boolean)?, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    val state = remember { MutableTransitionState(false) }
    LaunchedEffect(show) { state.targetState = show }
    if (!show && !state.currentState && !state.targetState && state.isIdle) return
    val transition = rememberTransition(state, label = "glassDropdown")
    val grow by transition.animateFloat({ ChromeMotion.arcBounds(targetState) }, label = "dropSize") { if (it) 1f else 0f }
    val pos by transition.animateFloat({ ChromeMotion.arcPosition(targetState) }, label = "dropPos") { if (it) 1f else 0f }
    val fade by transition.animateFloat({ tween(if (targetState) 50 else 200, easing = LinearEasing) }, label = "dropFade") { if (it) 1f else 0f }
    val sharp by transition.animateFloat({ if (targetState) tween(0) else tween(200, easing = LinearEasing) }, label = "dropBlur") { if (it) 1f else 0f }

    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val margin = with(density) { PanelMargin.roundToPx() }
    val pad = with(density) { PanelShadowPad.roundToPx() }
    val topLimit = WindowInsets.statusBars.getTop(density) + margin
    val bottomLimit = WindowInsets.navigationBars.getBottom(density) + margin
    val provider = remember(margin, pad, topLimit, bottomLimit) { EndAnchoredProvider(margin, pad, topLimit, bottomLimit) }
    val maxW = (conf.screenWidthDp.dp - PanelMargin * 2).coerceAtLeast(180.dp)
    val maxH = with(density) { (conf.screenHeightDp.dp.roundToPx() - topLimit - bottomLimit).coerceAtLeast(160).toDp() }
    val haze = LocalChromeHaze.current
    val shape = chromeShape(PanelCorner)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl

    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true, clippingEnabled = false)) {
        Box(Modifier.padding(PanelShadowPad)) {
            Column(
                Modifier
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(if (rtl) 0f else 1f, 0f)
                        scaleX = START_SCALE_X + (1f - START_SCALE_X) * grow
                        scaleY = START_SCALE_Y + (1f - START_SCALE_Y) * grow
                        translationY = (1f - pos) * -8.dp.toPx()
                        alpha = fade.coerceIn(0f, 1f)
                        val blur = (1f - sharp) * EXIT_BLUR_DP.dp.toPx()
                        renderEffect = if (Build.VERSION.SDK_INT >= 31 && blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                    }
                    .softGlassSurface(haze, shape, elevation = 18.dp, blur = 30.dp,
                        tint = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = if (SoftGlass.isDark()) 0.80f else 0.84f))
                    .widthIn(min = 180.dp, max = maxW)
                    .width(IntrinsicSize.Max)
                    .heightIn(max = maxH)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                items.forEachIndexed { i, label ->
                    val en = itemEnabled?.invoke(i) ?: true
                    DropdownRow(label, i == selectedIndex, en) { if (show && en) onSelect(i) }
                }
            }
        }
    }
}

/**
 * One option: text + gap + check mark. A Layout of its own instead of Row + weight:
 * the intrinsic width of a Row stretches weighted children to "widest child × sum of weights" (uiround2 fix: drop-down panels such as the voiceprint mode were as wide as the card).
 * Here the intrinsic width = one line of text + 16dp gap + 20dp icon (plus 20dp padding left and right), and the panel is limited to 180dp up to the screen width minus the margins;
 * only very long text wraps within the panel's largest width.
 */
@Composable
private fun DropdownRow(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val base = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
    val c = if (enabled) base else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    Layout(
        content = {
            Text(label, color = c, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (selected) Icon(MiuixIcons.Ok, null, tint = c, modifier = Modifier.size(20.dp))
            }
        },
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(if (pressed && enabled) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(src, indication = null, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 20.dp),
    ) { ms, cs ->
        val gap = 16.dp.roundToPx()
        val icon = ms[1].measure(Constraints())
        val textMax = if (cs.hasBoundedWidth) (cs.maxWidth - icon.width - gap).coerceAtLeast(0) else Constraints.Infinity
        val text = ms[0].measure(Constraints(maxWidth = textMax))
        val w = cs.constrainWidth(text.width + gap + icon.width)
        val h = cs.constrainHeight(maxOf(text.height, icon.height))
        layout(w, h) {
            text.placeRelative(0, (h - text.height) / 2)
            icon.placeRelative(w - icon.width, (h - icon.height) / 2)
        }
    }
}
