package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

/**
 * Player for the model repository "voice preview": MediaPlayer, media volume (USAGE_MEDIA), sounds only on this phone's speaker / headphones, does not enter the voice-changing chain or the mic.
 * Does not request audio focus (same as SoundPreview, the page preview of sound packs), so it can play during voice changing without interrupting injection or calls.
 * Only one at a time: stop before play. Call only on the main thread.
 */
object VoicePreviewPlayer {
    private var mp: MediaPlayer? = null
    private var gen = 0

    /** Play [f]; calls [onEnd] when finished and [onError] on error (not called when interrupted by stop / a new play) */
    fun play(f: File, onEnd: () -> Unit, onError: (String) -> Unit) {
        stop()
        val my = ++gen
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(f.absolutePath)
            p.setOnCompletionListener { if (gen == my) { stop(); onEnd() } }
            p.setOnErrorListener { _, what, extra -> if (gen == my) { stop(); onError("MediaPlayer $what/$extra") }; true }
            p.prepare()
            mp = p
            p.start()
        } catch (t: Throwable) {
            runCatching { p.release() }
            if (mp === p) mp = null
            throw t
        }
    }

    /** Current position / total duration (ms); null when not playing */
    fun position(): Pair<Int, Int>? = mp?.let { p -> runCatching { p.currentPosition to p.duration }.getOrNull() }

    fun stop() {
        gen++
        mp?.let { p -> runCatching { p.stop() }; runCatching { p.release() } }
        mp = null
    }
}
