package com.taocrypt.micmask

import android.content.Context
import java.io.File

/**
 * FCPE pitch model (only used when the real-time AI voice changer's "pitch algorithm" is FCPE; the default is still RMVPE).
 *
 *  - Model: fcpe_c_v001 bundled with torchfcpe 0.0.4 (MIT, © 2023 CN_ChiTu, https://github.com/CNChTu/FCPE),
 *    exported to ONNX by MicMask and INT8 (static QDQ) quantized: input mel [1,T,128] → output salience [1,T,360].
 *    The mel front end and decoding are in core/Fcpe.kt.
 *  - Like HuBERT / RMVPE, downloaded only from model repositories the user added (Settings → Model repositories); no URL hard-coded in the app:
 *    the "pitch" section of the models.json manifest (see ModelRepo); sha256 / size come from the manifest and are verified; multiple repositories take priority in repository order,
 *    entries with the same sha256 fall back in turn. Not in the base section: old versions treat base as base files every voice must download.
 *    Current file in the official repository: 14,787,314 B, sha256 46c0e81a0d115e068f49df8d957fb29cc19d7e101b23013ce933e190de84f7e6.
 *  - Stored in ModelStore.internalDir under the original file name; if downloaded, handed to the shell together with the rest when real-time voice changing starts (ModelStore.liveNames),
 *    so switching algorithms during voice changing doesn't resend the model.
 */
object FcpeStore {
    const val FILE = ModelStore.FCPE

    /** FCPE not available from repositories: [noRepo] = no repository added / enabled; otherwise none of the enabled repositories' manifests has FCPE */
    class Missing(val noRepo: Boolean) : java.io.IOException(
        if (noRepo) tr("没有启用的模型仓库") else tr("已添加的模型仓库里没有 FCPE 模型"))

    /** Downloads land via a .part rename, so if the file exists it is complete (sha256 verified against the manifest during download) */
    fun file(ctx: Context): File? = ModelStore.locate(ctx, FILE)?.takeIf { it.length() > 0 }
    fun ready(ctx: Context) = file(ctx) != null

    /** Download from repository manifest [man] and verify (size + sha256); [man] null means no enabled repository. Throws [Missing] if unavailable; other failures throw exceptions whose message is shown to the user */
    fun download(ctx: Context, man: com.taocrypt.micmask.repo.ModelRepo.Manifest?, progress: (Float) -> Unit) {
        if (ready(ctx)) { progress(1f); return }
        if (man == null) throw Missing(true)
        if (!com.taocrypt.micmask.repo.ModelRepo.downloadPitch(man, FILE, File(ModelStore.internalDir(ctx), FILE), progress)) throw Missing(false)
    }

    fun delete(ctx: Context) { ModelStore.candidateDirs(ctx).forEach { File(it, FILE).delete() } }
}
