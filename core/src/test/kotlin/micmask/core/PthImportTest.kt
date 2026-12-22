package micmask.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * .pth import (Issue #23): filling up a single speaker's emb_g, weights on disk, streaming initializers, recognizing the vocoder.
 * JVM only: the test writes a minimal torch.save format by hand (zip + pickle protocol 2) and doesn't need torch.
 */
class PthImportTest {

    private class T(val name: String, val data: FloatArray, val shape: IntArray)

    /** Writes a .pth with only a weight dictionary (fp32 tensors); extra = other string fields of the root dictionary (such as vocoder) */
    private fun writePth(tensors: List<T>, extra: Map<String, String> = emptyMap()): File {
        val pk = ByteArrayOutputStream()
        fun op(vararg b: Int) = b.forEach { pk.write(it) }
        fun str(s: String) { val b = s.toByteArray(); op(0x8c, b.size); pk.write(b) }
        fun int(v: Int) { op(0x4a); pk.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()) }
        fun global(m: String, n: String) { op(0x63); pk.write("$m\n$n\n".toByteArray()) }
        fun tuple(xs: IntArray) { op(0x28); xs.forEach { int(it) }; op(0x74) }
        op(0x80, 2)
        op(0x7d)                    // root {}
        str("weight"); op(0x7d)     // weight {}
        tensors.forEachIndexed { i, t ->
            str(t.name)
            global("torch._utils", "_rebuild_tensor_v2")
            op(0x28)                                                   // parameter tuple MARK
            op(0x28); str("storage"); global("torch", "FloatStorage"); str("$i"); str("cpu"); int(t.data.size); op(0x74); op(0x51)
            int(0)                                                     // storage_offset
            tuple(t.shape)
            val st = IntArray(t.shape.size); var acc = 1
            for (d in t.shape.indices.reversed()) { st[d] = acc; acc *= t.shape[d] }
            tuple(st)
            op(0x89)                                                   // requires_grad False
            op(0x74); op(0x52)                                         // TUPLE, REDUCE
            op(0x73)                                                   // SETITEM (weight dictionary)
        }
        op(0x73)                                                       // root["weight"] = weight
        for ((k, v) in extra) { str(k); str(v); op(0x73) }
        op(0x2e)
        val f = File.createTempFile("pthtest", ".pth"); f.deleteOnExit()
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("archive/data.pkl")); z.write(pk.toByteArray()); z.closeEntry()
            tensors.forEachIndexed { i, t ->
                z.putNextEntry(ZipEntry("archive/data/$i"))
                z.write(ByteBuffer.allocate(t.data.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(t.data) }.array())
                z.closeEntry()
            }
        }
        return f
    }

    private val embPlan = PthImport.parsePlan("R\tn.emb_g.weight\temb_g.weight\tplain\t109,256\nF\tn.emb_g.weight\n")
    private fun row(seed: Int, n: Int = 256) = FloatArray(n) { (it * 31 + seed) % 97 / 97f - 0.5f }

    @Test fun singleSpeakerEmbIsTiledFromRow0() {
        val r0 = row(1)
        PthImport.openPth(writePth(listOf(T("emb_g.weight", r0, intArrayOf(1, 256))))).use { p ->
            val w = PthImport.weights(p, embPlan).getValue("n.emb_g.weight")
            assertEquals(109 * 256, w.size)
            for (r in 0 until 109) assertArrayEquals(r0, w.copyOfRange(r * 256, r * 256 + 256), 0f)
        }
    }

    @Test fun fullSpeakerEmbUnchanged() {
        val full = FloatArray(109 * 256) { (it % 1013) / 1013f }
        PthImport.openPth(writePth(listOf(T("emb_g.weight", full, intArrayOf(109, 256))))).use { p ->
            assertArrayEquals(full, PthImport.weights(p, embPlan).getValue("n.emb_g.weight"), 0f)
        }
    }

    @Test fun embColumnMismatchStillFails() {
        PthImport.openPth(writePth(listOf(T("emb_g.weight", row(2, 128), intArrayOf(1, 128))))).use { p ->
            val e = runCatching { PthImport.weights(p, embPlan) }.exceptionOrNull()
            assertTrue(e is IllegalArgumentException && e.message!!.contains("unexpected shape"))
        }
    }

    @Test fun moreRowsThanTemplateStillFails() {
        assertEquals(null, PthImport.fitSpeakerRows("emb_g.weight", FloatArray(110 * 4), intArrayOf(110, 4), longArrayOf(109, 4)))
        assertEquals(null, PthImport.fitSpeakerRows("dec.cond.weight", FloatArray(4), intArrayOf(1, 4), longArrayOf(109, 4)))
    }

    @Test fun fileWeightsMatchMemoryAndAreDeleted() {
        val plan = PthImport.parsePlan(listOf(
            "R\tn.a\ta\tplain\t3,4",
            "R\tn.t\tt\tT\t5,2",
            "R\tn.c\tc\twn\t2,3",
            "R\tn.emb_g.weight\temb_g.weight\tplain\t109,256").joinToString("\n"))
        val f = writePth(listOf(
            T("a", FloatArray(12) { it * 0.5f }, intArrayOf(3, 4)),
            T("t", FloatArray(10) { it.toFloat() }, intArrayOf(2, 5)),
            T("c_g", floatArrayOf(2f, 3f), intArrayOf(2, 1)),
            T("c_v", floatArrayOf(1f, 2f, 2f, 0f, 3f, 4f), intArrayOf(2, 3)),
            T("emb_g.weight", row(3), intArrayOf(1, 256))))
        PthImport.openPth(f).use { p ->
            val mem = PthImport.weights(p, plan)
            // weight_norm: row 0 [1,2,2] norm 3 × g=2 → [2/3,4/3,4/3]; transposed 2×5 → 5×2
            assertArrayEquals(floatArrayOf(2f / 3, 4f / 3, 4f / 3, 0f, 1.8f, 2.4f), mem.getValue("n.c"), 1e-6f)
            assertArrayEquals(floatArrayOf(0f, 5f, 1f, 6f, 2f, 7f, 3f, 8f, 4f, 9f), mem.getValue("n.t"), 0f)
            val tmp = File.createTempFile("pthw", ".f32")
            val fw = PthImport.weightsToFile(p, plan, tmp)
            fw.use { w ->
                assertEquals(mem.keys, w.names)
                for ((k, v) in mem) {
                    assertArrayEquals(v, w[k], 0f)
                    assertEquals(v.size * 4L, w.bytes(k))
                    val b = ByteArrayOutputStream(); w.writeRaw(k, b)
                    assertArrayEquals(PthImport.f32(v), b.toByteArray())
                }
            }
            // Windows can't delete a file that is still mapped into memory; Android can
            if (File.separatorChar == '/') assertFalse(tmp.exists()) else tmp.deleteOnExit()
        }
    }

    /** The old way of writing with three whole copies, to compare with the streaming writeInit */
    private fun refInit(name: String, dt: Int, dims: LongArray, raw: ByteArray): ByteArray {
        fun varint(o: ByteArrayOutputStream, v0: Long) { var v = v0; while (true) { if (v and 0x7fL.inv() == 0L) { o.write(v.toInt()); return }; o.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 } }
        fun bytes(o: ByteArrayOutputStream, f: Int, x: ByteArray) { varint(o, ((f shl 3) or 2).toLong()); varint(o, x.size.toLong()); o.write(x) }
        val t = ByteArrayOutputStream(); dims.forEach { varint(t, 8); varint(t, it) }; varint(t, 16); varint(t, dt.toLong())
        bytes(t, 8, name.toByteArray()); bytes(t, 9, raw)
        val g = ByteArrayOutputStream(); bytes(g, 5, t.toByteArray())
        val m = ByteArrayOutputStream(); bytes(m, 7, g.toByteArray()); return m.toByteArray()
    }

    @Test fun streamingInitializerIsByteIdentical() {
        for (n in intArrayOf(0, 1, 31, 32, 4096, 300_000)) {
            val raw = ByteArray(n) { (it * 7).toByte() }
            val dims = if (n == 0) LongArray(0) else longArrayOf(n.toLong())
            assertArrayEquals(refInit("n.dec.ups.0.weight", PthImport.FLOAT, dims, raw), PthImport.initMsg("n.dec.ups.0.weight", PthImport.FLOAT, dims, raw))
        }
    }

    @Test fun vocoderDetection() {
        val e = listOf(T("emb_g.weight", row(4), intArrayOf(1, 256)))
        PthImport.openPth(writePth(e, mapOf("vocoder" to "RefineGAN"))).use { assertEquals("RefineGAN", PthImport.vocoder(it)) }
        PthImport.openPth(writePth(e, mapOf("vocoder" to "HiFi-GAN"))).use { assertEquals("HiFi-GAN", PthImport.vocoder(it)) }
        PthImport.openPth(writePth(e)).use { assertEquals(null, PthImport.vocoder(it)) }
        PthImport.openPth(writePth(e + T("dec.mrfs.0.layers.0.conv1.weight_v", FloatArray(2), intArrayOf(2)))).use { assertEquals("MRF HiFi-GAN", PthImport.vocoder(it)) }
        PthImport.openPth(writePth(e + T("dec.upsample_blocks.0.weight", FloatArray(2), intArrayOf(2)))).use { assertEquals("RefineGAN", PthImport.vocoder(it)) }
        assertTrue(PthImport.vocoderSupported(null))
        assertTrue(PthImport.vocoderSupported("HiFi-GAN"))
        assertFalse(PthImport.vocoderSupported("MRF HiFi-GAN"))
        assertFalse(PthImport.vocoderSupported("RefineGAN"))
    }

    @Test fun identicalTierRecipesAreShared() {
        val a = PthImport.parsePlan("R\tn.x\tx\tplain\t2,3\nW\tn.x\t0\n")
        val b = PthImport.parsePlan("R\tn.x\tx\tplain\t2,3\nA\tsomething\n")
        val c = PthImport.parsePlan("R\tn.x\tx\tplain\t3,2\n")
        assertTrue(PthImport.sameRecipe(a, b))
        assertFalse(PthImport.sameRecipe(a, c))
    }
}
