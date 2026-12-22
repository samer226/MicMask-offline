package com.taocrypt.micmask

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/**
 * round7 N14: quick ONNX file integrity check (does not load the model). Walks the ModelProto top-level fields and one level of GraphProto fields following the protobuf wire format:
 * truncation (a field length past the end of the file), not protobuf (illegal wire type), and no graph (field 7) are all detected. Read via mmap, no Java heap use.
 * Returns a problem description; null if there is no problem.
 */
object ModelCheck {
    fun onnxProblem(f: File): String? = runCatching {
        val len = f.length()
        if (len < 1024) return "file too small ($len bytes)"
        if (len > Int.MAX_VALUE) return null   // files over 2 GB are not checked (real-time models are far smaller)
        val b = RandomAccessFile(f, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, len) }
        val n = len.toInt()
        var graph: IntArray? = null
        walk(b, 0, n) { num, wire, vs, ve -> if (num == 7 && wire == 2) graph = intArrayOf(vs, ve) }?.let { return it }
        val g = graph ?: return "no computation graph (not an ONNX model)"
        walk(b, g[0], g[1]) { _, _, _, _ -> }?.let { return "computation graph $it" }
        null
    }.getOrElse { "couldn't be read: ${it.message}" }

    private fun walk(b: java.nio.ByteBuffer, from: Int, to: Int, cb: (Int, Int, Int, Int) -> Unit): String? {
        var p = from
        fun varint(): Long? {
            var r = 0L; var sh = 0
            while (true) {
                if (p >= to || sh > 63) return null
                val x = b.get(p++).toInt() and 0xff
                r = r or ((x and 0x7f).toLong() shl sh)
                if (x < 0x80) return r
                sh += 7
            }
        }
        while (p < to) {
            val at = p
            val tag = varint() ?: return "cut off at $at"
            val num = (tag ushr 3).toInt(); val w = (tag and 7).toInt()
            if (num <= 0) return "invalid field number at $at"
            when (w) {
                0 -> { varint() ?: return "cut off at $at"; cb(num, w, p, p) }
                1 -> { if (p + 8 > to) return "cut off at $at"; cb(num, w, p, p + 8); p += 8 }
                5 -> { if (p + 4 > to) return "cut off at $at"; cb(num, w, p, p + 4); p += 4 }
                2 -> {
                    val l = varint() ?: return "cut off at $at"
                    if (l < 0 || p + l > to) return "cut off at $at (field $num has length $l, ${to - p} beyond the end of the file)"
                    cb(num, w, p, (p + l).toInt()); p += l.toInt()
                }
                else -> return "invalid wire type $w at $at (not ONNX / damaged)"
            }
        }
        return null
    }
}
