package com.taocrypt.micmask.kx

import android.content.SharedPreferences

/**
 * test10: the 'pinned parameters' of the four knobs in the compact state (home). One set stored per rack (Prefs km_pin_<rack id>),
 * format "pgm:idx|pgm:idx||" (4 slots, empty = not pinned, that position is filled automatically by [KxUi.mainParams]).
 * Long press a parameter in the floating window's expanded page / sound card page → "Pin to home"; long press a home knob → replace / unpin.
 */
object KxPins {
    const val N = 4
    private fun key(rack: String) = "km_pin_$rack"

    /** Parse: the length is always [N], null element = not pinned */
    fun parse(s: String?): Array<Pair<Int, Int>?> {
        val out = arrayOfNulls<Pair<Int, Int>>(N)
        s.orEmpty().split('|').take(N).forEachIndexed { i, t ->
            val a = t.split(':'); val pg = a.getOrNull(0)?.toIntOrNull(); val ix = a.getOrNull(1)?.toIntOrNull()
            if (pg != null && ix != null && ix >= 0) out[i] = pg to ix
        }
        return out
    }
    fun format(p: Array<Pair<Int, Int>?>): String = (0 until N).joinToString("|") { i -> p.getOrNull(i)?.let { "${it.first}:${it.second}" } ?: "" }

    fun get(sp: SharedPreferences, rack: String): Array<Pair<Int, Int>?> = parse(sp.getString(key(rack), null))
    fun put(sp: SharedPreferences, rack: String, p: Array<Pair<Int, Int>?>) { sp.edit().putString(key(rack), format(p)).apply() }

    /** Slot a parameter is pinned to (-1 = not pinned) */
    fun indexOf(p: Array<Pair<Int, Int>?>, pgm: Int, idx: Int) = p.indexOfFirst { it != null && it.first == pgm && it.second == idx }
    /** First empty slot (-1 = full) */
    fun firstFree(p: Array<Pair<Int, Int>?>) = p.indexOfFirst { it == null }

    /** Whether a parameter can be pinned (except switches, reserved items, empty ranges — same criteria as parameter selection in mainParams, but raw units are not excluded) */
    fun pinnable(s: KxSlot, idx: Int): Boolean {
        val p = s.paramDefs.getOrNull(idx) ?: return false
        return s.status != KxRack.SKIP && p.max > p.min && p.name != "保留"
    }

    /**
     * Parameters actually shown in the 4 home slots: pinned ones (still present and pinnable) take their own slot, the other slots are filled in mainParams order with parameters not taken by a pin.
     * Returned length ≤ [N], null element = no parameter to show in this slot.
     */
    fun resolve(rack: KxRack, pins: Array<Pair<Int, Int>?>): List<KxUi.Ref?> {
        val out = arrayOfNulls<KxUi.Ref>(N)
        val used = HashSet<String>()
        for (i in 0 until N) {
            val p = pins.getOrNull(i) ?: continue
            val s = rack.slot(p.first) ?: continue
            if (!pinnable(s, p.second)) continue
            out[i] = KxUi.Ref(s, p.second); used += "${p.first}:${p.second}"
        }
        val auto = KxUi.mainParams(rack, N * 2).filter { "${it.slot.pgm}:${it.idx}" !in used }.iterator()
        for (i in 0 until N) if (out[i] == null && auto.hasNext()) out[i] = auto.next()
        return out.toList()
    }
}
