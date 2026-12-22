package com.taocrypt.micmask.ui2.chrome

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The appearance settings for the outer screen parts (in prefs "ui", read and written by UiPrefs in V2App).
 * @param topBar blurred top bar (on by default)
 * @param navStyle style of the bottom bar: [NAV_SOFT] soft glass / [NAV_LIQUID] liquid glass (uiround2: the old switches "Soft glass" and "Liquid glass" and "Gaussian blur" became one drop-down;
 *   by default liquid glass if available, otherwise only soft glass)
 * @param rail side rail on the left instead of the bottom bar on wide screens (on by default)
 * @param blurOff whether the blur is off now because of battery saver mode ("No blur in battery saver mode" is on and the system saves power): top bar / bottom bar / side rail / drop-down panels use a plain half-transparent color, liquid glass becomes the plain bar in the soft style
 * @param squircle corners with continuous curvature (on by default)
 */
@Immutable
data class ChromeStyle(
    val topBar: Boolean = true,
    val navStyle: Int = NAV_LIQUID,
    val rail: Boolean = true,
    val blurOff: Boolean = false,
    val squircle: Boolean = true,
) {
    /** Whether the bottom bar in soft glass is really used (automatically if liquid glass isn't available or the blur is off to save power) */
    val useSoftGlass: Boolean get() = navStyle != NAV_LIQUID || !ChromeCaps.liquidGlass || blurOff

    companion object {
        const val NAV_SOFT = 0
        const val NAV_LIQUID = 1
        /** Default bottom bar if none was chosen: liquid glass if available (Android 13+), otherwise soft glass */
        val defaultNav: Int get() = if (ChromeCaps.liquidGlass) NAV_LIQUID else NAV_SOFT
    }
}

object ChromeCaps {
    /** The bottom bar in liquid glass (background sampling with a RuntimeShader of miuix-blur) needs Android 13 (API 33) or newer */
    val liquidGlass: Boolean get() = Build.VERSION.SDK_INT >= 33

    /** The live blur of soft glass and top bar (haze through RenderEffect) needs Android 12 (API 31) or newer; older versions get a half-transparent color */
    val realBlur: Boolean get() = Build.VERSION.SDK_INT >= 31
}

val LocalChrome = staticCompositionLocalOf { ChromeStyle() }
