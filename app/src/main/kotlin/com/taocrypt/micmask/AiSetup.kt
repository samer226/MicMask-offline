package com.taocrypt.micmask

internal fun tierLabel(t: Int) = when (t) { 5 -> tr("极速 0.15s"); 4 -> tr("低延迟 0.2s"); 3 -> tr("高级 0.25s"); 1 -> tr("标准 0.3s"); 2 -> tr("省电 0.5s"); else -> tr("自动") }

/** The settings of AI → Advanced that decide whether the AI voice keeps up. [tier] and [vocoder] as in LiveRvc.tune / setVocoder. Kept as text: what the last speed test suggests */
internal data class AiSetup(val tier: Int, val fcpe: Boolean, val vocoder: Int, val hubNpu: Boolean, val beside: Boolean, val feat: Int, val syn: Int) {
    fun pack() = listOf(tier, if (fcpe) 1 else 0, vocoder, if (hubNpu) 1 else 0, if (beside) 1 else 0, feat, syn).joinToString(",")
    /** Name and value of every setting, for the screen */
    fun rows() = listOf(tr("档位") to tierLabel(tier), tr("音高算法") to (if (fcpe) "FCPE" else "RMVPE"), tr("声码器") to (listOf(tr("自动"), "ORT", "NEON", "NPU", "GPU").getOrNull(vocoder) ?: "?"),
        "HuBERT" to (if (hubNpu) "NPU" else "CPU"), tr("音高同时算") to (if (beside) tr("开") else tr("关")), tr("线程") to "$feat / $syn")

    companion object {
        fun parse(s: String?) = s?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 7 }?.let { AiSetup(it[0], it[1] == 1, it[2], it[3] == 1, it[4] == 1, it[5], it[6]) }

        /** What suits the phone [r] was measured on. [vocoder] = the way that won there, [now] = the settings in use */
        fun suggest(r: SpeedReport, vocoder: Int, now: AiSetup): AiSetup {
            fun block(x: SpeedReport) = x.best()?.blockMs ?: Int.MAX_VALUE
            // FCPE takes a quarter of the time and is a little less exact: where RMVPE is too slow for 0.3 s. The NPU only does RMVPE
            val light = r.withLight()?.takeIf { now.fcpe || !r.hubNpu && block(r) > 300 && block(it) < block(r) }
            // Shorter than 0.3 s computes more often for the same sound: only with time to spare. Automatic = 0.3 s that can still go down to 0.5 s by itself
            val tier = when ((light ?: r).possible().firstOrNull { it.loadPct <= if (it.blockMs < 300) 60 else 80 }?.blockMs) { 150 -> 5; 200 -> 4; 250 -> 3; 300 -> 0; else -> 2 }
            return AiSetup(tier, now.fcpe || light != null, vocoder, r.hubNpu, r.beside, now.feat, now.syn)
        }

        /** The verdict on trained voices in one sentence */
        fun verdict(r: SpeedReport) = when (r.fit()) {
            Fit.SMOOTH -> r.best()!!.let { tr("训练的音色：流畅。每 {0} 秒算一次，声音约晚 {1} 毫秒", it.blockMs / 1000f, it.delayMs) }
            Fit.TIGHT -> tr("训练的音色：勉强。别的应用一忙就会断音")
            Fit.NO -> tr("训练的音色：跟不上")
        }
        /** Cloned voices, [cost] = ms per piece with 3, 2 and 1 refinement steps */
        fun verdict(cost: LongArray) = Mv2Steps.fitting(cost).let { n -> when (fit(cost)) {
            Fit.SMOOTH -> if (n == Mv2Steps.MAX) tr("克隆的音色：流畅") else tr("克隆的音色：细化减到 {0} 步就流畅", n)
            Fit.TIGHT -> tr("克隆的音色：勉强。别的应用一忙就会断音")
            Fit.NO -> tr("克隆的音色：跟不上")
        } }
        fun fit(cost: LongArray) = Fit.of((cost.min() * 100 / MeanVc2Live.BLOCK_MS).toInt())
    }
}
