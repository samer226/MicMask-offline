package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Voiceprint gate (App process side): on-demand model download, enrolling the user's own voiceprint, save/load.
 *
 *  - Model: [SpeakerEmbedder.MODEL] (about 27 MB), not bundled in the APK; downloaded to ModelStore.internalDir when enabled or enrolling, sha256 verified.
 *    When live voice changing starts it is handed to the shell process via TX_LIVE_MODELS together with the other models (ModelStore.liveNames).
 *  - Enrollment (two kinds, since 2.1.1-alpha.6):
 *    · Enroll while voice changing (recommended): the shell injection process takes [ENROLL_S] seconds of the user's voice from the live path (same capture source / device / system AEC·NS as scoring),
 *      computes the embedding in the shell, sends it back to the App via TX_VP_ENROLL, and the App saves it with [saveComputed];
 *    · Enroll in the App when not voice changing: records about [ENROLL_S] seconds from the device mic at 48 kHz.
 *    Both use [SpeakerGate.enrollEmbeddings]: trim silence → compute an embedding on each 1.5 s window (0.5 s step) of the voiced audio → L2-normalize each window, average, and normalize again,
 *    stored in the App-private directory files/voiceprint/voiceprint.bin (the recording is not saved).
 *  - Mode/threshold are stored in the main config (vp_mode: 0 off, 1 gate, 2 focus; the old vp_on is still read for compatibility; vp_thr) and passed to the shell at the end of the tune Parcel (MicInjector.writeTune → InjectorService.readTune).
 */
object Voiceprint {
    const val ENROLL_S = 10
    private const val MAGIC = 0x4D4D5650   // "MMVP"
    private const val SR = 48000
    const val MIN_WINDOWS = 4
    /** Level floor (dBFS) for trimming silence while enrolling */
    const val ENROLL_FLOOR_DB = -55f
    /** [Data.source]: 0 = enrolled in the App (device mic), 1 = enrolled while voice changing (live path) */
    const val SRC_APP = 0
    const val SRC_LIVE = 1

    fun file(ctx: Context) = File(File(ctx.filesDir, "voiceprint"), "voiceprint.bin")

    // ---------------------------------------------------------------- Model
    fun modelFile(ctx: Context): File? = ModelStore.locate(ctx, SpeakerEmbedder.MODEL)?.takeIf { it.length() == SpeakerEmbedder.SIZE }
    fun modelReady(ctx: Context) = modelFile(ctx) != null

    /** Download the model (tries mirrors in turn, sha256 verified); throws on failure, the message is shown to the user */
    fun download(ctx: Context, progress: (Float) -> Unit) {
        val dst = File(ModelStore.internalDir(ctx), SpeakerEmbedder.MODEL)
        com.taocrypt.micmask.repo.ModelRepo.downloadDirect(SpeakerEmbedder.URLS, dst, SpeakerEmbedder.SHA256, SpeakerEmbedder.SIZE, progress)
    }

    // ---------------------------------------------------------------- Load / save
    class Data(val emb: FloatArray, val time: Long, val consistency: Float, val windows: Int, val source: Int = SRC_APP)

    fun load(ctx: Context): Data? {
        val f = file(ctx)
        if (!f.isFile) return null
        return runCatching {
            DataInputStream(f.inputStream().buffered()).use { i ->
                val ver = if (i.readInt() == MAGIC) i.readInt() else -1
                val n = if (ver == 1 || ver == 2) i.readInt() else -1
                if (n != SpeakerEmbedder.DIM) null
                else Data(FloatArray(n) { i.readFloat() }, i.readLong(), i.readFloat(), i.readInt(), if (ver >= 2) i.readInt() else SRC_APP)
            }
        }.onFailure { L.w("Voiceprint load failed: ${it.message}") }.getOrNull()
    }

    private fun save(ctx: Context, d: Data) {
        val f = file(ctx); f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(MAGIC); o.writeInt(2); o.writeInt(d.emb.size); d.emb.forEach { o.writeFloat(it) }
            o.writeLong(d.time); o.writeFloat(d.consistency); o.writeInt(d.windows); o.writeInt(d.source)
        }
        f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException(tr("改名失败：{0}", f.name))
    }

    fun delete(ctx: Context) { file(ctx).delete() }

    // ---------------------------------------------------------------- Enrollment
    /**
     * Records [ENROLL_S] seconds from the device mic (48 kHz), blocking; ends early and throws when [cancel] returns true.
     * [tick] is called with the seconds recorded so far and the current level in dBFS. The caller must already hold the RECORD_AUDIO permission.
     */
    @SuppressLint("MissingPermission")
    fun record(cancel: () -> Boolean, tick: (Int, Float) -> Unit): FloatArray {
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SR / 5 * 2))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException(tr("无法创建 AudioRecord（麦克风被占用？）")) }
        val total = SR * ENROLL_S
        val out = FloatArray(total); var n = 0
        val buf = ShortArray(SR / 10)
        try {
            rec.startRecording()
            var lastSec = -1
            while (n < total) {
                if (cancel()) throw IllegalStateException(tr("已取消"))
                val k = rec.read(buf, 0, minOf(buf.size, total - n))
                if (k < 0) throw IllegalStateException(tr("麦克风读取失败（{0}）", k))
                var e = 0.0
                for (i in 0 until k) { val v = buf[i] / 32768f; out[n + i] = v; e += v.toDouble() * v }
                n += k
                val sec = n / SR
                if (k > 0 && sec != lastSec) { lastSec = sec; tick(sec, (10 * kotlin.math.log10(e / k + 1e-12)).toFloat()) }
            }
        } finally { runCatching { rec.stop() }; rec.release() }
        return out
    }

    /** Computes the voiceprint from a recording and saves it; returns the result. Throws when there is not enough valid speech (the message is shown to the user) */
    fun enroll(ctx: Context, x48: FloatArray): Data {
        val mf = modelFile(ctx) ?: throw IllegalStateException(tr("声纹模型还没下载"))
        val t0 = System.nanoTime()
        val embs = SpeakerEmbedder(mf, 2).use { e -> SpeakerGate.enrollEmbeddings(e, x48, ENROLL_FLOOR_DB) }
        L.i("Voiceprint enroll: ${embs.size} valid windows, took ${(System.nanoTime() - t0) / 1_000_000}ms")
        if (embs.size < MIN_WINDOWS) throw IllegalStateException(tr("有效语音太少：请离麦克风近一些，用平常的音量连续说话后重录"))
        val (ref, cons) = SpeakerGate.meanRef(embs)
        L.i("Voiceprint enroll: consistency ${"%.2f".format(cons)} (mean similarity of each window to the average)")
        val d = Data(ref, System.currentTimeMillis(), cons, embs.size)
        save(ctx, d)
        return d
    }

    /** Saves a voiceprint enrolled while voice changing (computed on the shell side); throws if the dimension is wrong */
    fun saveComputed(ctx: Context, emb: FloatArray, consistency: Float, windows: Int): Data {
        if (emb.size != SpeakerEmbedder.DIM) throw IllegalStateException(tr("声纹维度不对，请重新录入"))
        val d = Data(SpeakerFbank.normalize(emb), System.currentTimeMillis(), consistency, windows, SRC_LIVE)
        save(ctx, d)
        L.i("Voiceprint enroll (while voice changing, live path): $windows valid windows, consistency ${"%.2f".format(consistency)}")
        return d
    }
}
