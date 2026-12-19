package com.taocrypt.micmask

import android.content.Context
import java.io.File

/**
 * "Frequently used voice" favorites library -- keeps at most [MAX] entries, evicting by **LFU (least frequently used)**.
 *
 * ## Why
 *
 * One on-device synthesis takes tens of seconds (AR autoregression + SoVITS vocoder all run on the phone),
 * while the same utterance is often needed repeatedly (e.g. sending the same sentence several times in QQ).
 * Re-synthesizing every time is pure waste, so the most recent synthesis results are kept and can be replayed with one tap.
 *
 * ## Eviction policy
 *
 * Each record carries a usage count [Entry.count], **+1 on preview or when set as pending-to-send**
 * (see [touch]). Once [MAX] entries are full, each new entry evicts one:
 * the smallest count goes first; on equal counts the **least recently used** goes first (LFU + LRU as tie-breaker).
 *
 * ## On-disk format
 *
 * `<external private directory>/tts_library/index.tsv`, one entry per line, Tab-separated:
 *
 * ```
 * file name \t count \t last used (ms) \t emotion \t text
 * ```
 *
 * The audio itself is a wav copy in the same directory as the index. If the index is corrupt / loses lines, it is rebuilt from "file exists" as a fallback,
 * so one bad write does not make the whole favorites list vanish.
 */
object TtsLibrary {

    /** Maximum number of entries kept (user requirement: 10) */
    const val MAX = 10

    private const val INDEX = "index.tsv"

    /** TTS output is fixed at 32 kHz mono 16 bit -- the duration can be derived directly from the file length, no need to read the header */
    private const val SR = 32000
    private const val BYTES_PER_SAMPLE = 2
    private const val WAV_HEADER = 44

    class Entry(
        val file: File,
        val count: Int,
        val lastUsed: Long,
        val emotion: String,
        val text: String,
    ) {
        /** Duration (seconds), computed directly from the wav file length, to avoid reading every file just to list them */
        val seconds: Float
            get() {
                val n = (file.length() - WAV_HEADER).coerceAtLeast(0L)
                return n.toFloat() / (SR * BYTES_PER_SAMPLE)
            }

        /** Short text shown in the list */
        val preview: String
            get() = text.replace('\n', ' ').trim().let {
                if (it.length <= 14) it else it.take(14) + "…"
            }
    }

    fun dir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "tts_library").also { it.mkdirs() }

    private fun indexFile(ctx: Context): File = File(dir(ctx), INDEX)

    /** Read the favorites list, sorted "most used -> most recently used" */
    fun list(ctx: Context): List<Entry> {
        val rows = readIndex(ctx)
        // Entries whose files were deleted externally are dropped directly, and the index is cleaned up at the same time
        val alive = rows.filter { it.file.exists() && it.file.length() > WAV_HEADER }
        if (alive.size != rows.size) writeIndex(ctx, alive)
        return alive.sortedWith(
            compareByDescending<Entry> { it.count }.thenByDescending { it.lastUsed }
        )
    }

    /**
     * Add a new synthesis result to the library.
     *
     * @param src    the wav the synthesis wrote to disk
     * @param text   the text of this synthesis (shown in the list)
     * @param emo    emotion code (joy/sad/angry/calm)
     */
    fun add(ctx: Context, src: File, text: String, emo: String) {
        if (!src.exists()) return
        val dst = File(dir(ctx), src.name)
        runCatching { if (!dst.exists() || dst.length() != src.length()) src.copyTo(dst, overwrite = true) }
            .onFailure { L.w("TtsLibrary copy failed: ${it.message}"); return }

        val rows = list(ctx).filter { it.file.name != dst.name }.toMutableList()
        rows.add(Entry(dst, 0, System.currentTimeMillis(), emo, text))
        val kept = evict(rows)
        writeIndex(ctx, kept)
        L.i("TtsLibrary added ${dst.name} (${text.length} chars), now ${kept.size}/$MAX entries")
    }

    /** Record one use: count +1 and refresh the last-used time. The UI calls it on preview / when set as pending-to-send. */
    fun touch(ctx: Context, e: Entry) {
        val rows = list(ctx).map {
            if (it.file.name == e.file.name)
                Entry(it.file, it.count + 1, System.currentTimeMillis(), it.emotion, it.text)
            else it
        }
        writeIndex(ctx, rows)
        L.i("TtsLibrary use count ${e.file.name} ${e.count} -> ${e.count + 1}")
    }

    fun remove(ctx: Context, e: Entry) {
        runCatching { e.file.delete() }
        writeIndex(ctx, list(ctx).filter { it.file.name != e.file.name })
        L.i("TtsLibrary delete ${e.file.name}")
    }

    /** Evict by LFU when over the limit: smaller count goes first, on equal counts the least recently used goes first */
    private fun evict(rows: MutableList<Entry>): List<Entry> {
        while (rows.size > MAX) {
            val victim = rows.minWithOrNull(
                compareBy<Entry> { it.count }.thenBy { it.lastUsed }
            ) ?: break
            L.i("TtsLibrary LFU evicted ${victim.file.name} (count=${victim.count})")
            runCatching { victim.file.delete() }
            rows.remove(victim)
        }
        return rows
    }

    // ------------------------------------------------------------ index read/write

    private fun readIndex(ctx: Context): List<Entry> {
        val f = indexFile(ctx)
        if (!f.exists()) return emptyList()
        val d = dir(ctx)
        return runCatching {
            f.readLines().mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val p = line.split('\t')
                if (p.size < 4) return@mapNotNull null
                Entry(
                    file = File(d, p[0]),
                    count = p[1].toIntOrNull() ?: 0,
                    lastUsed = p[2].toLongOrNull() ?: 0L,
                    emotion = p[3],
                    text = if (p.size >= 5) p.subList(4, p.size).joinToString("\t") else "",
                )
            }
        }.onFailure { L.w("TtsLibrary index read failed: ${it.message}") }.getOrDefault(emptyList())
    }

    private fun writeIndex(ctx: Context, rows: List<Entry>) {
        runCatching {
            // Tab / newline in the text would break the TSV structure, so squash them into spaces before writing to disk
            val body = rows.joinToString("\n") {
                "${it.file.name}\t${it.count}\t${it.lastUsed}\t${it.emotion}\t" +
                    it.text.replace('\t', ' ').replace('\n', ' ')
            }
            indexFile(ctx).writeText(body)
        }.onFailure { L.w("TtsLibrary index write failed: ${it.message}") }
    }
}
