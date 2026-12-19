package com.taocrypt.micmask

import java.io.File

/**
 * Speed profiles of the AI: block length ([tier] as in LiveRvc.tune), pitch method and the default threads, which adapt to the cores by themselves. The processor (CPU, GPU, NPU) is left to the speed test, because
 * chips with the same CPU differ in it. Suggested by what the CPU can do and not by brand or chip name: that covers every family (Snapdragon, Exynos, Helio, Dimensity, Kirin, Unisoc), new ones included.
 */
enum class SpeedProfile(val label: String, val tier: Int, val fcpe: Boolean) {
    BUDGET("入门机", 2, true), MID("中端机", 1, false), HIGH("高端机", 4, true);

    companion object {
        const val FEAT = 3; const val SYN = 4
        /** null = custom. Without the FCPE model every profile uses RMVPE */
        fun of(tier: Int, feat: Int, syn: Int, fcpe: Boolean, fcpeReady: Boolean) = entries.firstOrNull { it.tier == tier && feat == FEAT && syn == SYN && (it.fcpe && fcpeReady) == fcpe }

        /** [fp16] = half-float arithmetic (ARMv8.2, missing in chips up to about 2018 and cheap ones after), [big] = number of fast cores, 0 if all are alike */
        fun suggest(topKhz: Long, big: Int, fp16: Boolean) = when {
            !fp16 || topKhz <= 2_250_000 && big <= 2 -> BUDGET
            topKhz >= 2_820_000 -> HIGH
            else -> MID
        }

        val topKhz: Long by lazy { runCatching { File("/sys/devices/system/cpu").listFiles().orEmpty().mapNotNull { d -> runCatching { File(d, "cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull() }.maxOrNull() }.getOrNull() ?: 0L }
        val suggested by lazy { suggest(topKhz, CpuPin.legacyBigCores(CpuPin.topology()).size, NeonVocoder.fp16Supported()) }
    }
}
