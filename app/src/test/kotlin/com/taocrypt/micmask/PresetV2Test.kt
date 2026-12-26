package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PresetV2Test {
    private val rack = """{"v":2,"name":"Live A","out":0,"pgms":[{"id":1,"g":"g-1","n":"Reverb","f":3,"p":[10,20],"p0":[10,20],"c":[[0,2,0]]},{"id":2,"g":"g-2","n":"Delay","f":7,"p":[5],"p0":[1],"c":[]}]}"""

    private fun v2(): UserPreset {
        val fx = FxChain.neutral().toList().toMutableList().also { it[0] = -45f }
        val live = "desc: test\n@sample\nspl0=spl0*0.5;"
        val jdsp = """{"on":true,"rv":true,"rp":3,"bo":false,"bg":6,"to":false,"td":2,"lt":-0.1,"lr":60,"pg":0,"lo":true,"ln":"gain.eel","lp":${Jc.str(live)}}"""
        val rb = rack.toByteArray(); val lb = live.toByteArray()
        val files = listOf(ExtFile(CardExtra.KIND_KX, "kx/Live A.kxrack", "Live A.kxrack", PresetMkx.sha256(rb), rb.size.toLong()),
            ExtFile(CardExtra.KIND_LIVE, "liveprog/gain.eel", "gain.eel", PresetMkx.sha256(lb), lb.size.toLong()))
        val ref = KxRef("Live A", KxRef.rackSig(rack), "kx/Live A.kxrack", KxRef.stateOf(rack), "1:0||||")
        return UserPreset("场景", 2, 0f, fx, card = CardExtra(mapOf("fxmod_3" to "0.5,0.1"), jdsp, true, ref, files))
    }

    @Test fun v1JsonAndShareCodeStillRead() {
        val v1 = """{"v":1,"name":"老预设","mode":2,"semis":0.0,"fx":[-40,100,3]}"""
        val p = UserPreset.fromJson(v1)
        assertEquals("老预设", p.name); assertEquals(2, p.mode); assertNull(p.card)
        assertEquals(FxChain.N, p.fx.size); assertEquals(100f, p.fx[1], 1e-6f); assertEquals(FxChain.neutral()[10], p.fx[10], 0f)
        // v1 share code: android Base64 URL_SAFE | NO_WRAP (with = padding)
        val code = UserPreset.PREFIX + java.util.Base64.getUrlEncoder().encodeToString(v1.toByteArray())
        assertEquals("老预设", UserPreset.fromShareCode("复制这段 $code 去导入")?.name)
        // v1 list (written by org.json) mixed with v2
        val list = UserPreset.listFromJson("[$v1, ${v2().toJson()}, {\"bad\":1}]")
        assertEquals(2, list.size); assertNull(list[0].card); assertNotNull(list[1].card)
        // ordinary voice preset has no card
        assertNull(UserPreset.fromJson("""{"v":2,"name":"x","mode":1,"semis":3,"fx":[],"card":{"kxOn":true}}""").card)
    }

    @Test fun v2RoundTripAndTextCode() {
        val p = v2()
        val back = UserPreset.fromJson(p.toJson())
        assertEquals(p.fx, back.fx)
        val c = back.card!!
        assertTrue(c.kxOn); assertEquals("0.5,0.1", c.modBak["fxmod_3"])
        assertEquals(p.card!!.kx, c.kx); assertEquals(2, c.files.size)
        assertTrue(CardExtra.liveText(c.jdsp).contains("spl0"))
        assertEquals(1, c.kx!!.state[1].mode)   // f=7 → bypass
        // text code drops the Liveprog body, keeps name and switch
        val t = UserPreset.fromShareCode(p.toShareCode())!!.card!!
        assertEquals("", CardExtra.liveText(t.jdsp)); assertTrue(CardExtra.liveOn(t.jdsp)); assertEquals("gain.eel", CardExtra.liveName(t.jdsp))
        assertEquals(p.card!!.files, t.files)
        // structure signature is not affected by parameters / bypass
        assertEquals(KxRef.rackSig(rack), KxRef.rackSig(rack.replace("[10,20],\"p0\"", "[99,98],\"p0\"").replace("\"f\":7", "\"f\":3")))
    }

    /** Presets travel between this app and the original: same places for the shared values, ours on top, out-of-range values pulled in */
    @Test fun originalAppCanBeRead() {
        val fx = FxChain.neutral().toList().toMutableList().also { it[FxChain.P_TUBE] = 0.5f; it[FxChain.P_EQ0 + 14] = -3f; it[FxChain.P_BREATH] = 0.4f }
        val o = com.taocrypt.micmask.skin.J.obj(com.taocrypt.micmask.skin.SkinJson.parse(UserPreset("a", 2, 0f, fx).toJson(), 16, 100_000))!!
        val v = o["fx"] as List<*>; assertEquals(48, v.size); assertEquals(0.5, (v[19] as Number).toDouble(), 1e-6); assertEquals(-3.0, (v[46] as Number).toDouble(), 1e-6)
        assertEquals("our own values come back too", fx, UserPreset.fromJson(com.taocrypt.micmask.Jc.str(o)).fx)
        fun original(x: List<*>) = UserPreset.fromJson("""{"v":2,"name":"a","mode":2,"semis":0,"fx":[${x.joinToString(",")}]}""").fx
        val q = original(v); assertEquals(0.5f, q[FxChain.P_TUBE], 0f); assertEquals(-3f, q[FxChain.P_EQ0 + 14], 0f); assertEquals(0f, q[FxChain.P_BREATH], 0f)
        assertEquals("out of range", 1f, original(v.toMutableList().also { it[19] = 99 })[FxChain.P_TUBE], 0f)
        assertEquals("a preset of this app from before 3.0", FxChain.neutral().toList(), UserPreset.fromJson("""{"v":1,"name":"b","mode":1,"semis":2,"fx":[${FxChain.neutral().take(100).joinToString(",")}]}""").fx)
    }

    @Test fun mkxRoundTrip() {
        val p = v2()
        val files = mapOf("kx/Live A.kxrack" to rack.toByteArray(), "liveprog/gain.eel" to CardExtra.liveText(p.card!!.jdsp).toByteArray())
        val z = PresetMkx.pack(p.copy(card = p.card!!.copy(jdsp = CardExtra.stripLive(p.card!!.jdsp!!))), files)
        assertTrue(PresetMkx.isZip(z))
        val u = PresetMkx.unpack(z)
        assertEquals("场景", u.preset.name)
        assertEquals(rack, String(u.files.getValue("kx/Live A.kxrack")))
        assertTrue(String(u.files.getValue("liveprog/gain.eel")).contains("spl0"))
        assertEquals(p.card!!.kx, u.preset.card!!.kx)
        // file modified: sha256 mismatch → rejected
        val bad = zip(listOf("preset.json" to String(entry(z, "preset.json")).toByteArray(), "files/kx/Live A.kxrack" to "{}".toByteArray()))
        expectError(bad, "外部文件校验失败：{0}")
        // no file attached = allowed (handled as a missing external file)
        assertTrue(PresetMkx.unpack(zip(listOf("preset.json" to entry(z, "preset.json")))).files.isEmpty())
    }

    @Test fun zipSlipAndLimitsRejected() {
        val pj = PresetMkx.pack(v2(), emptyMap()).let { entry(it, "preset.json") }
        for (evil in listOf("../evil", "files/../../evil", "/abs", "files/a\\..\\b", "files/C:/x", "other/x", "files/./x"))
            expectError(zip(listOf("preset.json" to pj, evil to byteArrayOf(1))), "预设包里有不安全的路径：{0}")
        assertFalse(PresetMkx.safePath("a/../b")); assertTrue(PresetMkx.safePath("kx/a b (2).kxrack"))
        expectError(zip(listOf("x.json" to pj)), "预设包里有不安全的路径：{0}")
        expectError(zip(listOf("files/a" to byteArrayOf(1))), "预设包里没有 preset.json")
        expectError(ByteArray(10), "不是 .mvscp 预设包")
        expectError(zip(listOf("preset.json" to pj, "files/big" to ByteArray(PresetMkx.MAX_FILE + 1))), "预设包里的文件过大（上限 {0} MB）")
        expectError(zip(listOf("preset.json" to """{"mkx":9,"preset":{}}""".toByteArray())), "预设包版本较新（{0}），请先升级 App")
        assertEquals("a_b.mkx", PresetMkx.safeName("../a/b/a:b.mkx"))
    }

    /** test13: extension changed to .mvscp, old .mkx still accepted; both extensions have the same zip structure */
    @Test fun mvscpExt() {
        assertEquals(".mvscp", PresetMkx.EXT)
        assertTrue(PresetMkx.isPackageExt("mvscp"))
        assertTrue(PresetMkx.isPackageExt("mkx"))
        assertFalse(PresetMkx.isPackageExt("mkxs"))
        assertFalse(PresetMkx.isPackageExt("kxrack"))
        assertEquals("application/octet-stream", PresetMkx.MIME)
        assertEquals("名字.mvscp", PresetMkx.safeName("名字" + PresetMkx.EXT))
    }

    private fun expectError(b: ByteArray, key: String) {
        try { PresetMkx.unpack(b); fail("应拒收：$key") } catch (e: PresetMkx.MkxError) { assertEquals(key, e.key) }
    }
    private fun zip(es: List<Pair<String, ByteArray>>): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z -> es.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return bo.toByteArray()
    }
    private fun entry(z: ByteArray, name: String): ByteArray {
        java.util.zip.ZipInputStream(z.inputStream()).use { s -> while (true) { val e = s.nextEntry ?: break; if (e.name == name) return s.readBytes() } }
        error("no $name")
    }

    /** test13: mixer goes into preset v2; old v2 / v1 presets without mix read null (mixer unchanged when applied); wrong length / non-numbers filled with defaults */
    @Test fun mixInPresetCompat() {
        assertNull(v2().card!!.mix)
        assertNull(UserPreset.fromJson(v2().toJson()).card!!.mix)
        val mix = com.taocrypt.micmask.inject.ConsoleMix.defaults().also { it[0] = -6f; it[com.taocrypt.micmask.inject.ConsoleMix.P_ACC_TRIM] = 35f }.toList()
        val p = v2().let { it.copy(card = it.card!!.copy(mix = mix)) }
        val back = UserPreset.fromJson(p.toJson()).card!!
        assertEquals(mix, back.mix)
        assertEquals(mix, UserPreset.fromShareCode(p.toShareCode())!!.card!!.mix)
        val short = UserPreset.fromJson("""{"v":2,"name":"x","mode":2,"semis":0,"fx":[],"card":{"mix":[-3,"a"]}}""").card!!.mix!!
        assertEquals(com.taocrypt.micmask.inject.ConsoleMix.N, short.size)
        assertEquals(-3f, short[0], 0f)
        assertEquals(com.taocrypt.micmask.inject.ConsoleMix.defaults()[1], short[1], 0f)
        // also carried through .mvscp pack round trip
        val u = PresetMkx.unpack(PresetMkx.pack(p, emptyMap()))
        assertEquals(mix, u.preset.card!!.mix)
    }

    /** test13: backing resampling (44.1k → 48k, 96k → 48k, 48k passthrough): length proportional, sine amplitude preserved */
    @Test fun accResample() {
        for (inR in intArrayOf(44100, 96000, 48000, 22050)) {
            val rs = AccResample(inR)
            val n = inR * 2
            val x = FloatArray(n) { i -> (0.5 * Math.sin(2 * Math.PI * 440.0 * i / inR)).toFloat() }
            val out = ArrayList<Float>()
            var k = 0
            while (k < n) { val m = minOf(1000, n - k); rs.push(x.copyOfRange(k, k + m), m) { a, c -> for (j in 0 until c) out += a[j] }; k += m }
            rs.flush { a, c -> for (j in 0 until c) out += a[j] }
            assertTrue("$inR → 48k 长度 ${out.size}", kotlin.math.abs(out.size - 96000) <= 4)
            val pk = out.subList(4800, out.size - 4800).maxOf { kotlin.math.abs(it) }
            assertTrue("$inR 幅度 $pk", pk in 0.47f..0.52f)
        }
    }
}
