package com.taocrypt.micmask

import com.taocrypt.micmask.backup.MiniJson
import kotlin.math.log10

/**
 * What is known about a sound in the library; saved as <name>.json next to <name>.pcm. [source] = [BASIC], [AI], [TTS] or "" (imported).
 * [key] is equal for recordings that sound like the same person, see MainViewModel.voiceKey; [loud] = dBFS of the speech in it; [cover] = may be played to bridge a gap, [talk] = may fill the user's own pauses (talk time)
 */
data class RecInfo(val source: String = "", val voice: String = "", val key: String = "", val settings: String = "", val lang: String = "", val created: Long = 0L,
                   val tags: List<String> = emptyList(), val loud: Float = 0f, val text: String = "", val fav: Boolean = false, val cover: Boolean = false, val talk: Boolean = false,
                   /** Words, separated by commas: typed in "Speak", this recording is played in their place */ val cue: String = "") {
    fun encode(): String = MiniJson.write(mapOf("source" to source, "voice" to voice, "key" to key, "settings" to settings, "lang" to lang, "created" to created, "tags" to tags, "loud" to loud, "text" to text, "fav" to fav, "cover" to cover, "talk" to talk, "cue" to cue))

    companion object {
        const val BASIC = "basic"; const val AI = "ai"; const val TTS = "tts"
        /** Characters of [text]: ten minutes of fast speech */
        const val MAX_TEXT = 20_000
        /** Also reads files out of a backup: anything damaged becomes the default */
        fun decode(s: String): RecInfo? = (runCatching { MiniJson.parse(s) }.getOrNull() as? Map<*, *>)?.let { o ->
            fun t(k: String, max: Int = 200) = (o[k] as? String).orEmpty().take(max)
            RecInfo(t("source"), t("voice"), t("key"), t("settings", 2000), t("lang", 8), (o["created"] as? Number)?.toLong() ?: 0L, tags(((o["tags"] as? List<*>) ?: emptyList<Any>()).joinToString(",")),
                (o["loud"] as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: 0f, t("text", MAX_TEXT), o["fav"] == true, o["cover"] == true, o["talk"] == true, t("cue")) }

        /** "a, b；c" → [a, b, c] */
        fun tags(typed: String): List<String> = typed.split(',', '，', ';', '；', '\n').map { it.trim().take(30) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(20)

        /** dBFS of the louder half of the 20 ms pieces that are not silence, so pauses don't count; -90 = nothing in it */
        fun loudness(pcm: ShortArray): Float {
            val e = pcm.indices.step(960).map { i -> var s = 0.0; val n = minOf(960, pcm.size - i); for (j in i until i + n) { val v = pcm[j] / 32768.0; s += v * v }; s / n }.filter { it > 1e-6 }.sortedDescending()
            if (e.isEmpty()) return -90f
            return (10 * log10(e.take((e.size + 1) / 2).average())).toFloat()
        }
    }
}

/** What the library page shows; null = everything */
data class RecFilter(val group: String? = null, val source: String? = null, val voice: String? = null, val lang: String? = null, val tag: String? = null) {
    val off get() = this == RecFilter()
    fun fits(s: SoundBoard.Sound): Boolean = (group == null || s.pack == group) && (source == null || s.info?.source == source) && (voice == null || s.info?.voice == voice) &&
        (lang == null || s.info?.lang == lang) && (tag == null || s.info?.tags?.any { it.equals(tag, ignoreCase = true) } == true)
}
