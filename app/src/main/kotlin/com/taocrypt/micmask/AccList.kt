package com.taocrypt.micmask

/**
 * test14: playlist of imported backing tracks (multiple). Each is decoded to files/acc/<id>.pcm (48k mono s16le); the list and current track are stored in Prefs:
 * acc_list ([encode]), acc_cur, acc_loop_mode ([AccLoop]). Pure logic, JVM unit tests in AccListTest.
 */
data class AccItem(val id: String, val name: String, val lenMs: Int)

object AccLoop {
    /** stop after this track finishes */
    const val ONE = 0
    /** single-track loop (AccPlayer.looping in the injected process) */
    const val REPEAT_ONE = 1
    /** list loop: play the next track automatically when one finishes, back to the first after the last */
    const val REPEAT_ALL = 2
    fun next(m: Int) = (m + 1) % 3
    fun clamp(m: Int) = if (m in ONE..REPEAT_ALL) m else ONE
}

object AccList {
    /** one track per line: id \t lenMs \t name (tabs / newlines in the name replaced by spaces) */
    fun encode(items: List<AccItem>): String = items.joinToString("\n") { "${it.id}\t${it.lenMs}\t${it.name.replace('\t', ' ').replace('\n', ' ')}" }

    fun decode(s: String?): List<AccItem> = s.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t', limit = 3)
        if (p.size < 3 || p[0].isBlank() || !p[0].all { it.isLetterOrDigit() || it == '_' || it == '-' }) null
        else AccItem(p[0], p[2], p[1].toIntOrNull()?.coerceAtLeast(0) ?: 0)
    }.distinctBy { it.id }

    /** manual "Next / Previous": always wraps around */
    fun step(items: List<AccItem>, cur: String, dir: Int): String? {
        if (items.isEmpty()) return null
        val i = items.indexOfFirst { it.id == cur }
        if (i < 0) return items.first().id
        return items[((i + dir) % items.size + items.size) % items.size].id
    }

    /** which track follows one that finished naturally: only list loop continues (last wraps to first); null = stop */
    fun afterEnd(items: List<AccItem>, cur: String, mode: Int): String? =
        if (mode != AccLoop.REPEAT_ALL || items.isEmpty()) null else step(items, cur, 1)

    /** current track after deleting one: deleted not current → unchanged; current → next one at the same position (else the previous), empty list = "" */
    fun afterRemove(items: List<AccItem>, cur: String, removed: String): String {
        if (cur != removed) return cur
        val i = items.indexOfFirst { it.id == removed }
        val rest = items.filter { it.id != removed }
        if (rest.isEmpty()) return ""
        return rest[i.coerceIn(0, rest.size - 1)].id
    }

    /** detecting natural end: playing on the last tick, stopped on this one, and position near the end (not a pause tapped by the user) */
    fun endedNaturally(wasPlaying: Boolean, playing: Boolean, posMs: Int, lenMs: Int): Boolean =
        wasPlaying && !playing && lenMs > 0 && posMs >= lenMs - 300

    fun newId(now: Long, n: Int): String = "a${now.toString(36)}$n"
}
