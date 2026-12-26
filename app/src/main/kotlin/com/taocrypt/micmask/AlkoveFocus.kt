package com.taocrypt.micmask

import ai.alkove.Alkove
import ai.alkove.Event
import ai.alkove.Live
import ai.alkove.Models
import ai.alkove.Voiceprint
import java.io.File

/**
 * Voiceprint focus (Alkove Focus, shell-process side): in every mode but AI in InjectorService's live loop, before the voice changer / speech recogniser (through FocusFeed);
 * in AI mode in LiveRvc.pumpLoop, after io.pull and before the history window / input noise reduction / voiceprint gate / RVC,
 * the 48 kHz mono PCM is run through ai.alkove.Live (Focus + Cue + Timbre), keeping only the enrolled voice (when not enrolled, the nearest, loudest voice).
 * The design draws on the Alkove integration proposal forwarded by a user (alkove-micmask.patch), rewritten to fit the current state of this repository.
 *
 *  - Fixed parameters: gate=false (PCM goes to RVC continuously), normalize=false (levels unchanged), sleep=true (Focus/Cue sleep after 2 s of silence).
 *  - Inside Live: 48k → 16k (windowed sinc, real-time mode lags half a window = 12 samples at 48k) → Focus runs per hop of 256 samples (16 ms)
 *    (Focus itself lags 256 samples) → 16k → 48k (another 12 samples at 16k of lag). Each push yields only the samples that are ready, and the count need not equal the input,
 *    and pumpLoop already accumulates by actual sample count, so nothing is padded and no raw sound is mixed in. Algorithmic latency is about 17–33 ms (depending on how the push aligns with the 16 ms hop, about 25 ms on average).
 *  - Output bandwidth 16 kHz (up to about 7 kHz): RVC's HuBERT / RMVPE extract features at 16 kHz anyway, so the effect on the voice-changing result is small.
 *  - Models are loaded from [dir] (the shell's model directory, sent by the App via TX_LIVE_MODELS); Alkove.configure(dir) points to it and sha256 is verified on load.
 *  - The voiceprint JSON is sent by the App via the tune Parcel and persisted to [dir]/alkove/voiceprint.json; Live reads it from there when created,
 *    and updates while running go through Live.setVoiceprint (taking effect at the next silence). If it cannot be read (a voiceprint from a different Timbre version) it runs as nearest-voice.
 *  - 2.1.1-alpha.6: processing moved to a dedicated thread alkove-focus ([process] only enqueues and takes processed results; live-pump no longer waits synchronously);
 *    if the oldest pending audio is still unprocessed after [TIMEOUT_MS] → that audio is replaced by the raw sound (order preserved, counted as "timeout bypass").
 *  - Load tiers, recoverable (debounced): enrolled [LV_FULL] → when it cannot keep up (processing time > [RT_LIMIT] of audio duration or timeout bypass > 20%) first drops to
 *    not enrolled (nearest voice) [LV_NEAR] → if still not keeping up drops to full bypass [LV_BYPASS]; after a downgrade it cools down for [COOL0_S] seconds before trying to go up one level
 *    (from bypass it just tries; going from not enrolled to enrolled needs load < [UP_LIMIT]), and if it fails to keep up again within 30 s of an upgrade the cooldown doubles (up to [COOL_MAX_S] seconds).
 *    When it cannot keep up, [note] gives a "this device is too slow" hint (shown in the App status line).
 *  - Exception / missing model → this voice-changing run bypasses to raw PCM and logs it; it tries again the next time voice changing starts ([reset]).
 *  - One summary log line every 10 s: processing time p50 / max, real-time load, sleep share, input gain, tier, timeout bypass, bypass reason.
 *
 * Threads: [process] is called only by the live-pump thread (AI) or the live loop (other modes); processing runs on alkove-focus; [configure] on the binder thread; [reset] on the start-up thread.
 * [q] guards the queue and statistics, [lock] guards the Live object.
 */
class AlkoveFocus(private val dir: File) {
    companion object {
        const val SR = 48000
        val NAMES = listOf("focus", "cue", "timbre")
        private const val STAT_NS = 10_000_000_000L
        /** Within one statistics window, processing time above this fraction of the audio duration → judged unable to keep up in real time, drop one tier */
        private const val RT_LIMIT = 0.5
        /** Condition to try upgrading from not enrolled → enrolled: load while not enrolled is below this (enrolled costs about 2–3 times as much) */
        private const val UP_LIMIT = 0.2
        /** A share of timeout-bypassed audio above this within one statistics window also counts as not keeping up */
        private const val TIMEOUT_FRAC = 0.2
        const val TIMEOUT_MS = 150L
        const val COOL0_S = 20
        const val COOL_MAX_S = 160
        const val LV_BYPASS = 0
        const val LV_NEAR = 1
        const val LV_FULL = 2
    }

    /** Voiceprint focus switch (sent by tune). When off, LiveRvc calls [process] only while there is still pending audio (sending it out unchanged) */
    @Volatile var enabled = false; private set

    private val lock = Any()
    @Volatile private var models: Models? = null
    @Volatile private var loading = false
    @Volatile private var loadErr: String? = null
    private var live: Live? = null
    /** Which tier the current Live was built for */
    private var liveLevel = -1
    /** Bypass reason of this voice-changing run (null = working normally); cleared by [reset] */
    @Volatile private var fail: String? = null
    @Volatile private var hasPrint = false
    private var fbuf = FloatArray(4800)

    /** Current tier ([LV_FULL]/[LV_NEAR]/[LV_BYPASS]), changed by load adaptation; the worker rebuilds when it finds a mismatch with Live */
    @Volatile var level = LV_FULL; private set
    /** Hint for the App status line (empty = none): non-empty when this device is too slow */
    @Volatile var note = ""; private set
    /** Number of downgrades in this voice-changing run for failing to keep up in real time (enrolled → nearest voice / → bypass) (reset by [reset]); the speaker fallback uses it to switch to the voiceprint gate */
    @Volatile var perfDrops = 0; private set
    /** Yield to the voiceprint gate on speaker with insufficient compute (set by InjectorService): when true the whole stream bypasses to the raw sound, saving the focus compute */
    @Volatile var yieldToGate = false

    // ---- Queue (guarded by [q])
    private class Chunk(val x: ShortArray, val t: Long, val gen: Int)
    private val q = Object()
    private val inQ = ArrayDeque<Chunk>()
    private val outQ = ArrayDeque<ShortArray>()
    private var cur: Chunk? = null
    private var gen = 0
    private var worker: Thread? = null

    // ---- Statistics (guarded by [q]; processing time is written by the worker, the rest by the pump)
    private val costs = LongArray(4096)
    private var nCost = 0
    private var maxCost = 0L
    private var procNs = 0L
    private var procSamples = 0L
    private var inSamples = 0L
    private var bypassSamples = 0L
    private var timeoutSamples = 0L
    private var timeouts = 0
    private var sleepPushes = 0
    @Volatile private var gainDb = Double.NaN
    private var gainT = 0L
    private var statT = 0L
    private var lastReason: String? = null
    // ---- Tiering (pump thread only)
    private var lvChangeT = 0L
    private var lastUpT = 0L
    private var coolS = COOL0_S

    val printFile: File get() = File(File(dir, "alkove"), "voiceprint.json")

    /**
     * The switch and voiceprint sent by tune. [updatePrint] = the Parcel carried the voiceprint field (an older App does not → the stored voiceprint is left alone);
     * empty [json] = not enrolled (delete the stored one, run as nearest voice).
     */
    fun configure(on: Boolean, json: String?, updatePrint: Boolean) {
        if (updatePrint) {
            val f = printFile
            val old = runCatching { if (f.isFile) f.readText() else null }.getOrNull()
            val j = json?.takeIf { it.isNotBlank() }
            if (j != old) {
                runCatching {
                    if (j == null) f.delete()
                    else { f.parentFile?.mkdirs(); val tmp = File(f.path + ".part"); tmp.writeText(j); f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException("rename ${f.name}") }
                }.onSuccess { L.i("Focus: voiceprint ${if (j == null) "deleted (using nearest voice)" else "saved ${j.length} bytes"} → ${f.path}") }
                    .onFailure { L.e("Focus: failed to write voiceprint to ${f.path}", it) }
                // While running: at the enrolled tier the voiceprint is swapped directly (Alkove applies it at the next silence, no rebuild); on a tier mismatch the worker rebuilds for the new tier
                synchronized(lock) { live?.let { l -> if (liveLevel == LV_FULL) runCatching { l.setVoiceprint(readPrint()) }.onFailure { L.w("Focus: failed to update voiceprint while running: ${it.message}") } else liveLevel = -1 } }
            }
        }
        if (on != enabled) L.i("Voiceprint focus (Alkove) → ${if (on) "on" else "off"}")
        enabled = on
        if (on) { preload(); ensureWorker() } else { synchronized(lock) { live?.let { runCatching { it.close() } }; live = null; liveLevel = -1 }; note = "" }
    }

    /** Called when voice changing starts: discards the previous stream state and queue, clears the bypass reason and resets the tier to the highest; if the model failed to load last time (e.g. it had not arrived yet) tries once more */
    fun reset() {
        synchronized(q) { gen++; inQ.clear(); outQ.clear(); cur = null; clearStats() }
        synchronized(lock) { live?.let { runCatching { it.close() } }; live = null; liveLevel = -1; fail = null }
        if (loadErr != null && models == null) loadErr = null
        statT = 0L; lastReason = null
        level = LV_FULL; lvChangeT = 0L; lastUpT = 0L; coolS = COOL0_S; note = ""; perfDrops = 0
        if (enabled) { preload(); ensureWorker() }
    }

    /** Load the model in the background (read files + sha256 + native init) without occupying the pump thread; [process] bypasses until loading finishes */
    private fun preload() {
        if (models != null || loading || loadErr != null) return
        loading = true
        Thread({
            try {
                if (!Alkove.supported) throw IllegalStateException("this phone's ABI has no Alkove native library (only arm64-v8a / x86_64)")
                val miss = AlkoveStore.FILES.filter { !File(dir, it).isFile }
                if (miss.isNotEmpty()) throw IllegalStateException("models not received: ${miss.joinToString()}")
                val t0 = System.nanoTime()
                Alkove.configure(dir = dir)
                // Offline build: never let Alkove fetch. Its default re-downloads a missing or hash-failing file, and this runs in the shell (uid 2000), which has internet regardless of our manifest
                models = Models.load(NAMES, dir = dir, download = false)
                L.i("Focus: model loaded (Alkove ${Alkove.version}, ${NAMES.joinToString("+")}, took ${(System.nanoTime() - t0) / 1_000_000}ms)")
            } catch (t: Throwable) {
                loadErr = t.message ?: t.javaClass.simpleName
                L.e("Focus: model load failed, this voice-changing run bypasses to the raw sound", t)
            } finally { loading = false }
        }, "alkove-load").start()
    }

    /** Stored voiceprint; none or unreadable (a voiceprint from a different Timbre version) → null, run as nearest voice */
    private fun readPrint(): Voiceprint? {
        val f = printFile
        if (!f.isFile) { hasPrint = false; return null }
        val vp = runCatching { Voiceprint.fromJson(f.readText()) }.onFailure { L.w("Focus: failed to read voiceprint: ${it.message}") }.getOrNull()
        if (vp == null) L.w("Focus: the stored voiceprint does not match the current Timbre version or is corrupt, running as nearest voice; please re-enroll")
        hasPrint = vp != null
        return vp
    }

    private fun ensureWorker() {
        synchronized(q) {
            if (worker?.isAlive == true) return
            worker = Thread({ workLoop() }, "alkove-focus").apply { isDaemon = true; start() }
        }
    }

    /** Processing thread: take a chunk → run it through Live → result into outQ (discarded if it was judged timed out / reset meanwhile) */
    private fun workLoop() {
        runCatching { android.os.Process.setThreadPriority(-16) }.onFailure { runCatching { android.os.Process.setThreadPriority(-10) } }
        while (true) {
            val c: Chunk = synchronized(q) {
                while (inQ.isEmpty()) { try { q.wait(200) } catch (_: InterruptedException) { return } }
                inQ.removeFirst().also { cur = it }
            }
            var y: ShortArray? = null
            var cost = 0L; var slept = false
            try {
                val m = models
                if (m != null && fail == null) synchronized(lock) {
                    val lv = level
                    if (live == null || liveLevel != lv) {
                        live?.let { runCatching { it.close() } }; live = null
                        if (lv != LV_BYPASS) {
                            val vp = if (lv == LV_FULL) readPrint() else { hasPrint = printFile.isFile; null }
                            live = Live(m, SR, gate = false, normalize = false, voiceprint = vp, sleep = true)
                            L.i("Focus: started (dedicated thread; 48k→16k Focus→48k, algorithmic latency about 17–33ms; voiceprint=${if (vp != null) "enrolled" else if (lv == LV_NEAR && hasPrint) "enrolled but using nearest voice (downgraded)" else "not enrolled, using nearest voice"}; gate=off normalize=off sleep=on)")
                        }
                        liveLevel = lv
                    }
                    val l = live
                    if (l != null) {
                        val x = c.x
                        if (fbuf.size < x.size) fbuf = FloatArray(x.size)
                        for (i in x.indices) fbuf[i] = x[i] / 32768f
                        val t0 = System.nanoTime()
                        val (out, ev) = l.push(fbuf, x.size)
                        cost = System.nanoTime() - t0
                        for (e in ev) if (e is Event.Diag && e.code == "idle") L.m("Focus: ${if (e.data["asleep"] == true) "asleep (silence)" else "awake"}")
                        slept = l.sleeping
                        if (t0 - gainT > 1_000_000_000L) { gainT = t0; gainDb = runCatching { l.inputGainDb }.getOrDefault(Double.NaN) }
                        y = ai.alkove.toInt16(out)
                    }
                }
            } catch (t: Throwable) {
                fail = "processing error: ${t.message ?: t.javaClass.simpleName}"
                L.e("Focus: processing error, this voice-changing run now bypasses to the raw sound", t)
                synchronized(lock) { live?.let { runCatching { it.close() } }; live = null; liveLevel = -1 }
            }
            synchronized(q) {
                if (c.gen == gen) {
                    outQ.addLast(y ?: c.x)          // not processed (bypass / error): send the raw sound
                    if (y == null) bypassSamples += c.x.size
                    else {
                        if (nCost < costs.size) costs[nCost++] = cost
                        maxCost = maxOf(maxCost, cost); procNs += cost; procSamples += c.x.size
                        if (slept) sleepPushes++
                    }
                }
                cur = null
            }
        }
    }

    /** There is audio not yet sent out (when focus is turned off, LiveRvc uses this to call [process] once more to send it out) */
    fun pending(): Boolean = synchronized(q) { inQ.isNotEmpty() || outQ.isNotEmpty() || cur != null }

    /**
     * Process a chunk of 48 kHz mono PCM: enqueue it for alkove-focus and return the results already processed (the length may differ from the input, usually about one pull late).
     * When bypassed / off, the remainder of the queue (raw or processed) is sent out in order, followed by the input unchanged. Called only on the live-pump thread.
     */
    fun process(x: ShortArray): ShortArray {
        val now = System.nanoTime()
        if (statT == 0L) statT = now
        val m = models
        val why = when {
            !enabled -> "switched off"
            fail != null -> fail
            loadErr != null -> "couldn't load the model: $loadErr"
            m == null -> if (loading) "loading the model" else "model not loaded"
            level == LV_BYPASS -> "this phone is too slow, bypassed for now"
            yieldToGate -> "on speaker and too slow, using the voiceprint gate instead"
            else -> null
        }
        val parts = ArrayList<ShortArray>(4)
        synchronized(q) {
            inSamples += x.size
            if (why == null) {
                if (x.isNotEmpty()) { inQ.addLast(Chunk(x.copyOf(), now, gen)); q.notifyAll() }
                while (outQ.isNotEmpty()) parts += outQ.removeFirst()
                val oldest = cur ?: inQ.firstOrNull()
                if (oldest != null && oldest.gen == gen && now - oldest.t > TIMEOUT_MS * 1_000_000L) {
                    // Timeout: both in-flight and queued audio switch to the raw sound (the in-flight chunk is discarded when it finishes because gen changed)
                    gen++
                    var n = 0
                    cur?.let { parts += it.x; n += it.x.size }
                    while (inQ.isNotEmpty()) { val c = inQ.removeFirst(); parts += c.x; n += c.x.size }
                    timeouts++; timeoutSamples += n
                }
            } else {
                // Bypass: first send out what remains in the queue in order (processed + in-flight/queued raw sound), then append this chunk's raw sound
                while (outQ.isNotEmpty()) parts += outQ.removeFirst()
                if (cur != null || inQ.isNotEmpty()) {
                    gen++
                    cur?.let { parts += it.x }
                    while (inQ.isNotEmpty()) parts += inQ.removeFirst().x
                }
                parts += x; bypassSamples += x.size
            }
        }
        val r = fail ?: why?.takeIf { enabled }
        // The user switched this on to keep other people out: say so when they get through
        if (enabled && (fail != null || loadErr != null)) note = "声纹聚焦没有工作：旁人的声音没有被去除"
        if (r != lastReason) { if (r != null) L.w("Focus: bypass ($r)") else if (lastReason != null) L.i("Focus: processing resumed"); lastReason = r }
        if (enabled && now - statT >= STAT_NS) { report(now); statT = now }
        return when (parts.size) {
            0 -> ShortArray(0)
            1 -> parts[0]
            else -> { val n = parts.sumOf { it.size }; val y = ShortArray(n); var o = 0; for (p in parts) { System.arraycopy(p, 0, y, o, p.size); o += p.size }; y }
        }
    }

    private fun lvName(lv: Int) = when (lv) { LV_FULL -> "enrolled voice"; LV_NEAR -> "nearest voice"; else -> "bypass" }

    /** 10 s summary + load tiering (pump thread) */
    private fun report(now: Long) {
        val n: Int; val a: LongArray; val load: Double; val audioS: Double; val tFrac: Double
        val mx: Long; val sl: Int; val bp: Long; val tos: Int; val tSamp: Long
        synchronized(q) {
            n = nCost; a = costs.copyOf(n); mx = maxCost; sl = sleepPushes; bp = bypassSamples; tos = timeouts; tSamp = timeoutSamples
            audioS = inSamples.toDouble() / SR
            load = if (procSamples > 0) procNs / 1e9 / (procSamples.toDouble() / SR) else 0.0
            tFrac = if (inSamples > 0) timeoutSamples.toDouble() / inSamples else 0.0
            clearStats()
        }
        val maxLv = if (printFile.isFile) LV_FULL else LV_NEAR
        val lv0 = level
        // ---- Tiering: drop one tier when it cannot keep up; after cooldown try to go up one tier (debounce: if it fails again soon after an upgrade, the cooldown doubles)
        if (fail == null && models != null) {
            val over = (n > 0 && load > RT_LIMIT) || tFrac > TIMEOUT_FRAC
            if (lv0 > maxLv) level = maxLv
            if (over && lv0 > LV_BYPASS) {
                val to = if (lv0 == LV_FULL && maxLv == LV_FULL) LV_NEAR else LV_BYPASS
                if (lastUpT != 0L && now - lastUpT < 30_000_000_000L) coolS = minOf(coolS * 2, COOL_MAX_S)
                level = to; lvChangeT = now; perfDrops++
                note = "声纹聚焦：本机性能不足，已降级"
                L.w("Focus: cannot keep up in real time (processing takes ${(load * 100).toInt()}% of audio duration, timeout bypass ${(tFrac * 100).toInt()}%) → ${lvName(to)}; retrying in ${coolS}s (device too slow)")
            } else if (!over && level < maxLv && lvChangeT != 0L && now - lvChangeT >= coolS * 1_000_000_000L &&
                (level == LV_BYPASS || load < UP_LIMIT)) {
                val to = level + 1
                L.i("Focus: load dropped (${if (level == LV_BYPASS) "bypassed ${coolS}s" else "load ${(load * 100).toInt()}%"}) → trying to restore to ${lvName(to)}")
                level = to; lvChangeT = now; lastUpT = now
            } else if (!over && lastUpT != 0L && now - lastUpT > 60_000_000_000L) {
                coolS = COOL0_S; lastUpT = 0L
            }
            if (level == maxLv && !over) note = ""
        }
        val head = if (n > 0) {
            a.sort()
            "processing time p50=${"%.2f".format(a[n / 2] / 1e6)}ms max=${"%.2f".format(mx / 1e6)}ms ($n times, real-time load ${(load * 100).toInt()}%, asleep ${sl * 100 / n}%)"
        } else "processing time — (nothing processed in these 10 s)"
        val g = gainDb
        val bpS = if (bp > 0) "bypassed ${bp * 1000 / SR}ms of audio, reason: ${fail ?: lastReason ?: "?"}" else "bypass reason: none"
        L.i("Focus: $head · input gain ${if (g.isNaN()) "?" else "%.1f".format(g)}dB · tier ${lvName(level)}${if (level != lv0) " (${lvName(lv0)} this window)" else ""} · " +
            "timeout bypass $tos times ${tSamp * 1000 / SR}ms · voiceprint=${if (printFile.isFile) "enrolled" else "not enrolled (nearest voice)"} · $bpS · used ${"%.1f".format(audioS)}s of audio")
    }

    private fun clearStats() { nCost = 0; maxCost = 0L; procNs = 0L; procSamples = 0L; inSamples = 0L; bypassSamples = 0L; timeoutSamples = 0L; timeouts = 0; sleepPushes = 0 }
}
