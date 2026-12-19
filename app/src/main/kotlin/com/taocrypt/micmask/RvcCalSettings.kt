package com.taocrypt.micmask

/**
 * Identity of a benchmark configuration (pure logic, easy to unit-test): contains only the items that truly decide compute allocation: tier (block length), threads, core pinning,
 * vocoder / HuBERT NPU / merged-compute bits, retrieval on or off. Model file identity (path / size / mtime), system fingerprint, ORT version, CPU topology and the
 * benchmark methodology ([RvcTuner.CAL_LOGIC]) are kept separately in [RvcTuner.cacheKey].
 *
 * Not included (sidefx corrections): silence gate, retrieval ratio, loudness following, formant, phase locking, noise reduction, voiceprint gate / voiceprint focus (including the temporary switch to the voiceprint gate when focusing on speaker playback),
 * AEC, recording source, auto gain (including the gain cap on speaker playback), plus the pitch algorithm bit (FCPE_FLAG) and unvoiced-segment protection: these are applied directly to the engine or input chain during voice changing,
 * and neither invalidate measured configurations nor rebuild the engine.
 *
 * s3 (2026-12): removed the app install time (lastUpdateTime). It made every app upgrade invalidate all benchmark configurations, contrary to d01eb35's "upgrades no longer re-benchmark" policy;
 * to invalidate, change the benchmark methodology in [RvcTuner].
 */
object RvcCalSettings {
    fun of(tier: Int, feat: Int, syn: Int, pin: Boolean, indexRate: Float, vocoder: Int): String =
        listOf("s3", tier, feat, syn, pin, if (indexRate > 0.01f) "idx" else "noidx", vocoder and (LiveRvc.FCPE_FLAG or LiveRvc.BESIDE_FLAG or LiveRvc.NO_CPU_FLAG or LiveRvc.NO_GPU_FLAG or LiveRvc.NO_NPU_FLAG).inv()).joinToString("|")
}
