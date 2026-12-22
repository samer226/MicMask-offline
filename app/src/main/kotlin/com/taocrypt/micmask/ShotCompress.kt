package com.taocrypt.micmask

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import java.io.File

/**
 * 12-19 (decided by the user): feedback screenshots are compressed locally before the upload, quality first, text has to stay readable (same rule as ShotCompress in DeskFeedback.kt of the desktop version):
 *  - up to 1 MB and a long side of up to 2560 px: unchanged; GIFs (may be animated) unchanged.
 *  - otherwise the long side is reduced to 2560 px (only smaller, never larger, bilinear), turned upright by EXIF, transparent parts on white, saved as JPEG with quality 92.
 *  - the original is used if the result isn't smaller, or if it can't be read / written (only logged).
 * The results are in cacheDir/feedback-shots; files older than a day are removed on the way.
 */
object ShotCompress {
    const val MAX_SIDE = 2560
    const val QUALITY = 92
    const val SKIP_BYTES = 1L shl 20

    /** Target size (pure function, covered by unit tests): if the long side is over [MAX_SIDE] scale it down to [MAX_SIDE], otherwise as it is */
    fun target(w: Int, h: Int): Pair<Int, Int> {
        val m = maxOf(w, h)
        if (m <= MAX_SIDE || m <= 0) return w to h
        val k = MAX_SIDE.toDouble() / m
        return maxOf(1, Math.round(w * k).toInt()) to maxOf(1, Math.round(h * k).toInt())
    }

    /** Returns the compressed file; null if it isn't needed, doesn't get smaller or fails (the caller uses the original) */
    fun compress(ctx: Context, uri: Uri, name: String, size: Long): File? = runCatching {
        val cr = ctx.contentResolver
        if (cr.getType(uri) == "image/gif" || name.endsWith(".gif", ignoreCase = true)) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val rot = runCatching {
            cr.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull()?.let { when (it) { android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90; android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180; android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270; else -> 0 } } ?: 0
        if (size in 0..SKIP_BYTES && maxOf(o.outWidth, o.outHeight) <= MAX_SIDE && rot == 0) return null
        // First a coarse reduction by a power of 2 (saves memory when decoding) that stays at or above the target, then the exact scaling
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= MAX_SIDE) s *= 2
        val src = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: return null
        val (w0, h0) = target(src.width, src.height)
        val (w, h) = if (rot == 90 || rot == 270) h0 to w0 else w0 to h0
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val m = Matrix().apply {
            postScale(w0.toFloat() / src.width, h0.toFloat() / src.height)
            postRotate(rot.toFloat())
            val r = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()); mapRect(r); postTranslate(-r.left, -r.top)
        }
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
        src.recycle()
        val dir = File(ctx.cacheDir, "feedback-shots").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
        val base = name.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(60).ifBlank { "shot" }
        val f = File(dir, "$base-${System.nanoTime()}.jpg")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        out.recycle()
        if (size > 0 && f.length() >= size && rot == 0) { f.delete(); null }
        else { L.i("feedback: screenshot compressed ${o.outWidth}x${o.outHeight} ${size / 1024}KB → ${w}x$h ${f.length() / 1024}KB"); f }
    }.getOrElse { L.w("feedback: compressing the screenshot failed, using the original ${it.message}"); null }
}
