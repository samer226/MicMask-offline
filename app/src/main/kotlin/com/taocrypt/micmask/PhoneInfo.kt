package com.taocrypt.micmask

import android.content.Context
import android.os.Build
import java.io.File

/** What the phone is made of and how busy it is, for the Phone page. Only reads, nothing is stored or sent */
internal object PhoneInfo {
    /** Load of the graphics chip in percent, -1 = this phone doesn't show it. Files of Qualcomm's (kgsl_pwrctrl.c), MediaTek's (ged_hal.c) and Samsung's Exynos (gpu_custom_interface.c) kernels; the first number is the load */
    fun gpuBusy(): Int = GPU_LOAD.firstNotNullOfOrNull { f -> runCatching { percent(File(f).readText()) }.getOrNull() } ?: -1
    private val GPU_LOAD = listOf("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "/sys/kernel/ged/hal/gpu_utilization", "/sys/kernel/gpu/gpu_busy")
    fun percent(text: String) = Regex("\\d+").find(text)?.value?.toIntOrNull()?.takeIf { it in 0..100 }

    /** Top speed (kHz) of every core → "4 × 2.0 GHz + 3 × 2.6 GHz + 1 × 3.3 GHz" */
    fun clusters(khz: List<Long>) = khz.groupingBy { it }.eachCount().toSortedMap().entries.joinToString(" + ") { (f, n) -> "$n × ${"%.1f".format(java.util.Locale.ROOT, f / 1e6)} GHz" }

    private fun core(file: String) = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { c -> runCatching { c to File("/sys/devices/system/cpu/cpu$c/cpufreq/$file").readText().trim().toLong() }.getOrNull() }
    /** Speed of the cores right now, "cpu0-3 1800 MHz" */
    fun speedNow() = core("scaling_cur_freq").takeIf { it.isNotEmpty() }?.let { l -> CpuFreq.group(l.map { it.first to "${it.second / 1000} MHz" }) }

    /** Name and value of each part; [npu] comes from the AI settings. Blocking (opens a graphics context) */
    fun specs(ctx: Context, npu: String): List<Pair<String, String>> {
        val cores = core("cpuinfo_max_freq").map { it.second }
        val mem = android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
        val chip = (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else "").takeIf { it.isNotBlank() && Build.UNKNOWN !in it } ?: "${Build.HARDWARE} / ${Build.BOARD}"
        fun gb(b: Long) = "%.1f GB".format(b / 1e9)
        return listOf(
            tr("型号") to "${Build.MANUFACTURER} ${Build.MODEL}",
            tr("系统") to "Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})",
            tr("芯片") to chip,
            tr("CPU") to (clusters(cores).ifEmpty { tr("{0} 核", Runtime.getRuntime().availableProcessors()) } + " · " + if (NeonVocoder.fp16Supported()) tr("支持半精度计算") else tr("不支持半精度计算")),
            tr("显卡（GPU）") to (runCatching { GpuVocoder.device() }.onFailure { L.w("GPU name: ${it.message}") }.getOrNull()?.let { (name, usable) -> name + if (usable) "" else " · " + tr("没有计算着色器，AI 用不了") } ?: tr("读不到")),
            tr("AI 芯片（NPU）") to npu,
            tr("内存") to gb(mem.totalMem),
            tr("存储空间") to ctx.filesDir.let { tr("剩 {0} / 共 {1}", gb(it.usableSpace), gb(it.totalSpace)) },
        )
    }
}
