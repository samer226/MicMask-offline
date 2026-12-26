package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.taocrypt.micmask.inject.AccPlayer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Backing track playback state (shown by the in-app mixer card / mixer floating window): [lenMs] = 0 means nothing loaded */
data class AccPlay(val playing: Boolean, val posMs: Int, val lenMs: Int)

/**
 * test16: when not voice changing (injected process not running), preview the imported backing track locally in the app process (files/acc/<id>.pcm, 48k mono s16le).
 * The playback logic (fades, seek, single-track loop, volume) directly reuses the injected process's [AccPlayer]; output goes to the device's AudioTrack (media volume).
 * When voice changing starts, [handoff] stops it and hands over the current position so the injected process continues playing; the two never sound at once.
 * Volume matches the mixer's "backing track volume" (0..1.5, above 1 uses software gain + clipping). The AudioTrack is released automatically after about 1 s without playback.
 */
object AccPreview {
    const val SR = 48000
    private const val BLOCK = 960   // 20 ms
    @Volatile private var player = AccPlayer(SR)
    @Volatile private var path = ""
    @Volatile var vol = 1f
        set(v) { field = v; player.vol = v }
    @Volatile var looping = false
        set(v) { field = v; player.looping = v }
    private var thread: Thread? = null

    val loaded: Boolean get() = path.isNotEmpty() && player.loaded
    val loadedPath: String get() = path
    val playing: Boolean get() = player.playing

    fun state(): AccPlay? {
        val p = player
        if (path.isEmpty() || !p.loaded) return null
        return AccPlay(p.playing, (p.position.toLong() * 1000 / SR).toInt(), (p.length.toLong() * 1000 / SR).toInt())
    }

    /** load [f] (no-op if the same file is already loaded); returns false on failure */
    @Synchronized fun load(f: File): Boolean {
        if (f.path == path && player.loaded) return true
        val sb = runCatching {
            RandomAccessFile(f, "r").use { raf ->
                raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length() and 1L.inv()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            }
        }.getOrElse { L.w("Backing track preview failed to load: ${it.message}"); return false }
        val p = AccPlayer(SR).apply { vol = this@AccPreview.vol; looping = this@AccPreview.looping; load(sb) }
        player = p; path = f.path
        return p.loaded
    }

    @Synchronized fun unload() { player.pause(); player = AccPlayer(SR); path = "" }

    @Synchronized fun play() {
        val p = player
        if (!p.loaded) return
        p.play()
        if (thread?.isAlive != true) thread = Thread(::loop, "acc-preview").apply { isDaemon = true; start() }
    }

    fun pause() = player.pause()

    fun seekMs(ms: Int) { val p = player; if (p.loaded) p.seek((ms.toLong() * SR / 1000).toInt()) }

    /** called when voice changing starts: stop the local preview and unload; returns the local playback position (ms), or null if not playing (or not the [curPath] track) */
    @Synchronized fun handoff(curPath: String): Int? {
        val p = player
        val pos = if (p.playing && path == curPath) (p.position.toLong() * 1000 / SR).toInt() else null
        unload()
        return pos
    }

    private fun loop() {
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setBufferSizeInBytes(maxOf(minBuf, BLOCK * 4 * 4)).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrElse { L.w("Backing track preview AudioTrack creation failed: ${it.message}"); player.pause(); synchronized(this) { thread = null }; return }
        val buf = FloatArray(BLOCK)
        var idle = 0
        try {
            track.play()
            while (true) {
                val p = player
                val has = p.read(buf, BLOCK)
                if (!has) {
                    java.util.Arrays.fill(buf, 0f)
                    if (!p.playing && ++idle > 50) synchronized(this) { if (!player.playing) { thread = null; return } else idle = 0 }
                } else {
                    idle = 0
                    for (i in 0 until BLOCK) buf[i] = buf[i].coerceIn(-1f, 1f)
                }
                if (track.write(buf, 0, BLOCK, AudioTrack.WRITE_BLOCKING) < 0) { player.pause(); synchronized(this) { thread = null }; return }
            }
        } catch (t: Throwable) {
            L.w("Backing track preview playback error: ${t.message}"); player.pause(); synchronized(this) { thread = null }
        } finally {
            runCatching { track.stop() }; runCatching { track.release() }
        }
    }
}
