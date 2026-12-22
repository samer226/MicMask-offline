package com.taocrypt.micmask

/**
 * Per-voice configuration (2.1.4-alpha.3 draft): the few "voice parameters" remembered separately for each voice.
 * Pure logic, no Android dependency, no tr() calls; JVM unit tests in app/src/test/.../VoiceCfgTest.kt.
 *
 * Storage (MainViewModel persists it): in the main config prefs "micmask", one key per voice, [KEY_PREFIX]+voice id = the JSON from [encode];
 * [KEY_ACTIVE] records "which voice's config the global ai_* currently holds". The global ai_* keys remain the copy read at runtime (engine / shell arguments unchanged),
 * and when switching voice the global values are first saved back to the old voice, then the new voice's config is written to the global ones.
 * Only the items listed here are stored per voice; tier, silence threshold, threads, vocoder, NPU, noise reduction, core pinning, scheduling diagnostics etc. remain global.
 */
data class VoiceTune(
    /** Pitch shift ai_semis (semitones) */
    val semis: Float = 0f,
    /** Formant ai_formant */
    val formant: Float = 0f,
    /** Formant algorithm ai_formant_algo: 0 PSOLA, 1 envelope (experimental) */
    val formantAlgo: Int = 0,
    /** Retrieval ratio ai_index */
    val index: Float = 0.3f,
    /** Unvoiced-segment protection ai_protect (0.5 = off) */
    val protect: Float = 0.33f,
    /** Loudness following ai_rms */
    val rms: Float = 0f,
    /** Output gain ai_gain (dB) */
    val gain: Float = 0f,
    /** Pitch algorithm ai_f0: "rmvpe" / "fcpe" */
    val f0: String = "rmvpe",
    /** Phase lock ai_phase_lock */
    val phaseLock: Boolean = false,
    /** Pitch-habit target average pitch ai_f0tgt (Hz) */
    val f0Tgt: Float = 165f,
) {
    /** Clamp to the valid range (imported packages / old data are not trusted) */
    fun sane(): VoiceTune = copy(
        semis = fin(semis, 0f).coerceIn(-24f, 24f), formant = fin(formant, 0f).coerceIn(-6f, 6f), formantAlgo = formantAlgo.coerceIn(0, 1),
        index = fin(index, 0.3f).coerceIn(0f, 1f), protect = fin(protect, 0.33f).coerceIn(0f, 0.5f), rms = fin(rms, 0f).coerceIn(0f, 1f),
        gain = fin(gain, 0f).coerceIn(-24f, 24f), f0 = if (f0 == "fcpe") "fcpe" else "rmvpe", f0Tgt = fin(f0Tgt, 165f).coerceIn(70f, 400f))

    /** One line for logs */
    fun logLine(): String = "pitch=${semis} formant=${formant} formant algorithm=${if (formantAlgo == 1) "envelope" else "PSOLA"} index=$index " +
        "protection=${if (protect >= 0.5f) "off" else protect.toString()} loudness follow=$rms gain=${gain}dB pitch algorithm=${if (f0 == "fcpe") "FCPE" else "RMVPE"} phase lock=$phaseLock target pitch=${f0Tgt}Hz"

    private fun fin(v: Float, d: Float) = if (v.isNaN() || v.isInfinite()) d else v
}

object VoiceCfg {
    const val KEY_PREFIX = "vcfg:"
    const val KEY_ACTIVE = "vcfg_active"
    /**
     * Master switch (2.1.4-alpha.5 draft): a boolean key in the main config prefs "micmask", default false (also off for upgrading users).
     * Off: back to the behaviour before per-voice config — all voices share the one global ai_* set; switching voice neither reads nor writes per-voice config and shows no prompt; no "configured" label;
     * export carries no config; when an imported package brings a config that this device lacks it is stored but not applied (if the device already has one, keep the local one without asking). Already stored per-voice configs are kept
     * (deleting a voice still deletes its config). On: same behaviour as alpha.3/alpha.4.
     */
    const val KEY_ENABLED = "voice_cfg_enabled"
    const val ENABLED_DEFAULT = false
    /** Factory defaults */
    val FACTORY = VoiceTune()

    fun key(voice: String) = KEY_PREFIX + voice
    /** prefs key → voice id; returns null if it is not a voice config key */
    fun voiceOfKey(k: String): String? = if (k.startsWith(KEY_PREFIX) && k.length > KEY_PREFIX.length) k.substring(KEY_PREFIX.length) else null

    // ---------------------------------------------------------------- Encoding/decoding
    fun encode(t: VoiceTune): String = buildString {
        append('{')
        append("\"v\":1,")
        append("\"semis\":").append(num(t.semis)).append(',')
        append("\"formant\":").append(num(t.formant)).append(',')
        append("\"formantAlgo\":").append(t.formantAlgo).append(',')
        append("\"index\":").append(num(t.index)).append(',')
        append("\"protect\":").append(num(t.protect)).append(',')
        append("\"rms\":").append(num(t.rms)).append(',')
        append("\"gain\":").append(num(t.gain)).append(',')
        append("\"f0\":").append(str(t.f0)).append(',')
        append("\"phaseLock\":").append(t.phaseLock).append(',')
        append("\"f0Tgt\":").append(num(t.f0Tgt))
        append('}')
    }

    /** Decode one config object (JSON text); missing fields take [base], bad data returns null */
    fun decode(s: String?, base: VoiceTune = FACTORY): VoiceTune? {
        if (s.isNullOrBlank()) return null
        val m = runCatching { Json.parse(s) }.getOrNull() as? Map<*, *> ?: return null
        return fromMap(m, base)
    }

    /** Merge: missing fields take base (for old data with only some fields / when a new version adds fields) */
    fun fromMap(m: Map<*, *>, base: VoiceTune = FACTORY): VoiceTune {
        fun f(k: String, d: Float) = (m[k] as? Number)?.toFloat() ?: d
        return VoiceTune(
            semis = f("semis", base.semis), formant = f("formant", base.formant),
            formantAlgo = (m["formantAlgo"] as? Number)?.toInt() ?: base.formantAlgo,
            index = f("index", base.index), protect = f("protect", base.protect), rms = f("rms", base.rms), gain = f("gain", base.gain),
            f0 = (m["f0"] as? String) ?: base.f0, phaseLock = (m["phaseLock"] as? Boolean) ?: base.phaseLock,
            f0Tgt = f("f0Tgt", base.f0Tgt),
        ).sane()
    }

    /** The config field in the voice export package description file (micmask-voice.json); returns null if absent or corrupt. Older export packages lack this field */
    fun configFromManifest(manifest: String): VoiceTune? {
        val m = runCatching { Json.parse(manifest) }.getOrNull() as? Map<*, *> ?: return null
        val c = m["config"] as? Map<*, *> ?: return null
        return fromMap(c)
    }

    // ---------------------------------------------------------------- Switch / reset to defaults / clear
    class Switch(
        /** All voice configs after switching */
        val store: Map<String, VoiceTune>,
        /** Values to write back to the globals and apply to the engine */
        val apply: VoiceTune,
        /** true = the target voice had its own config and it was loaded; false = the previous voice's values were kept (and saved as the target voice's config) */
        val loaded: Boolean,
    )

    /**
     * Switch from [from] (to which the current global values [cur] belong; null = none / already deleted, not saved back) to [to]:
     * first save cur back to from; if to has a config load it, otherwise copy cur and save it as to's config.
     */
    fun switch(store: Map<String, VoiceTune>, from: String?, cur: VoiceTune, to: String): Switch {
        val s = LinkedHashMap(store)
        if (from != null && from != to) s[from] = cur
        val b = s[to]
        if (from == to) { s[to] = cur; return Switch(s, cur, b != null) }
        return if (b != null) Switch(s, b, true) else { s[to] = cur; Switch(s, cur, false) }
    }

    /** Pitch shift per engine (feat/meanvc2 P3): last pitch shift with RVC voices */
    const val KEY_SEMIS_RVC = "ai_semis_rvc"
    /** Last pitch shift with voiceprint voices (MeanVC2): MeanVC2 already maps to the target's range, so 0 by default */
    const val KEY_SEMIS_MV2 = "ai_semis_mv2"
    fun semisKey(mv2: Boolean) = if (mv2) KEY_SEMIS_MV2 else KEY_SEMIS_RVC

    /** What to save and restore when switching between engines: the current value [save] goes to [saveKey], the global one becomes [restore] */
    data class SemisSwitch(val saveKey: String, val save: Float, val restore: Float)

    /**
     * Pitch shift rule for changing voices: same engine → null (nothing happens); the target voice has its own settings and they were loaded → null (they count);
     * otherwise the current value is saved under the old engine's key and the new engine's last value is restored (none yet: 0 for voiceprint and RVC). [stored] reads the prefs (null if missing).
     */
    fun semisSwitch(fromMv2: Boolean, toMv2: Boolean, targetCfgLoaded: Boolean, cur: Float, stored: (String) -> Float?): SemisSwitch? {
        if (fromMv2 == toMv2 || targetCfgLoaded) return null
        val r = stored(semisKey(toMv2))?.takeIf { !it.isNaN() && !it.isInfinite() }?.coerceIn(-24f, 24f) ?: 0f
        return SemisSwitch(semisKey(fromMv2), cur, r)
    }

    /** Current voice parameters after reset to defaults: formant + algorithm, retrieval, protection, loudness, phase lock and pitch algorithm go back to factory values; pitch and gain are untouched */
    fun reset(cur: VoiceTune): VoiceTune = FACTORY.copy(semis = cur.semis, gain = cur.gain)

    /**
     * Advanced page "Reset to defaults": the current voice [voice]'s parameters go back to factory values per [reset] and are saved back to it; other voices are untouched;
     * [clearAll] = also clear every voice's own config: after clearing, the current voice immediately re-creates its own config with the same reset values ([reset], pitch and gain untouched),
     * so the "configured" label remains only on the current voice; with no current voice ([voice] = null) everything is cleared. Returns (new config table, values to write back to the globals)
     */
    fun resetStore(store: Map<String, VoiceTune>, voice: String?, cur: VoiceTune, clearAll: Boolean): Pair<Map<String, VoiceTune>, VoiceTune> {
        val t = reset(cur)
        if (clearAll) return (if (voice != null) mapOf(voice to t) else emptyMap()) to t
        val s = LinkedHashMap(store)
        if (voice != null) s[voice] = t
        return s to t
    }

    // ---------------------------------------------------------------- Master switch (when off, per-voice configs are never read or written)
    /** Switch voice: off → null (globals untouched, config table neither read nor written, no prompt); on → same as [switch] */
    fun switchIf(enabled: Boolean, store: Map<String, VoiceTune>, from: String?, cur: VoiceTune, to: String): Switch? =
        if (enabled) switch(store, from, cur, to) else null

    /** The voice to write back to after a voice parameter changes (null = don't write): off → don't write; on → write only if the current voice already has a config */
    fun touchTarget(enabled: Boolean, active: String?, has: (String) -> Boolean): String? =
        if (enabled && active != null && has(active)) active else null

    /** Config attached on export: off → not attached */
    fun exportCfg(enabled: Boolean, cfg: VoiceTune?): VoiceTune? = if (enabled) cfg else null

    /** Whether an imported package's config is applied to the globals immediately (when the imported voice is the one in use): off → not applied, only stored */
    fun importApplies(enabled: Boolean, vid: String, active: String?): Boolean = enabled && vid == active

    /** Reset to defaults: off → only the global voice parameters go back to factory values per [reset], the config table stays as is (not cleared, not saved back); on → same as [resetStore] */
    fun resetIf(enabled: Boolean, store: Map<String, VoiceTune>, voice: String?, cur: VoiceTune, clearAll: Boolean): Pair<Map<String, VoiceTune>, VoiceTune> =
        if (enabled) resetStore(store, voice, cur, clearAll) else store to reset(cur)

    /** What to do after the master switch is turned on */
    class Enable(
        /** Config table after turning on (if the current voice has no config, one is added = the current global values) */
        val store: Map<String, VoiceTune>,
        /** Values to write back to the globals; null = globals unchanged (the current voice has no config, so the current global values prevail) */
        val apply: VoiceTune?,
        /** New vcfg_active (which voice the global values belong to); null = no current voice */
        val active: String?,
        /** true = the current voice's stored config was loaded */
        val loaded: Boolean,
    )

    /**
     * Turn on the master switch: if the current voice [voice] has a config → load it; otherwise take the current global values [cur] and store them as its config.
     * While it was off the global values belonged to no voice, so cur is not saved back to another voice here
     */
    fun enable(store: Map<String, VoiceTune>, voice: String?, cur: VoiceTune): Enable {
        if (voice == null) return Enable(store, null, null, false)
        val b = store[voice]
        return if (b != null) Enable(store, b, voice, true) else Enable(store + (voice to cur), null, voice, false)
    }

    /** Remove a voice's config when the voice is deleted */
    fun remove(store: Map<String, VoiceTune>, voice: String): Map<String, VoiceTune> = store - voice

    /** When an imported package carries a config: the device has none for that voice → store directly; it has a different one → ask the user to overwrite or keep; identical → no need to ask */
    /** KEEP = master switch off and the device already has a different config: keep the local one, no asking */
    enum class Import { SAVE, ASK, SAME, KEEP }
    fun importAction(local: VoiceTune?, incoming: VoiceTune, enabled: Boolean = true): Import = when {
        local == null -> Import.SAVE
        local == incoming.sane() -> Import.SAME
        enabled -> Import.ASK
        else -> Import.KEEP
    }

    // ---------------------------------------------------------------- Utilities
    private fun num(f: Float): String = if (f.isNaN() || f.isInfinite()) "0" else f.toString()
    private fun str(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    /** Minimal JSON parser (object → Map, array → List, number → Double, true/false/null, string); used only to read configs and the export package description file */
    internal object Json {
        fun parse(s: String): Any? { val p = P(s); p.ws(); val v = p.value(); p.ws(); require(p.i == s.length) { "trailing" }; return v }
        private class P(val s: String) {
            var i = 0
            fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
            fun value(): Any? {
                ws(); require(i < s.length) { "eof" }
                return when (s[i]) {
                    '{' -> obj(); '[' -> arr(); '"' -> string()
                    't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                    else -> number()
                }
            }
            fun lit(w: String, v: Any?): Any? { require(s.startsWith(w, i)) { "bad literal" }; i += w.length; return v }
            fun obj(): Map<String, Any?> {
                val m = LinkedHashMap<String, Any?>(); i++; ws()
                if (s[i] == '}') { i++; return m }
                while (true) {
                    ws(); require(s[i] == '"') { "key" }; val k = string(); ws(); require(s[i] == ':') { ":" }; i++
                    m[k] = value(); ws()
                    when (s[i]) { ',' -> i++; '}' -> { i++; return m }; else -> throw IllegalArgumentException("obj") }
                }
            }
            fun arr(): List<Any?> {
                val l = ArrayList<Any?>(); i++; ws()
                if (s[i] == ']') { i++; return l }
                while (true) {
                    l += value(); ws()
                    when (s[i]) { ',' -> i++; ']' -> { i++; return l }; else -> throw IllegalArgumentException("arr") }
                }
            }
            fun string(): String {
                val b = StringBuilder(); i++
                while (true) {
                    val c = s[i++]
                    when (c) {
                        '"' -> return b.toString()
                        '\\' -> when (val e = s[i++]) {
                            'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                            'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> b.append(e)
                        }
                        else -> b.append(c)
                    }
                }
            }
            fun number(): Double {
                val st = i
                while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
                require(i > st) { "value" }
                return s.substring(st, i).toDouble()
            }
        }
    }
}
