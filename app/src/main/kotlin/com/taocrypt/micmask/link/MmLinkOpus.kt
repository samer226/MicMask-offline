package com.taocrypt.micmask.link

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import io.github.jaredmdobson.concentus.OpusSignal

/*
 * Opus codec for MicMask Link (Concentus 1.0.2: pure-Java port of libopus, BSD-3-Clause, shared by phone and PC).
 * 48 kHz mono, 10 ms per frame (480 samples), VOIP mode, in-band FEC on, DTX off (packets are sent during silence too, so the receiver detects a dropped stream more simply).
 */
class MmOpusEncoder(bitrate: Int = DEFAULT_BITRATE, complexity: Int = 5) {
    private val enc = OpusEncoder(MmLink.SR, 1, OpusApplication.OPUS_APPLICATION_VOIP).apply {
        setBitrate(bitrate)
        setComplexity(complexity)
        setUseInbandFEC(true)
        setPacketLossPercent(10)
        setUseDTX(false)
        setSignalType(OpusSignal.OPUS_SIGNAL_VOICE)
    }
    private val out = ByteArray(1500)

    /** Encode one frame (must be exactly 480 samples) → Opus packet */
    fun encode(pcm: ShortArray, off: Int = 0): ByteArray {
        val n = enc.encode(pcm, off, MmLink.FRAME, out, 0, out.size)
        return out.copyOf(n)
    }

    companion object { const val DEFAULT_BITRATE = 48_000 }
}

class MmOpusDecoder {
    private val dec = OpusDecoder(MmLink.SR, 1)
    var plcFrames = 0L; private set
    var fecFrames = 0L; private set

    fun decode(pkt: ByteArray): ShortArray {
        val o = ShortArray(MmLink.FRAME)
        val n = dec.decode(pkt, 0, pkt.size, o, 0, MmLink.FRAME, false)
        return if (n == MmLink.FRAME) o else o.copyOf(n.coerceAtLeast(0))
    }

    /**
     * [lost] frames lost, next packet is [next]: the last frame is recovered with the in-band FEC in next, earlier ones are filled by PLC; at most [maxConceal] frames are filled (beyond that the jitter buffer treats it as a dropped stream).
     */
    fun conceal(lost: Int, next: ByteArray?, maxConceal: Int = 5): List<ShortArray> {
        val k = lost.coerceAtMost(maxConceal)
        val r = ArrayList<ShortArray>(k)
        for (i in 0 until k) {
            val o = ShortArray(MmLink.FRAME)
            val useFec = i == k - 1 && next != null
            runCatching {
                if (useFec) { dec.decode(next, 0, next.size, o, 0, MmLink.FRAME, true); fecFrames++ }
                else { dec.decode(null, 0, 0, o, 0, MmLink.FRAME, false); plcFrames++ }
            }
            r.add(o)
        }
        return r
    }
}
