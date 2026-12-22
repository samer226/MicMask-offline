package com.taocrypt.micmask

/** The official model repository stores big files as pieces named `base__hubert_dyn8.onnx.p00`, `.p01` … (three digits for the voice cloning files), so that is what a browser downloads; Import joins them */
internal object Pieces {
    /** Real file name and piece number; browsers add " (1)" to repeated downloads, and some add ".bin" */
    val RE = Regex("""^(?:.*__)?(.+?)(?:\s*\(\d{1,3}\))?\.p(\d{2,3})(?:\s*\(\d{1,3}\)|\.bin)*$""")

    /** Real file name → its pieces in order, or null if some are missing. All pieces are equally big except the last, which is smaller ([size] -1 = unknown) */
    fun <T> group(files: List<T>, name: (T) -> String, size: (T) -> Long): Map<String, List<T>?> =
        files.mapNotNull { f -> RE.find(name(f))?.let { Triple(it.groupValues[1], it.groupValues[2].toInt(), f) } }.groupBy { it.first }.mapValues { (_, l) ->
            val p = l.distinctBy { it.second }.sortedBy { it.second }
            val s = p.map { size(it.third) }
            val whole = s.any { it < 0 } || s.size > 1 && s.dropLast(1).all { it == s[0] } && s.last() < s[0]
            p.map { it.third }.takeIf { p.last().second == p.size - 1 && whole }
        }
}
