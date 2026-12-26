package com.taocrypt.micmask

/**
 * Per-app voices (basic mode): a voice preset per app; when that app starts using the mic the voice switches,
 * and when it stops (or an app without one records) the voice from before the first switch comes back,
 * unless the user changed the switched-to voice meanwhile (then their edit stays).
 */
object AppVoices {
    sealed class Act { data class Apply(val preset: String) : Act(); object Restore : Act(); object Forget : Act(); object None : Act() }

    /**
     * [pkg] the app recording now ("" = none), [map] package → preset name, [applied] the preset switched to earlier
     * (null = nothing switched), [current] the preset name the basic page shows now ("Custom" after an edit).
     */
    fun decide(pkg: String, map: Map<String, String>, applied: String?, current: String): Act {
        val want = map[pkg]
        if (want != null) return if (want == applied && current == applied) Act.None else Act.Apply(want)
        if (applied == null) return Act.None
        return if (current == applied) Act.Restore else Act.Forget
    }

    /** One "package<TAB>preset" per line (package names never hold tabs or line breaks; preset names are cleaned of them) */
    fun encode(map: Map<String, String>): String = map.entries.joinToString("\n") { (k, v) -> k + "\t" + v.replace(Regex("[\t\n\r]"), " ") }
    fun decode(s: String?): Map<String, String> = s.orEmpty().lines().mapNotNull { l ->
        val i = l.indexOf('\t'); if (i <= 0) null else (l.substring(0, i).trim() to l.substring(i + 1).trim()).takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }
    }.toMap()
}
