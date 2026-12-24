package com.taocrypt.micmask

/** What the AI voice can do on this phone: with time to spare / only just, other apps make it stutter / not at all */
internal enum class Fit { SMOOTH, TIGHT, NO;
    companion object { fun of(loadPct: Int) = if (loadPct <= 80) SMOOTH else if (loadPct <= 100) TIGHT else NO }
}

/**
 * Numbers of a speed test, with both AI stages running at the same time as in real use. [listen] = speech analysis and pitch, [speak] = making the voice, for pieces of [blockMs]; [serial] = one after the other, on phones
 * with few fast cores. [ways] = the [speak] time of every way that was tried. [light] = [listen] and [speak] with the lighter pitch method FCPE, if it was there to try.
 * Travels as the tail of LiveRvc.benchCfg: "GPU;1;beside;t=120,80,300,0;v=ORT:210,NEON:95,GPU:80;f=70,75".
 */
internal class SpeedReport(val kind: String, val hubNpu: Boolean, val beside: Boolean, val listen: Long, val speak: Long, val blockMs: Int, val serial: Boolean, val ways: List<Pair<String, Long>>, val light: Pair<Long, Long>? = null) {
    /** What a block length means on this phone. [loadPct] over 100 = the sound breaks up, over 80 = no reserve for other apps. [delayMs] = the piece and the computing; the app you talk in adds its own delay */
    class Option(val blockMs: Int, val loadPct: Int, val delayMs: Int)

    fun possible() = BLOCKS.map { b ->
        // Up to 0.3 s every length runs the 0.3 s model and only keeps a shorter piece of the result; 0.5 s has its own model, whose work grows with its length
        val s = speak * frames(b) / frames(blockMs)
        Option(b, ((if (serial) listen + s else maxOf(listen, s)) * 100 / b).toInt(), (b + listen + s).toInt())
    }
    /** The shortest one that runs smoothly */
    fun best() = possible().firstOrNull { it.loadPct <= 80 }
    fun fit() = Fit.of(possible().minOf { it.loadPct })
    /** The same phone with FCPE for the pitch; null = not measured */
    fun withLight() = light?.let { (l, s) -> SpeedReport(kind, hubNpu, beside, l, s, blockMs, serial, ways) }

    companion object {
        val BLOCKS = listOf(150, 200, 250, 300, 500)
        private fun frames(block: Int) = maxOf(block, 300) / 10 + LiveRvc.XF_FR

        fun tail(listen: Long, speak: Long, blockMs: Int, serial: Boolean, ways: List<Pair<String, Long>>, light: LongArray? = null) =
            ";t=$listen,$speak,$blockMs,${if (serial) 1 else 0};v=" + ways.joinToString(",") { "${it.first}:${it.second}" } + (light?.let { ";f=${it[0]},${it[1]}" } ?: "")

        /** Cloned voices: ms per piece with 3, 2 and 1 refinement steps */
        fun clone(cost: LongArray) = "MV2;0;m=" + cost.joinToString(",")
        fun parseClone(cfg: String) = cfg.takeIf { it.startsWith("MV2;") }?.substringAfter(";m=", "")?.split(',')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == Mv2Steps.MAX }?.toLongArray()

        /** null = no measured times in it */
        fun parse(cfg: String): SpeedReport? = runCatching {
            val p = cfg.split(';'); fun part(k: String) = p.firstOrNull { it.startsWith("$k=") }?.drop(2)
            val t = part("t")!!.split(',').map { it.toLong() }
            SpeedReport(p[0], p[1] == "1", "beside" in p, t[0], t[1], t[2].toInt(), t[3] == 1L,
                part("v").orEmpty().split(',').mapNotNull { w -> w.split(':').takeIf { it.size == 2 }?.let { it[0] to it[1].toLong() } },
                part("f")?.split(',')?.map { it.toLong() }?.let { it[0] to it[1] })
        }.getOrNull()
    }
}
