package com.taocrypt.micmask

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Voiceprint gate (real-time AI voice changing, runs in the shell injection process): applied after the silence gate.
 *
 * Judges only blocks the silence gate let through: takes the latest [LOOKBACK_S] seconds (48k original sound), trims silence ([SpeakerFbank.voicedOnly]), uses only the last [WIN_S] seconds of voiced part,
 * resamples to 16k to compute a CAM++ embedding, and computes cosine similarity with the enrolled voiceprint. The decision is made by [VpDecision] (2.1.1-alpha.6):
 *  - Smooth the last 2 scores + dual-threshold hysteresis: smoothed score ≥ pass threshold (user slider, default [DEFAULT_THR]) → owner; < block threshold (pass - 0.07) → someone else; in between keeps the previous decision;
 *  - After judging as the owner, hangover [HOLD_MS] (in audio time);
 *  - Voiced duration below [MIN_SPEECH_MS] (same as the per-window requirement at enrollment) → insufficient evidence, pass;
 *  - Blocks judged as someone else are no longer silenced whole; LiveRvc synthesizes as usual and then attenuates by [ATTEN_DB] (gradual), so a misjudged owner doesn't lose entire words.
 *  - Not computed for every block: when stably judged as the owner, adjacent voiced blocks alternate between "compute / reuse"; when it doesn't sound like the owner, every block is recomputed (reuse the previous one if it hasn't finished);
 *  - Computation runs on a separate thread (1-thread ORT), in parallel with this block's HuBERT/RMVPE, and the result is fetched before synthesis (waiting at most [WAIT_MS]);
 *  - Model missing / failed to load → log once, then pass everything (the feature is unavailable but voice changing is unaffected).
 * A summary log line every [STAT_S] seconds; each computation's score / smoothed score / voiced duration / level goes to the detailed log (L.m).
 *
 * Threads: [feed]/[mark] on the capture thread (live-pump), [begin]/[pass] on the feature thread (live-feat, single thread), computation on live-vp.
 */
class SpeakerGate(private val modelFile: () -> File?) {
    companion object {
        const val SR = 48000
        /** Upper limit of voiced audio (seconds) used for scoring; each embedding window at enrollment is the same length */
        const val WIN_S = 1.5f
        /** How far back to look for voiced segments (seconds) */
        const val LOOKBACK_S = 2.0f
        /**
         * Default pass threshold 0.35 (same as the earlier single threshold), block threshold = pass - 0.07 = 0.28 (hysteresis). Absolute values on the high side such as 0.45 are not used:
         * the distributions measured on two phones differ greatly: MT6896 (alpha.4) owner 0.36–0.59, others up to 0.46; SM8650 (vivo V2329A) owner lowest 0.33, others up to 0.24.
         * 0.35/0.28 on SM8650 barely attenuates the owner and attenuates nearly all others; on MT6896 high-scoring others still leak through, so the user must raise it manually
         */
        const val DEFAULT_THR = 0.35f
        const val HOLD_MS = 700
        /** Each scoring / enrollment window needs at least this much voiced duration (same on both sides) */
        const val MIN_SPEECH_MS = 800
        /** Attenuation (dB) when judged as someone else; ≤ -60 counts as silence (old behavior: no synthesis, whole block silent) */
        const val ATTEN_DB = -20f
        const val WAIT_MS = 200L
        const val THREADS = 1
        const val STAT_S = 10
        private const val WIN = (SR * WIN_S).toInt()
        private const val LOOK = (SR * LOOKBACK_S).toInt()
        private const val RING = SR * 3
        /** Reuse only if the last result is no more than this many samples old (0.7 s) */
        private const val REUSE_MAX = SR * 7 / 10
        /** A result older than this (1.5 s) is discarded, and the next block is judged anew */
        private const val STALE = SR * 3 / 2

        /**
         * Computes per-window embeddings for enrollment from a 48k recording (shared by in-app enrollment and enrollment during voice changing): first trim silence, then take windows of [WIN_S] with 0.5 s step over the voiced audio;
         * each window has voiced ≥ [MIN_SPEECH_MS] (silence trimmed, so the whole window is voiced). Returns the L2-normalized embedding of each window
         */
        fun enrollEmbeddings(e: SpeakerEmbedder, x48: FloatArray, floorDb: Float): List<FloatArray> {
            val v = SpeakerFbank.voicedOnly(x48, SR, floorDb)
            val y = v.x
            val embs = ArrayList<FloatArray>()
            val minLen = SR * MIN_SPEECH_MS / 1000
            if (y.size < minLen) return embs
            val hop = SR / 2
            var s = 0
            while (s + WIN <= y.size) {
                e.embed(SpeakerFbank.decim3(y.copyOfRange(s, s + WIN)))?.let { embs += SpeakerFbank.normalize(it) }
                s += hop
            }
            // Voiced audio is less than one full window but at least the minimum voiced duration: compute one over the whole segment
            if (embs.isEmpty()) e.embed(SpeakerFbank.decim3(y))?.let { embs += SpeakerFbank.normalize(it) }
            return embs
        }

        /** after-211: measured similarity of the owner's speech after enrollment (used by [VpSuggest] to compute the suggested threshold); one copy in the shell process, kept across engine rebuilds */
        val calib = VpCalib()
        /** Fingerprint of the most recently configured voiceprint ([VpCalib.keyOf]); null if there is no voiceprint */
        @Volatile var calibKey: Int? = null; private set
        /** Similarities collected so far for the current voiceprint (returned to the app by TX_VP_ENROLL op=3) */
        fun calibNow(): List<Float> = calibKey?.let { calib.snapshot(it) } ?: emptyList()

        /** Per-window embeddings → (reference embedding, self-consistency) */
        fun meanRef(embs: List<FloatArray>): Pair<FloatArray, Float> {
            val mean = FloatArray(SpeakerEmbedder.DIM)
            for (v in embs) for (i in mean.indices) mean[i] += v[i] / embs.size
            val ref = SpeakerFbank.normalize(mean)
            return ref to embs.map { SpeakerFbank.cosine(it, ref) }.average().toFloat()
        }
    }

    @Volatile private var enabled = false
    @Volatile var threshold = DEFAULT_THR; private set
    /** Block threshold (pass threshold - 0.07) */
    val blockThreshold: Float get() = VpDecision.thresholds(threshold).second
    @Volatile private var ref: FloatArray? = null
    @Volatile private var refKey = 0
    @Volatile private var broken = false
    val active: Boolean get() = enabled && ref != null && !broken
    private val dec = VpDecision(DEFAULT_THR, VpDecision.thresholds(DEFAULT_THR).second, SR.toLong() * HOLD_MS / 1000, STALE.toLong())

    /** Switch / threshold (pass threshold) / enrolled voiceprint (null = not enrolled); adjustable at any time, takes effect immediately */
    fun configure(on: Boolean, thr: Float, emb: FloatArray?) {
        val r = emb?.takeIf { it.size == SpeakerEmbedder.DIM }?.let { SpeakerFbank.normalize(it) }
        val was = active
        enabled = on; threshold = thr.coerceIn(0.05f, 0.95f); ref = r
        if (r != null) { refKey = VpCalib.keyOf(r); calibKey = refKey }
        val (p, b) = VpDecision.thresholds(threshold); dec.passThr = p; dec.blockThr = b
        if (on && emb != null && r == null) L.w("Voiceprint gate: voiceprint dimension ${emb.size} ≠ ${SpeakerEmbedder.DIM}, ignored (please re-enroll)")
        if (active != was || on) L.i("Voiceprint gate: ${if (active) "on" else "off"} pass threshold=${"%.2f".format(p)} block threshold=${"%.2f".format(b)} hangover=${HOLD_MS}ms " +
            "attenuation=${ATTEN_DB.toInt()}dB voiceprint=${if (r != null) "enrolled" else "not enrolled"}${if (broken) " (model unavailable)" else ""}")
        if (active) warm()
    }

    // ---------------------------------------------------------------- Original-sound ring buffer (48k)
    private val ring = FloatArray(RING)
    private var total = 0L   // number of samples written so far (guarded by the ring lock)

    fun feed(pcm: ShortArray) = synchronized(ring) {
        for (v in pcm) { ring[(total % RING).toInt()] = v / 32768f; total++ }
    }
    fun mark(): Long = synchronized(ring) { total }
    private fun window(end: Long, len: Int = LOOK): FloatArray = synchronized(ring) {
        val e = minOf(end, total); val s = e - len
        FloatArray(len) { i -> val p = s + i; if (p < 0 || p < total - RING) 0f else ring[(p % RING).toInt()] }
    }

    // ---------------------------------------------------------------- Compute thread
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "live-vp").apply { isDaemon = true } }
    private var emb: SpeakerEmbedder? = null   // used only on the live-vp thread

    private fun warm() { if (emb == null && !broken) runCatching { exec.execute { load() } } }
    private fun load(): SpeakerEmbedder? {
        emb?.let { return it }
        if (broken) return null
        val f = modelFile()
        if (f == null || !f.isFile) { broken = true; L.w("Voiceprint gate: missing model ${SpeakerEmbedder.MODEL} (enabling the voiceprint gate in Settings downloads it automatically), not blocking this time"); return null }
        return runCatching {
            val t = System.nanoTime()
            SpeakerEmbedder(f, THREADS).also { emb = it; L.i("Voiceprint gate: model loaded ${f.length() shr 20}MB took ${(System.nanoTime() - t) / 1_000_000}ms threads=$THREADS") }
        }.onFailure { broken = true; L.e("Voiceprint gate: model load failed, not blocking this time", it) }.getOrNull()
    }

    /** Result of one computation: sim=null means the voiced duration was insufficient (not enough evidence); [levelDb] = level of the voiced segment */
    class Res(val end: Long, val sim: Float?, val speechMs: Int, val costMs: Long, val levelDb: Float)

    // ---------------------------------------------------------------- Decision state (read and written only on the feature thread)
    private var pending: Future<Res>? = null
    private var lastSim = Float.NaN
    private var lastPos = -1L
    private var justComputed = false
    // Summary
    private var stT = 0L
    private val stSim = ArrayList<Float>(); private val stCost = ArrayList<Long>(); private val stLv = ArrayList<Float>()
    private var stPass = 0; private var stHold = 0; private var stBlock = 0; private var stOnset = 0; private var stNoEv = 0
    var blocked = 0L; private set

    fun reset() {
        pending = null; lastSim = Float.NaN; lastPos = -1L; justComputed = false; dec.reset()
        synchronized(ring) { total = 0L; java.util.Arrays.fill(ring, 0f) }
        stT = System.nanoTime(); stSim.clear(); stCost.clear(); stLv.clear(); stPass = 0; stHold = 0; stBlock = 0; stOnset = 0; stNoEv = 0; blocked = 0
        // Model missing: look again on restart (it may have just been downloaded or transferred in)
        if (broken && emb == null) broken = false
        if (active) warm()
    }

    /**
     * Called when a block starts processing (the silence gate has passed it). [end] = end position of this block on [mark], [loud] = this block really has sound (not a silence hangover),
     * [floorDb] = the silence gate, used to trim silence and count voiced duration. If a computation is needed it is submitted to live-vp, otherwise the previous result is reused.
     */
    fun begin(end: Long, loud: Boolean, floorDb: Float) {
        if (!active) return
        pending?.let { p -> if (!p.isDone) return }   // previous computation not finished: reuse for this block
        pending?.let { p -> runCatching { p.get() }.getOrNull()?.let { apply(it) } }; pending = null
        // Reuse only when "just computed, result fresh and judged as the owner"; when it doesn't sound like the owner, compute every block
        val reuse = justComputed && lastPos >= 0 && end - lastPos <= REUSE_MAX && dec.passing && lastSim >= dec.passThr
        if (!loud || reuse) { justComputed = false; return }
        justComputed = true
        val thr = floorDb
        pending = runCatching {
            exec.submit<Res> {
                val t0 = System.nanoTime()
                val v = SpeakerFbank.voicedOnly(window(end), SR, thr, maxMs = (WIN_S * 1000).toInt())
                if (v.speechMs < MIN_SPEECH_MS) return@submit Res(end, null, v.speechMs, (System.nanoTime() - t0) / 1_000_000, v.levelDb)
                val e = load()?.embed(SpeakerFbank.decim3(v.x))
                val r = ref
                val sim = if (e != null && r != null) SpeakerFbank.cosine(r, e) else null
                Res(end, sim, v.speechMs, (System.nanoTime() - t0) / 1_000_000, v.levelDb)
            }
        }.getOrNull()
    }

    private fun apply(r: Res) {
        if (r.sim == null) {
            stOnset++
            L.m("Voiceprint compute: insufficient evidence voiced=${r.speechMs}ms level=${"%.0f".format(r.levelDb)}dB cost=${r.costMs}ms")
            return
        }
        lastSim = r.sim; lastPos = r.end
        val sm = dec.add(r.end, r.sim)
        stSim += r.sim; stCost += r.costMs; stLv += r.levelDb
        val n = calib.note(refKey, r.sim)
        if (n == VpSuggest.MIN_SAMPLES || n == 60 || n == VpSuggest.MAX_SAMPLES) VpSuggest.suggest(calib.snapshot(refKey))?.let { sg ->
            L.i("Voiceprint suggested threshold: measured ${sg.n} similarities after enrollment low percentile P10=${"%.2f".format(sg.low)} median=${"%.2f".format(sg.median)} → suggested pass threshold ${"%.2f".format(sg.thr)}" +
                "${if (sg.clamp < 0) " (hit lower limit ${VpSuggest.LO})" else if (sg.clamp > 0) " (hit upper limit ${VpSuggest.HI})" else ""}, current pass threshold ${"%.2f".format(dec.passThr)} (not changed automatically; adopt with one tap in voiceprint settings)")
        }
        L.m("Voiceprint compute: score=${"%.2f".format(r.sim)} smoothed=${"%.2f".format(sm)} verdict=${if (dec.passing) "owner" else "other"} voiced=${r.speechMs}ms " +
            "level=${"%.0f".format(r.levelDb)}dB cost=${r.costMs}ms (pass ${"%.2f".format(dec.passThr)} / block ${"%.2f".format(dec.blockThr)})")
    }

    /** Called before synthesis: returns true = pass (normal volume), false = judged as someone else (attenuate). [end] same as [begin] */
    fun pass(end: Long): Boolean {
        if (!active) return true
        pending?.let { p ->
            val r = runCatching { p.get(WAIT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
            if (r != null) { apply(r); pending = null }
            else if (p.isDone) pending = null   // computation threw an exception
        }
        val ok = when (dec.decide(end)) {
            VpDecision.Verdict.PASS -> { stPass++; true }
            VpDecision.Verdict.HOLD -> { stHold++; true }
            VpDecision.Verdict.NO_EVIDENCE -> { stNoEv++; true }   // insufficient evidence / not computed yet: pass
            VpDecision.Verdict.BLOCK -> { stBlock++; blocked++; false }
        }
        summary()
        return ok
    }

    private fun summary() {
        val now = System.nanoTime()
        if (now - stT < STAT_S * 1_000_000_000L) return
        stT = now
        if (stPass + stHold + stBlock + stNoEv == 0) return
        val c = stCost.sorted()
        L.i("Voiceprint ${STAT_S}s: similarity mean=${if (stSim.isEmpty()) "-" else "%.2f".format(stSim.average())} min=${stSim.minOrNull()?.let { "%.2f".format(it) } ?: "-"} " +
            "max=${stSim.maxOrNull()?.let { "%.2f".format(it) } ?: "-"} pass threshold=${"%.2f".format(dec.passThr)} block threshold=${"%.2f".format(dec.blockThr)} " +
            "voiced level mean=${if (stLv.isEmpty()) "-" else "%.0f".format(stLv.average())}dB | computations ${c.size} cost p50=${c.getOrNull(c.size / 2) ?: 0}ms max=${c.lastOrNull() ?: 0}ms | " +
            "pass ${stPass + stNoEv} blocks (hangover $stHold, no new score $stNoEv) attenuated $stBlock blocks insufficient evidence $stOnset times | attenuated total $blocked")
        stSim.clear(); stCost.clear(); stLv.clear(); stPass = 0; stHold = 0; stBlock = 0; stOnset = 0; stNoEv = 0
    }

    fun close() {
        // A native embed call may outlive WAIT_MS, especially when many candidate engines load in succession.
        exec.shutdown()
        awaitNativeWork { exec.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS) }
        runCatching { emb?.close() }; emb = null
    }
}
