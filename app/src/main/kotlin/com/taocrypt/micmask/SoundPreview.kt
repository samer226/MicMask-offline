package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Listening within a page: straight to the speaker / headphones (media channel), never into the microphone.
 * The AudioTrack's play / write / stop / release all happen on the playing thread (before, the UI thread could release it during a blocking write and crash);
 * stop() on the UI thread only counts the generation up and calls pause() on the current track (thread-safe, ends a blocking write), so the sound stops at once.
 */
object SoundPreview {
    private val gen = AtomicInteger()
    /** The track the playing thread holds; the UI thread only calls pause() on it, releasing is the playing thread's job */
    private val current = AtomicReference<AudioTrack?>(null)

    fun stop() {
        gen.incrementAndGet()
        current.get()?.let { runCatching { it.pause() } }
    }

    /** Returns the duration in ms; onEnd is called when playback finishes (not interrupted) */
    fun play(f: File, gain: Float, onEnd: () -> Unit): Long {
        stop()   // silence the old preview first, so that two never overlap
        val bytes = f.readBytes()
        val n = bytes.size / 2
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SoundBoard.SR).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(SoundBoard.SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2, 19200))
            .build()
        val my = gen.incrementAndGet()
        current.set(t)
        Thread {
            var completed = false
            try {
                if (gen.get() != my) return@Thread
                t.setVolume(gain.coerceIn(0f, 1f))
                t.play()
                var off = 0
                while (off < bytes.size && gen.get() == my) {
                    val w = t.write(bytes, off, minOf(9600, bytes.size - off))
                    if (w <= 0) break
                    off += w
                }
                if (gen.get() == my) {
                    Thread.sleep(150)
                    completed = true
                }
            } catch (e: Throwable) {
                L.e("preview playback failed", e)
                completed = true
            } finally {
                // Cancelled: pause + flush to drop what is buffered, then stop; in stream mode stop() alone would play the buffer to its end
                if (gen.get() != my) runCatching { t.pause(); t.flush() }
                runCatching { t.stop() }
                runCatching { t.release() }
                current.compareAndSet(t, null)
            }
            if (completed && gen.compareAndSet(my, my + 1)) onEnd()
        }.apply { isDaemon = true; name = "sfx-preview" }.start()
        return n * 1000L / SoundBoard.SR
    }
}
