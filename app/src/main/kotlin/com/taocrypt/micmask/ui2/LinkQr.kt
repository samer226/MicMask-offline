package com.taocrypt.micmask.ui2

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.taocrypt.micmask.R
import androidx.compose.ui.platform.LocalContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.taocrypt.micmask.tr

/*
 * Link QR-code pairing (2.1.1-alpha.13):
 *  - Receiver: [QrImage] draws micmask://link?h=…&c=… (compact form) as a QR code with zxing core (since 2.1.1-alpha.14: error correction H, rounded white card, app icon in the middle; under the dark theme it is still dark blocks on white so it can be scanned);
 *  - Sender: [rememberQrScanner] first requests the camera permission as needed and, if denied, prompts to type it in by hand; once granted it opens the zxing-android-embedded scan screen, QR only.
 */

/**
 * QR matrix (recomputed only when the content changes); returns null on errors such as content that is too long.
 * 2.1.1-alpha.14: content changed to the compact form (about 40-90 characters), error correction raised to H (about 30% can be covered), still scannable with a logo in the middle; the outer margin is drawn by [QrImage] itself, so 0 here.
 */
internal fun qrMatrix(text: String, ec: ErrorCorrectionLevel = ErrorCorrectionLevel.H): BitMatrix? = runCatching {
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(
        EncodeHintType.ERROR_CORRECTION to ec, EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))
}.getOrNull()

/**
 * QR code (2.1.1-alpha.14 polish): rounded white card + 2 modules of quiet zone (white background with dark blocks in both light and dark themes, to keep scan contrast);
 * data dots drawn as small rounded squares, the three finder corners as a rounded frame + rounded solid block; the app icon (float_logo, about 20% of the side,
 * with a white rounded backing under it and the data dots there cleared; H-level error correction can absorb that) in the middle, the logo area not exceeding about 7% of the code area.
 */
@Composable
internal fun QrImage(text: String, modifier: Modifier = Modifier) {
    val m = remember(text) { qrMatrix(text) } ?: return
    val logo = ImageBitmap.imageResource(R.drawable.float_logo)
    val dark = Color(0xFF1B1530)          // dark purple-black close to the icon background; scan contrast is about the same as pure black
    Canvas(modifier.aspectRatio(1f)) {
        val n = m.width
        val quiet = 2                      // quiet-zone modules (included in the card)
        val cell = size.minDimension / (n + quiet * 2)
        val off = cell * quiet
        // rounded white background
        drawRoundRect(Color.White, cornerRadius = CornerRadius(cell * 2.2f))
        // logo placeholder: centered, odd module width, about 20% of the side
        var lg = (n * 0.20f).toInt().coerceAtLeast(5); if (lg % 2 == 0) lg++
        val l0 = (n - lg) / 2; val l1 = l0 + lg
        fun inFinder(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
        fun inLogo(x: Int, y: Int) = x in l0 until l1 && y in l0 until l1
        val r = CornerRadius(cell * 0.32f)
        val inset = cell * 0.06f
        for (y in 0 until n) for (x in 0 until n) {
            if (!m[x, y] || inFinder(x, y) || inLogo(x, y)) continue
            drawRoundRect(dark, Offset(off + x * cell + inset, off + y * cell + inset), Size(cell - inset * 2, cell - inset * 2), r)
        }
        // finder corners: 7x7 rounded outer frame (1 module thick) + 3x3 rounded solid block
        fun finder(fx: Int, fy: Int) {
            val o = Offset(off + fx * cell, off + fy * cell)
            drawRoundRect(dark, Offset(o.x + cell / 2, o.y + cell / 2), Size(cell * 6, cell * 6), CornerRadius(cell * 1.6f), style = Stroke(width = cell))
            drawRoundRect(dark, Offset(o.x + cell * 2, o.y + cell * 2), Size(cell * 3, cell * 3), CornerRadius(cell * 0.9f))
        }
        finder(0, 0); finder(n - 7, 0); finder(0, n - 7)
        // logo: white rounded backing + icon
        val lx = off + l0 * cell; val lw = lg * cell
        drawRoundRect(Color.White, Offset(lx, lx), Size(lw, lw), CornerRadius(lw * 0.24f))
        val pad = lw * 0.08f
        drawImage(logo, srcOffset = IntOffset.Zero, srcSize = IntSize(logo.width, logo.height),
            dstOffset = IntOffset((lx + pad).toInt(), (lx + pad).toInt()), dstSize = IntSize((lw - pad * 2).toInt(), (lw - pad * 2).toInt()))
    }
}

private fun hasCamera(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * Returns the "start scanning" function. [onText] receives the scanned text; not called when the user cancels; [onDenied] is called when the camera permission is denied (the UI then asks for manual entry).
 */
@Composable
internal fun rememberQrScanner(onText: (String) -> Unit, onDenied: () -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.takeIf { it.isNotEmpty() }?.let(onText) }
    fun launch() = scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(tr("对准接收端「传音」页上的二维码"))
        .setBeepEnabled(false).setOrientationLocked(false))
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) launch() else onDenied() }
    return { if (hasCamera(ctx)) launch() else perm.launch(android.Manifest.permission.CAMERA) }
}
