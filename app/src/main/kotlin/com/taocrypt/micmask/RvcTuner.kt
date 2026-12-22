package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import android.os.Build
import micmask.core.CpuPolicy
import micmask.core.CpuTopology
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException

object RvcTuner {
    data class Result(val winner: RvcProfile?, val report: String)

    /**
     * Version of the benchmark / inference code baseline: add 1 only when code changes that make old benchmark results no longer valid (scheduling, vocoder, block processing, benchmark method).
     * Previously the key carried versionName / versionCode, so every app upgrade forced a full re-benchmark (sidefx fix, after 2.1.1-alpha.28).
     */
    const val CAL_LOGIC = "cal-logic-1"
    /**
     * After "default pin to big cores" was restored (non-Dimensity models without a benchmark config normally pin to big cores): the earlier benchmark configs of these models were never compared with this default baseline,
     * and the benchmark candidates also gained a baseline ([RvcDefaultPin.calBaseline]), so the version is bumped by 1 and old configs are invalidated and re-benchmarked. Dimensity and the cases that normally do not pin cores keep the same version, so their existing configs are still used.
     */
    const val CAL_LOGIC_PINNED = "cal-logic-2"

    /** [defaultPinned] = without a benchmark config this device normally pins to big cores (the result of [RvcDefaultPin.plan]) */
    fun calLogic(defaultPinned: Boolean) = if (defaultPinned) CAL_LOGIC_PINNED else CAL_LOGIC

    /** [rename] not empty: calculate the key with the model name / file name from before the renaming (to move old speed test settings after the synthesizer's standard name changed, see [SynthNames.legacyName]) */
    fun cacheKey(models: Map<String, File>, topology: CpuTopology, settings: String, logic: String = CAL_LOGIC, rename: ((String) -> String)? = null): String {
        val parts = mutableListOf(Build.FINGERPRINT, Build.HARDWARE, Build.MODEL, Build.SUPPORTED_ABIS.joinToString(),
            BuildConfig.APPLICATION_ID, logic,
            OrtEnvironment.getEnvironment().version, "fp16=${NeonVocoder.fp16Supported()}",
            topology.key,
            Runtime.getRuntime().availableProcessors().toString())
        if (Build.VERSION.SDK_INT >= 31) parts += listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
        return RvcProfileCache.key(parts, models, settings, rename)
    }

    fun readCache(dir: File, key: String) = RvcProfileCache.read(dir, key)
    fun writeCache(dir: File, key: String, profile: RvcProfile) = RvcProfileCache.write(dir, key, profile)
    fun forget(dir: File, key: String) = RvcProfileCache.forget(dir, key)

    @JvmOverloads fun benchmark(
        models: Map<String, File>, topology: CpuTopology, allowPin: Boolean, newEngine: () -> LiveRvc,
        cancelled: () -> Boolean, log: (String) -> Unit, progress: RvcTrialProgress? = null,
        defaultPin: RvcDefaultPin.Threads? = null,
    ): Result {
        fun <T> measure(profile: RvcProfile, run: (LiveRvc) -> T): T {
            val engine = newEngine()
            return try {
                engine.configureTrial(profile)
                engine.load({ })
                if (cancelled()) throw CancellationException("the speed test was ended by another action")
                run(engine)
            } finally {
                try {
                    engine.release()
                } catch (e: Exception) {
                    if (e is InterruptedException) Thread.currentThread().interrupt()
                    val reason = "releasing the speed test engine could not be verified: ${e.message}"
                    log("RVC-CAL abort ${profile.label()} $reason")
                    throw CancellationException(reason).also { it.initCause(e) }
                }
            }
        }

        val cores = topology.allowed.size.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors()
        val fast = if (allowPin && topology.supports(CpuPolicy.FAST)) topology.fast.size else 0
        val staged = if (allowPin && topology.supports(CpuPolicy.STAGED))
            topology.pools(CpuPolicy.STAGED).let { it.first.size to it.second.size } else null
        val names = ModelStore.LIVE_NETG_ALL.filter { models[it]?.isFile == true }
        fun stats(p: RvcProfile, r: RvcReplay) =
            "outputBlocks=${r.outputBlocks}/${r.blocks} elapsedMs=${r.elapsedMs} outputSpanMs=${r.outputSpanMs} throughput=${"%.3f".format(Locale.ROOT, r.throughput(p.blockMs))}x " +
                "lagP50Ms=${r.lagP50Ms} lagP95Ms=${r.lagP95Ms} queueP95Ms=${r.queueP95Ms} drops=${r.drops} underruns=${r.underruns} " +
                "pendingAtMixerP95Ms=${r.pendingAtMixerP95Ms ?: "unmeasured"}"
        val (quickCount, replay) = RvcTuning.run(RvcTuning.anchors(names, NeonVocoder.fp16Supported(), cores),
            cores, fast, staged,
            quickTrial = { p -> measure(p) { it.quickTrial() }.also { r ->
                log("RVC-CAL quick ${p.label()} featMs=${r.featMs} synMs=${r.synMs} load=${"%.3f".format(Locale.ROOT, r.load(p))}")
            } },
            replayTrial = { p -> measure(p) { it.replayTrial(cancelled) }.also { r ->
                log("RVC-CAL replay ${p.label()} ${stats(p, r)} ${r.detail}")
            } }, cancelled = cancelled, log = log, progress = progress, capacityBudget = topology.capacityBudget,
            defaultPin = defaultPin.takeIf { fast > 0 })
        val winner = RvcTuning.winner(replay)
        if (winner == null) {
            log("RVC-CAL winner none quick=$quickCount replay=${replay.size}")
            return Result(null, "No settings passed both the continuous-sound and the backlog measurement, so the old ones are kept. $quickCount settings passed the first round, ${replay.size} finished the speech playback.")
        }
        val r = replay.getValue(winner)
        val target = if (r.meetsMixerTarget()) "target reached" else "lowest backlog of the settings with continuous sound, target still missed"
        log("RVC-CAL winner ${winner.label()} ${stats(winner, r)} mixerTargetMs=${RvcTuning.MIXER_TARGET_MS} mixerTargetMet=${r.meetsMixerTarget()}")
        val selected = winner.copy(startupHoldMs = r.acceptedStartupHoldMs)
        log("RVC-CAL startup ${winner.label()} measuredHoldMs=${selected.startupHoldMs ?: "normal"}")
        return Result(selected, "This voice's speed test\n${winner.label()}\n" +
            "block ready to sent p50/p95 ${r.lagP50Ms}/${r.lagP95Ms} ms, output queue p95 ${r.queueP95Ms} ms\n" +
            "backlog before mixing in the speech playback (usual start) p95 ${r.pendingAtMixerP95Ms} ms (target < ${RvcTuning.MIXER_TARGET_MS} ms, $target)\n" +
            "playback throughput ${"%.3f".format(Locale.ROOT, r.throughput(winner.blockMs))}×, dropped blocks ${r.drops}, simulated underruns ${r.underruns}\n" +
            "$quickCount settings passed the first round, ${replay.size} finished the speech playback. The delay from end to end has to be measured with an outside recording." +
            if (r.startupExperiment.isEmpty()) "" else "\n${r.startupExperiment}" +
                (selected.startupHoldMs?.let { " These settings use the measured start; the first underrun brings back the usual pre-buffer." } ?: ""))
    }
}
