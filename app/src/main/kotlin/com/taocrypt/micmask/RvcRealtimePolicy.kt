package com.taocrypt.micmask

/**
 * Speed test, both halves of the AI running: while the phone keeps up (80 % of a block), what counts is the delay, and that is both halves one after the other. Once it doesn't, only keeping up counts.
 * Only for comparing: the two cases are far apart, and 5 % more is 5 % more in both.
 */
internal fun rvcTogetherCost(listen: Long, speak: Long, blockMs: Int, serial: Boolean): Long {
    val busy = if (serial) listen + speak else maxOf(listen, speak)
    return if (busy * 10 <= blockMs * 8L) listen + speak else busy * 100
}

/** Vocoder choice (0 automatic … 4 GPU) with the CPU switched off: an automatic choice goes to a processor that is there ([gpu], [npu] = present and switched on). The NPU first, it was the fastest in every measurement */
internal fun rvcWay(vocoder: Int, cpu: Boolean, gpu: Boolean, npu: Boolean) = if (vocoder != 0 || cpu) vocoder else if (npu) 3 else if (gpu) 4 else 0

/** A GPU the user (or the speed test) chose is kept while it finishes within 80 % of a block: alone it may be slower than the CPU, but then the CPU is free for the listening stage */
internal fun rvcGpuKeepsUp(ms: Long, blockMs: Int) = ms * 10 <= blockMs * 8L

internal fun rvcCanUseNeon(vocoder: Int) = vocoder == 0 || vocoder == 2

/** Both layouts use the same decoder weights. The caller serializes access to the native handle. */
internal class RvcVocoderLayout(requested: Boolean) {
    @Volatile var fused = requested; private set
    @Volatile private var verified = false
    val canCompare get() = fused && verified
    @Volatile var separateTrial = false
        set(value) { field = value && canCompare }

    fun run(infer: (Boolean) -> FloatArray, log: (String) -> Unit): FloatArray {
        if (!fused) return infer(false)
        if (separateTrial) {
            try {
                val wave = infer(false)
                check(wave.all(Float::isFinite)) { "invalid-output" }
                return wave
            } catch (e: IllegalStateException) {
                separateTrial = false
                log("FUSED separate-trial-error=${e.message}")
            }
        }
        // Loading already runs this decoder on the synthesis worker before handing it to live capture.
        val reference = if (verified) null else infer(false)
        val candidate = try { infer(true) } catch (e: IllegalStateException) {
            fused = false
            log("SEPARATE native-error=${e.message}")
            return reference ?: infer(false)
        }
        if ((reference != null && !candidate.contentEquals(reference)) || candidate.any { !it.isFinite() }) {
            fused = false
            log("SEPARATE invalid-output")
            return reference ?: infer(false)
        }
        if (reference != null) {
            verified = true
            log("FUSED matchedSamples=${candidate.size}")
        }
        return candidate
    }
}

/** Only the independent inference pump waits here. Capture and playout keep their own audio clocks. */
internal class RvcBlockOrder {
    class Block(val samples: Int, val waitNs: Long)
    private val capacity = 3
    private val slots = java.util.concurrent.Semaphore(capacity)
    val pending get() = capacity - slots.availablePermits()

    fun acquire(samples: Int): Block {
        require(samples > 0)
        if (slots.tryAcquire()) return Block(samples, 0L)
        val start = System.nanoTime()
        slots.acquire()
        return Block(samples, System.nanoTime() - start)
    }

    /** 27-version scheduling: admits only when fewer than [cap] blocks are in flight; returns null when full (the caller drops the block and pads silence, without waiting for a slot) */
    fun tryAcquire(samples: Int, cap: Int): Block? {
        require(samples > 0)
        if (pending >= cap.coerceIn(1, capacity)) return null
        return if (slots.tryAcquire()) Block(samples, 0L) else null
    }

    fun finish() {
        check(pending > 0)
        slots.release()
    }
}

internal enum class RvcTierStep { NONE, UNCROP, LARGER_MODEL }

/** Applying a live tier can stop inference while its graph reloads. Keep edits local until applied. */
internal data class RvcTierEdit(val selected: Int, val applied: Int = selected) {
    fun choose(tier: Int, defer: Boolean, apply: (Int) -> Unit): RvcTierEdit {
        val next = copy(selected = tier)
        return if (defer) next else next.commit(apply)
    }
    fun commit(apply: (Int) -> Unit): RvcTierEdit {
        if (selected == applied) return this
        apply(selected)
        return copy(applied = selected)
    }
}

/** Access under the engine's recovery lock. */
internal class RvcPressureWindow {
    private val events = ArrayDeque<Long>()
    fun clear() = events.clear()
    fun repeated(now: Long): Boolean {
        events.addLast(now)
        while (now - events.first() > 10_000_000_000L) events.removeFirst()
        if (events.size < 3) return false
        clear()
        return true
    }
}

/** The pump samples the capture FIFO after each admission. A full but draining cold-start FIFO is healthy. */
internal class RvcInputPace(private val rate: Int) {
    init { require(rate > 0) }
    private var block = 0
    private var beginNs = 0L
    private var previousNs = 0L
    private var startDepth = 0
    private var startLost = 0L
    private var intervals = 0
    private var late = 0
    var elapsedMs = 0L; private set
    var growthSamples = 0L; private set

    fun slowing(step: Int, depth: Int, lost: Long, nowNs: Long): Boolean {
        if (depth < step) { block = 0; return false }
        var pressured = false
        if (step == block) {
            val hopNs = step * 1_000_000_000L / rate
            if (nowNs - previousNs > hopNs) late++
            intervals++
            if (intervals == 3) {
                val elapsed = nowNs - beginNs
                elapsedMs = elapsed / 1_000_000L
                growthSamples = (depth - startDepth).toLong() + (lost - startLost)
                // Allow one capture tick of jitter. A single scheduling stall followed by recovery is not sustained.
                pressured = late >= 2 && elapsed > 3 * hopNs + 10_000_000L && growthSamples >= rate / 100
            }
        }
        if (step != block || intervals == 3) {
            block = step
            beginNs = nowNs
            startDepth = depth
            startLost = lost
            intervals = 0
            late = 0
        }
        previousNs = nowNs
        return pressured
    }
}

internal fun nextRvcTier(tier: Int, cropped: Boolean, blockMs: Int, protectStandard: Boolean = false): RvcTierStep = when {
    tier != 0 && tier !in 3..5 && !(tier == 1 && protectStandard) -> RvcTierStep.NONE
    cropped -> RvcTierStep.UNCROP
    blockMs < 500 -> RvcTierStep.LARGER_MODEL
    else -> RvcTierStep.NONE
}

internal fun atLastRvcTier(tier: Int, blockMs: Int, noLargerModel: Boolean) =
    tier == 2 || blockMs >= 500 || noLargerModel

/** Compare completed speech at different hops. A discontinuity breaks the timing window. */
internal class RvcTierTrial(private val sampleRate: Int) {
    data class Rate(val audioMsPerSecond: Long, val lostMsPerSecond: Long, val endNs: Long)
    data class Decision(val keep: Boolean, val before: Rate, val after: Rate?, val reason: String)
    private data class Completion(val id: Long, val ns: Long, val lost: Long)
    private val window = ArrayDeque<Completion>(4)
    @Volatile private var standard: Rate? = null
    private var baseline: Rate? = null
    private var candidateStart = 0L
    private var windows = 0
    val testing get() = baseline != null

    fun reference(nowNs: Long) = standard?.takeIf { nowNs - it.endNs in 0..1_800_000_000L && it.audioMsPerSecond < 1000 }

    fun reset() {
        standard = null
        baseline = null
        candidateStart = 0L
        windows = 0
        window.clear()
    }

    fun begin(before: Rate) { reset(); baseline = before }

    fun observe(id: Long, nowNs: Long, hopMs: Int, lost: Long): Decision? {
        val before = baseline
        if ((before == null) != (hopMs == 300)) return null
        val previous = window.lastOrNull()
        if (previous != null && (id != previous.id + 1 || nowNs <= previous.ns || lost < previous.lost)) {
            window.clear()
            standard = null
        }
        if (window.size == 4) window.removeFirst()
        window.addLast(Completion(id, nowNs, lost))
        if (before != null && candidateStart == 0L) candidateStart = nowNs
        if (window.size < 4) {
            if (before != null && nowNs - candidateStart > 14_000_000L * hopMs) {
                reset()
                return Decision(false, before, null, "insufficient-contiguous-speech")
            }
            return null
        }
        val first = window.first()
        val elapsed = nowNs - first.ns
        val measured = Rate(3L * hopMs * 1_000_000_000L / elapsed,
            ((lost - first.lost).toDouble() * 1e12 / sampleRate / elapsed).toLong(), nowNs)
        if (before == null) { standard = measured; return null }
        val slowerIntervals = window.zipWithNext().count { (a, b) ->
            hopMs * 1_000_000_000L / (b.ns - a.ns) < before.audioMsPerSecond * 95 / 100
        }
        val slower = slowerIntervals >= 2 && measured.audioMsPerSecond < before.audioMsPerSecond * 95 / 100
        val faster = measured.audioMsPerSecond > before.audioMsPerSecond * 105 / 100
        val lossIncreased = measured.lostMsPerSecond > before.lostMsPerSecond
        windows++
        if (!slower && !(faster && !lossIncreased) && windows < 2) {
            window.clear(); window.addLast(Completion(id, nowNs, lost))
            return null
        }
        val keep = faster && !lossIncreased
        val reason = when { keep -> "faster"; slower -> "slower"; lossIncreased -> "capture-loss-increased"; else -> "no-clear-gain" }
        reset()
        return Decision(keep, before, measured, reason)
    }
}

/** A model/tier may change while this capture block is in flight. Both windows end at the same sample. */
internal fun fitRvcOutput(wave: FloatArray, needed: Int): FloatArray = when {
    wave.size == needed -> wave
    wave.size > needed -> wave.copyOfRange(wave.size - needed, wave.size)
    else -> FloatArray(needed).also { wave.copyInto(it, needed - wave.size) }
}

/**
 * Input queue cap (rt-overload, 2026-12-03): PR #3 replaced "drop the block and pad silence when in-flight is full" with [RvcBlockOrder] backpressure + a capture FIFO queue;
 * under thermal throttling the queue grew to 1.5–3 s, and eventually the capture ring (3 s) was overwritten, randomly swallowing about 300 ms of the original sound (RVC_CAPTURE_OVERRUN).
 * Here, once each block is assembled and has obtained an in-flight slot, we look at the capture backlog not yet taken: if it exceeds [MAX_QUEUE_PERMILLE]‰ of the block length, a whole block is dropped from the front
 * (oldest) of the backlog, with a [FADE_MS] ms fade-out / fade-in on each side of the seam, never waiting until the capture ring is overwritten.
 *
 * Why the cap is 1.5 blocks (300 ms block = 450 ms, 500 ms block = 750 ms):
 *  - With a healthy pipeline the pull barely waits, and when a block is assembled the backlog is only one capture callback (10–20 ms); backpressure at 3 blocks in flight occasionally makes the pull wait one more block, so a backlog ≤ 1 block is normal;
 *  - Dropping at 1 block would turn a single spike (GC, core contention; synthesis occasionally 466 ms in the logs) into a broken sentence; at 2 blocks or more users can clearly hear "half a beat behind";
 *  - 1.5 blocks + at most about 2 in flight ≈ 1.1–1.4 s worst-case latency, below the p95 of 1.5–1.8 s measured on alpha.28/29, and far from the 3 s capture ring.
 * No dropping within [GRACE_MS] ms after start (the first block is often slow on a cold start, consistent with alpha.26's "allow 1 more block in the first 2 s").
 * Each drop is a whole block: it pulls latency back under the cap in one go, without repeatedly cutting small pieces (each of which would be a seam).
 */
internal object RvcInputCap {
    const val MAX_QUEUE_PERMILLE = 1500
    const val FADE_MS = 10
    const val GRACE_MS = 2000L

    fun limitSamples(block: Int) = (block.toLong() * MAX_QUEUE_PERMILLE / 1000).toInt()

    /** Returns the number of samples to drop (a multiple of whole blocks), 0 = don't drop. [queued] = samples in the capture FIFO not yet taken */
    fun drop(queued: Int, block: Int, rate: Int, sinceStartMs: Long): Int {
        if (block <= 0 || rate <= 0 || sinceStartMs < GRACE_MS) return 0
        val limit = limitSamples(block)
        if (queued <= limit) return 0
        val fade = rate * FADE_MS / 1000
        var k = ((queued - limit + block - 1) / block).coerceAtLeast(1)
        // Leave fade samples before the seam for the fade-out and at least fade after it for the fade-in
        while (k > 0 && queued - k.toLong() * block < 2L * fade) k--
        return k * block
    }
}

/**
 * NPU vocoder verification gray zone (rt-overload): when QnnVocoder's SNR falls in [LOW_DB, HIGH_DB) and it is judged unusable,
 * don't fall straight back to the ORT int8 whole graph (measured on the host, QDQ dec vs fp32 is only 0.2–13.5 dB); try NEON fp16 first (about 51–55 dB vs fp32):
 * it is used only if the NEON synthesis time measured at load is within budget, otherwise ORT as before. Below [LOW_DB] the original logic is kept (auto follows the benchmark, a specified NPU falls to ORT).
 */
internal object RvcNpuGrey {
    const val LOW_DB = 15.0
    const val HIGH_DB = 20.0
    /** Parallel: synthesis ≤ block length × 75%; serial: feature + synthesis ≤ block length × 90%. Benchmarks at load time are optimistic (cold device, exclusive use), so a 25% margin is left */
    const val NEON_PARALLEL_PERMILLE = 750
    const val NEON_SERIAL_PERMILLE = 900

    enum class Choice { NOT_GREY, NEON, ORT }

    fun grey(snr: Double?) = snr != null && !snr.isNaN() && snr >= LOW_DB && snr < HIGH_DB

    fun keepsUp(neonMs: Long?, featMs: Long, blockMs: Int, serial: Boolean): Boolean {
        if (neonMs == null || neonMs <= 0 || blockMs <= 0) return false
        return if (serial) (featMs + neonMs) * 1000 <= blockMs.toLong() * NEON_SERIAL_PERMILLE
               else neonMs * 1000 <= blockMs.toLong() * NEON_PARALLEL_PERMILLE
    }

    fun choose(snr: Double?, neonMs: Long?, featMs: Long, blockMs: Int, serial: Boolean): Choice = when {
        !grey(snr) -> Choice.NOT_GREY
        keepsUp(neonMs, featMs, blockMs, serial) -> Choice.NEON
        else -> Choice.ORT
    }
}

/**
 * ADPF (PerformanceHint) target (rt-overload): alpha.27/PR #3 set the target to a whole block (300 ms), but the actual critical path is only about 190 ms,
 * so the system sees "1/3 headroom left" and may downclock proactively, and under thermal throttling the headroom gets eaten first. The default is now block length × [TIGHT_PERMILLE]‰:
 * measured feature time p95/p50 ≈ 1.7 (170/294 ms); p95 only just fits within the block when p50 is at 60% of the block length, hence 60% (the 0.6 suggested by the review report).
 * There was no A/B on a real device, so it is revertible: switching it off in Advanced = old behavior (target = whole block).
 */
internal object RvcAdpf {
    const val TIGHT_PERMILLE = 600
    fun targetNs(blockMs: Int, tight: Boolean): Long =
        if (blockMs <= 0) 0L else blockMs * 1_000_000L * (if (tight) TIGHT_PERMILLE else 1000) / 1000
    fun label(tight: Boolean) = if (tight) "block×${TIGHT_PERMILLE / 10}%" else "whole block"
}

/** "Actual vocoder backend" in the every-20-blocks summary (rt-overload): NPU / NEON fp16 / ORT int8 whole graph (qdq) / ORT whole graph (fp32, d8, compat) */
internal fun rvcBackendLabel(vocKind: String?, residentOrt: Boolean, graph: String?): String = when {
    (vocKind == "NPU" || vocKind == "GPU") && !residentOrt -> vocKind
    vocKind == "NEON" && !residentOrt -> "NEON fp16"
    graph != null && graph.endsWith("_qdq.onnx") -> "ORT int8 full graph"
    else -> "ORT full graph"
}

/**
 * Scheduling mode (alpha.31): auto = Dimensity uses PR #3 scheduling (system scheduling + joint benchmark config + backlog / start-up handling + overload protection),
 * other models (Snapdragon etc.) use alpha.27 scheduling (c29129b: pin to big cores, drop blocks by in-flight count, don't read the PR #3 benchmark config, no PR #3 input trimming / start-up buffering on the injection side).
 * For diagnostics: "AI → Advanced → Experimental" can force 27-version / PR #3. The defaults of the items below follow the "scheduling mode actually in effect".
 */
object RvcSched {
    const val AUTO = 0
    const val A27 = 1
    const val PR3 = 2
    private const val MAGIC = 0x5A31

    fun usePr3(mode: Int, mediaTek: Boolean): Boolean = when (mode) { A27 -> false; PR3 -> true; else -> mediaTek }
    fun label(mode: Int): String = when (mode) { A27 -> "v27 scheduling"; PR3 -> "PR #3 scheduling"; else -> "automatic" }
    fun pathLabel(pr3: Boolean): String = if (pr3) "PR #3 scheduling" else "v27 scheduling"
    /** Input backlog handling default: PR #3 path 3 blocks (silence first), 27-version path off (alpha.27 doesn't drop backlog) */
    fun defaultBacklog(pr3: Boolean): Int = if (pr3) RvcBacklog.CAP_3 else RvcBacklog.OFF
    /** ADPF tightened-target default: on for the PR #3 path (60% of block length), off for the 27-version path (whole block, alpha.27 behavior) */
    fun defaultAdpfTight(pr3: Boolean): Boolean = pr3
    /** NPU verification gray-zone fallback to NEON default: on for the PR #3 path, off for the 27-version path (alpha.27 has no such step) */
    fun defaultNpuGrey(pr3: Boolean): Boolean = pr3

    /** One int at the end of the tune Parcel: magic + scheduling mode + backlog handling + NPU fallback to NEON. Old shells don't read it, old apps don't send it → all defaults */
    fun pack(mode: Int, backlog: Int, npuGrey: Boolean): Int =
        (MAGIC shl 16) or ((if (npuGrey) 1 else 0) shl 4) or ((backlog and 3) shl 2) or (mode and 3)
    /** Returns (scheduling mode, backlog handling, NPU fallback to NEON); null if not this format */
    fun unpack(v: Int): Triple<Int, Int, Boolean>? {
        if (v ushr 16 != MAGIC) return null
        val mode = v and 3; val backlog = (v shr 2) and 3
        if (mode > PR3 || !RvcBacklog.valid(backlog)) return null
        return Triple(mode, backlog, (v shr 4) and 1 != 0)
    }
}

/**
 * Input backlog handling (alpha.31, replaces alpha.30's fixed "1.5 blocks drop the oldest" [RvcInputCap]):
 * when the capture backlog exceeds 1.5 blocks ([silenceTrigger]): ① first compress the inter-sentence silence in the backlog (segments below the silence gate and continuous for ≥ [MIN_RUN_MS], keeping [KEEP_MS] at each end), aiming to bring it down to 1 block;
 * ② only if it still exceeds the cap after compressing, drop speech (the oldest whole block in the backlog, seam faded out/in), counted separately and logged.
 * Modes: [OFF] no handling (alpha.27 behavior) / [CAP_1_5] cap 1.5 blocks / [CAP_3] cap 3 blocks (silence first). No handling within [GRACE_MS] of the start.
 */
object RvcBacklog {
    const val OFF = 0
    const val CAP_1_5 = 1
    const val CAP_3 = 2
    const val FADE_MS = 10
    const val GRACE_MS = 2000L
    const val FRAME_MS = 10
    /** Compress only silence segments ≥200 ms (pauses between sentences); short pauses between words are left alone */
    const val MIN_RUN_MS = 200
    /** Keep 60 ms at each end of every silence segment: the compressed pause is at least about 120 ms, so two sentences don't stick together */
    const val KEEP_MS = 60

    /** alpha.8 (ph-1645): while the target app isn't recording, or within [HOLD_AFTER_OPEN_MS] after it opened the mic, the limit for speech is raised to [HOLD_LIMIT_MS] (only silence is compressed, no speech dropped),
     *  so that what was said before the push-to-talk key isn't dropped as the "oldest backlog"; beyond that it is still dropped (to keep the backlog finite) */
    /** Was 2500 with a 3 s input ring: when an MT6991's NPU hung for about 3 s the ring itself was overwritten,
     *  so the wider limit did nothing. Now the ring has [MIC_RING_MS] and the limit is 4 s: one such hang stays below it, with 2 s of ring to spare */
    const val HOLD_LIMIT_MS = 4000
    const val HOLD_AFTER_OPEN_MS = 2000L
    /** Length of the engine's recording ring micRing (was 3 s). Costs about 288 KB more; normally less than one block waits in it, only a hang uses it */
    const val MIC_RING_MS = 6000
    fun holdSamples(rate: Int): Int = rate * HOLD_LIMIT_MS / 1000

    /** How much of the recording made while loading (cold start) is kept: at most 1 s. In System Mic mode while the target app isn't recording yet (voice message button not pressed),
     *  up to [START__HOLD_MS]: nobody hears the output then, and the extra delay is cut when recording starts. A reload still drops everything */
    const val START_KEEP_MS = 1000
    const val START_KEEP_HOLD_MS = 2500
    fun startKeepSamples(first: Boolean, stale: Int, external: Boolean, targetRec: Int, rate: Int): Int {
        if (!first || stale <= 0 || rate <= 0) return 0
        val ms = if (external && targetRec == 0) START_KEEP_HOLD_MS else START_KEEP_MS
        return minOf(stale, rate * ms / 1000)
    }
    /** [rec] number of target recordings (-1 = unknown / doesn't apply); [sinceOpenMs] ms since the mic was last opened (0→≥1), Long.MAX_VALUE if never */
    fun hold(rec: Int, sinceOpenMs: Long): Boolean = rec == 0 || (rec > 0 && sinceOpenMs < HOLD_AFTER_OPEN_MS)

    fun valid(mode: Int) = mode in OFF..CAP_3
    fun label(mode: Int): String = when (mode) { CAP_1_5 -> "1.5 blocks"; CAP_3 -> "3 blocks (silence first only)"; else -> "off" }
    fun limitSamples(mode: Int, block: Int): Int = when (mode) { CAP_1_5 -> block * 3 / 2; CAP_3 -> block * 3; else -> Int.MAX_VALUE }

    /**
     * Backlog threshold at which silence compression starts: 1.5 blocks. With "3 blocks (silence first only)", between 1.5 and 3 blocks only silence is compressed and speech is not dropped; speech is dropped only beyond 3 blocks;
     * with "1.5 blocks" both are 1.5 blocks. (If silence were compressed only at the cap, then when one sentence is longer than the cap the backlog is all speech, no pause can be compressed, and the only option is to drop speech)
     */
    fun silenceTrigger(mode: Int, block: Int): Int = minOf(limitSamples(mode, block), block * 3 / 2)

    /** Amount of silence to compress away (when the backlog exceeds [silenceTrigger], bring it down to 1 block); 0 = no handling */
    fun silenceWant(mode: Int, queued: Int, block: Int, sinceStartMs: Long): Int {
        if (mode == OFF || block <= 0 || sinceStartMs < GRACE_MS || queued <= silenceTrigger(mode, block)) return 0
        return queued - block
    }

    /** The backlog is still [queued] after silence compression: number of speech samples to drop (a multiple of whole blocks); returns 0 if within the cap or there's no room left for fade-in/out */
    fun speechDrop(mode: Int, queued: Int, block: Int, rate: Int, sinceStartMs: Long, hold: Boolean = false): Int {
        if (mode == OFF || block <= 0 || rate <= 0 || sinceStartMs < GRACE_MS) return 0
        val limit = if (hold) maxOf(limitSamples(mode, block), holdSamples(rate)) else limitSamples(mode, block)
        if (queued <= limit) return 0
        val fade = rate * FADE_MS / 1000
        var k = ((queued - limit + block - 1) / block).coerceAtLeast(1)
        while (k > 0 && queued - k.toLong() * block < 2L * fade) k--
        return k * block
    }

    /**
     * Find compressible silence segments in pcm[keepHead, size). Mean-square energy is computed per frame of [frame] samples (dBFS, same basis as the silence gate);
     * for runs of consecutive silent frames with total length ≥ [minRun], the middle part after removing [keep] at each end is cut; the oldest segments are compressed first, with a total not exceeding [want].
     * Returns ascending, non-overlapping [start, end) (pcm indices)
     */
    fun planSilence(pcm: ShortArray, keepHead: Int, want: Int, frame: Int, thresholdDb: Float, minRun: Int, keep: Int): List<IntRange> {
        require(frame > 0 && minRun >= 0 && keep >= 0 && keepHead >= 0)
        if (want <= 0 || pcm.size - keepHead < minRun) return emptyList()
        val thr = Math.pow(10.0, thresholdDb / 10.0) * 32768.0 * 32768.0
        val cuts = ArrayList<IntRange>()
        var left = want
        var pos = keepHead
        var runStart = -1
        fun close(end: Int) {
            if (runStart < 0) return
            val len = end - runStart
            if (len >= minRun && len > 2 * keep && left > 0) {
                val a = runStart + keep
                val b = minOf((end - keep).toLong(), a.toLong() + left).toInt()
                if (b > a) { cuts += a until b; left -= b - a }
            }
            runStart = -1
        }
        while (pos + frame <= pcm.size && left > 0) {
            var e = 0.0
            for (i in pos until pos + frame) { val x = pcm[i].toDouble(); e += x * x }
            if (e / frame < thr) { if (runStart < 0) runStart = pos } else close(pos)
            pos += frame
        }
        close(pos)
        return cuts
    }

    /** Remove [cuts], fading out [fade] samples before each seam and fading in [fade] samples after (seams are in silence; the fade is only to guard against clicks just in case) */
    fun applyCuts(pcm: ShortArray, cuts: List<IntRange>, fade: Int): ShortArray {
        if (cuts.isEmpty()) return pcm
        val removed = cuts.sumOf { it.last - it.first + 1 }
        val out = ShortArray(pcm.size - removed)
        var src = 0; var dst = 0
        val joins = ArrayList<Int>()
        for (c in cuts) {
            val n = c.first - src
            System.arraycopy(pcm, src, out, dst, n); dst += n
            joins += dst
            src = c.last + 1
        }
        System.arraycopy(pcm, src, out, dst, pcm.size - src)
        for (j in joins) {
            for (i in 0 until fade) {
                val o = j - fade + i
                if (o >= 0) out[o] = (out[o] * (fade - i) / (fade + 1)).toShort()
                val p = j + i
                if (p < out.size) out[p] = (out[p] * (i + 1) / (fade + 1)).toShort()
            }
        }
        return out
    }
}

/**
 * alpha.27's in-flight block cap (c29129b pumpLoop, kept as-is for "27-version scheduling"): within 2 s after start, or when there is steady-state headroom, 3 blocks may be in flight, otherwise 2;
 * if in-flight is full, drop this block and pad one block of silence (no queuing for a slot, so latency doesn't keep accumulating)
 */
internal object Rvc27Admit {
    fun cap(sinceStartNs: Long, steadyHeadroom: Boolean): Int = if (sinceStartNs < 2_000_000_000L || steadyHeadroom) 3 else 2
    /** Steady-state headroom: the feature / synthesis medians of the recent window (≥8 blocks) are both no more than 75% of the block length */
    fun headroom(featP50: Long, synP50: Long, samples: Int, blockMs: Int): Boolean =
        samples >= 8 && featP50 <= blockMs * 3 / 4 && synP50 <= blockMs * 3 / 4
}

/**
 * Retention decision when a down-tier trial has "insufficient evidence" (after-211).
 *
 * Background (kadun-0000, Xiaomi 23046PNC9C Dimensity MT6896): the 300 ms tier had synthesis p50≈340 ms, was already over budget and underrunning continuously; after auto stepping down to 500 ms,
 * the user happened not to be speaking continuously, so [RvcTierTrial] couldn't gather 4 consecutive completed blocks, and after 14 block lengths it rolled back to 300 ms with insufficient-contiguous-speech,
 * leaving the device stuck all night on the 300 ms tier that couldn't keep up. Now, at the moment the trial starts, a snapshot of the original tier's over-budget / underrun state is taken: when the trial ends for insufficient evidence
 * and the original tier was already continuously over budget before the trial, it is not rolled back and the larger block length is kept (reason=[REASON]). Findings such as "slower / no benefit / more underruns" still roll back as usual.
 *
 * Decision (only inference blocks at the original tier's block length; blocks skipped for silence don't count):
 *  - Samples: the latest [MAX_BLOCKS] inference blocks within [MAX_AGE_MS], at least [MIN_BLOCKS];
 *  - Over-budget block = critical path (parallel: the slower of feature / synthesis; serial: the sum of both; same basis as "throughput over budget") > block length;
 *  - Continuously over budget: the over-budget block share ≥ [OVER_PERMILLE]‰ (i.e. the critical-path median already exceeds the block length);
 *  - Or: underruns / dropped blocks ≥ [MIN_TROUBLES] times within the last [TROUBLE_WINDOW_MS] ms, and the over-budget block share ≥ [TROUBLE_OVER_PERMILLE]‰.
 */
internal class RvcTierOverload {
    data class Snapshot(val blockMs: Int, val samples: Int, val overBudget: Int, val workP50: Long, val troubles: Int) {
        val overloaded: Boolean get() = overloaded(samples, overBudget, troubles)
        fun line() = "standardBlockMs=$blockMs standardBlocks=$samples standardOverBudget=$overBudget standardWorkP50Ms=$workP50 " +
            "standardTroubles60s=$troubles standardOverloaded=$overloaded"
    }

    companion object {
        const val MAX_BLOCKS = 30
        const val MAX_AGE_MS = 120_000L
        const val MIN_BLOCKS = 8
        const val OVER_PERMILLE = 500
        const val TROUBLE_WINDOW_MS = 60_000L
        const val MIN_TROUBLES = 3
        const val TROUBLE_OVER_PERMILLE = 250
        const val INSUFFICIENT = "insufficient-contiguous-speech"
        const val REASON = "insufficient-speech-standard-overloaded"

        fun overloaded(samples: Int, overBudget: Int, troubles: Int): Boolean =
            samples >= MIN_BLOCKS && (overBudget * 1000L >= samples.toLong() * OVER_PERMILLE ||
                (troubles >= MIN_TROUBLES && overBudget * 1000L >= samples.toLong() * TROUBLE_OVER_PERMILLE))

        /** When the trial ends with [reason] and asks for rollback: true = keep the larger block length */
        fun hold(reason: String, before: Snapshot?): Boolean = reason == INSUFFICIENT && before?.overloaded == true
    }

    private class Done(val ms: Long, val blockMs: Int, val workMs: Long)
    private val blocks = ArrayDeque<Done>()
    private val troubles = ArrayDeque<Long>()

    @Synchronized fun clear() { blocks.clear(); troubles.clear() }

    /** One inference block finished: [workMs] = critical-path time */
    @Synchronized fun block(nowMs: Long, blockMs: Int, workMs: Long) {
        blocks.addLast(Done(nowMs, blockMs, workMs))
        while (blocks.size > 4 * MAX_BLOCKS) blocks.removeFirst()
    }

    /** One underrun / dropped block */
    @Synchronized fun trouble(nowMs: Long) {
        troubles.addLast(nowMs)
        while (troubles.size > 64) troubles.removeFirst()
    }

    /**
     * 2.1.4-alpha.1 (after PR #5): before Dimensity moves from 300 ms to a longer block it requires "sustained overload": capture backlog is growing, or [snapshot] judges overloaded.
     * A few underruns caused by a burst of foreground preemption / cold-start stutter no longer immediately load the longer-block model (the load itself also stutters, and after the switch latency is about 200 ms higher).
     */
    fun canTryLarger(nowMs: Long, blockMs: Int, captureGrowing: Boolean): Boolean =
        captureGrowing || snapshot(nowMs, blockMs).overloaded

    @Synchronized fun snapshot(nowMs: Long, blockMs: Int): Snapshot {
        val recent = blocks.filter { it.blockMs == blockMs && nowMs - it.ms in 0..MAX_AGE_MS }.takeLast(MAX_BLOCKS)
        val works = recent.map { it.workMs }.sorted()
        val p50 = if (works.isEmpty()) 0L else works[works.size / 2]
        val t = troubles.count { nowMs - it in 0..TROUBLE_WINDOW_MS }
        return Snapshot(blockMs, recent.size, recent.count { it.workMs > blockMs }, p50, t)
    }
}

/**
 * Records of successful down-tiering within the same voice-changing session (trial KEEP, or [RvcTierOverload] judged keep) (after-211): [from] = original-tier synthesizer, [to] = synthesizer after down-tiering.
 * The injection service keeps them until the user stops voice changing (or changes voice); when parameters change and the model is reloaded in the meantime, if the auto tier would have picked [from], it directly switches to [to] instead of trying again from 300 ms.
 */
internal data class RvcSessionTier(val from: String, val to: String, val toBlockMs: Int) {
    /** Whether to use [to] instead when this load originally selected [chosen] (auto tier, no benchmark config, not a performance test) */
    fun applies(chosen: String?, tier: Int, fixedProfile: Boolean, force: Boolean, toAvailable: Boolean): Boolean =
        chosen == from && to != from && tier == 0 && !fixedProfile && !force && toAvailable
}

/**
 * mtknpu8: when the automatic tier uses Pro 0.25s right away. The speed test measures alone and warmed up (while running, other threads take their share), so half is kept as headroom:
 * in parallel (features / synthesis in separate threads) the slower stage must be ≤ 50% of the 250 ms block; serially the sum of both ≤ 70%. No change if a value is missing (≤ 0).
 */
internal object RvcAutoCut {
    const val BLOCK_MS = 250
    fun fits(featMs: Long, synMs: Long, serial: Boolean): Boolean {
        if (featMs <= 0 || synMs <= 0) return false
        return if (serial) featMs + synMs <= BLOCK_MS * 7 / 10 else maxOf(featMs, synMs) <= BLOCK_MS / 2
    }
}
