package com.taocrypt.micmask.inject

/**
 * test19 "Keep backing track from being interrupted": when the backing source is 'capture' and the switch is on, make TAKE_AUDIO_FOCUS of the recording target app (QQ / WeChat / in-game mic) ignore,
 * so their audio focus request on opening the mic has no effect and the music app gets no 'focus lost', so it doesn't auto pause (presumed cause; no effect if the music app pauses because it detects recording).
 *
 * The injector process (shell uid 2000) runs `cmd appops`; before changing a package its original value is read and recorded, and each is restored on stopping voice changing / switching off / leaving capture / injector process exit
 * (original default is set back to default, not `appops reset`, which would reset all of the package's permissions). The ledger is also saved to disk ([FILE]); if the injector process is force-killed,
 * the next injector process or the app's startup check restores from the record, never leaving anything behind. System phone / dialer etc. are excluded ([excluded]).
 * test20: test19 changed it only after the other side opened the mic (recording session appeared), measured about 0.9 s late (Douyin opened the mic at 21:37:53.0, changed only at 53.937; focus was requested the moment the mic opened and the music had paused).
 * Changed to 'act in advance': when the switch is on and the backing source is capture, immediately set ignore for 'learned recording apps' ([FocusRules.LEARN_FILE]: every recording package this feature has handled,
 * plus [FocusRules.SEED]) and the current 'specified app' injection target, without waiting for the mic; these preset packages are not restored after the 15 s grace while active,
 * on switching off / stopping voice changing / leaving capture they are restored with the other records (same ledger, same saving and abnormal-exit restore).
 * Fallback: if [ResumeWatch] finds that a previously playing player became paused within 3 s after the target opened the mic, send it play (run by the injector process, at most 2 retries).
 * This file is pure rules and bookkeeping (no Android, JVM unit tests FocusGuardTest / FocusResumeTest).
 */
object FocusRules {
    const val OP = "TAKE_AUDIO_FOCUS"
    const val FILE = "focus_guard.txt"
    /** test20: package names of learned recording apps (one per line; names only, not a change record) */
    const val LEARN_FILE = "focus_learned.txt"
    const val MAX_LEARNED = 64
    /** test20: built-in presets (user tested: Douyin grabs focus as soon as it opens the mic) */
    val SEED = listOf("com.ss.android.ugc.aweme")
    /** Restore only when the target hasn't reopened the mic this long after stopping recording (avoids repeated changes when QQ etc. briefly disconnect and reopen) */
    const val GRACE_MS = 15_000L
    private val PKG = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    val MODES = setOf("allow", "ignore", "deny", "default", "foreground")
    /** System phone / dialer / call screen / system UI and ourselves: not changed */
    val EXCLUDE = setOf(
        "android", "com.android.phone", "com.android.dialer", "com.google.android.dialer", "com.android.server.telecom", "com.android.incallui",
        "com.samsung.android.dialer", "com.samsung.android.incallui", "com.android.systemui", "com.android.bluetooth", "com.android.shell",
        "com.taocrypt.micmask",
    )

    fun validPkg(p: String) = PKG.matches(p) && p.length <= 200
    fun excluded(pkg: String): Boolean {
        val p = pkg.lowercase()
        return !validPkg(pkg) || pkg in EXCLUDE || p.contains("dialer") || p.contains("incallui") || p.contains("telecom") || p.endsWith(".phone")
    }

    fun getCmd(pkg: String) = "cmd appops get $pkg $OP 2>&1"
    fun setCmd(pkg: String, mode: String) = "cmd appops set $pkg $OP $mode 2>&1"

    /**
     * Parse the output of `cmd appops get <pkg> TAKE_AUDIO_FOCUS`: `TAKE_AUDIO_FOCUS: ignore; time=…` → ignore;
     * 'No operations.' (never set) → default; error / unrecognized → null (don't change the package).
     */
    fun parseMode(out: String): String? {
        val t = out.trim()
        if (t.isEmpty() || t.startsWith("ERR") || t.contains("Error", ignoreCase = true) || t.contains("Unknown", ignoreCase = true) || t.contains("Exception")) return null
        if (t.contains("No operations", ignoreCase = true)) return "default"
        val m = Regex("$OP\\s*:\\s*([a-z]+)").find(t) ?: return null
        return m.groupValues[1].takeIf { it in MODES }
    }
}

/** Ledger: which packages we changed to ignore, their original values, and when last seen recording */
class FocusLedger {
    /** package name → original value (in order of change) */
    val orig = LinkedHashMap<String, String>()
    private val lastSeen = HashMap<String, Long>()

    /** test20: learned recording apps (in order learned, at most [FocusRules.MAX_LEARNED]) */
    val learned = LinkedHashSet<String>()

    class Plan(val set: List<String>, val restore: List<Pair<String, String>>) { val empty get() = set.isEmpty() && restore.isEmpty() }

    /** test20: packages to preset in advance: learned + built-in [FocusRules.SEED] + [targets] (current 'specified app' injection targets), same exclusion rules as on mic open */
    fun presetPkgs(targets: Collection<String>): List<String> =
        (learned + FocusRules.SEED + targets).filter { !FocusRules.excluded(it) }.distinct()

    /**
     * [active] = switch on + backing source capture + voice changing; [recording] = target packages currently recording; [preset] = packages acted on in advance ([presetPkgs]).
     * Not active → restore all; active → change preset ones and newly mic-opening ones (not excluded, not in ledger); restore those not preset that stopped recording for over [FocusRules.GRACE_MS].
     */
    fun plan(active: Boolean, recording: Collection<String>, now: Long, preset: Collection<String> = emptyList()): Plan {
        if (!active) return Plan(emptyList(), orig.map { it.key to it.value })
        val rec = recording.filter { !FocusRules.excluded(it) }.toSet()
        val pre = preset.filter { !FocusRules.excluded(it) }.toSet()
        for (p in rec) lastSeen[p] = now
        val set = (pre + rec).filter { it !in orig }
        val restore = orig.filter { (p, _) -> p !in rec && p !in pre && now - (lastSeen[p] ?: 0L) > FocusRules.GRACE_MS }.map { it.key to it.value }
        return Plan(set, restore)
    }

    /** Changed to ignore, original value [mode]; also recorded as a learned recording app (returns true = newly learned, needs saving) */
    fun applied(pkg: String, mode: String, now: Long): Boolean { orig[pkg] = mode; lastSeen[pkg] = now; return learn(pkg) }

    /** Record as a learned recording app; drop the earliest beyond the limit */
    fun learn(pkg: String): Boolean {
        if (FocusRules.excluded(pkg) || pkg in learned) return false
        learned += pkg
        while (learned.size > FocusRules.MAX_LEARNED) learned.remove(learned.first())
        return true
    }
    fun serializeLearned(): String = learned.joinToString("\n")
    fun loadLearned(text: String): Int { var n = 0; for (l in text.lines()) { val p = l.trim(); if (p.isNotEmpty() && learn(p)) n++ }; return n }
    fun restored(pkg: String) { orig.remove(pkg); lastSeen.remove(pkg) }

    /** Saved form: one 'package<TAB>original' per line */
    fun serialize(): String = orig.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    /** Read the saved record (not fully restored last time) and merge into the ledger; for those already there the ledger's original wins. Returns the number merged */
    fun merge(text: String): Int {
        var n = 0
        for ((p, m) in parse(text)) { learn(p); if (p !in orig) { orig[p] = m; n++ } }
        return n
    }

    companion object {
        /** Parse the saved record; skip bad lines (invalid package name / original value) */
        fun parse(text: String): List<Pair<String, String>> = text.lines().mapNotNull { l ->
            val a = l.trim().split('\t')
            if (a.size == 2 && FocusRules.validPkg(a[0]) && a[1] in FocusRules.MODES) a[0] to a[1] else null
        }.distinctBy { it.first }
    }
}

/**
 * test20: fallback auto resume (pure rules). When capturing backing with the switch on, the injector process feeds [step] every ~500 ms: target recording count, audio mode, playing / paused player packages.
 * Target 'opens the mic' = target recording count 0 → ≥1, or audio mode enters 2 / 3 (call / communication). At that moment record the players that were playing just before (excluding the target and MicMask),
 * if one of them becomes paused within [windowMs] after → return it (at most once per package per mic open); the caller sends play and retries.
 * The user pausing while the target has no mic open → outside the window, no intervention.
 */
class ResumeWatch(val windowMs: Long = 3000L) {
    private var lastRec = 0
    private var lastMode = 0
    private var prevPlaying: Set<String> = emptySet()
    private var openAt = -1L
    private var cand: Set<String> = emptySet()
    private val fired = HashSet<String>()
    /** Reason of the last mic open (log) */
    var openWhy = ""; private set
    /** Playing players recorded at the last mic open (log / tests) */
    val candidates: Set<String> get() = cand

    private fun call(m: Int) = m == 2 || m == 3

    fun step(enabled: Boolean, now: Long, recCount: Int, mode: Int, playing: Set<String>, paused: Set<String>, exclude: Set<String>): List<String> {
        val byRec = lastRec == 0 && recCount > 0
        val byMode = call(mode) && !call(lastMode)
        if (enabled && (byRec || byMode)) {
            openAt = now; cand = prevPlaying - exclude; fired.clear()
            openWhy = if (byRec) "target recordings $lastRec → $recCount" else "audio mode $lastMode → $mode"
        }
        val out = if (enabled && openAt >= 0 && now - openAt <= windowMs) cand.filter { it in paused && it !in playing && it !in fired } else emptyList()
        fired += out
        if (!enabled || (openAt >= 0 && now - openAt > windowMs)) { openAt = -1L; cand = emptySet() }
        lastRec = recCount; lastMode = mode; prevPlaying = playing
        return out
    }

    fun reset() { lastRec = 0; lastMode = 0; prevPlaying = emptySet(); openAt = -1L; cand = emptySet(); fired.clear() }
}
