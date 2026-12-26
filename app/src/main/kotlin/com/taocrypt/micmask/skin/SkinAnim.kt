package com.taocrypt.micmask.skin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.taocrypt.micmask.L

/**
 * Skin images: still / animated (GIF and animated WebP use the system AnimatedImageDrawable, APNG is decoded and composed frame by frame here).
 * Uses system decoders only and loads no code from the package. Frame rate limit [maxFps] (manifest.maxFps); when [setPlaying] is false it stays on the current frame,
 * in low-power mode only the first frame is decoded.
 */
abstract class SkinImage {
    abstract val w: Int
    abstract val h: Int
    abstract fun draw(c: Canvas, dst: RectF, p: Paint)
    open val animated: Boolean = false
    open fun setPlaying(on: Boolean) {}
    open fun release() {}
    /** Callback when an animated image has a new frame (main thread), SkinView redraws */
    var onFrame: (() -> Unit)? = null

    companion object {
        /** Decode (called on a background thread): in low power / API < 28 an animated image takes only the first frame */
        fun decode(bytes: ByteArray, path: String, maxFps: Int, firstFrameOnly: Boolean): SkinImage? = runCatching {
            val ext = path.substringAfterLast('.').lowercase()
            val apng = (ext == "png" || ext == "apng") && Apng.isApng(bytes)
            when {
                apng && !firstFrameOnly -> Apng(bytes, maxFps)
                !apng && (ext == "gif" || ext == "webp") && !firstFrameOnly && Build.VERSION.SDK_INT >= 28 -> {
                    val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)))
                    if (d is android.graphics.drawable.AnimatedImageDrawable) Sys(d, maxFps) else Sys(d, maxFps)
                }
                else -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { Still(it) }   // APNG without animation is just the first frame of an ordinary PNG
            }
        }.onFailure { L.w("Skin image decode failed $path: ${it.message}") }.getOrNull()
    }

    class Still(val bmp: Bitmap) : SkinImage() {
        override val w get() = bmp.width
        override val h get() = bmp.height
        override fun draw(c: Canvas, dst: RectF, p: Paint) { c.drawBitmap(bmp, null, dst, p) }
        override fun release() { bmp.recycle() }
    }

    /** System Drawable (AnimatedImageDrawable for GIF / animated WebP); redraws throttled to maxFps */
    class Sys(val d: Drawable, maxFps: Int) : SkinImage() {
        private val minGap = 1000L / maxFps.coerceIn(1, 60)
        private var last = 0L
        private val main = Handler(android.os.Looper.getMainLooper())
        private var queued = false
        private val fire = Runnable { queued = false; last = SystemClock.uptimeMillis(); onFrame?.invoke() }
        override val w get() = d.intrinsicWidth
        override val h get() = d.intrinsicHeight
        override val animated get() = d is Animatable
        init {
            d.callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) {
                    if (queued) return
                    val gap = SystemClock.uptimeMillis() - last
                    queued = true
                    if (gap >= minGap) main.post(fire) else main.postDelayed(fire, minGap - gap)
                }
                override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) { main.postAtTime(what, who, `when`) }
                override fun unscheduleDrawable(who: Drawable, what: Runnable) { main.removeCallbacks(what, who) }
            }
        }
        override fun draw(c: Canvas, dst: RectF, p: Paint) {
            d.setBounds(dst.left.toInt(), dst.top.toInt(), dst.right.toInt(), dst.bottom.toInt()); d.alpha = p.alpha; d.draw(c)
        }
        override fun setPlaying(on: Boolean) { (d as? Animatable)?.let { if (on && !it.isRunning) it.start() else if (!on && it.isRunning) it.stop() } }
        override fun release() { setPlaying(false); d.callback = null; main.removeCallbacksAndMessages(null) }
    }

    /**
     * APNG: assemble each frame into a standalone PNG from fcTL / fdAT, hand it to BitmapFactory and compose on a canvas bitmap by the dispose / blend rules.
     * Decoding is on a background thread; what is drawn is the most recently composed frame.
     */
    class Apng(data: ByteArray, maxFps: Int) : SkinImage() {
        private class Fr(val x: Int, val y: Int, val w: Int, val h: Int, val delayMs: Int, val dispose: Int, val blend: Int, val data: List<ByteArray>)
        override val w: Int
        override val h: Int
        override val animated get() = frames.size > 1
        private val head: ByteArray          // non-animation chunks after IHDR and before the first IDAT (PLTE, tRNS…)
        private val ihdr: ByteArray
        private val frames = ArrayList<Fr>()
        private val minGap = 1000 / maxFps.coerceIn(1, 60)
        private val canvasBmp: Bitmap
        private val shown: Bitmap
        private val cv: Canvas
        private val thread = HandlerThread("skin-apng").apply { start() }
        private val bg = Handler(thread.looper)
        private val main = Handler(android.os.Looper.getMainLooper())
        @Volatile private var playing = false
        private var idx = 0
        private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        private val src = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        private val lock = Any()

        init {
            fun be32(o: Int) = ((data[o].toInt() and 0xff) shl 24) or ((data[o + 1].toInt() and 0xff) shl 16) or ((data[o + 2].toInt() and 0xff) shl 8) or (data[o + 3].toInt() and 0xff)
            fun be16(o: Int) = ((data[o].toInt() and 0xff) shl 8) or (data[o + 1].toInt() and 0xff)
            var p = 8; var ih: ByteArray? = null; val hd = java.io.ByteArrayOutputStream()
            var cur: IntArray? = null; var curData = ArrayList<ByteArray>(); var seenIdat = false
            fun flush() { cur?.let { f -> frames += Fr(f[0], f[1], f[2], f[3], f[4], f[5], f[6], curData) }; cur = null; curData = ArrayList() }
            while (p + 12 <= data.size) {
                val len = be32(p); val t = String(data, p + 4, 4, Charsets.ISO_8859_1); val d = p + 8
                if (len < 0 || d + len + 4 > data.size) break
                when (t) {
                    "IHDR" -> ih = data.copyOfRange(d, d + len)
                    "fcTL" -> {
                        flush()
                        val num = be16(d + 20); val den = be16(d + 22).let { if (it == 0) 100 else it }
                        cur = intArrayOf(be32(d + 12), be32(d + 16), be32(d + 4), be32(d + 8), maxOf(10, num * 1000 / den), data[d + 24].toInt(), data[d + 25].toInt())
                    }
                    "IDAT" -> { seenIdat = true; if (cur != null) curData += data.copyOfRange(d, d + len) }
                    "fdAT" -> if (cur != null && len > 4) curData += data.copyOfRange(d + 4, d + len)
                    "IEND" -> break
                    "acTL" -> {}
                    else -> if (!seenIdat && t != "IHDR") { hd.write(data, p, 12 + len) }
                }
                p += 12 + len
            }
            flush()
            ihdr = ih ?: throw IllegalArgumentException("no IHDR")
            head = hd.toByteArray()
            w = ((ihdr[0].toInt() and 0xff) shl 24) or ((ihdr[1].toInt() and 0xff) shl 16) or ((ihdr[2].toInt() and 0xff) shl 8) or (ihdr[3].toInt() and 0xff)
            h = ((ihdr[4].toInt() and 0xff) shl 24) or ((ihdr[5].toInt() and 0xff) shl 16) or ((ihdr[6].toInt() and 0xff) shl 8) or (ihdr[7].toInt() and 0xff)
            require(frames.isNotEmpty() && w in 1..SkinPackage.MAX_IMG_SIDE && h in 1..SkinPackage.MAX_IMG_SIDE)
            canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            shown = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            cv = Canvas(canvasBmp)
            render(0)
        }

        private fun chunk(o: java.io.ByteArrayOutputStream, t: String, d: ByteArray) {
            val tb = t.toByteArray(Charsets.ISO_8859_1)
            fun i32(v: Int) { o.write(v ushr 24); o.write(v ushr 16); o.write(v ushr 8); o.write(v) }
            i32(d.size); o.write(tb); o.write(d)
            val crc = java.util.zip.CRC32(); crc.update(tb); crc.update(d); i32(crc.value.toInt())
        }
        private fun frameBitmap(f: Fr): Bitmap? {
            val o = java.io.ByteArrayOutputStream()
            o.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            val ih = ihdr.copyOf()
            fun put(off: Int, v: Int) { ih[off] = (v ushr 24).toByte(); ih[off + 1] = (v ushr 16).toByte(); ih[off + 2] = (v ushr 8).toByte(); ih[off + 3] = v.toByte() }
            put(0, f.w); put(4, f.h)
            chunk(o, "IHDR", ih); o.write(head)
            f.data.forEach { chunk(o, "IDAT", it) }
            chunk(o, "IEND", ByteArray(0))
            val b = o.toByteArray()
            return BitmapFactory.decodeByteArray(b, 0, b.size)
        }
        private var prevSave: Bitmap? = null
        private fun render(i: Int) {
            val f = frames[i]
            if (i == 0) cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), clear)
            if (f.dispose == 2) prevSave = Bitmap.createBitmap(canvasBmp, f.x.coerceIn(0, w - 1), f.y.coerceIn(0, h - 1), f.w.coerceAtMost(w - f.x.coerceIn(0, w - 1)), f.h.coerceAtMost(h - f.y.coerceIn(0, h - 1)))
            val fb = frameBitmap(f)
            if (fb != null) { cv.drawBitmap(fb, f.x.toFloat(), f.y.toFloat(), if (f.blend == 0) src else null); fb.recycle() }
            synchronized(lock) { Canvas(shown).drawBitmap(canvasBmp, 0f, 0f, src) }
            when (f.dispose) {
                1 -> cv.drawRect(f.x.toFloat(), f.y.toFloat(), (f.x + f.w).toFloat(), (f.y + f.h).toFloat(), clear)
                2 -> prevSave?.let { cv.drawBitmap(it, f.x.toFloat(), f.y.toFloat(), src); it.recycle(); prevSave = null }
            }
        }
        private val step = object : Runnable { override fun run() {
            if (!playing) return
            val t0 = SystemClock.uptimeMillis()
            idx = (idx + 1) % frames.size
            runCatching { render(idx) }
            main.post { onFrame?.invoke() }
            val wait = maxOf(frames[idx].delayMs, minGap) - (SystemClock.uptimeMillis() - t0)
            bg.postDelayed(this, maxOf(1L, wait.toLong()))
        } }
        override fun draw(c: Canvas, dst: RectF, p: Paint) { synchronized(lock) { c.drawBitmap(shown, null, dst, p) } }
        override fun setPlaying(on: Boolean) {
            if (on == playing || frames.size < 2) return
            playing = on
            bg.removeCallbacks(step)
            if (on) bg.postDelayed(step, maxOf(frames[idx].delayMs, minGap).toLong())
        }
        override fun release() { playing = false; bg.removeCallbacksAndMessages(null); thread.quitSafely() }

        companion object {
            fun isApng(b: ByteArray): Boolean {
                var p = 8
                while (p + 12 <= b.size) {
                    val len = ((b[p].toInt() and 0xff) shl 24) or ((b[p + 1].toInt() and 0xff) shl 16) or ((b[p + 2].toInt() and 0xff) shl 8) or (b[p + 3].toInt() and 0xff)
                    val t = String(b, p + 4, 4, Charsets.ISO_8859_1)
                    if (t == "acTL") return true
                    if (t == "IDAT" || len < 0) return false
                    p += 12 + len
                }
                return false
            }
        }
    }
}

/** Draw nine-patch / plain stretch */
internal object SkinDraw {
    fun image(c: Canvas, img: SkinImage, slice: IntArray?, dst: RectF, p: Paint, density: Float) {
        if (slice == null || img !is SkinImage.Still) { img.draw(c, dst, p); return }
        val b = img.bmp; val (l, t, r, bt) = slice.toList()
        val sx = intArrayOf(0, l, b.width - r, b.width); val sy = intArrayOf(0, t, b.height - bt, b.height)
        if (sx[1] > sx[2] || sy[1] > sy[2]) { img.draw(c, dst, p); return }
        val dl = l * density; val dr = r * density; val dt = t * density; val db = bt * density
        val dx = floatArrayOf(dst.left, dst.left + dl, dst.right - dr, dst.right); val dy = floatArrayOf(dst.top, dst.top + dt, dst.bottom - db, dst.bottom)
        val s = Rect(); val d = RectF()
        for (i in 0..2) for (j in 0..2) {
            s.set(sx[i], sy[j], sx[i + 1], sy[j + 1]); d.set(dx[i], dy[j], dx[i + 1], dy[j + 1])
            if (s.width() > 0 && s.height() > 0 && d.width() > 0 && d.height() > 0) c.drawBitmap(b, s, d, p)
        }
    }
}
