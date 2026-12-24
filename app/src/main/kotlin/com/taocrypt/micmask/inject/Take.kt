package com.taocrypt.micmask.inject

/** One sentence of the plain microphone for "talk first, send later" (InjectorService.TX_TAKE). [feed] is called by the audio thread, [read] by a binder thread; reading ends the recording */
internal class Take(max: Int) {
    companion object { /** Samples per answer: one transaction carries 1 MB at most, shared with everything else under way */ const val PART = 100_000 }
    private val pcm = ShortArray(max)
    @Volatile private var open = true
    @Volatile var size = 0; private set

    fun feed(x: ShortArray, n: Int) {
        if (!open) return
        val k = minOf(n, pcm.size - size); System.arraycopy(x, 0, pcm, size, k); size += k
    }

    /** The part from sample [from] on, little endian; empty = that was all */
    fun read(from: Int): ByteArray {
        open = false
        val n = (size - from).coerceIn(0, PART)
        return java.nio.ByteBuffer.allocate(n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { if (n > 0) it.asShortBuffer().put(pcm, from, n) }.array()
    }
}
