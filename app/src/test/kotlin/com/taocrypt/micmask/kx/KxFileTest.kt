package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * .kx parsing and full rack chain: all samples are handwritten here (contain no user effect pack content).
 * Plugin GUIDs are those of the plugins shipped with kX Project (gain / delay_b etc.), instance names are neutral "a" / "b".
 */
class KxFileTest {
    private val lib get() = KxEngineTest.lib

    /** two plugins: gain(1) ← physical input; delay_b(2) ← gain output; plus an unknown GUID (3) that should be skipped */
    private val sample = """
        ; 手写测试样本
        [General]
        device_0=Test Device
        [pgm_1]
        guid=79B68B0B-CD7E-4856-BA97-31189A6AE8E9
        name=a
        flag=3
        p0=0x20000000
        conn_4000=-1 0x2200
        conn_4001=-1 0x2201
        [pgm_2]
        guid=bc7d0aa0-118a-11d8-b0d0-94d55a284910
        name=b
        flag=7
        [pgm_3]
        guid=00000000-1111-2222-3333-444444444444
        name=c
        flag=3
        conn_4000=1 0x8000
        [pgm_9]
        guid=not-a-guid
        [microcode]
        mc_0=2
        mc_1=1
        mc_2=3
    """.trimIndent()

    @Test fun parsesHandMadeSample() {
        val d = KxFile.parseText(sample)
        assertEquals("Test Device", d.device)
        assertEquals(3, d.pgms.size)                         // sections with illegal GUIDs are dropped
        assertEquals(listOf(2, 1, 3), d.ordered.map { it.id })
        val g = d.pgms.first { it.id == 1 }
        assertEquals("79b68b0b-cd7e-4856-ba97-31189a6ae8e9", g.guid)   // normalized to lowercase
        assertEquals(0x20000000, g.params[0])
        assertEquals(KxSrc(-1, 0x2200), g.conns[0x4000])
        assertEquals(7, d.pgms.first { it.id == 2 }.flag)
    }

    @Test fun decodesGbkAndUtf8() {
        val text = "[pgm_1]\nguid=79b68b0b-cd7e-4856-ba97-31189a6ae8e9\nname=增益\n"
        val gbk = KxFile.parse(text.toByteArray(charset("GBK")))
        assertEquals("增益", gbk.pgms[0].name)
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        assertEquals("增益", KxFile.parse(bom).pgms[0].name)
    }

    @Test fun rejectsOversizeAndGarbage() {
        assertTrue(runCatching { KxFile.parse(ByteArray(KxFile.MAX_BYTES + 1)) }.isFailure)
        val junk = KxFile.parse(ByteArray(4096) { (it * 31).toByte() })
        assertEquals(0, junk.pgms.size)
        // broken parameters / connections do not throw either
        val bad = KxFile.parseText("[pgm_1]\nguid=79b68b0b-cd7e-4856-ba97-31189a6ae8e9\np0=zz\nconn_xyz=1 2\nconn_4000=oops\n")
        assertEquals(0, bad.pgms[0].params[0]); assertTrue(bad.pgms[0].conns.isEmpty())
    }

    @Test fun rackStatusAndSkipBypass() {
        val r = KxRack.fromDoc("t", KxFile.parseText(sample), lib)
        val c = r.counts()
        assertEquals(3, c.sum())
        assertEquals(KxRack.SKIP, r.slot(3)!!.status)
        assertTrue(r.slot(1)!!.status != KxRack.SKIP)
        // skipped plugins are bypassed as passthrough, not put into the interpreter
        assertEquals(1, r.slot(3)!!.mode)
        // toJson / fromJson depend on org.json (Android framework class, a stub in JVM unit tests), verified on a real device
    }

    @Test fun floatPathSilenceAndNaN() {
        val r = KxRack.fromDoc("t", KxFile.parseText(sample), lib)
        val e = KxRefEngine(r.compile().image)
        // silence in → silence out
        val z = FloatArray(4800); e.process(z, z.size)
        assertTrue(z.all { kotlin.math.abs(it) < 1e-6f })
        // NaN / Inf / out-of-range input: output all finite, within ±1
        val x = FloatArray(4800) { when (it % 4) { 0 -> Float.NaN; 1 -> Float.POSITIVE_INFINITY; 2 -> -7f; else -> 0.3f } }
        e.process(x, x.size)
        assertTrue(x.all { it.isFinite() && it in -1f..1f })
    }

    @Test fun skipMatchesDaneDocumentedTests() {
        // common conditions listed in www/help/dane.htm
        fun t(r: Int, cc: Int) = KxRefEngine.ccTest(KxRefEngine.flags(r, false), cc)
        for (v in intArrayOf(-3, 0, 3)) {
            assertEquals(v == 0, t(v, 0x8)); assertEquals(v != 0, t(v, 0x100))
            assertEquals(v < 0, t(v, 0x4)); assertEquals(v <= 0, t(v, 0x1008))
            assertEquals(v > 0, t(v, 0x180)); assertEquals(v >= 0, t(v, 0x80))
            assertTrue(t(v, 0x7fffffff))
        }
        assertTrue(KxRefEngine.ccTest(KxRefEngine.flags(0x7fffffff, true), 0x10))
        assertTrue(!KxRefEngine.ccTest(KxRefEngine.flags(5, false), 0x10))
    }

    /** test13: raw physical register numbers in conn are converted by the device_0 chip (dsp.h: 10k2 FX 0x00–0x3f / 10k1 FX 0x00–0x0f, IN 0x10+) */
    @Test fun rawPhysRegsMapByChip() {
        fun doc(dev: String) = KxFile.parseText("""
            [General]
            device_0=$dev
            [pgm_1]
            guid=79B68B0B-CD7E-4856-BA97-31189A6AE8E9
            name=a
            conn_4000=-1 0x1
            conn_4001=-1 0x12
            conn_4002=-1 0x2201
        """.trimIndent()).pgms[0].conns
        val k2 = doc("SB0350 10k2 [c000]")
        assertEquals(KxConst.KX_FX(1), k2[0x4000]!!.num)
        assertEquals(KxConst.KX_FX(0x12), k2[0x4001]!!.num)
        assertEquals(KxConst.KX_IN(1), k2[0x4002]!!.num)
        val k1 = doc("SB0060 10k1 [b000]")
        assertEquals(KxConst.KX_FX(1), k1[0x4000]!!.num)
        assertEquals(KxConst.KX_IN(2), k1[0x4001]!!.num)
        assertEquals(KxConst.KX_IN(1), k1[0x4002]!!.num)
        assertTrue(!KxFile.is10k1("Test Device"))
        assertEquals(KxConst.KX_OUT(1), KxFile.physReg(0x61, false))
        assertEquals(KxConst.KX_OUT(1), KxFile.physReg(0x21, true))
    }
}
