package com.taocrypt.micmask

import android.content.Context
import java.io.File

/**
 * FCPE pitch model (only used when the real-time AI voice changer's "pitch algorithm" is FCPE; the default is still RMVPE).
 *
 *  - Model: fcpe_c_v001 bundled with torchfcpe 0.0.4 (MIT, © 2023 CN_ChiTu, https://github.com/CNChTu/FCPE),
 *    exported to ONNX by MicMask and INT8 (static QDQ) quantized: input mel [1,T,128] → output salience [1,T,360].
 *    The mel front end and decoding are in core/Fcpe.kt.
 *  - Imported by the user like HuBERT / RMVPE. Upstream's official file: 14,787,314 B, sha256 46c0e81a0d115e068f49df8d957fb29cc19d7e101b23013ce933e190de84f7e6.
 *  - Stored in ModelStore.internalDir under the original file name; if present, handed to the shell together with the rest when real-time voice changing starts (ModelStore.liveNames),
 *    so switching algorithms during voice changing doesn't resend the model.
 */
object FcpeStore {
    const val FILE = ModelStore.FCPE


    /** Downloads land via a .part rename, so if the file exists it is complete (sha256 verified against the manifest during download) */
    fun file(ctx: Context): File? = ModelStore.locate(ctx, FILE)?.takeIf { it.length() > 0 }
    fun ready(ctx: Context) = file(ctx) != null


    fun delete(ctx: Context) { ModelStore.candidateDirs(ctx).forEach { File(it, FILE).delete() } }
}
