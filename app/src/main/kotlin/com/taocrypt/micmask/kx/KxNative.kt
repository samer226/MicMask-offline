package com.taocrypt.micmask.kx

/** Native FX8010 interpreter (kx/kx_engine.cpp in libmicmask_vocoder.so). When loading fails [available] = false and [KxRefEngine] takes over. */
object KxNative {
    val available: Boolean by lazy { runCatching { System.loadLibrary("micmask_vocoder"); nCreate(IntArray(0)); true }.getOrDefault(false) }
    @JvmStatic external fun nCreate(img: IntArray): Long
    @JvmStatic external fun nFree(h: Long)
    @JvmStatic external fun nProcess(h: Long, buf: FloatArray, n: Int)
    @JvmStatic external fun nPush(h: Long, cmds: IntArray): Int
    /** test13: processing with backing track (FX bus); if the old so lacks this symbol [auxOk] = false and [nProcess] is used instead */
    @JvmStatic external fun nProcessAux(h: Long, buf: FloatArray, aux: FloatArray, n: Int)
    val auxOk: Boolean by lazy { available && runCatching { nProcessAux(0L, FloatArray(1), FloatArray(1), 0); true }.getOrDefault(false) }
    @JvmStatic external fun nInstr(h: Long): Long
    @JvmStatic external fun nReg(h: Long, i: Int): Int
    /** test10: CPU of the current thread, affinity mask (bitmap of the low 64 cores, -1 = unreadable), set affinity */
    @JvmStatic external fun nCpu(): Int
    @JvmStatic external fun nGetAff(): Long
    @JvmStatic external fun nSetAff(bits: Long): Boolean
}
