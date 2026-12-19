package com.taocrypt.micmask

import com.taocrypt.micmask.inject.MicIn
import com.taocrypt.micmask.inject.MicSim
import org.json.JSONArray
import org.json.JSONObject

/** Both microphone pages under one name */
data class MicPreset(val name: String, val input: MicIn, val sim: MicSim) {
    companion object {
        fun encode(l: List<MicPreset>): String = JSONArray(l.map { JSONObject().put("n", it.name).put("in", it.input.toArray().joinToString(",")).put("sim", it.sim.toArray().joinToString(",")) }).toString()
        /** Damaged entries are dropped, their values clamped: presets also come out of backup files */
        fun decode(s: String?): List<MicPreset> = runCatching {
            val a = JSONArray(s.orEmpty().ifEmpty { "[]" })
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> o.optString("n").take(40).ifEmpty { null }?.let { MicPreset(it, MicIn.of(o.optString("in")), MicSim.of(o.optString("sim"))) } } }
        }.getOrDefault(emptyList())
    }
}
