package com.taocrypt.micmask.skin

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** test19: background placement (cover / contain / stretch) and TextureView video scaling: the background is computed from the panel and does not change the panel size */
class SkinFitTest {
    @Test fun coverCropsCentered() {
        // 1920×1080 video in a 300×168 panel: scaled up uniformly until both width and height are covered, centered vertically, slightly excess width is cropped
        val r = SkinGeom.fit(300f, 168f, 1920f, 1080f, "cover")
        val k = maxOf(300f / 1920f, 168f / 1080f)
        assertArrayEquals(floatArrayOf((300f - 1920f * k) / 2, (168f - 1080f * k) / 2, (300f + 1920f * k) / 2, (168f + 1080f * k) / 2), r, 1e-3f)
        // Portrait video into a landscape panel: fills left to right, cropped top and bottom
        val v = SkinGeom.fit(300f, 100f, 100f, 200f, "cover")
        assertArrayEquals(floatArrayOf(0f, -250f, 300f, 350f), v, 1e-3f)
    }

    @Test fun containAndStretch() {
        assertArrayEquals(floatArrayOf(100f, 0f, 200f, 100f), SkinGeom.fit(300f, 100f, 100f, 100f, "contain"), 1e-3f)
        assertArrayEquals(floatArrayOf(0f, 0f, 300f, 100f), SkinGeom.fit(300f, 100f, 100f, 100f, "stretch"), 1e-3f)
        assertArrayEquals(floatArrayOf(0f, 0f, 300f, 100f), SkinGeom.fit(300f, 100f, 100f, 100f, null), 1e-3f)
        // Size unknown (video width and height not read yet): stretch to the panel first, no overflow
        assertArrayEquals(floatArrayOf(0f, 0f, 300f, 100f), SkinGeom.fit(300f, 100f, 0f, 0f, "cover"), 1e-3f)
    }

    @Test fun videoScaleMatchesFit() {
        // Panel 300×100, video 100×200 (portrait): TextureView stretches by default, cover must scale 6x vertically (target height 600 / panel height 100)
        assertArrayEquals(floatArrayOf(1f, 6f), SkinGeom.videoScale(300f, 100f, 100f, 200f, "cover"), 1e-4f)
        assertArrayEquals(floatArrayOf(1f, 1f), SkinGeom.videoScale(300f, 100f, 100f, 200f, "stretch"), 1e-4f)
        // contain: shrink horizontally to 50/300
        assertArrayEquals(floatArrayOf(50f / 300f, 1f), SkinGeom.videoScale(300f, 100f, 100f, 200f, "contain"), 1e-4f)
        // Same aspect ratio: all three are 1
        for (m in listOf("cover", "contain", "stretch")) assertArrayEquals(floatArrayOf(1f, 1f), SkinGeom.videoScale(320f, 180f, 1920f, 1080f, m), 1e-4f)
    }
}
