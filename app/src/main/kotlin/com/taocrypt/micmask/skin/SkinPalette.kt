package com.taocrypt.micmask.skin

/**
 * test12: 6 preset palettes of the style editor (pure data, unit-testable). Applied in one tap to all widget types and the backgrounds of both layouts (writes colour fields only, images / sizes / fonts untouched),
 * a single snapshot by [SkinDoc.applyPalette], can be undone as a whole.
 */
class SkinPalette(val key: String, val name: String, val bg: String, val surface: String, val accent: String, val track: String,
                  val text: String, val icon: String, val thumb: String, val stroke: String) {
    /** (type, field, colour); type background = layout background (the background class in styles is written too, old skins may use either) */
    fun entries(): List<Triple<String, String, String>> = buildList {
        for (t in listOf("knob", "slider", "meter", "toggle", "list")) { add(Triple(t, "trackColor", track)); add(Triple(t, "fillColor", accent)); add(Triple(t, "thumbColor", thumb)) }
        for (t in listOf("button", "toggle", "ball", "search")) { add(Triple(t, "color", surface)); add(Triple(t, "iconColor", icon)) }
        add(Triple("ball", "stroke.color", stroke))
        for (t in listOf("knob", "slider", "button", "toggle", "meter", "label", "list", "search", "ball")) add(Triple(t, "textColor", text))
        add(Triple("list", "color", surface))
        add(Triple("background", "color", bg))
    }

    companion object {
        val ALL = listOf(
            SkinPalette("dark", "深色默认", "#1C1C1EF0", "#2C2C2E", "#3482FF", "#48484A", "#FFFFFF", "#E5E5EA", "#FFFFFF", "#3A3A3C"),
            SkinPalette("light", "浅色", "#F2F2F7F0", "#FFFFFF", "#007AFF", "#D1D1D6", "#1C1C1E", "#3A3A3C", "#FFFFFF", "#C7C7CC"),
            SkinPalette("neon", "霓虹", "#0B0B1AF0", "#1A1033", "#FF2BD6", "#2A1F4D", "#E8F7FF", "#3DF5FF", "#3DF5FF", "#FF2BD6"),
            SkinPalette("warm", "暖橙", "#2A1A10F0", "#3D2616", "#FF8A2B", "#5A3A22", "#FFF1E3", "#FFC48A", "#FFE2C4", "#6B4426"),
            SkinPalette("mint", "薄荷", "#10241FF0", "#17352D", "#3DDC97", "#24493F", "#E9FFF6", "#9FF2CF", "#E9FFF6", "#2B5A4D"),
            SkinPalette("contrast", "高对比", "#000000", "#000000", "#FFD60A", "#FFFFFF", "#FFFFFF", "#FFFFFF", "#FFD60A", "#FFFFFF"),
        )
    }
}
