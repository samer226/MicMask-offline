package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Handle exchange of KxStage: heap pointers on arm64 Android carry a TBI tag (top byte 0xB4), so as a jlong they are negative.
 * test5 treated only "> 0" as a handle, so the rack never ran on a real device; this is a regression test with a fake backend that issues negative handles.
 */
class KxStageTest {
    private class Fake : KxBackend {
        var next = 0xB400_007A_1234_5000uL.toLong()
        val live = HashSet<Long>(); val freed = ArrayList<Long>(); val ran = ArrayList<Long>()
        override val available = true
        override fun create(img: IntArray): Long { next += 0x40; live += next; return next }
        override fun free(h: Long) { assertTrue("double free $h", live.remove(h)); freed += h }
        override fun process(h: Long, buf: FloatArray, n: Int) { assertTrue(h in live); ran += h; for (i in 0 until n) buf[i] *= 0.5f }
        override fun push(h: Long, cmds: IntArray) = cmds.size / 4
        override fun instr(h: Long) = 10L
    }

    @Test fun taggedNegativeHandleRuns() {
        val be = Fake(); val st = KxStage(be)
        assertTrue(st.load(intArrayOf(1)))
        val h1 = st.latestHandle(); assertTrue("句柄应为负（带标签）", h1 < 0)
        st.setOn(true)
        val buf = FloatArray(480) { 0.4f }
        st.process(buf, 480)
        assertEquals(h1, st.current)
        assertEquals(0.2f, buf[0], 0f)
        // Switch to another set: the old one is handed back to the Binder thread for release
        assertTrue(st.load(intArrayOf(2))); val h2 = st.latestHandle()
        st.process(buf, 480); assertEquals(h2, st.current); assertEquals(listOf(h1, h2), be.ran)
        assertTrue(st.load(intArrayOf(3))); val h3 = st.latestHandle()
        assertTrue(h1 in be.freed)               // load reclaims the one retired last time
        // Unload
        assertTrue(st.load(null)); assertTrue(h3 in be.freed)   // a pending one not taken by the audio thread is released directly
        val b2 = FloatArray(480) { 0.4f }; st.process(b2, 480)
        assertEquals(0L, st.current); assertEquals(0.4f, b2[0], 0f)
        val d = st.diag()!!
        assertTrue(d, d.contains("on=0"))
        st.release(); assertTrue(be.live.isEmpty())
    }

    @Test fun diagReportsRunningBlocks() {
        val st = KxStage(Fake())
        assertEquals(null, st.diag())
        st.load(intArrayOf(1)); st.setOn(true)
        repeat(3) { st.process(FloatArray(480) { 0.5f }, 480) }
        val d = st.diag()!!
        assertTrue(d, d.contains("on=1") && d.contains("running=3 blocks") && d.contains("changed blocks 3/3") && d.contains("handle=0xb400"))
    }
}
