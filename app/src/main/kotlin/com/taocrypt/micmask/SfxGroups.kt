package com.taocrypt.micmask

/**
 * Pure rules for renaming / moving sound pack groups (round5; no Android API, no tr(), JVM unit tests in SfxGroupsTest).
 * Group = folder files/sounds/<group name>/; the folder for effect packs is the group of preset sounds (shown as "Preset sounds"), the folder for local files is the local audio.
 */
object SfxGroups {
    const val FX = "效果包"
    const val FX_SHOWN = "预设音效"
    const val LOCAL = "本地"

    /** Same as SoundBoard.safe: removes characters that aren't allowed in file names and spaces at both ends, at most 40 characters; empty → default name */
    fun safe(n: String, empty: String = "Sound"): String =
        n.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(40).ifEmpty { empty }

    /** Result of the check: if ok, [name] is the cleaned folder name of the group */
    sealed class Check {
        data class Ok(val name: String) : Check()
        object Empty : Check()
        object Reserved : Check()
        object Same : Check()
        data class Exists(val name: String) : Check()
    }

    /**
     * Name of a new group (target of a renaming / new group to move to). [current] = the group being renamed (null when moving).
     * Empty name (also only spaces / empty after removing characters that aren't allowed) → Empty; the names of the local, effect pack and preset groups → Reserved (the shown name of the presets belongs only to the existing preset group);
     * same as the old group → Same; same as another existing group (ignoring case) → Exists.
     */
    fun checkNew(input: String, existing: Collection<String>, current: String? = null): Check {
        val raw = input.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim()
        if (raw.isEmpty() || raw.all { it == '_' || it == '.' }) return Check.Empty
        val n = safe(raw)
        if (n == LOCAL || n == FX || n == FX_SHOWN) return Check.Reserved
        if (current != null && n == current) return Check.Same
        existing.firstOrNull { it != current && it.equals(n, ignoreCase = true) }?.let { return Check.Exists(it) }
        return Check.Ok(n)
    }

    /** Move to an existing group: "Preset sounds" on screen is the effect pack folder */
    fun dirOf(shown: String): String = if (shown == FX_SHOWN) FX else shown

    /** Adds " (2)", " (3)" … if the target group has the same name */
    fun uniqueName(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        var k = 2
        while (taken("$name ($k)")) k++
        return "$name ($k)"
    }

    /** Sound id = "group/name": after renaming a group the id gets the new group (other ids stay) */
    fun renameId(id: String, from: String, to: String): String = if (id.startsWith("$from/")) to + id.substring(from.length) else id

    /** packsOff (groups not shown in the floating window) moves along when a group is renamed; a hidden group stays hidden */
    fun renameOff(off: Set<String>, from: String, to: String): Set<String> = if (from in off) off - from + to else off
}
