package com.taocrypt.micmask.kx

import org.json.JSONArray
import org.json.JSONObject

/**
 * "kX Rack": the plugin graph + parameter state made from an imported .kx.
 * Status: OK supported (microcode + parameter conversion both ported); APPROX approximate (runs the microcode but the parameter conversion is missing / implemented by inference / hardware items do not apply); SKIP skipped (no microcode found, bypassed as pass-through).
 */
class KxSlot(
    val pgm: Int, val guid: String, val instName: String, val def: KxPluginDef?, val mc: KxMicrocode,
    val params: IntArray, var mode: Int, val status: Int, val note: String, val conns: Map<Int, KxSrc>,
    /** Copy of the raw parameters at import (used by "Restore imported"); old saves have no copy and take the current values at load time */
    val orig: IntArray = params.copyOf(),
) {
    /**
     * Target of "Restore plugin defaults": the plugin's default parameters in the kX source ([KxP.def] of ported plugins; plugins without a conversion class = initial values of the microcode control registers).
     * null when there is no reliable source (skipped plugins, parameter conversion not ported, pass-through due to version mismatch). Tail parameters beyond the definition keep their imported values.
     */
    val defaults: IntArray? get() {
        val d = def ?: return null
        if (status == KxRack.SKIP || d is KxDefaultsOnly || note == KxRack.VARIANT_NOTE || d.params.isEmpty()) return null
        return IntArray(params.size) { k -> if (k < d.params.size) d.params[k].def else orig.getOrElse(k) { params[k] } }
    }
    fun isImported() = params.contentEquals(orig)
    fun isDefault() = defaults?.contentEquals(params) ?: false
    val name get() = def?.kxName?.takeIf { it.isNotBlank() } ?: mc.name.ifBlank { guid.take(8) }
    val paramDefs: List<KxP> get() = def?.params ?: emptyList()
    /** Instance state computed from the current parameters */
    fun state(): KxInst {
        val i = KxInst(pgm, mc)
        i.conns.putAll(conns)
        if (guid == KxPlugins.FXBUS) for (c in i.code.indices) i.code[c] = intArrayOf(0, 0x2040, 0x2040, 0x2040, 0x2040)
        runCatching { def?.apply(i, params) }
        i.mode = mode
        return i
    }
}

class KxRack(var name: String, val slots: List<KxSlot>, var outSel: Int = 0) {
    /** Old saves have no import copy: "Restore imported" restores the values at the first load by this version (the UI explains this) */
    var legacyOrig = false
    companion object {
        const val OK = 0; const val APPROX = 1; const val SKIP = 2
        const val SKIP_NOTE = "未找到该插件的源码，已按直通旁路"
        const val VARIANT_NOTE = "该插件与已知版本的输入不符（连了微码里没有的输入），参数布局无法确认，已按直通旁路"

        /** Build a rack from a .kx document (lib = microcode table) */
        fun fromDoc(name: String, doc: KxDoc, lib: Map<String, KxMicrocode>): KxRack {
            val pgms = doc.ordered
            // output registers referenced on each plugin (to build pass-throughs for plugins without microcode)
            val usedOut = HashMap<Int, MutableSet<Int>>()
            for (p in pgms) for (s in p.conns.values) if (s.pgm >= 0) usedOut.getOrPut(s.pgm) { sortedSetOf() } += s.num
            val slots = pgms.map { p ->
                val def = KxPlugins.def(p.guid, lib)
                val mc = def?.microcode(lib)
                val mode0 = when { p.flag and 4 != 0 -> 1; p.flag and 2 == 0 -> 2; else -> 0 }
                if (def == null || mc == null) {
                    val ins = p.conns.keys.filter { it in 0x4000..0x7fff }.sorted()
                    val outs = (usedOut[p.id] ?: emptySet<Int>()).filter { it >= 0x8000 }.sorted()
                    val regs = ins.map { KxReg("in", it, KxConst.GPR_INPUT, 0) } + outs.map { KxReg("out", it, KxConst.GPR_OUTPUT, 0) }
                    val m = KxMicrocode(p.guid, "", 0, 0, "", "", regs, emptyList())
                    KxSlot(p.id, p.guid, p.name, null, m, p.params, 1, SKIP, SKIP_NOTE, p.conns)
                } else if (p.conns.keys.any { it in 0x4000..0x7fff } && p.conns.keys.filter { it in 0x4000..0x7fff }.any { k -> mc.inputs.none { it.num == k } }) {
                    // another version of the same GUID (e.g. an MX6 with 16 inputs and 84 parameters in a user's pack, while the library has 12 inputs and 38 parameters): converting with the library's parameter layout reads all faders as 0 → the whole chain is muted.
                    // the parameter meanings cannot be confirmed, so bypass as pass-through (input j → output j) and mark the status approximate.
                    val pv = IntArray(maxOf(p.params.size, def.params.size)) { k -> if (k < p.params.size) p.params[k] else def.params[k].def }
                    KxSlot(p.id, p.guid, p.name, def, mc, pv, if (mode0 == 2) 2 else 1, APPROX, VARIANT_NOTE, p.conns)
                } else {
                    val approx = def.approx || (def is KxGeneric && false)
                    val pv = IntArray(maxOf(p.params.size, def.params.size)) { k -> if (k < p.params.size) p.params[k] else def.params[k].def }
                    KxSlot(p.id, p.guid, p.name, def, mc, pv, mode0, if (approx) APPROX else OK, def.note, p.conns)
                }
            }
            return KxRack(name, slots)
        }

        /**
         * Save → rack: import copy [origs] (v2 saves carry p0 for every plugin); old saves ([legacy], v1) have no copy → current values double as imported values (the UI says so)
         */
        fun restore(name: String, pgms: List<KxPgm>, origs: Map<Int, IntArray>, legacy: Boolean, lib: Map<String, KxMicrocode>): KxRack {
            val r0 = fromDoc(name, KxDoc("", pgms, pgms.map { it.id }), lib)
            val r = if (origs.isEmpty()) r0 else KxRack(r0.name, r0.slots.map { sl ->
                val p0 = origs[sl.pgm]?.let { x -> IntArray(sl.params.size) { k -> x.getOrElse(k) { sl.params[k] } } } ?: sl.params.copyOf()
                KxSlot(sl.pgm, sl.guid, sl.instName, sl.def, sl.mc, sl.params, sl.mode, sl.status, sl.note, sl.conns, p0)
            })
            r.legacyOrig = legacy
            return r
        }

        fun fromJson(s: String, lib: Map<String, KxMicrocode>): KxRack? = runCatching {
            val o = JSONObject(s)
            val a = o.getJSONArray("pgms")
            val origs = HashMap<Int, IntArray>()
            val pgms = (0 until a.length()).map { k ->
                val e = a.getJSONObject(k)
                val ps = e.getJSONArray("p"); val cs = e.getJSONArray("c")
                val conns = HashMap<Int, KxSrc>()
                for (j in 0 until cs.length()) { val c = cs.getJSONArray(j); conns[c.getInt(0)] = KxSrc(c.getInt(1), c.getInt(2)) }
                e.optJSONArray("p0")?.let { p0 -> origs[e.getInt("id")] = IntArray(p0.length()) { p0.getInt(it) } }
                KxPgm(e.getInt("id"), e.getString("g"), e.optString("n"), e.getInt("f"), IntArray(ps.length()) { ps.getInt(it) }, conns)
            }
            restore(o.optString("name"), pgms, origs, o.optInt("v", 1) < 2, lib).also { it.outSel = o.optInt("out") }
        }.getOrNull()
    }

    fun slot(pgm: Int) = slots.firstOrNull { it.pgm == pgm }

    fun compile(): KxCompiled = KxCompiler.compile(slots.map { it.state() }, outSel)

    fun toJson(): String {
        val a = JSONArray()
        for (s in slots) {
            val c = JSONArray(); s.conns.forEach { (k, v) -> c.put(JSONArray().put(k).put(v.pgm).put(v.num)) }
            val ps = JSONArray(); s.params.forEach { ps.put(it) }
            val p0 = JSONArray(); s.orig.forEach { p0.put(it) }
            val flag = when (s.mode) { 1 -> 7; 2 -> 1; else -> 3 }
            a.put(JSONObject().put("id", s.pgm).put("g", s.guid).put("n", s.instName).put("f", if (s.status == SKIP) 3 else flag).put("p", ps).put("p0", p0).put("c", c))
        }
        return JSONObject().put("v", if (legacyOrig) 1 else 2).put("name", name).put("out", outSel).put("pgms", a).toString()
    }

    /** Statistics: supported / approximate / skipped */
    fun counts(): IntArray { val c = IntArray(3); slots.forEach { c[it.status]++ }; return c }
}

/** A running rack: holds the compile result and each plugin's previous state, parameter changes → engine commands */
class KxLive(val rack: KxRack) {
    val compiled: KxCompiled = rack.compile()
    private val last = rack.slots.map { it.state() }.toMutableList()

    /** Change one parameter, returns the commands to send (empty = no change) */
    fun setParam(pgm: Int, idx: Int, v: Int): IntArray {
        val si = rack.slots.indexOfFirst { it.pgm == pgm }; if (si < 0) return IntArray(0)
        val s = rack.slots[si]; if (idx !in s.params.indices) return IntArray(0)
        s.params[idx] = v
        return refresh(si)
    }
    fun setMode(pgm: Int, mode: Int): IntArray {
        val si = rack.slots.indexOfFirst { it.pgm == pgm }; if (si < 0) return IntArray(0)
        val s = rack.slots[si]; if (s.status == KxRack.SKIP) return IntArray(0)
        s.mode = mode
        return refresh(si)
    }
    /** Replace all parameters of one plugin with [v] (only changes registers / instructions that differ, through the same diff), returns the commands */
    fun setParams(pgm: Int, v: IntArray): IntArray {
        val si = rack.slots.indexOfFirst { it.pgm == pgm }; if (si < 0) return IntArray(0)
        val s = rack.slots[si]
        for (k in s.params.indices) if (k < v.size) s.params[k] = v[k]
        return refresh(si)
    }
    /** Restore imported values: [pgm] = null means the whole rack (each plugin diffed separately, joined into one command list) */
    fun restoreImported(pgm: Int? = null): IntArray = restore(pgm) { it.orig }
    /** Restore plugin defaults (plugins without a source of defaults stay untouched) */
    fun restoreDefaults(pgm: Int? = null): IntArray = restore(pgm) { it.defaults }
    private fun restore(pgm: Int?, target: (KxSlot) -> IntArray?): IntArray {
        val out = ArrayList<Int>()
        for (s in rack.slots) { if (pgm != null && s.pgm != pgm) continue; val t = target(s) ?: continue; setParams(s.pgm, t).forEach { out += it } }
        return out.toIntArray()
    }
    private fun refresh(si: Int): IntArray {
        val n = rack.slots[si].state()
        val pi = compiled.progIndex(rack.slots[si].pgm)
        val d = compiled.diff(pi, last[si], n)
        last[si] = n
        return d
    }
}
