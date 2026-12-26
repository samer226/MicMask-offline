package com.taocrypt.micmask.inject

import org.json.JSONObject

/**
 * Optional JamesDSP engine (libjamesdsp, James Fung, GPL-2.0 'any version', released with this project under GPL-3.0; source and license in app/src/main/cpp/jamesdsp/).
 * The native library is a separate libmicmask_jdsp.so; if loading fails [available] = false and the rest of the sound card works as usual.
 * Mono in: duplicated to stereo, processed, left channel taken. Must be called on one and the same audio thread (see [JdspStage]).
 */
class JamesDsp(sr: Int, block: Int = 480) {
    companion object {
        val available: Boolean by lazy { runCatching { System.loadLibrary("micmask_jdsp"); true }.getOrDefault(false) }
        @JvmStatic private external fun nCreate(sr: Int, block: Int): Long
        @JvmStatic private external fun nFree(h: Long)
        @JvmStatic private external fun nProcess(h: Long, buf: FloatArray, n: Int)
        @JvmStatic private external fun nReverb(h: Long, on: Boolean, preset: Int)
        @JvmStatic private external fun nBass(h: Long, on: Boolean, maxGain: Float)
        @JvmStatic private external fun nTube(h: Long, on: Boolean, db: Float)
        @JvmStatic private external fun nLimiter(h: Long, th: Float, rel: Float)
        @JvmStatic private external fun nPostGain(h: Long, db: Float)
        @JvmStatic private external fun nLiveprog(h: Long, on: Boolean, code: String?): Int
    }
    private var h = if (available) runCatching { nCreate(sr, block) }.getOrDefault(0L) else 0L
    val ok get() = h != 0L
    fun process(x: FloatArray, n: Int) { if (h != 0L) nProcess(h, x, n) }
    fun reverb(on: Boolean, preset: Int) { if (h != 0L) nReverb(h, on, preset) }
    fun bass(on: Boolean, maxGain: Float) { if (h != 0L) nBass(h, on, maxGain) }
    fun tube(on: Boolean, db: Float) { if (h != 0L) nTube(h, on, db) }
    fun limiter(thDb: Float, relMs: Float) { if (h != 0L) nLimiter(h, thDb, relMs) }
    fun postGain(db: Float) { if (h != 0L) nPostGain(h, db) }
    /** >0 success; <=0 is a libjamesdsp error code (script syntax error etc.) */
    fun liveprog(on: Boolean, code: String?): Int = if (h != 0L) nLiveprog(h, on, code) else -100
    fun release() { if (h != 0L) { nFree(h); h = 0L } }
}

/**
 * JamesDSP settings (virtual sound card only). reverbPreset is the libjamesdsp progenitor preset number (0..);
 * bassGain is the dynamic bass max gain in dB; tubeDb is the tube drive in dB (-3..12); limTh dBFS, limRel ms; post output gain in dB; live is the EEL2 script text.
 */
data class JdspCfg(
    val on: Boolean = false,
    val reverbOn: Boolean = false, val reverbPreset: Int = 0,
    val bassOn: Boolean = false, val bassGain: Float = 6f,
    val tubeOn: Boolean = false, val tubeDb: Float = 2f,
    val limTh: Float = -0.1f, val limRel: Float = 60f, val post: Float = 0f,
    val liveOn: Boolean = false, val liveName: String = "", val live: String = "",
) {
    fun toJson(): String = JSONObject().put("on", on).put("rv", reverbOn).put("rp", reverbPreset).put("bo", bassOn).put("bg", bassGain.toDouble())
        .put("to", tubeOn).put("td", tubeDb.toDouble()).put("lt", limTh.toDouble()).put("lr", limRel.toDouble()).put("pg", post.toDouble())
        .put("lo", liveOn).put("ln", liveName).put("lp", live).toString()
    companion object {
        const val MAGIC = 0x4A445350   // "JDSP"
        /** libjamesdsp progenitor reverb preset names (same order as the sf_reverb_preset enum in reverb.c; the UI shows them with tr()) */
        val REVERB_PRESETS = listOf("默认", "小厅 1", "小厅 2", "中厅 1", "中厅 2", "大厅 1", "大厅 2", "小房间 1", "小房间 2", "中房间 1", "中房间 2",
            "大房间 1", "大房间 2", "中等早期反射 1", "中等早期反射 2", "明亮板式", "低沉板式", "长混响 1", "长混响 2")
        fun fromJson(s: String?): JdspCfg = runCatching {
            val o = JSONObject(s ?: return JdspCfg())
            JdspCfg(o.optBoolean("on"), o.optBoolean("rv"), o.optInt("rp"), o.optBoolean("bo"), o.optDouble("bg", 6.0).toFloat(),
                o.optBoolean("to"), o.optDouble("td", 2.0).toFloat(), o.optDouble("lt", -0.1).toFloat(), o.optDouble("lr", 60.0).toFloat(),
                o.optDouble("pg", 0.0).toFloat(), o.optBoolean("lo"), o.optString("ln"), o.optString("lp"))
        }.getOrDefault(JdspCfg())
    }
    fun write(d: android.os.Parcel) {
        d.writeInt(MAGIC); d.writeInt(if (on) 1 else 0); d.writeInt(if (reverbOn) 1 else 0); d.writeInt(reverbPreset)
        d.writeInt(if (bassOn) 1 else 0); d.writeFloat(bassGain); d.writeInt(if (tubeOn) 1 else 0); d.writeFloat(tubeDb)
        d.writeFloat(limTh); d.writeFloat(limRel); d.writeFloat(post); d.writeInt(if (liveOn) 1 else 0); d.writeString(live)
    }
}

fun readJdspCfg(d: android.os.Parcel): JdspCfg? {
    if (d.dataAvail() < 4) return null
    val pos = d.dataPosition()
    if (d.readInt() != JdspCfg.MAGIC) { d.setDataPosition(pos); return null }
    return runCatching {
        JdspCfg(d.readInt() != 0, d.readInt() != 0, d.readInt(), d.readInt() != 0, d.readFloat(), d.readInt() != 0, d.readFloat(),
            d.readFloat(), d.readFloat(), d.readFloat(), d.readInt() != 0, "", d.readString().orEmpty())
    }.getOrNull()
}

/**
 * The JamesDSP stage on the injector thread (rewritten in feat/soundcard-dsp test4).
 *
 * - Settings: the Binder thread's [set] puts the latest into an atomic reference; the audio thread takes it at the start of the next block (latest overwrites, no lock).
 * - Light params (reverb switch / preset, dynamic bass, tube, limiter, output gain): the audio thread applies them to the current instance at the start of the next block (libjamesdsp only changes coefficients in the struct for these, no allocation).
 * - Heavy changes (on / off, liveprog script change): the background thread 'jdsp-build' creates a new instance, configures all params and compiles the script (the native library is also loaded here),
 *   then puts it in [ready]; the audio thread swaps it in atomically at the start of the next block, cross-fades old and new for one block and hands the old one back to the background thread to free. The audio thread never calls nCreate / nFree / compiles scripts.
 *   (libjamesdsp's global memory counter is not thread safe, so creation and freeing are done only on the background thread.)
 * - Automatic bypass on timeout: processing is timed; repeatedly over budget → skipped ([guard]); cleared and restored when the user turns the JamesDSP card on again in the UI.
 */
class JdspStage(private val sr: Int, private val block: Int = 480) {
    private class Built(val j: JamesDsp?, val cfg: JdspCfg)
    private val cfgBox = java.util.concurrent.atomic.AtomicReference<JdspCfg?>(null)
    private val ready = java.util.concurrent.atomic.AtomicReference<Built?>(null)
    private val buildReq = java.util.concurrent.atomic.AtomicReference<JdspCfg?>(null)
    private val retire = java.util.concurrent.atomic.AtomicReferenceArray<JamesDsp?>(4)
    @Volatile private var worker: Thread? = null
    // writer side (set, mutually excluded)
    private var lastSet: JdspCfg? = null
    // audio thread
    private var cur = JdspCfg()
    private var inst: JamesDsp? = null
    private var applied = JdspCfg()
    private var fading: JamesDsp? = null
    private var retireLater: JamesDsp? = null
    private var fadeBuf = FloatArray(block)
    /** Timeout auto-bypass watchdog */
    val guard = OverrunGuard.card("JamesDSP")
    /** Result of the last liveprog compile (>0 success); 0 if not compiled */
    @Volatile var liveResult = 0; private set
    /** Number of instances built in the background (for tests / logs) */
    @Volatile var builds = 0; private set

    @Synchronized fun set(c: JdspCfg) {
        val last = lastSet
        if (c.on && last?.on != true) guard.rearm()
        val heavy = last == null || c.on != last.on || (c.on && (c.liveOn != last.liveOn || c.live != last.live))
        cfgBox.set(c)
        if (heavy && (c.on || last?.on == true)) { buildReq.set(c); wake() }
        lastSet = c
    }

    private fun wake() {
        val w = worker ?: synchronized(this) {
            worker ?: Thread({ workLoop() }, "jdsp-build").also { it.isDaemon = true; worker = it; it.start() }
        }
        java.util.concurrent.locks.LockSupport.unpark(w)
    }

    private fun workLoop() {
        while (true) {
            for (i in 0 until retire.length()) retire.getAndSet(i, null)?.let { runCatching { it.release() } }
            val c = buildReq.getAndSet(null)
            if (c == null) { java.util.concurrent.locks.LockSupport.parkNanos(200_000_000L); continue }
            val j = if (c.on && JamesDsp.available) runCatching { JamesDsp(sr, block) }.getOrNull()?.takeIf { it.ok } else null
            if (j != null) {
                j.reverb(c.reverbOn, c.reverbPreset); j.bass(c.bassOn, c.bassGain); j.tube(c.tubeOn, c.tubeDb)
                j.limiter(c.limTh, c.limRel); j.postGain(c.post)
                liveResult = if (c.liveOn && c.live.isNotBlank()) j.liveprog(true, c.live) else 0
                builds++
            } else if (!c.on) liveResult = 0
            ready.getAndSet(Built(j, c))?.j?.let { runCatching { it.release() } }   // the audio thread has not taken the previous one, drop it
        }
    }

    private fun toRetire(j: JamesDsp) {
        for (i in 0 until retire.length()) if (retire.compareAndSet(i, null, j)) { worker?.let { java.util.concurrent.locks.LockSupport.unpark(it) }; return }
        retireLater = j   // slot full (very rare): hand it over on the next block
    }

    /** Audio thread: process one block in place */
    fun process(x: FloatArray, n: Int) {
        retireLater?.let { retireLater = null; toRetire(it) }
        guard.rearmIfAsked()
        cfgBox.getAndSet(null)?.let { cur = it }
        ready.getAndSet(null)?.let { b ->
            val old = inst
            inst = b.j; applied = b.cfg
            if (old != null) { if (b.j != null && fading == null) fading = old else toRetire(old) }
        }
        val j = inst
        if (j != null && applied !== cur) { light(j, applied, cur); applied = cur }
        if (!cur.on || j == null || guard.bypassed) { fading?.let { fading = null; toRetire(it) }; return }
        val t0 = System.nanoTime()
        val f = fading
        if (f != null) {
            fading = null
            if (fadeBuf.size < n) fadeBuf = FloatArray(n)
            System.arraycopy(x, 0, fadeBuf, 0, n)
            f.process(fadeBuf, n); j.process(x, n)
            for (i in 0 until n) { val w = (i + 0.5f) / n; x[i] = fadeBuf[i] * (1f - w) + x[i] * w }
            toRetire(f)
        } else j.process(x, n)
        guard.feed(System.nanoTime() - t0, n * 1_000_000_000L / sr)
    }

    private fun light(j: JamesDsp, a: JdspCfg, c: JdspCfg) {
        if (a.reverbOn != c.reverbOn || a.reverbPreset != c.reverbPreset) j.reverb(c.reverbOn, c.reverbPreset)
        if (a.bassOn != c.bassOn || a.bassGain != c.bassGain) j.bass(c.bassOn, c.bassGain)
        if (a.tubeOn != c.tubeOn || a.tubeDb != c.tubeDb) j.tube(c.tubeOn, c.tubeDb)
        if (a.limTh != c.limTh || a.limRel != c.limRel) j.limiter(c.limTh, c.limRel)
        if (a.post != c.post) j.postGain(c.post)
    }

    /** Bits currently auto-bypassed */
    fun autoOffBits(): Int = if (guard.bypassed) OverrunGuard.BIT_JDSP else 0

    /** Turn off and release in the background (also safe when not called on the audio thread: it only requests the shutdown) */
    fun release() = set((lastSet ?: JdspCfg()).copy(on = false))
}
