package com.taocrypt.micmask.inject

/**
 * Encoding / decoding of the target uid list in TX_LIVE_START / TX_ARM (round5; pure logic, JVM unit test TargetWireTest with a fake Parcel).
 *
 * Bug of 12-13: the injection side read only 16 uids with `n = readInt().coerceIn(0, 16)`; if the app sent 17 or more, the extra uids were read as
 * semis / source / external / primeMs / rvcHere, and the AI voice turned into the basic one. Now the injection side reads all n uids (and keeps the first [MAX]),
 * and the app cuts the list to [MAX] before sending and says so. Both ends are in the same APK (a different build id restarts the injection process), so a new app never meets an old injection process.
 */
object TargetWire {
    /** Most target uids taken over at once (including the clones ticked per user; clones that the injection side adds by package don't pass through here) */
    const val MAX = 64
    /** Limit of uids read by an old injection process (before round5) */
    const val OLD_MAX = 16

    /** The smallest read/write surface of a Parcel (Parcel adapter on a phone, ByteBuffer in unit tests) */
    interface Wire {
        fun writeInt(v: Int)
        fun writeFloat(v: Float)
        fun readInt(): Int
        fun readFloat(): Float
        /** bytes left to read */
        fun avail(): Int
    }

    /** App side: cuts to [max]; returns (what is sent, how many were dropped) */
    fun clamp(uids: IntArray, max: Int = MAX): Pair<IntArray, Int> =
        if (uids.size <= max) uids to 0 else uids.copyOf(max) to (uids.size - max)

    fun writeUids(w: Wire, uids: IntArray) { w.writeInt(uids.size); uids.forEach { w.writeInt(it) } }

    /**
     * Injection side: reads all n uids and keeps the first [max]; if n makes no sense (negative / more than the bytes left) it reads only what is there.
     * Returns (uids kept, number received).
     */
    fun readUids(r: Wire, max: Int = MAX): Pair<IntArray, Int> {
        val n = r.readInt()
        val total = n.coerceIn(0, maxOf(0, r.avail() / 4))
        val keep = IntArray(minOf(total, max))
        for (i in 0 until total) { val u = r.readInt(); if (i < keep.size) keep[i] = u }
        return keep to n
    }

    /** Head of TX_LIVE_START (the fields between the uids and the advanced parameters, tune) */
    data class LiveHead(val uids: IntArray, val semis: Float, val source: Int, val external: Boolean, val primeMs: Int, val rvcHere: Boolean, val uidsSent: Int = uids.size)

    fun writeLiveHead(w: Wire, h: LiveHead) {
        writeUids(w, h.uids)
        w.writeFloat(h.semis); w.writeInt(h.source); w.writeInt(if (h.external) 1 else 0); w.writeInt(h.primeMs); w.writeInt(if (h.rvcHere) 1 else 0)
    }

    /** Read the same way as before on the injection side: external / primeMs / rvcHere are appended fields, false / 100 / false if they can't be read */
    fun readLiveHead(r: Wire, max: Int = MAX): LiveHead {
        val (uids, n) = readUids(r, max)
        val semis = r.readFloat()
        val src = r.readInt()
        val ext = r.avail() >= 4 && r.readInt() == 1
        val prime = if (r.avail() >= 4) r.readInt() else 100
        val rvc = r.avail() >= 4 && r.readInt() == 1
        return LiveHead(uids, semis, src, ext, prime, rvc, n)
    }
}
