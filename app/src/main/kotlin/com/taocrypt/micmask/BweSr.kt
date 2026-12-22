package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.taocrypt.micmask.OrtLoad.closeOwned
import java.io.File

/**
 * MeanVC2's high-frequency restoration (BWE, 16 kHz → 48 kHz, fills in what is above 8 kHz): settings, model files, sessions. Off by default.
 *
 * Engines: LavaSR v2 (Vocos backbone, non-causal, receptive field about ±27 frames ≈ ±288 ms; fp16 / int8 versions) and NovaSR (very small, 16 kHz wave in, 48 kHz out).
 * Both are by Yatharth Sharma, Apache-2.0; converted to ONNX by MicMask (see NOTICE.md).
 *  - Offline (recording conversion, preview after extracting): [BweOffline] handles the whole recording (long ones in blocks of about 10 s), output 48 kHz.
 *  - Live: [BweStream] replaces the Resample3.Up in MeanVc2Live.loop(); blocks follow MeanVC2's batches of 120 ms,
 *    extra delay = right extension (crossfade + right context) + rounding (sample domain, fixed) + waiting inside the call until the block is done (real time, about the computing time per block, with a limit that adapts to p95).
 *    Defaults (chosen in sandbox tests, see [LAVA_INT8] / [LAVA_FP16] / [NOVA]): LavaSR int8 106 ms + waiting (about 10 ms in the sandbox), fp16 170 ms + about 32 ms,
 *    NovaSR 5 ms + about 14 ms (it used to be 832 ms with fixed blocks);
 *    after [DEGRADE_N] blocks in a row above the waiting limit [WAIT_MAX_MS] it steps down to NovaSR, then to plain resampling, and the delay goes down too (one crossfade, the extra buffer is dropped).
 *
 * Precision "automatic": int8 for live use (RTF 0.016 with one thread in the sandbox), fp16 offline (the highs have an SNR of 15.5 dB against fp32, int8 only 5.2 dB).
 * The models are in sr/ under the MeanVc2Store folder; they are imported by the user and checked ([SET_FP16] / [SET_INT8] / [SET_NOVA], see [Mv2Import]).
 * The shell (live use) gets them as [SHELL_LAVA] / [SHELL_NOVA] whenever they are there (of LavaSR only the version for live use); switch / engine are sent live as [liveMode] through TX_LIVE_TUNE
 * (a change takes effect with the next block); the precision needs another file, so it counts from the next start.
 */
object BweSr {
    enum class Engine { AUTO, LAVASR, NOVASR }
    enum class Prec { AUTO, FP16, INT8 }

    // ---------------------------------------------------------------- blocks for live use (48 kHz samples)
    /**
     * Chosen with a sandbox scan on 2026-12-20 (3 pieces of speech, blocks following the 120 ms batches; above 8 kHz; see the commit message):
     *  - Criterion: "LSD grows by at most 0.5 dB". fp16: LSD against the result for the whole recording with fp16. int8 is quantized dynamically and has a noise floor of about 3.5 dB as soon as the window changes,
     *    so its LSD against the whole recording never reaches 0.5; it uses "how much larger the LSD to fp32 is than for the whole recording with int8" instead.
     *  - Right context: int8 86 ms (+0.20 dB; +0.53 at 65 ms), fp16 150 ms (LSD 0.44 dB; 0.73 at 129 ms).
     *  - The left context only affects the amount of computing: int8 128 ms is as good as 320 ms (+0.19 / +0.20), fp16 256 ms as good as 320 ms (0.44 / 0.44).
     *  - Crossfade 10 ms; ctxL and crossfade+right context have to be multiples of 512 (frame grid).
     */
    val LAVA_INT8 = BweGeo(512, ctxL = 512 * 12, ctxR = 4608 - 480, xf = 480)
    val LAVA_FP16 = BweGeo(512, ctxL = 512 * 24, ctxR = 7680 - 480, xf = 480)
    /** NovaSR: a point of the output only depends on the input about 8–62 samples (48 kHz) before it (measured), so no right context is needed; blocks agree to 1e-4, crossfade 5 ms */
    val NOVA = BweGeo(3, ctxL = 960, ctxR = 0, xf = 240)
    /**
     * Longest wait for a block inside the call: p95 of the last 30 blocks + 15 ms, kept within 10..50 ms (50 ms leaves room for the rest of MeanVC2's 120 ms step).
     * It is only a timeout, the usual wait is the real computing time; in the sandbox 2% of the fp16 blocks timed out with 8 ms on top, none with 15 ms.
     */
    const val WAIT_PAD_MS = 15.0
    const val WAIT_MIN_MS = 10.0
    const val WAIT_MAX_MS = 50.0
    /** Step down after this many blocks in a row above [WAIT_MAX_MS] */
    const val DEGRADE_N = 3
    /**
     * Estimated extra delay for live use (ms) = sample-domain delay + typical wait (sandbox ARM, one thread, p50 per batch: int8 10, fp16 32, NovaSR 14 ms; not measured on a phone),
     * for the texts on the settings page; by engine / precision.
     */
    fun rtDelayMs(e: Engine = Engine.AUTO, p: Prec = Prec.AUTO): Int = when {
        e == Engine.NOVASR -> NOVA.lag * 1000 / BweDsp.SR + 14
        p == Prec.FP16 -> LAVA_FP16.lag * 1000 / BweDsp.SR + 32
        else -> LAVA_INT8.lag * 1000 / BweDsp.SR + 10
    }
    /** The estimate for the default settings (automatic / automatic = LavaSR int8), for the texts on the settings page */
    val RT_DELAY_MS get() = rtDelayMs()

    // ---------------------------------------------------------------- files
    const val SET_FP16 = "sr_lavasr_fp16"
    const val SET_INT8 = "sr_lavasr_int8"
    const val SET_NOVA = "sr_novasr"
    /** Path in the repository (also the path under MeanVc2Store.dir) */
    val PATHS = mapOf(SET_FP16 to "sr/lavasr_v2.fp16.onnx", SET_INT8 to "sr/lavasr_v2.int8.onnx", SET_NOVA to "sr/novasr.onnx")
    /** Names for the shell (live use): of LavaSR only the version for live use */
    const val SHELL_LAVA = "mv2_sr_lavasr.onnx"
    const val SHELL_NOVA = "mv2_sr_novasr.onnx"
    const val SHELL_PREFIX = "mv2_sr_"

    // ---------------------------------------------------------------- settings (app process, prefs "micmask")
    private const val K_ON = "bwe_on"; private const val K_ENG = "bwe_engine"; private const val K_PREC = "bwe_prec"
    fun on(ctx: Context) = Prefs.main(ctx).getBoolean(K_ON, false)
    fun engine(ctx: Context) = Engine.entries.getOrElse(Prefs.main(ctx).getInt(K_ENG, 0)) { Engine.AUTO }
    fun prec(ctx: Context) = Prec.entries.getOrElse(Prefs.main(ctx).getInt(K_PREC, 0)) { Prec.AUTO }
    fun setOn(ctx: Context, v: Boolean) { Prefs.main(ctx).edit().putBoolean(K_ON, v).apply(); L.i("UI high-frequency restoration → ${if (v) "on" else "off"} (${engine(ctx)} / ${prec(ctx)})") }
    fun setEngine(ctx: Context, v: Engine) { Prefs.main(ctx).edit().putInt(K_ENG, v.ordinal).apply(); L.i("UI high-frequency engine → $v") }
    fun setPrec(ctx: Context, v: Prec) { Prefs.main(ctx).edit().putInt(K_PREC, v.ordinal).apply(); L.i("UI high-frequency LavaSR precision → $v") }

    fun liveSet(p: Prec) = if (p == Prec.FP16) SET_FP16 else SET_INT8
    fun offlineSet(p: Prec) = if (p == Prec.INT8) SET_INT8 else SET_FP16
    /** The sets these settings need (live + offline) */
    fun neededSets(e: Engine, p: Prec): List<String> {
        val lava = if (e == Engine.NOVASR) emptyList() else listOf(liveSet(p), offlineSet(p)).distinct()
        val nova = if (e == Engine.LAVASR) emptyList() else listOf(SET_NOVA)
        return lava + nova
    }
    fun missingSets(ctx: Context) = neededSets(engine(ctx), prec(ctx)).filterNot { MeanVc2Store.srReady(ctx, it) }

    /**
     * Names to hand to the shell for live use: everything that is there, whatever the switch and engine say, so switching on or changing the engine while running needs no restart.
     * While switched off the shell doesn't load a session (MeanVc2Live.syncBwe), the copy only takes disk space.
     */
    fun liveNames(ctx: Context): List<String> =
        listOfNotNull(SHELL_LAVA.takeIf { MeanVc2Store.srReady(ctx, liveSet(prec(ctx))) }, SHELL_NOVA.takeIf { MeanVc2Store.srReady(ctx, SET_NOVA) })
    /** Switch / engine for the shell (end of TX_LIVE_TUNE): 0 off, 1 automatic, 2 LavaSR, 3 NovaSR, same as MeanVc2Live.bweMode */
    fun liveMode(ctx: Context): Int = if (!on(ctx)) 0 else 1 + engine(ctx).ordinal
    /** Shell name → local file (for ModelStore.locate; engines in the app process use it too) */
    fun locateShell(ctx: Context, name: String): File? = if (name !in liveNames(ctx)) null else when (name) {
        SHELL_LAVA -> MeanVc2Store.srFile(ctx, liveSet(prec(ctx)))
        SHELL_NOVA -> MeanVc2Store.srFile(ctx, SET_NOVA)
        else -> null
    }

    /** Files for offline use (null while switched off): LavaSR in the offline precision; with the engine on "automatic", NovaSR if LavaSR isn't there */
    class OfflineFiles(val lava: File?, val nova: File?) { override fun toString() = "LavaSR=${lava?.name ?: "-"} NovaSR=${nova?.name ?: "-"}" }
    fun offlineFiles(ctx: Context): OfflineFiles? {
        if (!on(ctx)) return null
        val e = engine(ctx)
        return OfflineFiles(if (e != Engine.NOVASR) MeanVc2Store.srFile(ctx, offlineSet(prec(ctx))) else null,
            if (e != Engine.LAVASR) MeanVc2Store.srFile(ctx, SET_NOVA) else null).takeIf { it.lava != null || it.nova != null }
    }

    // ---------------------------------------------------------------- sessions
    /**
     * The opened models. LavaSR and NovaSR both run on one thread (live use: on the separate bwe-sr thread, so they don't take threads from MeanVC2).
     * fp16 uses BASIC optimisation: with ALL, desktop ORT 1.29 fuses the fp16 subgraph into BiasGelu(fp16), which has no CPU kernel, and creating the session fails (seen in the sandbox).
     */
    class Models(val lava: BweModel?, val nova: BweModel?, private val sessions: List<OrtSession>, val desc: String, val lavaFp16: Boolean = false) : AutoCloseable {
        val any get() = lava != null || nova != null
        fun map(): Map<BweLevel, BweModel> = buildMap { lava?.let { put(BweLevel.LAVASR, it) }; nova?.let { put(BweLevel.NOVASR, it) } }
        /** First choice offline: LavaSR, otherwise NovaSR */
        fun best(): BweModel? = lava ?: nova
        override fun close() { sessions.forEach { runCatching { it.closeOwned() } } }
    }

    fun open(lava: File?, nova: File?): Models {
        val env = OrtEnvironment.getEnvironment()
        val ss = ArrayList<OrtSession>()
        fun mk(f: File): OrtSession = OrtLoad.create(env, f) {
            OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1); setInterOpNumThreads(1)
                setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                setOptimizationLevel(if (f.name.contains("fp16")) OrtSession.SessionOptions.OptLevel.BASIC_OPT else OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
        }.also { ss += it }
        val t0 = System.nanoTime()
        var lm: BweModel? = null; var nm: BweModel? = null
        val errs = ArrayList<String>()
        lava?.takeIf { it.isFile }?.let { f -> runCatching { lm = LavaModel(env, mk(f)) }.onFailure { errs += "LavaSR: ${it.message}"; L.e("High-frequency restoration: LavaSR failed to load (${f.name})", it) } }
        nova?.takeIf { it.isFile }?.let { f -> runCatching { nm = NovaModel(env, mk(f)) }.onFailure { errs += "NovaSR: ${it.message}"; L.e("High-frequency restoration: NovaSR failed to load (${f.name})", it) } }
        val desc = "LavaSR=${if (lm != null) lava!!.name else "-"} NovaSR=${if (nm != null) nova!!.name else "-"}"
        L.i("High-frequency restoration: loaded $desc in ${(System.nanoTime() - t0) / 1_000_000}ms" + if (errs.isEmpty()) "" else " (${errs.joinToString("; ")})")
        return Models(lm, nm, ss, desc, lavaFp16 = lava?.name?.contains("fp16") == true)
    }

    /** Live geometry: LavaSR by precision, NovaSR fixed */
    fun geos(m: Models) = mapOf(BweLevel.LAVASR to (if (m.lavaFp16) LAVA_FP16 else LAVA_INT8), BweLevel.NOVASR to NOVA)
    /** Live stream (48 kHz output; extra delay: [BweStream.delay] + waiting inside the call) */
    fun stream(m: Models, choice: BweChoice = BweChoice.AUTO, log: (String) -> Unit) = BweStream(m.map(), geos(m), DEGRADE_N,
        waitPad = WAIT_PAD_MS, waitMin = WAIT_MIN_MS, waitMax = WAIT_MAX_MS, choice = choice, log = log)

    /** Whole recording (16 kHz → 48 kHz); plain resampling if [m] is null or has no model. When LavaSR fails it falls back to NovaSR, then to plain resampling */
    fun process(pcm16k: FloatArray, m: Models?, progress: (Float) -> Unit = {}): FloatArray {
        val order = listOfNotNull(m?.lava, m?.nova)
        for (model in order) {
            val r = runCatching { BweOffline.process(pcm16k, model, progress) }
            r.getOrNull()?.let { return it }
            val e = r.exceptionOrNull()
            if (e is InterruptedException) throw e
            L.e("High-frequency restoration (whole recording): ${if (model === m?.lava) "LavaSR" else "NovaSR"} failed, one level down", e)
        }
        return BweOffline.process(pcm16k, null, progress)
    }
}
