package com.taocrypt.micmask.inject

/**
 * Kill switch "Never my real voice": the chosen apps hear silence whenever the voice changer isn't feeding them. For that, RECORD_AUDIO is set to `ignore` for them (`cmd appops`, as shell or root);
 * their recording goes on, Android only fills it with silence.
 *
 * Android keeps the mode on two levels: for the whole uid (since Android 11 "only while using the app" is a uid mode, `foreground`) and for the package. If there is a uid mode, the package mode is ignored.
 * The modes from before are noted in [MicGuardRules.FILE] before anything is changed: an app is in that file exactly as long as MicMask is responsible for it, so whatever crashes, the next start can put it right.
 * The injection process does the work while it runs (only it knows when an app is fed, [MicGuardHost]), otherwise the app ([GuardClient]). Both read the file again each time and can't disagree.
 * No Android classes in here (tests: MicGuardTest).
 */
object MicGuardRules {
    const val OP = "RECORD_AUDIO"
    private const val DIR = "/data/local/tmp/micmask-models"
    const val FILE = "$DIR/mic_guard.txt"
    val SILENT = setOf("ignore", "deny")

    /** Phone, dialer, call screen, emergency apps, system UI and MicMask itself: never touched, emergency calls stay possible */
    fun excluded(pkg: String): Boolean {
        val p = pkg.lowercase()
        return FocusRules.excluded(pkg) || p.startsWith("com.taocrypt.micmask") || p.contains("emergency") || p.contains("safetyhub") || p.contains("safetyassist") || p.endsWith(".sos")
    }

    /** The setting (`package@user`, comma-separated) → apps, without the excluded ones */
    fun apps(spec: String): List<GuardApp> = TargetSpec.parse(spec).filter { !excluded(it.pkg) }.map { GuardApp(it.pkg, it.user ?: 0) }.distinct()

    fun get(a: GuardApp) = "cmd appops get --user ${a.user} ${a.pkg} $OP 2>&1"
    fun set(a: GuardApp, uid: Boolean, mode: String) = "cmd appops set --user ${a.user} ${if (uid) "--uid " else ""}${a.pkg} $OP $mode 2>&1"

    private val LINE = Regex("""(Uid mode:\s*)?\b$OP:\s*([a-z]+)(?:=(\d+))?""")
    private val DEFAULT = Regex("""Default mode:\s*([a-z]+)""")
    private val BAD = Regex("(?i)\\bERR|exception|unknown|denial|denied")

    /** Output of [get] → modes; null = not readable. A mode without a name is printed as `mode=5` and set as `5`. Never set = the default of the op, `allow` (the mode called "default" would block the microphone) */
    fun parse(out: String): OpModes? {
        if (out.isBlank() || BAD.containsMatchIn(out)) return null
        var uid: String? = null; var pkg: String? = null
        for (m in LINE.findAll(out)) {
            val mode = m.groupValues[3].ifEmpty { m.groupValues[2] }
            if (!validMode(mode)) return null
            if (m.groupValues[1].isNotEmpty()) uid = uid ?: mode else pkg = pkg ?: mode
        }
        if (uid == null && pkg == null && !out.contains("No operations", ignoreCase = true)) return null
        return OpModes(uid, pkg ?: DEFAULT.find(out)?.groupValues?.get(1)?.takeIf { validMode(it) } ?: "allow")
    }
    private fun validMode(m: String) = m in FocusRules.MODES || m.isNotEmpty() && m.length < 4 && m.all { it.isDigit() }

    /** Not installed for this user (any more) */
    fun gone(out: String) = out.contains("No UID for", ignoreCase = true)

    /** What to note when [now] is read and [before] was noted: any mode but `ignore` was set by the user or by Android (permission granted or changed) and is the new original */
    fun original(before: OpModes?, now: OpModes): OpModes =
        if (before == null) now else OpModes(if (now.uid == "ignore") before.uid else now.uid, if (now.pkg == "ignore") before.pkg else now.pkg)

    fun silence(a: GuardApp, now: OpModes) = set(a, now.uid != null, "ignore")

    /** Commands that lead from [now] back to [orig]; empty = nothing of ours is left. Uid mode `allow` = Android removes it */
    fun restore(a: GuardApp, now: OpModes, orig: OpModes): List<String> = listOfNotNull(
        if (now.uid == "ignore" && orig.uid != "ignore") set(a, true, orig.uid ?: "allow") else null,
        if (now.pkg == "ignore" && orig.pkg != "ignore") set(a, false, orig.pkg) else null)

    /** One line per app: package, user, uid mode or `-`, package mode */
    fun serialize(m: Map<GuardApp, OpModes>): String = m.entries.joinToString("\n") { (a, o) -> "${a.pkg} ${a.user} ${o.uid ?: "-"} ${o.pkg}" }
    fun load(text: String): LinkedHashMap<GuardApp, OpModes> {
        val out = LinkedHashMap<GuardApp, OpModes>()
        for (l in text.lines()) {
            val p = l.trim().split(' ')
            val user = p.getOrNull(1)?.toIntOrNull() ?: continue
            if (p.size == 4 && user >= 0 && !excluded(p[0]) && (p[2] == "-" || validMode(p[2])) && validMode(p[3])) out[GuardApp(p[0], user)] = OpModes(p[2].takeIf { it != "-" }, p[3])
        }
        return out
    }
    /** Writes the file in one step (a crash in between leaves the old one). In root mode the folder may not exist yet; the injection process (shell) has to be able to replace the file */
    fun save(text: String): String = if (text.isEmpty()) "rm -f $FILE" else
        "[ -d $DIR ] || { mkdir -p $DIR; chown 2000:2000 $DIR; } 2>/dev/null; printf '%s\\n' ${text.lines().joinToString(" ") { "'$it'" }} > $FILE.tmp && chmod 644 $FILE.tmp && mv -f $FILE.tmp $FILE"

    /** Input device type of a recording that is the real microphone; 25 = the injection channel, 0 / null = Android doesn't say */
    fun realMic(type: Int?) = type != null && type != 0 && type != 25
}

/** An app of one Android user (clones and work profiles are users of their own) */
data class GuardApp(val pkg: String, val user: Int) { override fun toString() = TargetSpec.token(pkg, user) }

/** Modes of RECORD_AUDIO; [uid] null = no uid mode, so the package mode counts */
data class OpModes(val uid: String?, val pkg: String) { val silent get() = (uid ?: pkg) in MicGuardRules.SILENT }

/**
 * Brings the phone into the wanted state and checks it. [sh] runs a shell line and returns its output. [onOpen] gets the commands that silence the open apps again:
 * before a microphone is given back, and an empty list once all are silent again.
 */
class MicGuard(private val sh: (String) -> String, private val onOpen: (List<String>) -> Unit = {}) {
    /** STUCK = the microphone couldn't be given back; UNKNOWN = no shell or root at the moment, set by [GuardClient] */
    enum class State { SILENT, OPEN, NO_PERMISSION, FAILED, STUCK, GONE, UNKNOWN; val bad get() = this == FAILED || this == STUCK || this == UNKNOWN }

    /** Apps the microphone was given back to for the running voice changer */
    @Volatile var open: Set<GuardApp> = emptySet(); private set
    @Volatile var states: Map<GuardApp, State> = emptyMap(); private set
    /** Content of the file after the last [apply]; the app keeps a copy in case the file gets lost */
    @Volatile var notes = ""; private set

    /** [want] = protected apps, empty = switched off; [feed] = those that hear the changed voice now. Apps that are only in the file any more get their microphone back for good. SILENT is only reported after reading it back */
    @Synchronized
    fun apply(want: Collection<GuardApp>, feed: Set<GuardApp>, copy: String = ""): Map<GuardApp, State> {
        val opening = want.filter { it in feed }
        val look = listOf("cat ${MicGuardRules.FILE} 2>/dev/null") + want.map { MicGuardRules.get(it) }
        val first = batch(look) ?: batch(look) ?: return want.associateWith { State.FAILED }.also { states = it }
        val saved = first[0]
        val notes = MicGuardRules.load(saved.ifBlank { copy })
        val raw = LinkedHashMap<GuardApp, String>()
        want.forEachIndexed { i, a -> raw[a] = first[i + 1] }
        val dropped = notes.keys.filter { it !in raw }
        batch(dropped.map { MicGuardRules.get(it) }).let { r -> dropped.forEachIndexed { i, a -> raw[a] = r?.get(i).orEmpty() } }

        val st = LinkedHashMap<GuardApp, State>(); val todo = LinkedHashMap<GuardApp, List<String>>()
        for ((a, out) in raw) {
            val now = MicGuardRules.parse(out)
            if (now == null) {
                val gone = MicGuardRules.gone(out)
                if (gone && a !in want) notes.remove(a) else st[a] = if (gone) State.GONE else if (a in want) State.FAILED else State.STUCK
                continue
            }
            val orig = MicGuardRules.original(notes[a], now); notes[a] = orig
            val c = if (a in want && a !in feed) { if (now.silent) emptyList() else listOf(MicGuardRules.silence(a, now)) } else MicGuardRules.restore(a, now, orig)
            if (c.isNotEmpty()) todo[a] = c else judge(a, now, a in want, a in feed, notes, st)
        }
        save(notes, saved)
        if (opening.isNotEmpty()) onOpen(opening.map { MicGuardRules.set(it, true, "ignore") })
        val after = batch(todo.map { (a, c) -> (c + MicGuardRules.get(a)).joinToString("; ") })
        todo.keys.forEachIndexed { i, a ->
            var now = after?.get(i)?.let { MicGuardRules.parse(it) }
            // a uid mode this phone doesn't show, or a refused package mode: the uid mode wins in any case
            if (a in want && a !in feed && now?.silent != true)
                now = batch(listOf(MicGuardRules.set(a, true, "ignore") + "; " + MicGuardRules.get(a)))?.get(0)?.let { MicGuardRules.parse(it) }
            judge(a, now, a in want, a in feed, notes, st)
        }
        save(notes, this.notes)
        open = opening.toSet()
        if (opening.isEmpty() && State.FAILED !in st.values) onOpen(emptyList())
        states = st
        return st
    }

    private fun judge(a: GuardApp, now: OpModes?, want: Boolean, feed: Boolean, notes: MutableMap<GuardApp, OpModes>, st: MutableMap<GuardApp, State>) {
        val back = now != null && MicGuardRules.restore(a, now, notes[a] ?: now).isEmpty()
        if (!want && back) { notes.remove(a); return }
        st[a] = when {
            want && !feed -> if (now?.silent == true) State.SILENT else State.FAILED
            !back -> State.STUCK
            now?.silent == true -> State.NO_PERMISSION
            else -> State.OPEN
        }
    }

    private fun save(m: Map<GuardApp, OpModes>, old: String) {
        notes = MicGuardRules.serialize(m)
        if (notes != old.trim()) sh(MicGuardRules.save(notes))
    }

    /** Several commands in one shell, their outputs separately; null = the shell didn't run them all */
    private fun batch(cmds: List<String>): List<String>? = if (cmds.isEmpty()) emptyList() else
        sh(cmds.joinToString("; ") { "echo $MARK; $it" }).split(MARK).drop(1).map { it.trim() }.takeIf { it.size == cmds.size }

    companion object {
        private const val MARK = "=micguard="
        /** For the way through Binder */
        fun encode(m: Map<GuardApp, State>) = m.entries.joinToString(",") { "${it.key}=${it.value}" }
        fun decode(s: String): Map<GuardApp, State> = s.split(',').mapNotNull { e ->
            val t = TargetSpec.parseToken(e.substringBefore('=')) ?: return@mapNotNull null
            val v = State.values().firstOrNull { it.name == e.substringAfter('=', "") } ?: return@mapNotNull null
            GuardApp(t.pkg, t.user ?: 0) to v
        }.toMap()
    }
}

/**
 * The kill switch in the injection process: gives an app its microphone back once the injection really feeds it, and silences it before the injection goes.
 * [feed] = the protected apps that hear the changed voice now, null = the injection is just being replaced, change nothing. [spawn] starts a shell line that outlives this process (null = not possible).
 */
class MicGuardHost(sh: (String) -> String, private val spawn: (String) -> Process?, private val log: (Char, String) -> Unit, private val feed: () -> Set<GuardApp>?) {
    private val lock = Object()
    private val guard = MicGuard(sh, ::watch)
    @Volatile var want: List<GuardApp> = emptyList(); private set
    val open get() = guard.open
    val notes get() = guard.notes
    private var copy = ""
    private var up = false
    private var thread: Thread? = null
    private var dog: Process? = null
    private var dogCmds: List<String> = emptyList()

    /** The settings from the app, applied before this returns */
    fun config(spec: String, copy: String): Map<GuardApp, MicGuard.State> = synchronized(lock) {
        want = MicGuardRules.apps(spec); this.copy = copy
        run(if (up) feed() ?: guard.open else emptySet(), "settings")
        ensure()
        guard.states
    }

    /** The injection is up: from now on apps are opened as soon as they are fed */
    fun up() = synchronized(lock) { up = true; ensure() }

    /** Before the injection goes, for whatever reason: returns when the apps hear silence */
    fun down(why: String) = synchronized(lock) { up = false; if (guard.open.isNotEmpty()) run(emptySet(), why) }

    private fun ensure() {
        if (!up || want.isEmpty()) return
        if (thread?.isAlive == true) { lock.notifyAll(); return }
        thread = Thread({
            while (true) synchronized(lock) {
                runCatching { if (up) feed()?.let { if (it != guard.open) run(it, "voice changer") } }.onFailure { log('W', "kill switch: check failed: $it") }
                if (up && want.isNotEmpty()) lock.wait(200) else lock.wait()
            }
        }, "mic-guard").apply { isDaemon = true; start() }
    }

    private fun run(f: Set<GuardApp>, why: String) {
        val was = guard.states
        val st = guard.apply(want, f, copy)
        // no package names: the log doesn't say which apps the user protects
        if (st.values.toList() != was.values.toList()) log(if (MicGuard.State.FAILED in st.values || MicGuard.State.STUCK in st.values) 'W' else 'I',
            "kill switch ($why): " + st.values.groupingBy { it }.eachCount().entries.joinToString { "${it.value} ${it.key}" }.ifEmpty { "nothing protected" })
    }

    /**
     * Dead man's switch: a shell waiting on a pipe from this process. If the process dies in any way (crash, kill -9), the pipe breaks and the shell silences the open apps at once,
     * even when the app is gone or frozen. An answer on the pipe = everything is fine, leave.
     */
    private fun watch(cmds: List<String>) {
        if (cmds == dogCmds && (cmds.isEmpty() || dog?.isAlive == true)) return
        val old = dog; dogCmds = cmds
        dog = if (cmds.isEmpty()) null else runCatching { spawn("read x && exit 0; { ${cmds.joinToString("; ")}; } >/dev/null 2>&1") }.onFailure { log('W', "kill switch: no dead man's switch: $it") }.getOrNull()
        old?.let { p -> runCatching { p.outputStream.use { it.write('\n'.code) } } }
    }
}
