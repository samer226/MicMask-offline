// MicMask's corners with continuous curvature ("Settings → Appearance → Shapes → Continuous corners").
// Idea from ui/theme/SquircleShape.kt of katiusu/MiuixExample (Unlicense); the path uses Path.addSquircleRect of miuix-squircle, which comes with Miuix 0.9.4
// (compose-miuix-ui/miuix, Apache-2.0, Copyright 2026 compose-miuix-ui contributors): corners with G2 continuous curvature,
// cubic Bézier transitions over 1.1 times the radius, plain paths that work on every Android version. The MicMask part is released under GPL-3.0.
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import top.yukonga.miuix.kmp.squircle.addSquircleRect

/** Whether "Continuous corners" is on under Appearance (Miuix components are controlled by LocalSquircleEnabled; V2App provides both together) */
val LocalChromeSquircle = staticCompositionLocalOf { true }

/** Rectangle with four equal corners: [smooth] = true for continuous curvature (superellipse / G2), false for ordinary circular corners */
class ChromeSquircleShape(private val radius: Dp, private val smooth: Boolean = true) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (size.width <= 0f || size.height <= 0f) return Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
        val r = with(density) { radius.toPx() }.coerceIn(0f, size.minDimension / 2f)
        if (!smooth || r <= 0f) return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
        val p = Path()
        p.addSquircleRect(size.width, size.height, r)
        return Outline.Generic(p)
    }

    override fun equals(other: Any?): Boolean = other is ChromeSquircleShape && other.radius == radius && other.smooth == smooth
    override fun hashCode(): Int = radius.hashCode() * 31 + smooth.hashCode()
}

/** Shape according to the appearance settings: superellipse with continuous corners on, otherwise ordinary corners */
@Composable
fun chromeShape(radius: Dp): Shape {
    val smooth = LocalChromeSquircle.current
    return remember(radius, smooth) { ChromeSquircleShape(radius, smooth) }
}
