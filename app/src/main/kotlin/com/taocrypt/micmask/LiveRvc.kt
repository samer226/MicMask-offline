package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.taocrypt.micmask.inject.OverrunGuard
import micmask.core.Fcpe
import micmask.core.FcpeMel
import com.taocrypt.micmask.OrtLoad.closeOwned
import micmask.core.BenchmarkSpeech
import micmask.core.CaptureWindow
import micmask.core.CpuPolicy
import micmask.core.Mel
import micmask.core.Resampler
import micmask.core.Rmvpe
import com.taocrypt.micmask.inject.MicInjector
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Streaming RVC (48k streaming model).
 *
 * One step every 0.3 s: take the latest 1.0 s of real mic -> HuBERT + RMVPE -> streaming net_g (synthesizing only the last 0.35 s)
 * -> crossfade with the last 50 ms of the previous block -> push back to the shell injection.
 * Two pipeline stages (feature thread / synthesis thread) run in parallel; throughput is set by the slower one.
 *
 * Model: micmask_stream_d8.onnx (on the phone <voice>_stream_d8.onnx), inputs phone[1,100,768] pitch[1,100] pitchf[1,100], output [1,1,16800]@48k.
 */
class LiveRvc(private val open0: (String) -> Any?) {
    /** Phase lock (takes effect on reload): the synthesizer is replaced by the PhaseLock rewritten version */
    @Volatile var phaseLock = false
    /** Loudness follow 0..1 (RVC rms_mix_rate takes 1-x): the output volume envelope leans toward the original voice */
    @Volatile var rmsFollow = 0f
    /** Formant shift (semitones, -6..6): pitch unchanged, only the timbre's formants move */
    @Volatile var formant = 0f
    /** Formant algorithm: [FORMANT_PSOLA] (default, pitch-synchronous overlap-add in post(), voiced frames only) / [FORMANT_ENV] (experimental: true-envelope warp,
     *  see core FormantEnvShifter; includes unvoiced consonants, costs more CPU, adds 30 ms algorithmic delay). Takes effect immediately */
    @Volatile var formantAlgo = FORMANT_PSOLA
    /** Streaming phase shifter for the envelope algorithm: processes the continuous crossfaded output stream in emit() (synthesis thread) */
    private val fenv = micmask.core.FormantEnvShifter(SR)
    private var fenvBuf = FloatArray(0)
    /** Extra delay introduced by the envelope algorithm (ms, bypassed = 0), reported by perf() to the app for the "about X latency" figure */
    @Volatile private var fenvLatMs = 0
    private var fenvLogged = false
    /** Automatic bypass of the GTCRN input noise reduction when it takes too long (timed by the capture thread, see [OverrunGuard]); cleared when input noise reduction is switched on again or set back to GTCRN */
    val gtGuard = OverrunGuard.gtcrn()
    /** Input/output noise reduction; takes effect immediately. [denoiseAlgo] is the input's algorithm, the output uses TorchGate-style spectral gating (alpha.7) */
    @Volatile var denoiseIn = false
        set(v) { if (v && !field) gtGuard.rearm(); field = v }
    /** Input noise reduction algorithm: [DN_GTCRN] (default, 2.1.4-alpha.15: GTCRN streaming denoise on the capture thread, see [LiveInputDenoise]) / [DN_LIGHT] (light: TorchGate spectral gate, feature thread) */
    @Volatile var denoiseAlgo = DN_GTCRN
        set(v) { if (v == DN_GTCRN && field != DN_GTCRN) gtGuard.rearm(); field = v }
    /** Fraction 0..1 of the original that GTCRN mixes back (default [DN_DRY_DEFAULT]): keeps fricatives, less 'watery' sound */
    @Volatile var denoiseDry = DN_DRY_DEFAULT
    /** GTCRN model loading / inference has failed: this engine switches to the light algorithm */
    @Volatile private var gtFailed = false
    private val gtIn = LiveInputDenoise { micmask.core.GtcrnOrt(env, micmask.core.GtcrnStream.readModel()) }
    private var gtNs = 0L
    @Volatile var denoiseOut = false
    private val tgIn = TorchGate(SR)
    private val tgOut = TorchGate(SR)
    /** Input window after noise reduction (read and written only on the feature thread), same length and alignment as history */
    private val dnHist = FloatArray(WIN48)
    /** Input segment / output segment of [denoiseWindow] (reused by the feature thread) */
    private var dnSeg = FloatArray(0)
    private var dnSegOut = FloatArray(0)
    /** Work buffer of the formant PSOLA (reused by the synthesis thread, only grows) */
    private var psSrc = FloatArray(0)
    private var psAcc = FloatArray(0)
    private var psWs = FloatArray(0)
    /** Tail that [emit] keeps for the next block's crossfade (reused by the synthesis thread) */
    private var tailBuf = FloatArray(0)
    private var dnFresh = true
    /** Number of samples history advanced since the last commit (written by the capture thread, taken away on commit) */
    private var sinceSub = 0
    @Volatile private var ph0Now = 0f
    private fun open(n: String): Any? {
        val f = open0(n)
        if (!phaseLock || f !is File || n == ModelStore.HUBERT || n == ModelStore.RMVPE || n == ModelStore.FCPE) return f
        // Only rewrite the synthesizer ONNX: non-.onnx files such as the retrieval index (*_stream_index.bin) are returned as is (before, every start reported wire 6 and re-read the whole file)
        if (!f.name.endsWith(".onnx", ignoreCase = true)) return f
        return PhaseLock.prepare(f) ?: f
    }

    /** Audio in/out: read and write the ring buffer directly inside the shell process */
    interface Io { fun pull(max: Int): ShortArray; fun push(pcm: ShortArray) }
    interface BufferedIo : Io {
        fun queuedInputSamples(): Int
        fun overwrittenInputSamples(): Long
        fun silencePaceCredit(blockSamples: Int): Int = 0
        fun firstSpeechOutputSamples(): Int? = null
        /** Input queue cap ([RvcInputCap]): keep the first keepHead samples of the backlog, drop the following drop samples, fade out/in fade samples at the seam; returns the number of samples actually dropped */
        fun dropQueuedInput(keepHead: Int, drop: Int, fade: Int): Int = 0
        /** Input backlog handling ([RvcBacklog], alpha.31): keep the first keepHead samples of the backlog, then compress inter-sentence silence below thresholdDb, at most want samples; returns the number of samples actually removed */
        fun compressQueuedSilence(keepHead: Int, want: Int, thresholdDb: Float, fade: Int): Int = 0
    }
    @Volatile var io: Io? = null
    /**
     * Per-block completion callback (round 6, used by the Link inference node for timing marks; default null does not affect local voice changing): [inEnd] = the end point of this block's input in the "pulled samples" count,
     * [len] = block length (samples), [tAvailNs]/[tStartNs]/[tEndNs] = block complete / inference start / output pushed (System.nanoTime), [gated] = silent block (no inference). Called back on the synthesis thread
     */
    @Volatile var blockTrace: ((inEnd: Long, len: Int, tAvailNs: Long, tStartNs: Long, tEndNs: Long, gated: Boolean) -> Unit)? = null
    private var pulledTotal = 0L

    // The tier is decided by the selected synthesizer: standard LEN=35 (0.3 s per step) / power saving LEN=55 (0.5 s per step, latency +0.2 s, about 40% less compute)
    @Volatile var LEN = 35; private set
    /** Frames dropped per step for the short-step tiers 3/4/5 (only with the standard 35-frame synthesizer) */
    private fun cutFor(t: Int, len: Int) = if (len != 35) 0 else when (t) { 3 -> 5; 4 -> 10; 5 -> 15; else -> 0 }
    /** after-211: manual tier but this voice has no synthesizer of that block length (measured: on OnePlus "Advanced 0.25s" was chosen but only b50 existed, latency 1.4 s) -> hint in the UI status line; empty = no hint */
    @Volatile var tierNote = ""; private set
    private fun updateTierNote() {
        val blk = (LEN - XF_FR) * 10
        tierNote = when {
            (tier == 1 || tier >= 3) && blk > 300 -> "此音色缺标准档（0.3 s）模型，已按 0.5 s 块长运行，延迟偏高；可重新下载该音色"
            tier == 2 && blk <= 300 -> "此音色缺省电档（0.5 s）模型，已按标准档运行"
            else -> ""
        }
        if (tierNote.isNotEmpty()) L.w("live $tierNote")
    }
    /** Advanced 0.25s / low latency 0.2s / fastest 0.15s: still the standard-tier synthesizer, advancing only 25 / 20 / 15 frames per step and dropping the first CUT frames
     *  of the output (output is aligned to the window end, so the oldest part is dropped). Shorter steps = less delay but proportionally more computing */
    @Volatile var CUT = 0; private set
    /** Output frames actually used per block = block length + crossfade */
    val OUT get() = LEN - CUT
    val BLOCK get() = OUT - XF_FR
    val BLOCK_S get() = BLOCK * UPP
    val XF get() = XF_FR * UPP
    /** Notify the shell once the tier is decided (the prebuffer must follow the block length) */
    var onConfig: ((blockMs: Int) -> Unit)? = null
    /** Summary of the latest benchmark (shown in the UI) */
    @Volatile var benchSummary: String = ""; private set

    /** Benchmark result cache (keyed by model file size), used directly on the next start without benchmarking each one again */
    var pickCache: File? = null
    private var loadComplete = false
    /** Last feature-model benchmark (HuBERT+RMVPE+extraction), reused when switching voices */
    @Volatile private var benchFeatMs = 0L

    /** First-sentence buffer guard (PR #9, experimental switch ai_first_speech_guard, default off; set to true by InjectorService only on Snapdragon) */
    @Volatile internal var protectFirstSpeech = false
    @Volatile private var firstSpeechBenchMs = 0L
    @Volatile private var awaitingSpeechAfterQuiet = true
    internal val firstSpeechReserveMs: Int get() =
        if (protectFirstSpeech && awaitingSpeechAfterQuiet && (firstSpeechBenchMs > 0 || lastLagMs > 0))
            (maxOf(firstSpeechBenchMs, lastLagMs) + 70L).coerceAtMost(BLOCK * 10L).toInt()
        else 0

    fun stats(): String = "features ${lastFeatMs}ms / synthesis ${lastSynMs}ms (budget ${BLOCK * 10}ms) · dropped blocks $dropped"


    companion object {
        /** mtknpu8, keep-warm in silence: for this long after silence starts inference goes on (with silent output); only after that is it really skipped to save power */
        const val KEEP_WARM_MS = 10_000
        /** alpha.8: the CPU is used for the rest of the run only after this many NPU HuBERT / pitch errors in a row (after a single one only this block runs on the CPU) */
        const val NPU_FAIL_MAX = 3
        const val VOC_STALL_MS = 1000L
        const val VOC_STALL_WINDOW_MS = 30_000L
        const val VOC_STALL_MAX = 2
        const val VOC_PARK_MS = 30_000L
        const val VOC_PARK_MAX_MS = 240_000L
        private val v1Checks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        /** Upper bound for waiting for the new voice's NPU vocoder to be ready on hot switch (rt-overload): about 1 s with an existing QNN cache, 5-9 s on first compile, 36 s seen in logs;
         *  the UI timeout waiting for the hot switch to produce sound is 60 s, leaving time for loading the synthesizer and the trial run, so 20 s. On timeout it first produces sound with ORT and switches over once ready (original logic) */
        const val HOT_PREBUILD_WAIT_MS = 20_000L
        /** 2.1.4-alpha.2: the admit-count window for the wn/wdrop statistics in perf() */
        const val W_ADM = 30
        const val FEAT_THREADS = 3
        const val SYN_THREADS = 4
        /** setVocoder bit field: low 2 bits vocoder, 4 = HuBERT NPU, 8 = pitch FCPE (alpha.27), 16 = NEON fused compute (originally 8 in PR #3, yielded to FCPE when merged) */
        const val FCPE_FLAG = 8
        /** Mark at the end of the tier note when the vocoder is set to NPU but the NPU vocoder can't be used (the latency check then doesn't put "get another phone" first) */
        const val NPU_VOC_FAIL_NOTE = NpuVocFallback.NOTE
        /** Formant algorithm (formantAlgo): 0 = PSOLA (default), 1 = true-envelope warp (experimental) */
        const val FORMANT_PSOLA = 0
        const val FORMANT_ENV = 1
        const val DN_GTCRN = 0
        const val DN_LIGHT = 1
        const val DN_DRY_DEFAULT = 0.25f
        fun denoiseLabel(algo: Int, dry: Float) = if (algo == DN_LIGHT) "light (spectral gate)" else "GTCRN (${Math.round(dry * 100)}% of the original kept)"
        fun formantAlgoLabel(a: Int) = if (a == FORMANT_ENV) "envelope (experimental)" else "PSOLA"
        /** Log name of the MeanVC2 high-frequency restoration value that is sent (TX_LIVE_TUNE) */
        fun bweModeLabel(m: Int) = when (m) { 0 -> "off"; 1 -> "automatic"; 2 -> "LavaSR"; 3 -> "NovaSR"; else -> "not sent (older app version)" }
        const val FUSED_NEON_FLAG = 16
        /** With 1: the sound generator runs on the GPU. With 0 (auto): the speed test also tries the GPU. Normal starts don't, a first try can take seconds */
        const val GPU_FLAG = 32
        internal const val WARM_EVERY_NS = 3_000_000_000L
        /** Pitch beside the speech analysis instead of after it, also when both use the CPU. With the analysis on the NPU it always is */
        const val BESIDE_FLAG = 64
        /** Processors the user switched off. The CPU still does what nothing else can: the first half of the voice, the pitch, and everything when the others fail */
        const val NO_CPU_FLAG = 128; const val NO_GPU_FLAG = 256; const val NO_NPU_FLAG = 512
        val NETG_FILES = ModelStore.LIVE_NETG_ALL
        const val SR = 48000
        const val T = 100                 // streaming window frames (10 ms/frame)

        const val UPP = SR / 100          // 480
        const val XF_FR = 5               // crossfade frames (50 ms), LEN = BLOCK + XF_FR
        const val WIN48 = (T * UPP) + 960 // 1.02 s @48k(so HuBERT yields exactly 50 frames)
        const val GATE_DB = -60f
        /** Manual threshold upper limit: any higher and even normal-volume speech is treated as silence (on 2604FRK1EC, setting -30 gave 205 silent out of 206 blocks) */
        const val GATE_MAX = -40f
        /** Gate hangover: after speech appears, keep running inference for at least this many more blocks, so a half-speech half-silence block at a sentence end is not swallowed whole (2410DPN6CC) */
        const val GATE_HOLD = 2
        /** The phase-lock model has an extra input ph0[1,1,1]; without it, left as is. The caller must close it after run (these small tensors are released by GC here) */
        /** One direct-memory tensor per thread (inference is serial in the synthesis thread); changing the buffer changes the value, no new tensor per block.
         *  Separate per thread (2.1.1-alpha.10): on voice hot switch the background benchmark and the synthesis thread run at the same time, and sharing one would overwrite each other's ph0 */
        private val phLocal = ThreadLocal<Pair<FloatBuffer, OnnxTensor>>()
        fun withPh0(env: OrtEnvironment, s: OrtSession, m: Map<String, OnnxTensor>, ph: Float): Map<String, OnnxTensor> {
            if (PhaseLock.INPUT !in s.inputNames) return m
            val p = phLocal.get() ?: run {
                val b = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
                (b to OnnxTensor.createTensor(env, b, longArrayOf(1, 1, 1))).also { phLocal.set(it) }
            }
            p.first.put(0, ph)
            return m + (PhaseLock.INPUT to p.second)
        }

        fun modelPresent(ctx: Context) = ModelStore.voices(ctx).isNotEmpty()
    }

    private val env = OrtEnvironment.getEnvironment()
    private var hubert: OrtSession? = null
    /** Pitch session: RMVPE (default) or FCPE (2.1.1-alpha.27, optional); [kind] 0=RMVPE 1=FCPE. Session and kind are kept together so a hot switch replaces both at once */
    private class F0(val s: OrtSession, val kind: Int) { val name get() = if (kind == 1) "FCPE" else "RMVPE" }
    @Volatile private var f0: F0? = null
    /** Desired pitch algorithm (bit 4 of setVocoder, value 8 = FCPE); the one last loaded for it (on FCPE missing / failure falling back to RMVPE it does not retry repeatedly) */
    @Volatile var f0Want = 0; private set
    @Volatile private var f0Tried = -1
    /** Time spent on the pitch part in the last benchmark (used to update the feature total when hot switching algorithms) */
    @Volatile private var f0Ms = 0L
    private val f0Tag get() = if (f0?.kind == 1) " f0=FCPE" else ""
    private var netG: OrtSession? = null
    /** Split vocoder path (ORT first-half graph + NEON fp16 or NPU running dec), owner = the whole-graph session it belongs to */
    private class VocPath(val owner: OrtSession, val pre: OrtSession, val split: NeonVocoder.Split, val desc: String, val kind: String,
                          val dec: (FloatArray, Int, FloatArray, FloatArray?) -> FloatArray, private val closeDec: () -> Unit,
                          val decoderPool: NeonVocoder.Dec? = null) : java.io.Closeable {
        override fun close() { runCatching { closeDec() }; runCatching { pre.closeOwned() } }
    }
    @Volatile private var voc: VocPath? = null
    /** alpha.8 (ph-1645): number of target recordings (reported by InjectorService's watchdog every 200 ms; -1 = unknown) and when the mic was last opened, for the backlog handling */
    @Volatile private var targetRec = -1
    @Volatile private var targetOpenNs = 0L
    fun noteTargetRec(rc: Int) { if (rc > 0 && targetRec == 0) targetOpenNs = System.nanoTime(); targetRec = rc }
    /** alpha.8: single-block stalls of the NPU vocoder (≥ [VOC_STALL_MS]). [VOC_STALL_MAX] within [VOC_STALL_WINDOW_MS] → the NPU pauses (parkedVoc) and the ORT full graph takes over;
     *  when the pause is over it is switched back with the next block; another stall doubles the pause (30 s → at most 240 s) */
    @Volatile private var parkedVoc: VocPath? = null
    private var parkUntilNs = 0L
    private var parkBackoffMs = VOC_PARK_MS
    private val vocStalls = ArrayDeque<Long>()
    @Volatile private var lastPreMs = 0L
    @Volatile private var lastDecMs = 0L
    private val stPre = ArrayList<Long>(); private val stDec = ArrayList<Long>()
    /** Content feature dimension: v2=768 (hubert layer 12 feat), v1=256 (layer 9 + final_proj, the feat9 output of the new hubert_dyn8.onnx) */
    @Volatile private var emb = 768

    /** Determine the feature dimension from the synthesizer's ONNX metadata (JSON with key=micmask written by the converter); for old models without metadata, look at the shape of the phone input */
    private fun embOf(s: OrtSession): Int {
        for (k in listOf("micmask", "metadata")) runCatching {   // metadata = metadata exported by w-okada
            val j = s.metadata.customMetadata[k]
            if (!j.isNullOrBlank()) { val e = org.json.JSONObject(j).optInt("embChannels", 0); if (e == 256 || e == 768) return e }
        }
        runCatching {
            val d = ((s.inputInfo["phone"]?.info ?: s.inputInfo["feats"]?.info) as? TensorInfo)?.shape?.getOrNull(2)?.toInt() ?: 0
            if (d == 256 || d == 768) return d
        }
        return 768
    }
    // ---- Compatibility mode: whole-segment model exported by w-okada (feats/p_len/pitch/pitchf/sid -> whole waveform at the model sample rate)
    /** Each block takes the last compatFrames frames and resamples to 48k; 35 frames on manual standard tier, 55 otherwise (whole-segment inference is slow, leave headroom) */
    private val compatFrames get() = if (tier == 1 || tier >= 3) 35 else 55
    private class Compat(val sr: Int, val hop: Int, val up: Int, val dn: Int, val h: FloatArray) {
        /** Polyphase FIR resampling sr->48k (same design as convert_rvc.py: UP*24-tap Kaiser-sinc) */
        fun to48k(x: FloatArray): FloatArray {
            if (up == dn) return x
            val taps = h.size; val off = (taps - 1) / 2
            val n = (x.size.toLong() * up / dn).toInt(); val y = FloatArray(n)
            for (m in 0 until n) {
                val pos = m.toLong() * dn + off
                var k = maxOf(0L, Math.floorDiv(pos - taps + 1 + up - 1, up.toLong())).toInt()
                val k1 = minOf((x.size - 1).toLong(), Math.floorDiv(pos, up.toLong())).toInt()
                var acc = 0f
                while (k <= k1) { acc += x[k] * h[(pos - k.toLong() * up).toInt()]; k++ }
                y[m] = acc
            }
            return y
        }
    }
    private val compatInfo = java.util.WeakHashMap<OrtSession, Compat?>()
    private fun compatOf(s: OrtSession): Compat? = synchronized(compatInfo) {
        if (compatInfo.containsKey(s)) return compatInfo[s]
        val c = if ("feats" in s.inputInfo && "p_len" in s.inputInfo) {
            val m = runCatching { org.json.JSONObject(s.metadata.customMetadata["metadata"] ?: "{}") }.getOrNull()
            val sr = m?.optInt("samplingRate", 40000)?.takeIf { it > 0 } ?: 40000
            var g = 48000; var b = sr; while (b != 0) { val t = g % b; g = b; b = t }
            val up = 48000 / g; val dn = sr / g
            val taps = up * 24; val fc = 0.5 / maxOf(up, dn) * 0.92
            fun i0(x: Double): Double { var a = 1.0; var t = 1.0; for (k in 1..40) { t *= (x / (2 * k)) * (x / (2 * k)); a += t }; return a }
            val h = FloatArray(taps) { j ->
                val n = j - (taps - 1) / 2.0
                val sinc = if (n == 0.0) 1.0 else kotlin.math.sin(PI * 2 * fc * n) / (PI * 2 * fc * n)
                val r = 2.0 * j / (taps - 1) - 1
                (2 * fc * sinc * i0(8.0 * sqrt(maxOf(0.0, 1 - r * r))) / i0(8.0) * up).toFloat()
            }
            L.i("live compatibility-mode model: ${sr}Hz → 48k (${up}/${dn}), $compatFrames frames per block")
            Compat(sr, sr / 100, up, dn, h)
        } else null
        compatInfo[s] = c
        c
    }

    private fun featOut() = if (emb == 256) "feat9" else "feat"
    /** A v1 voice needs the new hubert (with feat9 output); if the old file lacks it, report an error asking the user to update the base model */
    private fun checkHubert() {
        val h = hubert ?: return
        if (emb == 256 && "feat9" !in h.outputNames)
            throw IllegalStateException("This voice is an RVC v1 model and needs the newer base model (hubert). Import the current HuBERT file on the Models page")
    }

    @Volatile var semis: Float = 0f
    /** Pitch habits (anonymity): [amount 0..1 (0 = off), target average Hz, target spread st]; at 100% it overrides [semis] */
    @Volatile var habits = floatArrayOf(0f, 165f, 2.5f)
    private val f0Habits = micmask.core.F0Habits()

    // ---- Advanced (adjustable under "Advanced" on the live voice changing page)
    /** 0=auto (benchmark picks) 1=standard 2=power saving 3=advanced 0.25s 4=low latency 0.2s 5=fastest 0.15s (3–5: the standard-tier model pushes more often, manual selection only) */
    @Volatile var tier = 0
    /** mtknpu8, keep-warm switch (advanced settings, on by default) and counter of silent blocks in a row (only used in the featExec thread) */
    @Volatile var keepWarm = true
    /** mtknpu8: this run uses 0.25s because the automatic tier chose it for the NPU headroom ([RvcAutoCut]) */
    @Volatile private var autoCut = false
    private var quietRun = 0

    /** Silence threshold in dBFS: blocks with loudness below it skip inference */
    @Volatile var gateDb = GATE_DB
    /** Voiceprint gate (optional, default off): applied after the silence threshold, blocks that do not sound like the owner are treated as silence. The model is fetched by name in open0 (sent over by TX_LIVE_MODELS on the shell side) */
    val spk = SpeakerGate { open0(SpeakerEmbedder.MODEL) as? File }
    /** Switch / threshold / enrolled voiceprint embedding; takes effect immediately */
    fun voiceprint(on: Boolean, thr: Float, emb: FloatArray?) = spk.configure(on, thr, emb)
    /** Voiceprint focus (Alkove, optional, default off; set by InjectorService only in the shell process): in pumpLoop, after io.pull and before other processing */
    @Volatile var focus: AlkoveFocus? = null
    @Volatile var featThreads = FEAT_THREADS
    @Volatile var synThreads = SYN_THREADS
    /** Thread budget following system scheduling when there is no on-device measured config; a manual thread config is used as is. */
    @Volatile private var effF = FEAT_THREADS
    @Volatile private var effS = SYN_THREADS
    /** true = feature and synthesis run serially (the next block's features wait for the previous block's synthesis to finish), throughput depends on the sum of the two stages */
    @Volatile var serial = false; private set
    /** The big core chosen for "pin inference to big cores" when there is no benchmark config (empty = not pinned, system scheduling); decided at the engine's first configure, unchanged for the same engine afterwards */
    @Volatile private var pinCores: List<Int> = emptyList()
    /** Base serial mode decided by effThreads (true when pinned to big cores and the default threads exceed "big cores + 1", the alpha.27 behavior); returned to when scheduling is restored at runtime */
    @Volatile private var baseSerial = false
    /** [serial] as it was before the GPU took over the sound generator, for when it fails */
    private var cpuSerial = false
    /** This engine's default core-pinning decision (key = pinBig at the time) */
    private var pinPlan: Pair<Boolean, RvcDefaultPin.Plan>? = null
    /**
     * alpha.31 scheduling mode ([RvcSched]): true = PR #3 scheduling (default on Dimensity), false = 27-version scheduling (default on Snapdragon etc., c29129b behavior).
     * Decided by the injection service when building the engine from the "scheduling mode" setting and the platform; unchanged for the same engine (changing the setting rebuilds the engine)
     */
    @Volatile var schedPr3 = CpuPin.mediaTek
    /** Input backlog handling ([RvcBacklog]): off / 1.5 blocks / 3 blocks (silence first). Takes effect immediately */
    @Volatile var backlogMode = RvcBacklog.OFF
    /** NPU vocoder validation grey zone (15-20 dB) falls back to NEON fp16 (rt-overload [RvcNpuGrey]): off = alpha.27 behavior (grey-zone judgment not entered). Takes effect on next load / hot switch */
    @Volatile var npuGreyNeon = true
    private val adaptiveCpu get() = schedPr3 || profile != null
    @Volatile private var lastInputOverloadNs = 0L
    private var scheduleTrial = RvcScheduleTrial()
    private var backendTrial: RvcScheduleTrial? = RvcScheduleTrial()
    @Volatile private var useResidentOrt = false
    private val affinity = CpuPin()
    @Volatile private var profile: RvcProfile? = null
    @Volatile private var measuredStartRejected = false
    private var quick: RvcQuick? = null
    var onProfileFailure: ((String) -> Unit)? = null
    private val health = RvcProfileHealth()

    private fun resetRuntimeSchedule() {
        lastInputOverloadNs = 0L
        scheduleTrial = RvcScheduleTrial()
        backendTrial = RvcScheduleTrial()
        useResidentOrt = false
        voc?.decoderPool?.separateTrial = false
        serial = profile?.serial ?: baseSerial
    }

    private fun expireRuntimeTrial(blockMs: Int) {
        val now = System.nanoTime() / 1_000_000L
        if (backendTrial?.expire(now, blockMs) != null) {
            useResidentOrt = false; backendTrial = null; bindHintPools()
            voc?.decoderPool?.separateTrial = false
            L.i("RVC_BACKEND_TRIAL action=RESTORE active=NEON fused=${voc?.decoderPool?.fusedLayout} reason=insufficient-contiguous-blocks")
        }
        if (scheduleTrial.expire(now, blockMs) != null) {
            serial = false
            L.i("RVC_SCHEDULE action=RESTORE_PARALLEL reason=insufficient-contiguous-blocks")
        }
    }

    private fun observeRuntimeSchedule(id: Long, finishedNs: Long, blockMs: Int, serialBlock: Boolean) {
        if (!adaptiveCpu || !running || profile != null || offlineMode || replay != null || shifting ||
            blockMs != BLOCK * 10) return
        val source = io as? BufferedIo ?: return
        if (!noB50Logged && (blockMs == 300 || tierTrial.testing)) {
            val lost = source.overwrittenInputSamples() + capDroppedSamples
            val decision = synchronized(trouble) {
                if (!running || shifting) return
                tierTrial.observe(id, finishedNs, blockMs, lost)?.also {
                    if (!it.keep && !RvcTierOverload.hold(it.reason, trialEvidence)) { noB50Logged = true; shifting = true }
                }
            }
            if (decision != null) {
                val after = decision.after
                val evidence = trialEvidence
                trialEvidence = null
                // after-211: continuous speech during the trial is insufficient (not enough evidence), but the original tier had been over budget before the trial -> do not revert, keep the large block length
                val hold = !decision.keep && RvcTierOverload.hold(decision.reason, evidence)
                val action = if (decision.keep || hold) "KEEP" else "REQUEST_RESTORE"
                val reason = if (hold) "${RvcTierOverload.REASON} trialReason=${decision.reason}" else decision.reason
                L.i("RVC_TIER_TRIAL action=$action reason=$reason " +
                    "standardAudioMsPerSecond=${decision.before.audioMsPerSecond} trialAudioMsPerSecond=${after?.audioMsPerSecond} " +
                    "standardLostMsPerSecond=${decision.before.lostMsPerSecond} trialLostMsPerSecond=${after?.lostMsPerSecond}" +
                    (evidence?.let { " ${it.line()}" } ?: ""))
                if (hold && evidence != null) L.w("live large-block trial: continuous speech insufficient (not enough evidence), but the original tier ${evidence.blockMs}ms was already over budget before the trial" +
                    " (of the latest ${evidence.samples} inference blocks ${evidence.overBudget} were over budget, critical-path median ${evidence.workP50}ms, ${evidence.troubles} underruns/dropped blocks in the last 60 s) -> keeping the large block length, not switching back to the original tier")
                if (decision.keep || hold) { discardStandard(); rememberKept() } else changeTier("the larger block did not improve the continuous output", restore = true)
            }
            if (tierTrial.testing || decision != null) return
        }
        if (!atLastRvcTier(tier, blockMs, noB50Logged)) return
        val signal = lastInputOverloadNs
        val pressure = signal != 0L && finishedNs - signal in 0L..6_000_000L * blockMs
        val backend = backendTrial
        val decoder = voc?.decoderPool
        val layoutTrial = decoder?.takeIf { vocoder == 2 && it.canTrySeparate }
        if (backend != null && (vocoder == 0 || layoutTrial != null) && voc?.kind == "NEON" && !serial && !serialBlock && !scheduleTrial.testing) {
            val synthPressure = pressure && lastSynMs > blockMs && lastSynMs >= lastFeatMs
            val inTrial = layoutTrial?.separateTrial ?: useResidentOrt
            val result = backend.observe(id, finishedNs / 1_000_000L, blockMs, inTrial,
                source.overwrittenInputSamples() + capDroppedSamples, synthPressure)
            if (result != null) {
                val candidate = result.action != RvcScheduleTrial.Action.RESTORE
                if (layoutTrial != null) layoutTrial.separateTrial = candidate else {
                    useResidentOrt = candidate
                    bindHintPools()
                }
                if (!candidate) backendTrial = null
                L.i("RVC_BACKEND_TRIAL action=${result.action} active=${if (useResidentOrt) "ORT" else "NEON"} " +
                    "candidate=${if (layoutTrial != null) "NEON_SEPARATE" else "ORT"} fused=${!useResidentOrt && decoder?.fusedLayout == true} " +
                    "baselineIntervalMs=${result.baselineMs} candidateIntervalMs=${result.observedMs} reason=${result.reason}")
            }
            if (synthPressure || inTrial || result != null) return
        }
        if (effF <= 1 || effS <= 1) return
        val result = scheduleTrial.observe(id, finishedNs / 1_000_000L, blockMs, serialBlock,
            source.overwrittenInputSamples() + capDroppedSamples, pressure) ?: return
        serial = result.action != RvcScheduleTrial.Action.RESTORE
        val action = when (result.action) {
            RvcScheduleTrial.Action.TRY -> "TRY_SERIAL"
            RvcScheduleTrial.Action.KEEP -> "KEEP_SERIAL"
            RvcScheduleTrial.Action.RESTORE -> "RESTORE_PARALLEL"
        }
        val measured = result.observedMs.takeIf { it > 0 }?.toString() ?: "unmeasured"
        L.i("RVC_SCHEDULE action=$action reason=${result.reason} block=$id blockMs=$blockMs threads=$effF/$effS " +
            "parallelIntervalMs=${result.baselineMs} serialIntervalMs=$measured sessionOnly=true")
    }

    private fun sessionOptions(threads: Int, feature: Boolean = false) = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        // Each graph owns a pool. Leave spinning within Run enabled, but release idle workers after it returns.
        if (adaptiveCpu) addConfigEntry("session.force_spinning_stop", "1")
        affinity.ortWorkers(feature, threads)?.let { addConfigEntry("session.intra_op_thread_affinities", it) }
    }

    fun configureTrial(config: RvcProfile) {
        check(!running && netG == null && hubert == null && f0 == null) { "the changed settings need a new inference engine" }
        require(config.model in NETG_FILES && config.backend in setOf("ORT", "NEON"))
        require(config.blockMs in setOf(250, 300, 500) && config.featThreads >= 1 && config.synThreads >= 1)
        profile = config
        // Compatibility models use the selected block size when cropping their full-length output.
        tier = when (config.blockMs) { 250 -> 3; 300 -> 1; else -> 2 }
        setVocoder((if (config.backend == "NEON") 2 else 1) or (if (fusedNeon) FUSED_NEON_FLAG else 0) or (if (f0Want == 1) FCPE_FLAG else 0))
    }

    fun quickTrial(): RvcQuick {
        check(profile != null && affinity.verified()) { "actual thread affinity not verified: ${affinity.report()}" }
        return checkNotNull(quick) { "candidate not loaded yet" }
    }

    /** Pure reads on the mixer thread. Pool affinity and the cached device/model identity were checked at load. */
    internal fun measuredStartupHoldMs(blockMs: Int): Int {
        val p = profile ?: return 0
        if (!running || measuredStartRejected || !adaptiveCpu || p.blockMs != blockMs || blockMs != BLOCK * 10 ||
            p.model != curName || p.backend != (voc?.kind ?: "ORT") || p.featThreads != effF ||
            p.synThreads != effS || p.serial != serial) return 0
        return p.startupHoldMs ?: 0
    }

    internal fun rejectMeasuredStart() { measuredStartRejected = true }

    private fun effThreads() {
        baseSerial = false
        profile?.let { effF = it.featThreads; effS = it.synThreads; serial = it.serial; return }
        effF = featThreads; effS = synThreads; serial = false
        if (pinCores.isNotEmpty()) {
            val n = pinCores.size
            val t = RvcDefaultPin.threads(featThreads, synThreads, FEAT_THREADS, SYN_THREADS, n)
            effF = t.feat; effS = t.syn; serial = t.serial; baseSerial = t.serial
            L.i(when {
                t.serial -> "threads $featThreads/$synThreads exceed the $n big cores → serial inference, $n threads each for features and synthesis (bound to big cores so they don't compete)"
                t.feat != featThreads || t.syn != synThreads -> "threads: the manual setting $featThreads/$synThreads exceeds the $n big cores (${featThreads + synThreads} threads in parallel would compete for cores), lowered to $effF/$effS in parallel (bound to big cores)"
                else -> "threads: $featThreads/$synThreads in parallel (bound to big cores, $n big cores)"
            })
            return
        }
        val topology = CpuPin.topology()
        val cores = topology.allowed.size.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors()
        if (featThreads != FEAT_THREADS || synThreads != SYN_THREADS) {
            L.i("threads: manual setting $featThreads/$synThreads, used as is (not adaptive)")
            if (featThreads + synThreads > cores) L.w("manual parallel threads $featThreads/$synThreads total more than the available CPUs $cores; consider comparing thread combinations with the same-voice-segment pipeline benchmark")
            return
        }
        val n = CpuPin.bigCores(topology).size
        // Not pinned to big cores: when big cores are distinguishable, the two-stage total is capped at "big cores + 1"; when all are performance cores / indistinguishable, capped at the core count
        val budget = if (n in 2 until cores) n + 1 else cores
        val (f, sy) = when {
            budget >= 7 -> FEAT_THREADS to SYN_THREADS
            budget == 6 -> 3 to 3
            budget == 5 -> 2 to 3
            budget == 4 -> 2 to 2
            budget == 3 -> 1 to 2
            else -> 1 to 1
        }
        effF = f; effS = sy
        L.i("adaptive threads: default $featThreads/$synThreads, cores $cores (big cores ${if (n in 2 until cores) "$n" else "indistinguishable"}), not pinned to big cores -> feature/synthesis $f/$sy parallel" +
            if (f != featThreads || sy != synThreads) " (two stages total <= ${budget}, to avoid crowding onto little cores)" else " (unchanged)")
    }
    /** ADPF (PerformanceHint): on the shell side InjectorService sets a Context provider; not used if unset or unsupported by the system */
    @Volatile var hintCtx: (() -> Context?)? = null
    private val hint = PerfHint { hintCtx?.invoke() }
    private data class HintPools(val ort: List<Int> = emptyList(), val split: List<Int> = emptyList())
    private var hintPools = HintPools()
    private fun tracksHintPools() = hintCtx != null && android.os.Build.VERSION.SDK_INT >= 31
    // Resolve the active and fallback graphs before handing either one to the synthesis executor.
    private fun snapshotHintPools(graph: OrtSession, split: VocPath?, feature: OrtSession? = hubert): HintPools {
        if (!tracksHintPools()) return HintPools()
        return HintPools(affinity.helperTids(feature, f0?.s, graph),
            if (split == null) emptyList() else affinity.helperTids(feature, f0?.s, split.pre, split.decoderPool))
    }
    private fun activeHintHelpers() = if (voc == null || useResidentOrt) hintPools.ort else hintPools.split
    private fun bindHintPools(pools: HintPools = hintPools) {
        hintPools = pools
        hint.update(affinity.stageTids, activeHintHelpers(), RvcAdpf.targetNs(BLOCK * 10, adpfTight))
    }
    /** Output gain (ramped) when the voiceprint gate judges someone else, read and written only on the synthesis thread */
    private var outGain = 1f
    private val attenGain = Math.pow(10.0, SpeakerGate.ATTEN_DB / 20.0).toFloat()
    /** Ramp y's gain from the previous block's [outGain] to [g] (linear over the first 100 ms), called on the synthesis thread */
    private fun applyGain(y: FloatArray, g: Float) {
        val g0 = outGain
        if (g0 == 1f && g == 1f) return
        val ramp = minOf(y.size, SR / 10)
        for (i in y.indices) y[i] *= if (i < ramp) g0 + (g - g0) * (i + 1) / ramp else g
        outGain = g
    }
    /** Retrieval mix ratio (RVC index_rate); 0 = unused. Only effective if the voice has <voice>_stream_index.bin */
    @Volatile var indexRate = 0.3f
    /** Voiceless protection (RVC protect, 2.1.1-alpha.27): when retrieval is on, unvoiced frames (f0=0) keep the post-retrieval features at this ratio and use the original features for the rest; 0.5 = off. Takes effect immediately */
    @Volatile var protect = 0.33f
    @Volatile private var index: micmask.core.FaissIvfIndex? = null
    private fun loadIndex(dim: Int) = (open(ModelStore.LIVE_INDEX) as? File)?.let { file ->
        runCatching { micmask.core.FaissIvfIndex.load(file, dim) }
            .onFailure { L.w("live retrieval index skipped: ${it.message}") }.getOrNull()
    }
    @Volatile private var hubNpuNote = ""
    /** Pin inference to big cores (ai_pin, default on): non-Dimensity models without a benchmark config pin big cores as in alpha.27; during benchmarking, faster cores / staged pinning may be compared */
    @Volatile var pinBig = true
    /** Vocoder: 0=auto (pick the fastest measured on this device: ORT whole graph / NEON fp16 / NPU) 1=ORT whole graph 2=NEON fp16 (use if supported) 3=Snapdragon NPU (use if available) 4=GPU */
    @Volatile var vocoder = 0; private set
    /** This load is a speed test: try the GPU too and time both AI stages at the same time */
    @Volatile private var tryGpu = false
    @Volatile private var off = 0
    private val mayGpu get() = vocoder == 4 || tryGpu && off and NO_GPU_FLAG == 0
    private fun qnnDir() = if (off and NO_NPU_FLAG != 0) null else qnnDirProvider?.invoke()
    /** The MediaTek NPU needs no component from the user, so the "NPU off" switch is checked here */
    private val mtkOk get() = off and NO_NPU_FLAG == 0 && MtkVocoder.supported
    @Volatile var pitchBeside = false
    /** Returns true = changed, needs to reload */
    /** HuBERT also tries the NPU (bit 3 of setVocoder, value 4) */
    @Volatile var hubWant = false; private set
    /** The configuration chosen by the latest benchmark "vocoder;whether HuBERT uses NPU", which the performance test adopts automatically */
    @Volatile var benchCfg = ""
    /** Which processors are at work: sound generator, speech analysis on the NPU, pitch at the same time (same form as [benchCfg]) */
    val procs get() = "${voc?.kind ?: "ORT"};${if (hubOnNpu) 1 else 0}" + (if (beside) ";beside" else "") + if (vocoder == 4 && voc?.kind != "GPU" && gpuNo.isNotEmpty()) ";gpu=$gpuNo" else ""
    /** Why the GPU isn't used although it was chosen: voice (can't be split), sound (wrong result), slow, error */
    @Volatile private var gpuNo = ""
    /** Push to talk is waiting: keep the models running on noise, so the first words don't meet a cold AI ([stayAwake]) */
    @Volatile var pttWarm = false
        set(v) { field = v; mv2?.stayWarm = v }
    /** An error occurred in the trial run / preparation of a split vocoder path during this load (as distinct from "measured but not faster") */
    @Volatile var vocTrialFailed = false
    @Volatile private var fusedNeon = false
    fun setVocoder(v: Int): Boolean {
        val gpu = v and GPU_FLAG != 0
        val backend = if (gpu && v and 3 == 1) 4 else v and 3
        tryGpu = gpu && backend == 0; pitchBeside = v and BESIDE_FLAG != 0
        val hubNpu = v and 4 != 0; val offNow = v and (NO_CPU_FLAG or NO_GPU_FLAG or NO_NPU_FLAG)
        val fused = rvcCanUseNeon(backend) && (v and FUSED_NEON_FLAG) != 0
        val changed = backend != vocoder || hubNpu != hubWant || fused != fusedNeon || offNow != off
        off = offNow; vocoder = backend; hubWant = hubNpu; fusedNeon = fused
        // Bit 4 (value 8 = FCPE_FLAG) = use FCPE for pitch. Only the pitch session is replaced (loaded in the background, swapped on the feature thread), HuBERT / synthesizer are not reloaded
        setPitch(v and FCPE_FLAG != 0)
        return changed
    }
    /** Pitch algorithm (alpha.27): independent of the vocoder/benchmark config, hot switched during voice changing */
    fun setPitch(fcpe: Boolean) {
        val fk = if (fcpe) 1 else 0
        // While the engine is being released only note the wanted algorithm, no new hot switch (the new engine loads f0Want)
        if (fk != f0Want) { f0Want = fk; if (f0 != null && !retiring) swapF0Async() }
    }
    /**
     * Set when release begins (loading once hung for 30 s). From then on no pitch hot switch starts; one already on its way
     * sees this on the feature thread and only closes the session it built. Before, release and the hot switch's task ran at the same time: release closed the pitch session
     * while the feature thread may have been testing it (or both closed it), live-feat hung in native code and featExec.awaitTermination never ended (inferred).
     */
    @Volatile private var retiring = false
    /** Hot switch threads building a pitch session in the background (release / load wait for them first, see [quiesceF0Swap]; quick changes can leave more than one) */
    private val f0Swaps = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    /** The live-feat worker (for its state / stack when release waits too long for it) */
    @Volatile private var featThread: Thread? = null

    /** Waits for pitch hot switches on their way (join their threads, then let their task on the feature thread finish); returns ms waited. Not from live-feat */
    private fun quiesceF0Swap(): Long {
        if (f0Swaps.isEmpty()) return 0L
        val t0 = System.nanoTime()
        for (th in f0Swaps) { awaitNativeWork { th.join() }; f0Swaps.remove(th) }
        if (!featExec.isShutdown) runCatching { featExec.measure {} }
        return (System.nanoTime() - t0) / 1_000_000
    }
    /** Get the QNN library directory (set only in the injection process; returns null = NPU not used) */
    @Volatile var qnnDirProvider: (() -> File?)? = null
    /** Apply tuning; returns true when the model must be reloaded to take effect (tier/threads changed) */
    /** Only change the silence threshold (used when there is a benchmark config: tier / threads are managed by the config, the threshold takes effect immediately) */
    fun setGate(gate: Float) { gateDb = gate.coerceIn(-80f, GATE_MAX) }
    fun tune(t: Int, gate: Float, fth: Int, sth: Int): Boolean {
        gateDb = gate.coerceIn(-80f, GATE_MAX)
        val nt = t.coerceIn(0, 5); val nf = fth.coerceIn(1, 8); val ns = sth.coerceIn(1, 8)
        val changed = nt != tier || nf != featThreads || ns != synThreads
        tier = nt; featThreads = nf; synThreads = ns
        return changed
    }
    @Volatile private var running = false
    private var pump: Thread? = null
    private val featExec = Executors.newSingleThreadExecutor { r -> Thread({
        boost(); affinity.featureWorker { r.run() }
    }, "live-feat").also { featThread = it } }
    private val synExec = Executors.newSingleThreadExecutor { r -> Thread({ boost(); affinity.synthWorker { r.run() } }, "live-syn") }
    /** Only starts when the pitch runs beside the speech analysis. Its work always ends inside a feature block ([listen]) */
    private val pitchExec = Executors.newSingleThreadExecutor { r -> Thread({ boost(); affinity.featureWorker { r.run() } }, "live-pitch") }
    private fun <T> java.util.concurrent.ExecutorService.measure(work: () -> T): T {
        val task = submit(java.util.concurrent.Callable(work))
        return awaitNativeWork { task.get() }
    }
    private fun boost() { runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }.onFailure { runCatching { android.os.Process.setThreadPriority(-10) } } }
    private val blockOrder = RvcBlockOrder()

    @Volatile var lastFeatMs = 0L; private set
    @Volatile var lastSynMs = 0L; private set
    @Volatile var dropped = 0L; private set
    /** Number of blocks / samples dropped by the input queue cap (cumulative this run, [RvcInputCap]); the sample count also counts as "loss" in each trial run */
    @Volatile private var capDrops = 0L
    @Volatile private var capDroppedSamples = 0L
    /** alpha.31 backlog handling: samples of inter-sentence silence compressed away (cumulative this run; not counted as dropped blocks) and milliseconds in this window; speech-segment drops are still recorded in capDrops / capDroppedSamples */
    @Volatile private var silenceTrimmedSamples = 0L
    private var stSilMs = 0L
    /** 27-version scheduling: blocks dropped because in-flight is full (alpha.27 "dropped block", speech segments can be dropped too; dropped silent blocks are not counted) */
    @Volatile private var admitDrops = 0L
    /** Time of this start() (used for the input cap's start-up grace; startT is reset on tier change / hot switch, this one is not) */
    @Volatile private var runStartNs = 0L
    /** Summary every 20 blocks: recording backlog when the block is complete (ms), time waiting for an in-flight slot when pulling (ms), blocks and milliseconds dropped by the cap in this window, latency including input queueing */
    private val stQueue = ArrayList<Long>(); private val stWait = ArrayList<Long>(); private val stLagIn = ArrayList<Long>()
    private var stCapDrops = 0L; private var stCapMs = 0L
    /** ADPF target: true = block length x 60% (default, [RvcAdpf]), false = the whole block (alpha.27/28 behavior). A switch under Advanced, takes effect immediately */
    @Volatile var adpfTight = true
    /** Time from ready to written into the output queue for the latest block; silent blocks are sent delayed by it */
    @Volatile private var lastLagMs = 0L
    /** Milliseconds from input complete to written into the output queue for the latest block, reported by the Link inference node. */
    val lagMs: Long get() = lastLagMs
    private var blkSeq = 0L
    private var gated = 0L
    /** Remaining hangover blocks (read and written only on the featExec single thread) */
    private val speechGate = RvcSpeechGate(SR / 200, GATE_HOLD)
    private val stFeat = ArrayList<Long>(); private val stSyn = ArrayList<Long>(); private val stLag = ArrayList<Long>()
    private var pulls = 0; private var pullSamples = 0L; private var pullGapMax = 0L; private var lastPullT = 0L; private var pumpStatT = 0L

    private fun pct(a: List<Long>, p: Double): Long = RvcReplayClock.percentile(a, p)

    // Rolling window for the status line (latest 30 blocks), kept separate from the log summary (cleared every 20 blocks)
    private val wWork = ArrayDeque<Long>()
    private val wFeat = ArrayDeque<Long>(); private val wSyn = ArrayDeque<Long>(); private val wLag = ArrayDeque<Long>()
    private var nBlocks = 0L; private var nOver = 0L
    @Volatile private var lastOverWarn = 0L
    /** For the UI status line: blk block length / feat syn lag median / fp95 sp95 lp95 / over blocks over budget / n inference blocks / drop dropped blocks / gated silent blocks (key:value;) */
    @Synchronized fun perf(): String {
        mv2?.takeIf { it.loaded }?.let { return it.perf() }
        if (wLag.isEmpty()) return "blk:${BLOCK * 10};n:0;gated:$gated;drop:$dropped"
        return "blk:${BLOCK * 10};feat:${pct(wFeat.toList(), .5)};syn:${pct(wSyn.toList(), .5)};lag:${pct(wLag.toList(), .5)};" +
            "fp95:${pct(wFeat.toList(), .95)};sp95:${pct(wSyn.toList(), .95)};lp95:${pct(wLag.toList(), .95)};work:${pct(wWork.toList(), .5)};over:$nOver;n:$nBlocks;drop:$dropped;gated:$gated" +
            // 2.1.4-alpha.2: among the latest 30 admits of 27-version scheduling, the number of processed / in-flight-full dropped blocks (the app uses it to correct the real-time ratio: dropped blocks mean saturation)
            ";wn:${wAdm.count { !it }};wdrop:${wAdm.count { it }}" +
            // Algorithmic delay of formant "envelope (experimental)" (0 when bypassed, not reported)
            (if (fenvLatMs > 0) ";fmLat:$fenvLatMs" else "") + (if (tooSlow) ";slow:1" else "")
    }
    /** 2.1.4-alpha.2: the latest [W_ADM] admit results of 27-version scheduling (false = processed, true = dropped because in-flight full); PR #3 scheduling only has false */
    private val wAdm = ArrayDeque<Boolean>()
    private fun noteAdmit(drop: Boolean) { wAdm.addLast(drop); while (wAdm.size > W_ADM) wAdm.removeFirst() }

    // ---- 2.1.4-alpha.2 (Kuaishou word-swallowing F1): summary of the target recording window, called by the injection service when the target opens / stops the mic
    private val twFeat = ArrayList<Long>(); private val twSyn = ArrayList<Long>()
    private var twOn = false; private var twDrop0 = 0L; private var twGated0 = 0L; private var twN = 0L
    /** 27-version scheduling (true) or PR #3 scheduling / has a benchmark config (false) */
    val sched27: Boolean get() = !adaptiveCpu
    @Synchronized fun targetWindowBegin() { twFeat.clear(); twSyn.clear(); twOn = true; twDrop0 = dropped; twGated0 = gated; twN = 0 }
    /** [inference blocks, dropped blocks, silent blocks, feature p50, synthesis p50, block length ms]; null if no window is open */
    @Synchronized fun targetWindowEnd(): LongArray? {
        if (!twOn) return null
        twOn = false
        return longArrayOf(twN, (dropped - twDrop0).coerceAtLeast(0), (gated - twGated0).coerceAtLeast(0),
            if (twFeat.isEmpty()) -1 else pct(twFeat, .5), if (twSyn.isEmpty()) -1 else pct(twSyn, .5), BLOCK * 10L)
    }
    /** 27-version scheduling (alpha.27 phone15): number of times a sporadic spike tolerated one more in-flight block */
    @Volatile private var spikeTolerated = 0L
    /** 27-version scheduling: steady-state headroom (the latest >= 8 blocks of feature / synthesis medians are all <= 75% of the block length, alpha.27 steadyHeadroom unchanged) */
    @Synchronized private fun steadyHeadroom(): Boolean =
        Rvc27Admit.headroom(pct(wFeat.toList(), .5), pct(wSyn.toList(), .5), wLag.size, BLOCK * 10)
    @Synchronized private fun record(feat: Long, syn: Long, lag: Long, blockMs: Int, work: Long, lagIn: Long = lag) {
        wWork.addLast(work); wFeat.addLast(feat); wSyn.addLast(syn); wLag.addLast(lag)
        while (wLag.size > 30) { wWork.removeFirst(); wFeat.removeFirst(); wSyn.removeFirst(); wLag.removeFirst() }
        noteAdmit(false)
        if (twOn) { twN++; if (twFeat.size < 4000) { twFeat.add(feat); twSyn.add(syn) } }
        nBlocks++; if (work > blockMs) nOver++
        if (replay == null) tierOverload.block(System.nanoTime() / 1_000_000L, blockMs, work)
        stFeat.add(feat); stSyn.add(syn); stLag.add(lag); stLagIn.add(lagIn)
        if (stLag.size >= 20) {
            L.i("live summary (20 blocks) features p50==${pct(stFeat, .5)} p95=${pct(stFeat, .95)} max=${stFeat.max()}ms | synthesis p50==${pct(stSyn, .5)} p95=${pct(stSyn, .95)} max=${stSyn.max()}ms | " +
                "ready-to-push p50=${pct(stLag, .5)} p95=${pct(stLag, .95)}ms | budget ${BLOCK * 10}ms | dropped blocks total $dropped silent blocks total $gated" +
                (if (spk.active) " voiceprint attenuated ${spk.blocked} in total" else "") +
                (if (stDec.isNotEmpty()) " | vocoder ${voc?.kind ?: "?"} first half p50=${pct(stPre, .5)} vocoder p50=${pct(stDec, .5)} p95=${pct(stDec, .95)} max=${stDec.max()}ms" else " | vocoder: ORT full graph") +
                // rt-overload: actual backend, input queueing and cap drops, latency including input queueing, big-core frequency, ADPF target
                " | backend ${rvcBackendLabel(voc?.kind, useResidentOrt, curName)}" +
                (if (stQueue.isNotEmpty()) " | input queue p50=${pct(stQueue, .5)} p95=${pct(stQueue, .95)} max=${stQueue.max()}ms, waiting for a slot max=${stWait.max()}ms" else "") +
                // alpha.31: backlog handling records "silence compression" and "speech-segment drop" separately; 27-version scheduling also records in-flight-full dropped blocks
                " backlog handling ${RvcBacklog.label(backlogMode)}: silence compression ${stSilMs}ms(total ${silenceTrimmedSamples * 1000 / SR}ms) speech-segment drops ${stCapDrops} blocks/${stCapMs}ms" +
                " (total $capDrops blocks/${capDroppedSamples * 1000 / SR}ms, speech-drop samples $capDroppedSamples, limit ${if (backlogMode == RvcBacklog.OFF) "none" else "${RvcBacklog.limitSamples(backlogMode, BLOCK_S) * 1000 / SR}ms"})" +
                (if (!adaptiveCpu) " blocks dropped because the queue was full: $admitDrops" else "") +
                " | including input queue p50=${pct(stLagIn, .5)} p95=${pct(stLagIn, .95)}ms" +
                " | big-core MHz (current/max) ${CpuFreq.bigLine()} | ADPF target ${RvcAdpf.targetNs(BLOCK * 10, adpfTight) / 1_000_000}ms (${RvcAdpf.label(adpfTight)})" +
                fenvSummary())
            stFeat.clear(); stSyn.clear(); stLag.clear(); stPre.clear(); stDec.clear(); stQueue.clear(); stWait.clear(); stLagIn.clear(); stCapDrops = 0; stCapMs = 0; stSilMs = 0
        }
    }

    private val history = CaptureWindow(WIN48)
    private var fresh = 0
    private var prevTail: FloatArray? = null
    private val decimator = LiveDecimator()
    private val streamMel = Mel.Sliding()
    private val streamFcpe = FcpeMel.Sliding()
    private var lastFcpeEnd = 0L
    private val fadeIn = FloatArray(XF_FR * UPP) { i -> (0.5 - 0.5 * cos(PI * (i + 0.5) / (XF_FR * UPP))).toFloat() }

    /** Selection cache key: model file + system fingerprint + ORT version + CPU topology + settings. Since v4 it excludes versionCode (upgrading the app no longer re-benchmarks; bump the v number manually when changing the selection criteria) */
    private fun pickKey() = (NETG_FILES + listOf(ModelStore.HUBERT, ModelStore.RMVPE, ModelStore.LIVE_INDEX)).joinToString(",") { n ->
        "$n:" + ((open(n) as? File)?.let { "${it.absolutePath}/${it.length()}@${it.lastModified()}" } ?: "-")
    } + "|v4/${android.os.Build.FINGERPRINT}/${env.version}/${CpuPin.topology().key}" +
        "|t$tier f$effF s$effS serial=$serial voc=$vocoder fused=$fusedNeon hub=$hubWant pl=$phaseLock" + (if (f0Want == 1) "|fcpe" else "") + (if (off != 0) "|off$off" else "")

    private fun pickRows() = pickCache?.takeIf { it.isFile && it.length() <= 256 * 1024 }
        ?.readLines()?.chunked(4).orEmpty().filter { it.size == 4 }

    private fun cachedPick(key: String): RvcGraphScreen? = runCatching {
        val row = pickRows().firstOrNull { it[0] == key } ?: return@runCatching null
        val frames = row[3].toInt()
        RvcGraphScreen.fromCache(row[1], row[2], (frames - XF_FR) * 10)?.takeIf {
            it.name in NETG_FILES && frames in (XF_FR + 1)..T && open(it.name) != null
        }
    }.getOrNull()

    private fun openV1Head(): OrtSession? {
        val source = open(ModelStore.HUBERT) as? File ?: return null
        val key = "$effF/${profile?.placement ?: CpuPolicy.SYSTEM}/${affinity.ortWorkers(true, effF)}"
        val checked = v1Checks[key]
        if (checked == false) return null
        var session: OrtSession? = null
        try {
            val head = RvcHubertV1.model(source) ?: return null
            val sample = BenchmarkSpeech.read48k()
            val offset = (sample.size - WIN48) / 2
            val input = FloatArray(WIN48 / 3) { i ->
                val j = offset + 3 * i
                (sample[j].toInt() + sample[j + 1] + sample[j + 2]) / (3f * 32768)
            }
            val reference = if (checked == true) null else {
                val resident = hubert?.takeIf { !hubertNpu && "feat" in it.outputNames && "feat9" in it.outputNames }
                val full = resident ?: affinity.featurePool(effF) { OrtLoad.create(env, source) { sessionOptions(effF, true) } }
                try { runHubert(input, s = full, dimension = 256).first } finally { if (resident == null) full.closeOwned() }
            }
            val candidate = affinity.featurePool(effF) { OrtLoad.create(env, head.absolutePath) { sessionOptions(effF, true) } }
            session = candidate
            val phone = runHubert(input, s = candidate, dimension = 256).first
            check(phone.size == T * 256 && phone.all(Float::isFinite)) { "HuBERT v1 trial run failed" }
            if (reference != null) {
                val match = reference.contentEquals(phone)
                v1Checks[key] = match
                check(match) { "the output for the same speech differs from the full HuBERT" }
            }
            L.i("RVC_HUBERT head=feat9 weights=verified speech=${if (reference == null) "cached" else "matched"} threads=$effF")
            return candidate
        } catch (e: Throwable) {
            session?.closeOwned()
            if (e is InterruptedException || e is java.util.concurrent.CancellationException ||
                (e !is Exception && e !is OutOfMemoryError && e !is LinkageError)) throw e
            L.w("RVC_HUBERT fallback=full reason=" + e.message)
            return null
        }
    }

    // ---------------------------------------------------------------- MeanVC2（feat/meanvc2 P1）
    /** For a voiceprint voice (shell received mv2_voice.emb) [MeanVc2Live] does the inference; null for RVC voices */
    private var mv2: MeanVc2Live? = null
    /** High-frequency restoration files for recording conversion (app process); null = off. Set by the caller (MainViewModel) according to the settings */
    @Volatile var bweOffline: BweSr.OfflineFiles? = null
    /** A voiceprint voice was sent this time */
    val mv2Voice: Boolean get() = open0(MeanVc2Stream.SHELL_EMB) is File
    val mv2Active: Boolean get() = mv2?.loaded == true

    /**
     * MeanVC2 high-frequency restoration switch / engine (set by InjectorService from TX_LIVE_TUNE): 0 off, 1 automatic, 2 LavaSR, 3 NovaSR, -1 = not sent by an old app.
     * Setting it while running passes it on to [MeanVc2Live.bweMode]; the inference thread switches with the next block.
     */
    @Volatile var bweMode: Int = -1
        set(v) { field = v; mv2?.bweMode = v }
    /** Refinement steps of cloned voices ([Mv2Steps.choice]), also changed while running */
    @Volatile var mv2Steps = 0
        set(v) { field = v; mv2?.refine?.choice = v }

    private fun mv2Load(onLog: (String) -> Unit) {
        // Close the RVC synthesizer first to save memory (HuBERT / pitch stay, so going back to an RVC voice only reloads the synthesizer)
        if (netG != null || voc != null || parkedVoc != null) {
            // Merged alpha.8: also close the NPU vocoder paused after stalls (parkedVoc)
            runCatching { voc?.close() }; voc = null; runCatching { parkedVoc?.close() }; parkedVoc = null; runCatching { netG?.closeOwned() }; netG = null
            curName = null; loadComplete = false; index = null
            L.i("live switching to a MeanVC2 voiceprint voice: closing the RVC synthesizer")
        }
        val m = mv2 ?: MeanVc2Live(2).also { mv2 = it }
        // High-frequency restoration (off by default): the app sends mv2_sr_* once they are there (whatever arrives can be used); switch / engine are in bweMode
        m.bweFiles = (open0(BweSr.SHELL_LAVA) as? File) to (open0(BweSr.SHELL_NOVA) as? File)
        m.bweMode = bweMode; m.stayWarm = pttWarm; m.refine.choice = mv2Steps
        m.load({ g -> MeanVc2Stream.SHELL[g]?.let { open0(it) as? File } }, open0(MeanVc2Stream.SHELL_EMB) as File, onLog)
        // Prebuffer of the injection service = callback value + 80 ms → start amount MeanVc2Live.PRIME_MS (P1 dropout fix: 200 → 300 ms)
        onConfig?.invoke(MeanVc2Live.PRIME_MS - 80)
    }

    private fun mv2Drop() { mv2?.let { it.release(); mv2 = null; L.i("live switching back to an RVC voice: releasing MeanVC2") } }

    /** force=true: ignore the cache and benchmark again (the "Performance test" button) */
    fun load(onLog: (String) -> Unit, force: Boolean = false) {
        val loadStart = System.nanoTime()
        if (!running && pump != null) awaitStoppedWork()
        if (mv2Voice) {
            check(!running) { "can't reload while inference is running" }; mv2Load(onLog)
            if (force) { onLog("measuring MeanVC2 …"); mv2!!.speed(3).let { benchCfg = SpeedReport.clone(it); benchSummary = "MeanVC2: ${MeanVc2Live.BLOCK_MS} ms steps · ${it.joinToString("/")}ms with 3/2/1 refinement steps" } }
            return
        }
        mv2Drop()
        // after-211: the per-session downshift record kept the large block length, but the record was cleared (restarted after stopping voice changing) -> reload back to the tier picked by the benchmark
        if (netG != null && loadComplete && !force && !temporaryTier && !(resumedTier && sessionTier == null)) {
            if (CpuPin.qualcomm) L.i("RVC_STARTUP path=resident-reuse loadMs=${(System.nanoTime() - loadStart) / 1_000_000}")
            return
        }
        check(!running) { "can't reload while inference is running" }
        if (netG != null || temporaryTier || force) {
            runCatching { voc?.close() }; voc = null
            runCatching { netG?.closeOwned() }; netG = null
            temporaryTier = false
        }
        resumedTier = false
        loadComplete = false
        val fixed = profile
        check(pinBig || fixed == null || fixed.placement == CpuPolicy.SYSTEM) { "binding to big cores is off" }
        if (hubert == null && f0 == null) {
            // No benchmark config, not Dimensity, switch on: restore alpha.27's "pin inference to big cores" (RvcDefaultPin); with a benchmark config the config's core assignment prevails
            // Decided only once per engine (CpuPin has already started when retrying after a mid-load failure, so the policy cannot change)
            val pin = pinPlan?.takeIf { fixed == null && it.first == pinBig }?.second
                ?: RvcDefaultPin.plan(schedPr3, fixed != null, pinBig, android.os.Process.myUid() == 2000,
                    NeonVocoder.available()) { CpuPin.legacyBigCores(affinity.layout) }.also { if (fixed == null) pinPlan = pinBig to it }
            pinCores = emptyList()
            if (pin.pinned && affinity.configure(CpuPolicy.FAST, cores = pin.cores)) {
                pinCores = pin.cores
                L.i("pin big cores (no benchmark config): feature/synthesis threads and their helpers -> cpu ${pin.cores.joinToString(",")}")
            } else if (pin.pinned) {
                pinPlan = pinBig to RvcDefaultPin.Plan(emptyList(), "setting the affinity is not available")
                L.w("pin big cores (no benchmark config): setting affinity unavailable, falling back to system scheduling: ${affinity.report()}")
                check(affinity.configure(CpuPolicy.SYSTEM, inspectSystem = tracksHintPools())) { "scheduling policy not available: ${affinity.report()}" }
            } else {
                if (fixed == null && !schedPr3) L.i("pin big cores: skipped (${pin.reason}), system scheduling")
                check(affinity.configure(fixed?.placement ?: CpuPolicy.SYSTEM, inspectSystem = fixed != null || tracksHintPools())) { "scheduling policy not available: ${affinity.report()}" }
            }
            // Start both inference executors from this unrestricted control thread, before creating any pool.
            featExec.submit {}.get(); synExec.submit {}.get()
        }
        quick = null
        effThreads()
        fun need(n: String): Any = open(n) ?: throw IllegalStateException("Missing model $n, import it first")
        fun load(label: String, n: String): OrtSession {
            onLog("loading $label …")
            val f = need(n); val t = System.nanoTime()
            val feature = n == ModelStore.HUBERT || n == ModelStore.RMVPE || n == ModelStore.FCPE
            val th = if (feature) effF else effS
            val create = { when (f) {
                is File -> OrtLoad.create(env, f) { sessionOptions(th, feature) }
                else -> OrtLoad.create(env, f.toString()) { sessionOptions(th, feature) }
            } }
            val sess = try {
                if (feature) affinity.featurePool(th, create) else affinity.synthPool(th, create)
            } catch (e: Exception) {
                if (f !is File || !OrtLoad.corrupt(e)) throw e
                val quarantined = f.renameTo(File(f.path + ".bad"))
                L.w("live model file damaged: ${f.name}, set aside as .bad=$quarantined")
                throw IllegalStateException(OrtLoad.corruptMsg(n), e)
            }
            val mb = when (f) { is File -> f.length(); else -> 0L } shr 20
            L.i("live loaded $n ${mb}MB took ${(System.nanoTime() - t) / 1_000_000}ms inputs=${sess.inputInfo.map { (k, v) -> k + (v.info as? TensorInfo)?.shape?.contentToString() }}")
            return sess
        }
        L.i("live config: T=$T LEN=$LEN BLOCK=${BLOCK * 10}ms XF=${XF * 1000 / SR}ms WIN=${WIN48 * 1000 / SR}ms featThreads=$effF synThreads=$effS gate=${gateDb}dB tier=$tier ortStopIdleSpin=$adaptiveCpu")
        if (fixed != null) {
            netG = load("chosen synthesizer", fixed.model)
        }
        fun phFor(s: OrtSession) = java.util.Random(11).let { r -> FloatArray(T * embOf(s)) { r.nextFloat() - 0.5f } }
        val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
        val key = if (fixed == null) pickKey() else ""
        var resident: String? = fixed?.model
        val cached = if (force || fixed != null) null else cachedPick(key)?.takeIf { pick ->
            try {
                netG = load("streaming synthesizer", pick.name)
                val samples = synExec.measure { runNetG(phFor(netG!!), pi, pf).size }
                check(samples == (pick.blockMs / 10 + XF_FR) * UPP) { "cached block length ${pick.blockMs} ms, actual output $samples samples" }
                resident = pick.name
                true
            } catch (e: Throwable) {
                runCatching { netG?.closeOwned() }; netG = null
                if (e is java.util.concurrent.CancellationException || e is InterruptedException || (e !is Exception && e !is LinkageError)) throw e
                L.w("live the cached synthesizer failed its trial run, choosing again: ${pick.name} ${e.message}")
                false
            }
        }
        var measuredDim: Int? = null
        var featMs = 0L
        fun prepareFeatures(dim: Int) {
            if (measuredDim == dim) return
            measuredDim = dim
            val previousDim = emb
            emb = dim
            val v1 = dim == 256 && !hubWant
            // Switch feature weights only after previous work has drained. Cross-version voices reload at a block boundary.
            val current = hubert
            if (current != null && ((current.outputNames == setOf("feat9") && !v1) ||
                    (v1 && previousDim != dim) || (hubertNpu && previousDim != dim))) {
                current.closeOwned()
                hubert = null; hubertNpu = false; benchFeatMs = 0L
            }
            var reusedFeatures = hubert != null && previousDim == dim
            if (hubert == null && v1) hubert = openV1Head()
            if (hubert == null || (dim == 256 && "feat9" !in hubert!!.outputNames)) {
                hubert?.closeOwned(); hubert = null; reusedFeatures = false
                hubert = load("HuBERT", ModelStore.HUBERT)
            }
            checkHubert()
            // Pitch algorithm changed (and this choice has not been tried yet): only replace the pitch session, re-benchmark features (alpha.27)
            // Both the loading thread and a pitch hot switch replace f0: let a switch on its way finish first
            quiesceF0Swap().let { if (it > 0) L.i("live load: waited ${it}ms for a pitch hot switch to finish") }
            if (f0 != null && f0Tried != f0Want) { L.i("live pitch algorithm → ${if (f0Want == 1) "FCPE" else "RMVPE"}, reloading the pitch model"); runCatching { f0?.s?.closeOwned() }; f0 = null; benchFeatMs = 0 }
            val featWarm = reusedFeatures && f0 != null && benchFeatMs > 0 && !force
            if (f0 == null) { f0Tried = f0Want; f0 = openF0(f0Want) { l, n -> load(l, n) } }
            onLog("warming up the feature model …")
            // Warm up + benchmark the feature models (on a voice switch the feature models are untouched, reuse the last result, saving over half a second)
            if (featWarm) {
                featMs = benchFeatMs
                // Even when reusing the benchmark, run it once: after a long time without inference (especially after entering a game), mmap'd weight pages may be reclaimed and big cores downclocked,
                // the first block can be several times slower (measured hubert 219 + rmvpe 362 ms, dropping 1 block and swallowing about half a second of the first sentence). Warm it up here first
                val w = featExec.measure { warmFeat(2) }
                L.i("live feature models already in memory, reusing the benchmark ${featMs}ms (warm-up $w)")
            }
            else runCatching { featExec.measure {
                val r = java.util.Random(7)
                val z = FloatArray(16320) { (r.nextFloat() - 0.5f) * 0.1f }
                runHubert(z); runF0(z)
                var th = 0L; var tr = 0L
                // The saved graph already passed a real output check. Its selection needs no new feature average.
                val runs = if (cached != null && !hubWant) 1 else 3
                repeat(runs) {
                    val a = System.nanoTime(); runHubert(z); val b = System.nanoTime(); runF0(z); val c = System.nanoTime()
                    th += b - a; tr += c - b
                }
                val t = System.nanoTime(); decimator.process(FloatArray(WIN48)); val td = System.nanoTime() - t
                val divisor = runs * 1_000_000L
                featMs = th / divisor + tr / divisor + td / 1_000_000
                benchFeatMs = featMs
                hubMs = th / divisor; f0Ms = tr / divisor
                if (pitchBeside) { listen(z); val s = System.nanoTime(); repeat(2) { listen(z) }; featMs = (System.nanoTime() - s) / 2_000_000 + td / 1_000_000; benchFeatMs = featMs }
                lastFeatT = System.nanoTime()
                L.i("live benchmark hubert=${th / divisor}ms rmvpe=${tr / divisor}ms$f0Tag extraction=${td / 1_000_000}ms feature total≈${featMs}ms repeats=$runs")
            } }.onFailure { L.e("live feature warm-up failed", it); if (fixed != null) throw it }
        }
        // Streaming synthesizer: benchmark every version available and use the fastest
        // For each candidate: measure synthesis time + read out its block length; among those where "features and synthesis are both within 80% of the block length" pick the lowest latency, and if none qualifies pick the most comfortable one
        fun bench(vp: VocPath, phone: FloatArray, frames: Int, runs: Int = 3, screened: Long? = null): Long? = try {
            synExec.measure {
                fun infer(times: LongArray?) {
                    val y = runSplit(vp, phone, pi, pf, rec = false, ms = times)
                    check(y.size == frames * UPP) { "${vp.kind} output length differs from the full graph" }
                }
                infer(null)
                screened ?: run {
                    val times = LongArray(2)
                    repeat(runs) { infer(times) }
                    val ms = ((times[0] + times[1]) / runs).coerceAtLeast(1)
                    L.i("live vocoder benchmark: ${vp.kind} first half ${times[0] / runs}ms + vocoder ${times[1] / runs}ms = ${ms}ms (${vp.desc})")
                    ms
                }
            }
        } catch (t: Throwable) {
            if (t is java.util.concurrent.CancellationException || t is InterruptedException || (t !is Exception && t !is LinkageError)) throw t
            if (vp.kind != "GPU") vocTrialFailed = true   // a GPU that can't do it doesn't put the comparison of the others in doubt
            L.e("live vocoder ${vp.kind} trial run failed", t); null
        }
        fun costOf(t: LongArray) = rvcTogetherCost(t[0], t[1], BLOCK * 10, t[2] == 1L)
        /** Times of listening and speaking for one block while both AI stages work, the median by [rvcTogetherCost], with pauses in between as in real use (a resting GPU lowers its clock). ORT when [vp] is null */
        fun together(vp: VocPath?, phone: FloatArray, pi: LongArray, pf: FloatArray): LongArray? = runCatching {
            val z = FloatArray(16320) { (Math.random().toFloat() - 0.5f) * 0.1f }; val inTurn = serial && vp?.kind != "GPU"
            fun ms(work: () -> Unit): Long { val t = System.nanoTime(); work(); return (System.nanoTime() - t) / 1_000_000 }
            List(6) {
                Thread.sleep(120)
                val a = featExec.submit(java.util.concurrent.Callable { ms { listen(z) } }); if (inTurn) awaitNativeWork { a.get() }
                val s = synExec.measure { ms { if (vp == null) runOrt(netG!!, phone, pi, pf) else runSplit(vp, phone, pi, pf, rec = false) } }
                longArrayOf(awaitNativeWork { a.get() }, s, if (inTurn) 1 else 0)
            }.drop(1).sortedBy { costOf(it) }[2]
        }.onFailure { L.e("live benchmark of both stages at once failed ${vp?.kind ?: "ORT"}", it) }.getOrNull()
        var chosen: RvcGraphScreen? = fixed?.let { RvcGraphScreen(it.model, -1, it.blockMs) } ?: cached
        if (chosen != null) {
            if (fixed == null) L.i("live using the first benchmark result: ${chosen!!.name} (whole graph ${chosen!!.ortMs}ms/block, block length ${chosen!!.blockMs}ms)")
        } else {
            val cands = ArrayList<RvcGraphScreen>()
            var badFile = false
            val files = NETG_FILES.filter { open(it) != null }
            val joint = adaptiveCpu && tier == 0 && vocoder in listOf(0, 2) && files.size > 1 && NeonVocoder.fp16Supported()
            val gpu = mayGpu && tier == 0 && files.size > 1
            val screenedHops = mutableSetOf<Int>()
            for (n in files) {
                netG?.closeOwned(); netG = null; resident = null
                val s = try { load("benchmark $n", n) } catch (t: Throwable) {
                    if (t is java.util.concurrent.CancellationException || t is InterruptedException) throw t
                    L.e("live loading $n failed", t)
                    // The file exists but cannot be read (protobuf parse failure, wrong format): most likely a corrupt voice file or an unsupported imported file
                    if (t is ai.onnxruntime.OrtException) badFile = true
                    continue
                }
                netG = s
                val ph = phFor(s)
                runCatching { synExec.measure {
                    val len = runNetG(ph, pi, pf).size / UPP
                    val t = System.nanoTime(); repeat(3) { runNetG(ph, pi, pf) }
                    RvcGraphScreen(n, ((System.nanoTime() - t) / 3_000_000).coerceAtLeast(1L), (len - XF_FR) * 10)
                } }.onSuccess { c ->
                    resident = n
                    if (measuredDim == null) prepareFeatures(embOf(s))
                    // Screen one viable NEON path per native graph duration before selecting the graph.
                    // With the GPU it decides the block length in the same way, or a slow CPU would keep the delay long
                    val neon = if ((joint || gpu) && c.blockMs in listOf(300, 500) && c.blockMs !in screenedHops) {
                        onLog("verifying $n ${if (gpu) "GPU" else "NEON"} …")
                        try {
                            (if (gpu) buildGpu(open(n), s, ph, pi, pf) else buildVoc(open(n), s))?.use { bench(it, ph, c.blockMs / 10 + XF_FR, runs = 2) }
                        } catch (t: Throwable) {
                            if (t is java.util.concurrent.CancellationException || t is InterruptedException || (t !is Exception && t !is LinkageError)) throw t
                            L.e("live ${if (gpu) "GPU" else "NEON"} pre-screen failed $n", t); null
                        }
                    } else null
                    if (neon != null) screenedHops += c.blockMs
                    cands += c.copy(neonMs = neon)
                    L.i("live benchmark $n ORT=${c.ortMs}ms ${if (gpu) "GPU" else "NEON"}=${neon ?: "-"}ms block length ${c.blockMs}ms")
                }.onFailure {
                    s.closeOwned(); netG = null
                    if (it is java.util.concurrent.CancellationException || it is InterruptedException) throw it
                    L.e("live benchmark $n failed", it)
                }
            }
            // Manual tier: select only among the matching block lengths, fall back to all if none
            val pool = when (tier) {
                1, 3, 4, 5 -> cands.filter { it.blockMs <= 300 }   // blockMs is in milliseconds (mistakenly written as frames since alpha33, so the standard tier never matched)
                2 -> cands.filter { it.blockMs > 300 }
                else -> cands
            }.ifEmpty { if (tier != 0) L.w("live this voice has no ${if (tier == 2) "power-saving" else "standard"} tier model, switching to auto"); cands }
            chosen = RvcGraphScreen.choose(pool, featMs, serial && vocoder != 4, tier == 0, vocoder == 2 || vocoder == 4)
                ?: throw IllegalStateException(if (badFile) "The voice file is damaged or has the wrong format. Delete this voice and import it again" else "Missing streaming synthesizer model, import a voice for live use")
        }
        // after-211: this voice-changing session already downshifted successfully (reload after changing parameters / reload), the auto tier uses the downshifted block length directly instead of trying again from the original tier
        val session = sessionTier
        val resume = session != null && session.applies(chosen?.name, tier, fixed != null, force, open(session.to) != null)
        if (resume && session != null) {
            L.i("RVC_TIER_RESUME from=${session.from} to=${session.to} toMs=${session.toBlockMs} reason=session-downshift-kept" +
                " (this voice-changing session already downshifted successfully; after reload ${session.toBlockMs}ms is reused directly instead of starting again from ${chosen?.blockMs}ms; cleared after voice changing stops)")
            chosen = RvcGraphScreen(session.to, -1, session.toBlockMs)
        }
        resumedTier = resume
        val pick = chosen!!
        val sameSession = resident == pick.name
        if (!sameSession) {
            netG?.closeOwned(); netG = null
            netG = load("streaming synthesizer", pick.name)
        }
        curName = pick.name
        prepareFeatures(embOf(netG!!))
        index = null   // round7 N2: release the old index (about 30 MB) before reading the new one, to avoid having both on the heap at once
        index = loadIndex(emb)
        index?.let { L.i("live retrieval index: ${it.ntotal} entries × ${it.d} dims, ${it.nlist} clusters, ratio $indexRate") }
        L.i("live feature dimension $emb (${if (emb == 256) "RVC v1" else "RVC v2"})${if (compatOf(netG!!) != null) " compatibility mode" else ""}")
        hubNpuNote = ""
        // mtknpu5: the first time, the NPU versions of HuBERT / pitch have to be made and compiled on the phone (measured about 12.5 s on a 9400+, about 36 s on a 9500); no sound meanwhile, so the status line says so
        if (hubWant) onLog("准备 NPU 特征模型（首次约 10–40 秒）…")
        if (!hubWant && mtkHub != null) { runCatching { mtkHub?.close() }; mtkHub = null }
        if (!hubWant) dropParkedNpu()
        // mtknpu8: on Dimensity the first compilation of the pitch runs alongside that of HuBERT (each writes its own cache; with a cache precompile returns at once)
        val rmPre = if (hubWant && !hubertNpu && f0?.kind == 0 && mtkOk && mtkRm == null)
            (open(ModelStore.RMVPE) as? File)?.let { rf -> Thread({
                runCatching {
                    val mels = mtkHubSamples().map { Rmvpe.padMel(Mel.logMel(it)) }
                    MtkRmvpe.precompile(rf, mels[0].second)
                }.onFailure { L.w("Dimensity NPU pitch: compiling ahead failed (${it.message}), trying again later the normal way") }
            }, "live-rmvpe-pre").also { it.start() } } else null
        if (hubWant && !hubertNpu) runCatching { featMs = tryNpuHubert(featMs) }.onFailure { L.e("live NPU HuBERT failed, staying on CPU", it) }
        rmPre?.let { th -> runCatching { th.join(90_000) }; if (th.isAlive) L.w("Dimensity NPU pitch: compiling ahead not finished after 90 s, going on the normal way") }
        // alpha.7: on Dimensity "HuBERT / pitch on NPU" also puts the convolution part of RMVPE on the NPU (the GRU stays on the CPU)
        if (!hubWant && mtkRm != null) { runCatching { mtkRm?.close() }; mtkRm = null }
        // mtknpu5: the same on Snapdragon (same switch): the convolution part goes to QNN HTP, the GRU tail stays on the CPU
        if (hubWant && f0?.kind == 0 && (mtkOk || qnnDir() != null))
            runCatching { featMs = tryMtkRmvpe(featMs) }.onFailure { L.e("live NPU pitch failed, staying on the CPU", it) }
        LEN = if (sameSession && fixed == null) pick.blockMs / 10 + XF_FR
              else synExec.measure { runNetG(phFor(netG!!), pi, pf).size / UPP }
        CUT = cutFor(tier, LEN)
        updateTierNote()
        if (fixed != null && fixed.blockMs != BLOCK * 10) throw RvcBlockMismatch(BLOCK * 10)
        if (tier in 3..5 && CUT == 0) L.w("live the ${300 - cutFor(tier, 35) * 10} ms tier needs the standard (0.3 s) synthesizer; block length now ${(LEN - XF_FR) * 10} ms, running at that")
        // Vocoder: ORT first-half graph + native NEON fp16 / Snapdragon NPU running dec (stay on the ORT whole graph on failure or if not worthwhile)
        onLog("checking the vocoder …")
        var synMs = pick.ortMs
        var vocNote = ""
        voc?.close(); voc = null
        val ph0 = phFor(netG!!)
        val screenedOrt = fixed == null && cached == null && pick.ortMs > 0 && pick.blockMs == (LEN - XF_FR) * 10
        val ortMs = when {
            screenedOrt -> pick.ortMs
            (fixed == null && vocoder == 1 && !resume) || fixed?.backend == "NEON" -> -1L
            else -> runCatching { synExec.measure {
                fun infer() = compatOf(netG!!)?.let { runCompat(netG!!, it, ph0, pi, pf) } ?: runOrt(netG!!, ph0, pi, pf)
                if (fixed != null) infer()  // Calibration retains its own warm-up and three timed trials.
                val t = System.nanoTime(); repeat(3) { infer() }; (System.nanoTime() - t) / 3_000_000
            } }.onFailure { if (fixed != null) throw it }.getOrDefault(-1L)
        }
        if (fixed != null || ortMs > 0) synMs = ortMs
        val cands = ArrayList<Pair<VocPath, Long>>()
        vocTrialFailed = false
        gpuNo = ""
        if (mayGpu) runCatching { buildGpu(open(pick.name), netG!!, ph0, pi, pf) }.onFailure { gpuNo = "error"; L.e("live GPU vocoder: preparation failed", it) }.getOrNull()
            ?.let { vp -> bench(vp, ph0, LEN)?.let { cands += vp to it } ?: run { gpuNo = "error"; vp.close() } }
        if (vocoder == 0 || vocoder == 2 || vocoder == 4 && cands.isEmpty()) runCatching { buildVoc(open(pick.name), netG!!) }.onFailure { L.e("live NEON vocoder: preparation failed", it) }.getOrNull()
            ?.let { vp -> bench(vp, ph0, LEN, screened = pick.neonMs.takeIf { vocoder == 0 && !tryGpu || vocoder == 2 })?.let { cands += vp to it } ?: vp.close() }
        if (vocoder == 0 || vocoder == 3) runCatching { buildNpu(open(pick.name), netG!!, ph0, pi, pf) }.onFailure { vocTrialFailed = true; npuFail.set("error"); L.e("live NPU vocoder: preparation failed", it) }.getOrNull()
            ?.let { vp -> bench(vp, ph0, LEN)?.let { cands += vp to it } ?: vp.close().also { npuFail.set("bench") } }
        if (ortMs >= 0) L.i("live vocoder benchmark: ORT full graph ${ortMs}ms")
        // rt-overload: NPU validation SNR landed in the grey zone (15-20 dB) and did not pass -> try NEON fp16 first (use it if measured fast enough), only if it cannot keep up use the ORT int8 whole graph
        val grey = if (fixed == null && (vocoder == 0 || vocoder == 3) && cands.none { it.first.kind == "NPU" })
            npuGrey.get()?.takeIf { RvcNpuGrey.grey(it) } else null
        var greyPick: VocPath? = null
        if (grey != null) {
            var neon = cands.firstOrNull { it.first.kind == "NEON" }
            if (neon == null) runCatching { buildVoc(open(pick.name), netG!!) }.onFailure { L.e("live NEON vocoder: preparation failed (fallback for the NPU gray zone)", it) }.getOrNull()
                ?.let { vp -> bench(vp, ph0, LEN)?.let { ms -> neon = vp to ms; cands += vp to ms } ?: vp.close() }
            val choice = RvcNpuGrey.choose(grey, neon?.second, featMs, BLOCK * 10, serial)
            L.w("RVC_NPU_GREY snr=${"%.1f".format(grey)} neonMs=${neon?.second ?: "-"} featMs=$featMs blockMs=${BLOCK * 10} serial=$serial choice=$choice" +
                " (NPU vocoder check in the ${RvcNpuGrey.LOW_DB.toInt()}–${RvcNpuGrey.HIGH_DB.toInt()} dB gray zone, failed: ${if (choice == RvcNpuGrey.Choice.NEON) "using NEON fp16" else "NEON can't keep up, going on as before, quality may drop"})")
            if (choice == RvcNpuGrey.Choice.NEON) greyPick = neon?.first
        }
        // Set to NPU, but the NPU vocoder of this Dimensity chip can't be used at all (trial run or building the model failed; not: it failed the comparison) → NEON first,
        // the ORT full graph only if NEON can't be built or isn't faster (before, nothing but ORT was tried with the setting on NPU)
        val failReason = if (fixed == null && grey == null && cands.none { it.first.kind == "NPU" } && npuVocFailed()) npuFail.get() else null
        vocFailMark = if (failReason != null) NPU_VOC_FAIL_NOTE else ""
        if (failReason != null) {
            var neon = cands.firstOrNull { it.first.kind == "NEON" }
            if (neon == null) runCatching { buildVoc(open(pick.name), netG!!) }.onFailure { L.e("live NEON vocoder: preparation failed (fallback for the unusable NPU vocoder)", it) }.getOrNull()
                ?.let { vp -> bench(vp, ph0, LEN)?.let { ms -> neon = vp to ms; cands += vp to ms } ?: vp.close() }
            val choice = NpuVocFallback.choose(neon?.second, ortMs)
            L.w("RVC_NPU_FALLBACK reason=$failReason neonMs=${neon?.second ?: "-"} ortMs=$ortMs blockMs=${BLOCK * 10} choice=$choice" +
                " (NPU vocoder not usable, NEON tried first: ${if (choice == NpuVocFallback.Choice.NEON) "using NEON fp16" else "it couldn't be built or isn't faster than the ORT full graph, using that"})")
            if (choice == NpuVocFallback.Choice.NEON) greyPick = neon?.first
        }
        val forced = cands.firstOrNull { it.first === greyPick } ?: cands.firstOrNull { (vocoder == 2 && it.first.kind == "NEON") || (vocoder == 3 && it.first.kind == "NPU") || (vocoder == 4 && it.first.kind == "GPU" && rvcGpuKeepsUp(it.second, BLOCK * 10)) }
        // Speed test: in use both AI stages run at the same time, and an engine beside the CPU (GPU, NPU) slows the listening stage less
        val both = if (!tryGpu || cands.isEmpty()) null else (listOf<VocPath?>(null) + cands.map { it.first }).associateWith { vp -> together(vp, ph0, pi, pf) }
            .also { m -> L.i("live both stages at the same time: " + m.entries.joinToString { (vp, c) -> "${vp?.kind ?: "ORT"} ${c?.joinToString("+") ?: "-"}" }) }
        val cost = { vp: VocPath?, alone: Long -> both?.let { it[vp]?.let(::costOf) ?: (Long.MAX_VALUE / 100) } ?: alone }
        val spare = cands.filter { it.first.kind != "NEON" }.takeIf { off and NO_CPU_FLAG != 0 && it.isNotEmpty() }   // without the CPU as long as something else works
        val best = forced ?: (spare ?: cands).minByOrNull { cost(it.first, it.second) }?.takeIf { spare != null || ortMs < 0 || cost(it.first, it.second) * 100 < cost(null, ortMs) * 95 }
        for ((vp, _) in cands) if (vp !== best?.first) vp.close()
        if (best?.first?.kind != "GPU" && cands.any { it.first.kind == "GPU" }) gpuNo = "slow"
        if (vocoder == 4 && best?.first?.kind != "GPU") L.w("live GPU chosen but not used: $gpuNo (GPU ${cands.firstOrNull { it.first.kind == "GPU" }?.second ?: "-"}ms, block ${BLOCK * 10}ms, whole graph on the CPU ${ortMs}ms)")
        var timed = both?.get(best?.first)
        // Both on the CPU: whether the pitch is better off beside or after the analysis depends on the number of fast cores
        if (tryGpu && !hubertNpu && profile == null && compatOf(netG!!) == null) {
            val after = together(best?.first, ph0, pi, pf); pitchBeside = true; val side = together(best?.first, ph0, pi, pf)
            pitchBeside = after != null && side != null && costOf(side) * 100 < costOf(after) * 95
            timed = if (pitchBeside) side else after
            L.i("live pitch and features: one after the other ${after?.joinToString("+")}, at the same time ${side?.joinToString("+")} → ${if (pitchBeside) "same time" else "one after the other"}")
        }
        // The lighter pitch method in the same way, for phones that are too slow with RMVPE
        var light: LongArray? = null; val heavy = f0
        if (tryGpu && heavy?.kind == 0 && !hubOnNpu && profile == null && compatOf(netG!!) == null && open(ModelStore.FCPE) != null) {
            runCatching { f0 = openF0(1) { l, n -> load(l, n) }; if (f0?.kind == 1) light = together(best?.first, ph0, pi, pf) }.onFailure { L.w("live FCPE not measured: ${it.message}") }
            if (f0 !== heavy) { val used = f0; f0 = heavy; runCatching { used?.s?.closeOwned() } }
            L.i("live with FCPE instead of RMVPE: ${light?.joinToString("+") ?: "not measured"}")
        }
        if (best != null) {
            voc = best.first; synMs = best.second; vocNote = " · ${best.first.kind} vocoder"
            cpuSerial = serial
            if (best.first.kind == "GPU" && profile == null) { serial = false; baseSerial = false }   // the stages no longer fight over the CPU
            if (grey != null) vocNote += greyNote(grey, best.first.kind)
            L.i("live vocoder: using ${best.first.kind}${if (failReason != null && best.first === greyPick) " (fallback for the unusable NPU vocoder)" else if (greyPick != null && best.first === greyPick) " (fallback for the NPU gray zone)" else if (forced != null) " (chosen in the settings)" else " (${best.second}ms, ORT full graph ${ortMs}ms)"}")
        } else if (vocoder != 1) {
            if (grey != null) vocNote = " · ORT full graph" + greyNote(grey, "ORT")
            L.i("live vocoder: using the ORT full graph (${ortMs}ms)${if (cands.isNotEmpty()) ", the split paths are not faster" else ""}")
        }
        // The downshift carried over by a session is not the benchmark-selected tier, so do not write the tier-selection cache (the next start still follows the benchmark result)
        if (fixed == null && !resume && !tryGpu) runCatching {
            val f = pickCache ?: return@runCatching
            val old = pickRows().filter { it[0] != key }
            val ms = ortMs.takeIf { it > 0 } ?: pick.ortMs
            writeAtomic(f.absoluteFile) { tmp ->
                val timing = "$ms|${best?.first?.kind ?: "ORT"}"
                tmp.writeText((listOf(listOf(key, pick.name, timing, "$LEN")) + old).take(16).flatten().joinToString("\n"))
            }
        }.onFailure { L.w("live tier-selection cache not saved: ${it.message}") }
        // mtknpu8: automatic tier + features (HuBERT / pitch) and vocoder both on the NPU with enough headroom → use Pro 0.25s right away (the standard synthesizer moves 5 frames less per step).
        // If it can't keep up, the existing logic (UNCROP) goes back to Standard 0.3s; valid for this run, decided anew at the next start
        autoCut = false
        val npuFeat = hubOnNpu
        if (tier == 0 && fixed == null && !resume && LEN == 35 && CUT == 0 && compatOf(netG!!) == null && npuFeat && voc?.kind == "NPU" &&
            RvcAutoCut.fits(featMs, synMs, serial)) {
            CUT = 5; autoCut = true
            L.i("live automatic tier: features ${featMs}ms + synthesis ${synMs}ms both on the NPU with enough headroom, using Pro 0.25s (goes back to 0.3s if it can't keep up)")
        }
        firstSpeechBenchMs = if (featMs > 0 && synMs > 0) featMs + synMs else 0L
        val tier = if (BLOCK <= 25) "Pro" else if (BLOCK <= 30) "Standard" else "Battery saver"
        benchSummary = (if (compatOf(netG!!) != null) "Compat · " else "") + "$tier: ${BLOCK * 10} ms steps · features ${featMs}ms · synthesis ${synMs}ms · estimated load ${"%.0f".format((if (serial) synMs + featMs else maxOf(synMs, featMs)) * 100.0 / (BLOCK * 10))}%${if (serial) " · serial" else ""}${if (f0?.kind == 1) " · pitch FCPE" else ""}$vocNote$vocFailMark" +
            (if (hubNpuNote.isEmpty()) "" else " · $hubNpuNote") + (if (resume) " · still in the lower tier" else "")
        L.i("live selected ${pick.name} → $benchSummary")
        // phone15: third-stage fail = a split path (NPU/NEON) exists but the trial run errored out rather than being "slower" (e.g. QNN 6031/6033, NPU in use or context not released).
        // The performance test uses this to avoid pinning "ORT whole graph" as the user setting (that is how it got pinned to ORT on 11-28 21:42, and the NPU vocoder was never used afterwards)
        benchCfg = "${best?.first?.kind ?: "ORT"};${if (hubOnNpu) 1 else 0}" + (if (best == null && vocTrialFailed) ";fail" else "") + (if (pitchBeside) ";beside" else "") +
            if (!tryGpu) "" else (timed ?: longArrayOf(featMs, synMs, if (serial) 1 else 0)).let { t ->
                SpeedReport.tail(t[0], t[1], BLOCK * 10, t[2] == 1L, (both?.mapNotNull { (vp, x) -> x?.let { (vp?.kind ?: "ORT") to it[1] } } ?: listOf("ORT" to ortMs)).filter { it.second > 0 }, light) }
        if ((if (serial) synMs + featMs else maxOf(synMs, featMs)) > BLOCK * 10) L.w("live even the fastest tier on this device is over budget, audio will break up")
        if (fixed != null) {
            check(fixed.model == curName && fixed.blockMs == BLOCK * 10 && fixed.backend == (voc?.kind ?: "ORT")) {
                "candidate not available: ${fixed.model}/${fixed.blockMs}/${fixed.backend}, actual $curName/${BLOCK * 10}/${voc?.kind ?: "ORT"}"
            }
            check(affinity.verified()) { "affinity not verified: ${affinity.report()}" }
            check(featMs > 0 && synMs >= 0)
            quick = RvcQuick(featMs, synMs.coerceAtLeast(1))
        }
        L.i("RVC_CONFIG model=$curName backend=${voc?.kind ?: "ORT"} blockMs=${BLOCK * 10} featThreads=$effF synThreads=$effS serial=$serial fusedNeon=${voc?.decoderPool?.fusedLayout ?: false} affinity=${affinity.report()}")
        onConfig?.invoke(BLOCK * 10)
        loadComplete = true
        if (CpuPin.qualcomm || fixed == null) {
            val path = if (!CpuPin.qualcomm) "" else when {
                fixed != null -> "path=profile "
                cached != null -> "path=pick-cache "
                else -> "path=screen "
            }
            L.i("RVC_STARTUP ${path}pickCache=${cached != null} resident=$sameSession reusedOrtTrial=$screenedOrt loadMs=${(System.nanoTime() - loadStart) / 1_000_000}")
        }
        onLog("model ready")
    }

    // ---- Auto downshift: >=3 dropped blocks/underruns within 10 s -> hot switch to the power-saving tier (this run only, the benchmark cache is not written)
    private val trouble = RvcPressureWindow()
    @Volatile private var shifting = false
    @Volatile private var shiftWorker: Thread? = null
    @Volatile private var startT = 0L
    @Volatile private var noB50Logged = false
    @Volatile private var temporaryTier = false
    private class TierGraph(val session: OrtSession, val split: VocPath?, val name: String, val frames: Int, val hints: HintPools) {
        fun close() { runCatching { split?.close() }; runCatching { session.closeOwned() } }
    }
    private data class StandardGraph(val name: String, val frames: Int)
    @Volatile private var originalStandard: StandardGraph? = null
    // Only the synthesis executor transfers the retained graph. Native teardown runs off the audio path.
    private var heldStandard: TierGraph? = null
    private var tierCleanup = java.util.concurrent.CompletableFuture.completedFuture<Void>(null)
    private fun discardStandard() {
        val old = heldStandard ?: return
        heldStandard = null
        tierCleanup = tierCleanup.thenRunAsync { old.close() }
    }
    private val tierTrial = RvcTierTrial(SR)
    /** after-211: statistics of the original tier being over budget / underruns ([RvcTierOverload]), snapshot [trialEvidence] taken when the trial starts */
    private val tierOverload = RvcTierOverload()
    @Volatile private var trialEvidence: RvcTierOverload.Snapshot? = null
    /** after-211: record that this voice-changing session already downshifted successfully (kept by the injection service across engine rebuilds, cleared when voice changing stops); on load the auto tier uses it to take the downshifted block length directly */
    @Volatile internal var sessionTier: RvcSessionTier? = null
    /** Callback on a downshift keep (trial KEEP, or insufficient evidence but the original tier is continuously over budget), handed to the injection service to record */
    internal var onTierKept: ((RvcSessionTier) -> Unit)? = null
    /** The current synthesizer is the downshifted block length reused directly per [sessionTier] */
    @Volatile private var resumedTier = false
    private fun rememberKept() {
        val from = originalStandard?.name ?: return
        val to = curName ?: return
        val st = RvcSessionTier(from, to, BLOCK * 10)
        sessionTier = st
        runCatching { onTierKept?.invoke(st) }.onFailure { L.e("live downshift record callback failed", it) }
    }
    private class TierBoundary(val samples: Int) {
        val captureReady = java.util.concurrent.CompletableFuture<Void>()
    }
    @Volatile private var tierBoundary: TierBoundary? = null
    private var offlineMode = false

    /** Called when a block is dropped or the shell output underruns */
    fun noteTrouble(src: String) {
        if (running && ("underrun" in src || "dropped" in src)) tierOverload.trouble(System.nanoTime() / 1_000_000L)
        considerRecovery(src, sustained = false)
    }

    /** The sound keeps breaking up and there is nothing lighter this engine can switch to by itself. The app is told ([perf]) and offers something */
    @Volatile private var tooSlow = false
    @Volatile private var largerHeldLogNs = 0L
    private fun considerRecovery(src: String, sustained: Boolean, inputOverload: Boolean = false) {
        if (!running || shifting || replay != null || offlineMode) return
        val protectStandard = inputOverload && adaptiveCpu
        val next = nextRvcTier(tier, CUT > 0, BLOCK * 10, protectStandard)
        val now = System.nanoTime()
        if (profile == null && (next == RvcTierStep.NONE || noB50Logged)) {
            if (!tooSlow && now - startT >= 5_000_000_000L && (sustained || synchronized(trouble) { trouble.repeated(now) })) { tooSlow = true; L.w("live too slow for this phone: $src, no lighter setting left (tier=$tier, ${BLOCK * 10} ms)") }
            return
        }
        // Capture debt can trigger a wider graph from auto or from an uncropped 250 ms tier as well.
        // Compare against actual 300 ms completions at this voice before paying to load another graph.
        val compareWide = profile == null && adaptiveCpu && io is BufferedIo &&
            next == RvcTierStep.LARGER_MODEL && BLOCK * 10 == 300
        val before = if (compareWide) {
            val rate = tierTrial.reference(now) ?: return
            // 2.1.4-alpha.1: Dimensity tries a longer block only under sustained overload (a few underruns from a burst of stutter do not count), at most one record per 10 s
            if (CpuPin.mediaTek && !tierOverload.canTryLarger(now / 1_000_000L, BLOCK * 10, inputOverload)) {
                if (now - largerHeldLogNs >= 10_000_000_000L) {
                    largerHeldLogNs = now
                    L.i("live longer block deferred: overload not sustained ($src)${tierOverload.snapshot(now / 1_000_000L, BLOCK * 10).line()}")
                }
                return
            }
            rate
        } else null
        synchronized(trouble) {
            // A multi-block measurement of growing capture debt already excludes a one-off cold-start stall.
            if (!running || shifting || (!protectStandard && now - startT < 5_000_000_000L)) return
            if (!sustained && !trouble.repeated(now)) return
            trouble.clear()
            if (profile == null) shifting = true
        }
        val reason = if (sustained) src else "at least three dropped blocks or output underruns within 10 s (last: $src)"
        when {
            profile != null -> profileFault(reason)
            next == RvcTierStep.UNCROP -> upBlock(reason)
            else -> changeTier(reason, before)
        }
    }

    /** A short-step tier (0.25 / 0.2 / 0.15 s) cannot keep up: reset CUT to zero on the synthesis thread, return to the standard 0.3s (valid for this run) */
    private fun upBlock(src: String) {
        L.w("live short-step tier (${BLOCK * 10} ms): $src → falling back to standard 0.3s")
        synExec.execute {
            try {
                if (!running) return@execute
                CUT = 0
                resetRuntimeSchedule()
                benchSummary = "Standard (automatic, Pro couldn't keep up): ${BLOCK * 10} ms steps$vocFailMark"
                L.i("live fell back to the standard tier, step ${BLOCK * 10}ms (valid for this run)")
                health.reset(); startT = System.nanoTime()
                onConfig?.invoke(BLOCK * 10)
            } finally { shifting = false }
        }
    }

    /** The synthesizer currently in use (canonical name) */
    @Volatile private var curName: String? = null

    /** Reason prepareLargerGraph returned null (for logs; before rt-overload it was always written as "no usable larger block length", mixed up with "keep NPU vocoder") */
    @Volatile private var largerMiss = ""

    private fun prepareLargerGraph(): TierGraph? {
        largerMiss = "no synthesizer with a longer block"
        var best: OrtSession? = null
        var prepared: VocPath? = null
        try {
            fun opts() = sessionOptions(effS)
            val ph = FloatArray(T * emb)
            val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
            var bestName = ""; var bestFile: Any? = null; var bestLen = Int.MAX_VALUE
            for (n in NETG_FILES) {
                if (!running) return null
                if (n == curName || n.endsWith("_compat.onnx")) continue
                val f = open(n) ?: continue
                val sess = runCatching {
                    affinity.synthPool(effS) {
                        if (f is File) OrtLoad.create(env, f, ::opts) else OrtLoad.create(env, f.toString(), ::opts)
                    }
                }.onFailure { L.e("live loading $n failed", it) }.getOrNull() ?: continue
                val len = runCatching {
                    check(embOf(sess) == emb)
                    val compatible = compatOf(sess)
                    (if (compatible == null) runOrt(sess, ph, pi, pf) else runCompat(sess, compatible, ph, pi, pf)).size / UPP
                }.onFailure { L.e("live downshift candidate $n background trial run failed", it) }.getOrDefault(-1)
                if (len > LEN && len < bestLen) {
                    best?.closeOwned()
                    best = sess; bestLen = len; bestName = n; bestFile = f
                } else sess.closeOwned()
            }
            val newSynth = best ?: return null
            if (running && voc != null) {
                // rt-overload: when the current vocoder is NPU, first prepare an NPU vocoder for the larger-block synthesizer (a QNN graph has a fixed shape per block length, so switching tiers needs another graph,
                // first compile takes about 5-9 s, later read from cache). Before, only NEON was prepared here and then compared with the NPU in use -> always "keep NPU",
                // while the log said "this voice has no usable larger block length" (7 times in a Xiaomi 14 log); b50 + NPU (load 27-31%) was never considered a candidate
                if (voc?.kind == "NPU" && (vocoder == 0 || vocoder == 3)) {
                    prepared = runCatching { buildNpu(bestFile, newSynth, ph, pi, pf) }
                        .onFailure { L.e("live tier change: preparing the NPU vocoder for the longer block failed", it) }.getOrNull()
                    if (prepared == null) L.w("live tier change: NPU vocoder for the ${(bestLen - XF_FR) * 10}ms block not available, trying NEON")
                    else L.i("live tier change: NPU vocoder for the ${(bestLen - XF_FR) * 10}ms block ready (the old tier kept playing)")
                }
                if (voc?.kind == "GPU") prepared = runCatching { buildGpu(bestFile, newSynth, ph, pi, pf) }.onFailure { L.e("live tier change: preparing the GPU vocoder for the longer block failed", it) }.getOrNull()
                if (prepared == null) prepared = runCatching { buildVoc(bestFile, newSynth) }
                    .onFailure { L.e("live preparing the vocoder after the tier change failed, using the ORT full graph", it) }.getOrNull()
                prepared?.let { v ->
                    if (runCatching { check(runSplit(v, ph, pi, pf, rec = false).size == bestLen * UPP) }.isFailure) {
                        v.close(); prepared = null
                        L.w("live vocoder trial run failed after stepping down, using the ORT full graph that was already checked")
                    }
                }
            }
            // A larger graph cannot retain the QNN vocoder. Verify the replacement has headroom
            // before giving up the working accelerator. CPU-only graph changes use the live tier trial.
            if (voc?.kind == "NPU" || voc?.kind == "GPU") {
                val nextBlockMs = (bestLen - XF_FR) * 10
                val currentBlockMs = BLOCK * 10
                val currentSynMs = lastSynMs
                val split = prepared
                val compatible = compatOf(newSynth)
                fun infer() = when {
                    split != null -> runSplit(split, ph, pi, pf, rec = false)
                    compatible != null -> runCompat(newSynth, compatible, ph, pi, pf)
                    else -> runOrt(newSynth, ph, pi, pf)
                }
                infer()
                val start = System.nanoTime()
                repeat(2) { infer() }
                val ms = (System.nanoTime() - start) / 2_000_000.0
                // alpha.8: if the features can't keep up (NPU HuBERT fell back to the CPU, throttling), longer blocks run them less often, so switch as soon as the candidate's synthesis has headroom,
                // instead of comparing only the synthesis time (12-13, Xiaomi MT6991: with features of 300–1100 ms per 300 ms block the NPU was kept because of synthesis 109 vs 228 ms, and the backlog grew to seconds)
                val featOver = lastFeatMs >= currentBlockMs * 0.8
                if (currentSynMs <= 0 || ms > nextBlockMs * 0.6 || (!featOver && ms * currentBlockMs >= currentSynMs * nextBlockMs.toDouble())) {
                    L.w("live keeping the ${voc?.kind} vocoder: now ${currentSynMs}ms/${currentBlockMs}ms, candidate (${split?.kind ?: "ORT full graph"}) ${"%.0f".format(ms)}ms/${nextBlockMs}ms")
                    largerMiss = "the candidate with ${nextBlockMs}ms blocks (${split?.kind ?: "ORT full graph"}) is no better than the current ${voc?.kind}"
                    return null
                }
                L.i("live tier switch candidate: block length ${nextBlockMs}ms ${split?.kind ?: "ORT whole graph"} synthesis ${"%.0f".format(ms)}ms (load ${"%.0f".format(ms * 100 / nextBlockMs)}%), current ${currentSynMs}ms/${currentBlockMs}ms" +
                    if (featOver) "; features ${lastFeatMs}ms can't keep up, switching to a longer block" else "")
            }
            return TierGraph(newSynth, prepared, bestName, bestLen, snapshotHintPools(newSynth, prepared)).also {
                best = null; prepared = null
            }
        } finally { runCatching { prepared?.close() }; runCatching { best?.closeOwned() } }
    }

    private fun changeTier(src: String, before: RvcTierTrial.Rate? = null, restore: Boolean = false) {
        L.w("live $src → " + if (restore) "switching back to the kept original tier" else "looking for a tier with a larger block length")
        val boundary = if (restore) TierBoundary((checkNotNull(originalStandard).frames - XF_FR) * UPP) else null
        val worker = Thread({
            val started = System.nanoTime()
            var prepared: TierGraph? = null
            var retired: TierGraph? = null
            try {
                fun commit() {
                    if (!running) return
                    val next = checkNotNull(if (restore) heldStandard else prepared)
                    val old = TierGraph(checkNotNull(netG), voc, checkNotNull(curName), LEN, hintPools)
                    if (before != null) {
                        check(heldStandard == null)
                        heldStandard = old; originalStandard = StandardGraph(old.name, old.frames)
                        tierTrial.begin(before)
                        val evidence = tierOverload.snapshot(System.nanoTime() / 1_000_000L, BLOCK * 10)
                        trialEvidence = evidence
                        L.i("RVC_TIER_TRIAL action=TRY tier=$tier fromMs=${BLOCK * 10} toMs=${(next.frames - XF_FR) * 10} standardAudioMsPerSecond=${before.audioMsPerSecond} ${evidence.line()}")
                    } else retired = old
                    netG = next.session; voc = next.split; LEN = next.frames; curName = next.name
                    if (restore) heldStandard = null else prepared = null
                    temporaryTier = !restore
                    bindHintPools(next.hints)
                    resetRuntimeSchedule()
                    benchSummary = (if (restore) "Standard (back again)" else "Battery saver (automatic)") + ": ${BLOCK * 10} ms steps" +
                        (voc?.let { " · ${it.kind} vocoder" } ?: "") + vocFailMark
                    if (restore) L.i("RVC_TIER_TRIAL action=RESTORED model=$curName blockMs=${BLOCK * 10} backend=${voc?.kind ?: "ORT"} source=resident requestToCommitMs=${(System.nanoTime() - started) / 1_000_000}")
                    else L.i("live automatically downshifted to $curName, step ${BLOCK * 10}ms (valid for this run, the next start still follows the benchmark result)")
                    runCatching { onConfig?.invoke(BLOCK * 10) }.onFailure { L.e("live downshift notification failed", it) }
                }
                if (boundary != null) {
                    // All old features enqueue their synthesis before this marker. New features can run while old synthesis finishes.
                    val committed = boundary.captureReady.thenRunAsync({}, featExec).thenRunAsync(::commit, synExec)
                    synchronized(trouble) {
                        if (running) tierBoundary = boundary else boundary.captureReady.complete(null)
                    }
                    committed.join()
                } else {
                    prepared = prepareLargerGraph()
                    if (prepared == null) {
                        if (running) { noB50Logged = true; L.w("live larger block length unavailable ($largerMiss), keeping the current tier for this run") }
                        return@Thread
                    }
                    synExec.measure { commit() }
                }
            } catch (t: Throwable) { L.e("live automatic downshift failed", t) }
            finally {
                if (boundary != null) tierBoundary = null
                retired?.close(); prepared?.close()
                runCatching { phLocal.get()?.second?.close() }; phLocal.remove()
                shifting = false
            }
        }, "live-downshift")
        synchronized(trouble) {
            if (!running) { shifting = false; return }
            shiftWorker = worker
            worker.start()
        }
    }

    fun start() {
        if (running) return
        if (pump != null) awaitStoppedWork()
        mv2?.takeIf { it.loaded }?.let { m ->
            val o = checkNotNull(io) { "no audio interface" }
            running = true; startT = System.nanoTime()
            m.start(o, { gateDb }, { semis })
            return
        }
        if (temporaryTier) load({})
        originalStandard = null; tierTrial.reset(); trialEvidence = null; tierOverload.clear()
        // A prepared graph may have waited idle before this start. Verify its workers on the control thread.
        netG?.let { hintPools = snapshotHintPools(it, voc) }
        resetRuntimeSchedule()
        running = true
        health.reset(); noB50Logged = false; speechGate.reset(); phAcc = 0f; lastLagMs = 0
        awaitingSpeechAfterQuiet = true
        startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }; tooSlow = false
        // Last run a short-step tier could not keep up and fell back to standard: restore it on restart
        val cut = if (autoCut && LEN == 35) 5 else cutFor(tier, LEN)
        if (cut > 0 && CUT == 0 && netG != null) { CUT = cut; L.i("live short-step tier: restoring step ${BLOCK * 10}ms"); onConfig?.invoke(BLOCK * 10) }
        lastFcpeEnd = 0L; streamFcpe.reset()
        history.clear(); gtIn.reset(); fresh = 0; sinceSub = 0; pulledTotal = 0; dnFresh = true; tgIn.reset(); tgOut.reset(); prevTail = null; fenv.reset(); fenvLatMs = 0; synchronized(stFenv) { stFenv.clear() }; dropped = 0; gated = 0; blkSeq = 0; synchronized(this) { wWork.clear(); wFeat.clear(); wSyn.clear(); wLag.clear(); stFeat.clear(); stSyn.clear(); stLag.clear(); stPre.clear(); stDec.clear(); nBlocks = 0; nOver = 0
            stQueue.clear(); stWait.clear(); stLagIn.clear(); stCapDrops = 0; stCapMs = 0; capDrops = 0; capDroppedSamples = 0
            stSilMs = 0; silenceTrimmedSamples = 0; admitDrops = 0; wAdm.clear(); twDrop0 = 0; twGated0 = 0 }
        runStartNs = System.nanoTime()
        // alpha.31: log in one line the scheduling actually in effect this time (so a feedback log shows at a glance which path was taken)
        L.i("RVC_SCHED scheduling=${RvcSched.pathLabel(adaptiveCpu)}${if (profile != null && !schedPr3) " (benchmark config present)" else ""} backlog=${RvcBacklog.label(backlogMode)} " +
            "ADPF=${RvcAdpf.label(adpfTight)} pinning=${if (pinCores.isNotEmpty()) "big cores cpu${pinCores.joinToString(",")}" else if (profile != null) "benchmark config ${profile?.placement}" else "system scheduling"} " +
            "NPU-to-NEON=${if (npuGreyNeon) "on" else "off"} block=${BLOCK * 10}ms threads=$effF/$effS${if (serial) " serial" else ""} " +
            "platform=${if (CpuPin.mediaTek) "Dimensity" else "non-Dimensity"} in-flight limit=${if (adaptiveCpu) "3 (queue for a slot)" else "2-3 (drop the block when full, alpha.27)"}")
        spk.reset(); focus?.reset()
        synExec.execute { outGain = 1f; hint.start(affinity.stageTids, activeHintHelpers(), RvcAdpf.targetNs(BLOCK * 10, adpfTight), RvcAdpf.label(adpfTight)) }
        // NPU HuBERT / pitch had stepped back in the last session → try once more (before the warm-up, so that the warm-up already uses the NPU)
        featExec.execute { runCatching { retryParkedNpu() }.onFailure { L.e("live: trying the slow NPU again failed", it) } }
        // Starting again after a pause (no new load): before the first block arrives, run a warm-up pass on the feature thread, in parallel with recording the first block
        if (hubert != null && f0 != null && System.nanoTime() - lastFeatT > 10_000_000_000L) featExec.execute {
            if (running) runCatching { L.i("live warming up the feature model before start (idle ${(System.nanoTime() - lastFeatT) / 1_000_000_000}s): ${warmFeat(1)}") }
        }
        L.i("live start, semis=$semis inputBackpressure=${if (io is BufferedIo) "source-fifo" else "caller-paced"}" +
            if (spk.active) ", voiceprint gate pass threshold=${"%.2f".format(spk.threshold)} block threshold=${"%.2f".format(spk.blockThreshold)}" else "")
        pump = Thread({
            try { boost(); pumpLoop() }
            catch (_: InterruptedException) { /* stop interrupts an idle reader */ }
            catch (e: Exception) { L.e("live audio pump", e); profileFault("audio pump failed: ${e.message}"); running = false }
            finally { synchronized(trouble) { tierBoundary?.captureReady?.complete(null) } }
        }, "live-pump").apply { start() }
    }

    private data class ReplaySample(
        val lag: Long, val feat: Long, val syn: Long, val inputWait: Long, val synthWait: Long,
        val resample: Long, val hubertAndIndex: Long, val rmvpe: Long, val emit: Long, val pre: Long, val dec: Long
    )
    private val replaySamples = ArrayList<ReplaySample>()
    @Volatile private var replay: RvcReplayClock? = null
    @Volatile private var replayError: String? = null

    private fun profileFault(reason: String) {
        if (profile == null) return
        measuredStartRejected = true
        if (replay != null) { replayError = reason; return }
        if (running && health.firstFailure()) {
            L.w("RVC_PROFILE_FALLBACK reason=$reason")
            onProfileFailure?.invoke(reason)
        }
    }

    /** Replay precisely the same speech through the live pump, bounded in-flight stages and overlap/add. */
    fun replayTrial(cancelled: () -> Boolean = { false }): RvcReplay =
        replaySpeech(BenchmarkSpeech.read48k(), 2, "bench-speech-6sx2", cancelled = cancelled)

    internal fun replaySpeech(speech: ShortArray, repetitions: Int, label: String,
                              produced: ((ShortArray) -> Unit)? = null, mixed: ((ShortArray) -> Unit)? = null,
                              cancelled: () -> Boolean = { false }): RvcReplay {
        val cfg = checkNotNull(profile)
        check(!running && quickTrial().featMs > 0)
        // An asynchronous focus filter retains input. Feed a bounded tail to flush the final speech block.
        val clock = RvcReplayClock(speech, BLOCK_S, if (focus?.enabled == true) SR else 0, repetitions, mixed,
            startupHoldMs = if (adaptiveCpu && !measuredStartRejected) cfg.startupHoldMs ?: 0 else 0)
        val old = io
        check(!cancelled()) { "benchmark cancelled" }
        io = object : BufferedIo {
            override fun pull(max: Int) = clock.pull(max)
            override fun push(pcm: ShortArray) { clock.push(pcm); produced?.invoke(pcm) }
            override fun queuedInputSamples() = clock.queuedInputSamples()
            override fun overwrittenInputSamples() = clock.inputLostSamples
            override fun silencePaceCredit(blockSamples: Int) = clock.silencePaceCredit(blockSamples)
        }
        replaySamples.clear(); replayError = null; replay = clock
        try {
            start()
            val deadline = clock.readyNs(clock.blocks.toLong()) + 10_000_000_000L
            while (clock.writes < clock.blocks || blockOrder.pending != 0) {
                check(!cancelled() && running) { "benchmark cancelled" }
                clock.queuedInputSamples()
                check(clock.inputLostSamples == 0L) { "the replay input ring overwrote ${clock.inputLostSamples} samples" }
                replayError?.let { error(it) }
                check(System.nanoTime() < deadline) { "timed out draining the end of the replay" }
                Thread.sleep(10)
            }
            stop(); awaitStoppedWork()
            replayError?.let { error(it) }
            check(affinity.verified() && cfg.backend == (voc?.kind ?: "ORT")) { "the backend or scheduling changed during the replay" }
            val minInferences = if (mixed != null) 1 else 4
            check(clock.writes == clock.blocks && clock.signal && replaySamples.size >= minInferences) { "the speech replay gave too few valid inference outputs" }
            fun p(f: (ReplaySample) -> Long, quantile: Double = .95) = RvcReplayClock.percentile(replaySamples.map(f), quantile)
            val elapsed = clock.elapsedMs().coerceAtLeast(1)
            val lost = dropped.toInt() + ((clock.clippedFrames + BLOCK_S - 1) / BLOCK_S).toInt()
            val actual = clock.blocks - lost
            val detail = "speech=$label model=${cfg.model} backend=${cfg.backend} blockMs=${cfg.blockMs} featThreads=$effF synThreads=$effS serial=$serial" +
                " fusedNeon=${voc?.decoderPool?.fusedLayout ?: false}" +
                " placement=${cfg.placement} inferred=${replaySamples.size} gated=$gated primeMs=${cfg.blockMs + 80} clippedSamples=${clock.clippedFrames}" +
                " startupPadSamples=${clock.startupPadSamples} rebufferPadSamples=${clock.rebufferPadSamples} playoutReadSamples=${clock.readSamples}" +
                " featP50Ms=${p({it.feat}, .5)} featP95Ms=${p({it.feat})} synP50Ms=${p({it.syn}, .5)} synP95Ms=${p({it.syn})}" +
                " inputWaitP95Ms=${p({it.inputWait})} synthWaitP95Ms=${p({it.synthWait})} resampleP95Ms=${p({it.resample})}" +
                " hubertIndexP95Ms=${p({it.hubertAndIndex})} rmvpeP95Ms=${p({it.rmvpe})} emitP95Ms=${p({it.emit})}" +
                " preP95Ms=${p({it.pre})} decP95Ms=${p({it.dec})} affinity=${affinity.report()}"
            val result = RvcReplay(clock.blocks, actual.coerceAtLeast(0), elapsed, p({it.lag}, .5), p({it.lag}),
                clock.queueP95Ms(), lost, clock.underruns, detail, outputSpanMs = clock.outputSpanMs(),
                pendingAtMixerP95Ms = clock.pendingAtMixerP95Ms())
            val startup = if (adaptiveCpu && result.continuous(cfg.blockMs) && replaySamples.size >= clock.blocks / 2)
                clock.compareStartup() else null
            if (startup != null) L.i("RVC_PRIME_REPLAY model=${cfg.model} blockMs=${cfg.blockMs} backend=${cfg.backend} " +
                "validationBlocks=${startup.validationBlocks} holdMs=${startup.holdMs} legacyStartMs=${startup.legacy.startMs} " +
                "trialStartMs=${startup.trial.startMs} legacyUnderruns=${startup.legacy.underruns} trialUnderruns=${startup.trial.underruns} " +
                "trialLowWaterMs=${startup.trial.lowWaterTicks * 10} passed=${startup.passed}")
            L.i("RVC_REPLAY blocks=${clock.blocks} outputBlocks=$actual elapsedMs=$elapsed lagP50Ms=${result.lagP50Ms} lagP95Ms=${result.lagP95Ms}" +
                " outputSpanMs=${result.outputSpanMs} queueP95Ms=${result.queueP95Ms} pendingAtMixerP95Ms=${result.pendingAtMixerP95Ms} drops=$lost underruns=${clock.underruns} $detail")
            return if (startup == null) result else result.copy(startupExperiment = startup.report(),
                acceptedStartupHoldMs = startup.holdMs.takeIf { startup.passed })
        } finally {
            stop(); if (pump != null) awaitStoppedWork()
            if (mixed != null) L.i("RVC_LISTEN residualSamples=${clock.finishListening()}")
            io = old; replay = null
        }
    }

    /**
     * Convert a whole segment offline (recorded-playback mode): feed block by block, wait for the previous block to finish before feeding the next, no dropped blocks.
     * [pcm48] 48 kHz mono; returns the result at the same sample rate. [load] must be called first. Blocking call.
     */
    fun offline(pcm48: ShortArray, progress: (Float) -> Unit): ShortArray {
        // Voiceprint voice (MeanVC2): another engine, uses the offline path of MeanVc2Live (it used to end up in the RVC branch and report "no streaming synthesizer model")
        mv2?.takeIf { it.loaded && mv2Voice }?.let { m -> check(!running) { "can't convert a recording while inference is running" }; return m.offline(pcm48, semis, progress, bweOffline) }
        val tail = SR                                     // append 1 s of silence at the end to flush the blocks out of the pipeline
        val total = pcm48.size + tail
        val out = java.io.ByteArrayOutputStream(total * 2)
        var pos = 0
        val inputConsumed = java.util.concurrent.CountDownLatch(1)
        val old = io
        offlineMode = true
        io = object : Io {
            override fun pull(max: Int): ShortArray {
                if (pos >= total) { inputConsumed.countDown(); return ShortArray(0) }
                while (blockOrder.pending > 0 && running) Thread.sleep(3)
                val n = minOf(BLOCK_S, total - pos)
                val a = ShortArray(n) { i -> val j = pos + i; if (j < pcm48.size) pcm48[j] else 0 }
                pos += n; progress(pos.toFloat() / total)
                return a
            }
            override fun push(pcm: ShortArray) {
                synchronized(out) { for (v in pcm) { out.write(v.toInt() and 0xff); out.write((v.toInt() shr 8) and 0xff) } }
            }
        }
        try {
            start()
            while (!inputConsumed.await(100, java.util.concurrent.TimeUnit.MILLISECONDS))
                check(running && pump?.isAlive == true) { "recording input interrupted" }
            // The pump has requested more input after submitting every complete source block.
            featExec.submit {}.get()
            synExec.submit {}.get()
        } finally { stop(); awaitStoppedWork(); offlineMode = false; io = old }
        val b = synchronized(out) { out.toByteArray() }
        val y = ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() }
        // Streaming has about one block of delay: remove the leading delay part so the length aligns with the input
        val lead = minOf(maxOf(0, y.size - pcm48.size), XF)
        return y.copyOfRange(minOf(lead, y.size), minOf(y.size, lead + pcm48.size))
    }

    /** Whether the inference pipeline is running (hot-switching a voice requires it to be running) */
    val isRunning get() = running

    /**
     * Hot-switch the voice during voice changing (2.1.1-alpha.10). Before, changing the voice meant stopping inference and reloading; the output buffer drained during the stop (underrun, pops),
     * and a new voice using the NPU for the first time also waited 4-9 s for compilation before producing sound. Now:
     * 1. The old synthesizer keeps producing sound while this thread loads the new synthesizer (a benchmark cache hit is used as is; on a miss the current file name/block length is reused, no full benchmark during voice changing) and does one trial run;
     * 2. Swapped in atomically at a block boundary: the feature thread first switches the feature dimension/retrieval index, then the synthesizer is swapped on the synthesis thread, so the order of blocks before and after stays intact;
     *    The new voice's first block and the old voice's tail still go through the 50 ms crossfade. It first produces sound with the ORT whole graph, with the [onLive] callback;
     * 3. In the background the NEON / NPU vocoder is prepared per the settings (including the first compile) and swapped in on the synthesis thread when ready; if [stale] is true (switched again / stopped) it gives up.
     * Returns null = swapped in; "" = superseded by a newer switch, nothing to do; anything else = the reason a hot switch is impossible, the caller falls back to "stop and reload".
     */
    fun hotSwap(onLog: (String) -> Unit, onLive: () -> Unit, stale: () -> Boolean): String? {
        // P3: voiceprint → voiceprint only changes the target voiceprint (setTarget in the inference thread, fed again to avoid a dropout); RVC ↔ voiceprint are different engines and need a cold start
        val m = mv2
        if (m != null || mv2Voice) {
            if (m == null || !m.loaded) return "switching from RVC to a MeanVC2 voiceprint voice needs the other engine, stopping to reload"
            val f = open0(MeanVc2Stream.SHELL_EMB) as? File ?: return "switching from a MeanVC2 voiceprint voice to RVC needs the other engine, stopping to reload"
            if (!running) return "Voice changing isn't running"
            if (stale()) return ""
            onLog("switching the voiceprint voice …")
            val t0 = System.nanoTime()
            m.swap(f)
            L.i("live hot switch: voiceprint voice switched in ${(System.nanoTime() - t0) / 1_000_000}ms")
            onLive()
            return null
        }
        if (!running || netG == null || hubert == null || f0 == null) return "Voice changing isn't running"
        val deadline = System.nanoTime() + 8_000_000_000L
        while (true) {
            if (stale() || !running) return ""
            val reserved = synchronized(trouble) { if (shifting) false else { shifting = true; true } }
            if (reserved) break
            if (System.nanoTime() >= deadline) return "timed out waiting for the automatic tier change"
            Thread.sleep(50)
        }
        try { return hotSwap0(onLog, onLive, stale) } finally { shifting = false }
    }

    private fun hotSwap0(onLog: (String) -> Unit, onLive: () -> Unit, stale: () -> Boolean): String? {
        val t0 = System.nanoTime()
        fun ms(t: Long) = (System.nanoTime() - t) / 1_000_000
        fun opts() = sessionOptions(effS)
        val key = pickKey()
        val previousVoiceStandard = originalStandard
        // When a benchmark config exists (sidefx fix): reuse the current config's synthesizer slot, block length, threads and backend, without looking up the per-voice selection cache
        val fixed = profile
        val savedPick = if (fixed != null) null else cachedPick(key)
        var name = fixed?.model?.takeIf { open(it) != null } ?: savedPick?.name
        if (fixed != null && name == null) return "the new voice doesn't have the synthesizer ${fixed.model} of the benchmark settings"
        val cached = savedPick != null
        if (name == null) name = (previousVoiceStandard?.name ?: curName)?.takeIf { open(it) != null }
            ?: NETG_FILES.firstOrNull { !it.endsWith("_compat.onnx") && open(it) != null } ?: NETG_FILES.firstOrNull { open(it) != null }
        val pick = name ?: return "Missing streaming synthesizer model"
        onLog("loading the synthesizer …")
        val f = open(pick) ?: return "Missing model $pick"
        val tl = System.nanoTime()
        val ns = try { affinity.synthPool(effS) { if (f is File) OrtLoad.create(env, f, ::opts) else OrtLoad.create(env, f.toString(), ::opts) } }
                 catch (t: Throwable) { L.e("live hot switch: loading $pick failed", t); return "loading $pick failed" }
        var owned = false   // once ns is handed to the pipeline, the pipeline is responsible for closing it
        var newHub: OrtSession? = null
        var newMtkHub: MtkHubert.Hub? = null
        var oldHub: OrtSession? = null
        try {
            L.i("live hot switch: loaded $pick ${((f as? File)?.length() ?: 0L) shr 20}MB took ${ms(tl)}ms (${if (fixed != null) "reusing the current benchmark config ${fixed.label()}" else if (cached) "benchmark cache" else "no benchmark cache, reusing the file for the current block length"})")
            val ne = embOf(ns)
            val wanted = if (ne == 256) "feat9" else "feat"
            if (ne != emb && ne == 256 && !hubWant) newHub = openV1Head()
            // mtknpu7: when a voice change crosses v1/v2 and the NPU HuBERT of the new dimension was already made, switch to it on the spot (loads from the cache in < 1 s); otherwise use the CPU for now
            // and make it at the next start (a hot switch across dimensions used to stay on the CPU until voice changing was restarted; 12-13, measured on an 8 Gen3: features 45 → 120 ms)
            var newHubNpu = false
            if (ne != emb && hubWant) {
                val hf = open(ModelStore.HUBERT) as? File
                if (hf != null && mtkOk) {
                    if (MtkHubert.ready(hf, ne)) newMtkHub = runCatching { MtkHubert.open(hf, ne, mtkHubSamples()) { error("no check during a hot switch") } }
                        .onFailure { L.e("live hot switch: changing the Dimensity NPU HuBERT dimension failed, using the CPU", it) }.getOrNull()
                    L.i("live hot switch: feature dimension $emb → $ne, Dimensity NPU HuBERT ${if (newMtkHub != null) "switched (${newMtkHub?.desc})" else "not compiled for this dimension yet, using the CPU for now; it is compiled the next time voice changing starts"}")
                } else if (hf != null) {
                    val dir = runCatching { qnnDir() }.getOrNull()
                    if (dir != null && QnnHubStatic.ready(hf, ne) && QnnVocoder.init(dir)) {
                        newHub = runCatching { QnnHubStatic.open(env, dir, hf, ne, mtkHubSamples()) { error("no check during a hot switch") }?.session }
                            .onFailure { L.e("live hot switch: changing the Snapdragon NPU HuBERT dimension failed, using the CPU", it) }.getOrNull()
                        newHubNpu = newHub != null
                    }
                    L.i("live hot switch: feature dimension $emb → $ne, Snapdragon NPU HuBERT ${if (newHubNpu) "switched (from the cache)" else "not generated for this dimension yet, using the CPU for now; it is generated the next time voice changing starts"}")
                }
            }
            if (newHub == null && ne != emb && (hubertNpu || wanted !in hubert!!.outputNames)) {
                val source = open(ModelStore.HUBERT) ?: return "Missing HuBERT base model"
                newHub = affinity.featurePool(effF) {
                    if (source is File) OrtLoad.create(env, source) { sessionOptions(effF, true) }
                    else OrtLoad.create(env, source.toString()) { sessionOptions(effF, true) }
                }
                if (wanted !in newHub.outputNames) return "The base model has no $wanted output"
                val test = runHubert(FloatArray(WIN48 / 3), s = newHub, dimension = ne).first
                if (test.size != T * ne || !test.all(Float::isFinite)) return "trial run of the second HuBERT failed"
            }
            if (ne == 256 && wanted !in (newHub ?: hubert!!).outputNames) return "RVC v1 voices need the newer base model"
            val ph = FloatArray(T * ne) { (Math.random().toFloat() - 0.5f) }
            val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
            val cp = compatOf(ns)
            // Trial run: get the block length and warm up the weight pages along the way (the first block won't be slow due to a cold start)
            val tr = System.nanoTime()
            val nl = runCatching { (if (cp != null) runCompat(ns, cp, ph, pi, pf) else runOrt(ns, ph, pi, pf)).size / UPP }
                .onFailure { L.e("live hot switch: trial run of $pick failed", it) }.getOrDefault(-1)
            val ortMs1 = ms(tr)
            if (nl <= XF_FR) return "trial run of the new synthesizer failed"
            if (previousVoiceStandard != null && nl != previousVoiceStandard.frames) return "the new voice needs a reload for the manual Standard tier"
            if (fixed != null && nl != LEN) return "the new voice's block length differs from the benchmark settings"
            val ix = loadIndex(ne)
            if (stale()) { L.i("live hot switch: superseded by a newer switch, not switching to $pick"); return "" }
            // The live capture clock keeps advancing while shadow benchmarks compete with actual speech.
            val liveBackend = if (adaptiveCpu) RvcGraphScreen.liveBackend(vocoder, savedPick, (nl - XF_FR) * 10) else null
            val wantVoc = vocoder != 1 && liveBackend != "ORT" && cp == null && f is File
            fun bench(vp: VocPath): Long? = runCatching {
                val runs = if (liveBackend == null) 3 else 1
                if (liveBackend == null) runSplit(vp, ph, pi, pf, rec = false)
                val m = LongArray(2)
                repeat(runs) { runSplit(vp, ph, pi, pf, rec = false, ms = m) }
                L.i("live vocoder trial run: ${vp.kind} first half ${m[0] / runs}ms + vocoder ${m[1] / runs}ms, runs=$runs")
                (m[0] + m[1]) / runs
            }.onFailure { L.e("live vocoder ${vp.kind} trial run failed", it) }.getOrNull()
            // rt-overload: when set to NPU (or the Dimensity cache picked NPU), first prepare the NPU vocoder for the new voice in the background; the old voice keeps producing sound during preparation,
            // and once ready the synthesizer and the NPU vocoder are swapped in together, no longer going through the ORT int8 whole graph first (the rough 1-36 s transition before).
            // Wait at most HOT_PREBUILD_WAIT_MS (the UI switch timeout is 60 s); on timeout it first produces sound with ORT as before and swaps in once ready. The NPU grey-zone fallback to NEON is also done here
            val gpu = vocoder == 4 || liveBackend == "GPU"
            val npuFirst = wantVoc && (gpu || vocoder == 3 || (vocoder == 0 && liveBackend == "NPU"))
            val prep = if (npuFirst) java.util.concurrent.CompletableFuture<HotVoc>().also { fut ->
                Thread({
                    // mtknpu8: background preparation (the first QNN compilation can take 17 s) runs at background priority so that it doesn't compete with the old voice for the big cores (12-09: synthesis 511 ms and dropped blocks when switching voices)
                    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                    fut.complete(runCatching { if (gpu) prepareHotGpu(f, ns, ph, pi, pf, ::bench) else prepareHotNpu(f, ns, ph, pi, pf, nl, ::bench) }
                        .onFailure { L.e("live hot switch: preparing the NPU vocoder in the background failed", it) }.getOrDefault(HotVoc(null, 0, null)))
                }, "live-hot-voc").start()
            } else null
            var early: HotVoc? = null
            if (prep != null) {
                onLog(if (gpu) "preparing the new voice's GPU vocoder …" else "preparing the new voice's NPU vocoder …")
                val tp = System.nanoTime()
                val until = tp + HOT_PREBUILD_WAIT_MS * 1_000_000L
                while (!prep.isDone && !stale() && System.nanoTime() < until) runCatching { prep.get(200, java.util.concurrent.TimeUnit.MILLISECONDS) }
                if (stale()) {
                    prep.thenAccept { it.vp?.close() }
                    L.i("live hot switch: a newer switch or a stop came while the NPU vocoder was being prepared, not switching to $pick"); return ""
                }
                if (prep.isDone) {
                    val got = prep.get()
                    early = got
                    val gv = got.vp
                    if (gv == null) L.i("live hot switch: NPU vocoder of the new voice not available (${ms(tp)}ms), starting with the ORT full graph as before")
                    else L.i("live hot switch: ${gv.kind} vocoder of the new voice prepared in the background (${ms(tp)}ms, the old voice kept playing)")
                } else L.w("live hot switch: NPU vocoder not ready within ${HOT_PREBUILD_WAIT_MS}ms, starting with the ORT full graph and switching over once it is ready")
            }
            val earlyVoc = early?.vp
            // Swap in: the feature thread first switches the dimension/index (later blocks extract features at the new dimension), then queue onto the synthesis thread (after the synthesis of earlier blocks)
            val st = java.util.concurrent.atomic.AtomicInteger(0)   // 0 waiting 1 swapped 2 caller gave up waiting
            val done = java.util.concurrent.CountDownLatch(1)
            var oldS: OrtSession? = null; var oldV: VocPath? = null
            val ortHints = snapshotHintPools(ns, earlyVoc, newHub ?: hubert)
            featExec.execute {
                if (newHub != null) { oldHub = hubert; hubert = newHub; hubertNpu = newHubNpu; benchFeatMs = 0 }
                if (newMtkHub != null) {
                    // NPU HuBERT given up for this run because it was slow: not swapped in for the new dimension either
                    if (hubSlow.off) { val om = mtkHub; mtkHub = null; runCatching { om?.close() }; runCatching { newMtkHub.close() } }
                    else { val om = mtkHub; mtkHub = newMtkHub; hubNpuFails.set(0); runCatching { om?.close() } }
                    dropParkedNpu(rm = false)
                }
                if (ne != emb && hubWant) hubNpuNote = if (newHubNpu || newMtkHub != null) "HuBERT NPU (${if (ne == 256) "v1" else "v2"})" else "HuBERT NPU: CPU for now with the new dimension"
                emb = ne; index = ix
                synExec.execute {
                    val os = netG; val ov = voc
                    netG = ns; voc = earlyVoc; curName = pick; noB50Logged = false
                    if (previousVoiceStandard != null) temporaryTier = false
                    resumedTier = false; trialEvidence = null
                    discardStandard(); originalStandard = null; tierTrial.reset()
                    resetRuntimeSchedule()
                    val blk0 = BLOCK
                    LEN = nl; CUT = if (autoCut && nl == 35) 5 else cutFor(tier, nl)
                    updateTierNote()
                    bindHintPools(ortHints)
                    health.reset(); startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }; tooSlow = false
                    if (BLOCK != blk0) onConfig?.invoke(BLOCK * 10)
                    if (st.compareAndSet(0, 1)) { oldS = os; oldV = ov } else {
                        runCatching { ov?.close() }; runCatching { os?.closeOwned() }; runCatching { oldHub?.closeOwned() }
                    }
                    done.countDown()
                }
            }
            owned = true
            if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS) && st.compareAndSet(0, 2)) {
                L.w("live hot switch: the pipeline didn't get round to the synthesizer switch in 10 s (it switches as soon as it does)")
                return null
            }
            awaitNativeWork { done.await() }
            runCatching { oldV?.close() }; runCatching { oldS?.closeOwned() }; runCatching { oldHub?.closeOwned() }
            if (index != null) L.i("live retrieval index: ${ix?.ntotal} entries × ${ix?.d} dims, ${ix?.nlist} clusters, ratio $indexRate")
            L.i("live feature dimension $emb (${if (emb == 256) "RVC v1" else "RVC v2"})${if (cp != null) " compatibility mode" else ""}")
            if (adaptiveCpu) L.i("RVC_HOT_BACKEND requested=$vocoder cached=${savedPick?.preparedBackend} selected=${if (wantVoc) liveBackend else "ORT"}")
            if (earlyVoc != null) {
                val e = checkNotNull(early)
                val note = " · ${earlyVoc.kind} vocoder" + (e.grey?.let { greyNote(it, earlyVoc.kind) } ?: "")
                benchSummary = hotSummary(e.ms, false, note)
                benchCfg = "${earlyVoc.kind};${if (hubOnNpu) 1 else 0}"
                L.i("live hot switch: now on $pick + ${earlyVoc.kind} vocoder (block ${BLOCK * 10}ms, no ORT in between), ${ms(t0)}ms from the start of the switch to sound; the old voice kept playing until then")
                onLive()
                return null
            }
            benchSummary = hotSummary(ortMs1, cp != null, early?.grey?.let { greyNote(it, "ORT") } ?: "") + if (wantVoc && early == null) " · preparing the vocoder" else ""
            benchCfg = "ORT;${if (hubertNpu) 1 else 0}"
            L.i("live hot switch: swapped in $pick (producing sound with the ORT whole graph, block length ${BLOCK * 10}ms), from the start of the switch to sound ${ms(t0)}ms, the old voice kept producing sound until the swap")
            onLive()
            if (!wantVoc) return null
            // Already prepared in the background (npuFirst) with the result "not available": the existing logic stays on the ORT full graph and doesn't try again.
            // Exception: if it failed because the Java heap was too small (old and new voice at the same time), the old voice is released by now, so try once more (12-13, iQOO Neo9 Pro, noise after a hot switch)
            val oomRetry = early?.oom == true && !stale()
            if (early != null && !oomRetry) return null
            if (oomRetry) {
                System.gc()
                L.i("live hot switch: old voice released (${NeonVocoder.heapLine()}), trying the new voice's NPU vocoder again; the ORT full graph plays meanwhile")
                onLog("trying the NPU vocoder again …")
            }
            // ---- Stage 2: prepare the NEON / NPU vocoder in the background (in parallel with inference; benchmarks run slow but equally slow on both sides)
            val tv = System.nanoTime()
            val ortMs = if (liveBackend == null && vocoder == 0 && !stale()) runCatching {
                runOrt(ns, ph, pi, pf); val t = System.nanoTime(); repeat(3) { runOrt(ns, ph, pi, pf) }; (System.nanoTime() - t) / 3_000_000
            }.getOrDefault(-1L) else ortMs1
            val cands = ArrayList<Pair<VocPath, Long>>()
            var grey: Double? = null
            var greyPick: VocPath? = null
            if (prep != null && !oomRetry) {
                // Background preparation that was not awaited before the timeout: wait for it to finish, then swap in as originally (ORT whole graph produces sound meanwhile)
                val r = awaitNativeWork { prep.get() }
                r.vp?.let { vp -> cands += vp to r.ms; if (r.grey != null) greyPick = vp }
                grey = r.grey
            } else {
                if ((vocoder == 0 || vocoder == 2) && (liveBackend == null || liveBackend == "NEON") && !stale()) runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON vocoder: preparation failed", it) }.getOrNull()
                    ?.let { vp -> bench(vp)?.let { cands += vp to it } ?: vp.close() }
                npuFail.set(null); vocFailMark = ""
                if ((vocoder == 0 || vocoder == 3) && (liveBackend == null || liveBackend == "NPU") && !stale()) runCatching { buildNpu(f, ns, ph, pi, pf) }.onFailure { npuFail.set("error"); L.e("live NPU vocoder: preparation failed", it) }.getOrNull()
                    ?.let { vp -> bench(vp)?.let { cands += vp to it } ?: vp.close() }
                // Set to NPU, but the Dimensity NPU vocoder itself can't be used → NEON first (as in load)
                if (cands.none { it.first.kind == "NPU" } && npuVocFailed() && !stale()) {
                    var neon = cands.firstOrNull { it.first.kind == "NEON" }
                    if (neon == null) runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON vocoder: preparation failed (fallback for the unusable NPU vocoder)", it) }.getOrNull()
                        ?.let { vp -> bench(vp)?.let { ms -> neon = vp to ms; cands += vp to ms } ?: vp.close() }
                    val choice = NpuVocFallback.choose(neon?.second, ortMs)
                    L.w("RVC_NPU_FALLBACK reason=${npuFail.get()} neonMs=${neon?.second ?: "-"} ortMs=$ortMs blockMs=${(nl - XF_FR) * 10} choice=$choice (hot switch)")
                    vocFailMark = NPU_VOC_FAIL_NOTE
                    if (choice == NpuVocFallback.Choice.NEON) greyPick = neon?.first
                }
                // Auto: NPU grey zone failed and NEON keeps up -> use NEON (rt-overload)
                if (vocoder == 0 && cands.none { it.first.kind == "NPU" }) npuGrey.get()?.takeIf { RvcNpuGrey.grey(it) }?.let { snr ->
                    grey = snr
                    val neon = cands.firstOrNull { it.first.kind == "NEON" }
                    val choice = RvcNpuGrey.choose(snr, neon?.second, lastFeatMs.takeIf { it > 0 } ?: benchFeatMs, (nl - XF_FR) * 10, serial)
                    L.w("RVC_NPU_GREY snr=${"%.1f".format(snr)} neonMs=${neon?.second ?: "-"} blockMs=${(nl - XF_FR) * 10} choice=$choice (hot switch)")
                    if (choice == RvcNpuGrey.Choice.NEON) greyPick = neon?.first
                }
            }
            val forced = cands.firstOrNull { it.first === greyPick } ?: cands.firstOrNull { it.first.kind == liveBackend || (vocoder == 2 && it.first.kind == "NEON") || (vocoder == 3 && it.first.kind == "NPU") }
            val best = forced ?: cands.minByOrNull { it.second }?.takeIf { ortMs < 0 || it.second * 100 < ortMs * 95 }
            for ((vp, _) in cands) if (vp !== best?.first) vp.close()
            if (best == null || stale()) {
                best?.first?.close()
                benchSummary = hotSummary(ortMs, false, grey?.let { greyNote(it, "ORT") } ?: "")
                L.i(if (stale()) "live hot switch: a newer switch or a stop replaced the vocoder preparation, staying on the ORT full graph" else "live vocoder: using the ORT full graph (${ortMs}ms)${if (cands.isNotEmpty()) ", the split paths are not faster" else ""}")
                return null
            }
            val ok = java.util.concurrent.CountDownLatch(1)
            val put = AtomicInteger(0) // 0 pending, 1 owned by synth, 2 abandoned by caller
            val splitHints = snapshotHintPools(ns, best.first)
            synExec.execute {
                if (netG === ns && running && !stale() && put.compareAndSet(0, 1)) {
                    voc = best.first; startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }
                    bindHintPools(splitHints)
                }
                ok.countDown()
            }
            runCatching { ok.await(5, java.util.concurrent.TimeUnit.SECONDS) }
            if (put.compareAndSet(0, 2)) { best.first.close(); benchSummary = hotSummary(ortMs, false, ""); L.i("live hot switch: the new vocoder is no longer needed"); return null }
            val note = " · ${best.first.kind} vocoder" + (grey?.let { greyNote(it, best.first.kind) } ?: "")
            benchSummary = hotSummary(best.second, false, note)
            benchCfg = "${best.first.kind};${if (hubOnNpu) 1 else 0}"
            L.i("live hot switch: vocoder changed to ${best.first.kind}${if (liveBackend != null && vocoder == 0) " (reusing the prepared one)" else if (forced != null) " (chosen in the settings)" else " (${best.second}ms, ORT full graph ${ortMs}ms)"}, prepared in the background in ${ms(tv)}ms (the ORT full graph played meanwhile)")
            return null
        } finally { if (!owned) { runCatching { newHub?.closeOwned() }; runCatching { newMtkHub?.close() }; runCatching { ns.closeOwned() } } }
    }

    /** Vocoder prepared in the background for a hot switch (rt-overload): [vp] = null means unavailable; [grey] = validation SNR when the NPU grey zone falls back to NEON / ORT */
    private class HotVoc(val vp: VocPath?, val ms: Long, val grey: Double?, val oom: Boolean = false)

    private fun prepareHotGpu(f: Any?, ns: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray, bench: (VocPath) -> Long?): HotVoc {
        val vp = runCatching { buildGpu(f, ns, ph, pi, pf) }.onFailure { L.e("live GPU vocoder: preparation failed", it) }.getOrNull() ?: buildVoc(f, ns) ?: return HotVoc(null, 0, null)
        return bench(vp)?.let { HotVoc(vp, it, null) } ?: run { vp.close(); HotVoc(null, 0, null) }
    }

    /**
     * Before a hot switch, prepare and trial-run the NPU vocoder for the new voice in the background (the live-hot-voc thread); when NPU validation lands in the grey zone, try NEON fp16 instead and use it only if it keeps up.
     * The old voice keeps running inference meanwhile (two QNN sessions exist at the same time, not verified on real devices).
     */
    private fun prepareHotNpu(f: Any?, ns: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray, frames: Int,
                              bench: (VocPath) -> Long?): HotVoc {
        val blockMs = (frames - XF_FR) * 10
        NeonVocoder.lastOom = false
        var oom = false
        npuFail.set(null); vocFailMark = ""
        val npu = runCatching { buildNpu(f, ns, ph, pi, pf) }.onFailure {
            if (it !is OutOfMemoryError) npuFail.set("error")
            if (it is OutOfMemoryError) oom = true
            L.e("live NPU vocoder: preparation failed${if (it is OutOfMemoryError) " (out of memory: ${NeonVocoder.heapLine()}, trying again once the old voice is released)" else ""}", it)
        }.getOrNull()
        if (NeonVocoder.lastOom) oom = true
        if (npu == null && oom) return HotVoc(null, 0, null, oom = true)
        if (npu != null) {
            val ms = bench(npu) ?: run { npu.close(); return HotVoc(null, 0, null) }
            return HotVoc(npu, ms, null)
        }
        // The Dimensity NPU vocoder itself can't be used → NEON first; there is no ORT time here, so the same rule as in the gray zone (only if it keeps up with the block length)
        if (npuVocFailed()) {
            val neon = runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON vocoder: preparation failed (fallback for the unusable NPU vocoder)", it) }.getOrNull()
            val neonMs = neon?.let(bench)
            val ok = RvcNpuGrey.keepsUp(neonMs, lastFeatMs.takeIf { it > 0 } ?: benchFeatMs, blockMs, serial)
            L.w("RVC_NPU_FALLBACK reason=${npuFail.get()} neonMs=${neonMs ?: "-"} blockMs=$blockMs serial=$serial choice=${if (ok) "NEON" else "ORT"} (hot switch, prepared in the background)")
            vocFailMark = NPU_VOC_FAIL_NOTE
            if (ok && neon != null && neonMs != null) return HotVoc(neon, neonMs, null)
            neon?.close()
            return HotVoc(null, 0, null)
        }
        val snr = npuGrey.get()?.takeIf { RvcNpuGrey.grey(it) } ?: return HotVoc(null, 0, null)
        val neon = runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON vocoder: preparation failed (fallback for the NPU gray zone)", it) }.getOrNull()
        val neonMs = neon?.let(bench)
        val choice = RvcNpuGrey.choose(snr, neonMs, lastFeatMs.takeIf { it > 0 } ?: benchFeatMs, blockMs, serial)
        L.w("RVC_NPU_GREY snr=${"%.1f".format(snr)} neonMs=${neonMs ?: "-"} blockMs=$blockMs serial=$serial choice=$choice (hot switch, background preparation)")
        if (choice == RvcNpuGrey.Choice.NEON && neon != null && neonMs != null) return HotVoc(neon, neonMs, snr)
        neon?.close()
        return HotVoc(null, 0, snr)
    }

    /** Benchmark summary in the same format as the end of [load] (for hot switching; feature time reuses the last benchmark) */
    private fun hotSummary(synMs: Long, compat: Boolean, vocNote: String): String {
        val featMs = benchFeatMs
        val tn = if (BLOCK <= 25) "Pro" else if (BLOCK <= 30) "Standard" else "Battery saver"
        return (if (compat) "Compat · " else "") + "$tn: ${BLOCK * 10} ms steps · features ${featMs}ms · synthesis ${synMs}ms · estimated load ${"%.0f".format((if (serial) synMs + featMs else maxOf(synMs, featMs)) * 100.0 / (BLOCK * 10))}%${if (serial) " · serial" else ""}${if (f0?.kind == 1) " · pitch FCPE" else ""}$vocNote$vocFailMark"
    }

    fun stop() {
        mv2?.let { m -> if (m.loaded) { m.stop(); running = false; return } }
        if (running) L.i("live stop: total $blkSeq blocks, dropped $dropped, silent $gated" + if (spk.blocked > 0) ", voiceprint attenuated ${spk.blocked}" else "")
        synchronized(trouble) {
            if (running) {
                running = false
                tierBoundary?.captureReady?.complete(null)
                synExec.execute { hint.close(); discardStandard(); originalStandard = null; tierTrial.reset() }
            }
        }
        pump?.interrupt()
    }

    private fun awaitStoppedWork() {
        awaitNativeWork { pump?.join() }
        awaitNativeWork { shiftWorker?.join() }
        // Features enqueue synth work; drain in producer order before swapping I/O or freeing native handles.
        featExec.measure {}
        synExec.measure { discardStandard(); tierCleanup }.join()
        pump = null; shiftWorker = null
    }

    /**
     * Switch voice: close only the synthesizer session, keep HuBERT/RMVPE (the next [load] loads only the new synthesizer, so switching voices is fast and the memory peak is low).
     * If running, stop first and wait for in-flight blocks to finish before closing.
     */
    fun dropSynth() {
        stop()
        // A first voice selection can mark a brand-new engine dirty before its affinity policy is configured.
        if (pump == null && shiftWorker == null && netG == null && voc == null && parkedVoc == null) return
        awaitStoppedWork()
        runCatching { voc?.close() }; voc = null; runCatching { parkedVoc?.close() }; parkedVoc = null; runCatching { netG?.closeOwned() }; netG = null
        curName = null; noB50Logged = false; temporaryTier = false; resumedTier = false; index = null
        L.i("live voice change: keeping the feature models, reloading only the synthesizer")
    }

    fun release() {
        mv2Drop()
        if (featExec.isShutdown) {
            check(affinity.verifyReleased()) { "checking the thread affinity after the release failed: ${affinity.report()}" }
            return
        }
        retiring = true
        val t0 = System.nanoTime()
        fun ms(a: Long) = (System.nanoTime() - a) / 1_000_000
        stop()
        // Let a pitch hot switch on its way finish, then pass the feature / synthesis threads' fence, and only then close the sessions (no thread uses them any more)
        val swapMs = quiesceF0Swap()
        val t1 = System.nanoTime()
        awaitStoppedWork()
        val stopMs = ms(t1)
        val t2 = System.nanoTime()
        runCatching { gtIn.close() }
        synExec.measure { hint.close(); phLocal.get()?.second?.close(); phLocal.remove() }
        spk.close()
        runCatching { hubert?.closeOwned() }; runCatching { f0?.s?.closeOwned() }; runCatching { voc?.close() }
        runCatching { parkedVoc?.close() }; parkedVoc = null
        runCatching { netG?.closeOwned() }
        hubert = null; f0 = null; voc = null; netG = null; hubertNpu = false
        runCatching { mtkHub?.close() }; mtkHub = null
        runCatching { mtkRm?.close() }; mtkRm = null
        dropParkedNpu(); hubSlow.reset(); rmSlow.reset()
        index = null
        val closeMs = ms(t2)
        val t3 = System.nanoTime()
        featExec.shutdown(); synExec.shutdown(); pitchExec.shutdown()
        awaitExecutorExit(featExec, "live-feat") { featThread }
        awaitExecutorExit(synExec, "live-syn") { null }
        awaitExecutorExit(pitchExec, "live-pitch") { null }
        L.i("live released: ${ms(t0)}ms in total (waited for a pitch hot switch ${swapMs}ms · stopped the streams ${stopMs}ms · closed the sessions ${closeMs}ms · threads ended ${ms(t3)}ms)")
        check(affinity.verifyReleased()) { "checking the thread affinity after the release failed: ${affinity.report()}" }
    }

    /**
     * Waits for an executor's thread to end. After [ReleaseWait.WARN_MS] it logs one line (thread state + stack) and goes on waiting:
     * only once, because log lines of the thread holding the lock count as progress and would keep the injection process's watchdog from ever acting.
     */
    private fun awaitExecutorExit(ex: java.util.concurrent.ExecutorService, name: String, worker: () -> Thread?) {
        val warned = awaitNativeWork { ex.awaitTermination(ReleaseWait.WARN_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
        if (warned) return
        val th = worker()
        L.w("live release: thread $name still hasn't ended after ${ReleaseWait.WARN_MS / 1000} s (${th?.state ?: "?"})" +
            (th?.let { " stack " + ReleaseWait.top(it.stackTrace.map { f -> "${f.className.substringAfterLast('.')}.${f.methodName}" }) } ?: ""))
        awaitNativeWork { ex.awaitTermination(Long.MAX_VALUE, java.util.concurrent.TimeUnit.NANOSECONDS) }
    }

    /** Release the optional retrieval index under heap pressure; the current block retains its own reference. */
    fun trimMemory(): String {
        val ix = index ?: return ""
        index = null
        L.w("live low on memory: releasing the retrieval index (${ix.ntotal} entries × ${ix.d} dims), skipping retrieval this time")
        return "retrieval index ${ix.ntotal}×${ix.d}"
    }

    private fun pumpLoop() {
        val inputPace = RvcInputPace(SR)
        var previousOverwrite = (io as? BufferedIo)?.overwrittenInputSamples() ?: 0
        fun nextStep(): Int {
            val boundary = tierBoundary ?: return BLOCK_S
            if (!boundary.captureReady.isDone) {
                L.i("RVC_TIER_TRIAL action=CAPTURE_SWITCH toMs=${boundary.samples * 1000 / SR}")
                boundary.captureReady.complete(null)
            }
            return boundary.samples
        }
        var collecting = BLOCK_S
        while (running) {
            val tp = System.nanoTime()
            if (fresh == 0) collecting = nextStep()
            val raw = io?.pull(collecting - fresh) ?: ShortArray(0)
            val pullMs = (System.nanoTime() - tp) / 1_000_000
            if (lastPullT != 0L && raw.isNotEmpty()) pullGapMax = maxOf(pullGapMax, (tp - lastPullT) / 1_000_000)
            if (raw.isNotEmpty()) { lastPullT = tp; pulls++; pullSamples += raw.size }
            // Voiceprint focus (Alkove): AEC was already done on the shell recording thread (micRing holds post-AEC sound); here it is processed before the history window / input noise reduction /
            // voiceprint gate / RVC. The output contains only ready samples (about one hop fewer at the start); on error AlkoveFocus bypasses itself to raw PCM
            // 2.1.1-alpha.6: focus is processed on a separate thread; here we only enqueue and take already-processed samples, no longer waiting synchronously; when it is turned off, what remains in its queue is sent through first
            val fc = focus
            val got = if (fc != null && raw.isNotEmpty() && (fc.enabled || fc.pending())) fc.process(raw) else raw
            if (pullMs > 30) L.w("live slow pull: ${pullMs}ms")
            if (tp - pumpStatT > 5_000_000_000L) {
                if (pumpStatT != 0L) L.m("live pull/5s count=$pulls samples=${pullSamples * 1000 / SR}ms max gap=${pullGapMax}ms in-flight=${blockOrder.pending}" +
                    if (gtIn.active || gtNs > 0) " GTCRN on the capture thread=${gtNs / 1_000_000}ms/5s frames=${gtIn.frames} not finite=${gtIn.badFrames}" else "")
                pumpStatT = tp; pulls = 0; pullSamples = 0; pullGapMax = 0; gtNs = 0
            }
            if (raw.isEmpty()) { try { Thread.sleep(15) } catch (_: InterruptedException) { return }; continue }
            if (got.isEmpty()) continue   // focus: samples are still in the processing thread / Alkove's 16 ms hop
            if (spk.active) spk.feed(got)
            val voiceEnd = spk.mark()
            var pos = 0
            while (pos < got.size && running) {
                val measured = replay
                if (measured != null && blkSeq >= measured.blocks) break
                if (fresh == 0) collecting = nextStep()
                val step = collecting
                val take = minOf(step - fresh, got.size - pos)
                history.append(got, pos, take)
                // Input denoise GTCRN: fed in step with the history window (when off only the sample count is kept), inference hop by hop on this capture thread
                // Automatic timeout bypass: over budget several times in a row → switch to the light algorithm this time (same fallback as load / inference failure), sound does not stop
                if (gtGuard.rearmIfAsked()) L.i("Input denoise GTCRN: timeout bypass cleared, enabled again")
                val useGt = denoiseIn && denoiseAlgo == DN_GTCRN && !gtFailed && !gtGuard.bypassed
                if (useGt || gtIn.active) {
                    val tg0 = System.nanoTime()
                    try { gtIn.append(got, pos, take, useGt, denoiseDry) }
                    catch (e: Throwable) { gtFailed = true; runCatching { gtIn.close() }; L.e("Input denoise GTCRN failed, using the light algorithm this time", e) }
                    val el = System.nanoTime() - tg0
                    gtNs += el
                    if (useGt && gtGuard.feed(el, take * 1_000_000_000L / SR)) L.w("Input denoise GTCRN too slow, bypassed automatically (using the light algorithm this time): ${gtGuard.describeTrip()}")
                } else gtIn.append(got, pos, take, false, 0f)
                pos += take; fresh += take; sinceSub += take; pulledTotal += take
                if (fresh < step) break
                fresh = 0
                val id = ++blkSeq
                val readyNs = replay?.readyNs(id) ?: System.nanoTime()
                // 27-version scheduling (alpha.27 c29129b unchanged): drop this block when in-flight is full and fill in one silent block, do not queue waiting for a slot
                val legacyAdmit = !adaptiveCpu && replay == null && !offlineMode
                val block = if (!legacyAdmit) blockOrder.acquire(step) else {
                    val cap = Rvc27Admit.cap(System.nanoTime() - startT, steadyHeadroom())
                    if (cap == 3 && blockOrder.pending == 2 && System.nanoTime() - startT >= 2_000_000_000L) {
                        spikeTolerated++
                        if (spikeTolerated % 20 == 1L) L.i("live block #$id spike tolerated: 2 blocks in flight but steady-state headroom available, queued 1 extra block instead of dropping (total $spikeTolerated times)")
                    }
                    blockOrder.tryAcquire(step, cap) ?: run {
                        synchronized(this) { dropped++; admitDrops++; noteAdmit(true) }
                        L.w("live block #$id dropped: processing cannot keep up (in flight ${blockOrder.pending}), filling in order with silence ${step * 1000 / SR}ms (fade out/in)")
                        // after-212a3: before, a whole block of zeros was pushed right here -- the 2-3 in-flight blocks were not yet sent out, so the silence got inserted ahead of them (out of order),
                        // with hard cuts at both ends, which the user heard as "robotic sound". Now it follows the in-flight blocks and is sent in order, going through emit(): the previous block's tail fades out and the next block's head fades in (XF)
                        runCatching { featExec.execute { runCatching { synExec.execute { try { if (running) emit(FloatArray(step + XF)) } catch (e: Exception) { L.e("failed to fill the dropped block with silence", e) } } } } }
                        noteTrouble("dropped block")
                        null
                    }
                }
                if (block == null) continue
                val buffered = io as? BufferedIo
                val queued0 = buffered?.queuedInputSamples() ?: 0
                val overwrite = buffered?.overwrittenInputSamples() ?: 0L
                val blockMs = step * 1000 / SR
                if (block.waitNs > 0) {
                    L.m("RVC_BACKPRESSURE block=$id waitMs=${block.waitNs / 1_000_000} inputQueuedSamples=$queued0 blockMs=$blockMs")
                }
                if (overwrite > previousOverwrite) {
                    L.w("RVC_CAPTURE_OVERRUN block=$id lostSamples=${overwrite - previousOverwrite} totalSamples=$overwrite")
                }
                previousOverwrite = overwrite
                // Input backlog handling (alpha.31, RvcBacklog; replaces alpha.30's fixed "drop the oldest at 1.5 blocks"): when the backlog exceeds the cap
                // (1) first compress inter-sentence silence in the backlog (long pauses below the silence threshold), catching up to 1 block; (2) only if still over the cap drop speech segments (the oldest whole block, fade out/in), counted separately.
                // Boundary blocks of benchmark replay / offline / tier switching are not processed (replay is meant to measure the real backlog; the block length of boundary blocks differs from capture)
                var capDrop = 0
                var silCut = 0
                val mode = backlogMode
                if (buffered != null && replay == null && !offlineMode && step == BLOCK_S && mode != RvcBacklog.OFF) {
                    val since = (System.nanoTime() - runStartNs) / 1_000_000
                    val fade = SR * RvcBacklog.FADE_MS / 1000
                    val silWant = RvcBacklog.silenceWant(mode, queued0, step, since)
                    if (silWant > 0) {
                        silCut = buffered.compressQueuedSilence(fade, silWant, gateDb, fade)
                        if (silCut > 0) {
                            synchronized(this) { silenceTrimmedSamples += silCut; stSilMs += silCut * 1000L / SR }
                            L.i("RVC_BACKLOG_SILENCE block=$id trimmedMs=${silCut * 1000 / SR} queuedMs=${queued0 * 1000 / SR} limitMs=${RvcBacklog.limitSamples(mode, step) * 1000 / SR} " +
                                "gateDb=${gateDb} totalMs=${silenceTrimmedSamples * 1000 / SR} (backlog exceeded the cap, compressing inter-sentence silence first)")
                        }
                    }
                    val left = (queued0 - silCut).coerceAtLeast(0)
                    val hold = RvcBacklog.hold(targetRec, if (targetOpenNs == 0L) Long.MAX_VALUE else (System.nanoTime() - targetOpenNs) / 1_000_000)
                    val want = RvcBacklog.speechDrop(mode, left, step, SR, since, hold)
                    if (want > 0) {
                        capDrop = buffered.dropQueuedInput(fade, want, fade)
                        if (capDrop > 0) {
                            val blocks = (capDrop + step - 1) / step
                            synchronized(this) { dropped += blocks; capDrops += blocks; capDroppedSamples += capDrop; stCapDrops += blocks; stCapMs += capDrop * 1000L / SR }
                            L.w("RVC_INPUT_CAP block=$id droppedMs=${capDrop * 1000 / SR} queuedMs=${queued0 * 1000 / SR} afterSilenceMs=${left * 1000 / SR} " +
                                "limitMs=${RvcBacklog.limitSamples(mode, step) * 1000 / SR} mode=${RvcBacklog.label(mode)} fadeMs=${RvcBacklog.FADE_MS} inFlight=${blockOrder.pending} " +
                                "totalDrops=$capDrops totalDroppedMs=${capDroppedSamples * 1000 / SR} speechDroppedSamples=$capDroppedSamples targetRec=$targetRec hold=$hold" +
                                " (backlog still over the cap after compressing silence, dropping the oldest ${capDrop * 1000 / SR}ms speech segment)")
                            // Without a benchmark config, like alpha.26's "dropped block", it counts toward the "three within 10 s" downshift decision (considerRecovery -> switch to a larger block length).
                            // With a benchmark config (Dimensity) it is not counted: the config's disablement still follows its original health judgment, and is not disabled early by the newly added dropped blocks here
                            if (profile == null) noteTrouble("input backlog over the limit, blocks dropped")
                        }
                    }
                }
                val queued = queued0 - silCut
                val qMs = (queued - capDrop).coerceAtLeast(0) * 1000L / SR
                synchronized(this) { stQueue.add(queued0 * 1000L / SR); stWait.add(block.waitNs / 1_000_000) }
                if (buffered != null && replay == null && !offlineMode && step == BLOCK_S) {
                    val now = System.nanoTime()
                    // Dropped recording counts as "lost" just like overwritten recording: otherwise once the cap holds the backlog down, sustained overload would no longer trigger a downshift
                    // Compressed-away silence also counts as "lost": under sustained overload a downshift must still be triggered
                    if (inputPace.slowing(step, queued - capDrop, overwrite + capDroppedSamples + silenceTrimmedSamples, now)) {
                        lastInputOverloadNs = now
                        L.m("RVC_INPUT_PRESSURE block=$id blockMs=$blockMs admittedMs=${3 * blockMs} " +
                            "elapsedMs=${inputPace.elapsedMs} queuedMs=${queued * 1000 / SR} " +
                            "growthMs=${inputPace.growthSamples * 1000 / SR}")
                        considerRecovery("the recording backlog keeps growing: receiving ${3 * blockMs}ms of audio took ${inputPace.elapsedMs}ms",
                            sustained = true, inputOverload = true)
                    }
                }
                val win = history.snapshot()
                val dnSnap = if (gtIn.active) gtIn.snapshot() else null
                val adv = sinceSub; sinceSub = 0
                submit(block, win, id, readyNs, adv, voiceEnd - (got.size - pos), pulledTotal, qMs, dnSnap)
            }
        }
    }

    /** Moves the noise reduction's input history on by what was really recorded. */
    private fun denoiseWindow(win48: FloatArray, adv: Int): FloatArray {
        tgIn.appendWindow(win48, dnHist, adv, dnFresh)
        dnFresh = false
        return dnHist
    }

    /** Block that skips inference (silence threshold / voiceprint gate): send one block of silence, delivered after the latency of the latest real inference */
    private fun emitSilence(block: RvcBlockOrder.Block, tAvail: Long, inEnd: Long = -1L, tStart: Long = tAvail,
                            gateQuiet: Boolean = false) {
        // Silent blocks must also be delivered with the real inference latency: otherwise on silence -> speech the output timeline suddenly jumps back by one inference latency (~360ms),
        // the shell side first underruns and then builds a backlog, and when the backlog is trimmed that is "swallowed mid-speech" (alpha103 real-device log)
        synExec.execute {
            try {
                if (protectFirstSpeech && gateQuiet) awaitingSpeechAfterQuiet = true
                val cold = protectFirstSpeech && gateQuiet && lastLagMs == 0L
                val target = if (cold) firstSpeechBenchMs else lastLagMs
                val elapsedMs = (System.nanoTime() - tAvail) / 1_000_000
                val credit = if (adaptiveCpu && target > elapsedMs)
                    (io as? BufferedIo)?.silencePaceCredit(block.samples) ?: 0 else 0
                val plannedMs = minOf(target - elapsedMs, block.samples * 2000L / SR) - credit * 1000L / SR
                val outputSamples = if (cold && plannedMs > 0) (io as? BufferedIo)?.firstSpeechOutputSamples() else null
                val waitMs = rvcSilenceWaitMs(plannedMs, outputSamples, SR)
                if (running && waitMs > 0) Thread.sleep(waitMs)
                if (credit > 0 && L.enabled) L.m("RVC_SILENCE_PACE creditSamples=$credit waitMs=${waitMs.coerceAtLeast(0L)}")
                outGain = 1f
                emit(FloatArray(block.samples + XF))
                expireRuntimeTrial(block.samples * 1000 / SR)
                if (inEnd >= 0) blockTrace?.let { cb -> runCatching { cb(inEnd, block.samples, tAvail, tStart, System.nanoTime(), true) } }
                health.overBudget(false)
            } catch (_: InterruptedException) {
            } finally { blockOrder.finish() }
        }
    }

    private fun inferGap(id: Long, stage: String, blockMs: Int) {
        if (!running) return
        synchronized(this) { dropped++ }
        L.w("live block #$id dropped: $stage failed, filling with silence ${blockMs}ms")
        noteTrouble("$stage failed")
    }

    /** [vpEnd] = the end position of this block in the voiceprint gate buffer (SpeakerGate.mark) */
    private fun submit(block: RvcBlockOrder.Block, win48raw: FloatArray, id: Long, tAvail: Long, adv: Int, vpEnd: Long, inEnd: Long, inQueueMs: Long = 0L,
                       dnSnap: LiveInputDenoise.Snap? = null) {
        val blockMs = block.samples * 1000 / SR
        val sh = semis
        featExec.execute {
            var snapLeft = dnSnap
            try {
                val serialBlock = serial
                val t0 = System.nanoTime()
                val waitFeat = (t0 - tAvail) / 1_000_000
                val trace = L.enabled
                // GTCRN: the capture thread already cleaned this part (dnSnap), it is laid over the 16 kHz window after decimation; light (or when GTCRN failed) uses TorchGate as before
                val cleanInput = denoiseIn && dnSnap == null && (denoiseAlgo == DN_LIGHT || gtFailed || gtGuard.bypassed)
                // The gate judges with the original voice (noise reduction would also push soft voices down); inference uses the noise-reduced window. When turned off then on again, the noise spectrum is relearned from scratch
                val win48 = if (cleanInput) runCatching { denoiseWindow(win48raw, adv) }.getOrElse { L.e("input noise reduction failed", it); denoiseIn = false; win48raw }
                            else { if (!dnFresh) { dnFresh = true; tgIn.reset() }; win48raw }
                val inputDenoiseUs = if (trace && cleanInput) (System.nanoTime() - t0) / 1000 else 0L
                val threshold = gateDb
                val decision = speechGate.inspect(win48raw, block.samples, threshold)
                val db = speechGate.peakDb
                val zeroTail = decision == RvcSpeechGate.Decision.TAIL && hasZeroTail(win48raw, block.samples, XF)
                val quiet = decision == RvcSpeechGate.Decision.QUIET || zeroTail
                if (quiet) quietRun++ else quietRun = 0
                // mtknpu8, keep-warm in silence: at the start of silence (within KEEP_WARM_MS) inference goes on with silent output, so the big cores / NPU keep their speed
                // and the first block of speech doesn't meet a cold start (measured on MT6991: first block after silence hubert 150 / rmvpe 85 / first half 130 ms, normally 45 / 20 / 25; 9 of 14 dropouts were this)
                val warm = quiet && keepWarm && quietRun * blockMs <= KEEP_WARM_MS && !spk.active
                if (quiet && !warm) {
                    gated++
                    if (L.enabled) L.m("live block #$id silent (${"%.0f".format(db)}dB < $threshold), skipping inference gate=QUIET blockMs=$blockMs zeroTail=$zeroTail")
                    emitSilence(block, tAvail, inEnd, t0, gateQuiet = true)
                    if (pttWarm && System.nanoTime() - lastFeatT > WARM_EVERY_NS) stayAwake()
                    return@execute
                }
                if (warm) { gated++; if (protectFirstSpeech) awaitingSpeechAfterQuiet = true }
                // Voiceprint gate: for blocks passed by the silence threshold, compute the voiceprint in parallel with HuBERT/RMVPE (about once every 2 blocks), take the result before synthesis
                if (spk.active) spk.begin(vpEnd, decision != RvcSpeechGate.Decision.TAIL, threshold)
                val beforeResample = if (trace) System.nanoTime() else 0L
                val a16 = decimator.process(win48, adv)
                val dnTag = if (!trace) "" else if (dnSnap != null) "gtcrn(${dnSnap.from}..${dnSnap.to}/${LiveInputDenoise.WIN16})" else if (cleanInput) "light" else "off"
                snapLeft?.let { gtIn.overlay(a16, it); snapLeft = null }
                val tH = System.nanoTime()
                val pr = protect
                val keepRaw = index != null && indexRate > 0.01f && pr < 0.5f
                val heard = listen(a16, if (adv % 3 == 0) adv / 3 else 0, index, indexRate, keepRaw, inEnd, BLOCK * 10)
                val hub = heard.hub; val phone = hub.phone; val idxMs = hub.indexMs
                val tR = tH + heard.hubNs   // side by side, the pitch time in the log is only what was left to wait for
                val f0All = heard.f0
                check(f0All.isNotEmpty() && f0All.all { it.isFinite() && it >= 0f }) { "invalid pitch output" }
                val tE = System.nanoTime()
                lastFeatT = tE
                val f0 = FloatArray(T) { i -> f0All[minOf(i + 1, f0All.size - 1)] }
                // Phone frame i corresponds to f0[i] (= f0All[i+1]); unvoiced frames mix back the un-retrieved original features per protect (same criterion as file voice changing RvcPipeline)
                val nProt = hub.raw?.let { micmask.core.Protect.applyFlat(phone, it, emb, T, f0, pr) } ?: -1
                val hb = habits
                if (hb[0] > 0f) synchronized(f0Habits) { f0Habits.map(f0, adv / (SR / 100), hb[0], hb[1], hb[2], sh) }
                val (pitch, pitchf) = Rmvpe.f0ToPitch(f0, sh)
                lastFeatMs = (System.nanoTime() - t0) / 1_000_000
                val featMs = lastFeatMs
                val tQ = System.nanoTime()
                val voiced = if (trace) f0.count { it > 0f } else 0
                // 2.1.1-alpha.6: when judged someone else, the whole block is no longer silenced; it is synthesized as usual and then attenuated by SpeakerGate.ATTEN_DB (ramped); with ATTEN_DB <= -60 it falls back to the old behavior
                val vpLow = spk.active && !spk.pass(vpEnd)
                if (vpLow && SpeakerGate.ATTEN_DB <= -60f) {
                    if (spk.blocked % 10 == 1L) L.m("live block #$id voiceprint mismatch (pass threshold ${"%.2f".format(spk.threshold)}), skipping synthesis, outputting silence")
                    emitSilence(block, tAvail, inEnd, t0)
                    return@execute
                }
                if (vpLow && spk.blocked % 10 == 1L) L.m("live block #$id voiceprint mismatch (pass threshold ${"%.2f".format(spk.threshold)} / block ${"%.2f".format(spk.blockThreshold)}), attenuating ${SpeakerGate.ATTEN_DB.toInt()}dB")
                // Serial: wait for this block's synthesis to finish before featExec takes the next block, so the two stages do not fight for the big cores at the same time
                val done = if (serialBlock) java.util.concurrent.CountDownLatch(1) else null
                synExec.execute {
                    try {
                        val t1 = System.nanoTime()
                        val usedVoc = !useResidentOrt && voc?.owner === netG
                        val pl = phaseLock; if (pl) ph0Now = phAcc
                        val y = fitRvcOutput(runNetG(phone, pitch, pitchf), block.samples + XF)
                        val afterModel = if (trace) System.nanoTime() else 0L
                        if (pl) { var a = phAcc.toDouble(); val o = T - y.size / UPP; for (j in 0 until block.samples / UPP) { val r = pitchf[o + j] / 100.0 + 0.5; a += r - Math.floor(r) - 0.5 }; phAcc = (a - Math.floor(a)).toFloat() }
                        post(y, win48raw, pitchf)
                        val cleanOutput = denoiseOut
                        val beforeDenoise = if (trace && cleanOutput) System.nanoTime() else 0L
                        if (cleanOutput) runCatching { tgOut.process(y, output = y) }.onFailure { L.e("output noise reduction failed", it); denoiseOut = false }
                        val outputDenoiseUs = if (trace && cleanOutput) (System.nanoTime() - beforeDenoise) / 1000 else 0L
                        applyGain(y, if (vpLow) attenGain else 1f)
                        if (warm) java.util.Arrays.fill(y, 0f)
                        val t2 = System.nanoTime()
                        lastSynMs = (t2 - t1) / 1_000_000
                        val emitted = emit(y)
                        val t3 = System.nanoTime()
                        blockTrace?.let { cb -> runCatching { cb(inEnd, block.samples, tAvail, t0, t3, warm) } }
                        val lag = (t3 - tAvail) / 1_000_000
                        if (trace) {
                            val tailLevels = if (decision == RvcSpeechGate.Decision.TAIL && emitted != null)
                                " " + tailPcmLevels(win48raw, emitted, XF) else ""
                            val vocTag = if (usedVoc && voc != null) "(first half ${lastPreMs} + ${voc?.kind} vocoder ${lastDecMs})" else ""
                            var pk = 0f; for (v in y) pk = maxOf(pk, kotlin.math.abs(v))
                            L.m("live block #$id in=${"%.0f".format(db)}dB wait=${waitFeat}ms resample=${(tH - t0) / 1_000_000} hubert=${(tR - tH) / 1_000_000}${if (idxMs > 0) "(retrieval $idxMs)" else ""} rmvpe=${(tE - tR) / 1_000_000}$f0Tag features=${featMs}${if (nProt >= 0) " protect=$nProt" else ""} " +
                                "queue=${(t1 - tQ) / 1_000_000} synthesis=$lastSynMs$vocTag push=${(t3 - t2) / 1_000_000} ready-to-push=${lag}ms voiced frames=$voiced/$T peak=${"%.2f".format(pk)} in-flight=${blockOrder.pending} blockMs=$blockMs gate=${if (warm) "WARM" else decision} " +
                                "inputDenoise=$dnTag inputDenoiseUs=$inputDenoiseUs decimateUs=${(tH - beforeResample) / 1000} synthModelUs=${(afterModel - t1) / 1000} synthTailUs=${(t2 - afterModel) / 1000} outputDenoiseUs=$outputDenoiseUs$tailLevels")
                        }
                        // Feature and synthesis are pipelined across threads, so throughput only depends on whether the slower stage exceeds the block length; end-to-end is just latency, only warn beyond 2x block length. At most one per 5 s
                        val slow = if (serialBlock) featMs + lastSynMs else maxOf(featMs, lastSynMs)
                        val nowW = System.currentTimeMillis()
                        if (!warm && (slow > blockMs || lag > blockMs * 2) && nowW - lastOverWarn > 5000) {
                            lastOverWarn = nowW
                            if (slow > blockMs) L.w("live block #$id throughput over budget: ${if (serialBlock) "features+synthesis" else if (featMs >= lastSynMs) "features" else "synthesis"} ${slow}ms > block length ${blockMs}ms, a backlog/dropout will build up")
                            else L.w("live block #$id latency high: ready-to-push ${lag}ms (block length ${blockMs}ms)")
                        }
                        lastLagMs = lag
                        if (protectFirstSpeech && emitted != null && decision == RvcSpeechGate.Decision.ACTIVE) awaitingSpeechAfterQuiet = false
                        if (!warm) record(featMs, lastSynMs, lag, blockMs, slow, lag + inQueueMs)
                        if (warm) { /* Keep-warm blocks don't count in the statistics / for stepping down */ } else if (replay != null) {
                            replaySamples += ReplaySample(lag, featMs, lastSynMs, waitFeat, (t1 - tQ) / 1_000_000,
                                (tH - t0) / 1_000_000, (tR - tH) / 1_000_000, (tE - tR) / 1_000_000,
                                (t3 - t2) / 1_000_000, if (usedVoc) lastPreMs else 0, if (usedVoc) lastDecMs else 0)
                        } else if (blockMs == BLOCK * 10 && t3 - startT >= 5_000_000_000L && health.overBudget(slow > blockMs)) {
                            considerRecovery("five blocks in a row over budget after the warm-up", sustained = true)
                        }
                        // ADPF: critical path (serial = sum of the two stages, parallel = the slower stage), target defaults to block length x 60% (RvcAdpf; switch off = whole block)
                        hint.report(slow * 1_000_000L, RvcAdpf.targetNs(blockMs, adpfTight), affinity.stageTids, activeHintHelpers())
                        if (decision == RvcSpeechGate.Decision.TAIL || warm) expireRuntimeTrial(blockMs)
                        else observeRuntimeSchedule(id, t3, blockMs, serialBlock)
                    } catch (t: Throwable) {
                        L.e("live netg", t)
                        inferGap(id, "synthesis", blockMs)
                        profileFault("synthesis failed: ${t.message}")
                        if (running) emit(FloatArray(block.samples + XF))
                    } finally { blockOrder.finish(); done?.countDown() }
                }
                done?.let { runCatching { it.await() } }
            } catch (t: Throwable) {
                L.e("live feat", t)
                inferGap(id, "features", blockMs)
                profileFault("features failed: ${t.message}")
                emitSilence(block, tAvail)
            } finally { gtIn.recycle(snapLeft) }
        }
    }

    @Volatile private var phAcc = 0f

    /**
     * Post-synthesis processing: formant shift (pitch-synchronous overlap-add on f0, PSOLA) -> loudness follow. y is aligned to the end of win48.
     * When the formant is set to "Envelope (experimental)", PSOLA is not done here; instead true-envelope warp is applied in [emit] on the continuous output stream after crossfade:
     * the head XF of y overlaps the previous block's tail, and the stateful streaming STFT can only be attached to the non-overlapping continuous stream (still the post-voice-change position, after loudness follow / output noise reduction)
     */
    private fun post(y: FloatArray, win48: FloatArray, pitchf: FloatArray) {
        val fm = formant; val rf = rmsFollow
        val n = y.size; val fr = n / UPP; val o = T - fr
        if (formantAlgo != FORMANT_ENV && kotlin.math.abs(fm) >= 0.05f && o >= 0) {
            val r = Math.pow(2.0, fm / 12.0)
            if (psSrc.size < n) { psSrc = FloatArray(n); psAcc = FloatArray(n); psWs = FloatArray(n) }
            val src = psSrc; val acc = psAcc; val ws = psWs
            System.arraycopy(y, 0, src, 0, n); java.util.Arrays.fill(acc, 0, n, 0f); java.util.Arrays.fill(ws, 0, n, 0f)
            var m = 0.0
            while (m < n) {
                val f = pitchf[o + minOf(fr - 1, (m / UPP).toInt())]
                if (f !in 50f..(SR / 2f)) { m += UPP / 2; continue }
                val p = SR / f; val c = m.toInt(); val h = (p / r).toInt().coerceAtLeast(2)
                for (k in -h..h) {
                    val t = c + k; if (t < 0 || t >= n) continue
                    val sp = c + k * r; val i0 = Math.floor(sp).toInt(); val fr2 = (sp - i0).toFloat()
                    val a = if (i0 in 0 until n) src[i0] else 0f; val b = if (i0 + 1 in 0 until n) src[i0 + 1] else 0f
                    val w = (0.5 + 0.5 * cos(PI * k / (h + 1))).toFloat()
                    acc[t] += (a + (b - a) * fr2) * w; ws[t] += w
                }
                m += p
            }
            for (i in 0 until n) {
                val f = pitchf[o + minOf(fr - 1, i / UPP)]
                if (f >= 50f && ws[i] > 0.3f) y[i] = acc[i] / ws[i]
            }
        }
        if (rf > 0.01f && win48.size >= n) {
            val off = win48.size - n
            fun env(x: FloatArray, base: Int, len: Int): FloatArray = FloatArray(fr + 1) { j ->
                val c = j * UPP; val a = maxOf(0, c - 2 * UPP); val b = minOf(len, c + 2 * UPP)
                var e = 0.0; for (i in a until b) { val v = x[base + i]; e += v * v }
                sqrt(e / maxOf(1, b - a)).toFloat()
            }
            val e1 = env(win48, off, n); val e2 = env(y, 0, n)
            for (i in 0 until n) {
                val j = i / UPP; val t = (i % UPP).toFloat() / UPP; val jn = minOf(fr, j + 1)
                val r1 = e1[j] + (e1[jn] - e1[j]) * t; val r2 = e2[j] + (e2[jn] - e2[j]) * t
                y[i] *= Math.pow((r1 / maxOf(r2, 1e-3f)).toDouble(), rf.toDouble()).toFloat().coerceAtMost(8f)
            }
        }
    }

    /** Input includes the overlap. Its emitted duration belongs to the captured block. */
    private fun emit(y: FloatArray): ShortArray? {
        if (!running) return null
        val samples = y.size - XF
        val out = ShortArray(samples)
        val tail = prevTail
        val env = formantAlgo == FORMANT_ENV
        if (env || fenv.active) {
            // Formant "Envelope (experimental)": the continuous stream after crossfade -> streaming true-envelope warp (on switching back to PSOLA / 0 the shifter finds a quiet spot itself and returns to bypass)
            if (fenvBuf.size < samples) fenvBuf = FloatArray(samples)
            val b = fenvBuf
            for (i in 0 until samples) {
                var v = y[i]
                if (i < XF) { val p = tail?.get(i) ?: 0f; v = p * (1f - fadeIn[i]) + v * fadeIn[i] }
                b[i] = v
            }
            fenv.setSemitones(if (env) formant else 0f)
            val t0 = System.nanoTime()
            fenv.process(b, 0, samples)
            val us = (System.nanoTime() - t0) / 1000
            fenvLatMs = if (fenv.active) Math.round(fenv.latencyMs) else 0
            if (fenv.active) {
                synchronized(stFenv) { stFenv.add(us) }
                if (!fenvLogged) { fenvLogged = true; L.i("live formant algorithm=envelope (experimental) enabled: ${"%+.1f".format(formant)} semitones, n_fft ${fenv.nFft} / hop ${fenv.hop} / lifter ${fenv.lifter} / true envelope ${fenv.iters} iterations, algorithmic delay ${fenvLatMs}ms, first block ${us / 1000.0}ms") }
            } else fenvLogged = false
            for (i in 0 until samples) out[i] = (b[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        } else for (i in out.indices) {
            var v = y[i]
            if (i < XF) {
                val p = tail?.get(i) ?: 0f
                v = p * (1f - fadeIn[i]) + v * fadeIn[i]
            }
            out[i] = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        // The tail reuses the same buffer: the start of this block has finished reading the previous tail (the crossfade above), so overwrite it here
        val tl = y.size - samples
        if (tailBuf.size != tl) tailBuf = FloatArray(tl)
        System.arraycopy(y, samples, tailBuf, 0, tl)
        prevTail = tailBuf
        io?.push(out)
        return out
    }

    /** Time per block of the envelope algorithm (µs), cleared at each 20-block summary */
    private val stFenv = ArrayList<Long>()
    private fun fenvSummary(): String = synchronized(stFenv) {
        if (stFenv.isEmpty()) "" else {
            val s = " | formant envelope (experimental) ${"%+.1f".format(formant)} st per block p50=${"%.1f".format(RvcReplayClock.percentile(stFenv, .5) / 1000.0)} max=${"%.1f".format(stFenv.max() / 1000.0)}ms delay +${fenvLatMs}ms (${stFenv.size} blocks)"
            stFenv.clear(); s
        }
    }
    @Volatile private var hubertNpu = false
    private var hubMs = 0L
    /** Time of the latest feature-model inference (including benchmark / warm-up) */
    @Volatile private var lastFeatT = 0L

    /**
     * Feature-model warm-up: run hubert + rmvpe on weak noise (no output), at most [maxRuns] times;
     * run a second time only if the first is clearly slower than the benchmark (> 1.5x). Returns a description of each run's time.
     */
    private fun warmFeat(maxRuns: Int): String {
        val z = java.util.Random(7).let { r -> FloatArray(16320) { (r.nextFloat() - 0.5f) * 0.01f } }
        val parts = ArrayList<String>()
        try {
            for (k in 0 until maxRuns) {
                val a = System.nanoTime(); val heard = listen(z); val c = System.nanoTime()
                val h = heard.hubNs / 1_000_000; val r = (c - a) / 1_000_000 - h
                parts += "hubert=${h} ${if (f0?.kind == 1) "fcpe" else "rmvpe"}=${r}ms"
                lastFeatT = c
                if (benchFeatMs > 0 && h + r <= benchFeatMs * 3 / 2) break
            }
        } catch (t: Throwable) { L.e("live feature warm-up failed", t); parts += "failed" }
        return parts.joinToString(", ")
    }

    /** Both AI stages once on noise, the result thrown away (feature thread). An AI left alone for a while loses its memory pages and the fast clock, and the next block takes several times as long */
    private fun stayAwake() {
        warmFeat(1)
        synExec.execute {
            if (running) runCatching {
                val s = netG!!; val v = voc?.takeIf { it.owner === s }
                val ph = java.util.Random(11).let { r -> FloatArray(T * embOf(s)) { r.nextFloat() - 0.5f } }; val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
                if (v != null && !useResidentOrt) runSplit(v, ph, pi, pf, rec = false) else runNetG(ph, pi, pf)
            }.onFailure { L.w("live keeping the AI awake failed: ${it.message}") }
        }
    }

    /** Snapdragon NPU running HuBERT: on success replaces the CPU session, returns the new feature time */
    private fun tryNpuHubert(featMs: Long): Long {
        if (mtkOk) return tryMtkHubert(featMs)
        val dir = runCatching { qnnDir() }.getOrNull() ?: return featMs
        val f = open(ModelStore.HUBERT) as? File ?: return featMs
        if (!QnnVocoder.init(dir)) return featMs
        val cpu = hubert ?: return featMs
        val t = System.nanoTime()
        // alpha.7, sixth edition: try the static graph first (QnnHubStatic, same approach as the pitch); only if it isn't available use the first edition's rewrite (judged unsupported on most phones)
        val want = featOut()
        if (want !in cpu.outputNames) { L.w("live Snapdragon NPU HuBERT: the current CPU HuBERT has no $want output, skipped"); return featMs }
        val samples = mtkHubSamples()
        var stDesc = ""
        val st = runCatching { QnnHubStatic.open(env, dir, f, emb, samples) { x -> ortHubertFlat(cpu, x, want).first } }
            .onFailure { L.e("Snapdragon NPU HuBERT static graph failed", it) }.getOrNull()
        val s = st?.also { stDesc = it.desc }?.session
            ?: QnnHubert.open(env, dir, f, 16320, cpu, want) ?: run { hubNpuNote = if (QnnHubert.knownBad(f) != null) "HuBERT NPU: not supported on this phone" else "HuBERT NPU: not available on this phone"; return featMs }
        val z = samples.first()
        var ms = 0L
        // phone15: when the trial run errors (e.g. QNN 6033), the QNN session must be closed before rethrowing. Before, it was thrown directly and the session leaked, HTP resources were not released,
        // and the immediately following NPU vocoder trial run reported 6031 (11-28 21:42 performance test), so the performance test pinned the vocoder to the ORT whole graph
        try {
            QnnHubert.run(env, s, z, featOut())
            repeat(3) { val a = System.nanoTime(); QnnHubert.run(env, s, z, featOut()); ms += System.nanoTime() - a }
        } catch (e: Throwable) {
            runCatching { s.close() }
            if (st == null) QnnHubert.markBad(f, "trial run error: ${e.message ?: e.javaClass.simpleName}")
            hubNpuNote = "HuBERT NPU: not supported on this phone"; throw e
        }
        ms /= 3_000_000
        L.i("live ${if (st != null) "Snapdragon NPU HuBERT (static graph)" else "NPU HuBERT"} ready: ${ms}ms (CPU ${hubMs}ms), took ${(System.nanoTime() - t) / 1_000_000}ms${if (stDesc.isNotEmpty()) "; $stDesc" else ""}")
        // The user chose the NPU on purpose: use it unless it is clearly slower (as on Dimensity; while running, HuBERT on the CPU competes with the synthesis for cores)
        if (hubMs > 0 && ms >= hubMs * 2) { L.w("live NPU HuBERT is at least twice as slow as the CPU, not used"); s.close(); hubNpuNote = "HuBERT NPU: slower than the CPU, not used"; return featMs }
        val before = featSum(hubMs, f0Ms)
        hubert = s; hubertNpu = true; runCatching { cpu.closeOwned() }
        hubNpuNote = "HuBERT Snapdragon NPU ${ms}ms"
        val nf = if (hubMs > 0) featMs - before + featSum(ms, f0Ms) else featMs
        benchFeatMs = nf; hubMs = ms
        return nf
    }

    /** Dimensity NPU HuBERT (alpha.7, in testing); the CPU session hubert stays (used directly after errors and for v1/v2 switches) */
    @Volatile private var mtkHub: MtkHubert.Hub? = null
    /** alpha.8: NPU HuBERT / pitch inference errors in a row (reset on success; the whole run falls back to the CPU only at [NPU_FAIL_MAX]) */
    private val hubNpuFails = java.util.concurrent.atomic.AtomicInteger()
    private val rmNpuFails = java.util.concurrent.atomic.AtomicInteger()
    /** Stepping back from a slow NPU (HuBERT on MT6991 sometimes hangs for about 3 s), see [NpuSlowGuard]. Used only on the feature thread;
     *  meanwhile the NPU object waits in parked* (CPU for this session), the next [start] puts it back and tries once more */
    private val hubSlow = NpuSlowGuard()
    private val rmSlow = NpuSlowGuard()
    @Volatile private var parkedMtkHub: MtkHubert.Hub? = null
    @Volatile private var parkedMtkRm: NpuRmvpe? = null

    /** Time of one NPU HuBERT / pitch call in a live block: counts slow ones, at the limit the CPU takes over for this session ([hub] = true for HuBERT) */
    private fun noteNpuSlow(hub: Boolean, obj: Any, ms: Long, blockMs: Int) {
        val g = if (hub) hubSlow else rmSlow
        val v = g.note(ms, blockMs, System.nanoTime() / 1_000_000)
        if (v == NpuSlowGuard.Verdict.OK) return
        val what = if (hub) "HuBERT" else "pitch"
        L.w("live NPU $what slow: this block ${ms}ms (budget ${blockMs}ms, slow from ${NpuSlowGuard.slowMs(blockMs)}ms; no. ${g.lastCount} within ${NpuSlowGuard.WINDOW_MS / 1000}s, " +
            "${g.lastExcessMs}ms over in all, limit ${NpuSlowGuard.SLOW_MAX} times or ${NpuSlowGuard.excessMs(blockMs)}ms); ${npuFailCtx()}")
        if (v == NpuSlowGuard.Verdict.SLOW) return
        val park = v == NpuSlowGuard.Verdict.PARK
        if (hub) {
            val mh = obj as MtkHubert.Hub
            if (mtkHub !== mh) return
            mtkHub = null
            if (park) { runCatching { parkedMtkHub?.close() }; parkedMtkHub = mh } else runCatching { mh.close() }
            hubNpuNote = if (park) "HuBERT NPU: was slow, CPU this time" else "HuBERT NPU: slow several times, now on the CPU"
        } else {
            val rm = obj as NpuRmvpe
            if (mtkRm !== rm) return
            mtkRm = null
            if (park) { runCatching { parkedMtkRm?.close() }; parkedMtkRm = rm } else runCatching { rm.close() }
            noteRm(if (park) "pitch NPU: was slow, CPU this time" else "pitch NPU: slow several times, now on the CPU")
        }
        L.w(if (park) "live NPU $what stepped back: the CPU for this session, the NPU is tried once more at the next start (step back no. ${g.trips})"
            else "live NPU $what slow again after the retry: no NPU any more in this run, using the CPU (tried again after restarting the voice changer service)")
    }

    /** Start of voice changing (on the feature thread): an NPU that stepped back in the last session is put back for one more try */
    private fun retryParkedNpu() {
        if (hubSlow.sessionStart()) parkedMtkHub?.let { h ->
            parkedMtkHub = null
            if (mtkHub == null && h.dim == emb) { mtkHub = h; hubNpuFails.set(0); L.i("live NPU HuBERT: stepped back last time, trying the NPU once more (the CPU for this run if it is slow again)") }
            else runCatching { h.close() }
        }
        if (rmSlow.sessionStart()) parkedMtkRm?.let { r ->
            parkedMtkRm = null
            if (mtkRm == null && f0?.kind == 0) { mtkRm = r; rmNpuFails.set(0); L.i("live NPU pitch: stepped back last time, trying the NPU once more (the CPU for this run if it is slow again)") }
            else runCatching { r.close() }
        }
    }

    /** Closes parked NPU objects (other dimension / switched off / release) */
    private fun dropParkedNpu(hub: Boolean = true, rm: Boolean = true) {
        if (hub) { parkedMtkHub?.let { runCatching { it.close() } }; parkedMtkHub = null; hubSlow.drop() }
        if (rm) { parkedMtkRm?.let { runCatching { it.close() } }; parkedMtkRm = null; rmSlow.drop() }
    }
    /** Situation at an NPU error: block length, last feature / synthesis time, big-core clock (foreground app: see the "background diagnosis" line of the same time; to see whether another app took the NPU / throttling) */
    private fun npuFailCtx(): String = runCatching {
        "block ${BLOCK * 10}ms, last features ${lastFeatMs}ms synthesis ${lastSynMs}ms · big cores MHz ${CpuFreq.bigLine()}"
    }.getOrElse { "couldn't read the situation: ${it.javaClass.simpleName}" }

    /** For the check: 3 pieces of 1.02 s from the speed test speech, resampled to 16 kHz (as in the check of the v1 head); weak noise if it can't be read */
    private fun mtkHubSamples(): List<FloatArray> {
        val s = runCatching { BenchmarkSpeech.read48k() }.getOrNull()
        val n48 = MtkHubert.N_IN * 3
        if (s == null || s.size < n48) return listOf(java.util.Random(7).let { r -> FloatArray(MtkHubert.N_IN) { (r.nextFloat() - 0.5f) * 0.1f } })
        return listOf(1, 2, 3).map { q ->
            val off = (s.size - n48) * q / 4
            FloatArray(MtkHubert.N_IN) { i -> val j = off + 3 * i; (s[j].toInt() + s[j + 1] + s[j + 2]) / (3f * 32768) }
        }
    }

    /** HuBERT on the Dimensity NPU: on success it replaces the CPU session in runHubert; returns the new feature time */
    private fun tryMtkHubert(featMs: Long): Long {
        val dim = emb
        if (mtkHub?.dim == dim) return featMs
        // Stepped back in this session, or no NPU any more in this run → stay on the CPU (a reload for changed settings doesn't bring it back)
        if (hubSlow.off) { hubNpuNote = "HuBERT NPU: slow several times, CPU for this run"; return featMs }
        if (mtkHub == null && parkedMtkHub?.dim == dim) { hubNpuNote = "HuBERT NPU: was slow, CPU this time"; return featMs }
        dropParkedNpu(rm = false)
        runCatching { mtkHub?.close() }; mtkHub = null
        val f = open(ModelStore.HUBERT) as? File ?: return featMs
        val cpu = hubert ?: return featMs
        val want = if (dim == 256) "feat9" else "feat"
        if (want !in cpu.outputNames) { L.w("live Dimensity NPU HuBERT: the current CPU HuBERT has no $want output, skipped"); return featMs }
        val t = System.nanoTime()
        val samples = mtkHubSamples()
        val h = MtkHubert.open(f, dim, samples) { x -> ortHubertFlat(cpu, x, want).first }
            ?: run { hubNpuNote = "HuBERT NPU: not available on this phone"; return featMs }
        var ms = 0L
        try {
            val x = samples.first(); h.run(x)
            repeat(3) { val a = System.nanoTime(); h.run(x); ms += System.nanoTime() - a }
        } catch (e: Throwable) { runCatching { h.close() }; hubNpuNote = "HuBERT NPU: trial run failed"; throw e }
        ms /= 3_000_000
        L.i("live Dimensity NPU HuBERT ready: ${ms}ms (CPU ${hubMs}ms), took ${(System.nanoTime() - t) / 1_000_000}ms; ${h.desc}")
        // The user chose the NPU on purpose: use it unless it is clearly slower (while running, HuBERT on the CPU competes with the synthesis for cores and is 1.5–2.5 times slower than in a separate speed test)
        if (hubMs > 0 && ms >= hubMs * 2) { L.w("live Dimensity NPU HuBERT is at least twice as slow as the CPU, not used"); h.close(); hubNpuNote = "HuBERT NPU: slower than the CPU, not used"; return featMs }
        val before = featSum(hubMs, f0Ms)
        mtkHub = h; hubNpuFails.set(0); hubNpuNote = "HuBERT Dimensity NPU ${ms}ms"
        val nf = if (hubMs > 0) featMs - before + featSum(ms, f0Ms) else featMs
        benchFeatMs = nf; hubMs = ms
        return nf
    }

    /** Dimensity NPU RMVPE (alpha.7, in testing): the convolution part on the NPU, the GRU tail as a small ORT session of its own; the CPU's RMVPE session f0 stays */
    @Volatile private var mtkRm: NpuRmvpe? = null
    @Volatile private var mtkRmWarnT = -1

    private fun noteRm(s: String) { hubNpuNote = listOf(hubNpuNote, s).filter { it.isNotEmpty() }.joinToString(" · ") }

    /** Complete RMVPE in ORT: [mel][frames] after padMel → salience [t·360] */
    private fun ortRmvpeFlat(s: OrtSession, flat: FloatArray, total: Int): FloatArray {
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(flat), longArrayOf(1, 128, total.toLong())).use { tin ->
            s.run(mapOf(s.inputNames.first() to tin)).use { res -> return (res.get(0) as OnnxTensor).floatBuffer.takeCopiedFloats() }
        }
    }

    /** Convolution part of RMVPE on the Dimensity NPU: on success it replaces the CPU session in runRmvpe (if the number of frames matches); returns the new feature time */
    private fun tryMtkRmvpe(featMs: Long): Long {
        val cpu = f0?.takeIf { it.kind == 0 }?.s ?: return featMs
        val samples = mtkHubSamples()
        val mels = samples.map { Rmvpe.padMel(Mel.logMel(it)) }
        val frames = Mel.logMel(samples[0])[0].size
        val t = mels[0].second
        // Reuse the NPU pitch of last time (restart / change of voice): still written in the log summary
        if (mtkRm?.t == t) { noteRm("pitch ${if (MtkVocoder.supported) "Dimensity" else "Snapdragon"} NPU (reused)"); return featMs }
        if (rmSlow.off) { noteRm("pitch NPU: slow several times, CPU for this run"); return featMs }
        if (mtkRm == null && parkedMtkRm?.t == t) { noteRm("pitch NPU: was slow, CPU this time"); return featMs }
        dropParkedNpu(hub = false)
        runCatching { mtkRm?.close() }; mtkRm = null
        val f = open(ModelStore.RMVPE) as? File ?: return featMs
        val t0 = System.nanoTime()
        val refF: (FloatArray) -> FloatArray = { flat -> ortRmvpeFlat(cpu, flat, t) }
        val mkTail: (File) -> OrtSession = { tf -> affinity.featurePool(effF) { OrtLoad.create(env, tf.absolutePath) { sessionOptions(effF, true) } } }
        val closeTail: (OrtSession) -> Unit = { s -> s.closeOwned() }
        val who = if (MtkVocoder.supported) "Dimensity" else "Snapdragon"
        val rm: NpuRmvpe = (if (MtkVocoder.supported) MtkRmvpe.open(f, t, env, mels.map { it.first }, frames, refF, mkTail, closeTail)
            else {
                val dir = runCatching { qnnDir() }.getOrNull()
                if (dir == null || !QnnVocoder.init(dir)) { noteRm("pitch NPU: no NPU component yet"); return featMs }
                QnnRmvpe.open(env, dir, f, t, mels.map { it.first }, frames, refF, mkTail, closeTail)
            }) ?: run { noteRm("pitch NPU: not available on this phone"); return featMs }
        val before = featSum(hubMs, f0Ms)
        mtkRm = rm; rmNpuFails.set(0)
        var ms = 0L
        try {
            val x = samples[0]; runF0(x)
            repeat(3) { val a = System.nanoTime(); runF0(x); ms += System.nanoTime() - a }
        } catch (e: Throwable) { mtkRm = null; runCatching { rm.close() }; noteRm("pitch NPU: trial run failed"); throw e }
        if (mtkRm !== rm) { noteRm("pitch NPU: trial run failed"); return featMs }
        ms /= 3_000_000
        L.i("live ${who} NPU pitch (RMVPE) ready: ${ms}ms (with mel; CPU ${f0Ms}ms), took ${(System.nanoTime() - t0) / 1_000_000}ms; ${rm.desc}")
        if (f0Ms > 0 && ms >= f0Ms * 2) { L.w("live ${who} NPU pitch is at least twice as slow as the CPU, not used"); mtkRm = null; rm.close(); noteRm("pitch NPU: slower than the CPU, not used"); return featMs }
        noteRm("pitch ${who} NPU ${ms}ms")
        val nf = if (f0Ms > 0) featMs - before + featSum(hubMs, ms) else featMs
        benchFeatMs = nf; f0Ms = ms
        return nf
    }

    /** HuBERT result: [phone] is aligned to the streaming window (possibly mixed with retrieval); [raw] is given only when keepRaw is set and retrieval was used, the un-retrieved features in the same layout (for voiceless protection) */
    private class HubertOut(val phone: FloatArray, val indexMs: Long, val raw: FloatArray?) { val first get() = phone }

    private fun runHubert(x: FloatArray, ix: micmask.core.FaissIvfIndex? = null, rate: Float = 0f,
                          s: OrtSession = hubert!!, dimension: Int = emb, keepRaw: Boolean = false, liveBlockMs: Int = 0): HubertOut {
        // alpha.7: Dimensity NPU HuBERT (only if "HuBERT on NPU" is on and compilation and check both passed)
        // alpha.8: after a single error only this block runs on the CPU and the next one tries the NPU again; only after NPU_FAIL_MAX errors in a row is it closed and the CPU used for this run
        //(12-13, Xiaomi MT6991: one failed invoke while throttled after switching to QQ; the whole run fell back to the CPU and couldn't keep up, 1748 ms / 35 dropped blocks)
        val mh = mtkHub
        val hubT0 = System.nanoTime()
        val npuFlat = if (mh != null && s === hubert && mh.dim == dimension && x.size == mh.n) runCatching { mh.run(x) }
            .onSuccess { hubNpuFails.set(0); if (liveBlockMs > 0) noteNpuSlow(true, mh, (System.nanoTime() - hubT0) / 1_000_000, liveBlockMs) }
            .onFailure { e ->
                val n = hubNpuFails.incrementAndGet()
                if (n >= NPU_FAIL_MAX) {
                    L.e("live Dimensity NPU HuBERT failed $n times in a row, using the CPU (for this run)", e)
                    if (mtkHub === mh) mtkHub = null
                    runCatching { mh.close() }; hubNpuNote = "HuBERT NPU: failed repeatedly, now on the CPU"
                } else if (n == 1) L.e("live Dimensity NPU HuBERT inference error (no. $n), CPU for this block, NPU again for the next; ${npuFailCtx()}", e)
                else L.w("live Dimensity NPU HuBERT inference error (no. $n in a row, ${e.javaClass.simpleName}: ${e.message}), CPU for this block")
            }.getOrNull() else null
        val flat: FloatArray; val d: Int
        if (npuFlat != null) { flat = npuFlat; d = dimension }
        else {
            val want = (if (dimension == 256) "feat9" else "feat").takeIf { it in s.outputNames } ?: s.outputNames.first()
            val r = ortHubertFlat(s, x, want); flat = r.first; d = r.second
        }
        val t = flat.size / d
        require(flat.size.toLong() == t.toLong() * d) { "unexpected HuBERT output shape" }
        var indexMs = 0L
        val mixed = if (ix != null && rate > 0.01f) {
            val rows = Array(t) { i -> flat.copyOfRange(i * d, (i + 1) * d) }
            val started = System.nanoTime()
            ix.mix(rows, rate).also { indexMs = (System.nanoTime() - started) / 1_000_000 }
        } else null
        val raw = if (keepRaw && mixed != null) packHubertPhone(flat, d, T, dimension) else null
        return HubertOut(packHubertPhone(flat, d, T, dimension, mixed), indexMs, raw)
    }

    /** HuBERT in ORT; returns the flat [T·D] output and D */
    private fun ortHubertFlat(s: OrtSession, x: FloatArray, want: String): Pair<FloatArray, Int> {
        val name = s.inputNames.first()
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(x), longArrayOf(1, x.size.toLong())).use { tin ->
            s.run(mapOf(name to tin), setOf(want)).use { res ->
                val o = res.get(0) as OnnxTensor
                val sh = (o.info as TensorInfo).shape
                val t = sh[1].toInt(); val d = sh[2].toInt()
                val flat = o.floatBuffer.takeCopiedFloats()
                require(flat.size.toLong() == t.toLong() * d) { "unexpected HuBERT output shape" }
                return flat to d
            }
        }
    }

    private val hubOnNpu get() = hubertNpu || mtkHub != null
    private val beside get() = pitchBeside || hubOnNpu && mtkRm == null
    private fun featSum(hub: Long, pitch: Long) = if (beside) maxOf(hub, pitch) else hub + pitch
    private class Heard(val hub: HubertOut, val f0: FloatArray, val hubNs: Long)

    /** Speech analysis and pitch of one window, on the feature thread: at the same time when they don't share a processor (or the user or the speed test chose it), otherwise one after the other */
    private fun listen(x: FloatArray, advance: Int = 0, ix: micmask.core.FaissIvfIndex? = null, rate: Float = 0f, keepRaw: Boolean = false, captureEnd: Long? = null, liveBlockMs: Int = 0): Heard {
        val t = System.nanoTime()
        val job = if (beside) pitchExec.submit(java.util.concurrent.Callable { runF0(x, advance, captureEnd, liveBlockMs) }) else null
        val hub = runCatching { runHubert(x, ix, rate, keepRaw = keepRaw, liveBlockMs = liveBlockMs) }; val ns = System.nanoTime() - t
        if (job == null) return Heard(hub.getOrThrow(), runF0(x, advance, captureEnd, liveBlockMs), ns)
        val f0 = runCatching { awaitNativeWork { job.get() } }   // also when the analysis failed: the next step may close the pitch session
        return Heard(hub.getOrThrow(), f0.getOrElse { throw it.cause ?: it }, ns)
    }

    /** Pitch: depending on the current pitch session go through RMVPE or FCPE, output f0 likewise at 100 frames/s (Hz, 0 = unvoiced), 103 frames for the 1.02 s window */
    private fun runF0(x16: FloatArray, advance: Int = 0, captureEnd: Long? = null, liveBlockMs: Int = 0): FloatArray {
        val p = f0!!
        return if (p.kind == 1) runFcpe(p.s, x16, captureEnd) else runRmvpe(p.s, x16, advance, liveBlockMs)
    }

    /** Load the pitch session: when FCPE is wanted but the file is missing or fails to load, fall back to RMVPE and log a warning */
    private fun openF0(want: Int, mk: (String, String) -> OrtSession): F0 {
        if (want == 1) {
            val r = runCatching {
                if (open(ModelStore.FCPE) == null) throw IllegalStateException("${ModelStore.FCPE} is missing (not imported, or voice changing wasn't restarted after the import)")
                mk("FCPE", ModelStore.FCPE)
            }
            r.getOrNull()?.let { return F0(it, 1) }
            L.w("live FCPE unavailable (${r.exceptionOrNull()?.message ?: r.exceptionOrNull()?.javaClass?.simpleName}), using RMVPE")
        }
        return F0(mk("RMVPE", ModelStore.RMVPE), 0)
    }

    /** Switch the pitch algorithm during voice changing: a background thread builds the new session, then the feature thread swaps out the old one and benchmarks (no stream stop, no HuBERT / synthesizer reload) */
    private fun swapF0Async() {
        val want = f0Want
        Thread({
            val t0 = System.nanoTime()
            var made: F0? = null
            try {
                val th = effF
                // PR #3 merge: the pitch session is also created per the feature pool's CPU affinity (consistent with the feature model in load()), closed with closeOwned to release the session options
                val nf = openF0(want) { _, n ->
                    val f = open(n) ?: throw IllegalStateException("Missing model $n")
                    affinity.featurePool(th) {
                        when (f) { is File -> OrtLoad.create(env, f) { sessionOptions(th, true) }; else -> OrtLoad.create(env, f.toString()) { sessionOptions(th, true) } }
                    }
                }
                made = nf
                if (want != f0Want || retiring) { runCatching { nf.s.closeOwned() }; return@Thread }   // switched back again / the engine is being released
                try {
                    featExec.execute {
                        // retiring is set before release() waits for this thread, so whatever runs after that sees it
                        if (retiring || hubert == null || want != f0Want) {
                            runCatching { nf.s.closeOwned() }
                            if (retiring) L.i("live pitch algorithm hot switch cancelled: the engine is being released (the new one loads ${if (want == 1) "FCPE" else "RMVPE"})")
                            return@execute
                        }
                        val old = f0
                        f0 = nf; f0Tried = want
                        startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }; tooSlow = false   // judged anew
                        runCatching { old?.s?.closeOwned() }
                        runCatching {
                            val z = java.util.Random(7).let { r -> FloatArray(16320) { (r.nextFloat() - 0.5f) * 0.01f } }
                            runF0(z); var t = 0L
                            repeat(3) { val a = System.nanoTime(); runF0(z); t += System.nanoTime() - a }
                            val ms = t / 3_000_000
                            if (benchFeatMs > 0) benchFeatMs = (benchFeatMs - featSum(hubMs, f0Ms) + featSum(hubMs, ms)).coerceAtLeast(1)
                            f0Ms = ms
                            L.i("live pitch algorithm hot switch → ${nf.name}: took ${(System.nanoTime() - t0) / 1_000_000}ms, pitch ${ms}ms, feature total≈${benchFeatMs}ms")
                        }.onFailure { L.e("live benchmark after pitch algorithm hot switch failed", it) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    runCatching { nf.s.closeOwned() }
                    L.i("live pitch algorithm hot switch cancelled: the engine was released (the new one loads ${if (want == 1) "FCPE" else "RMVPE"})")
                }
            } catch (t: Throwable) {
                made?.let { m -> if (f0 !== m) runCatching { m.s.closeOwned() } }
                L.e("live pitch algorithm hot switch failed (keeping ${f0?.name})", t)
            }
        }, "live-f0swap").apply { isDaemon = true; f0Swaps.add(this); start() }
    }

    /** FCPE: Slaney log-mel [1,T,128] → salience [1,T,360] → local_argmax (threshold 0.006) */
    private fun runFcpe(s: OrtSession, x16: FloatArray, captureEnd: Long?): FloatArray {
        val mel = if (captureEnd != null && BLOCK == 30 && CpuPin.qualcomm) {
            val delta = captureEnd - lastFcpeEnd
            val shift = if (lastFcpeEnd > 0 && delta in 1 until WIN48.toLong() && delta % 3L == 0L)
                (delta / 3L).toInt() else 0
            lastFcpeEnd = captureEnd
            streamFcpe.borrowLogMel(x16, shift)
        } else {
            if (captureEnd != null) lastFcpeEnd = 0L
            FcpeMel.logMel(x16)
        }
        val t = FcpeMel.frames(x16.size)
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(mel), longArrayOf(1, t.toLong(), FcpeMel.N_MELS.toLong())).use { tin ->
            s.run(mapOf(s.inputInfo.keys.first() to tin)).use { res ->
                val o = res.get(0) as OnnxTensor
                val sh = (o.info as TensorInfo).shape
                val tt = sh[1].toInt(); val d = sh[2].toInt()
                val all = FloatArray(tt * d); o.floatBuffer.get(all)
                return Fcpe.decode(all, tt)
            }
        }
    }

    private fun runRmvpe(s: OrtSession, x16: FloatArray, advance: Int = 0, liveBlockMs: Int = 0): FloatArray {
        val mel = if (advance > 0) streamMel.logMel(x16, advance) else Mel.logMel(x16)
        val nMels = mel.size
        val frames = mel[0].size
        val (flat, total) = Rmvpe.padMel(mel)
        // alpha.7: Dimensity NPU pitch (if the number of frames matches the graph); closed on errors, then the CPU session for this and later blocks
        val rm = mtkRm
        if (rm != null) {
            if (rm.t == total) {
                // alpha.8: as with HuBERT, closed only after NPU_FAIL_MAX errors in a row
                val rmT0 = System.nanoTime()
                val r = runCatching { rm.run(flat) }.onSuccess { rmNpuFails.set(0); if (liveBlockMs > 0) noteNpuSlow(false, rm, (System.nanoTime() - rmT0) / 1_000_000, liveBlockMs) }.onFailure { e ->
                    val n = rmNpuFails.incrementAndGet()
                    if (n >= NPU_FAIL_MAX) {
                        L.e("live NPU pitch failed $n times in a row, using the CPU (for this run)", e)
                        if (mtkRm === rm) mtkRm = null
                        runCatching { rm.close() }; noteRm("pitch NPU: failed repeatedly, now on the CPU")
                    } else if (n == 1) L.e("live NPU pitch inference error (no. $n), CPU for this block, NPU again for the next; ${npuFailCtx()}", e)
                    else L.w("live NPU pitch inference error (no. $n in a row, ${e.javaClass.simpleName}: ${e.message}), CPU for this block")
                }.getOrNull()
                if (r != null) return Rmvpe.decode(r, frames, 360)
            } else if (mtkRmWarnT != total) { mtkRmWarnT = total; L.w("live Dimensity NPU pitch: ${total} frames here, the graph has ${rm.t}; CPU for this part") }
        }
        val name = s.inputNames.first()
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(flat), longArrayOf(1, nMels.toLong(), total.toLong())).use { tin ->
            s.run(mapOf(name to tin)).use { res ->
                val o = res.get(0) as OnnxTensor
                val d = (o.info as TensorInfo).shape[2].toInt()
                val all = o.floatBuffer.takeCopiedFloats()
                require(all.size.toLong() >= total.toLong() * d) { "RMVPE output too short" }
                return Rmvpe.decode(all, frames, d)
            }
        }
    }

    private fun runNetG(phone: FloatArray, pitch: LongArray, pitchf: FloatArray): FloatArray {
        val s = netG!!
        compatOf(s)?.let { return runCompat(s, it, phone, pitch, pitchf).also { y -> check(RvcReplayClock.validWave(y)) { "invalid output from the compatibility synthesizer" } } }
        parkedVoc?.let { pv ->
            if (voc != null || pv.owner !== s) {
                // The voice was changed / there is another vocoder during the pause after stalls: the paused one isn't used any more
                parkedVoc = null; runCatching { pv.close() }
            } else if (System.nanoTime() >= parkUntilNs) {
                parkedVoc = null; voc = pv; bindHintPools()
                L.i("live vocoder: pause after the stalls is over, trying ${pv.kind} again (next stall pauses it for ${parkBackoffMs / 1000}s)")
            }
        }
        val v = voc
        if (v != null && v.owner === s) {
            if (useResidentOrt) {
                try { return runOrt(s, phone, pitch, pitchf) } catch (e: Exception) {
                    useResidentOrt = false; backendTrial = null
                    bindHintPools()
                    L.w("RVC_BACKEND_TRIAL action=RESTORE active=NEON reason=ort-error ${e.message}")
                }
            }
            val layoutTrial = v.decoderPool?.takeIf { it.separateTrial }
            try {
                val wave = runSplit(v, phone, pitch, pitchf)
                if (v.kind == "NPU" && lastDecMs >= VOC_STALL_MS) noteVocStall(v)
                if (layoutTrial != null && !layoutTrial.separateTrial) {
                    backendTrial = null
                    L.w("RVC_BACKEND_TRIAL action=RESTORE active=NEON fused=${layoutTrial.fusedLayout} reason=layout-error")
                }
                return wave
            } catch (t: Throwable) {
                // The native path errored: this run falls back to the ORT whole graph, sound output is unaffected
                L.e("live vocoder ${v.kind} failed while running, back to the ORT full graph", t)
                if (voc === v) {
                    voc = null
                    if (v.kind == "GPU") { gpuNo = "error"; if (cpuSerial) { serial = true; baseSerial = true } }   // the CPU does both again
                    bindHintPools()
                    runCatching { v.close() }
                }
                profileFault("${v.kind} failed while running, back to ORT")
            }
        }
        return runOrt(s, phone, pitch, pitchf)
    }

    /** alpha.8 (ph-1645, Xiaomi MT6991: the Dimensity NPU vocoder normally takes 47 ms, now and then a single block 2.4–2.8 s, so the backlog passed its limit and speech was dropped). Not an error, so npuretry doesn't cover it */
    private fun noteVocStall(v: VocPath) { synchronized(vocStalls) {
        val now = System.nanoTime()
        while (vocStalls.isNotEmpty() && now - vocStalls.first() > VOC_STALL_WINDOW_MS * 1_000_000) vocStalls.removeFirst()
        vocStalls.addLast(now)
        L.w("live NPU vocoder stall: this block took ${lastDecMs}ms (no. ${vocStalls.size} within ${VOC_STALL_WINDOW_MS / 1000}s); ${npuFailCtx()}")
        if (vocStalls.size < VOC_STALL_MAX || voc !== v) return
        vocStalls.clear()
        voc = null; parkedVoc = v
        parkUntilNs = now + parkBackoffMs * 1_000_000
        L.w("live NPU vocoder stalled $VOC_STALL_MAX times within ${VOC_STALL_WINDOW_MS / 1000}s: paused for ${parkBackoffMs / 1000}s, ORT full graph meanwhile, back on the first block after that")
        parkBackoffMs = minOf(parkBackoffMs * 2, VOC_PARK_MAX_MS)
        bindHintPools()
    } }

    private fun runOrt(s: OrtSession, phone: FloatArray, pitch: LongArray, pitchf: FloatArray): FloatArray {
        withStreamResult(s, phone, pitch, pitchf) { res ->
            val y = (res.get(0) as OnnxTensor).floatBuffer.takeCopiedFloats()
            check(RvcReplayClock.validWave(y)) { "unexpected length or values in the ORT synthesis output" }
            return y
        }
    }

    private data class PreOut(val z: FloatArray, val zl: Int, val har: FloatArray, val cond: FloatArray?)

    private fun preRun(v: VocPath, phone: FloatArray, pitch: LongArray, pitchf: FloatArray): PreOut {
        withStreamResult(v.pre, phone, pitch, pitchf) { res ->
            fun get(n: String): OnnxTensor = res.get(n).orElseThrow { IllegalStateException("the first half of the graph has no output $n") } as OnnxTensor
            val zt = get(v.split.z); val zl = (zt.info as TensorInfo).shape[2].toInt()
            return PreOut(zt.floatBuffer.takeCopiedFloats(), zl, get(v.split.har).floatBuffer.takeCopiedFloats(),
                v.split.cond?.let { get(it).floatBuffer.takeCopiedFloats() })
        }
    }

    private inline fun <R> withStreamResult(s: OrtSession, phone: FloatArray, pitch: LongArray,
            pitchf: FloatArray, read: (OrtSession.Result) -> R): R {
        val buf = RvcSynthInputs.fill(phone, pitch, pitchf)
        val frames = longArrayOf(1, T.toLong())
        OnnxTensor.createTensor(env, buf.phone, longArrayOf(1, T.toLong(), (phone.size / T).toLong())).use { a ->
            OnnxTensor.createTensor(env, buf.pitch, frames).use { b ->
                OnnxTensor.createTensor(env, buf.pitchf, frames).use { c ->
                    return s.run(withPh0(env, s, mapOf("phone" to a, "pitch" to b, "pitchf" to c), ph0Now)).use(read)
                }
            }
        }
    }

    /** ORT first-half graph (z / har / cond) -> NEON / NPU vocoder -> 48k waveform */
    /** [rec]=false: for benchmarking (run in parallel with inference during a hot switch), does not change lastPreMs/lastDecMs, not counted in statistics; the time is written into [ms] (first-half graph, vocoder) */
    private fun runSplit(v: VocPath, phone: FloatArray, pitch: LongArray, pitchf: FloatArray, rec: Boolean = true, ms: LongArray? = null): FloatArray {
        val t0 = System.nanoTime()
        val p = preRun(v, phone, pitch, pitchf)
        val t1 = System.nanoTime()
        val y = v.dec(p.z, p.zl, p.har, p.cond)
        val expected = if (rec && v.owner === netG && !shifting) LEN * UPP else null
        check(RvcReplayClock.validWave(y, expected)) { "unexpected length or values in the ${v.kind} synthesis output" }
        val t2 = System.nanoTime()
        ms?.let { it[0] += (t1 - t0) / 1_000_000; it[1] += (t2 - t1) / 1_000_000 }
        if (!rec) return y
        lastPreMs = (t1 - t0) / 1_000_000; lastDecMs = (t2 - t1) / 1_000_000
        if (running) synchronized(this) { stPre.add(lastPreMs); stDec.add(lastDecMs) }
        return y
    }

    /** Split (the model is processed on first use) + first-half graph session; returns null if unsupported */
    private fun splitFor(f: Any?, owner: OrtSession, fullWave: Boolean = false): Pair<NeonVocoder.Split, OrtSession>? {
        if (f !is File) return null
        if (compatOf(owner) != null) return null
        if (!NeonVocoder.available()) { L.w("live vocoder: native library not available (${NeonVocoder.loadError})"); return null }
        val sp = NeonVocoder.prepare(env, f, effS, fullWave) ?: return null
        val pre = affinity.synthPool(effS) { OrtLoad.create(env, sp.pre) {
            sessionOptions(effS).apply {
                // Right after the first-half graph finishes it is the vocoder's turn, so ORT threads should not spin and steal cores
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
        } }
        return sp to pre
    }

    /** SNR from the latest time on this thread that [buildNpu] was rejected because the validation SNR was insufficient (for the grey-zone fallback, rt-overload) */
    private val npuGrey = ThreadLocal<Double?>()
    /** Why this thread's last attempt at the Dimensity NPU vocoder failed (MtkVocoder.lastFail, "error" = exception while preparing); null = worked / not tried */
    private val npuFail = ThreadLocal<String?>()
    /** The tier note's "NPU vocoder not usable" mark: set when the setting is NPU but it fell back to NEON / ORT, cleared once the NPU vocoder is in use (kept when stepping down rewrites the note) */
    @Volatile private var vocFailMark = ""

    /** Dimensity, vocoder set to NPU, and the NPU vocoder itself can't be used (not: failed the comparison): NEON first ([NpuVocFallback]) */
    private fun npuVocFailed(): Boolean = vocoder == 3 && MtkVocoder.supported && NpuVocFallback.failed(npuFail.get())

    /** Grey-zone hint in the summary. The UI recognizes it by "NPU 校验" and shows a line of explanation (V2App) */
    private fun greyNote(snr: Double, kind: String) =
        " (NPU check ${"%.1f".format(snr)} dB, not passed" + (if (kind == "NEON") ", using NEON fp16)" else ", quality may drop)")

    /** NEON fp16 vocoder path */
    private fun buildVoc(f: Any?, owner: OrtSession): VocPath? {
        if (f !is File) return null
        if (!NeonVocoder.fp16Supported()) { L.w("live vocoder: this CPU has no ARMv8.2 fp16 (asimdhp), NEON not used"); return null }
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner) ?: return null
        val dec = try { affinity.synthPool(effS) { NeonVocoder.open(sp.blob, effS, true, fusedNeon) } } catch (e: Throwable) { pre.closeOwned(); throw e }
        L.i("live NEON vocoder ready ${f.name}: ${dec.desc}, merged computation requested=$fusedNeon, took ${(System.nanoTime() - t) / 1_000_000}ms")
        return VocPath(owner, pre, sp, dec.desc, "NEON", { z, zl, h, c -> dec.run(z, zl, h, c) }, { dec.close() }, dec)
    }

    /** Snapdragon NPU vocoder path: the QNN libraries only exist inside the injection process (qnnDir) */
    private fun buildNpu(f: Any?, owner: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray): VocPath? {
        npuGrey.set(null); npuFail.set(null)
        if (mtkOk) return buildMtk(f, owner, ph, pi, pf)
        val dir = runCatching { qnnDir() }.onFailure { L.e("live NPU: failed to get the QNN components", it) }.getOrNull() ?: run { if (vocoder == 3) L.w("live NPU vocoder: no QNN component (import it under Advanced on the AI page) or not supported on this phone"); return null }
        if (f !is File) return null
        if (!QnnVocoder.init(dir)) return null
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner) ?: return null
        try {
            // Run the first-half graph once: get the frame count of z (the NPU graph needs a fixed shape); on first validation use 3 sets of inputs with a fixed seed (same result every time for the same voice)
            val probe = VocPath(owner, pre, sp, "", "probe", { _, _, _, _ -> FloatArray(0) }, {})
            val zl = preRun(probe, ph, pi, pf).zl
            val samples = checkSounds(probe, ph.size, zl)
            var ref: NeonVocoder.Dec? = null
            val dec = try {
                QnnVocoder.open(env, dir, sp, zl, samples) { a, b, c, d ->
                    (ref ?: NeonVocoder.open(sp.blob, effS, false).also { ref = it }).run(a, b, c, d)
                }
            } finally { runCatching { ref?.close() } }
            // alpha.31: when "NPU overload falls back to NEON" is off, the grey-zone SNR is not recorded -> downstream follows alpha.27 logic (no grey-zone judgment)
            if (dec == null) { npuGrey.set(if (npuGreyNeon) QnnVocoder.lastRejectSnr() else null); pre.closeOwned(); return null }
            L.i("live NPU vocoder ready ${f.name}: ${dec.desc}, took ${(System.nanoTime() - t) / 1_000_000}ms")
            return VocPath(owner, pre, sp, dec.desc, "NPU", { a, b, c, d -> dec.run(a, b, c, d) }, { dec.close() })
        } catch (e: Throwable) { pre.closeOwned(); throw e }
    }

    @Volatile private var mtkAutoNoted = false

    /** Dimensity NPU vocoder path (LiteRT, 2.1.4-alpha.7, in testing): only if the vocoder is set to NPU, never in automatic mode */
    private fun buildMtk(f: Any?, owner: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray): VocPath? {
        if (vocoder != 3) {
            if (!mtkAutoNoted) { mtkAutoNoted = true; L.i("live Dimensity NPU vocoder: in testing, only used when Vocoder is set to NPU, not in automatic mode") }
            return null
        }
        if (f !is File) return null
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner, fullWave = true) ?: return null
        try {
            val probe = VocPath(owner, pre, sp, "", "probe", { _, _, _, _ -> FloatArray(0) }, {})
            val zl = preRun(probe, ph, pi, pf).zl
            val samples = checkSounds(probe, ph.size, zl)
            var ref: NeonVocoder.Dec? = null
            val dec = try {
                MtkVocoder.open(sp, zl, samples) { a, b, c, d ->
                    (ref ?: NeonVocoder.open(sp.blob, effS, false).also { ref = it }).run(a, b, c, d)
                }
            } finally { runCatching { ref?.close() } }
            if (dec == null) { npuGrey.set(if (npuGreyNeon) MtkVocoder.lastRejectSnr() else null); npuFail.set(MtkVocoder.lastFail()); pre.closeOwned(); return null }
            L.i("live Dimensity NPU vocoder ready ${f.name}: ${dec.desc}, took ${(System.nanoTime() - t) / 1_000_000}ms")
            return VocPath(owner, pre, sp, dec.desc, "NPU", { a, b, c, d -> dec.run(a, b, c, d) }, { dec.close() })
        } catch (e: Throwable) { pre.closeOwned(); throw e }
    }

    private fun checkSounds(probe: VocPath, n: Int, zl: Int) = checkInputs(n).map { (cp, cpi, cpf) ->
        val o = preRun(probe, cp, cpi, cpf)
        check(o.zl == zl) { "the first half gives a different number of z frames ${o.zl} != $zl" }
        Triple(o.z, o.har, o.cond)
    }

    /** The sound generator on the phone's GPU, any chip ([GpuVocoder]) */
    private fun buildGpu(f: Any?, owner: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray): VocPath? {
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner) ?: run { gpuNo = "voice"; return null }
        var ref: NeonVocoder.Dec? = null
        try {
            val probe = VocPath(owner, pre, sp, "", "probe", { _, _, _, _ -> FloatArray(0) }, {})
            val zl = preRun(probe, ph, pi, pf).zl
            val dec = GpuVocoder.open(sp, zl, { checkSounds(probe, ph.size, zl) }, tryGpu) { a, b, c, d -> (ref ?: NeonVocoder.open(sp.blob, effS, false).also { ref = it }).run(a, b, c, d) }
            if (dec == null) { gpuNo = "sound"; pre.closeOwned(); return null }
            L.i("live GPU vocoder ready: ${dec.desc}, took ${(System.nanoTime() - t) / 1_000_000}ms")
            return VocPath(owner, pre, sp, dec.desc, "GPU", { a, b, c, d -> dec.run(a, b, c, d) }, { dec.close() })
        } catch (e: Throwable) { pre.closeOwned(); throw e } finally { runCatching { ref?.close() } }
    }

    /** NPU and GPU vocoder validation inputs: fixed seed (independent of the voice), 3 sets of different pitch (about 110 / 220 / 330 Hz), reproducible */
    private fun checkInputs(n: Int): List<Triple<FloatArray, LongArray, FloatArray>> =
        listOf(110f, 220f, 330f).mapIndexed { k, hz ->
            val r = java.util.Random(0x4D4D4E50L + k)
            val coarse = (1127.0 * kotlin.math.ln(1 + hz / 700.0)).let { m ->
                val lo = 1127.0 * kotlin.math.ln(1 + 50 / 700.0); val hi = 1127.0 * kotlin.math.ln(1 + 1100 / 700.0)
                ((m - lo) * 254 / (hi - lo) + 1).toLong().coerceIn(1, 255)
            }
            Triple(FloatArray(n) { r.nextFloat() - 0.5f }, LongArray(T) { coarse }, FloatArray(T) { hz })
        }

    private fun runCompat(s: OrtSession, c: Compat, phone: FloatArray, pitch: LongArray, pitchf: FloatArray): FloatArray {
        val d = (phone.size / T).toLong(); val n = T.toLong()
        val buf = RvcSynthInputs.fill(phone, pitch, pitchf)
        val ins = LinkedHashMap<String, OnnxTensor>()
        try {
            ins["feats"] = OnnxTensor.createTensor(env, buf.phone, longArrayOf(1, n, d))
            ins["p_len"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(n)), longArrayOf(1))
            ins["pitch"] = OnnxTensor.createTensor(env, buf.pitch, longArrayOf(1, n))
            ins["pitchf"] = OnnxTensor.createTensor(env, buf.pitchf, longArrayOf(1, n))
            if ("sid" in s.inputNames) ins["sid"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1))
            s.run(ins).use { res ->
                val y = (res.get(0) as OnnxTensor).floatBuffer.takeCopiedFloats()
                val lc = compatFrames
                val seg = y.copyOfRange(maxOf(0, y.size - (lc + 4) * c.hop), y.size)   // take 4 more frames for the filter
                val r = c.to48k(seg)
                val want = lc * UPP
                return if (r.size >= want) r.copyOfRange(r.size - want, r.size) else FloatArray(want - r.size) + r
            }
        } finally { ins.values.forEach { runCatching { it.close() } } }
    }

    @Suppress("unused") private fun rms(x: FloatArray) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
}

/** Quiet PCM is ready. Leave one mixer tick before the remaining audio runs out. */
internal fun rvcSilenceWaitMs(plannedMs: Long, outputSamples: Int?, sampleRate: Int): Long {
    if (plannedMs <= 0 || outputSamples == null) return plannedMs
    return minOf(plannedMs, (outputSamples * 1000L / sampleRate - 10L).coerceAtLeast(0))
}
