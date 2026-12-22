package com.taocrypt.micmask.inject

/**
 * Format of the entries in "Chosen apps" / the allowlist of the in-process feed (round5: clones ticked per user; pure logic, no Android API, no tr(), JVM unit tests in TargetSpecTest).
 *
 * The setting is still a comma-separated string (prefs qqInjectTarget) / a string set (prefs zyg_targets); each entry is one of two:
 *  - `package@userId`: only this app of this user (what ticking in the new screen writes). The main space is `package@0` (the user the app itself runs in).
 *  - `package`: old setting (before round5). Its meaning stays = main space + all clones (the injection side adds the clones by appId).
 *    On screen it shows as ticked for every user of this app; only when the user first changes one of them does it turn into explicit entries for "all users listed at that moment" (lazy migration).
 *
 * targets.txt of the module (in-process feed): first one line per package with the bare package name (all an old module understands, meaning every user), then the `package@userId` lines;
 * a new module that sees `@` lines for a package loads only for these users, otherwise by the bare name (all users). Same logic as listed() in loader.cpp, see [moduleHit].
 */
object TargetSpec {
    data class Entry(val pkg: String, val user: Int?)

    private val PKG = Regex("[A-Za-z0-9_.]{3,220}")

    fun validPkg(p: String): Boolean = PKG.matches(p) && p.contains('.')

    fun parseToken(t: String): Entry? {
        val s = t.trim()
        if (s.isEmpty()) return null
        val at = s.indexOf('@')
        if (at < 0) return Entry(s, null)
        val u = s.substring(at + 1).toIntOrNull() ?: return null
        if (u < 0) return null
        return Entry(s.substring(0, at), u)
    }

    fun tokens(text: String): List<String> = text.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun parse(text: String): List<Entry> = tokens(text).mapNotNull { parseToken(it) }.distinct()

    fun token(pkg: String, user: Int): String = "$pkg@$user"

    fun pkgOf(token: String): String = token.trim().substringBefore('@')

    fun pkgs(tokens: Collection<String>): Set<String> = tokens.mapNotNull { parseToken(it)?.pkg }.toCollection(LinkedHashSet())

    /** Whether this item ([pkg] of user [user]) is ticked: there is the old bare name or the matching explicit entry */
    fun isOn(sel: Set<String>, pkg: String, user: Int): Boolean = pkg in sel || token(pkg, user) in sel

    /**
     * Ticks / unticks one item. An old bare name is first expanded into explicit entries for [usersOfPkg] (all users of this package listed on screen at the time),
     * so that one change affects only this item and the other users stay ticked.
     */
    fun toggle(sel: Set<String>, pkg: String, user: Int, usersOfPkg: Collection<Int>): Set<String> {
        val out = LinkedHashSet(sel)
        if (pkg in out) {
            out -= pkg
            (usersOfPkg + user).distinct().forEach { out += token(pkg, it) }
        }
        val t = token(pkg, user)
        if (t in out) out -= t else out += t
        return out
    }

    /** package → allowed users (null = no limit, the bare name of the old settings) */
    fun userFilter(sel: Collection<String>): Map<String, Set<Int>?> {
        val m = LinkedHashMap<String, Set<Int>?>()
        for (e in sel.mapNotNull { parseToken(it) }) {
            if (e.user == null) { m[e.pkg] = null; continue }
            if (m.containsKey(e.pkg) && m[e.pkg] == null) continue
            m[e.pkg] = (m[e.pkg] ?: emptySet()) + e.user
        }
        return m
    }

    /** Back into the setting: without duplicates, sorted by package, then by user */
    fun format(sel: Collection<String>): String = sel.mapNotNull { parseToken(it) }.distinct()
        .sortedWith(compareBy<Entry>({ it.pkg }, { it.user ?: -1 })).joinToString(",") { if (it.user == null) it.pkg else token(it.pkg, it.user) }

    /** Content of targets.txt for the in-process feed (valid package names only; one bare name per package for old modules, plus the @ lines) */
    fun zygText(sel: Collection<String>): String {
        val f = userFilter(sel).filterKeys { validPkg(it) }
        if (f.isEmpty()) return ""
        val lines = ArrayList<String>()
        for (p in f.keys.sorted()) {
            lines += p
            f[p]?.sorted()?.forEach { lines += token(p, it) }
        }
        return lines.joinToString("\n", postfix = "\n")
    }

    /** What the loader of a new module decides (same as listed() in loader.cpp): if a package has @ lines only base@userId counts, otherwise the bare name */
    fun moduleHit(text: String, base: String, userId: Int): Boolean {
        var bare = false; var per = false; var hit = false
        for (t in tokens(text)) {
            if (t == base) bare = true
            else if (t.startsWith("$base@")) { per = true; if (t.substring(base.length + 1).toIntOrNull() == userId) hit = true }
        }
        return if (per) hit else bare
    }

    /** What the loader of an old module decides (bare names only): used to explain in the log that "an old module doesn't tell users apart" */
    fun oldModuleHit(text: String, base: String): Boolean = tokens(text).any { it == base }
}
