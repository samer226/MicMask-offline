package com.taocrypt.micmask

/**
 * Judgement rules for the "Latency too high?" self-check (latency-help). Pure Kotlin, no Android dependency, easy to unit-test on the JVM;
 * collection is in LatencyProbe (Android), UI text is in ui2/LatencyHelp.kt (only enums are produced here, no tr()).
 *
 * Basis (user measurements with the NPU on): Snapdragon 8 Gen 3 and above and Dimensity 9400 and above (MT6991 / MT6993) can reach a panel-displayed latency within 1000 ms (about 610-690 ms measured); lower Dimensity chips and others may be higher.
 */
object LatencyRules {
    /** Real-time factor below this while latency is high → compute is sufficient and the latency comes from block length / buffering; suggest a faster tier */
    const val RTF_BUFFER_BOUND = 0.7f
    /** Real-time factor reaches this (or recent dropped blocks) → this device is at its limit, don't go to a faster tier */
    const val RTF_LIMIT = 0.9f
    /** When the model is unrecognized, a real-time factor reaching this is treated as "chip may be insufficient" */
    const val RTF_UNKNOWN_CHIP = 0.85f
    /** Status line "smooth / slow": smooth only if the real-time factor is below this and there were no dropped blocks in the recent window */
    const val FLUENT_RTF_MAX = 0.85f
    /** "Recent dropped blocks" statistics window */
    const val RECENT_WINDOW_MS = 30_000L
    /** Panel latency target (reachable on Snapdragon 8 Gen 3 and above, per user measurements) */
    const val TARGET_LATENCY_MS = 1000L

    const val THERMAL_WARN = 1          // PowerManager.THERMAL_STATUS_LIGHT
    const val THERMAL_BAD = 3           // THERMAL_STATUS_SEVERE
    /** 2.1.4-alpha.1: when system thermal status reaches this (MODERATE), clearly warn about "heat throttling" */
    const val THERMAL_THROTTLE = 2
    /** PowerManager.getThermalHeadroom: 1.0 = reaches SEVERE; 0.9 or above counts as about to throttle */
    const val HEADROOM_WARN = 0.9f
    const val HEADROOM_BAD = 1.0f
    /** CPU / SoC sensor temperature read in the injection process (inferred thresholds: Snapdragon 8 Gen 3 runs normally at 87–89 °C without throttling, while on Dimensity 9300+ block time clearly spikes above 100 °C) */
    const val CPU_TEMP_WARN = 95f
    const val BATT_TEMP_WARN = 38f
    const val BATT_TEMP_BAD = 42f
    /** Big-core scaling_max_freq ÷ cpuinfo_max_freq: below this means the frequency cap was lowered by thermal / power saving */
    const val FREQ_CAP_WARN = 0.85f
    const val FREQ_CAP_BAD = 0.6f
    const val BATT_LOW_PCT = 20
    /** System available memory ÷ total memory */
    const val MEM_WARN = 0.25f
    const val MEM_BAD = 0.15f
    /** Overall system CPU usage (/proc/stat, when readable) */
    const val SYS_CPU_WARN = 65f
    const val SYS_CPU_BAD = 85f
    /** Foreground vs background comparison: at least this many samples on each side (status polling is about once per 300 ms → about 6 s) */
    const val PHASE_MIN_SAMPLES = 20
    /** Background latency exceeds foreground by this many ms, or the real-time factor is higher by this ratio with background ≥ RTF_BUFFER_BOUND, counts as "background clearly worse" */
    const val BG_WORSE_MS = 150L
    const val BG_WORSE_RTF_RATIO = 1.2f
}

enum class LatLevel { OK, WARN, BAD, NA }

enum class ChipTier {
    /** Snapdragon 8 Gen 3 and above (SM8650 / SM8735 / SM8750 / SM8850 …) */
    SD8G3_PLUS,
    /** Snapdragon below the Snapdragon 8 Gen 3 class */
    SNAPDRAGON_LOWER,
    /** Dimensity 9400 and above (MT6991 / MT6993 …, with the NPU on the same class as Snapdragon 8 Gen 3; MT8799 is its tablet version) */
    MTK_9400_PLUS,
    /** Other Dimensity / MediaTek */
    MEDIATEK,
    /** Other vendors (Exynos, Tensor, Kirin, Unisoc…) */
    OTHER,
    UNKNOWN,
}

object ChipRule {
    private val SM = Regex("sm(\\d{4})")
    private val MT = Regex("mt\\d{4}")
    private val MT_NUM = Regex("mt(\\d{4})")
    /** board / hardware codename */
    private val HIGH_CODE = setOf("pineapple", "sun", "canoe")
    private val LOW_CODE = setOf("kalama", "taro", "lahaina", "kona", "msmnile", "sdm845", "cape", "ukee", "cliffs", "crow", "parrot",
        "volcano", "pitti", "lito", "holi", "blair", "yupik", "bengal", "trinket", "atoll", "sm6150", "sdm710", "khaje", "monaco", "niobe")
    /** Tablet number of the Dimensity 9400 class, outside the phone numbers MT6991-6999 */
    private val MTK_9400_TABLET = setOf(8799)
    /** 8s Gen 3 (SM8635) is one notch weaker than 8 Gen 3 */
    private val SM_EXCLUDE = setOf(8635)

    fun classify(socManufacturer: String?, socModel: String?, hardware: String?, board: String?): ChipTier {
        val parts = listOf(socModel, hardware, board).map { it.orEmpty().trim().lowercase() }
        val all = parts.joinToString(" ")
        SM.find(all)?.groupValues?.get(1)?.toIntOrNull()?.let { n ->
            return if (n >= 8650 && n !in SM_EXCLUDE && n < 9000) ChipTier.SD8G3_PLUS else ChipTier.SNAPDRAGON_LOWER
        }
        if (parts.any { it in HIGH_CODE }) return ChipTier.SD8G3_PLUS
        if (parts.any { it in LOW_CODE }) return ChipTier.SNAPDRAGON_LOWER
        val mfr = socManufacturer.orEmpty().lowercase()
        MT_NUM.find(all)?.groupValues?.get(1)?.toIntOrNull()?.let { n -> if (n in 6991..6999 || n in MTK_9400_TABLET) return ChipTier.MTK_9400_PLUS }
        if (MT.containsMatchIn(all) || mfr.contains("mediatek") || mfr == "mtk" || all.contains("mediatek")) return ChipTier.MEDIATEK
        if (listOf("exynos", "s5e", "tensor", "gs101", "gs201", "zuma", "kirin", "hi36", "unisoc", "spreadtrum", "ums", "samsung", "google", "hisilicon")
                .any { all.contains(it) || mfr.contains(it) }) return ChipTier.OTHER
        return ChipTier.UNKNOWN
    }

    /** Whether the chip is the main limit behind high latency: below the 8 Gen 3 class / below Dimensity 9400 etc.; unknown models follow the real-time factor */
    fun limited(tier: ChipTier, rtf: Float?): Boolean = when (tier) {
        ChipTier.SD8G3_PLUS, ChipTier.MTK_9400_PLUS -> false
        ChipTier.UNKNOWN -> rtf != null && rtf >= LatencyRules.RTF_UNKNOWN_CHIP
        else -> true
    }
}

enum class LatOutput { WIRED, SPEAKER, BT_A2DP, BT_LE, BT_SCO, USB, UNKNOWN }

/** Average latency, real-time factor and dropped-block / underrun increments over a period (foreground / background) */
data class PhaseStats(val samples: Int, val latencyMs: Long, val rtf: Float, val drops: Long, val under: Long)

/** Data gathered by one self-check; items that can't be read are null / -1 */
data class LatencySnapshot(
    val socManufacturer: String? = null,
    val socModel: String? = null,
    val hardware: String? = null,
    val board: String? = null,
    val thermalStatus: Int = -1,
    /** PowerManager.getThermalHeadroom(10) (Android 11+), null if unreadable */
    val thermalHeadroom: Float? = null,
    /** CPU / SoC temperature read in the injection process (°C, only during real-time voice changing), null if unreadable */
    val cpuTempC: Float? = null,
    val batteryTempC: Float? = null,
    /** Minimum of big-core scaling_max_freq ÷ cpuinfo_max_freq */
    val freqCapRatio: Float? = null,
    /** Average of big-core scaling_cur_freq ÷ cpuinfo_max_freq (varies with load, display only) */
    val freqCurRatio: Float? = null,
    val batteryPct: Int? = null,
    val charging: Boolean? = null,
    val powerSave: Boolean? = null,
    val ignoringBatteryOpt: Boolean? = null,
    val availMemMb: Long? = null,
    val totalMemMb: Long? = null,
    val lowMemory: Boolean? = null,
    val memThresholdMb: Long? = null,
    val procPssMb: Long? = null,
    /** This app process's CPU usage (percentage of all cores) */
    val procCpuPct: Float? = null,
    /** Overall system CPU usage (when /proc/stat is readable) */
    val sysCpuPct: Float? = null,
    val live: Boolean = false,
    /** Tier setting: 0 auto / 5 fastest 0.15s / 4 low latency 0.2s / 3 advanced 0.25s / 1 standard 0.3s / 2 power saving 0.5s */
    val tierSetting: Int = 0,
    val blockMs: Int = 0,
    val backend: String = "",
    val rtf: Float? = null,
    val latencyMs: Long? = null,
    val recentDrops: Long = 0,
    val output: LatOutput = LatOutput.UNKNOWN,
    val fg: PhaseStats? = null,
    val bg: PhaseStats? = null,
    /** 2.1.4-alpha.2: target app most recently judged "many dropped blocks and big cores frequency-capped" (summary of the injection service's target window), null if none */
    val slowApp: SlowAppInfo? = null,
    /** The vocoder is set to NPU but the NPU vocoder wasn't used this time (NEON / ORT instead), see [LatencyAdvisor.npuVocMissing] */
    val npuVocFailed: Boolean = false,
)

/** Parsed result of the injection service status field slow=package,drop rate,big-core MHz,frequency ratio %,27-version scheduling */
data class SlowAppInfo(val pkg: String, val dropPct: Int, val bigMhz: Int, val freqPct: Int, val sched27: Boolean) {
    companion object {
        fun parse(v: String?): SlowAppInfo? {
            val p = v?.takeIf { it.isNotBlank() }?.split(",") ?: return null
            if (p.size < 5 || p[0].isBlank()) return null
            return SlowAppInfo(p[0], p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: -1, p[3].toIntOrNull() ?: -1, p[4] == "1")
        }
    }
}

enum class LatItem { CHIP, THERMAL, POWER, MEMORY, CPU, RUNTIME, OUTPUT, BACKGROUND }

enum class LatReason {
    CHIP_HIGH, CHIP_MTK_HIGH, CHIP_LOWER, CHIP_OTHER, CHIP_UNKNOWN_OK, CHIP_UNKNOWN_SLOW, CHIP_UNKNOWN,
    THERMAL_OK, THERMAL_HOT, THERMAL_NA,
    POWER_OK, POWER_SAVE, BATTERY_LOW, BATTERY_OPT_ON,
    MEM_OK, MEM_LOW,
    CPU_OK, CPU_BUSY, CPU_PROC_ONLY,
    RT_NO_DATA, RT_BUFFER, RT_MARGIN, RT_LIMIT, RT_OK,
    OUT_BT, OUT_BT_SCO, OUT_OK,
    BG_NO_DATA, BG_SIMILAR, BG_WORSE,
}

enum class LatVerdict { NO_DATA, BUFFER_BOUND, MARGINAL, COMPUTE_BOUND }

enum class LatTip {
    /** 2.1.4-alpha.2: a target app has many dropped blocks and frequency-capped big cores while recording in the foreground */
    APP_THROTTLED,
    THROTTLED,
    /** The vocoder is set to NPU but isn't used: set it to automatic and test the speed again before advising a faster phone */
    NPU_VOCODER,
    FASTER_TIER, CHIP_UPGRADE, POWER_SAVE_OFF, COOL_DOWN, CHARGE, CLEAR_BG,
    BG_LOCK_RECENTS, BATTERY_OPT, BG_FLOAT, BG_GAME_QUALITY, LIGHT_VOICE, WIRED,
}

data class LatFinding(val item: LatItem, val level: LatLevel, val reasons: List<LatReason>)

data class LatencyReport(
    val chip: ChipTier,
    val verdict: LatVerdict,
    val findings: List<LatFinding>,
    /** De-duplicated suggestions sorted by priority */
    val tips: List<LatTip>,
    val bgWorse: Boolean,
    /** Target tier value of the FASTER_TIER suggestion (3 advanced / 1 standard), -1 if none */
    val fasterTier: Int,
)

object LatencyAdvisor {
    private fun worst(vararg l: LatLevel): LatLevel = l.filter { it != LatLevel.NA }.maxByOrNull { it.ordinal } ?: LatLevel.NA

    fun verdict(s: LatencySnapshot): LatVerdict {
        val r = s.rtf ?: return LatVerdict.NO_DATA
        if (!s.live) return LatVerdict.NO_DATA
        return when {
            r >= LatencyRules.RTF_LIMIT || s.recentDrops > 0 -> LatVerdict.COMPUTE_BOUND
            r < LatencyRules.RTF_BUFFER_BOUND -> LatVerdict.BUFFER_BOUND
            else -> LatVerdict.MARGINAL
        }
    }

    /** The next tier faster than the current one (power saving → standard 0.3s → advanced 0.25s → low latency 0.2s → fastest 0.15s → -1) */
    fun fasterTier(tierSetting: Int, blockMs: Int): Int = when {
        tierSetting == 5 -> -1
        tierSetting == 4 -> 5
        tierSetting == 3 -> 4
        tierSetting == 1 -> 3
        tierSetting == 2 -> 1
        // Auto: by the block length actually running
        blockMs in 1..150 -> -1
        blockMs in 151..200 -> 5
        blockMs in 201..250 -> 4
        blockMs in 251..300 -> 3
        else -> 1
    }

    /** Whether the background is clearly worse than the foreground (judged only when both sides have enough samples) */
    fun bgWorse(fg: PhaseStats?, bg: PhaseStats?): Boolean {
        if (fg == null || bg == null || fg.samples < LatencyRules.PHASE_MIN_SAMPLES || bg.samples < LatencyRules.PHASE_MIN_SAMPLES) return false
        if (bg.latencyMs - fg.latencyMs >= LatencyRules.BG_WORSE_MS) return true
        if (bg.rtf >= LatencyRules.RTF_BUFFER_BOUND && bg.rtf >= fg.rtf * LatencyRules.BG_WORSE_RTF_RATIO) return true
        // Dropped block / underrun frequency: per 100 samples
        val fr = (fg.drops + fg.under) * 100f / fg.samples
        val br = (bg.drops + bg.under) * 100f / bg.samples
        return br >= 1f && br >= fr * 2f
    }

    fun evaluate(s: LatencySnapshot): LatencyReport {
        val chip = ChipRule.classify(s.socManufacturer, s.socModel, s.hardware, s.board)
        val v = verdict(s)
        val rtf = if (v == LatVerdict.NO_DATA) null else s.rtf
        val chipLimited = ChipRule.limited(chip, rtf)
        val tips = LinkedHashSet<LatTip>()
        val f = ArrayList<LatFinding>()
        val high = v == LatVerdict.COMPUTE_BOUND

        // Chip
        f += when (chip) {
            ChipTier.SD8G3_PLUS -> LatFinding(LatItem.CHIP, LatLevel.OK, listOf(LatReason.CHIP_HIGH))
            ChipTier.MTK_9400_PLUS -> LatFinding(LatItem.CHIP, LatLevel.OK, listOf(LatReason.CHIP_MTK_HIGH))
            ChipTier.SNAPDRAGON_LOWER -> LatFinding(LatItem.CHIP, if (high) LatLevel.BAD else LatLevel.WARN, listOf(LatReason.CHIP_LOWER))
            ChipTier.MEDIATEK, ChipTier.OTHER -> LatFinding(LatItem.CHIP, if (high) LatLevel.BAD else LatLevel.WARN, listOf(LatReason.CHIP_OTHER))
            ChipTier.UNKNOWN -> when {
                rtf == null -> LatFinding(LatItem.CHIP, LatLevel.NA, listOf(LatReason.CHIP_UNKNOWN))
                chipLimited -> LatFinding(LatItem.CHIP, if (high) LatLevel.BAD else LatLevel.WARN, listOf(LatReason.CHIP_UNKNOWN_SLOW))
                else -> LatFinding(LatItem.CHIP, LatLevel.OK, listOf(LatReason.CHIP_UNKNOWN_OK))
            }
        }

        // Run state
        val ft = fasterTier(s.tierSetting, s.blockMs)
        f += when (v) {
            LatVerdict.NO_DATA -> LatFinding(LatItem.RUNTIME, LatLevel.NA, listOf(LatReason.RT_NO_DATA))
            LatVerdict.BUFFER_BOUND -> LatFinding(LatItem.RUNTIME, if (ft >= 0) LatLevel.WARN else LatLevel.OK, listOf(if (ft >= 0) LatReason.RT_BUFFER else LatReason.RT_OK))
            LatVerdict.MARGINAL -> LatFinding(LatItem.RUNTIME, LatLevel.WARN, listOf(LatReason.RT_MARGIN))
            LatVerdict.COMPUTE_BOUND -> LatFinding(LatItem.RUNTIME, LatLevel.BAD, listOf(LatReason.RT_LIMIT))
        }

        // Temperature
        val th = when {
            s.thermalStatus < 0 -> LatLevel.NA
            s.thermalStatus >= LatencyRules.THERMAL_BAD -> LatLevel.BAD
            s.thermalStatus >= LatencyRules.THERMAL_WARN -> LatLevel.WARN
            else -> LatLevel.OK
        }
        val bt = s.batteryTempC?.let { when { it >= LatencyRules.BATT_TEMP_BAD -> LatLevel.BAD; it >= LatencyRules.BATT_TEMP_WARN -> LatLevel.WARN; else -> LatLevel.OK } } ?: LatLevel.NA
        val cap = s.freqCapRatio?.let { when { it < LatencyRules.FREQ_CAP_BAD -> LatLevel.BAD; it < LatencyRules.FREQ_CAP_WARN -> LatLevel.WARN; else -> LatLevel.OK } } ?: LatLevel.NA
        val hr = s.thermalHeadroom?.takeIf { !it.isNaN() && it >= 0f }?.let { when { it >= LatencyRules.HEADROOM_BAD -> LatLevel.BAD; it >= LatencyRules.HEADROOM_WARN -> LatLevel.WARN; else -> LatLevel.OK } } ?: LatLevel.NA
        val ct = s.cpuTempC?.let { if (it >= LatencyRules.CPU_TEMP_WARN) LatLevel.WARN else LatLevel.OK } ?: LatLevel.NA
        val tl = worst(th, bt, cap, hr, ct)
        // 2.1.4-alpha.1: system thermal ≥ moderate, thermal headroom ≥ 0.9, or CPU sensor ≥ 95 °C → a separate "heat throttling" suggestion, placed first
        val throttled = s.thermalStatus >= LatencyRules.THERMAL_THROTTLE || hr == LatLevel.WARN || hr == LatLevel.BAD || ct == LatLevel.WARN
        f += LatFinding(LatItem.THERMAL, tl, listOf(when (tl) { LatLevel.NA -> LatReason.THERMAL_NA; LatLevel.OK -> LatReason.THERMAL_OK; else -> LatReason.THERMAL_HOT }))

        // Battery / power saving / battery optimization
        val pr = ArrayList<LatReason>()
        var pl = if (s.powerSave == null && s.batteryPct == null && s.ignoringBatteryOpt == null) LatLevel.NA else LatLevel.OK
        if (s.powerSave == true) { pr += LatReason.POWER_SAVE; pl = LatLevel.BAD }
        if (s.batteryPct != null && s.batteryPct <= LatencyRules.BATT_LOW_PCT && s.charging != true) { pr += LatReason.BATTERY_LOW; pl = worst(pl, LatLevel.WARN) }
        if (s.ignoringBatteryOpt == false) { pr += LatReason.BATTERY_OPT_ON; pl = worst(pl, LatLevel.WARN) }
        if (pr.isEmpty()) pr += LatReason.POWER_OK
        f += LatFinding(LatItem.POWER, pl, pr)

        // Memory
        val ratio = if (s.availMemMb != null && s.totalMemMb != null && s.totalMemMb > 0) s.availMemMb.toFloat() / s.totalMemMb else null
        val ml = when {
            s.lowMemory == true || (ratio != null && ratio < LatencyRules.MEM_BAD) -> LatLevel.BAD
            ratio != null && ratio < LatencyRules.MEM_WARN -> LatLevel.WARN
            ratio == null -> LatLevel.NA
            else -> LatLevel.OK
        }
        f += LatFinding(LatItem.MEMORY, ml, listOf(if (ml == LatLevel.WARN || ml == LatLevel.BAD) LatReason.MEM_LOW else LatReason.MEM_OK))

        // CPU
        val cl = s.sysCpuPct?.let { when { it >= LatencyRules.SYS_CPU_BAD -> LatLevel.BAD; it >= LatencyRules.SYS_CPU_WARN -> LatLevel.WARN; else -> LatLevel.OK } }
            ?: if (s.procCpuPct != null) LatLevel.OK else LatLevel.NA
        f += LatFinding(LatItem.CPU, cl, listOf(when { s.sysCpuPct == null -> LatReason.CPU_PROC_ONLY; cl == LatLevel.OK -> LatReason.CPU_OK; else -> LatReason.CPU_BUSY }))

        // Output device
        val ol = when (s.output) { LatOutput.BT_A2DP, LatOutput.BT_LE, LatOutput.BT_SCO -> LatLevel.WARN; LatOutput.UNKNOWN -> LatLevel.NA; else -> LatLevel.OK }
        f += LatFinding(LatItem.OUTPUT, ol, listOf(when (s.output) { LatOutput.BT_SCO -> LatReason.OUT_BT_SCO; LatOutput.BT_A2DP, LatOutput.BT_LE -> LatReason.OUT_BT; else -> LatReason.OUT_OK }))

        // Foreground / background comparison
        val enough = s.fg != null && s.bg != null && s.fg.samples >= LatencyRules.PHASE_MIN_SAMPLES && s.bg.samples >= LatencyRules.PHASE_MIN_SAMPLES
        val bw = bgWorse(s.fg, s.bg)
        f += LatFinding(LatItem.BACKGROUND, if (!enough) LatLevel.NA else if (bw) LatLevel.BAD else LatLevel.OK,
            listOf(if (!enough) LatReason.BG_NO_DATA else if (bw) LatReason.BG_WORSE else LatReason.BG_SIMILAR))

        // ---- Suggestions (de-duplicated, by priority)
        val fasterOk = ft >= 0 && v == LatVerdict.BUFFER_BOUND
        if (s.slowApp != null) tips += LatTip.APP_THROTTLED
        if (throttled) tips += LatTip.THROTTLED
        // NPU vocoder not used: change the vocoder setting and test again first; "get another phone" comes later then
        if (s.npuVocFailed) tips += LatTip.NPU_VOCODER
        if (high && chipLimited && !s.npuVocFailed) tips += LatTip.CHIP_UPGRADE           // Real-time factor near / above 1: another phone goes to the top
        if (fasterOk) tips += LatTip.FASTER_TIER
        if (chipLimited) tips += LatTip.CHIP_UPGRADE
        if (s.powerSave == true) tips += LatTip.POWER_SAVE_OFF
        if (tl == LatLevel.WARN || tl == LatLevel.BAD) tips += LatTip.COOL_DOWN
        if (LatReason.BATTERY_LOW in pr || (high && s.charging == false)) tips += LatTip.CHARGE
        if (ml == LatLevel.WARN || ml == LatLevel.BAD || cl == LatLevel.WARN || cl == LatLevel.BAD || high) tips += LatTip.CLEAR_BG
        if (bw) {
            tips += LatTip.BG_LOCK_RECENTS
            tips += LatTip.BATTERY_OPT
            tips += LatTip.BG_FLOAT
            tips += LatTip.BG_GAME_QUALITY
            // When the background is slower but there is still compute headroom (background real-time factor < limit), a faster tier can also cut a bit of latency
            val bgRtf = s.bg?.rtf ?: 1f
            if (ft >= 0 && bgRtf < LatencyRules.RTF_LIMIT && !high) tips += LatTip.FASTER_TIER
        }
        if (LatReason.BATTERY_OPT_ON in pr) tips += LatTip.BATTERY_OPT
        if (high) tips += LatTip.LIGHT_VOICE
        if (ol == LatLevel.WARN) tips += LatTip.WIRED
        return LatencyReport(chip, v, f, tips.toList(), bw, if (LatTip.FASTER_TIER in tips) ft else -1)
    }

    /**
     * 2.1.4-alpha.2: status-line real-time factor. The original basis = median phase load ÷ block length, counting only processed blocks; 27-version scheduling drops blocks when in-flight is full, dropped blocks don't enter the statistics,
     * and dropping also lets the remaining blocks contend for fewer cores and run faster, so under sustained overload the real-time factor comes out low (ks-tun log: 12 dropped blocks still showed RTF 0.85, inferred).
     * If [winDrop] blocks were dropped among the last [winN] admissions, processing is saturated: only winN blocks could be processed in that time, while demand was winN + winDrop blocks,
     * so the load lower bound = (winN + winDrop) / winN. Take the larger of the two; unchanged when nothing was dropped
     */
    fun effectiveRtf(work: Long, blk: Long, winN: Long, winDrop: Long): Float {
        if (blk <= 0L) return 0f
        val base = work.toFloat() / blk
        if (winDrop <= 0L || winN <= 0L) return base
        return maxOf(base, (winN + winDrop).toFloat() / winN)
    }

    /** Status line "smooth / slow": true = smooth */
    fun fluent(rtf: Float, recentDrops: Long): Boolean = rtf < LatencyRules.FLUENT_RTF_MAX && recentDrops == 0L

    /**
     * Vocoder set to NPU ([vocSetting] = 3), voice changing on, and the tier note carries the "NPU vocoder not usable" mark (written when the engine falls back to NEON / ORT) → no NPU vocoder this time.
     * Only the mark counts: after stepping down the note doesn't name the vocoder, so a missing "NPU vocoder" proves nothing
     */
    fun npuVocMissing(vocSetting: Int, live: Boolean, bench: String): Boolean =
        vocSetting == 3 && live && bench.contains(NpuVocFallback.NOTE)

    /** One-line summary for logs / export (Chinese, not translated) */
    fun logLine(s: LatencySnapshot, r: LatencyReport): String = buildString {
        append("chip=").append(listOfNotNull(s.socModel, s.hardware, s.board).filter { it.isNotBlank() }.joinToString("/").ifEmpty { "?" }).append("(").append(r.chip).append(")")
        append(" verdict=").append(r.verdict)
        append(" real-time factor=").append(s.rtf?.let { "%.2f".format(it) } ?: "-").append(" latency about=").append(s.latencyMs ?: "-").append("ms")
        append(" tier=").append(s.tierSetting).append(" block=").append(s.blockMs).append("ms backend=").append(s.backend.ifEmpty { "?" })
        append(" recent dropped blocks=").append(s.recentDrops)
        append(" thermal=").append(s.thermalStatus).append(" thermal headroom=").append(s.thermalHeadroom?.takeIf { !it.isNaN() }?.let { "%.2f".format(it) } ?: "-")
            .append(" CPU temperature=").append(s.cpuTempC?.let { "%.0f".format(it) } ?: "-").append(" battery temperature=").append(s.batteryTempC?.let { "%.1f".format(it) } ?: "-")
        append(" big-core limit ratio=").append(s.freqCapRatio?.let { "%.2f".format(it) } ?: "-").append(" current ratio=").append(s.freqCurRatio?.let { "%.2f".format(it) } ?: "-")
        append(" battery=").append(s.batteryPct ?: "-").append(" charging=").append(s.charging ?: "-").append(" battery saver=").append(s.powerSave ?: "-").append(" battery optimization off=").append(s.ignoringBatteryOpt ?: "-")
        append(" memory free=").append(s.availMemMb ?: "-").append("/").append(s.totalMemMb ?: "-").append("MB low=").append(s.lowMemory ?: "-").append(" process PSS=").append(s.procPssMb ?: "-").append("MB")
        append(" process CPU=").append(s.procCpuPct?.let { "%.0f%%".format(it) } ?: "-").append(" system CPU=").append(s.sysCpuPct?.let { "%.0f%%".format(it) } ?: "not readable")
        append(" output=").append(s.output)
        append(" NPU vocoder not used=").append(s.npuVocFailed)
        append(" throttled app=").append(s.slowApp?.let { "${it.pkg}/dropped ${it.dropPct}%/big cores ${it.bigMhz}MHz(${it.freqPct}%)/${if (it.sched27) "v27" else "PR3"}" } ?: "-")
        append(" | foreground=").append(phase(s.fg)).append(" background=").append(phase(s.bg)).append(" clearly worse in the background=").append(r.bgWorse)
        append(" | items=").append(r.findings.joinToString(",") { "${it.item}:${it.level}" })
        append(" | advice=").append(r.tips.joinToString(","))
    }

    fun phase(p: PhaseStats?): String = p?.let { "n${it.samples}/${it.latencyMs}ms/RTF${"%.2f".format(it.rtf)}/dropped ${it.drops}/underruns ${it.under}" } ?: "-"
}

/**
 * During real-time voice changing, accumulates latency, real-time factor, dropped-block / underrun increments separately for app foreground / background (fed once per status poll),
 * and also records the dropped blocks within the last [LatencyRules.RECENT_WINDOW_MS] for the status line "smooth / slow". Thread-safe.
 */
class LatencyStats {
    private class Acc { var n = 0; var lat = 0L; var rtf = 0.0; var drops = 0L; var under = 0L }
    private var fg = Acc(); private var bg = Acc()
    private var lastDrop = -1L; private var lastUnder = -1L
    private val recent = ArrayDeque<LongArray>()   // [t, dropped-block increment this time]

    @Synchronized fun reset() { fg = Acc(); bg = Acc(); lastDrop = -1L; lastUnder = -1L; recent.clear() }

    /** When a counter wraps around (restarts from 0 after an engine reload / hot switch), take the current value as the increment */
    private fun delta(cur: Long, last: Long): Long = when { cur < 0 -> 0; last < 0 -> 0; cur >= last -> cur - last; else -> cur }

    /**
     * [rtf] < 0 means this time had no inference block (waiting for speech); only dropped-block / underrun increments are recorded, not counted in the average.
     */
    @Synchronized fun add(tMs: Long, foreground: Boolean, latencyMs: Long, rtf: Float, dropCum: Long, underCum: Long) {
        val a = if (foreground) fg else bg
        val dd = delta(dropCum, lastDrop); val du = delta(underCum, lastUnder)
        if (dropCum >= 0) lastDrop = dropCum
        if (underCum >= 0) lastUnder = underCum
        a.drops += dd; a.under += du
        if (dd > 0) recent.addLast(longArrayOf(tMs, dd))
        while (recent.isNotEmpty() && tMs - recent.first()[0] > LatencyRules.RECENT_WINDOW_MS) recent.removeFirst()
        if (rtf >= 0f) { a.n++; a.lat += latencyMs; a.rtf += rtf }
    }

    @Synchronized fun recentDrops(tMs: Long): Long {
        while (recent.isNotEmpty() && tMs - recent.first()[0] > LatencyRules.RECENT_WINDOW_MS) recent.removeFirst()
        return recent.sumOf { it[1] }
    }

    @Synchronized fun phase(foreground: Boolean): PhaseStats? {
        val a = if (foreground) fg else bg
        if (a.n == 0) return null
        return PhaseStats(a.n, a.lat / a.n, (a.rtf / a.n).toFloat(), a.drops, a.under)
    }
}
