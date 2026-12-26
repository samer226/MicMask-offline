package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import java.io.File

/**
 * Voice-pack playback in speaker mode (fallback when there is no Shizuku): the material plays straight out of the speaker and is picked up by the target App's mic.
 * Voice changing in speaker mode goes through record-and-play (see MainViewModel.clipStop), not here.
 */
object SpeakerSfx {
    private const val SR = 48000
    private const val HOP = SR / 100

    // Voice pack
    @Volatile private var sfx: ShortArray? = null
    @Volatile private var sfxPos = 0
    /** A jump waiting to be done (taken by the mixing thread at the start of its next block; writing sfxPos directly would be overwritten by the block being mixed) */
    @Volatile private var sfxSeek = -1
    @Volatile private var sfxGain = 1f
    @Volatile private var sfxLoop = false
    @Volatile private var sfxTrack: Thread? = null

    /** Plays voice-pack material through the speaker (48k mono s16le); [filter] = the output settings, which the injection process would have applied */
    fun playSfx(f: File, gain: Float, loop: Boolean, filter: FloatArray? = null): Int {
        val b = runCatching { f.readBytes() }.getOrNull() ?: return -1
        val x = ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() }
        val a = if (filter == null) x else com.taocrypt.micmask.inject.OutFilter(SR).also { it.set(filter) }.offline(FloatArray(x.size) { x[it] / 32768f }).let { y -> ShortArray(y.size) { (y[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() } }
        sfxSeek = -1; sfxPos = 0; sfxGain = gain; sfxLoop = loop; sfx = a
        if (sfxTrack == null) sfxTrack = Thread({ sfxOnly() }, "speaker-sfx").also { it.start() }
        return a.size
    }

    fun stopSfx() { sfx = null }
    /** test20: change gain during playback (play-aloud while sending follows the console's SFX monitor gain in real time) */
    fun setSfxGain(g: Float) { sfxGain = g }

    /** Cover recordings through the speaker until [done], then up to the next natural pause. Blocking */
    fun cover(clips: List<com.taocrypt.micmask.inject.Clip>, filter: FloatArray, done: () -> Boolean) {
        val c = com.taocrypt.micmask.inject.Cover(SR).also { it.load(clips); it.after = 1 }; if (c.count == 0) return
        val f = com.taocrypt.micmask.inject.OutFilter(SR).also { it.set(filter) }; val t = newTrack(120)
        try {
            t.play(); val buf = FloatArray(HOP); val pcm = ShortArray(HOP)
            do { java.util.Arrays.fill(buf, 0f); c.process(buf, HOP, !done(), done()); f.process(buf, HOP); toPcm(buf, pcm, HOP); if (t.write(pcm, 0, HOP) < 0) break } while (c.active)
            t.stop()   // plays what is still queued
        } finally { runCatching { t.release() } }
    }

    /** Controls of the copy played out loud: jump, volume and repeat at once; [state] = [position, length, repeat], length 0 = nothing playing */
    fun seek(pos: Int) { sfx?.let { a -> sfxSeek = pos.coerceIn(0, maxOf(0, a.size - 1)) } }
    fun setGain(g: Float) { sfxGain = g }
    fun setLoop(v: Boolean) { sfxLoop = v }
    fun state(): IntArray { val a = sfx; return intArrayOf(if (a == null) 0 else sfxPos, a?.size ?: 0, if (sfxLoop) 1 else 0) }

    private fun newTrack(bufMs: Int): AudioTrack {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val fmt = AudioFormat.Builder().setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val b = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, SR * bufMs / 1000 * 2))
        if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        return b.build()
    }

    private fun mixSfx(buf: FloatArray, n: Int) {
        val a = sfx ?: return
        var p = sfxPos; val g = sfxGain / 32768f
        sfxSeek.let { k -> if (k >= 0) { sfxSeek = -1; p = k } }
        for (i in 0 until n) {
            if (p >= a.size) { if (sfxLoop) p = 0 else { sfx = null; break } }
            val y = buf[i] + a[p++] * g
            buf[i] = if (y > 0.9f || y < -0.9f) kotlin.math.tanh(y) else y
        }
        sfxPos = p
    }

    private fun toPcm(buf: FloatArray, out: ShortArray, n: Int) {
        for (i in 0 until n) out[i] = (buf[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
    }

    private fun sfxOnly() {
        val t = runCatching { newTrack(120) }.getOrNull()
        try {
            t ?: return
            t.play()
            val buf = FloatArray(HOP); val pcm = ShortArray(HOP)
            while (sfx != null) {
                java.util.Arrays.fill(buf, 0f); mixSfx(buf, HOP); toPcm(buf, pcm, HOP)
                if (t.write(pcm, 0, HOP) < 0) break
            }
        } catch (e: Throwable) { L.e("Speaker voice pack failed", e) }
        finally { runCatching { t?.stop() }; runCatching { t?.release() }; sfxTrack = null }
    }

}
