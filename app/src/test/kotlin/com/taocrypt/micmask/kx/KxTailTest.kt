package com.taocrypt.micmask.kx

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

/**
 * "Reverb R is bypassed but there is still reverb": bypass command semantics + tail source marking (self-made rack, no dependency on user packages).
 * Rack: microphone → Reverb R → Delay B (echo, default feedback ≈ 0.66) → move to the front output.
 */
class KxTailTest {
    private val lib = KxEngineTest.lib
    private val RV = "80100009-0adf-11d6-bfbc-d4f706e10c52"
    private val DL = "bc7d0aa0-118a-11d8-b0d0-94d55a284910"

    private fun slot(pgm: Int, guid: String, conns: Map<Int, KxSrc>): KxSlot {
        val def = KxPlugins.def(guid, lib)!!; val mc = def.microcode(lib)!!
        return KxSlot(pgm, guid, "inst$pgm", def, mc, IntArray(def.params.size) { def.params[it].def }, 0, KxRack.OK, "", conns)
    }
    private fun rack(): KxRack {
        val sink = KxMicrocode("sink", "sink", 0, 0, "", "", listOf(KxReg("a", 0x4000, 7, 0), KxReg("b", 0x4001, 7, 0)),
            listOf(intArrayOf(4, 0x2300, 0x2040, 0x4000, 0x2041), intArrayOf(4, 0x2301, 0x2040, 0x4001, 0x2041)))
        val rv = slot(1, RV, mapOf(0x4000 to KxSrc(-1, KxConst.KX_IN(0)), 0x4001 to KxSrc(-1, KxConst.KX_IN(1))))
        val dl = slot(2, DL, mapOf(0x4000 to KxSrc(1, 0x8000), 0x4001 to KxSrc(1, 0x8001)))
        val sk = KxSlot(3, "sink", "sink", null, sink, IntArray(0), 0, KxRack.OK, "", mapOf(0x4000 to KxSrc(2, 0x8000), 0x4001 to KxSrc(2, 0x8001)))
        return KxRack("t", listOf(rv, dl, sk), outSel = 1)
    }
    /** A 10 ms noise pulse at 0.1 s, run for 3 s */
    private fun run(img: IntArray, cmds: IntArray = IntArray(0)): FloatArray {
        val e = KxRefEngine(img); e.push(cmds)
        val rnd = java.util.Random(7); val n = 48000 * 3
        val buf = FloatArray(n) { i -> if (i in 4800 until 5280) ((rnd.nextDouble() - 0.5) * 0.5).toFloat() else 0f }
        var o = 0; while (o < n) { val m = minOf(480, n - o); val b = buf.copyOfRange(o, o + m); e.process(b, m); b.copyInto(buf, o); o += m }
        return buf
    }
    private fun db(b: FloatArray, from: Int, to: Int): Double { var s = 0.0; for (i in from until to) s += b[i].toDouble() * b[i]; return 10 * log10(s / (to - from) + 1e-30) }

    @Test fun tailKindByPluginType() {
        val r = rack()
        assertEquals(KxUi.TAIL_REVERB, KxUi.tailKind(r.slot(1)!!))
        assertEquals(KxUi.TAIL_ECHO, KxUi.tailKind(r.slot(2)!!))
        assertEquals(KxUi.TAIL_NONE, KxUi.tailKind(r.slot(3)!!))
        // Short delay lines (flanger, 780 samples) do not count as echo; the instance name plays no part in the decision
        val fl = slot(4, "99651dbe-9d73-45f1-97e4-07c1a9459839", emptyMap())
        assertEquals(KxUi.TAIL_NONE, KxUi.tailKind(fl))
    }

    @Test fun reverbBypassIsOneModeCommandAndBitExact() {
        val r = rack(); val live = KxLive(r)
        val cmd = live.setMode(1, 1)
        assertArrayEquals(intArrayOf(KxEngineCmd.MODE, live.compiled.progIndex(1), 1, 0), cmd)
        assertEquals(0, live.setMode(1, 1).size)   // bypassing again sends nothing more
        val full = rack().also { it.slot(1)!!.mode = 1 }.compile()
        assertArrayEquals(run(full.image), run(live.compiled.image, cmd), 0f)
    }

    @Test fun echoTailSurvivesReverbBypassUntilDelayBypassed() {
        val win = 48000 / 5 to 48000 * 3   // from 0.2 s (90 ms after the pulse ends)
        val peak = db(run(rack().compile().image), 4800, 5280 + 480)
        val all = run(rack().compile().image)
        val l1 = KxLive(rack()); val revOff = run(l1.compiled.image, l1.setMode(1, 1))
        val l2 = KxLive(rack()); val both = run(l2.compiled.image, l2.setMode(1, 1) + l2.setMode(2, 1))
        val l3 = KxLive(rack()); val dlOff = run(l3.compiled.image, l3.setMode(2, 1))
        assertTrue("全开有尾巴", db(all, win.first, win.second) > peak - 40)
        // Bypass only the reverb: the repeating tail of the echo is still there (this is the "bypassed but still reverb" the user hears)
        assertTrue("旁路混响后回声仍在 ${db(revOff, win.first, win.second)} vs $peak", db(revOff, win.first, win.second) > peak - 40)
        // Bypass only the echo: the reverb tail is still there
        assertTrue("旁路回声后混响仍在", db(dlOff, win.first, win.second) > peak - 60)
        // Both bypassed: straight through, completely silent after the pulse ends
        assertTrue("都旁路后无尾巴", both.copyOfRange(5280 + 2, both.size).all { it == 0f })
    }
}
