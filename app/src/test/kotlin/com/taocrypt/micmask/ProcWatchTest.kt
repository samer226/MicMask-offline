package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProcWatchTest {
    @get:Rule val tmp = TemporaryFolder()
    private var time = 1_000_000_000L
    private fun put(path: String, name: String, ticks: Long, start: Long = 5, pages: Long = 512, cmd: String? = null) {
        val d = File(tmp.root, path).apply { mkdirs() }
        File(d, "stat").writeText("${d.name} ($name) S 1 1 0 0 -1 4194304 10 0 0 0 ${ticks - ticks / 4} ${ticks / 4} 0 0 20 0 9 0 $start 900000 $pages 184 0 0\n")
        if (cmd != null) File(d, "cmdline").writeText(cmd)
    }
    private val watch by lazy { ProcWatch(tmp.root, own = { _, n -> n.startsWith("com.taocrypt.micmask") }, uidOf = { if (it.name == "20") 10123 else 0 }, hz = 100, page = 4096, cores = 8, now = { time }) }
    private fun look() = watch.sample().associateBy { it.pid }

    @Test fun sharesAreMeasuredBetweenTwoLooks() {
        put("20", "com.game", 1000, cmd = "com.game\u0000--flag\u0000"); put("3", "kworker/0:1 (x) y", 50, cmd = ""); put("30", "c.micmask", 10, cmd = "com.taocrypt.micmask:injector"); put("30/task/31", "live-feat", 8)
        File(tmp.root, "meminfo").writeText("not a process")
        var r = look(); assertEquals(setOf(20, 3, 30, 31), r.keys)
        assertEquals("nothing to compare with yet", -1f, r[20]!!.cpu); assertEquals("com.game", r[20]!!.name); assertEquals(10123, r[20]!!.uid); assertEquals(2, r[20]!!.mb)
        assertEquals("a kernel thread has no command line", "[kworker/0:1 (x) y]", r[3]!!.name); assertEquals(30, r[31]!!.parent); assertEquals("live-feat", r[31]!!.name)
        // 2 s on 8 cores = 1600 ticks
        time += 2_000_000_000L; put("20", "com.game", 1400); put("30/task/31", "live-feat", 168)
        r = look(); assertEquals(25f, r[20]!!.cpu, 0.01f); assertEquals(0f, r[3]!!.cpu, 0f); assertEquals(10f, r[31]!!.cpu, 0.01f)
    }

    @Test fun endedAndReplacedProcessesDoNoHarm() {
        put("20", "a", 1000, cmd = "com.old"); put("21", "b", 5, cmd = "b"); look()
        time += 1_000_000_000L; File(tmp.root, "21").deleteRecursively(); put("20", "a", 3, start = 99, cmd = "com.new"); File(tmp.root, "22").mkdirs()   // 22: ended between listing and reading
        val r = look(); assertEquals(setOf(20), r.keys); assertEquals("com.new", r[20]!!.name); assertEquals("a new process with an old number", -1f, r[20]!!.cpu)
        assertNull(ProcWatch.stat("")); assertNull(ProcWatch.stat("12 (x) S 1 2"))
    }
}
