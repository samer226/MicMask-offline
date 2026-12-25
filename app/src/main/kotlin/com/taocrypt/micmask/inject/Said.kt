package com.taocrypt.micmask.inject

import java.util.concurrent.atomic.AtomicReference

/**
 * A vocal expression (cough, sigh, laugh) that takes the microphone's place before the voice changer, so it comes out in the same voice as the user
 * (InjectorService.TX_SFX_PLAY with [VOICE]). [process] belongs to the audio thread; [play] and [stop] may come from any other.
 */
internal class Said(sr: Int) {
    companion object {
        /** What the number after the volume in TX_SFX_PLAY says. An older injection process only knows 1 and plays the recording as it is */
        const val LOOP = 1; const val VOICE = 2
        /** Nothing for the AI in use (a sniff, or a laugh with a cloned voice), which would garble it: only the Basic voice changer gets it, an AI voice gets [toVoice] */
        const val NOISE = 4
        /** Recorded by a woman; without it by a man */
        const val WOMAN = 8
        /** Loudness of ordinary speech in the recordings (tools/expressions.py) */
        const val SPEECH = 0.05f
        /** The recording as loud as the user talks: [voice] = RMS of their speech at the microphone, 0 = nothing heard yet */
        fun match(voice: Float) = if (voice <= 0f) 1f else (voice / SPEECH).coerceIn(0.25f, 3f)

        /** The recording [x] as somebody would make it whose voice is usually [st] high (semitones re 100 Hz, NaN = not known: unchanged). A person's cough or scream has a pitch of its own,
         *  so it moves as far as the voices of the two are apart. The resonances go 30 % of that way, about what lies between women and men */
        fun toVoice(x: ShortArray, woman: Boolean, st: Float): ShortArray {
            val d = (st - if (woman) 12.4f else 2.9f).coerceIn(-10f, 10f)   // 205 and 118 Hz
            if (d.isNaN() || kotlin.math.abs(d) < 0.5f) return x
            val end = 48000 / 5   // the voice changer is late: room for the end of the sound
            val y = MaskFinder.render(FloatArray(x.size + end) { i -> if (i < x.size) x[i] / 32768f else 0f }, FxChain.neutral().also { it[FxChain.P_FMT_KEEP] = 0.7f }, d, 1L)
            return ShortArray(y.size) { (y[it] * 32768f).toInt().coerceIn(-32768, 32767).toShort() }
        }
    }
    private class Clip(val pcm: ShortArray, val gain: Float, val loop: Boolean)

    private val next = AtomicReference<Clip?>()
    private val level = VoiceLevel()
    private val step = 100f / sr   // microphone and recording swap places within 10 ms
    private var now: Clip? = null; private var pos = 0; private var share = 0f; private var gain = 0f
    private var out = ShortArray(sr / 100)
    /** The microphone is not heard at the moment */
    val busy get() = next.get() != null || now != null

    /** Length of the recording playing or about to, 0 = none */
    val size get() = (now ?: next.get())?.pcm?.size ?: 0

    fun play(pcm: ShortArray, gain: Float, loop: Boolean) = next.set(Clip(pcm, gain, loop).takeIf { pcm.isNotEmpty() })
    fun stop() = next.set(null)

    /** The first [n] samples of [mic], or of the recording in its place */
    fun process(mic: ShortArray, n: Int): ShortArray {
        val want = next.get()
        if (want != null && now == null) { now = want; pos = 0; gain = want.gain * match(level.voice) }
        val c = now
        if (c == null) { var e = 0.0; for (i in 0 until n) { val x = mic[i] / 32768.0; e += x * x }; level.feed(kotlin.math.sqrt(e / n).toFloat()); return mic }
        if (out.size < n) out = ShortArray(n)
        for (i in 0 until n) {
            if (pos >= c.pcm.size && c.loop && want === c) pos = 0
            val more = pos < c.pcm.size
            share = if (more && want === c) minOf(1f, share + step) else maxOf(0f, share - step)
            val s = if (more) c.pcm[pos++] * gain else 0f
            out[i] = (mic[i] * (1f - share) + s * share).toInt().coerceIn(-32768, 32767).toShort()
        }
        if (share == 0f) { now = null; next.compareAndSet(c, null) }
        return out
    }
}
