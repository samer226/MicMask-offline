package com.taocrypt.micmask

import org.junit.Test

/** Master switch for per-voice configuration (2.1.4-alpha.5 draft): when off, per-voice configuration is neither read nor written; when on, behaviour is unchanged; value rules for toggling the switch (pure logic, no tr()) */
class VoiceCfgSwitchTest {
    private val a = VoiceTune(semis = 5f, formant = 1f, index = 0.5f)
    private val b = VoiceTune(semis = -3f, gain = 2f, f0 = "fcpe")
    private val cur = VoiceTune(semis = 9f, protect = 0.4f)

    /** Any read throws: proves that the per-voice configuration table is not touched at all while off */
    private val untouchable: Map<String, VoiceTune> = object : AbstractMap<String, VoiceTune>() {
        override val entries: Set<Map.Entry<String, VoiceTune>> get() = error("总开关关着不应读每音色配置")
        override fun get(key: String): VoiceTune? = error("总开关关着不应读每音色配置：$key")
        override fun containsKey(key: String): Boolean = error("总开关关着不应读每音色配置：$key")
    }

    @Test
    fun keyAndDefault() {
        check(VoiceCfg.KEY_ENABLED == "voice_cfg_enabled")
        check(!VoiceCfg.ENABLED_DEFAULT) { "默认关（升级用户也关）" }
    }

    @Test
    fun offNeverReadsOrWritesPerVoiceConfig() {
        // switch voice: no read, no write, global untouched (returns null, the caller shows no hint)
        check(VoiceCfg.switchIf(false, untouchable, "A", cur, "B") == null)
        // tweak parameters: nothing is written back to any voice, and whether it has a configuration is not even queried
        check(VoiceCfg.touchTarget(false, "A") { error("不应查询") } == null)
        // export: not attached
        check(VoiceCfg.exportCfg(false, a) == null)
        // import: stored only, not applied; when this device already has a different configuration, keep the local one without asking
        check(!VoiceCfg.importApplies(false, "A", "A"))
        check(VoiceCfg.importAction(null, a, enabled = false) == VoiceCfg.Import.SAVE)
        check(VoiceCfg.importAction(b, a, enabled = false) == VoiceCfg.Import.KEEP)
        check(VoiceCfg.importAction(a, a, enabled = false) == VoiceCfg.Import.SAME)
        // restore defaults: restores only the global set (pitch and gain stay), the configuration table is returned as is and not read (even if clear all is ticked)
        val (store, t) = VoiceCfg.resetIf(false, untouchable, "A", cur, clearAll = true)
        check(store === untouchable)
        check(t == VoiceCfg.reset(cur) && t.semis == cur.semis && t.protect == VoiceCfg.FACTORY.protect)
    }

    @Test
    fun offThenSwitchingManyTimesKeepsStoreIntact() {
        // simulation: with it off, switch A→B→A repeatedly and tweak parameters; the stored configuration does not change by a single byte
        val store = linkedMapOf("A" to a, "B" to b)
        val snapshot = LinkedHashMap(store)
        var global = cur
        for ((from, to) in listOf("A" to "B", "B" to "A", "A" to "B")) {
            val r = VoiceCfg.switchIf(false, store, from, global, to)
            check(r == null)
            global = global.copy(semis = global.semis + 1f)   // the user adjusted the pitch
            check(VoiceCfg.touchTarget(false, to) { it in store } == null)
        }
        check(store == snapshot) { "已存的每音色配置应保留不变" }
    }

    @Test
    fun onBehavesAsBefore() {
        val store = mapOf("A" to a, "B" to b)
        val r = VoiceCfg.switchIf(true, store, "A", cur, "B")!!
        val old = VoiceCfg.switch(store, "A", cur, "B")
        check(r.apply == old.apply && r.store == old.store && r.loaded == old.loaded)
        check(r.apply == b && r.loaded && r.store["A"] == cur)
        check(VoiceCfg.touchTarget(true, "A") { it in store } == "A")
        check(VoiceCfg.touchTarget(true, "C") { it in store } == null)
        check(VoiceCfg.exportCfg(true, a) == a)
        check(VoiceCfg.importApplies(true, "A", "A") && !VoiceCfg.importApplies(true, "A", "B"))
        check(VoiceCfg.importAction(b, a) == VoiceCfg.Import.ASK)
        check(VoiceCfg.resetIf(true, store, "A", cur, false) == VoiceCfg.resetStore(store, "A", cur, false))
    }

    @Test
    fun enableLoadsOrAdoptsGlobal() {
        // the current voice has a configuration → load it
        val e1 = VoiceCfg.enable(mapOf("A" to a), "A", cur)
        check(e1.loaded && e1.apply == a && e1.active == "A" && e1.store == mapOf("A" to a))
        // none → take the current global values, store them as its configuration, global unchanged; do not store global back to another voice
        val e2 = VoiceCfg.enable(mapOf("A" to a), "B", cur)
        check(!e2.loaded && e2.apply == null && e2.active == "B" && e2.store == mapOf("A" to a, "B" to cur))
        // no current voice
        val e3 = VoiceCfg.enable(mapOf("A" to a), null, cur)
        check(!e3.loaded && e3.apply == null && e3.active == null && e3.store == mapOf("A" to a))
    }
}
