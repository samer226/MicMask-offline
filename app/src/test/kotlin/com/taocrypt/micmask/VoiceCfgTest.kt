package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Per-voice configuration: switching inherits / each keeps its own, restore defaults touches only the current voice, clear all, export bundle config round trip (pure logic, no tr()) */
class VoiceCfgTest {
    private val a0 = VoiceTune(semis = 12f, formant = 1.5f, formantAlgo = 1, index = 0.6f, protect = 0.2f, rms = 0.4f, gain = 3f, f0 = "fcpe", phaseLock = true)

    @Test fun firstSwitchInheritsPrevious() {
        // A has a configuration (built from the global values on the first launch after upgrade), B does not: switching to B inherits A's current values and stores them as B's configuration
        val r = VoiceCfg.switch(mapOf("A" to VoiceCfg.FACTORY), "A", a0, "B")
        assertFalse(r.loaded)
        assertEquals(a0, r.apply)
        assertEquals(a0, r.store["A"])   // A's current values are stored back to A first
        assertEquals(a0, r.store["B"])
    }

    @Test fun switchBackAndForthKeepsEach() {
        var store: Map<String, VoiceTune> = mapOf("A" to a0)
        var cur = a0
        // A → B (inherit), change pitch and formant on B
        var r = VoiceCfg.switch(store, "A", cur, "B"); store = r.store; cur = r.apply.copy(semis = -3f, formant = -2f, f0 = "rmvpe")
        // B → A: load A, B's changes are stored back to B
        r = VoiceCfg.switch(store, "B", cur, "A"); store = r.store; cur = r.apply
        assertTrue(r.loaded); assertEquals(a0, cur)
        assertEquals(a0.copy(semis = -3f, formant = -2f, f0 = "rmvpe"), store["B"])
        // change gain on A, then switch to B: B is unaffected
        cur = cur.copy(gain = -6f)
        r = VoiceCfg.switch(store, "A", cur, "B"); store = r.store
        assertTrue(r.loaded)
        assertEquals(a0.copy(semis = -3f, formant = -2f, f0 = "rmvpe"), r.apply)
        assertEquals(a0.copy(gain = -6f), store["A"])
        // switch back and forth once more, values do not drift
        r = VoiceCfg.switch(store, "B", r.apply, "A"); assertEquals(a0.copy(gain = -6f), r.apply)
    }

    @Test fun switchFromDeletedDoesNotResurrect() {
        // the current voice is deleted (from = null): nothing stored back; when the new voice has no configuration the global values are inherited
        val r = VoiceCfg.switch(mapOf("C" to a0), null, a0.copy(semis = 5f), "B")
        assertFalse(r.loaded); assertEquals(setOf("C", "B"), r.store.keys); assertEquals(5f, r.apply.semis)
        assertEquals(mapOf("B" to a0), VoiceCfg.remove(mapOf("A" to VoiceCfg.FACTORY, "B" to a0), "A"))
    }

    @Test fun resetOnlyTouchesCurrentVoice() {
        val other = a0.copy(semis = 7f)
        val (s, t) = VoiceCfg.resetStore(mapOf("A" to a0, "B" to other), "A", a0, clearAll = false)
        // pitch and gain stay; the rest return to factory values
        assertEquals(VoiceTune(semis = 12f, gain = 3f), t)
        assertEquals(0f, t.formant); assertEquals(0, t.formantAlgo); assertEquals(0.3f, t.index); assertEquals(0.33f, t.protect)
        assertEquals(0f, t.rms); assertEquals("rmvpe", t.f0); assertFalse(t.phaseLock)
        assertEquals(t, s["A"])
        assertEquals(other, s["B"])   // other voices are untouched
    }

    @Test fun resetClearAll() {
        val other = a0.copy(semis = 7f)
        val (s, t) = VoiceCfg.resetStore(mapOf("A" to a0, "B" to other, "C" to a0), "A", a0, clearAll = true)
        // after clear all the current voice is rebuilt immediately with the restored default values: "configured" keeps only the current voice, and the values match restore-defaults without the checkbox (pitch and gain stay)
        assertEquals(setOf("A"), s.keys)
        assertEquals(VoiceCfg.reset(a0), t)
        assertEquals(t, s["A"])
        assertEquals(VoiceTune(semis = 12f, gain = 3f), s["A"])
        assertEquals(VoiceCfg.resetStore(mapOf("A" to a0, "B" to other), "A", a0, clearAll = false).second, t)
        // switching after clearing: first store back to the current voice, the target has no configuration → inherit the current values
        val r = VoiceCfg.switch(s, "A", t, "B")
        assertFalse(r.loaded); assertEquals(setOf("A", "B"), r.store.keys); assertEquals(t, r.store["B"])
    }

    @Test fun resetClearAllThenTuneKeepsWriting() {
        // after clear all, drag a slider on the current voice (vcfgTouch writes back as usual: the current voice already has a configuration), switch away and back and it is still the tuned value; B is not revived to the old value
        val (s0, t0) = VoiceCfg.resetStore(mapOf("A" to a0, "B" to a0.copy(semis = 7f)), "A", a0, clearAll = true)
        val tuned = t0.copy(formant = -2f, rms = 0.5f)
        val s1 = s0 + ("A" to tuned)   // equivalent to vcfgTouch: the current voice has a configuration → write back
        var r = VoiceCfg.switch(s1, "A", tuned, "B")
        assertFalse(r.loaded); assertEquals(tuned, r.apply)   // B's old configuration is cleared, inherit A
        r = VoiceCfg.switch(r.store, "B", r.apply.copy(semis = -1f), "A")
        assertTrue(r.loaded); assertEquals(tuned, r.apply)
        // with no current voice, clear all = clear everything
        val (e, _) = VoiceCfg.resetStore(mapOf("A" to a0), null, a0, clearAll = true)
        assertTrue(e.isEmpty())
    }

    @Test fun encodeDecodeRoundTrip() {
        for (t in listOf(VoiceCfg.FACTORY, a0, a0.copy(semis = -24f, gain = -24f, protect = 0.5f, formant = -0.1f))) {
            assertEquals(t, VoiceCfg.decode(VoiceCfg.encode(t)))
        }
        assertNull(VoiceCfg.decode(null)); assertNull(VoiceCfg.decode("")); assertNull(VoiceCfg.decode("{broken")); assertNull(VoiceCfg.decode("[1,2]"))
        // missing fields take base (merge), out-of-range values are clamped back
        val p = VoiceCfg.decode("{\"semis\": 99, \"f0\": \"xx\", \"index\": 0.8}", base = a0)!!
        assertEquals(24f, p.semis); assertEquals("rmvpe", p.f0); assertEquals(0.8f, p.index); assertEquals(a0.formant, p.formant); assertTrue(p.phaseLock)
    }

    @Test fun targetPitchPerVoice() {
        val t = a0.copy(f0Tgt = 120f)
        assertEquals(t, VoiceCfg.decode(VoiceCfg.encode(t)))
        // configs saved before the field existed take the base value
        val old = VoiceCfg.encode(a0).replace(",\"f0Tgt\":165.0", "").replace(",\"f0Tgt\":165", "")
        assertTrue(!old.contains("f0Tgt"))
        assertEquals(210f, VoiceCfg.decode(old, base = a0.copy(f0Tgt = 210f))!!.f0Tgt)
        assertEquals(400f, a0.copy(f0Tgt = 1000f).sane().f0Tgt)
        assertEquals(165f, a0.copy(f0Tgt = Float.NaN).sane().f0Tgt)
    }

    @Test fun manifestConfigRoundTrip() {
        // simulate the micmask-voice.json written by writeVoiceZip (org.json toString(2) style: indentation, Chinese, escaped slashes, arrays)
        val man = """
            {
              "format": 1,
              "voice": "atri-v2",
              "name": "亚托莉 \"测试\" \/ 版",
              "app": "2.1.4-alpha.3",
              "exportedAt": 1765190000000,
              "files": [
                {"name": "atri-v2_stream_qdq.onnx", "size": 12345678},
                {"name": "atri-v2_stream_index.bin", "size": 1024}
              ],
              "config": ${VoiceCfg.encode(a0)},
              "note": "MicMask 音色导出包：请勿传播\n未经授权的音色。\u4e2d"
            }
        """.trimIndent()
        assertEquals(a0, VoiceCfg.configFromManifest(man))
        // old export bundles have no config field → null (ignored on import)
        assertNull(VoiceCfg.configFromManifest(man.replace("\"config\": ${VoiceCfg.encode(a0)},", "")))
        assertNull(VoiceCfg.configFromManifest("not json"))
        // import decision
        assertEquals(VoiceCfg.Import.SAVE, VoiceCfg.importAction(null, a0))
        assertEquals(VoiceCfg.Import.SAME, VoiceCfg.importAction(a0, a0))
        assertEquals(VoiceCfg.Import.ASK, VoiceCfg.importAction(VoiceCfg.FACTORY, a0))
    }

    @Test fun keys() {
        assertEquals("vcfg:atri", VoiceCfg.key("atri"))
        assertEquals("atri", VoiceCfg.voiceOfKey("vcfg:atri"))
        assertNull(VoiceCfg.voiceOfKey(VoiceCfg.KEY_ACTIVE)); assertNull(VoiceCfg.voiceOfKey("vcfg:")); assertNull(VoiceCfg.voiceOfKey("ai_semis"))
    }
}
