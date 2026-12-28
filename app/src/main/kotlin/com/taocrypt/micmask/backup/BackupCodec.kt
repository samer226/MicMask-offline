package com.taocrypt.micmask.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Core of packing / unpacking the config backup bundle (a local zip). Pure JVM, no Android dependency (and no org.json, which is a stub in unit tests), see BackupCodecTest.
 *
 * ## Bundle structure (formatVersion = 1)
 *
 * ```
 * manifest.json                 format version, app version, creation time, content list
 * prefs/<name>.json             one SharedPreferences file: {"key":{"t":"s|i|l|f|b|ss","v":value}},
 *                               scalar v is always stored as a string (Long / Float round-trip exactly), ss stores a string array
 * files/<root>/<relative path>   user content directories, only [ROOTS] are accepted as roots
 * ```
 *
 * ## What is and is not backed up
 * "Everything user-defined, excluding models": all keys in the three config files [PREF_FILES] except those excluded by [keepPrefKey] (keys added in new versions are backed up by default),
 * plus the files the user added/recorded in the three [ROOTS] directories. Models, weights, logs, crashes, outputs, recordings, manual cache, plugins and all kinds of caches never go into the bundle.
 *
 * On restore: fields in the manifest, prefs files and zip entries that are not recognized are ignored; entry paths get a traversal check ([safeEntry]).
 */
object BackupCodec {
    const val FORMAT = "micmask-backup"
    const val FORMAT_VERSION = 1
    const val MANIFEST = "manifest.json"

    /** SharedPreferences files that are backed up: micmask = main config (Prefs.main), live = real-time voice changing, ui = appearance / language / collapse state */
    val PREF_FILES = listOf("micmask", "live", "ui")

    /** User content directories that are backed up (files/<root>/… in the zip): sounds = sound effects / voice packs, voiceprint = voiceprint enrollment, tts_library = favorite TTS voice clips */
    val ROOTS = listOf("sounds", "voiceprint", "tts_library")

    /** Keys that are not backed up (common to all prefs files), each one is runtime state / device identity / cache / migration marker, reasons in [EXCLUDED_KEY_REASONS] */
    val EXCLUDED_KEY_REASONS: Map<String, String> = linkedMapOf(
        "_migrated" to "marks that the old settings atri_vc → micmask were moved; each phone keeps its own",
        "routeMigrated" to "marks that the routing setting was moved; each phone keeps its own",
        "cal_epoch" to "marks a change in how speed is measured; each phone keeps its own",
        "consent_v" to "version of the consent dialog; has to be confirmed again on every installation",
        "show_slots" to "state of the announcement slot",
        "slot_seen" to "announcements already seen today",
        "slot_dismiss_ids" to "announcements closed today",
        "sponsors_json" to "online cache of the sponsor list",
        "gh_stars" to "online cache of the GitHub stars",
        "upd_mirror_cache" to "cache of the update mirrors and their speed",
        "sfx_builtin_done" to "how far installing the built-in sounds got (they aren't in the backup, each phone installs them)",
        "sfx_builtin_ver" to "version of the built-in sounds (same reason)",
        "self_ok" to "result of the injection self-test, belongs to this phone and installation",
        "shell_noroute" to "remembers that shell may not route audio on this phone",
        "shizuku_compat" to "remembers that this phone has an unofficial Shizuku",
        "link_dev_id" to "ID of this phone for sending voice; two phones with the same ID would clash",
        "ts_ok" to "Tailscale plugin ready (the plugin isn't in the backup)",
        "ts_on" to "Tailscale switch (the plugin isn't in the backup; without it the switch turns itself off)",
        "float_x" to "screen position of the old floating play button, may be off-screen on another phone",
        "float_y" to "same reason",
        "lf_x" to "screen position of the floating window, may be off-screen on another phone (its side, lf_right, is backed up)",
        "lf_y" to "same reason",
        "backup_tree" to "permission for the backup folder, only valid on this phone",
        "backup_last" to "time of the last automatic backup; each phone keeps its own",
    )

    /** Key prefixes that are not backed up */
    val EXCLUDED_PREFIX_REASONS: Map<String, String> = linkedMapOf(
        "bench_" to "speed test results; they depend on phone, model and version and would mislead on another phone",
        "slot_dismiss_" to "closed announcements of old versions",
    )

    /** Whether this key of this prefs file goes into the backup / may be written back from a backup */
    fun keepPrefKey(file: String, key: String): Boolean {
        if (file !in PREF_FILES) return false
        if (key.isEmpty() || key in EXCLUDED_KEY_REASONS) return false
        return EXCLUDED_PREFIX_REASONS.keys.none { key.startsWith(it) }
    }

    /** Two halves of the settings, which can be backed up and reset separately: presets = what the user saved under a name */
    const val SETTINGS = "settings"; const val PRESETS = "presets"
    private val PRESET_PREFIXES = listOf("user_presets_", "mic_presets", "vcfg:", "contacts")
    fun partOf(key: String) = if (PRESET_PREFIXES.any { key.startsWith(it) }) PRESETS else SETTINGS

    /** Parts of the app whose settings can be reset on their own */
    enum class Section(val keys: List<String>) {
        VOICE(listOf("fx", "expr", "pitch_", "preset_level", "max_priv", "mask_redundant", "pause_shuffle", "ptt", "bleep", "app_voices", "flow", "hide_speech", "alarm_")),
        SOUND(listOf("mic_in", "mic_sim", "out_", "cable_", "rec_", "m4a_kbps", "aec", "ai_mic", "ai_dn_")),
        AI(listOf("ai_", "voice_cfg_enabled", "vcfg_active", "vp_", "gpu_")),
        SPEECH(listOf("tts", "sp_", "speak_")),
        LOOK(listOf("lf_", "grid_layout", "voice_tab", "sfx_tab")),
        ;
        /** The longest matching name decides, so "ai_mic" belongs to the microphone and not to AI */
        companion object { fun of(file: String, key: String): Section? = if (file == "ui") LOOK else
            entries.flatMap { s -> s.keys.filter { key.startsWith(it) }.map { s to it.length } }.maxByOrNull { it.second }?.first }
    }

    /** Model / weight extensions: never go into the bundle even if mistakenly placed in a user directory (voiceprint.bin is voiceprint data, not excluded by .bin) */
    val MODEL_EXT = setOf("onnx", "pth", "pt", "ckpt", "index", "alk", "safetensors", "tflite", "mnn", "so", "data", "qnn", "dlc")

    /** The app's built-in preset sound effects (SoundBoard.ORDER, sounds/效果包/<name>.pcm (效果包 = the "effect pack" folder)): installed by the target device itself at startup, not in the bundle, and not deleted on restore */
    val BUILTIN_SFX = com.taocrypt.micmask.SoundBoard.ORDER.toSet()

    /** Whether the file at relative path [rel] (separated by /) under a root belongs to user content */
    fun keepFile(root: String, rel: String): Boolean {
        if (root !in ROOTS || !safeRel(rel)) return false
        val name = rel.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in MODEL_EXT) return false
        if (name.endsWith(".tmp") || name.endsWith(".part")) return false
        if (root == "sounds" && rel.substringBefore('/') == "效果包" && rel.count { it == '/' } == 1 &&
            ext == "pcm" && name.removeSuffix(".pcm") in BUILTIN_SFX) return false
        return true
    }

    /** Whether a relative path is safe: non-empty, no absolute path / drive letter / backslash / control character, no empty segment, "." or ".." */
    fun safeRel(rel: String): Boolean {
        if (rel.isEmpty() || rel.length > 512 || rel.startsWith("/") || rel.contains('\\') || rel.contains(':')) return false
        if (rel.any { it < ' ' || it == '\u007f' }) return false
        return rel.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** Zip entry classification; unsafe or unrecognized ones return null (ignored / rejected when unpacking) */
    sealed class Entry {
        object ManifestFile : Entry()
        data class Prefs(val file: String) : Entry()
        data class Data(val root: String, val rel: String) : Entry()
    }

    /** Entry name → classification; path traversal (../, absolute path, backslash, drive letter) always gives null */
    fun safeEntry(name: String): Entry? {
        if (!safeRel(name)) return null
        if (name == MANIFEST) return Entry.ManifestFile
        if (name.startsWith("prefs/")) {
            val f = name.removePrefix("prefs/")
            if (f.contains('/') || !f.endsWith(".json")) return null
            return f.removeSuffix(".json").takeIf { it in PREF_FILES }?.let { Entry.Prefs(it) }
        }
        if (name.startsWith("files/")) {
            val r = name.removePrefix("files/")
            val root = r.substringBefore('/', "")
            val rel = r.substringAfter('/', "")
            if (root !in ROOTS || rel.isEmpty()) return null
            return Entry.Data(root, rel)
        }
        return null
    }

    // ---------------------------------------------------------------- data structures

    class FileItem(val root: String, val rel: String, val file: File)

    class RootInfo(val files: Int, val bytes: Long)

    class Manifest(
        val formatVersion: Int,
        val appVersionName: String,
        val appVersionCode: Long,
        val createdAtMs: Long,
        val createdAt: String,
        /** prefs file name → key count */
        val prefs: Map<String, Int>,
        /** root directory → file count / byte count; a root that appears here is overwritten as a whole on restore (even with 0 files) */
        val roots: Map<String, RootInfo>,
        /** summary counts: userPresets / repos / voiceAliases … */
        val counts: Map<String, Int>,
        /** which halves of the settings are in it; only those are replaced on restore */
        val parts: Set<String> = setOf(SETTINGS, PRESETS),
    )

    /** Pack: prefs are first filtered by [keepPrefKey], files by [keepFile]. Returns the manifest written */
    fun pack(
        out: OutputStream,
        appVersionName: String,
        appVersionCode: Long,
        createdAtMs: Long,
        createdAt: String,
        prefs: Map<String, Map<String, Any?>>,
        files: List<FileItem>,
        rootsScanned: Collection<String> = ROOTS,
        parts: Set<String> = setOf(SETTINGS, PRESETS),
    ): Manifest {
        val kept = if (parts.isEmpty()) emptyMap() else PREF_FILES.filter { it in prefs }.associateWith { f -> filterPrefs(f, prefs.getValue(f)).filterKeys { partOf(it) in parts } }
        val items = files.filter { it.root in rootsScanned && it.file.isFile && keepFile(it.root, it.rel) }
        val roots = linkedMapOf<String, RootInfo>()
        for (r in ROOTS) if (r in rootsScanned) {
            val l = items.filter { it.root == r }
            roots[r] = RootInfo(l.size, l.sumOf { it.file.length() })
        }
        val m = Manifest(FORMAT_VERSION, appVersionName, appVersionCode, createdAtMs, createdAt,
            kept.mapValues { it.value.size }, roots, summaryCounts(kept), parts)
        ZipOutputStream(out.buffered()).use { z ->
            z.putNextEntry(ZipEntry(MANIFEST)); z.write(manifestJson(m).toByteArray()); z.closeEntry()
            for ((f, map) in kept) {
                z.putNextEntry(ZipEntry("prefs/$f.json")); z.write(prefsJson(map).toByteArray()); z.closeEntry()
            }
            for (it in items) {
                z.putNextEntry(ZipEntry("files/${it.root}/${it.rel}"))
                it.file.inputStream().use { i -> i.copyTo(z) }
                z.closeEntry()
            }
        }
        return m
    }

    fun filterPrefs(file: String, all: Map<String, Any?>): Map<String, Any> {
        val o = sortedMapOf<String, Any>()
        for ((k, v) in all) if (v != null && keepPrefKey(file, k) && typeOf(v) != null) o[k] = v
        return o
    }

    private fun typeOf(v: Any): String? = when (v) {
        is String -> "s"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Boolean -> "b"
        is Set<*> -> if (v.all { it is String }) "ss" else null
        else -> null
    }

    /** Summary counts (shown to the user when confirming a restore) */
    fun summaryCounts(prefs: Map<String, Map<String, Any>>): Map<String, Int> {
        val main = prefs["micmask"].orEmpty()
        val live = prefs["live"].orEmpty()
        fun arrLen(s: Any?): Int = (s as? String)?.let { runCatching { (MiniJson.parse(it) as? List<*>)?.size }.getOrNull() } ?: 0
        val presets = main.filterKeys { it.startsWith("user_presets_") }.values.sumOf { arrLen(it) }
        val repos = (main["repos"]?.let { arrLen(it) }) ?: 0
        val aliases = (main.keys + live.keys).count { it.startsWith("alias_") }
        return linkedMapOf("userPresets" to presets, "repos" to repos, "voiceAliases" to aliases)
    }

    // ---------------------------------------------------------------- unpacking

    class Limits(val maxEntries: Int = 20_000, val maxEntryBytes: Long = 1L shl 30, val maxTotalBytes: Long = 4L shl 30, val maxSmallBytes: Int = 8 shl 20)

    class Unpacked(
        val manifest: Manifest,
        /** prefs file → filtered key-values (types restored) */
        val prefs: Map<String, Map<String, Any>>,
        /** files already extracted to staging/<root>/…, root → list of relative paths */
        val files: Map<String, List<String>>,
        /** number of ignored entries (unrecognized / unsafe / filtered out) */
        val ignored: Int,
        val staging: File,
    )

    class BadBackup(msg: String) : Exception(msg)

    /**
     * Unpack into [staging] (the caller supplies an empty directory). A missing manifest / bad format throws [BadBackup];
     * an entry with path traversal rejects the whole bundle outright (a tampered bundle is not trustworthy).
     */
    fun unpack(input: InputStream, staging: File, limits: Limits = Limits()): Unpacked {
        staging.mkdirs()
        val base = staging.canonicalFile
        var manifestText: String? = null
        val prefsText = HashMap<String, String>()
        val files = linkedMapOf<String, MutableList<String>>()
        var ignored = 0; var count = 0; var total = 0L
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++count > limits.maxEntries) throw BadBackup("too many entries")
                if (e.isDirectory) { z.closeEntry(); continue }
                val name = e.name
                val kind = safeEntry(name)
                if (kind == null) {
                    if (name.split('/', '\\').any { it == ".." } || name.startsWith("/") || name.startsWith("\\") || Regex("^[A-Za-z]:").containsMatchIn(name))
                        throw BadBackup("unsafe entry: $name")
                    ignored++; z.closeEntry(); continue
                }
                when (kind) {
                    is Entry.ManifestFile -> manifestText = String(readSmall(z, limits.maxSmallBytes), Charsets.UTF_8)
                    is Entry.Prefs -> prefsText[kind.file] = String(readSmall(z, limits.maxSmallBytes), Charsets.UTF_8)
                    is Entry.Data -> {
                        if (!keepFile(kind.root, kind.rel)) { ignored++; z.closeEntry(); continue }
                        val dst = File(base, "${kind.root}/${kind.rel}").canonicalFile
                        if (!dst.path.startsWith(base.path + File.separator)) throw BadBackup("unsafe entry: $name")
                        dst.parentFile?.mkdirs()
                        var n = 0L
                        dst.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val k = z.read(buf); if (k < 0) break
                                n += k; total += k
                                if (n > limits.maxEntryBytes || total > limits.maxTotalBytes) throw BadBackup("too large")
                                o.write(buf, 0, k)
                            }
                        }
                        files.getOrPut(kind.root) { mutableListOf() } += kind.rel
                    }
                }
                z.closeEntry()
            }
        }
        val m = parseManifest(manifestText ?: throw BadBackup("no manifest"))
        val prefs = linkedMapOf<String, Map<String, Any>>()
        for (f in PREF_FILES) prefsText[f]?.let { t -> prefs[f] = parsePrefs(f, t) }
        return Unpacked(m, prefs, files, ignored, staging)
    }

    private fun readSmall(i: InputStream, max: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val k = i.read(buf); if (k < 0) break
            o.write(buf, 0, k)
            if (o.size() > max) throw BadBackup("entry too large")
        }
        return o.toByteArray()
    }

    // ---------------------------------------------------------------- JSON

    fun prefsJson(map: Map<String, Any>): String {
        val o = linkedMapOf<String, Any?>()
        for ((k, v) in map) {
            val t = typeOf(v) ?: continue
            o[k] = linkedMapOf("t" to t, "v" to if (v is Set<*>) v.map { it as String }.sorted() else v.toString())
        }
        return MiniJson.write(o)
    }

    /** Read back prefs; keys with unrecognized type / unparsable value are ignored (no crash), then filtered by [keepPrefKey] */
    fun parsePrefs(file: String, text: String): Map<String, Any> {
        val root = MiniJson.parse(text) as? Map<*, *> ?: throw BadBackup("bad prefs $file")
        val o = linkedMapOf<String, Any>()
        for ((k0, e0) in root) {
            val k = k0 as? String ?: continue
            if (!keepPrefKey(file, k)) continue
            val e = e0 as? Map<*, *> ?: continue
            val v = e["v"]
            val value: Any? = when (e["t"]) {
                "s" -> v as? String
                "i" -> (v as? String)?.toIntOrNull()
                "l" -> (v as? String)?.toLongOrNull()
                "f" -> (v as? String)?.toFloatOrNull()
                "b" -> (v as? String)?.toBooleanStrictOrNull()
                "ss" -> (v as? List<*>)?.takeIf { l -> l.all { it is String } }?.map { it as String }?.toSet()
                else -> null
            }
            if (value != null) o[k] = value
        }
        return o
    }

    fun manifestJson(m: Manifest): String = MiniJson.write(linkedMapOf(
        "format" to FORMAT,
        "formatVersion" to m.formatVersion,
        "appVersionName" to m.appVersionName,
        "appVersionCode" to m.appVersionCode,
        "createdAt" to m.createdAt,
        "createdAtMs" to m.createdAtMs,
        "prefs" to m.prefs,
        "roots" to m.roots.mapValues { linkedMapOf("files" to it.value.files, "bytes" to it.value.bytes) },
        "counts" to m.counts,
        "parts" to m.parts.sorted(),
        "excludes" to listOf("models", "voice/model weights", "logs", "crash", "output", "recordings", "clips", "manual", "plugins", "caches"),
    ))

    fun parseManifest(text: String): Manifest {
        val o = runCatching { MiniJson.parse(text) }.getOrNull() as? Map<*, *> ?: throw BadBackup("bad manifest")
        if (o["format"] != FORMAT) throw BadBackup("not a MicMask backup")
        val fv = (o["formatVersion"] as? Number)?.toInt() ?: throw BadBackup("bad manifest")
        fun num(k: String) = (o[k] as? Number)?.toLong() ?: 0L
        val prefs = (o["prefs"] as? Map<*, *>).orEmpty().mapNotNull { (k, v) -> (k as? String)?.let { kk -> (v as? Number)?.let { kk to it.toInt() } } }.toMap()
        val roots = (o["roots"] as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
            val r = k as? String ?: return@mapNotNull null
            if (r !in ROOTS) return@mapNotNull null
            val m = v as? Map<*, *> ?: return@mapNotNull null
            r to RootInfo((m["files"] as? Number)?.toInt() ?: 0, (m["bytes"] as? Number)?.toLong() ?: 0L)
        }.toMap()
        val counts = (o["counts"] as? Map<*, *>).orEmpty().mapNotNull { (k, v) -> (k as? String)?.let { kk -> (v as? Number)?.let { kk to it.toInt() } } }.toMap()
        return Manifest(fv, o["appVersionName"] as? String ?: "?", num("appVersionCode"), num("createdAtMs"), o["createdAt"] as? String ?: "", prefs, roots, counts,
            (o["parts"] as? List<*>)?.filterIsInstance<String>()?.toSet() ?: setOf(SETTINGS, PRESETS))
    }
}

/** A JSON reader/writer that is just good enough (object / array / string / number / boolean / null), for the backup bundle; no org.json dependency, runs in unit tests */
object MiniJson {
    fun write(v: Any?): String = StringBuilder().also { w(it, v) }.toString()

    private fun w(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> str(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long -> sb.append(v)
            is Number -> { val d = v.toDouble(); if (d.isNaN() || d.isInfinite()) str(sb, v.toString()) else sb.append(v) }
            is Map<*, *> -> { sb.append('{'); var first = true
                for ((k, x) in v) { if (!first) sb.append(','); first = false; str(sb, k.toString()); sb.append(':'); w(sb, x) }
                sb.append('}') }
            is Iterable<*> -> { sb.append('['); var first = true
                for (x in v) { if (!first) sb.append(','); first = false; w(sb, x) }
                sb.append(']') }
            else -> str(sb, v.toString())
        }
    }

    private fun str(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when (c) {
            '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t")
            else -> if (c < ' ' || c == '\u2028' || c == '\u2029') sb.append("\\u%04x".format(c.code)) else sb.append(c)
        }
        sb.append('"')
    }

    fun parse(s: String): Any? {
        val p = P(s); p.ws(); val v = p.value(0); p.ws()
        if (p.i != s.length) throw IllegalArgumentException("trailing data at ${p.i}")
        return v
    }

    private class P(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun err(): Nothing = throw IllegalArgumentException("bad json at $i")
        fun value(depth: Int): Any? {
            if (depth > 64) err()
            if (i >= s.length) err()
            return when (s[i]) {
                '{' -> { i++; val m = linkedMapOf<String, Any?>(); ws()
                    if (i < s.length && s[i] == '}') { i++; return m }
                    while (true) { ws(); if (i >= s.length || s[i] != '"') err(); val k = string(); ws()
                        if (i >= s.length || s[i] != ':') err(); i++; ws(); m[k] = value(depth + 1); ws()
                        if (i >= s.length) err(); if (s[i] == ',') { i++; continue }; if (s[i] == '}') { i++; return m }; err() } }
                '[' -> { i++; val l = ArrayList<Any?>(); ws()
                    if (i < s.length && s[i] == ']') { i++; return l }
                    while (true) { ws(); l += value(depth + 1); ws()
                        if (i >= s.length) err(); if (s[i] == ',') { i++; continue }; if (s[i] == ']') { i++; return l }; err() } }
                '"' -> string()
                't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                else -> number()
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) err(); i += w.length; return v }
        fun number(): Number {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(st, i); if (t.isEmpty()) err()
            return if (t.any { it in ".eE" }) t.toDouble() else t.toLongOrNull() ?: t.toDouble()
        }
        fun string(): String {
            i++; val sb = StringBuilder()
            while (true) {
                if (i >= s.length) err()
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> { if (i >= s.length) err(); when (val e = s[i++]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                        'u' -> { if (i + 4 > s.length) err(); sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> sb.append(e) } }
                    else -> sb.append(c)
                }
            }
        }
    }
}
