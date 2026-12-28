package com.taocrypt.micmask

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Anonymity meter: how much of the speaker's voiceprint survives the voice changer, scored by the same on-device
 * speaker-recognition model as the voiceprint gate (CAM++, [SpeakerEmbedder]). Every [STEP_S] s the last [WIN_S] s of
 * the dry mic and of the processed output are embedded (voiced parts only) and compared (cosine similarity).
 * Both sides carry the same words, so the score errs high (conservative). It is one recogniser: others may score differently.
 *
 * [feed] runs on the audio thread and never blocks: it only copies into preallocated buffers; the model runs on a
 * low-priority worker. A missing or broken model turns the meter off for the session.
 */
class AnonMeter(private val modelFile: () -> File?) {
    companion object {
        const val SR = 48000
        private const val WIN_S = 4
        /** Default measuring interval (basic mode); AI sessions pass a longer one, the shell is busy with inference there */
        const val STEP_S = 4
        private const val FLOOR_DB = -50f
        /** At or above: a recogniser would likely say "same person" (the voiceprint gate's own pass threshold) */
        const val MATCH = SpeakerGate.DEFAULT_THR
        /** Below: unlikely to be matched */
        const val UNSURE = 0.2f

        /** Cosine similarity of the speaker in [dry] and [wet] (48 kHz), null when either has too little voice */
        fun compare(e: SpeakerEmbedder, dry: FloatArray, wet: FloatArray): Float? {
            val a = SpeakerGate.enrollEmbeddings(e, dry, FLOOR_DB)
            val b = SpeakerGate.enrollEmbeddings(e, wet, FLOOR_DB)
            if (a.isEmpty() || b.isEmpty()) return null
            return SpeakerFbank.cosine(SpeakerGate.meanRef(a).first, SpeakerGate.meanRef(b).first)
        }

        /** The same for [wet] and a voiceprint enrolled earlier */
        fun like(e: SpeakerEmbedder, print: FloatArray, wet: FloatArray): Float? =
            SpeakerGate.enrollEmbeddings(e, wet, FLOOR_DB).ifEmpty { null }?.let { SpeakerFbank.cosine(print, SpeakerGate.meanRef(it).first) }

        fun verdict(sim: Float): String = when {
            sim >= MATCH -> tr("仍能认出是你")
            sim >= UNSURE -> tr("难以确定是不是你")
            else -> tr("认不出是你")
        }
    }

    private val n = SR * WIN_S
    private val dry = FloatArray(n); private val wet = FloatArray(n)
    private val snapD = FloatArray(n); private val snapW = FloatArray(n)
    private var pos = 0; private var filled = 0; private var since = 0; private var stepN = SR * STEP_S
    private val busy = AtomicBoolean(false)
    @Volatile private var broken = false
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "anon-meter").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private var emb: SpeakerEmbedder? = null   // worker thread only

    /** Smoothed similarity of the latest measurements; NaN until the first one */
    @Volatile var score = Float.NaN; private set

    /** Audio thread, at session start; [stepS] = seconds between measurements */
    fun reset(stepS: Int = STEP_S) { pos = 0; filled = 0; since = 0; stepN = SR * stepS; score = Float.NaN; broken = false }

    /** Audio thread: the dry mic block (PCM16) and the processed output of the same block */
    fun feed(d: ShortArray, w: FloatArray, len: Int) {
        if (broken) return
        for (i in 0 until len) { dry[pos] = d[i] / 32768f; wet[pos] = w[i]; pos = if (pos + 1 == n) 0 else pos + 1 }
        filled = minOf(n, filled + len); since += len
        if (filled < n || since < stepN || !busy.compareAndSet(false, true)) return
        since = 0
        // oldest sample first; the worker owns snapD/snapW until busy is cleared
        System.arraycopy(dry, pos, snapD, 0, n - pos); System.arraycopy(dry, 0, snapD, n - pos, pos)
        System.arraycopy(wet, pos, snapW, 0, n - pos); System.arraycopy(wet, 0, snapW, n - pos, pos)
        exec.execute { try { measure() } finally { busy.set(false) } }
    }

    private fun measure() {
        val e = emb ?: run {
            val f = modelFile()?.takeIf { it.isFile } ?: return   // not handed over (yet): try again next window
            runCatching { SpeakerEmbedder(f, 1) }.onFailure { broken = true; L.e("Anonymity meter: model load failed", it) }.getOrNull()?.also { emb = it } ?: return
        }
        val sim = runCatching { compare(e, snapD, snapW) }.onFailure { L.w("Anonymity meter: ${it.message}") }.getOrNull() ?: return
        val s = score
        score = if (s.isNaN()) sim else s * 0.6f + sim * 0.4f
    }
}
