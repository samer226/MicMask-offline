package com.taocrypt.micmask.ui2

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

// ------------------------------------------------------------------ App theme (appearance settings in prefs "ui"), used by the app and the floating windows

/** Main colors to choose from (Settings → Appearance → Main color); item 0, "from the wallpaper" = no main color, the system's dynamic colors */
internal val KeyColors get() = listOf(tr("壁纸取色") to null, tr("蓝") to Color(0xFF3482FF), tr("绿") to Color(0xFF36D167),
    tr("紫") to Color(0xFF7C4DFF), tr("橙") to Color(0xFFFF5722), tr("粉") to Color(0xFFE91E63), tr("青") to Color(0xFF00BCD4))

/** Miuix theme from the appearance settings: [mode] 0 as the system, 1 light, 2 dark; [monet] dynamic colors; [key] index of the main color (see [KeyColors]) */
internal fun micMaskThemeController(mode: Int, monet: Boolean, key: Int): ThemeController {
    val m = when (mode) {
        1 -> if (monet) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
        2 -> if (monet) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
        else -> if (monet) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
    }
    return if (monet) ThemeController(m, keyColor = KeyColors.getOrNull(key)?.second, paletteStyle = ThemePaletteStyle.TonalSpot)
    else ThemeController(m)
}

/** With dark + pure black, background / surfaces become #000 and cards a very dark gray to keep the layers (saves power on OLED) */
@Composable
internal fun OledTheme(controller: ThemeController, oled: Boolean, content: @Composable () -> Unit) {
    MiuixTheme(controller = controller) {
        val base = MiuixTheme.colorScheme
        // uiround3: with "pure black and dark" the content used to be wrapped in an inner MiuixTheme, otherwise content() was called directly; these are different call sites,
        // so every change of light / dark or pure black destroyed and rebuilt the whole screen, and all rememberSaveable (current subpage, tab, scroll position) was lost and it went back to the home page.
        // Now there is always the same inner MiuixTheme and only the colors change (the MiuixTheme with colors only overrides colors / fonts / press / overscroll, with the same values as outside), so the composition keeps its structure.
        val black = Color.Black
        val colors = if (oled && base.background.luminance() < 0.5f) base.copy(background = black, surface = black, surfaceVariant = black,
            surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF1A1A1A),
            surfaceContainerHighest = Color(0xFF222222)) else base
        MiuixTheme(colors = colors, content = content)
    }
}

/**
 * For screens outside [V2App] (such as the floating window of a Service): reads the same appearance settings and uses the same Miuix theme as the app (light / dark, dynamic colors, main color, pure black).
 * The settings are read once when the floating window opens; changes made while it is open apply the next time.
 */
@Composable
fun MicMaskTheme(ctx: Context, content: @Composable () -> Unit) {
    val sp = remember { ctx.getSharedPreferences("ui", 0) }
    val mode = sp.getInt("mode", 0); val monet = sp.getBoolean("monet", true); val key = sp.getInt("key", 0); val oled = sp.getBoolean("oled", false)
    val controller = remember(mode, monet, key) { micMaskThemeController(mode, monet, key) }
    OledTheme(controller, oled, content)
}
