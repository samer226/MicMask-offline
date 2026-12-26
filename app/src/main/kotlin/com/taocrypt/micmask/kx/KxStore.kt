package com.taocrypt.micmask.kx

import android.content.Context
import java.io.File

/**
 * Saving and switching of multiple "kX Rack" sets: one JSON per set ([KxRack.toJson]) in filesDir/kx/racks/, the file name is a sequence number, the display name is in the JSON.
 * The selected set and the main switch are stored in Prefs (kx_cur / kx_on). Used only off the audio thread.
 */
class KxStore(private val ctx: Context) {
    class Entry(val id: String, val name: String, val counts: IntArray, val changed: Boolean = false)
    /** A plugin's row in the kX card; [pgm] plugin id, [hasDefaults] has a source of plugin defaults, [imported] / [atDefault] whether it currently equals the imported / default values */
    class Item(val name: String, val status: Int, val note: String, val tail: Int = KxUi.TAIL_NONE,
               val pgm: Int = -1, val hasDefaults: Boolean = false, val imported: Boolean = true, val atDefault: Boolean = false, val hasParams: Boolean = false)

    private val dir = File(ctx.filesDir, "kx/racks")
    private val prefs = com.taocrypt.micmask.Prefs.main(ctx)

    val lib: Map<String, KxMicrocode> by lazy { KxMicrocodeLib.load { ctx.assets.open("kxfx/microcode.txt") } }

    var on: Boolean
        get() = prefs.getBoolean("kx_on", false)
        set(v) { prefs.edit().putBoolean("kx_on", v).apply() }
    var current: String
        get() = prefs.getString("kx_cur", "").orEmpty()
        set(v) { prefs.edit().putString("kx_cur", v).apply() }

    fun list(): List<Entry> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedBy { it.name }.mapNotNull { f ->
        val r = runCatching { KxRack.fromJson(f.readText(), lib) }.getOrNull() ?: return@mapNotNull null
        Entry(f.name.removeSuffix(".json"), r.name, r.counts(), r.slots.any { !it.isImported() })
    }

    fun load(id: String): KxRack? = if (id.isEmpty()) null else runCatching { KxRack.fromJson(File(dir, "$id.json").readText(), lib) }.getOrNull()

    /** Import a .kx: parse, build the rack, save as a new set and make it current. Returns the new id; throws if the file is not a kX settings file */
    fun import(bytes: ByteArray, displayName: String): String {
        val doc = KxFile.parse(bytes)
        require(doc.pgms.isNotEmpty()) { "no plugins" }
        val name = displayName.substringAfterLast('/').removeSuffix(".kx").removeSuffix(".KX").take(48).ifBlank { "kX" }
        val rack = KxRack.fromDoc(name, doc, lib)
        rack.compile()   // do not save what fails to compile
        dir.mkdirs()
        val next = ((dir.listFiles()?.mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }?.maxOrNull() ?: 0) + 1).toString().padStart(4, '0')
        File(dir, "$next.json").writeText(rack.toJson())
        current = next
        return next
    }

    /** test12: import a .kxrack (the saved JSON) exported by [exportFiles]: saved as a new set and made current only if it parses and compiles; append (2), (3)… for the same name */
    fun importJson(bytes: ByteArray, displayName: String): String {
        require(bytes.size <= KxFile.MAX_BYTES * 4) { "too large" }
        val rack = KxRack.fromJson(String(bytes, Charsets.UTF_8), lib) ?: throw IllegalArgumentException("bad rack json")
        require(rack.slots.isNotEmpty()) { "no plugins" }
        rack.compile()
        val base = rack.name.ifBlank { displayName.substringAfterLast('/').substringBeforeLast('.').take(48).ifBlank { "kX" } }
        rack.name = uniqueName(base)
        dir.mkdirs()
        val next = nextId()
        File(dir, "$next.json").writeText(rack.toJson())
        current = next
        return next
    }
    private fun nextId() = ((dir.listFiles()?.mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }?.maxOrNull() ?: 0) + 1).toString().padStart(4, '0')
    fun uniqueName(base: String): String = com.taocrypt.micmask.ListArrange.uniqueName(base.take(48), list().map { it.name }.toSet())
    /** Export: copy each set to <out>/<name>.kxrack (illegal characters removed from the file name, numbered if duplicated) */
    fun exportFiles(ids: List<String>, out: File): List<File> {
        out.deleteRecursively(); out.mkdirs()
        val names = list().associate { it.id to it.name }
        val used = HashSet<String>()
        return ids.mapNotNull { id ->
            val src = File(dir, "$id.json").takeIf { it.isFile } ?: return@mapNotNull null
            val base = (names[id] ?: id).replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_', '.').take(48).ifEmpty { id }
            var n = base; var k = 2; while (!used.add(n.lowercase())) n = "$base ($k)".also { k++ }
            File(out, "$n$RACK_EXT").also { src.copyTo(it, true) }
        }
    }

    /** Raw JSON of a saved rack (presets match it by structure signature) */
    fun rackJson(id: String): String? = File(dir, "$id.json").takeIf { it.isFile && id.isNotEmpty() && !id.contains('/') }?.readText()

    /** test13: duplicate a set (parameters, bypass, import copy carried over as is), add '(copy)' to the name, deduplicated; the current rack is unchanged. Returns the new id */
    fun copy(rack: KxRack, name: String): String {
        val r = KxRack.fromJson(rack.toJson(), lib) ?: throw IllegalStateException("copy")
        r.name = uniqueName(name)
        dir.mkdirs()
        val next = nextId()
        File(dir, "$next.json").writeText(r.toJson())
        return next
    }
    fun save(id: String, rack: KxRack) { dir.mkdirs(); File(dir, "$id.json").writeText(rack.toJson()) }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
        if (current == id) current = list().firstOrNull()?.id.orEmpty()
    }

    fun items(rack: KxRack): List<Item> = rack.slots.map { Item(it.name, it.status, it.note, KxUi.tailKind(it), it.pgm, it.defaults != null, it.isImported(), it.isDefault(), it.params.isNotEmpty() && it.status != KxRack.SKIP) }

    companion object {
        const val RACK_EXT = ".kxrack"
        /** Whether the file content looks like saved rack JSON (.kxrack): starts with { and has "pgms" */
        fun looksLikeRackJson(b: ByteArray): Boolean {
            var i = 0; while (i < b.size && (b[i] == ' '.code.toByte() || b[i] == '\n'.code.toByte() || b[i] == '\r'.code.toByte() || b[i] == '\t'.code.toByte() || b[i] == 0xEF.toByte() || b[i] == 0xBB.toByte() || b[i] == 0xBF.toByte())) i++
            if (i >= b.size || b[i] != '{'.code.toByte()) return false
            return String(b, i, minOf(b.size - i, 4096), Charsets.UTF_8).contains("\"pgms\"")
        }
        /** Rack signature: the Image is resent only when the content changes */
        fun sig(img: IntArray): Int = img.contentHashCode().let { if (it == 0) 1 else it }
    }
}
