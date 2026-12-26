package com.taocrypt.micmask.kx

import kotlin.math.abs
import kotlin.math.log10

/** Call surface of the native rack (lets JVM unit tests swap in a fake implementation / a host-built JNI library) */
interface KxBackend {
    val available: Boolean
    fun create(img: IntArray): Long
    fun free(h: Long)
    fun process(h: Long, buf: FloatArray, n: Int)
    /** test13: with backing track (sent to FX bus KX_FX(0/1), the aux slot in the Image header); the default implementation ignores the backing track */
    fun processAux(h: Long, buf: FloatArray, aux: FloatArray, n: Int) = process(h, buf, n)
    fun push(h: Long, cmds: IntArray): Int
    fun instr(h: Long): Long
    /** CPU of the current thread (-1 = unknown), affinity bitmap (-1 = unreadable), set affinity; default implementations are for unit-test fake backends */
    fun cpu(): Int = -1
    fun affinity(): Long = -1L
    fun setAffinity(bits: Long): Boolean = false
}

object KxNativeBackend : KxBackend {
    override val available get() = KxNative.available
    override fun create(img: IntArray) = KxNative.nCreate(img)
    override fun free(h: Long) = KxNative.nFree(h)
    override fun process(h: Long, buf: FloatArray, n: Int) = KxNative.nProcess(h, buf, n)
    override fun processAux(h: Long, buf: FloatArray, aux: FloatArray, n: Int) { if (KxNative.auxOk) KxNative.nProcessAux(h, buf, aux, n) else KxNative.nProcess(h, buf, n) }
    override fun push(h: Long, cmds: IntArray) = KxNative.nPush(h, cmds)
    override fun instr(h: Long) = KxNative.nInstr(h)
    override fun cpu() = runCatching { KxNative.nCpu() }.getOrDefault(-1)
    override fun affinity() = runCatching { KxNative.nGetAff() }.getOrDefault(-1L)
    override fun setAffinity(bits: Long) = runCatching { KxNative.nSetAff(bits) }.getOrDefault(false)
}

/**
 * The 'kX Rack' stage on the injection thread (in the sound card chain after FxChain and before JamesDSP; processes per sample, adds no latency).
 * Binder thread: [load] builds the native object on its own thread and puts it in pending, [push] puts parameter commands into the native lock-free queue;
 * audio thread: [process] takes pending at the start and hands the old object back to the Binder thread for release — the audio thread does not allocate, lock or release.
 *
 * The native handle is a pointer and **must not be judged by its sign**: heap pointers on arm64 Android 11+ carry a TBI tag (top byte 0xB4) and are negative as jlong.
 * Up to test5 the rule was 'p > 0 is a handle, -1 means unload' → on real devices every handle was taken as unload → the rack never ran (no audible difference).
 * Now pending uses a dedicated sentinel [UNLOAD] for unload, and every other non-zero value is a handle.
 */
class KxStage(private val be: KxBackend = KxNativeBackend) {
    companion object {
        /** The 'unload' sentinel in pending: address 0 with a tag bit, can never be a real handle */
        const val UNLOAD = Long.MIN_VALUE
        private fun db(v: Float) = if (v <= 0f) "-inf" else "%.1f".format(20 * log10(v.toDouble()))
    }
    @Volatile private var pending: Long = 0L
    @Volatile private var retired: Long = 0L
    @Volatile private var cur: Long = 0L
    @Volatile var on = false; private set
    /** The one most recently built on the Binder side (commands are sent to it) */
    private var latest: Long = 0L
    @Volatile var lastNs = 0L; private set
    @Volatile var lastInstr = 0L; private set
    @Volatile var nanGuard = 0; private set
    /** Floating mixer level meters: input / output peak (absolute) of this stage's last block */
    @Volatile var peakIn = 0f; private set
    @Volatile var peakOut = 0f; private set
    /** Handle currently running (for diagnostics; 0 = none) */
    val current: Long get() = cur
    private val lock = Any()
    /** Automatic bypass on overrun (test10: kX-specific criteria [OverrunGuard.kx] — budget 75% of the block duration, exceeding the block duration counts twice, bypass only after 50 in a row, cleared only below 60%; 1 s warm-up; audio not interrupted).
     *  The audio thread calls feed; rearm when the main switch goes from off to on / the rack is reloaded. When bypassed this stage passes through (samples unchanged) */
    val guard = com.taocrypt.micmask.inject.OverrunGuard.kx()
    /** Sample rate (for block duration conversion; sound card chain 48 kHz) */
    var sampleRate = 48000
    /** Load window (about 1 s, accumulated by the audio thread, [takeLoad] reads and clears): average and peak of block time / block duration (%) */
    private var lSum = 0.0; private var lN = 0; private var lPeak = 0.0
    @Volatile var loadAvg = 0f; private set
    @Volatile var loadPeak = 0f; private set
    private var lStartNs = 0L

    // —— diagnostic window (accumulated by the audio thread, [diag] is also called on the audio thread and then clears it) ——
    private var wBlocks = 0; private var wIdle = 0; private var wSamples = 0L; private var wNs = 0L; private var wMaxNs = 0L
    private var wPkIn = 0f; private var wPkOut = 0f; private var wNan = 0; private var wInstr = 0L; private var wDiffBlocks = 0
    private var everLoaded = false
    /** Number of blocks run on each CPU in this window (at most 16 cores) */
    private val wCpu = IntArray(16)

    /**
     * test10 avoid little cores: the Binder thread fills in the list of non-little cores at load (InjectorService uses CpuPin.bigCores(); empty = do nothing).
     * At the 5 s diagnostics of the audio thread: if more than half of this window's blocks ran on little cores and the average load is ≥ 25% → restrict this thread's (injection pcm thread, the whole sound card chain is on it)
     * affinity to these cores once; restore the original affinity when kX is turned off / unloaded.
     */
    @Volatile var preferCores: IntArray = IntArray(0)
    private var origAff = 0L
    private var pinned = false
    private var pinNote: String? = null

    fun load(img: IntArray?): Boolean = synchronized(lock) {
        freeRetired()
        if (img == null || img.isEmpty()) {
            val old = pending
            if (old != 0L && old != UNLOAD) be.free(old)
            on = false; pending = UNLOAD; latest = 0L; return true
        }
        if (!be.available) return false
        val h = runCatching { be.create(img) }.getOrDefault(0L)
        if (h == 0L || h == UNLOAD) return false
        val old = pending
        if (old != 0L && old != UNLOAD) be.free(old)   // old pending not yet taken by the audio thread
        pending = h; latest = h; on = true; everLoaded = true
        guard.rearm()
        true
    }
    /** Most recently loaded handle (diagnostics: a non-zero top byte means a tagged pointer) */
    fun latestHandle(): Long = synchronized(lock) { latest }
    fun push(cmds: IntArray): Int = synchronized(lock) { if (latest != 0L && cmds.isNotEmpty()) be.push(latest, cmds) else 0 }
    fun setOn(v: Boolean) { val was = on; on = v && synchronized(lock) { latest != 0L }; if (on && !was) guard.rearm() }
    private fun freeRetired() { val r = retired; if (r != 0L) { retired = 0L; be.free(r) } }

    /** [aux]: backing track (already delayed by the chain latency, -1..1), fed into the rack's FX bus input; null = no backing track (FX bus gets 0, same as test12) */
    fun process(x: FloatArray, n: Int, aux: FloatArray? = null) {
        val p = pending
        if (p != 0L) {
            pending = 0L
            val old = cur
            cur = if (p == UNLOAD) 0L else p
            if (old != 0L && old != cur) { if (retired == 0L) retired = old }   // very rare: the previous one not yet reclaimed → leaking one is better than free on the audio thread
        }
        val h = cur
        guard.rearmIfAsked()
        if (h == 0L || !on || guard.bypassed) { if (everLoaded) wIdle++; if (pinned && (h == 0L || !on)) unpin(); return }
        val t0 = System.nanoTime()
        var pi = 0f; for (i in 0 until n) { val a = abs(x[i]); if (a > pi) pi = a }
        val first = x[0]; val mid = x[n / 2]
        if (aux != null) be.processAux(h, x, aux, n) else be.process(h, x, n)
        var bad = false
        for (i in 0 until n) { val v = x[i]; if (v.isNaN() || v.isInfinite()) { x[i] = 0f; bad = true } else if (v > 1f) x[i] = 1f else if (v < -1f) x[i] = -1f }
        if (bad) { nanGuard++; wNan++ }
        var po = 0f; for (i in 0 until n) { val a = abs(x[i]); if (a > po) po = a }
        peakIn = pi; peakOut = po
        val dt = System.nanoTime() - t0
        lastNs = dt
        val audioNs = n * 1_000_000_000L / sampleRate
        guard.feed(dt, audioNs)
        val pct = dt * 100.0 / audioNs
        lSum += pct; lN++; if (pct > lPeak) lPeak = pct
        if (t0 - lStartNs >= 1_000_000_000L) { loadAvg = if (lN > 0) (lSum / lN).toFloat() else 0f; loadPeak = lPeak.toFloat(); lSum = 0.0; lN = 0; lPeak = 0.0; lStartNs = t0 }
        lastInstr = be.instr(h)
        wBlocks++; wSamples += n; wNs += dt; if (dt > wMaxNs) wMaxNs = dt
        val cpu = be.cpu(); if (cpu in wCpu.indices) wCpu[cpu]++
        if (pi > wPkIn) wPkIn = pi; if (po > wPkOut) wPkOut = po
        wInstr += lastInstr
        if (x[0] != first || x[n / 2] != mid) wDiffBlocks++
    }

    /**
     * One diagnostic line (the audio thread calls it every 5 s, cleared after reading); returns null if nothing was ever loaded.
     * Example: kX Rack 5s: on=1 ran=500 blocks idle=0 blocks handle=0xb400…  instructions 412/sample per block avg 0.08ms max 0.21ms peak in -28.0dB → out -9.6dB changed blocks 500/500 NaN blocked 0
     */
    fun diag(): String? {
        if (!everLoaded && wBlocks == 0) return null
        val h = cur
        val s = "kX Rack 5s: on=${if (on) 1 else 0} running=${wBlocks} blocks idle=${wIdle} blocks handle=${if (h == 0L) "none" else "0x" + java.lang.Long.toHexString(h)}" +
            (if (wBlocks > 0) " instructions ${wInstr / maxOf(1L, wSamples)}/sample, per block mean ${"%.3f".format(wNs / wBlocks / 1e6)}ms max ${"%.3f".format(wMaxNs / 1e6)}ms" +
                " peak in ${db(wPkIn)}dB → out ${db(wPkOut)}dB changed blocks $wDiffBlocks/$wBlocks" else "") +
            " NaN caught $wNan" + cpuDiag()
        wCpu.fill(0)
        wBlocks = 0; wIdle = 0; wSamples = 0; wNs = 0; wMaxNs = 0; wPkIn = 0f; wPkOut = 0f; wNan = 0; wInstr = 0; wDiffBlocks = 0
        if (h == 0L && !on) everLoaded = latestHandleUnsafe() != 0L   // after unload, report only this line once more
        return s
    }
    private fun latestHandleUnsafe() = latest

    private fun bits(cores: IntArray): Long { var b = 0L; for (c in cores) if (c in 0..63) b = b or (1L shl c); return b }
    private fun unpin() { if (origAff > 0L) be.setAffinity(origAff); pinned = false; pinNote = "original affinity restored" }
    private fun mhz(c: Int, f: String) = runCatching { java.io.File("/sys/devices/system/cpu/cpu$c/cpufreq/$f").readText().trim().toLong() / 1000 }.getOrNull()

    /** Diagnostic tail: CPU distribution in this window, affinity, current / maximum frequency of the most used core; moves the thread off little cores if needed (see [preferCores]) */
    private fun cpuDiag(): String {
        var tot = 0; var top = -1
        for (i in wCpu.indices) { tot += wCpu[i]; if (top < 0 || wCpu[i] > wCpu[top]) top = i }
        if (tot == 0) return if (pinNote != null) "; " + pinNote.also { pinNote = null } else ""
        val dist = wCpu.indices.filter { wCpu[it] > 0 }.joinToString(" ") { "cpu$it×${wCpu[it]}" }
        val aff = be.affinity()
        val affS = if (aff <= 0L) "?" else (0..63).filter { aff and (1L shl it) != 0L }.joinToString(",")
        val fq = "cpu$top ${mhz(top, "scaling_cur_freq") ?: "?"}/${mhz(top, "cpuinfo_max_freq") ?: "?"}MHz"
        val pref = preferCores
        var note = pinNote; pinNote = null
        if (!pinned && pref.isNotEmpty() && on) {
            val onLittle = wCpu.indices.filter { it !in pref }.sumOf { wCpu[it] }
            if (onLittle * 2 > tot && wBlocks > 0 && wNs / wBlocks * 100 / maxOf(1L, wSamples / wBlocks * 1_000_000_000L / sampleRate) >= 25) {
                val want = bits(pref)
                origAff = if (aff > 0L) aff else 0L
                if (want != 0L && (aff <= 0L || want and aff != 0L)) {
                    val w = if (aff > 0L) want and aff else want
                    pinned = be.setAffinity(w)
                    note = if (pinned) "${onLittle * 100 / tot}% of this thread's blocks ran on little cores → limited to cpu${pref.joinToString(",")}" else "wanted to leave the little cores but setting the affinity failed"
                }
            }
        }
        return "; CPU spread $dist (affinity $affS; mostly $fq)" + (if (note != null) "; $note" else "")
    }

    fun release() = synchronized(lock) {
        freeRetired(); val c = cur; cur = 0L; if (c != 0L) be.free(c)
        val p = pending; pending = 0L; if (p != 0L && p != UNLOAD && p != c) be.free(p); latest = 0L; on = false
    }
}
