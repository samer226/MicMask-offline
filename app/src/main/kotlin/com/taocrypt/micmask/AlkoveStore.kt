package com.taocrypt.micmask

import ai.alkove.Models
import ai.alkove.Resampler
import ai.alkove.VoiceprintLearner
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File

/**
 * Voiceprint focus (Alkove Focus, app process side): on-demand model download, Timbre voiceprint learning, voiceprint JSON storage.
 * Design based on the Alkove integration proposal the user forwarded (alkove-micmask.patch), rewritten for the current state of this repository.
 *
 *  - Models: only the three .alk files Focus / Cue / Timbre are downloaded (about 4.5 MB in total); not in the repository, not in the APK.
 *    Cue is required by models.need("focus","cue") when ai.alkove.Live is constructed; Timbre is required for Focus voiceprints / remote recognition.
 *    URLs are pinned to the revision of the SDK 0.5.0 built-in manifest (crates/core/models.json), not main; sha256 matches the official HF repository's
 *    alkove-*.json manifests. Tried in order hf-mirror.com → huggingface.co (ModelRepo.downloadDirect, size + sha256 verified),
 *    stored in ModelStore.internalDir under the original file name. When real-time voice changing starts they go to the shell with the other models via TX_LIVE_MODELS (ModelStore.liveNames).
 *  - Voiceprint: built-in mic 48 kHz recording → Alkove Resampler down to 16 kHz → one 1.5 s window at a time fed to VoiceprintLearner,
 *    done once 4 mutually consistent voiced windows are collected (about 6 s of speech), recording at most [ENROLL_MAX_S] seconds. The recording is not saved;
 *    only Voiceprint.toJson() is stored in the app's private directory and handed to the shell for persistence at the end of the tune Parcel.
 *  - When upgrading the SDK: replace [MODELS] below with the values from the new version's models.json (on a mismatch Models.load reports models.hash).
 */
object AlkoveStore {
    class Spec(val key: String, val repo: String, val file: String, val size: Long, val sha256: String, val revision: String)

    /** Model manifest of ai.alkove:alkove:0.5.0 (checked against the manifest embedded in libalkove.so and the HF repository's alkove-*.json) */
    val MODELS = listOf(
        Spec("focus", "alkove-focus-1", "alkove-focus-1.alk", 2_320_032L,
            "25028c1f9faf765ccab4076716b5e8a8e756cd7662babd2bc078951982df5ce4", "69075e56ca39f9bc09bcf41c3f79288a2d753989"),
        Spec("cue", "alkove-cue-1-preview", "alkove-cue-1-preview.alk", 1_199_892L,
            "19e8b6c66ee9ce23bba3b8011f03827c5ba4bb2fe8bec25fe07558a78950190a", "0e1f30380bdfb3201b5d4fd7d9e4197f71f11a60"),
        Spec("timbre", "alkove-timbre-1", "alkove-timbre-1.alk", 970_064L,
            "fc94dfff533f1a4fb2abea172c1f5ff7a92cc00c6331275ea1a26e38f877b0e8", "cb87ad720218e582f114d89b5a6936b9fd3f811a"),
    )
    val FILES: List<String> get() = MODELS.map { it.file }
    val TOTAL_BYTES: Long get() = MODELS.sumOf { it.size }

    /** Download URLs for the same file, tried in order: hf-mirror first (mainland China), fixed revision */
    fun urls(s: Spec) = listOf(
        "https://hf-mirror.com/alkove-ai/${s.repo}/resolve/${s.revision}/${s.file}",
        "https://huggingface.co/alkove-ai/${s.repo}/resolve/${s.revision}/${s.file}",
    )

    // ---------------------------------------------------------------- Models
    fun modelFile(ctx: Context, s: Spec): File? = ModelStore.locate(ctx, s.file)?.takeIf { it.length() == s.size }
    fun modelsReady(ctx: Context) = MODELS.all { modelFile(ctx, it) != null }

    /** Download missing models (trying mirrors in turn, sha256 verified); [progress] is the combined progress of all three. Throws on failure, the message is shown to the user */
    fun download(ctx: Context, progress: (Float) -> Unit) {
        val total = TOTAL_BYTES.toFloat()
        var before = 0L
        for (s in MODELS) {
            if (modelFile(ctx, s) == null) {
                val dst = File(ModelStore.internalDir(ctx), s.file)
                com.taocrypt.micmask.repo.ModelRepo.downloadDirect(urls(s), dst, s.sha256, s.size) { p -> progress((before + p * s.size) / total) }
            }
            before += s.size
        }
        checkManifest()
        progress(1f)
    }

    /** If the SDK's embedded manifest differs from the values pinned above (SDK upgraded without updating this), log a warning; skipped when the native library can't be read */
    private fun checkManifest() = runCatching {
        @Suppress("UNCHECKED_CAST")
        val m = Models.MANIFEST["models"] as? Map<String, Any?> ?: return@runCatching
        for (s in MODELS) {
            val sha = (m[s.key] as? Map<*, *>)?.get("sha256") as? String
            if (sha != null && sha != s.sha256) L.w("Alkove SDK manifest: sha256 of ${s.key} differs from the one pinned in AlkoveStore; update it from the new models.json")
        }
    }.onFailure { L.w("Alkove manifest check skipped: ${it.message}") }

    // ---------------------------------------------------------------- Voiceprint storage
    fun printFile(ctx: Context) = File(File(ctx.filesDir, "voiceprint"), "alkove-voiceprint.json")
    fun loadPrint(ctx: Context): String? = printFile(ctx).takeIf { it.isFile }?.let { f -> runCatching { f.readText() }.getOrNull() }?.takeIf { it.isNotBlank() }
    /** Enrollment time (null = not enrolled) */
    fun printTime(ctx: Context): Long? = printFile(ctx).takeIf { it.isFile && it.length() > 0 }?.lastModified()
    fun deletePrint(ctx: Context) { printFile(ctx).delete() }
    private fun savePrint(ctx: Context, json: String) {
        val f = printFile(ctx); f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(json)
        f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException(tr("改名失败：{0}", f.name))
    }

    // ---------------------------------------------------------------- Voiceprint learning (Timbre)
    const val ENROLL_S = 8
    const val ENROLL_MAX_S = 16
    private const val SR = 48000
    private const val SR16 = 16000
    /** VoiceprintLearner.offer does not join windows across calls: give it exactly one 1.5 s window each time */
    private const val WIN16 = SR16 * 3 / 2

    class Result(val accepted: Int, val rejected: Int, val seconds: Int)

    /**
     * Record and learn the voiceprint, blocking; when [cancel] returns true, stop early and throw. [tick] reports seconds recorded, learning progress 0..1 and the current level in dBFS.
     * Stops as soon as enough is learned (usually about [ENROLL_S] seconds); throws if still not enough after [ENROLL_MAX_S] seconds. The caller must already hold the RECORD_AUDIO permission.
     */
    @SuppressLint("MissingPermission")
    fun enroll(ctx: Context, cancel: () -> Boolean, tick: (Int, Float, Float) -> Unit): Result {
        val tf = MODELS.first { it.key == "timbre" }.let { modelFile(ctx, it) } ?: throw IllegalStateException(tr("声纹聚焦模型还没下载"))
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t0 = System.nanoTime()
        Models.load(listOf("timbre"), files = mapOf("timbre" to tf), download = false).use { models ->
            VoiceprintLearner(models).use { learner ->
                Resampler(SR, SR16).use { rs ->
                    val rec = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SR / 5 * 2))
                    if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException(tr("无法创建 AudioRecord（麦克风被占用？）")) }
                    val buf = ShortArray(SR / 10); val fb = FloatArray(buf.size)
                    val acc = FloatArray(WIN16 * 2); var nAcc = 0
                    var accepted = 0; var rejected = 0; var got = 0; var lastSec = -1; var progress = 0.0
                    try {
                        rec.startRecording()
                        while (got < SR * ENROLL_MAX_S) {
                            if (cancel()) throw IllegalStateException(tr("已取消"))
                            val k = rec.read(buf, 0, buf.size)
                            if (k < 0) throw IllegalStateException(tr("麦克风读取失败（{0}）", k))
                            var e = 0.0
                            for (i in 0 until k) { val v = buf[i] / 32768f; fb[i] = v; e += v.toDouble() * v }
                            got += k
                            val y = rs.push(fb, k)
                            var o = 0
                            while (o < y.size) {
                                val c = minOf(y.size - o, acc.size - nAcc)
                                System.arraycopy(y, o, acc, nAcc, c); nAcc += c; o += c
                                if (nAcc >= WIN16) {
                                    val r = learner.offer(acc.copyOf(WIN16))
                                    accepted += r.accepted; rejected += r.rejected; progress = r.progress
                                    if (r.restarted) L.i("Voiceprint focus enrollment: first segments inconsistent, restarting accumulation")
                                    System.arraycopy(acc, WIN16, acc, 0, nAcc - WIN16); nAcc -= WIN16
                                }
                            }
                            val sec = got / SR
                            if (k > 0 && sec != lastSec) { lastSec = sec; tick(sec, progress.toFloat(), (10 * kotlin.math.log10(e / k + 1e-12)).toFloat()) }
                            if (learner.ready) break
                        }
                    } finally { runCatching { rec.stop() }; rec.release() }
                    val vp = learner.voiceprint
                    L.i("Voiceprint focus enrollment: accepted $accepted windows, rejected $rejected windows, recorded ${got / SR} s, took ${(System.nanoTime() - t0) / 1_000_000}ms, result=${vp ?: "none"}")
                    if (vp == null) throw IllegalStateException(tr("有效语音不足：请离麦克风近一些，用平常的音量连续说话后重试"))
                    savePrint(ctx, vp.toJson())
                    return Result(accepted, rejected, got / SR)
                }
            }
        }
    }
}
