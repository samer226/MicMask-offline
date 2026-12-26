package com.taocrypt.micmask.skin

import android.content.Context
import android.view.View
import android.widget.FrameLayout

/**
 * test19: skin panel container (shared by the kX floating panel and the mixer floating window): the panel size is decided only by the content (non-background children), background layers (video / image / dim layers added with [addBg])
 * are measured again EXACTLY to the actual panel size after the content is measured, and take no part in measuring the panel.
 * Reason: FrameLayout re-measures children to its own size only when there are ≥ 2 MATCH_PARENT children; and the default onMeasure of TextureView etc. in a WRAP parent
 * first measures to the maximum size given by the parent → the video background stretched the floating window to nearly full screen height (seen by a user). Background views themselves should also measure 0 when not EXACTLY (see [SkinVideo.onMeasure], [BgLayer]).
 */
class SkinBgFrame(ctx: Context) : FrameLayout(ctx) {
    private val bgs = HashSet<View>()

    /** Add a background layer (stacked under the content in the order added: the first added is at the bottom) */
    fun addBg(v: View) { bgs += v; addView(v, bgs.size - 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

    override fun removeView(view: View?) { bgs.remove(view); super.removeView(view) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val w = measuredWidth - paddingLeft - paddingRight; val h = measuredHeight - paddingTop - paddingBottom
        for (v in bgs) if (v.visibility != GONE && v.parent === this)
            v.measure(MeasureSpec.makeMeasureSpec(maxOf(0, w), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(0, h), MeasureSpec.EXACTLY))
    }

    /** Base class of background layers that take no part in measuring: measure 0 when not EXACTLY */
    open class BgLayer(ctx: Context) : View(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            fun dim(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
            setMeasuredDimension(dim(widthMeasureSpec), dim(heightMeasureSpec))
        }
    }
}
