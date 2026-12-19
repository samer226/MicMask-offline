package com.taocrypt.micmask

import java.io.File

/**
 * Every process of the phone, with its share of the processor since the last [sample]. Android shows an app only its own processes; the injection process (shell or root) may read all of them
 * (adbd puts the shell in the readproc group). Nothing is kept beyond the previous counters, nothing is logged.
 */
internal class ProcWatch(private val root: File = File("/proc"), private val own: (Int, String) -> Boolean, private val uidOf: (File) -> Int, private val hz: Long, private val page: Long,
                         private val cores: Int, private val now: () -> Long = System::nanoTime) {
    /** [cpu] in percent of the whole phone, -1 = first look. [parent] != 0: a thread of that process (only for MicMask's own, [pid] is then the thread) */
    class Row(val pid: Int, val uid: Int, val name: String, val cpu: Float, val mb: Int, val parent: Int = 0)
    private class Known(val start: Long, val name: String, val uid: Int, var ticks: Long)
    class Stat(val name: String, val ticks: Long, val start: Long, val pages: Long)

    private var known = HashMap<String, Known>()
    private var last = 0L

    @Synchronized fun sample(): List<Row> {
        val t = now(); val budget = (t - last) / 1e9 * hz * cores; val first = last == 0L; last = t
        val seen = HashMap<String, Known>(); val out = ArrayList<Row>()
        fun look(dir: File, key: String, parent: Int, uid: Int?): Row? {
            val s = read(File(dir, "stat"))?.let(::stat) ?: return null   // ended meanwhile
            val old = known[key]?.takeIf { it.start == s.start }          // a number can be given to a new process
            val k = old ?: Known(s.start, if (parent != 0) s.name else read(File(dir, "cmdline"))?.substringBefore('\u0000')?.trim()?.takeIf { it.isNotEmpty() } ?: "[${s.name}]", uid ?: runCatching { uidOf(dir) }.getOrDefault(-1), s.ticks)
            val cpu = if (first || old == null || budget <= 0) -1f else ((s.ticks - k.ticks).coerceAtLeast(0) * 100 / budget).toFloat()
            k.ticks = s.ticks; seen[key] = k
            return Row(dir.name.toInt(), k.uid, k.name.take(100), cpu, if (parent != 0) 0 else (s.pages * page shr 20).toInt(), parent)
        }
        for (d in numbered(root)) {
            val p = look(d, d.name, 0, null) ?: continue; out += p
            if (own(p.pid, p.name)) for (th in numbered(File(d, "task"))) look(th, "${d.name}/${th.name}", p.pid, p.uid)?.let { out += it }
        }
        known = seen
        return out
    }

    private fun numbered(dir: File) = dir.listFiles().orEmpty().filter { f -> f.name.all { it.isDigit() } }
    private fun read(f: File) = runCatching { f.readText() }.getOrNull()

    companion object {
        /** A line of /proc/<pid>/stat. The name is in brackets and may itself contain spaces and brackets */
        fun stat(line: String): Stat? = runCatching {
            val f = line.substring(line.lastIndexOf(')') + 2).split(' ')   // f[0] = field 3
            Stat(line.substring(line.indexOf('(') + 1, line.lastIndexOf(')')), f[11].toLong() + f[12].toLong(), f[19].toLong(), f[21].toLong())
        }.getOrNull()

        fun onPhone() = ProcWatch(own = { pid, name -> pid == android.os.Process.myPid() || name.startsWith("com.taocrypt.micmask") }, uidOf = { android.system.Os.stat(it.path).st_uid },
            hz = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK), page = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE), cores = Runtime.getRuntime().availableProcessors())

        fun write(p: android.os.Parcel, rows: List<Row>) { p.writeInt(rows.size); rows.forEach { p.writeInt(it.pid); p.writeInt(it.uid); p.writeString(it.name); p.writeFloat(it.cpu); p.writeInt(it.mb); p.writeInt(it.parent) } }
        fun read(p: android.os.Parcel) = List(p.readInt()) { Row(p.readInt(), p.readInt(), p.readString().orEmpty(), p.readFloat(), p.readInt(), p.readInt()) }
    }
}
