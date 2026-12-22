package com.taocrypt.micmask

import micmask.core.Resample3
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The three levels of high-frequency restoration, in the order it steps down */
enum class BweLevel { LAVASR, NOVASR, PLAIN }

/**
 * What the user chose (sent live through TX_LIVE_TUNE, see [BweStream.select]):
 * off = only plain resampling; automatic = LavaSR → NovaSR → plain resampling, stepped down by [BweGuard]; LavaSR / NovaSR = chosen by hand, steps down only from that engine to plain resampling.
 */
enum class BweChoice { OFF, AUTO, LAVASR, NOVASR }

/**
 * A high-frequency model: takes the window of a block (48 kHz wave [win48] and the 16 kHz wave [win16] of the same stretch of time;
 * [win16] is empty when the geometry isn't aligned to 3, which only happens for LavaSR, which doesn't need it) and returns an aligned 48 kHz wave as long as [win48] (only what is above 8 kHz is used).
 */
fun interface BweModel { fun run(win48: FloatArray, win16: FloatArray): FloatArray }

/**
 * High-frequency restoration for live use (pure JVM, no Android / ORT; the models come in through [models]: BweSr passes the ORT ones, the tests fake ones).
 *
 * Use: in place of up.process(y16) in MeanVC2Live.loop(). Each [process] returns 3 × the input samples at 48 kHz, [delay] samples later than the input; the first part is silence.
 *  - Blocks follow the batches ([BweGeo]): MeanVC2 gives one batch per 120 ms, so a fixed block length with some slack in samples is useless: slack smaller than a batch buys no computing time,
 *    the block is still needed within the same call. So each call hands the newly arrived whole frames to a background thread as one block and waits inside the call, because this output needs it.
 *    Delay = geometry [BweGeo.lag] (right extension + rounding, sample domain, fixed) + waiting in real time (about the computing time per block).
 *  - The waiting limit adapts: p95 of the last 30 blocks + [waitPad], within [waitMin]..[waitMax]; when the stream opens, the background thread first runs each model 3 times to get a start value.
 *    A block above the limit comes out as plain resampling (a dropout: the highs fade out within 10 ms, no click) instead of holding up the voice thread.
 *  - Lows: MeanVC2's output brought to 48 kHz by Resample3.Up, only delayed to line up with the highs ([delay]), through the LR4 low-pass; highs through the LR4 high-pass.
 *  - Stepping down: the background thread decides with [BweGuard]; [degradeN] blocks in a row above [waitMax] (or an error) go one level down, LavaSR → NovaSR → plain resampling.
 *    The highs first fade out within 10 ms, then the output timeline jumps forward to the delay of the new level (the extra buffer is dropped, 10 ms crossfade at the jump),
 *    so with NovaSR / plain resampling the delay is lower too.
 *  - Switching by hand ([select], switch / engine changed while running): takes effect at the start of the next [process]. A choice by hand overrides the automatic one: the ladder is rebuilt for it ([BweGuard] starts at the top again,
 *    earlier automatic steps no longer count); "automatic" goes back to the state machine. Switches that make the delay shorter (on → off, LavaSR → NovaSR) take the path above at once;
 *    switches that make it longer (off → on, NovaSR → LavaSR) have to move the output timeline back, which repeats a bit of sound, so they wait until the caller says "this batch will be silenced anyway"
 *    (realignOk of [process]; MeanVC2Live passes gated silence > 300 ms), at most [realignMaxMs], and then move anyway (also with a 10 ms crossfade).
 * With [async]=false the model runs inside [process] (for tests).
 */
class BweStream(
    models: Map<BweLevel, BweModel>,
    /** The geometry of each level (a missing level isn't available) */
    private val geos: Map<BweLevel, BweGeo>,
    private val degradeN: Int = 3,
    private val async: Boolean = true,
    /** Waiting limit: p95 + pad, within min..max (ms) */
    private val waitPad: Double = 15.0,
    private val waitMin: Double = 10.0,
    val waitMax: Double = 50.0,
    /** Typical block length for the warm-up when the stream opens (48 kHz samples, one MeanVC2 batch of 120 ms) */
    warmBlock: Int = 5760,
    /** The choice when the stream opens (change it later with [select]) */
    choice: BweChoice = BweChoice.AUTO,
    /** How long a switch that makes the delay longer waits for silence at most (ms) */
    private val realignMaxMs: Int = 3000,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val models = models.filter { it.key != BweLevel.PLAIN && geos.containsKey(it.key) }
    /** The choice in effect ([select] lands at the start of the next [process]) */
    @Volatile var choice: BweChoice = choice; private set
    private val req = java.util.concurrent.atomic.AtomicReference<BweChoice?>(null)
    /** Reading and writing [guard] always happens in this lock (the background thread reports times, the output thread changes the ladder) */
    private val lock = Any()
    private var guard = BweGuard(ladder(choice), degradeN)
    /** Goes up by 1 when the ladder changes: times reported by blocks submitted before that no longer count for the new ladder */
    private val guardGen = AtomicInteger(0)
    @Volatile var level: BweLevel = guard.level; private set
    /** The level to go to (chosen by hand or by stepping down); if it differs from [level], the switch happens at a block edge */
    @Volatile private var want: BweLevel = level
    @Volatile private var wantSrc = "user"
    /** Whether the current PLAIN is there because the user switched it off (the log then says "off") */
    private var offNow = choice == BweChoice.OFF
    private var geo: BweGeo? = geos[level]?.takeIf { level != BweLevel.PLAIN }
    /** Extra delay (48 kHz samples, sample domain; waiting in real time comes on top, see [stats]) */
    @Volatile var delay: Int = geo?.lag ?: 0; private set
    val delayMs get() = delay * 1000 / BweDsp.SR

    private val up = Resample3.Up()
    private val lr = LinkwitzRiley4()
    private var join = OverlapJoin(geo?.xf ?: 1)
    private val in48 = Hist(); private val in16 = Hist()
    private var cut = 0L                     // Submitted up to here (start of the next block)
    private var outPos = -delay.toLong()     // Position of the next output sample on the input timeline
    private var g = 0f                       // Gain of the highs (0 = plain resampling, 1 = restored)
    private val gStep = 1f / XF_SMOOTH

    /** A block: [a, b); once the background thread is done, seg = the (b-a)+xf samples before joining */
    private class Block(val a: Long, val b: Long, val gen: Int, val t0: Long) {
        @Volatile var seg: FloatArray? = null
        val done = CountDownLatch(1)
    }
    private val queue = ArrayDeque<Block>()
    private var cur: Block? = null
    private var curHf: FloatArray? = null    // The joined highs of the current block (the b-a samples cur covers)
    private var fade: FloatArray? = null     // The previous block's tail when this block is missing (covers its start), used for fading out
    private val inflight = AtomicInteger(0)
    private val gen = AtomicInteger(0)
    private val exec = if (async) Executors.newSingleThreadExecutor { r -> Thread(r, "bwe-sr").apply { isDaemon = true; priority = Thread.NORM_PRIORITY } } else null

    // The jump of a switch (read and written only by the output thread)
    private var pending: BweLevel? = null
    private var pendSrc = "automatic"
    private var jumpLeft = 0
    private var jumpDelta = 0L
    /** How many 48 kHz samples a switch that makes the delay longer has waited for silence */
    private var realignWaited = 0L
    /** Keep at least this much input history (a later switch to a level with a longer delay has to realign from an earlier position and take model windows there) */
    private val keepExtra: Long = geos.values.maxOfOrNull { it.lag + it.ctxL + it.grid }?.toLong() ?: 0L

    // Statistics (for the log)
    @Volatile var blocks = 0L; private set
    @Volatile var misses = 0L; private set
    @Volatile var degrades = 0; private set
    private val times = ArrayDeque<Double>()     // Times of the last 30 blocks on the current level
    private val waits = ArrayDeque<Double>()     // How long the output thread waited inside the call
    @Volatile private var maxMs = 0.0
    @Volatile var waitBudgetMs = waitMax; private set

    init {
        // Warm-up: run each model 3 times on a typical window to get a start value for the waiting limit (and let ORT prepare its kernels, so the first block isn't slow)
        if (exec != null) for ((lv, m) in this.models) {
            val gg = geos[lv] ?: continue
            exec.execute {
                val w = gg.ctxL + warmBlock / gg.grid * gg.grid + gg.right
                val w48 = FloatArray(w); val w16 = if (gg.grid % 3 == 0) FloatArray(w / 3) else EMPTY
                val ts = ArrayList<Double>()
                repeat(3) { val t0 = System.nanoTime(); runCatching { m.run(w48, w16) }; ts += (System.nanoTime() - t0) / 1e6 }
                if (lv == level) { synchronized(times) { ts.drop(1).forEach { times.addLast(it) } }; updateBudget() }
                log("High-frequency restoration: warm-up ${lv.name} window ${w * 1000 / BweDsp.SR}ms × 3: ${ts.joinToString("/") { "%.0f".format(it) }}ms, waiting limit ${"%.0f".format(waitBudgetMs)}ms")
            }
        }
    }

    /** The ladder: an engine chosen by hand only steps down to plain resampling; engines that aren't loaded aren't on it */
    private fun ladder(c: BweChoice): List<BweLevel> = when (c) {
        BweChoice.OFF -> emptyList()
        BweChoice.AUTO -> listOf(BweLevel.LAVASR, BweLevel.NOVASR)
        BweChoice.LAVASR -> listOf(BweLevel.LAVASR)
        BweChoice.NOVASR -> listOf(BweLevel.NOVASR)
    }.filter { it in models } + BweLevel.PLAIN

    /** Sample-domain delay of a level */
    private fun lagOf(l: BweLevel) = geos[l]?.takeIf { l != BweLevel.PLAIN && l in models }?.lag ?: 0
    private fun label(l: BweLevel, off: Boolean) = if (l == BweLevel.PLAIN && off) "off" else l.name

    /**
     * The user changed the switch / engine (any thread, non-blocking): takes effect at the start of the next [process].
     * A choice by hand overrides stepping down (the ladder is rebuilt for it); [BweChoice.AUTO] goes back to the state machine. Nothing happens if it is the same as now.
     */
    fun select(c: BweChoice) { req.set(c) }

    private fun applyChoice(c: BweChoice) {
        if (c == choice) return
        val old = choice
        val missing = when (c) { BweChoice.LAVASR -> BweLevel.LAVASR !in models; BweChoice.NOVASR -> BweLevel.NOVASR !in models; else -> false }
        synchronized(lock) {
            guardGen.incrementAndGet()
            guard = BweGuard(ladder(c), degradeN)
            choice = c
            want = guard.level; wantSrc = "user"
        }
        log("High-frequency restoration: user chose ${old.name} → ${c.name}" + (if (missing) " (${c.name} model not loaded, plain resampling)" else "") +
            (if (want == level && !(level == BweLevel.PLAIN && offNow != (c == BweChoice.OFF))) ", level unchanged (${level.name})" else ", target ${label(want, c == BweChoice.OFF)}"))
        if (want == level) offNow = level == BweLevel.PLAIN && c == BweChoice.OFF
    }

    /** Decide whether to start switching (output thread): [n] = samples of this output */
    private fun decide(realignOk: Boolean, n: Int) {
        val w = want
        if (w == level) { pending = null; realignWaited = 0; return }
        if (pending == w) return
        val inc = lagOf(w) > delay
        val maxWait = realignMaxMs.toLong() * BweDsp.SR / 1000
        if (inc && !realignOk && realignWaited < maxWait) {
            if (realignWaited == 0L) log("High-frequency restoration: ${label(level, offNow)} → ${label(w, choice == BweChoice.OFF)} raises the extra delay from $delayMs to ${lagOf(w) * 1000 / BweDsp.SR}ms, realigning in the next silence (at most ${realignMaxMs / 1000}s)")
            realignWaited += n; pending = null; return
        }
        if (inc && !realignOk) log("High-frequency restoration: no silence within ${realignMaxMs / 1000}s, realigning now")
        pending = w; pendSrc = wantSrc; realignWaited = 0
    }

    /**
     * Input 16 kHz (MeanVC2's output), returns 3 × the input samples at 48 kHz.
     * [realignOk]: this output will be silenced anyway (gated silence of the caller), so a switch that makes the delay longer can happen here (see the class comment).
     */
    fun process(y16: FloatArray, realignOk: Boolean = true): FloatArray {
        req.getAndSet(null)?.let { applyChoice(it) }
        decide(realignOk, y16.size * 3)
        pending?.let { if (g == 0f) jump(it) }
        val y48 = up.process(y16)
        in48.append(y48); in16.append(y16)
        submitNew()
        decide(realignOk, 0)   // The block just submitted may have caused a step down: start fading out with this batch (as in the step-down path)
        val out = FloatArray(y48.size)
        val pend = pending != null
        for (i in out.indices) {
            val p = outPos + i
            var plain = in48.get(p)
            if (jumpLeft > 0) {     // The jump of a switch: crossfade from the old to the new timeline (the new one is ahead when the delay gets shorter, behind when it gets longer)
                val w = 1f - (jumpLeft - 0.5f) / XF_SMOOTH
                plain = w * plain + (1 - w) * in48.get(p - jumpDelta); jumpLeft--
            }
            val hf = hfAt(p)
            val hpIn: Float
            if (hf != null && !hf.isNaN()) {
                val target = if (pend) 0f else 1f
                if (g < target) g = minOf(target, g + gStep) else if (g > target) g = maxOf(target, g - gStep)
                hpIn = g * hf + (1 - g) * plain
            } else {
                // Missing block: fade out over the previous block's tail if there is one; otherwise it is the plain path (g is 0 already)
                val f = fade; val c = cur
                if (f != null && c != null && p - c.a < f.size) {
                    val j = (p - c.a).toInt(); val w = minOf(g, 1f - (j + 0.5f) / f.size).coerceAtLeast(0f)
                    hpIn = w * f[j] + (1 - w) * plain
                    if (j == f.size - 1) g = 0f
                } else { g = 0f; hpIn = plain }
            }
            out[i] = lr.low(plain) + lr.high(hpIn)
        }
        outPos += out.size
        // Keep: what still has to go out, the old timeline the jump's crossfade reads, the start of the next window, and the part a later switch to a longer delay has to go back to
        val gg = geo
        var keepFrom = minOf(outPos, outPos - (if (jumpLeft > 0) jumpDelta else 0L)) - keepExtra
        if (gg != null) keepFrom = minOf(keepFrom, cut - gg.ctxL)
        in48.trim(keepFrom); in16.trim(Math.floorDiv(keepFrom, 3L))
        return out
    }

    /** Submit what has newly arrived as one block */
    private fun submitNew() {
        val gg = geo ?: return
        // Switching while the highs haven't faded out yet (a user's switch is only decided at the start of the call): this batch still needs restoring, or there is nothing to fade
        if (level == BweLevel.PLAIN || (pending != null && g == 0f)) return
        val c = gg.cut(in48.end)
        if (c <= cut) return
        val a = cut; val b = c; cut = c
        if (b <= outPos) return     // The whole block has already gone out, don't compute it
        val my = gen.get()
        val blk = Block(a, b, my, System.nanoTime())
        queue.addLast(blk)
        // The background thread is behind: treat this block as missing (queued but not computed; the highs fade out as usual)
        if (inflight.get() >= 2) { blk.done.countDown(); log("High-frequency restoration: ${inflight.get()} blocks still unfinished in the background, block at [${a * 1000 / BweDsp.SR}ms] skipped"); return }
        val len = (b - a).toInt()
        val s0 = a - gg.ctxL
        val win = gg.ctxL + len + gg.right
        val w48 = in48.copy(s0, win)
        val w16 = if (gg.grid % 3 == 0 && s0 % 3 == 0L) in16.copy(s0 / 3, win / 3) else EMPTY
        val m = models[level]
        val lv = level
        val myG = guardGen.get()
        inflight.incrementAndGet()
        val job = Runnable {
            try {
                if (m != null && gen.get() == my) {
                    val t0 = System.nanoTime()
                    try {
                        val y = m.run(w48, w16)
                        require(y.size == w48.size) { "the model gave ${y.size} samples instead of ${w48.size}" }
                        blk.seg = gg.keep(y, len)
                        val ms = (System.nanoTime() - t0) / 1e6
                        note(ms)
                        synchronized(lock) { if (guardGen.get() == myG) guard.onBlock(ms, waitMax)?.let { nl -> degraded(lv, nl, "$degradeN blocks in a row took longer than ${"%.0f".format(waitMax)}ms (last one ${"%.0f".format(ms)}ms)") } }
                    } catch (t: Throwable) {
                        if (t is InterruptedException) throw t
                        synchronized(lock) { if (guardGen.get() == myG) guard.onError()?.let { nl -> degraded(lv, nl, "error: ${t.message ?: t.javaClass.simpleName}") } }
                    }
                }
            } catch (_: InterruptedException) { Thread.currentThread().interrupt()   // interrupted by close(), leave quietly
            } finally { inflight.decrementAndGet(); blk.done.countDown() }
        }
        if (exec != null) exec.execute(job) else job.run()
    }

    /** The restored highs at p; null where there are none (missing block / plain resampling) */
    private fun hfAt(p: Long): Float? {
        var c = cur
        if (c == null || p >= c.b) {
            // Next block: drop what lies in the past
            c = null; curHf = null; fade = null
            while (queue.isNotEmpty() && queue.first().b <= p) { queue.removeFirst(); join.drop() }
            val nx = queue.firstOrNull()
            if (nx != null && nx.a <= p) {
                queue.removeFirst(); c = nx
                val seg = resolve(nx)
                if (seg != null) curHf = join.add(seg) else { fade = join.miss(); if (nx.gen == gen.get()) misses++ }
            } else join.drop()
            cur = c
        }
        if (c == null) return null
        val h = curHf ?: return null
        return h[(p - c.a).toInt()]
    }

    /** Wait inside the call until the block is done, at most until [waitBudgetMs] after it was submitted */
    private fun resolve(b: Block): FloatArray? {
        if (b.gen != gen.get()) return null
        if (b.done.count > 0) {
            val t0 = System.nanoTime()
            val leftNs = b.t0 + (waitBudgetMs * 1e6).toLong() - t0
            if (leftNs > 0) runCatching { b.done.await(leftNs, TimeUnit.NANOSECONDS) }
            val w = (System.nanoTime() - t0) / 1e6
            synchronized(waits) { waits.addLast(w); while (waits.size > 30) waits.removeFirst() }
        } else synchronized(waits) { waits.addLast(0.0); while (waits.size > 30) waits.removeFirst() }
        return b.seg
    }

    /** Background thread (holding [lock]): the state machine says one level down */
    private fun degraded(from: BweLevel, to: BweLevel, why: String) {
        degrades++
        want = to; wantSrc = "automatic"
        log("High-frequency restoration: stepped down automatically ${from.name} → ${to.name} ($why), voice changing goes on")
    }

    /**
     * The switch lands (the highs have faded to 0): the output timeline moves by the difference of the delays, with a 10 ms crossfade at the jump.
     * Shorter delay: jump forward and drop the extra buffer; longer delay: move back and repeat that part (the caller picks a silent moment, see [decide]).
     */
    private fun jump(to: BweLevel) {
        pending = null
        val ng = geos[to]?.takeIf { to != BweLevel.PLAIN && to in models }
        val nd = ng?.lag ?: 0
        val d = delay - nd
        val oldMs = delayMs
        val from = label(level, offNow)
        val offTo = to == BweLevel.PLAIN && choice == BweChoice.OFF
        gen.incrementAndGet()
        queue.clear(); cur = null; curHf = null; fade = null
        level = to; geo = ng; offNow = offTo
        if (d != 0) { outPos += d; jumpLeft = XF_SMOOTH; jumpDelta = d.toLong(); delay = nd }
        if (ng != null) { join = OverlapJoin(ng.xf); cut = Math.floorDiv(outPos, ng.grid.toLong()) * ng.grid }
        synchronized(times) { times.clear() }
        synchronized(waits) { waits.clear() }
        waitBudgetMs = waitMax
        val how = when {
            d > 0 -> "dropped ${d * 1000 / BweDsp.SR}ms of buffer"
            d < 0 -> "output timeline moved back ${-d * 1000 / BweDsp.SR}ms to realign"
            else -> "same delay"
        }
        log("High-frequency restoration: switched to ${label(to, offTo)} ($pendSrc, $from → ${label(to, offTo)}), extra delay $oldMs → ${delayMs}ms ($how, ${XF_SMOOTH * 1000 / BweDsp.SR}ms crossfade at the jump)")
    }

    private fun note(ms: Double) {
        synchronized(times) { times.addLast(ms); while (times.size > 30) times.removeFirst() }
        if (ms > maxMs) maxMs = ms
        blocks++
        updateBudget()
    }

    private fun updateBudget() {
        val l = synchronized(times) { times.toList().sorted() }
        if (l.isEmpty()) return
        val p95 = l[((l.size - 1) * 0.95).toInt()]
        waitBudgetMs = (p95 + waitPad).coerceIn(waitMin, waitMax)
    }

    /** Statistics of the last stretch: blocks, time p50 / longest, waiting inside the call p50 / p95, waiting limit, dropouts, level, delay */
    fun stats(): String {
        val l = synchronized(times) { times.toList().sorted() }
        val w = synchronized(waits) { waits.toList().sorted() }
        fun q(x: List<Double>, f: Double) = if (x.isEmpty()) 0.0 else x[((x.size - 1) * f).toInt()]
        if (level == BweLevel.PLAIN && offNow) { maxMs = 0.0; return "high-frequency restoration off" }
        val s = "high-frequency restoration ${level.name} blocks=$blocks time p50=${"%.0f".format(q(l, .5))}ms longest=${"%.0f".format(maxMs)}ms " +
            "wait p50=${"%.0f".format(q(w, .5))}ms p95=${"%.0f".format(q(w, .95))}ms limit=${"%.0f".format(waitBudgetMs)}ms dropouts=$misses steps down=$degrades extra delay=${delayMs}ms+waiting"
        maxMs = 0.0
        return s
    }
    /** p50 of the waiting inside the call (ms), for the delay estimate in perf */
    fun waitP50(): Long = if (level == BweLevel.PLAIN) 0L else synchronized(waits) { val x = waits.toList().sorted(); if (x.isEmpty()) 0L else x[(x.size - 1) / 2].toLong() }

    /** Start again (speech after silence): clear the content, delay as for the current level (the first [delay] samples are silence) */
    fun reset() {
        gen.incrementAndGet()
        req.getAndSet(null)?.let { applyChoice(it) }
        // Nothing in flight: the level to go to lands directly, without fading or waiting for silence
        val t = want
        pending = null; realignWaited = 0
        if (t != level) {
            val oldMs = delayMs; val from = label(level, offNow)
            val ng = geos[t]?.takeIf { t != BweLevel.PLAIN && t in models }
            level = t; geo = ng; delay = ng?.lag ?: 0; offNow = t == BweLevel.PLAIN && choice == BweChoice.OFF
            log("High-frequency restoration: switched to ${label(t, offNow)} ($wantSrc, $from → ${label(t, offNow)}, on a restart), extra delay $oldMs → ${delayMs}ms")
        }
        synchronized(waits) { waits.clear() }
        queue.clear(); cur = null; curHf = null; fade = null
        up.reset(); lr.reset(); join = OverlapJoin(geo?.xf ?: 1)
        in48.clear(); in16.clear()
        cut = 0; outPos = -delay.toLong(); g = 0f; jumpLeft = 0; jumpDelta = 0
    }

    override fun close() {
        gen.incrementAndGet()
        exec?.shutdownNow()
        runCatching { exec?.awaitTermination(2, TimeUnit.SECONDS) }
    }

    companion object {
        /** Fading the highs in and out, crossfade at the jump when stepping down: 10 ms */
        const val XF_SMOOTH = 480
        private val EMPTY = FloatArray(0)
    }

    /** Input history stored by absolute position (positions < 0 or already cut read as 0) */
    private class Hist {
        private var buf = FloatArray(1 shl 16)
        private var base = 0L      // Absolute position of buf[0]
        private var n = 0
        val end get() = base + n
        fun append(x: FloatArray) {
            if (n + x.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + x.size))
            System.arraycopy(x, 0, buf, n, x.size); n += x.size
        }
        fun get(i: Long): Float { val j = i - base; return if (j < 0 || j >= n) 0f else buf[j.toInt()] }
        fun copy(start: Long, len: Int) = FloatArray(len) { get(start + it) }
        fun trim(from: Long) {
            val d = (from - base).coerceIn(0L, n.toLong()).toInt()
            if (d == 0) return
            System.arraycopy(buf, d, buf, 0, n - d); n -= d; base += d
        }
        fun clear() { base = 0; n = 0 }
    }
}
