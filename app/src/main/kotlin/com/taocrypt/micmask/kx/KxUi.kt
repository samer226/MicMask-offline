package com.taocrypt.micmask.kx

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * UI helpers for the kX Rack (shared by the floating mixer / sound card page, pure Kotlin, unit-testable):
 * - plugin parameter name translation: all numbers in a name are replaced by {0}{1}… before lookup (a name like 'input 3 level' looks up the template "Input {0} level", then puts the 3 back), so en.json needs only one template;
 * - parameter value display (by [KxP.unit]);
 * - picking the 'main parameters' of the compact state;
 * - rack total gain estimate (runs a test signal offline with the reference engine, for the 'gain too high' hint).
 */
object KxUi {
    private val DIGITS = Regex("\\d+")

    /** Parameter name → translation template + number arguments (i18n_check collects templates by the same rule) */
    fun template(name: String): Pair<String, List<String>> {
        val nums = ArrayList<String>()
        var k = 0
        val t = DIGITS.replace(name) { m -> nums += m.value; "{${k++}}" }
        return t to nums
    }

    /** Parameter name display: tr is passed in by the caller (the injected process / unit tests have no UI translation) */
    fun label(name: String, tr: (String, Array<Any?>) -> String): String {
        val (t, n) = template(name)
        return tr(t, n.toTypedArray())
    }

    /** Parameter value display (without the name). Showing on / off for switches (0..1) is handled by the caller */
    fun value(p: KxP, v: Int): String = when (p.unit) {
        "dB" -> "$v dB"
        "cB" -> fmt1(v / 10.0) + " dB"
        "ddB" -> if (v <= -480) "-∞ dB" else fmt1(v / 10.0) + " dB"
        "ms" -> "$v ms"
        "Hz" -> "$v Hz"
        "%" -> "$v%"
        "ct" -> "$v ct"
        "lvl" -> fmt1((v.toLong() and 0xffffffffL) * 100.0 / 0x7fffffff) + "%"
        "x4" -> fmt1((v.toLong() and 0xffffffffL) * 4.0 / 0x7fffffff) + "×"
        "eqf" -> fmtHz(24.0 * Math.pow(10.0, v / 16384.0))
        "pos" -> fmtHz(v.toDouble())
        "q" -> fmt1(v / 100.0)
        else -> v.toString()
    }

    fun isSwitch(p: KxP) = p.min == 0 && p.max == 1

    /**
     * test13: tap a parameter number to type it — converts the raw value to the display unit (dB / ms / Hz / % …) by [KxP.unit], returns value shown, minimum, maximum, step, unit text.
     * Logarithmic / non-linear units (eqf) give the range from the converted endpoints; [fromInput] converts back to the raw value, rounds to step and clamps to min..max.
     */
    class InputSpec(val min: Float, val max: Float, val step: Float, val unit: String)
    private fun u32(v: Int) = (v.toLong() and 0xffffffffL).toDouble()
    fun toInput(p: KxP, v: Int): Float = when (p.unit) {
        "cB", "ddB" -> v / 10f
        "lvl" -> (u32(v) * 100.0 / 0x7fffffff).toFloat()
        "x4" -> (u32(v) * 4.0 / 0x7fffffff).toFloat()
        "eqf" -> (24.0 * Math.pow(10.0, v / 16384.0)).toFloat()
        "q" -> v / 100f
        else -> v.toFloat()
    }
    fun inputSpec(p: KxP): InputSpec {
        val a = toInput(p, p.min); val b = toInput(p, p.max)
        val step = when (p.unit) { "cB", "ddB" -> 0.1f * maxOf(1, p.step); "lvl", "x4", "q" -> 0.01f; "eqf" -> 1f; else -> maxOf(1, p.step).toFloat() }
        val unit = when (p.unit) { "cB", "ddB", "dB" -> "dB"; "lvl", "%" -> "%"; "x4" -> "×"; "eqf", "pos", "Hz" -> "Hz"; "ms" -> "ms"; "ct" -> "ct"; else -> "" }
        return InputSpec(minOf(a, b), maxOf(a, b), step, unit)
    }
    fun fromInput(p: KxP, x: Float): Int {
        val raw: Double = when (p.unit) {
            "cB", "ddB" -> x * 10.0
            "lvl" -> x / 100.0 * 0x7fffffff
            "x4" -> x / 4.0 * 0x7fffffff
            "eqf" -> if (x <= 0f) p.min.toDouble() else 16384.0 * log10(x / 24.0)
            "q" -> x * 100.0
            else -> x.toDouble()
        }
        val lo = p.min.toLong(); val hi = p.max.toLong()
        var v = Math.round(raw).coerceIn(minOf(lo, hi), maxOf(lo, hi))
        val step = maxOf(1, p.step).toLong()
        if (step > 1) v = lo + Math.round((v - lo).toDouble() / step) * step
        return v.coerceIn(minOf(lo, hi), maxOf(lo, hi)).toInt()
    }

    private fun fmt1(x: Double) = if (abs(x) >= 100) x.toInt().toString() else String.format(java.util.Locale.ROOT, "%.1f", x)
    private fun fmtHz(x: Double) = if (x >= 1000) String.format(java.util.Locale.ROOT, "%.2f kHz", x / 1000) else "${x.toInt()} Hz"

    /** Slider position 0..1 ↔ parameter value (large-range parameters such as "lvl" are computed as long to avoid overflow) */
    fun toPos(p: KxP, v: Int): Float {
        val span = p.max.toLong() - p.min.toLong(); if (span <= 0) return 0f
        return ((v.toLong() - p.min).toDouble() / span).toFloat().coerceIn(0f, 1f)
    }
    fun fromPos(p: KxP, f: Float): Int {
        val span = p.max.toLong() - p.min.toLong(); if (span <= 0) return p.min
        val step = maxOf(1, p.step).toLong()
        var v = p.min + Math.round(f.coerceIn(0f, 1f).toDouble() * span)
        if (step > 1) v = p.min + (v - p.min) / step * step
        return v.coerceIn(p.min.toLong(), p.max.toLong()).toInt()
    }

    /**
     * Effect types that leave a 'tail', judged by plugin type name (not the instance name in the pack) + delay memory: reverb / echo (delay + feedback).
     * Instance names in users' packs often have nothing to do with the plugin type; when you bypass the reverb and still hear a string of echoes, this mark helps find the cause.
     */
    const val TAIL_NONE = 0; const val TAIL_REVERB = 1; const val TAIL_ECHO = 2
    private val REVERB = Regex("(?i)reverb|混响")
    private val ECHO = Regex("(?i)delay|echo|回声")
    fun tailKind(s: KxSlot): Int {
        if (s.status == KxRack.SKIP) return TAIL_NONE
        val n = (s.def?.kxName ?: "") + " " + s.mc.name
        val mem = s.mc.itram + s.mc.xtram
        return when {
            REVERB.containsMatchIn(n) -> TAIL_REVERB
            ECHO.containsMatchIn(n) && mem >= 4800 -> TAIL_ECHO   // only delay lines ≥ 100 ms count as echo (short delays are flanger / chorus types)
            else -> TAIL_NONE
        }
    }

    class Ref(val slot: KxSlot, val idx: Int) { val p: KxP get() = slot.paramDefs[idx] }

    private val MAIN_WORDS = listOf("输出增益", "输出电平", "主输出推子", "增益", "湿声", "混响电平", "电平", "音高", "阈值", "压缩比")

    /** Compact-state main parameters: pick n continuous parameters from 'supported' plugins by name priority (except switches, reserved items, raw registers) */
    fun mainParams(rack: KxRack, n: Int = 4): List<Ref> {
        val cand = ArrayList<Pair<Int, Ref>>()
        for (s in rack.slots) {
            if (s.status == KxRack.SKIP) continue
            s.paramDefs.forEachIndexed { i, p ->
                if (isSwitch(p) || p.max <= p.min || p.name == "保留" || p.unit == "lvl" || p.unit == "x4") return@forEachIndexed
                val w = MAIN_WORDS.indexOfFirst { p.name.contains(it) }
                if (w >= 0) cand += (w * 10 + if (s.status == KxRack.OK) 0 else 5) to Ref(s, i)
            }
        }
        val seen = HashSet<String>()
        return cand.sortedBy { it.first }.map { it.second }.filter { seen.add(it.slot.pgm.toString() + ":" + it.p.name) }.take(n)
    }

    /** Rack gain estimate result: dB (output RMS / input RMS), clipping ratio (share of samples with |y| ≥ 0.99) */
    class Gain(val db: Double, val clip: Double) {
        /** 'Gain too high': estimated gain ≥ +12 dB or clipping ≥ 1% */
        val high get() = db >= HIGH_DB || clip >= 0.01
    }
    const val HIGH_DB = 12.0

    /**
     * Offline estimate: speech-band noise at -18 dBFS RMS (white noise through first-order low-pass + high-pass, fixed seed), run 0.6 s at 48 kHz, the first 0.1 s not counted.
     * Only a rough estimate (compressor / gate plugins behave differently with a real voice), so the UI says 'estimated'.
     */
    fun estimateGain(img: IntArray, seconds: Double = 0.6): Gain {
        val e = KxRefEngine(img)
        val n = (48000 * seconds).toInt(); val warm = 4800
        val blk = 480; val buf = FloatArray(blk)
        var seed = 0x2545F491; var lp = 0.0; var hpPrev = 0.0; var hpOut = 0.0
        var inSum = 0.0; var outSum = 0.0; var clip = 0; var cnt = 0
        val src = FloatArray(blk)
        var done = 0
        while (done < n) {
            for (i in 0 until blk) {
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val w = seed / 2147483648.0
                lp += 0.25 * (w - lp)                  // ~2 kHz low-pass
                hpOut = 0.995 * (hpOut + lp - hpPrev); hpPrev = lp   // ~40 Hz high-pass
                src[i] = (hpOut * 0.9).toFloat()
            }
            // normalise to -18 dBFS RMS
            var s2 = 0.0; for (i in 0 until blk) s2 += src[i] * src[i].toDouble()
            val g = if (s2 > 0) 0.1259 / sqrt(s2 / blk) else 0.0
            for (i in 0 until blk) { src[i] = (src[i] * g).toFloat(); buf[i] = src[i] }
            e.process(buf, blk)
            if (done >= warm) for (i in 0 until blk) {
                val y = buf[i].toDouble(); val x = src[i].toDouble()
                if (y.isNaN()) continue
                inSum += x * x; outSum += y * y; cnt++
                if (abs(y) >= 0.99) clip++
            }
            done += blk
        }
        if (cnt == 0 || inSum <= 0) return Gain(0.0, 0.0)
        val db = if (outSum <= 1e-20) -120.0 else 10 * log10(outSum / inSum)
        return Gain(db, clip.toDouble() / cnt)
    }
}
