package com.taocrypt.micmask

import micmask.core.Resample3
import micmask.core.SolaPitchShifter
import java.io.File

/**
 * MeanVC2 real-time engine. Run by [LiveRvc] when the voice is a voiceprint voice (the shell received [MeanVc2Stream.SHELL_EMB]):
 * load / start / stop / release all come through LiveRvc, so InjectorService doesn't need two sets.
 *
 * Flow: io.pull (48 kHz, non-blocking) → 3x decimation to 16 kHz → [MeanVc2Stream.process] (one DiT step per 120 ms, in bursts of 0/1/2 steps)
 * → 3x interpolation back to 48 kHz → io.push. The prebuffer at the start is [PRIME_MS] (given to the injection service through onConfig).
 *
 * Underrun fix (vivo 8 Gen3, real phone: the output buffer ran dry in the first 2 s of a session and when speaking again after 10 s of silence; no underruns in between):
 *  - start amount 200 → [PRIME_MS]=300 ms: the output comes in bursts of 0/1/2 blocks (120 ms), and the first steps also have a cold-start peak that 200 ms can't cover;
 *    the injection service uses 300 ms as the lowest prebuffer for MeanVC2 too (it no longer shrinks after 20 s without underruns). Later the trough still goes back to 150 ms in silent parts through "output buffer reclaim", so the delay doesn't grow.
 *  - one warm-up while loading (0.5 s of silence, then reset): the first step of a session no longer pays for the allocations of ORT's first run.
 *  - speaking again after silence: it used to need about 350–400 ms of input after the reset before the first output, while only about 150 ms were left in the buffer → a certain underrun.
 *    Now the last [PREROLL_MS] of input are kept during the pause and fed first (silence) after the reset, so the model is in step at once; the silent output this makes is pushed as usual
 *    (set to 0). If the output buffer is below [PRIME_MS] at that moment, it is first filled with silence up to [PRIME_MS] to cover the computing time of this extra feed; the buffer is not emptied on resume.
 *
 * Silence gate: below the gate inference goes on (keeps the ASR/DiT caches and the rhythm continuous, output times 0); only after [IDLE_RESET_MS] of silence does inference stop,
 * silence is pushed for the length of the input, and the streaming state is reset when speech starts again (about 250 ms more until the first output, absorbed by the backlog trimming of the player).
 * Pitch shift: MeanVC2 already maps the pitch to the range of the target voiceprint; "pitch shift" only transposes the whole 48 kHz output ([SolaPitchShifter], bypassed completely at 0 semitones).
 * Hot voice switch: [swap] gives the new voiceprint to the inference thread, which calls setTarget (runs gtm and resets the streaming state). Against underruns the inference thread keeps the last [SWAP_HIST_MS] of
 * 16 kHz input, feeds it first after the reset, then drops the start of the new output that overlaps what the old stream already gave, and fades in over [SWAP_FADE_MS].
 */
class MeanVc2Live(private val threads: Int) {
    companion object {
        const val SR48 = 48000
        /** At most 20 ms per pull (as in the speed test) */
        const val PULL = 960
        const val IDLE_RESET_MS = 10_000
        const val BLOCK_MS = 120
        /** Prebuffer at the start (playing begins once the output buffer holds this much; also the lower limit of MeanVC2's prebuffer adaptation) */
        const val PRIME_MS = 300
        /** Length of input kept during a silence pause and fed first after the reset when speech starts again (at least the 350–400 ms the first output needs) */
        const val PREROLL_MS = 480
        /** Length of 16 kHz input fed again when the voiceprint is hot-switched */
        const val SWAP_HIST_MS = 640
        /** Fade-in of the new output after a hot switch */
        const val SWAP_FADE_MS = 5

        fun readEmb(f: File): FloatArray {
            val v = f.readText().trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { it.toFloat() }.toFloatArray()
            require(v.size == 256) { "A voiceprint file must hold 256 numbers, this one has ${v.size}" }
            return v
        }
    }

    private var stream: MeanVc2Stream? = null
    private var embKey: String? = null
    @Volatile private var running = false
    private var th: Thread? = null

    // State (for perf / the log)
    @Volatile var steps = 0L; private set
    @Volatile var gatedMs = 0L; private set
    /** Push to talk is waiting ([LiveRvc.pttWarm]) */
    @Volatile var stayWarm = false
    internal val refine = Mv2Steps()
    private val wStep = ArrayDeque<Long>()
    @Volatile private var over = 0L

    val loaded get() = stream != null

    // ---------------------------------------------------------------- high-frequency restoration (BweSr, off by default)
    /** High-frequency model files for live use (set by LiveRvc.mv2Load from the mv2_sr_* the shell received; the app sends them whenever it has them, the switch / engine is up to [bweMode]) */
    @Volatile var bweFiles: Pair<File?, File?> = null to null
    /**
     * Switch / engine of the high-frequency restoration (sent live by the app through TX_LIVE_TUNE; a change takes effect with the next block): 0 off, 1 automatic, 2 LavaSR, 3 NovaSR;
     * -1 = an old app that doesn't send it (it only sent the model files when the switch was on, so treat it as automatic). The precision isn't here: the shell only has the one LavaSR copy, a precision change counts from the next start.
     */
    @Volatile var bweMode: Int = -1
    @Volatile private var bwe: BweSr.Models? = null
    /** Off when the session started and switched on while running: the model loads in the background, then the inference thread takes it in */
    @Volatile private var bweOpening = false
    /** Extra delay of the high-frequency restoration in this session (ms, 0 when off; sample-domain delay + p50 of the waiting inside the call, follows a step down), part of the lag in perf */
    @Volatile private var bweDelayMs = 0L
    private var bweKey: String? = null
    private fun fileKey(f: File?) = f?.let { it.absolutePath + ":" + it.length() + ":" + it.lastModified() } ?: "-"
    /** Open / close the high-frequency models according to [bweFiles] (never during inference). Not loaded while off (saves memory); when switched on while running, [openBweAsync] loads them in the background */
    private fun syncBwe() {
        val (lava, nova) = bweFiles
        val key = fileKey(lava) + "|" + fileKey(nova)
        if (key != bweKey) { runCatching { bwe?.close() }; bwe = null; bweKey = key }
        if (bwe != null || (lava == null && nova == null) || bweMode == 0) return
        bwe = runCatching { BweSr.open(lava, nova) }.onFailure { L.e("MeanVC2 live: high-frequency model failed to load, using plain resampling", it) }.getOrNull()?.takeIf { it.any }
    }
    private fun openBweAsync() {
        val (lava, nova) = bweFiles
        if (bwe != null || bweOpening) return
        if (lava == null && nova == null) { L.w("MeanVC2 live: high-frequency restoration was switched on, but this session didn't get the model file (not imported?); it works from the next start"); return }
        bweOpening = true
        Thread({
            try {
                bwe = runCatching { BweSr.open(lava, nova) }.onFailure { L.e("MeanVC2 live: high-frequency model failed to load, using plain resampling", it) }.getOrNull()?.takeIf { it.any }
                L.i("MeanVC2 live: high-frequency restoration switched on while running, model loaded in the background (${bwe?.desc ?: "failed"})")
            } finally { bweOpening = false }
        }, "bwe-open").apply { isDaemon = true; start() }
    }
    private fun choiceOf(m: Int) = when (m) { 0 -> BweChoice.OFF; 2 -> BweChoice.LAVASR; 3 -> BweChoice.NOVASR; else -> BweChoice.AUTO }
    private fun newStream(m: BweSr.Models, c: BweChoice): BweStream {
        val sr = BweSr.stream(m, c) { msg -> L.w("MeanVC2 live: $msg") }
        val geo = BweSr.geos(m)[sr.level]
        L.i("MeanVC2 live: high-frequency restoration ${if (c == BweChoice.OFF) "off (model loaded, can be switched on while running)" else "on"} (${m.desc}) choice ${c.name}, level ${sr.level.name}, blocks as they come (${geo?.ms ?: "-"}), extra delay ${sr.delayMs}ms + waiting (limit p95+${BweSr.WAIT_PAD_MS.toInt()}ms, ${BweSr.WAIT_MIN_MS.toInt()}–${BweSr.WAIT_MAX_MS.toInt()}ms)")
        return sr
    }

    /** New voiceprint waiting for the inference thread (hot switch) */
    private class Swap(val emb: FloatArray, val key: String, val name: String) { val done = java.util.concurrent.CountDownLatch(1); @Volatile var err: Throwable? = null }
    @Volatile private var pendingSwap: Swap? = null

    private fun keyOf(emb: File) = emb.length().toString() + ":" + emb.lastModified() + ":" + emb.readText().hashCode()

    /**
     * Hot switch of the voiceprint voice while running: the inference thread calls setTarget between two process calls; returns once it is in effect (at most 5 s).
     * Same voiceprint: returns at once; not running: changed on the spot. Throws on failure (the caller falls back to a cold start).
     */
    fun swap(emb: File) {
        val s = checkNotNull(stream) { "MeanVC2 is not loaded" }
        val key = keyOf(emb)
        if (key == embKey) { L.i("MeanVC2 live: hot switch skipped, same voiceprint as now"); return }
        val v = readEmb(emb)
        if (!running) { s.setTarget(v); embKey = key; L.i("MeanVC2 live: not running, voiceprint changed directly (${emb.name})"); return }
        val sw = Swap(v, key, emb.name)
        pendingSwap = sw
        if (!sw.done.await(5, java.util.concurrent.TimeUnit.SECONDS)) { pendingSwap = null; throw IllegalStateException("the inference thread didn't take the new voiceprint within 5 s") }
        sw.err?.let { throw it }
    }

    /** [file] graph name → file; [emb] voiceprint file. If the model is already loaded only the voiceprint changes */
    fun load(file: (String) -> File?, emb: File, onLog: (String) -> Unit) {
        check(!running) { "can't reload while inference is running" }
        val key = keyOf(emb)
        val fresh = stream == null
        val s = stream ?: run {
            onLog("Loading MeanVC2…")
            MeanVc2Stream.load(file, threads).also { L.i("MeanVC2 live: model loaded ${it.loadMs}ms threads $threads") }
        }
        stream = s
        if (key != embKey) {
            s.setTarget(readEmb(emb)); embKey = key
            L.i("MeanVC2 live: target voiceprint set (${emb.name})")
        }
        syncBwe()
        if (fresh) {
            // Warm-up: the first ORT run of each graph allocates memory and picks kernels (884 ms for one step seen at the start of a session on a real phone); done while loading instead
            val t0 = System.nanoTime()
            runCatching { s.process(FloatArray(MeanVc2Stream.SR / 2)) }.onFailure { L.w("MeanVC2 live: warm-up failed (${it.message}), does not matter for use") }
            s.reset()
            L.i("MeanVC2 live: warm-up with 500 ms of silence took ${(System.nanoTime() - t0) / 1_000_000}ms")
            runCatching { speed(1) }.onSuccess { refine.begin(Mv2Steps.fitting(it)) }.onFailure { L.w("MeanVC2 live: couldn't measure the speed (${it.message}), starting with ${refine.now} refinement steps") }
        }
    }

    /** What one piece costs on this phone with 3, 2 and 1 refinement steps (ms), measured on [seconds] of noise. Only the refining model runs once per step, so one run with 3 steps tells all three */
    internal fun speed(seconds: Int): LongArray {
        val s = checkNotNull(stream) { "MeanVC2 is not loaded" }
        check(!running) { "can't measure while inference is running" }
        val rnd = java.util.Random(1); var made = 0
        s.reset(); s.steps = Mv2Steps.MAX
        val t0 = System.nanoTime()
        repeat(seconds * 50) { made += (s.process(FloatArray(MeanVc2Stream.SR / 50) { rnd.nextGaussian().toFloat() * 0.05f }).size + 160) / 1920 }
        val all = (System.nanoTime() - t0) / 1e6; val refining = s.timing[2]
        s.reset()
        return LongArray(Mv2Steps.MAX) { ((all - refining * it / Mv2Steps.MAX) / maxOf(1, made)).toLong() }
            .also { L.i("MeanVC2 live: one ${BLOCK_MS}ms piece takes ${it.joinToString("/")}ms with 3/2/1 refinement steps") }
    }

    fun start(io: LiveRvc.Io, gateDb: () -> Float, semis: () -> Float) {
        val s = checkNotNull(stream) { "MeanVC2 is not loaded" }
        if (running) return
        s.reset(); steps = 0; gatedMs = 0; over = 0; synchronized(wStep) { wStep.clear() }
        refine.begin(); s.steps = refine.now
        running = true
        th = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            try { loop(s, io, gateDb, semis) }
            catch (_: InterruptedException) {}
            catch (t: Throwable) { L.e("MeanVC2 live: exception in the inference thread", t); running = false }
        }, "mv2-live").apply { start() }
        L.i("MeanVC2 live: started (pull every ${PULL * 1000 / SR48}ms, block ${BLOCK_MS}ms, prebuffer ${PRIME_MS}ms, feed after silence ${PREROLL_MS}ms, threads $threads, refinement steps ${refine.now}${if (refine.choice == 0) " (automatic)" else ""}, pitch shift ${semis()} semitones (${SolaPitchShifter.ALGO})")
    }

    private fun loop(s: MeanVc2Stream, io: LiveRvc.Io, gateDb: () -> Float, semis: () -> Float) {
        val down = Resample3.Down(); val up = Resample3.Up()
        // High-frequency restoration: with the model present BweStream replaces up.process (blocks as they come, delay = geometry + waiting inside the call; a background thread runs the model, timeouts step it down and the delay with it).
        // The stream is also built when it starts switched off (choice OFF, plain resampling, delay 0), so it can be switched on within the stream while running
        val m0 = bwe
        val sr = if (m0 != null) newStream(m0, choiceOf(bweMode)) else null
        if (sr == null && bweMode != 0 && (bweFiles.first != null || bweFiles.second != null)) L.w("MeanVC2 live: the high-frequency model could not be loaded, using plain resampling")
        val box = arrayOf(sr)
        try { loopBody(s, io, gateDb, semis, down, up, box) } finally { bweDelayMs = 0; box[0]?.let { L.i("MeanVC2 live: ${it.stats()} (end)"); it.close() } }
    }

    private fun loopBody(s: MeanVc2Stream, io: LiveRvc.Io, gateDb: () -> Float, semis: () -> Float, down: Resample3.Down, up: Resample3.Up, box: Array<BweStream?>) {
        var sr = box[0]
        var lastMode = bweMode
        /** Remaining samples (48 kHz) of the crossfade between the old up and the new stream when BweStream only joins while running */
        var handoff = 0
        // Pitch shift: transposes the whole 48 kHz output (bypassed at 0 semitones)
        val ps = SolaPitchShifter(SR48)
        var lastSemis = Float.NaN
        // For the hot switch: ring with the last SWAP_HIST_MS of 16 kHz input, and the 16 kHz samples fed / given since the last reset
        val histN = MeanVc2Stream.SR * SWAP_HIST_MS / 1000
        val hist16 = FloatArray(histN); var hW = 0; var hFill = 0
        var fed16 = 0L; var out16 = 0L
        /** 48 kHz samples to drop from the start of the new output after a hot switch; fade in afterwards */
        var dropLeft = 0; var fadeLeft = 0
        val fadeN = SR48 * SWAP_FADE_MS / 1000
        var quietMs = 0L
        var idle = false; var warmT = 0L
        var statT = System.nanoTime(); var nCalls = 0; var maxMs = 0L
        // Input ring (48 kHz) during a silence pause, fed first when speech starts again
        val preN = SR48 * PREROLL_MS / 1000
        val pre = FloatArray(preN); var preW = 0; var preFill = 0
        /** Remaining samples (48 kHz) of the output made by that feed (converted silence), set to 0 */
        var muteLeft = 0
        /** Everything the thread computes for the pieces it makes, waiting for sound left out */
        var mark = 0L; var busy = 0L; var made = 0
        while (running) {
            if (mark != 0L) { busy += System.nanoTime() - mark; mark = 0L }
            if (made > 0) {
                val was = s.steps; s.steps = refine.done(busy / 1_000_000, made); busy = 0L; made = 0
                if (s.steps != was) L.i("MeanVC2 live: refinement steps $was → ${s.steps}")
            }
            val raw = io.pull(PULL)
            if (raw.isEmpty()) { Thread.sleep(5); continue }
            val x = FloatArray(raw.size) { raw[it] / 32768f }
            val sv = semis()
            if (sv != lastSemis) {
                ps.setSemis(sv); lastSemis = sv
                val (a, b) = ps.delayRangeMs()
                L.i("MeanVC2 live: pitch shift ${"%.1f".format(sv)} semitones (${SolaPitchShifter.ALGO}${if (b > 0f) ", extra delay ${"%.1f".format(a)}–${"%.1f".format(b)}ms" else ", bypassed"})")
            }
            var swapHist: FloatArray? = null
            pendingSwap?.let { sw ->
                pendingSwap = null
                val t0 = System.nanoTime()
                try {
                    s.setTarget(sw.emb); embKey = sw.key
                    if (!idle) {
                        swapHist = FloatArray(hFill) { hist16[(hW - hFill + it + histN) % histN] }
                        val lag = fed16 - out16
                        dropLeft = ((hFill - lag).coerceAtLeast(0L) * 3).toInt(); fadeLeft = fadeN
                        L.i("MeanVC2 live: voiceprint hot switch (${sw.name}) gtm+reset ${(System.nanoTime() - t0) / 1_000_000}ms, fed again ${hFill * 1000 / MeanVc2Stream.SR}ms, old stream in flight ${lag * 1000 / MeanVc2Stream.SR}ms, dropped from the start of the new output ${dropLeft * 1000 / SR48}ms")
                    } else L.i("MeanVC2 live: voiceprint hot switch (${sw.name}) during a silence pause, the new voiceprint is used when speech starts again")
                    fed16 = 0; out16 = 0; hFill = 0
                } catch (t: Throwable) { sw.err = t; L.e("MeanVC2 live: voiceprint hot switch failed", t) }
                finally { sw.done.countDown() }
            }
            var peak = 0f; var e = 0.0
            for (v in x) { val a = kotlin.math.abs(v); if (a > peak) peak = a; e += v * v }
            val db = if (e <= 0) -120f else (10 * kotlin.math.log10(e / x.size)).toFloat()
            val gate = gateDb()
            val quiet = gate > -80f && db < gate
            val ms = raw.size * 1000L / SR48
            quietMs = if (quiet) quietMs + ms else 0
            if (quiet) gatedMs += ms
            // The switch / engine of the high-frequency restoration changed (TX_LIVE_TUNE): the stream changes with the next block; if it was off at the start and the model isn't loaded, load it in the background first
            val md = bweMode
            if (md != lastMode) {
                L.i("MeanVC2 live: high-frequency setting → ${when (md) { 0 -> "off"; 2 -> "LavaSR"; 3 -> "NovaSR"; else -> "automatic" }} (${if (sr != null) "switching with the next block" else if (md == 0) "was plain resampling anyway" else "loading the model first"})")
                lastMode = md
                if (sr != null) sr.select(choiceOf(md)) else if (md != 0) openBweAsync()
            }
            if (sr == null && md != 0) bwe?.let { m ->
                // The model finished loading in the background: build the stream as OFF first (delay 0, aligned with up), then choose the target; the stream does the off → on alignment itself, and the joint is a 10 ms crossfade with up
                sr = newStream(m, BweChoice.OFF).also { it.select(choiceOf(md)); box[0] = it }
                handoff = BweStream.XF_SMOOTH
            }
            var feed = x
            if (idle && !quiet) {
                idle = false; s.reset(); down.reset(); up.reset(); ps.reset(); sr?.reset(); handoff = 0
                fed16 = 0; out16 = 0; hFill = 0; dropLeft = 0; fadeLeft = 0
                // At the moment speech starts the output buffer (silence was pushed for the length of the input, about 150 ms after the reclaim) is below the start amount → fill it with silence up to it,
                // which covers the computing time of the feed below (about 3–4 steps), so the buffer doesn't run dry on resume
                val q = (io as? LiveRvc.BufferedIo)?.firstSpeechOutputSamples()
                val padN = if (q == null) 0 else (SR48 * PRIME_MS / 1000 - q).coerceAtLeast(0)
                if (padN > 0) io.push(ShortArray(padN))
                // Feed the last PREROLL_MS of input from the pause (silence): the model has enough context right after the reset, the sound lines up with the input and there is no waiting for the first output
                val hist = FloatArray(preFill) { pre[(preW - preFill + it + preN) % preN] }
                feed = hist + x
                // The fed part is the silence before speech; the last 60 ms stay audible, so the start of a word isn't cut when the gate opens a little late
                muteLeft = (hist.size - SR48 * 60 / 1000).coerceAtLeast(0)
                L.i("MeanVC2 live: speech after silence, streaming state reset; fed again ${hist.size * 1000 / SR48}ms, output buffer ${if (q == null) "?" else (q * 1000 / SR48).toString()}ms, silence added ${padN * 1000 / SR48}ms (start amount ${PRIME_MS}ms)")
                preFill = 0
            }
            if (!idle && quietMs >= IDLE_RESET_MS) { idle = true; preFill = 0; L.i("MeanVC2 live: ${IDLE_RESET_MS / 1000}s of silence, inference paused") }
            if (idle) {
                for (v in x) { pre[preW] = v; preW = (preW + 1) % preN }
                preFill = minOf(preN, preFill + x.size)
                io.push(ShortArray(raw.size))
                // One step on silence, thrown away: the first words after a long wait don't meet a cold AI. The state is reset when speech starts
                if (stayWarm && System.nanoTime() - warmT > LiveRvc.WARM_EVERY_NS) { s.process(FloatArray(MeanVc2Stream.SR * BLOCK_MS / 1000)); warmT = System.nanoTime() }
                continue
            }
            val t0 = System.nanoTime(); mark = t0
            val x16 = down.process(feed)
            val in16 = swapHist?.let { it + x16 } ?: x16
            val y16 = s.process(in16)
            fed16 += in16.size; out16 += y16.size
            for (v in x16) { hist16[hW] = v; hW = (hW + 1) % histN }
            hFill = minOf(histN, hFill + x16.size)
            val dt = (System.nanoTime() - t0) / 1_000_000
            if (y16.isEmpty()) continue
            val n = maxOf(1, (y16.size + 160) / 1920)
            steps += n; made = n; nCalls++; if (dt > maxMs) maxMs = dt
            if (dt > BLOCK_MS * n) over++
            synchronized(wStep) { wStep.addLast(dt); while (wStep.size > 30) wStep.removeFirst() }
            var y: FloatArray
            val sr = sr
            if (sr == null) {
                y = up.process(y16)
                if (dropLeft > 0) { val d = minOf(dropLeft, y.size); dropLeft -= d; y = y.copyOfRange(d, y.size) }
                if (dropLeft == 0 && fadeLeft > 0) {
                    var k = 0
                    while (k < y.size && fadeLeft > 0) { y[k] *= (fadeN - fadeLeft + 0.5f) / fadeN; fadeLeft--; k++ }
                }
            } else {
                // High-frequency restoration: dropping / fading in after a hot switch is done on the 16 kHz side (dropLeft and fadeN are multiples of 3), then handed to BweStream
                var z = y16
                if (dropLeft > 0) { val d = minOf(dropLeft / 3, z.size); dropLeft -= d * 3; z = z.copyOfRange(d, z.size) }
                if (dropLeft == 0 && fadeLeft > 0) {
                    val fn = maxOf(1, fadeN / 3); var k = 0
                    while (k < z.size && fadeLeft > 0) { val left = (fadeLeft + 2) / 3; z[k] *= (fn - left + 0.5f) / fn; fadeLeft = maxOf(0, fadeLeft - 3); k++ }
                }
                // After more than 300 ms below the gate this batch is set to 0 (see mute below): switches that make the delay longer are aligned now, the repeated part can't be heard
                y = if (z.isEmpty()) z else sr.process(z, realignOk = quietMs > 300)
                if (handoff > 0 && y.isNotEmpty()) {
                    val a = up.process(z); var k = 0
                    while (k < y.size && handoff > 0) { val w = 1f - (handoff - 0.5f) / BweStream.XF_SMOOTH; y[k] = w * y[k] + (1 - w) * a[k]; handoff--; k++ }
                }
                bweDelayMs = sr.delayMs + sr.waitP50()
            }
            y = ps.process(y)
            if (y.isEmpty()) continue
            val mute = quietMs > 300   // Muted only after more than 300 ms below the gate, so word endings aren't cut
            val m0 = minOf(muteLeft, y.size); muteLeft -= m0   // Set the output of the fed part (converted silence) to 0
            io.push(ShortArray(y.size) { if (mute || it < m0) 0 else (y[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() })
            val now = System.nanoTime()
            if (now - statT > 5_000_000_000L) {
                L.m("MeanVC2 live/5s steps=$steps calls=$nCalls longest=${maxMs}ms over budget total=$over refinement=${s.steps} gated silence total=${gatedMs}ms input=${"%.0f".format(db)}dB" +
                    (if (kotlin.math.abs(lastSemis) >= SolaPitchShifter.EPS) " transposed ${"%.1f".format(lastSemis)} semitones mean extra delay ${"%.1f".format(ps.takeMeanDelayMs())}ms" else "") +
                    (sr?.let { " | " + it.stats() } ?: ""))
                statT = now; nCalls = 0; maxMs = 0
            }
        }
    }

    /**
     * Recording conversion (offline): feeds the whole 48 kHz recording at once, without gate / silence pause / prebuffer, and adds 1 s of silence at the end to flush the blocks in flight.
     * The streaming output lines up with the input sample by sample (the dropping after a hot switch relies on this too), so it is simply cut to the input length.
     * [bwe] not null (high-frequency restoration on): MeanVC2's 16 kHz output is collected first and goes through [BweSr.process] in one piece (LavaSR; on errors NovaSR / plain resampling) to 48 kHz, then transposed.
     */
    fun offline(pcm48: ShortArray, semis: Float, progress: (Float) -> Unit, bwe: BweSr.OfflineFiles? = null): ShortArray {
        val s = checkNotNull(stream) { "MeanVC2 is not loaded" }
        check(!running) { "can't convert a recording while inference is running" }
        if (bwe != null) return offlineBwe(s, pcm48, semis, progress, bwe)
        s.reset()
        val down = Resample3.Down(); val up = Resample3.Up()
        val ps = SolaPitchShifter(SR48).also { it.setSemis(semis) }
        val total = pcm48.size + SR48
        val out = FloatArray(total + SR48)
        var w = 0; var pos = 0
        val t0 = System.nanoTime()
        while (pos < total) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val n = minOf(SR48 / 10, total - pos)
            val x = FloatArray(n) { i -> val j = pos + i; if (j < pcm48.size) pcm48[j] / 32768f else 0f }
            pos += n
            val y16 = s.process(down.process(x))
            if (y16.isNotEmpty()) {
                val y = ps.process(up.process(y16))
                val k = minOf(y.size, out.size - w)
                System.arraycopy(y, 0, out, w, k); w += k
            }
            progress(pos.toFloat() / total)
        }
        s.reset()
        L.i("MeanVC2 recording conversion: input ${pcm48.size * 1000L / SR48}ms, output ${w * 1000L / SR48}ms, took ${(System.nanoTime() - t0) / 1_000_000}ms, pitch shift $semis semitones")
        return ShortArray(pcm48.size) { i -> if (i < w) (out[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort() else 0 }
    }

    private fun offlineBwe(s: MeanVc2Stream, pcm48: ShortArray, semis: Float, progress: (Float) -> Unit, files: BweSr.OfflineFiles): ShortArray {
        s.reset()
        val down = Resample3.Down()
        val total = pcm48.size + SR48
        val y16 = FloatArray(total / 3 + MeanVc2Stream.SR)
        var w = 0; var pos = 0
        val t0 = System.nanoTime()
        while (pos < total) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val n = minOf(SR48 / 10, total - pos)
            val x = FloatArray(n) { i -> val j = pos + i; if (j < pcm48.size) pcm48[j] / 32768f else 0f }
            pos += n
            val y = s.process(down.process(x))
            val k = minOf(y.size, y16.size - w); System.arraycopy(y, 0, y16, w, k); w += k
            progress(0.7f * pos / total)
        }
        s.reset()
        val t1 = System.nanoTime()
        val y48 = BweSr.open(files.lava, files.nova).use { m ->
            L.i("MeanVC2 recording conversion: high-frequency restoration ${m.desc}")
            BweSr.process(y16.copyOf(w), m) { p -> progress(0.7f + 0.3f * p) }
        }
        val t2 = System.nanoTime()
        val ps = SolaPitchShifter(SR48).also { it.setSemis(semis) }
        val out = FloatArray(y48.size + SR48); var ow = 0; var i = 0
        while (i < y48.size) {
            val c = ps.process(y48.copyOfRange(i, minOf(i + SR48 / 10, y48.size)))
            val k = minOf(c.size, out.size - ow); System.arraycopy(c, 0, out, ow, k); ow += k; i += SR48 / 10
        }
        L.i("MeanVC2 recording conversion (high-frequency restoration): input ${pcm48.size * 1000L / SR48}ms, MeanVC2 ${(t1 - t0) / 1_000_000}ms, high-frequency restoration ${(t2 - t1) / 1_000_000}ms (48 kHz output ${y48.size * 1000L / SR48}ms), pitch shift $semis semitones")
        return ShortArray(pcm48.size) { j -> if (j < ow) (out[j].coerceIn(-1f, 1f) * 32767f).toInt().toShort() else 0 }
    }

    fun stop() {
        if (!running) return
        running = false
        th?.interrupt()
        runCatching { th?.join(2000) }
        th = null
        L.i("MeanVC2 live: stopped, $steps steps, over budget $over, gated silence ${gatedMs}ms")
    }

    fun release() { stop(); runCatching { stream?.close() }; stream = null; embKey = null; runCatching { bwe?.close() }; bwe = null; bweKey = null }

    fun perf(): String {
        val l = synchronized(wStep) { wStep.toList().sorted() }
        if (l.isEmpty()) return "blk:$BLOCK_MS;n:0;gated:0;drop:0"
        val p50 = l[(l.size - 1) / 2]; val p95 = l[((l.size - 1) * 0.95).toInt()]
        return "blk:$BLOCK_MS;feat:0;syn:$p50;lag:${p50 + bweDelayMs};fp95:0;sp95:$p95;lp95:${p95 + bweDelayMs};work:$p50;over:$over;n:$steps;drop:0;gated:0;st:${refine.now}${if (refine.slow) ";slow:1" else ""}"
    }
}
