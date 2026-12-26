package com.taocrypt.micmask.skin

/**
 * test13 fix 'blank search row on the expanded page of the floating mixer': the search row must be positioned when the panel is built, at which point SkinView is not yet laid out (width = 0),
 * the old code used SkinView.listBounds (converted by width / layout.w) and got an all-zero rectangle → search row width 0, invisible and untappable, while the list had already given up 34 dp → a blank area.
 * Here it is computed directly from the 'scale after measuring' = density × user scale (same as SkinView.onMeasure), independent of layout timing. Pure Kotlin, unit-testable.
 */
object SkinGeom {
    const val BAR_DP = 34f
    /** Built-in default style (used when the skin's styles.types.search is missing / transparent) */
    val SEARCH_DEF = SkinStyle(color = 0xF2202428.toInt(), radius = 8f, stroke = SkinStroke(1f, 0x59FFFFFF),
        textColor = 0xFFFFFFFF.toInt(), iconColor = 0xE6FFFFFF.toInt(), fontSize = 13f)

    /** Search row rectangle on the expanded page [left, top, width, height] (px, relative to the panel); returns null if the layout has no list */
    fun searchBar(layout: SkinLayout, density: Float, userScale: Float): FloatArray? {
        val l = layout.list ?: return null
        val s = density * userScale
        val h = Math.round(BAR_DP * userScale * density).toFloat()
        return floatArrayOf(l.rect[0] * s, l.rect[1] * s, l.rect[2] * s, minOf(h, l.rect[3] * s))
    }

    /** Final search row style: what the skin gives overrides the built-in default; falls back to default when background / text / icon are almost transparent (alpha < 0x30), so the search row stays visible */
    fun searchStyle(types: Map<String, SkinStyle>?): SkinStyle {
        val sy = types?.get("search")?.over(SEARCH_DEF) ?: SEARCH_DEF
        fun vis(c: Int?, d: Int?) = if (c == null || (c ushr 24) < 0x30) d else c
        return SkinStyle(color = vis(sy.color, SEARCH_DEF.color), radius = sy.radius, stroke = sy.stroke,
            textColor = vis(sy.textColor, SEARCH_DEF.textColor), iconColor = vis(sy.iconColor, SEARCH_DEF.iconColor), fontSize = (sy.fontSize ?: 13f).coerceIn(8f, 24f))
    }

    /**
     * test19: background (image / video) placement: put [sw]×[sh] content in a [vw]×[vh] panel, returns the target rectangle [left, top, right, bottom] (px, relative to the panel, may exceed the panel = clipped).
     * cover = scale proportionally to fill, centre and crop the excess; contain = show whole proportionally, centred with margins; stretch (and unknown values) = stretch to the panel size.
     * The panel size is decided only by the content, the background is always computed from the panel and never changes the panel size.
     */
    fun fit(vw: Float, vh: Float, sw: Float, sh: Float, mode: String?): FloatArray {
        if (vw <= 0f || vh <= 0f || sw <= 0f || sh <= 0f || (mode != "cover" && mode != "contain")) return floatArrayOf(0f, 0f, vw, vh)
        val k = if (mode == "cover") maxOf(vw / sw, vh / sh) else minOf(vw / sw, vh / sh)
        val w = sw * k; val h = sh * k
        return floatArrayOf((vw - w) / 2f, (vh - h) / 2f, (vw + w) / 2f, (vh + h) / 2f)
    }

    /**
     * TextureView stretches the video to the view size by default; to get the [fit] effect, setTransform uses a scale [sx, sy] pivoting on the view centre (= target width / view width, target height / view height).
     */
    fun videoScale(vw: Float, vh: Float, sw: Float, sh: Float, mode: String?): FloatArray {
        val r = fit(vw, vh, sw, sh, mode)
        if (vw <= 0f || vh <= 0f) return floatArrayOf(1f, 1f)
        return floatArrayOf((r[2] - r[0]) / vw, (r[3] - r[1]) / vh)
    }
}
