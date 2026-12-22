package com.taocrypt.micmask.perftest

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * qnntest-8: tier stress test (shell process). Simulates MicMask's streaming pipeline at the real-time cadence:
 *  - one block arrives every B ms: the feature thread runs hubert_dyn8 (1.02 s window = 16320 samples) + rmvpe_q8 (128 mel frames),
 *    the synthesis thread runs the streaming synthesizer for that block length (ORT whole graph); blocks are dropped when ≥ 2 are in flight (same as LiveRvc).
 *  - The prebuffer follows the app's rule, B + 80 ms; an end-to-end latency beyond the prebuffer counts as an "estimated underrun".
 * The synthesizer uses the random-weight L35/L30/L25 models in assets/tier (timing only, no voice);
 * the release app's synthesis goes through the NEON/NPU vocoder, which is faster than the ORT whole graph here, so the synthesis numbers are conservative and the features are what matter.
 */
object TierStress {
    private val env by lazy { OrtEnvironment.getEnvironment() }
    /** block length in ms → synthesizer frame count (LEN = block + 5 frames of crossfade) */
    val TIERS = listOf(300 to 35, 250 to 30, 200 to 25)

    private fun opts(th: Int) = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT); setIntraOpNumThreads(th); setInterOpNumThreads(1)
    }

    private fun pct(a: List<Long>, p: Double): Long { if (a.isEmpty()) return 0; val s = a.sorted(); return s[minOf(s.size - 1, (s.size * p).toInt())] }

    fun run(modelDir: File, synthDir: File, secs: Int, featTh: Int, synTh: Int, out: (String) -> Unit) {
        Probe.header(out, "shell process · stress test of the tiers")
        val hubF = File(modelDir, "hubert_dyn8.onnx"); val rmF = File(modelDir, "rmvpe_q8.onnx")
        if (!hubF.isFile || !rmF.isFile) { out("hubert_dyn8.onnx / rmvpe_q8.onnx missing: first copy the models from MicMask with 1"); return }
        out("parameters: ${secs}s per tier (plus 5s warm-up) · feature threads $featTh · synthesis threads $synTh · prebuffer = block length + 80ms")
        val hub = env.createSession(hubF.absolutePath, opts(featTh))
        val rm = env.createSession(rmF.absolutePath, opts(featTh))
        val wav = FloatArray(16320) { ((Math.random() - 0.5) * 0.2).toFloat() }
        val mel = FloatArray(128 * 128) { (Math.random().toFloat() - 0.5f) * 4f - 4f }
        fun feat(): Pair<Long, Long> {
            val a = System.nanoTime()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(wav), longArrayOf(1, 16320)).use { t -> hub.run(mapOf(hub.inputNames.first() to t)).close() }
            val b = System.nanoTime()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), longArrayOf(1, 128, 128)).use { t -> rm.run(mapOf(rm.inputNames.first() to t)).close() }
            val c = System.nanoTime()
            return (b - a) / 1_000_000 to (c - b) / 1_000_000
        }
        repeat(3) { feat() }
        val summary = ArrayList<String>()
        for ((block, len) in TIERS) {
            val sf = File(synthDir, "synth_L${len}_qdq.onnx")
            if (!sf.isFile) { out("${sf.name} missing, skipping the ${block}ms tier"); continue }
            val syn = env.createSession(sf.absolutePath, opts(synTh))
            val emb = 768
            val phone = OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(100 * emb) { (Math.random().toFloat() - 0.5f) * 0.3f }), longArrayOf(1, 100, emb.toLong()))
            val pitch = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(100) { 120L }), longArrayOf(1, 100))
            val pitchf = OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(100) { 300f }), longArrayOf(1, 100))
            val ins = mapOf("phone" to phone, "pitch" to pitch, "pitchf" to pitchf)
            fun synth(): Long { val a = System.nanoTime(); syn.run(ins).close(); return (System.nanoTime() - a) / 1_000_000 }
            repeat(3) { synth() }
            val pre = block + 80
            out("== ${block}ms tier (synthesizer ${len} frames) starts, pre-buffer ${pre}ms ==")
            val featEx = Executors.newSingleThreadExecutor { r -> Thread(r, "feat") }
            val synEx = Executors.newSingleThreadExecutor { r -> Thread(r, "syn") }
            val tick = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tick") }
            val inflight = AtomicInteger(0)
            val fs = java.util.Collections.synchronizedList(ArrayList<Long>())
            val hs = java.util.Collections.synchronizedList(ArrayList<Long>())
            val rs = java.util.Collections.synchronizedList(ArrayList<Long>())
            val ss = java.util.Collections.synchronizedList(ArrayList<Long>())
            val es = java.util.Collections.synchronizedList(ArrayList<Long>())
            val drops = AtomicInteger(0); val ticks = AtomicInteger(0)
            val t0 = System.nanoTime(); val warm = 5_000_000_000L; val end = t0 + warm + secs * 1_000_000_000L
            var lastReport = t0
            tick.scheduleAtFixedRate({
                val now = System.nanoTime()
                if (now > end) return@scheduleAtFixedRate
                val counted = now - t0 > warm
                if (counted) ticks.incrementAndGet()
                if (inflight.get() >= 2) { if (counted) drops.incrementAndGet(); return@scheduleAtFixedRate }
                inflight.incrementAndGet()
                featEx.execute {
                    val (h, r) = runCatching { feat() }.getOrDefault(-1L to -1L)
                    val f = (System.nanoTime() - now) / 1_000_000
                    synEx.execute {
                        val s = runCatching { synth() }.getOrDefault(-1L)
                        val e = (System.nanoTime() - now) / 1_000_000
                        inflight.decrementAndGet()
                        if (counted) { fs += f; hs += h; rs += r; ss += s; es += e }
                    }
                }
            }, 0, block.toLong(), TimeUnit.MILLISECONDS)
            while (System.nanoTime() < end) {
                Thread.sleep(500)
                val now = System.nanoTime()
                if (now - lastReport > 10_000_000_000L && now - t0 > warm) {
                    lastReport = now
                    val f = synchronized(fs) { fs.toList() }
                    out("  ${(now - t0 - warm) / 1_000_000_000}s: blocks ${f.size} · features p50 ${pct(f, .5)} max ${f.maxOrNull() ?: 0}ms · dropped blocks ${drops.get()}")
                }
            }
            tick.shutdownNow(); tick.awaitTermination(2, TimeUnit.SECONDS)
            featEx.shutdown(); featEx.awaitTermination(5, TimeUnit.SECONDS); synEx.shutdown(); synEx.awaitTermination(5, TimeUnit.SECONDS)
            val f = fs.toList(); val e = es.toList(); val s = ss.toList()
            val over = f.count { it > block }; val late = e.count { it > pre }
            val n = f.size.coerceAtLeast(1)
            out("  features (incl. queueing) p50 ${pct(f, .5)} · p95 ${pct(f, .95)} · p99 ${pct(f, .99)} · max ${f.maxOrNull() ?: 0}ms (hubert p50 ${pct(hs.toList(), .5)} · rmvpe p50 ${pct(rs.toList(), .5)})")
            out("  synthesis (ORT whole graph) p50 ${pct(s, .5)} · p95 ${pct(s, .95)} · max ${s.maxOrNull() ?: 0}ms")
            out("  end-to-end p50 ${pct(e, .5)} · p95 ${pct(e, .95)} · max ${e.maxOrNull() ?: 0}ms")
            out("  ticks ${ticks.get()} · completed ${f.size} · dropped blocks ${drops.get()} · features over block length $over (${"%.1f".format(over * 100.0 / n)}%) · end-to-end over prebuffer $late (${"%.1f".format(late * 100.0 / n)}%)")
            summary += "TIER|$block|blocks=${f.size}|drop=${drops.get()}|over=${"%.1f".format(over * 100.0 / n)}%|late=${"%.1f".format(late * 100.0 / n)}%|featP95=${pct(f, .95)}|featMax=${f.maxOrNull() ?: 0}|synP50=${pct(s, .5)}|e2eP95=${pct(e, .95)}"
            ins.values.forEach { it.close() }; syn.close()
            System.gc(); Thread.sleep(2000)   // pause between tiers to reduce the effect of heat
        }
        hub.close(); rm.close()
        out("== qnntest-8 summary (block ms|completed blocks|dropped blocks|features over block length|end-to-end over prebuffer|features p95/max|synthesis p50|end-to-end p95)==")
        summary.forEach(out)
    }
}
