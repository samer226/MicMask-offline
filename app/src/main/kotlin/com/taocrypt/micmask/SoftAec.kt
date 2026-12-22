package com.taocrypt.micmask

import cn.enaium.webrtc.aec3.Aec3AudioBuffer
import cn.enaium.webrtc.aec3.Aec3Config
import cn.enaium.webrtc.aec3.Aec3EchoControl
import cn.enaium.webrtc.aec3.Aec3Environment
import cn.enaium.webrtc.aec3.Aec3Factory
import cn.enaium.webrtc.aec3.createAec3AudioBuffer
import cn.enaium.webrtc.aec3.createAec3Config
import cn.enaium.webrtc.aec3.createAec3EchoControl
import cn.enaium.webrtc.aec3.createAec3Environment
import cn.enaium.webrtc.aec3.createAec3FactoryWithConfig

/**
 * Software echo cancellation (WebRTC AEC3, via the webrtc-aec3-kmp 1.0.3 binding; MIT/BSD-3, see NOTICE.md).
 *
 * - Externally fixed at 48 kHz mono, 10 ms per frame (480 samples), matching the hop of InjectorService.liveLoop.
 * - 2.1.1-alpha.7: AEC3 now runs at 16 kHz. The 1.0.3 JNI does no band splitting at 32/48 kHz (upstream fixed it later, no new Maven release),
 *   so AEC3 always saw an empty reference, never converged and returned the output unchanged (the alpha.6 device readings ERL=-30.0 ERLE=0.2 estimated delay=12 ms never changing were exactly this).
 *   Now [AecBandBridge] downsamples the reference and mic to 16 kHz for AEC3 and brings the processed low band back up to 48 kHz,
 *   while the high band (above about 7 kHz) is attenuated by the same ratio as the low band. Cost: the mic gets [AecBandBridge.latency48] extra samples (10 ms) of latency.
 * - Samples are fed to AEC3 as floats on the int16 scale (not −1..1).
 * - [render] feeds the reference signal (what this device just played out), [process] runs analyzeCapture then processCapture on the mic.
 * - The AEC3 config stays at the library default (verified after alpha.7 with a JVM simulation: with 200 ms delay, speaker DRC/limiting and double talk, lengthening the refined/coarse filters (13→20/30 blocks)
 *   made things worse by 4~10 dB, and changes to delay_headroom, has_clock_drift, ep_strength, echo_audibility, bounded_erl all stayed within ±1.5 dB;
 *   what really decides convergence is whether the reference timeline is stable, see [PlayoutAligner]).
 * - Not thread-safe: render and process are both called serially on the liveLoop thread.
 * - Any exception (including UnsatisfiedLinkError / ExceptionInInitializerError from a failed .so load) → automatically disabled with one log line,
 *   after which [process] always returns false and the caller keeps using the raw mic.
 */
class SoftAec(private val log: (Char, String) -> Unit) {
    companion object {
        const val SR = 48000
        const val FRAME = SR / 100
        /** Sample rate AEC3 actually runs at (see the class comment) */
        const val CORE_SR = 16000
    }

    /** Error reason (null = OK); once an error occurs this instance stops working until rebuilt after [release] */
    @Volatile var failed: String? = null; private set

    private var cfg: Aec3Config? = null
    private var env: Aec3Environment? = null
    private var factory: Aec3Factory? = null
    private var ec: Aec3EchoControl? = null
    private var rBuf: Aec3AudioBuffer? = null
    private var cBuf: Aec3AudioBuffer? = null
    private val rf = FloatArray(FRAME)
    private val cf = FloatArray(FRAME)
    private val of = FloatArray(FRAME)
    private val bridge = AecBandBridge()
    /** Most recently read AEC3 metrics (read every 10 frames, for fallback decisions); NaN / -1 if not read */
    var lastErle = Float.NaN; private set
    var lastDelayMs = -1; private set
    var metricSeq = 0; private set
    private var metricTick = 0

    // Statistics (the caller fetches [report] periodically, which resets them): per-frame render+analyze+process cost; reference / mic energy before and after processing (int16 scale)
    private val costs = LongArray(1200)
    private var nCost = 0
    private var maxCost = 0L
    private var pendingRenderNs = 0L
    private var refE = 0.0; private var inE = 0.0; private var outE = 0.0
    private var nRef = 0L; private var nCap = 0L

    val ready: Boolean get() = ec != null && failed == null

    private fun ensure(): Boolean {
        if (failed != null) return false
        if (ec != null) return true
        return guard("initialization") {
            val c = createAec3Config()
            cfg = c
            env = createAec3Environment()
            factory = createAec3FactoryWithConfig(c)
            ec = createAec3EchoControl(factory!!, env!!, CORE_SR, 1, 1)
            rBuf = createAec3AudioBuffer(CORE_SR, 1)
            cBuf = createAec3AudioBuffer(CORE_SR, 1)
            bridge.reset()
            log('I', "AEC: initialized (WebRTC AEC3, internal ${CORE_SR / 1000} kHz + high band following, external ${SR / 1000} kHz mono 10 ms frames, " +
                "mic has ${bridge.latency48 * 1000 / SR} ms extra latency; 1.0.3 does no band splitting at 48 kHz and cannot converge, hence 16 kHz)")
            // 2.1.1-alpha.6: log the delay-related values of the default config (log only, defaults unchanged), for reference when investigating large speaker latency
            runCatching {
                val j = org.json.JSONObject(c.toJson())
                val root = j.optJSONObject("aec3") ?: j
                val d = root.optJSONObject("delay")
                val f = root.optJSONObject("filter")
                val b = root.optJSONObject("buffering")
                log('I', "AEC: default config (unmodified) delay=${d?.toString()?.take(500) ?: "?"} buffering=${b?.toString()?.take(200) ?: "?"} " +
                    "filter.config_change_duration_blocks=${f?.opt("config_change_duration_blocks") ?: "?"} filter.initial_state_seconds=${f?.opt("initial_state_seconds") ?: "?"}")
            }.onFailure { log('W', "AEC: failed to read default config (${it.javaClass.simpleName})") }
        }
    }

    /** Feed one reference frame (n <= 480, zero-padded if shorter). Returns false on failure */
    fun render(pcm: ShortArray, n: Int): Boolean {
        if (!ensure()) return false
        val t0 = System.nanoTime()
        val ok = guard("reference signal") {
            var e = 0.0
            for (i in 0 until FRAME) { val v = if (i < n) pcm[i].toFloat() else 0f; rf[i] = v; e += v.toDouble() * v }
            refE += e; nRef += FRAME
            rBuf!!.writeChannel(0, bridge.render48(rf))
            ec!!.analyzeRender(rBuf!!)
        }
        pendingRenderNs += System.nanoTime() - t0
        return ok
    }

    /** Process one mic frame [inp] → [out] (480 each). Returns false = not processed (error / not ready); the caller uses the raw signal */
    fun process(inp: ShortArray, out: ShortArray): Boolean {
        if (!ensure()) { pendingRenderNs = 0; return false }
        val t0 = System.nanoTime()
        val ok = guard("microphone processing") {
            var ei = 0.0
            for (i in 0 until FRAME) { val v = inp[i].toFloat(); cf[i] = v; ei += v.toDouble() * v }
            val b = cBuf!!
            b.writeChannel(0, bridge.capture48(cf))
            ec!!.analyzeCapture(b)
            ec!!.processCapture(b, false)
            val y = b.readChannel(0)
            check(y.size == AecBandBridge.N16) { "AEC3 gave ${y.size} samples (expected ${AecBandBridge.N16})" }
            bridge.merge(y, of)
            for (i in 0 until FRAME) { val v = of[i]; out[i] = (if (v >= 32767f) 32767 else if (v <= -32768f) -32768 else v.toInt()).toShort() }
            if (++metricTick >= 10) {
                metricTick = 0
                val m = ec!!.getMetrics()
                lastErle = m.echoReturnLossEnhancement.toFloat(); lastDelayMs = m.delayMs
                metricSeq++
            }
            var eo = 0.0
            for (i in 0 until FRAME) eo += out[i].toDouble() * out[i]
            inE += ei; outE += eo; nCap += FRAME
        }
        val dt = System.nanoTime() - t0 + pendingRenderNs
        pendingRenderNs = 0
        if (ok) { if (nCost < costs.size) costs[nCost++] = dt; if (dt > maxCost) maxCost = dt }
        return ok
    }

    private fun db(e: Double, n: Long) = if (n <= 0) "?" else "%.0f".format(10 * kotlin.math.log10(e / n / (32768.0 * 32768.0) + 1e-12))

    /** Statistics line (without prefix), then resets the statistics; returns null if there were no frames. Includes ERL/ERLE/estimated delay, reference level, mic level before/after processing (dBFS) */
    fun report(): String? {
        val e = ec ?: return null
        if (failed != null || nCost == 0) return null
        var line: String? = null
        guard("reading the figures") {
            val m = e.getMetrics()
            val a = costs.copyOf(nCost); a.sort()
            val p50 = a[a.size / 2]
            line = "ERL=${"%.1f".format(m.echoReturnLoss)} ERLE=${"%.1f".format(m.echoReturnLossEnhancement)} AEC delay estimate=${m.delayMs} ms (internally ${CORE_SR / 1000}k, high-band gain ${"%.2f".format(bridge.hiGain)}) " +
                "reference level=${db(refE, nRef)}dB microphone before=${db(inE, nCap)}dB after=${db(outE, nCap)}dB " +
                "time p50/max=${"%.2f".format(p50 / 1e6)}/${"%.2f".format(maxCost / 1e6)} ms (${nCost} frames)"
        }
        nCost = 0; maxCost = 0; refE = 0.0; inE = 0.0; outE = 0.0; nRef = 0; nCap = 0
        return line
    }

    fun release() {
        // Release order: buffers → EchoControl → factory/environment/config
        runCatching { rBuf?.close() }; runCatching { cBuf?.close() }
        runCatching { ec?.close() }
        runCatching { factory?.close() }; runCatching { env?.close() }; runCatching { cfg?.close() }
        rBuf = null; cBuf = null; ec = null; factory = null; env = null; cfg = null
        bridge.reset(); lastErle = Float.NaN; lastDelayMs = -1; metricTick = 0
        nCost = 0; maxCost = 0; pendingRenderNs = 0; refE = 0.0; inE = 0.0; outE = 0.0; nRef = 0; nCap = 0
    }

    private inline fun guard(what: String, block: () -> Unit): Boolean = try {
        block(); true
    } catch (t: Throwable) {
        failed = "$what: ${t.javaClass.simpleName}: ${t.message}"
        log('E', "AEC: $what failed, software echo cancellation disabled automatically (${t.javaClass.simpleName}: ${t.message})")
        release()
        false
    }
}
