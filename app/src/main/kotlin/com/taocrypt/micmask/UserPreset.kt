package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ExprSel
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-saved voice / scene presets. mode: 1=Basic Voice 2=Virtual Sound Card. [gain] dB and [expr] (ExprSel.encode) are basic mode only;
 * null = saved by an older version: applying it leaves the current volume gain and emotion layers alone.
 */
data class UserPreset(val name: String, val mode: Int, val semis: Float, val fx: List<Float>, val gain: Float? = null, val expr: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("v", 1).put("name", name).put("mode", mode).put("semis", semis.toDouble())
        .put("fx", JSONArray(fx.map { it.toDouble() })).putOpt("gain", gain?.toDouble()).putOpt("expr", expr)

    /** Same sound, whatever the name */
    fun sounds(o: UserPreset) = mode == o.mode && semis == o.semis && fx == o.fx && (gain == null || o.gain == null || gain == o.gain) &&
        (expr == null || o.expr == null || expr == o.expr)

    /** Share code: MICMASK-PRESET:<base64(json)>, can be pasted straight into a chat */
    fun toShareCode(): String = PREFIX + android.util.Base64.encodeToString(toJson().toString().toByteArray(), android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE)

    companion object {
        const val PREFIX = "MICMASK-PRESET:"
        fun fromJson(o: JSONObject): UserPreset {
            val a = o.getJSONArray("fx")
            // Older versions have fewer values: missing ones get defaults, extras are dropped, everything is clamped (untrusted input)
            val fx = com.taocrypt.micmask.inject.FxChain.pad(FloatArray(a.length()) { a.optDouble(it, Double.NaN).toFloat() }).toList()
            return UserPreset(o.getString("name").take(24), o.optInt("mode", 2).coerceIn(1, 2), o.optDouble("semis", 0.0).toFloat().coerceIn(-24f, 24f), fx,
                o.optDouble("gain", Double.NaN).takeIf { it.isFinite() }?.toFloat()?.coerceIn(GAIN_MIN, GAIN_MAX),
                o.optString("expr").ifEmpty { null }?.let { ExprSel.decode(it).encode() })
        }
        fun fromShareCode(text: String): UserPreset? = runCatching {
            val i = text.indexOf(PREFIX); if (i < 0) return null
            val b64 = text.substring(i + PREFIX.length).trim().takeWhile { !it.isWhitespace() }
            fromJson(JSONObject(String(android.util.Base64.decode(b64, android.util.Base64.URL_SAFE))))
        }.getOrNull()
    }
}
