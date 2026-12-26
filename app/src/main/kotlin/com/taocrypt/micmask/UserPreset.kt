package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ExprSel
import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.skin.SkinDoc
import com.taocrypt.micmask.skin.SkinJson
import com.taocrypt.micmask.UserPreset.Companion.BIG

/**
 * User-saved voice / scene presets, format in docs/preset-spec.md. mode: 1=Basic Voice 2=Virtual Sound Card. [gain] dB and [expr] (ExprSel.encode) are basic mode only;
 * null = saved by an older version: applying it leaves the current volume gain and emotion layers alone.
 * [card] (sound card only): backup values of the module switches, all JamesDSP settings with the Liveprog script, kX rack, mixer; null = saved before 3.0, applying it switches those off ([CardExtra.DEFAULT]).
 * Pure Kotlin ([SkinJson] parses, Jc writes, java.util Base64), so JVM tests can run it.
 */
data class UserPreset(val name: String, val mode: Int, val semis: Float, val fx: List<Float>, val gain: Float? = null, val expr: String? = null, val card: CardExtra? = null) {
    /** "fx" = the values the original app knows, in its order, so that presets work in both apps; "own" = all of ours */
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>("v" to 2, "name" to name, "mode" to mode, "semis" to semis.toDouble(),
        "fx" to FxChain.toOriginal(fx).map { it.toDouble() }, "own" to fx.map { it.toDouble() }).also { m ->
        gain?.let { m["gain"] = it.toDouble() }; expr?.let { m["expr"] = it }; card?.let { m["card"] = it.toMap() } }
    fun toJson(): String = Jc.str(toMap())

    /** Same sound, whatever the name */
    fun sounds(o: UserPreset) = mode == o.mode && semis == o.semis && fx == o.fx && (gain == null || o.gain == null || gain == o.gain) &&
        (expr == null || o.expr == null || expr == o.expr) && (card == null || o.card == null || card.sounds(o.card))

    /**
     * Share code: MICMASK-PRESET:<base64url(json)>, can be pasted straight into a chat. It has no external files: the Liveprog script is left out, of the kX rack only the
     * structure signature and the parameters stay (the receiver's own rack of the same structure is used; without one the module is switched off and the app says so).
     */
    fun toShareCode(): String = PREFIX + java.util.Base64.getUrlEncoder().encodeToString(copy(card = card?.forText()).toJson().toByteArray())

    companion object {
        const val PREFIX = "MICMASK-PRESET:"
        const val VERSION = 2
        /** Upper limit of a preset's JSON (characters): a Liveprog script of up to 1 MB is inside jdsp, a rack can take several hundred KB */
        const val BIG = 6 shl 20

        fun fromJson(s: String): UserPreset = fromMap(com.taocrypt.micmask.skin.J.obj(SkinJson.parse(s, 16, BIG)) ?: throw IllegalArgumentException("not an object"))
        fun fromMap(o: Map<String, Any?>): UserPreset {
            fun nums(k: String) = (o[k] as? List<*>)?.map { (it as? Number)?.toFloat() ?: Float.NaN }
            val a = nums("fx") ?: throw IllegalArgumentException("no fx")
            // Without "own" the values are the original app's (it has 48 since 3.0) or ours from before 3.0. Missing ones get defaults, extras are dropped, everything is clamped (untrusted input)
            val fx = FxChain.pad(nums("own") ?: if ((o["v"] as? Number)?.toInt() == 2 || a.size == 48) FxChain.fromOriginal(a) else a).toList()
            val name = (o["name"] as? String ?: throw IllegalArgumentException("no name")).take(24)
            val mode = ((o["mode"] as? Number)?.toInt() ?: 2).coerceIn(1, 2)
            val semis = ((o["semis"] as? Number)?.toFloat() ?: 0f).coerceIn(-24f, 24f)
            val gain = (o["gain"] as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(GAIN_MIN, GAIN_MAX)
            val expr = (o["expr"] as? String)?.ifEmpty { null }?.let { ExprSel.decode(it).encode() }
            val card = if (mode == 2) com.taocrypt.micmask.skin.J.obj(o["card"])?.let { CardExtra.fromMap(it) } else null
            return UserPreset(name, mode, semis, fx, gain, expr, card)
        }
        /** Preset list stored in Prefs (JSON array; mixed v1 / v2 is readable, broken items are skipped) */
        fun listFromJson(s: String?): List<UserPreset> = runCatching { (SkinJson.parse(s ?: "[]", 16, BIG) as? List<*>).orEmpty().mapNotNull { e -> com.taocrypt.micmask.skin.J.obj(e)?.let { runCatching { fromMap(it) }.getOrNull() } } }.getOrDefault(emptyList())
        fun listToJson(l: List<UserPreset>): String = Jc.str(l.map { it.toMap() })

        fun fromShareCode(text: String): UserPreset? = runCatching {
            val i = text.indexOf(PREFIX); if (i < 0) return null
            val b64 = text.substring(i + PREFIX.length).trim().takeWhile { !it.isWhitespace() }
            // v1 uses android Base64 URL_SAFE (with = padding), java's URL decoder accepts both
            fromJson(String(java.util.Base64.getUrlDecoder().decode(b64.trimEnd('=').let { it + "=".repeat((4 - it.length % 4) % 4) }), Charsets.UTF_8))
        }.getOrNull()
    }
}

/**
 * Extra state of a v2 sound card preset.
 * - [modBak]: parameters recorded when a module card is turned off (Prefs fxmod_<first parameter index>, comma separated). The module on / off itself is decided by fx (off = parameters neutral); this ensures that turning the module on after apply returns the preset's values.
 * - [jdsp]: the full JamesDSP settings (JdspCfg.toJson, keys on / rv / … / lo / ln / lp); lp = Liveprog script text.
 * - [kxOn] / [kx]: kX master switch and current rack reference.
 * - [mix] (test13): mixer channel / bus faders, mutes, backing alignment trim (ConsoleMix.P_*); old presets lack it → null, the mixer stays unchanged on apply. Backing source and files are not part of presets.
 * - [files]: referenced external files (kX rack .kxrack, Liveprog script), put into files/ when packing .mvscp; the text code keeps only name and sha256.
 */
data class CardExtra(
    val modBak: Map<String, String> = emptyMap(),
    val jdsp: String? = null,
    val kxOn: Boolean = false,
    val kx: KxRef? = null,
    val files: List<ExtFile> = emptyList(),
    val mix: List<Float>? = null,
) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>("modBak" to LinkedHashMap(modBak), "jdsp" to jdsp?.let { SkinJson.parse(it, 8, BIG) },
        "kxOn" to kxOn, "kx" to kx?.toMap(), "files" to files.map { it.toMap() }).also { m -> mix?.let { m["mix"] = it.map { v -> v.toDouble() } } }

    /** For the text code: drop the Liveprog text (keep only the name, sha256 is in files) */
    fun forText(): CardExtra = copy(jdsp = jdsp?.let { stripLive(it) })

    /** Same settings. The parameters of the kX rack aren't compared (they are saved with the rack), the echo isn't part of a preset ([com.taocrypt.micmask.inject.ConsoleMix.keepEcho]) */
    fun sounds(o: CardExtra) = kxOn == o.kxOn && (jdsp == o.jdsp || com.taocrypt.micmask.inject.JdspCfg.fromJson(jdsp) == com.taocrypt.micmask.inject.JdspCfg.fromJson(o.jdsp)) &&
        (mix == null || o.mix == null || com.taocrypt.micmask.inject.ConsoleMix.keepEcho(mix.toFloatArray(), o.mix.toFloatArray()).contentEquals(o.mix.toFloatArray()))

    /** Referenced external files (whether the pack switch is shown depends on it being non-empty) */
    val hasExternal get() = files.isNotEmpty()

    companion object {
        val DEFAULT = CardExtra()
        const val KIND_KX = "kx"
        const val KIND_LIVE = "liveprog"
        fun fromMap(o: Map<String, Any?>): CardExtra = CardExtra(
            (com.taocrypt.micmask.skin.J.obj(o["modBak"]) ?: emptyMap()).mapNotNull { (k, v) -> if (k.startsWith("fxmod_") && v is String && v.length < 2048) k to v else null }.toMap(),
            (o["jdsp"] as? Map<*, *>)?.let { Jc.str(it) } ?: (o["jdsp"] as? String),
            o["kxOn"] == true,
            com.taocrypt.micmask.skin.J.obj(o["kx"])?.let { KxRef.fromMap(it) },
            (o["files"] as? List<*>).orEmpty().mapNotNull { com.taocrypt.micmask.skin.J.obj(it)?.let { m -> ExtFile.fromMap(m) } },
            (o["mix"] as? List<*>)?.let { l -> mixFrom(l) },
        )
        /** Mixer parameters: padded / truncated to ConsoleMix.N, non-numeric items take defaults, values clamped to the valid range */
        fun mixFrom(l: List<*>): List<Float> {
            val d = com.taocrypt.micmask.inject.ConsoleMix.defaults()
            return d.indices.map { i -> ((l.getOrNull(i) as? Number)?.toFloat()?.takeIf { !it.isNaN() } ?: d[i]).coerceIn(-1000f, 1000f) }
        }
        /** jdsp JSON without lp (script text) */
        fun stripLive(j: String): String = runCatching {
            val m = SkinDoc.mutable(SkinJson.parse(j, 8, BIG)) as MutableMap<String, Any?>; m["lp"] = ""; Jc.str(m)
        }.getOrDefault(j)
        /** Change Liveprog in the jdsp JSON: [on] switch, [text] body (null = unchanged), [name] name (null = unchanged) */
        fun patchLive(j: String, on: Boolean, text: String?, name: String?): String = runCatching {
            @Suppress("UNCHECKED_CAST") val m = SkinDoc.mutable(SkinJson.parse(j, 8, BIG)) as MutableMap<String, Any?>
            m["lo"] = on; if (text != null) m["lp"] = text; if (name != null) m["ln"] = name; Jc.str(m)
        }.getOrDefault(j)
        fun liveOn(j: String?): Boolean = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(j ?: return false, 8, BIG))?.get("lo") == true }.getOrDefault(false)
        fun liveText(j: String?): String = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(j ?: return "", 8, BIG))?.get("lp") as? String }.getOrNull().orEmpty()
        fun liveName(j: String?): String = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(j ?: return "", 8, BIG))?.get("ln") as? String }.getOrNull().orEmpty()
    }
}

/**
 * kX rack reference: [name] display name, [sig] structure signature (plugin id / guid / wiring, without parameters, see [rackSig]), [file] path of the matching external file (under files/),
 * [state] parameters and run mode of each plugin (0 run / 1 bypass / 2 mute), [pins] pinned to home (KxPins.format format).
 */
data class KxRef(val name: String, val sig: String, val file: String, val state: List<KxSlotState>, val pins: String) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf("name" to name, "sig" to sig, "file" to file,
        "state" to state.map { linkedMapOf<String, Any?>("id" to it.pgm, "p" to it.params.toList(), "m" to it.mode) }, "pins" to pins)
    companion object {
        fun fromMap(o: Map<String, Any?>): KxRef = KxRef((o["name"] as? String).orEmpty().take(48), (o["sig"] as? String).orEmpty().take(80), (o["file"] as? String).orEmpty().take(200),
            (o["state"] as? List<*>).orEmpty().take(512).mapNotNull { e -> com.taocrypt.micmask.skin.J.obj(e)?.let { m ->
                val id = (m["id"] as? Number)?.toInt() ?: return@let null
                KxSlotState(id, (m["p"] as? List<*>).orEmpty().take(256).map { (it as? Number)?.toInt() ?: 0 }.toIntArray(), ((m["m"] as? Number)?.toInt() ?: 0).coerceIn(0, 2))
            } }, (o["pins"] as? String).orEmpty().take(512))
        /**
         * Rack structure signature: id / g / n / c of each plugin in the saved rack JSON (KxRack.toJson) joined, first 16 bytes (hex) of its sha256.
         * Parameters (p / p0) and bypass (f) do not count, so the same imported .kx with changed parameters is still the same rack.
         */
        fun rackSig(rackJson: String): String {
            val o = com.taocrypt.micmask.skin.J.obj(SkinJson.parse(rackJson, 16, BIG)) ?: throw IllegalArgumentException("bad rack")
            val sb = StringBuilder()
            for (e in (o["pgms"] as? List<*>).orEmpty()) { val m = com.taocrypt.micmask.skin.J.obj(e) ?: continue
                sb.append(m["id"]).append('|').append(m["g"]).append('|').append(m["n"]).append('|').append(Jc.str(m["c"])).append(';') }
            return PresetMkx.sha256(sb.toString().toByteArray()).take(32)
        }
        /** Read each plugin's parameters and mode from the rack JSON (f: 7 = bypass 1, 1 = mute 2, other = run 0; same as KxRack.toJson) */
        fun stateOf(rackJson: String): List<KxSlotState> = (com.taocrypt.micmask.skin.J.obj(SkinJson.parse(rackJson, 16, BIG))?.get("pgms") as? List<*>).orEmpty().mapNotNull { e ->
            val m = com.taocrypt.micmask.skin.J.obj(e) ?: return@mapNotNull null
            val id = (m["id"] as? Number)?.toInt() ?: return@mapNotNull null
            val f = (m["f"] as? Number)?.toInt() ?: 3
            KxSlotState(id, (m["p"] as? List<*>).orEmpty().map { (it as? Number)?.toInt() ?: 0 }.toIntArray(), when (f) { 7 -> 1; 1 -> 2; else -> 0 })
        }
    }
}

class KxSlotState(val pgm: Int, val params: IntArray, val mode: Int) {
    override fun equals(other: Any?) = other is KxSlotState && other.pgm == pgm && other.mode == mode && other.params.contentEquals(params)
    override fun hashCode() = pgm * 31 + params.contentHashCode() * 7 + mode
}

/** External file: [kind] kx / liveprog, [path] path in the package (relative path under files/), [name] original file name, [sha256] lowercase hex, [size] byte count */
data class ExtFile(val kind: String, val path: String, val name: String, val sha256: String, val size: Long) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf("kind" to kind, "path" to path, "name" to name, "sha256" to sha256, "size" to size)
    companion object {
        fun fromMap(o: Map<String, Any?>): ExtFile? {
            val kind = o["kind"] as? String ?: return null
            if (kind != CardExtra.KIND_KX && kind != CardExtra.KIND_LIVE) return null
            val path = o["path"] as? String ?: return null
            val sha = (o["sha256"] as? String)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
            return ExtFile(kind, path.take(200), (o["name"] as? String).orEmpty().take(120), sha, (o["size"] as? Number)?.toLong() ?: 0L)
        }
    }
}

/** Compact JSON output (no indentation; integers without decimal point; keys in insertion order) */
internal object Jc {
    fun str(v: Any?): String = StringBuilder().also { w(v, it) }.toString()
    private fun w(v: Any?, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Number -> { val d = v.toDouble(); if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) sb.append(d.toLong()) else sb.append(if (d.toFloat().toDouble() == d) d.toFloat().toString() else d.toString()) }
            is String -> { sb.append('"'); for (c in v) when { c == '"' -> sb.append("\\\""); c == '\\' -> sb.append("\\\\"); c == '\n' -> sb.append("\\n"); c == '\r' -> sb.append("\\r"); c == '\t' -> sb.append("\\t"); c < ' ' -> sb.append("\\u%04x".format(c.code)); else -> sb.append(c) }; sb.append('"') }
            is Map<*, *> -> { sb.append('{'); var f = true; for ((k, x) in v) { if (!f) sb.append(','); f = false; w(k.toString(), sb); sb.append(':'); w(x, sb) }; sb.append('}') }
            is List<*> -> { sb.append('['); v.forEachIndexed { i, x -> if (i > 0) sb.append(','); w(x, sb) }; sb.append(']') }
            is IntArray -> w(v.toList(), sb)
            else -> w(v.toString(), sb)
        }
    }
}
