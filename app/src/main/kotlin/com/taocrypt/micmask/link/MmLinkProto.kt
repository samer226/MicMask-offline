package com.taocrypt.micmask.link

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException

/*
 * MicMask Link v1 wire format (pure Kotlin, no Android dependency; shared by phone and desktop, spec in docs/link-protocol.md).
 *
 * TCP (default 47310): each frame = u16 BE length (including the type byte, ≤ 65535) | u8 type | payload
 *   Before handshake (plaintext): HELLO(0x01) → HELLO(0x01) → PAKE(0x02, A→B) → PAKE(0x02, B→A) → CONFIRM(0x03, A→B) → CONFIRM(0x03, B→A)
 *   After handshake: SEALED(0x10) = u64 BE counter | AES-GCM(inner message); inner = u8 message type | payload (CAPS/PING/PONG/STATS/BYE/AUDIO/UDP_OK)
 *   At any time: ERROR(0x7F) = u8 error code | UTF-8 description (plaintext, sent only when the handshake fails)
 * UDP (same port number as TCP): datagram = plaintext header (AAD) | AES-GCM(payload)‖tag
 *   header = "MA"(2) | ver(1) | type(1) | connId(4) | packet number pn(4, increments per direction, used as nonce)
 *   Audio (type 1) appends after the header: seq(4) | ts(4, sender 48 kHz sample count) | codec(1) | flags(1) | sample count(2), encrypted payload = encoded audio
 *   Probe (type 2) / probe reply (type 3): encrypted payload = u64 send time in milliseconds
 */
object MmLink {
    const val VERSION = 1
    const val MIN_VERSION = 1
    const val DEFAULT_PORT = 47310
    const val MDNS_TYPE = "_micmask._tcp"
    val MAGIC = "MMLK".toByteArray(Charsets.US_ASCII)
    const val SR = 48000
    const val FRAME = 480            // 10 ms
    const val MAX_FRAME = 65535

    // TCP frame types
    const val T_HELLO = 0x01
    const val T_PAKE = 0x02
    const val T_CONFIRM = 0x03
    const val T_SEALED = 0x10
    /** Unencrypted mode (round 6): plaintext audio over TCP = the inner M_AUDIO as is (not in SEALED, doesn't use the control counter). Appears only when both sides declared [CAP_PLAIN] */
    const val T_PLAIN_AUDIO = 0x11
    const val T_ERROR = 0x7F

    // Inner message types
    const val M_CAPS = 0x20
    const val M_PING = 0x21
    const val M_PONG = 0x22
    const val M_STATS = 0x23
    const val M_BYE = 0x24
    const val M_AUDIO = 0x25         // audio over TCP (USB/adb reverse or when UDP doesn't work)
    const val M_UDP_OK = 0x26
    const val M_VC = 0x27            // inference node status (round 5): u8 state | u16 CPU% | u16 temperature×10+1000 | u16 inference time ms | u16 node-side buffer ms | str8 voice
    const val M_VC_MARK = 0x28       // inference node latency timestamps (round 6): see [MmVcMark]
    const val M_VC_VP = 0x29         // requester's voiceprint gate parameters (round 6): see [MmVcVp]

    // Error codes
    const val E_VERSION = 1
    const val E_BAD_CODE = 2
    const val E_BUSY = 3
    const val E_PROTOCOL = 4

    // codec
    const val CODEC_PCM16 = 0
    const val CODEC_OPUS = 1

    // Capability bits
    const val CAP_SEND = 1           // this end sends audio
    const val CAP_RECV = 2           // this end wants to receive audio
    const val CAP_OPUS = 4           // supports Opus
    const val CAP_PCM = 8            // supports PCM16
    /**
     * The preferCodec in this end's CAPS is also the "receive preference", asking the sender to choose the codec accordingly (always set by new versions since 2.1.1-alpha.13).
     * Old versions don't recognize this bit (unknown bits are ignored) and send by the sender's own preference as before, so the wire format and interoperability are unchanged.
     */
    const val CAP_PREF_RX = 16
    /**
     * Inference node (round 5, a strong device voice-changes for a weak one): this end has "Voice change for peer" on and the peer declared [CAP_VC_REQ]; it runs RVC inference on the original sound the peer sends,
     * the result is returned in the same session (this end's intent also carries CAP_SEND), and a [M_VC] status (load / temperature / inference time) is sent every 2 s.
     */
    const val CAP_VC_NODE = 32
    /**
     * Ask the peer to voice-change on this end's behalf: what this end sends is the original sound, and the peer is asked to return the voice-changed result in the same session (this end's intent also carries CAP_RECV).
     * When the peer hasn't declared [CAP_VC_NODE] (old version, or "Voice change for peer" is off), this end doesn't send audio, so the original sound isn't injected by the peer as ordinary Link audio.
     * Old versions ignore unknown capability bits and message types (true since v1), so the wire format and interoperability are unchanged.
     */
    const val CAP_VC_REQ = 64
    /**
     * Unencrypted (round 6): this end allows this session's audio to go in plaintext (the user turned on "Unencrypted in tunnel" and this connection really goes through a VPN / tailnet tunnel).
     * When both sides declare it, audio switches to [U_AUDIO_PLAIN] / [T_PLAIN_AUDIO]; the handshake (pairing code authentication) and control messages stay encrypted. If either side doesn't declare it → encrypted as before.
     */
    const val CAP_PLAIN = 128
    /** Ask the peer to return a monitor stream (round 6, monitor): this end is sending audio and has no voice-changed result to listen to locally, so it asks the receiver to return what it actually received / processed at a low bitrate */
    const val CAP_MON_REQ = 256
    /** This end supports returning a monitor stream (on receiving the peer's [CAP_MON_REQ], returns it as [AF_MON] frames) */
    const val CAP_MON = 512

    /** Audio frame flags: monitor stream (independent seq, ts = sample position at the original sender), not injected / not played out loud, serves only as the sender's monitor */
    const val AF_MON = 1
    /** Monitor stream Opus bitrate (low bitrate, only for oneself to hear) */
    const val MON_BITRATE = 24000

    // UDP
    val UDP_MAGIC = byteArrayOf('M'.code.toByte(), 'A'.code.toByte())
    const val U_AUDIO = 1
    const val U_PROBE = 2
    const val U_PROBE_ACK = 3
    /** Plaintext audio datagram (round 6, only when both sides declared CAP_PLAIN): header same as U_AUDIO, payload = encoded audio as is, no GCM tag */
    const val U_AUDIO_PLAIN = 4
    const val UDP_HDR = 12
    const val UDP_AUDIO_HDR = 24
    const val TAG = 16
    /**
     * Maximum total UDP datagram length (including plaintext header, encrypted payload and GCM tag), leaving margin for tunnel MTU: Tailscale 1280, EasyTier/ZeroTier about 1380–2800,
     * IPv6 + UDP headers 48 bytes → 1200 + 48 ≤ 1280. v1 frames already fit (PCM 10 ms = 1000 bytes, Opus about 55–150 bytes); when exceeded this frame goes over TCP instead.
     */
    const val MAX_UDP_DATAGRAM = 1200
    /** If no UDP probe reply arrives this long after the client handshake, conclude "UDP isn't working for now": log a hint and slow the probing (audio has been going over TCP from the start, uninterrupted) */
    const val UDP_FALLBACK_MS = 1500L
    /** Once UDP is up, if no probe reply (client) / probe (server) arrives for this long, switch audio back to TCP, and switch back to UDP once replies resume */
    const val UDP_DEAD_MS = 3500L
}

class MmLinkException(val code: Int, msg: String) : IOException(msg)

/** Simple big-endian writer */
class BOut {
    private val o = ByteArrayOutputStream()
    fun u8(v: Int) = apply { o.write(v and 0xff) }
    fun u16(v: Int) = apply { o.write((v ushr 8) and 0xff); o.write(v and 0xff) }
    fun u32(v: Int) = apply { for (i in 3 downTo 0) o.write((v ushr (8 * i)) and 0xff) }
    fun u64(v: Long) = apply { for (i in 7 downTo 0) o.write(((v ushr (8 * i)) and 0xff).toInt()) }
    fun f32(v: Float) = u32(java.lang.Float.floatToIntBits(v))
    fun raw(b: ByteArray, off: Int = 0, len: Int = b.size) = apply { o.write(b, off, len) }
    fun bytes8(b: ByteArray) = apply { require(b.size <= 255); u8(b.size); raw(b) }
    fun str8(s: String) = bytes8(s.toByteArray(Charsets.UTF_8).let { if (it.size > 255) it.copyOf(255) else it })
    fun toBytes(): ByteArray = o.toByteArray()
}

/** Simple big-endian reader; throws MmLinkException(E_PROTOCOL) when out of bounds */
class BIn(private val b: ByteArray, var p: Int = 0, private val end: Int = b.size) {
    private fun need(n: Int) { if (p + n > end) throw MmLinkException(MmLink.E_PROTOCOL, "消息截断") }
    fun left() = end - p
    fun u8(): Int { need(1); return b[p++].toInt() and 0xff }
    fun u16(): Int { need(2); return ((b[p++].toInt() and 0xff) shl 8) or (b[p++].toInt() and 0xff) }
    fun u32(): Int { need(4); var v = 0; repeat(4) { v = (v shl 8) or (b[p++].toInt() and 0xff) }; return v }
    fun u64(): Long { need(8); var v = 0L; repeat(8) { v = (v shl 8) or (b[p++].toLong() and 0xff) }; return v }
    fun f32(): Float = java.lang.Float.intBitsToFloat(u32())
    fun raw(n: Int): ByteArray { need(n); val r = b.copyOfRange(p, p + n); p += n; return r }
    fun bytes8(): ByteArray = raw(u8())
    fun str8(): String = String(bytes8(), Charsets.UTF_8)
    fun rest(): ByteArray = raw(left())
}

/** HELLO: each side sends one. connId is filled only by the server (the client sends 0) */
data class MmHello(
    val minVer: Int, val maxVer: Int,
    val deviceId: ByteArray,      // 16 bytes, randomly generated and saved when installed on this device
    val name: String,             // device name (for display)
    val platform: String,         // android / windows
    val nonce: ByteArray,         // 16 random bytes, goes into the HKDF salt
    val connId: Int = 0,
    val needCode: Boolean = true, // server: whether a pairing code is needed this time (always true in v1)
) {
    fun encode(): ByteArray = BOut().raw(MmLink.MAGIC).u8(minVer).u8(maxVer).raw(deviceId).str8(name).str8(platform).raw(nonce).u32(connId).u8(if (needCode) 1 else 0).toBytes()
    companion object {
        fun decode(b: ByteArray): MmHello {
            val i = BIn(b)
            if (!i.raw(4).contentEquals(MmLink.MAGIC)) throw MmLinkException(MmLink.E_PROTOCOL, "对方不是 MicMask Link 协议")
            val mn = i.u8(); val mx = i.u8()
            return MmHello(mn, mx, i.raw(16), i.str8(), i.str8(), i.raw(16), i.u32(), i.u8() != 0)
        }
        /** Version negotiation: take the highest version both sides support; -1 if there is no overlap */
        fun negotiate(a: MmHello, b: MmHello): Int { val v = minOf(a.maxVer, b.maxVer); return if (v >= maxOf(a.minVer, b.minVer)) v else -1 }
    }
}

/** CAPS: each side sends one after the handshake, declaring capabilities and this session's intent */
data class MmCaps(val flags: Int, val preferCodec: Int, val opusBitrate: Int, val frameSamples: Int = MmLink.FRAME) {
    val sends get() = flags and MmLink.CAP_SEND != 0
    val wantsRecv get() = flags and MmLink.CAP_RECV != 0
    val opus get() = flags and MmLink.CAP_OPUS != 0
    /** The peer declared that preferCodec is also its receive preference (always set by new versions) */
    val prefRx get() = flags and MmLink.CAP_PREF_RX != 0
    /** The peer has "Voice change for peer" on (inference node) */
    val vcNode get() = flags and MmLink.CAP_VC_NODE != 0
    /** The peer asks this end to voice-change on its behalf */
    val vcReq get() = flags and MmLink.CAP_VC_REQ != 0
    fun encode(): ByteArray = BOut().u8(MmLink.M_CAPS).u32(flags).u8(preferCodec).u32(opusBitrate).u16(frameSamples).toBytes()
    companion object {
        fun decode(i: BIn) = MmCaps(i.u32(), i.u8(), i.u32(), i.u16())
        /**
         * The codec the sender actually uses (both sides must support PCM; Opus needs both sides to support it):
         *  - [followReceiver] = true (default, "receiver preference first") and the receiver declared CAP_PREF_RX → use the receiver's preferCodec;
         *  - otherwise (the sender chose "fixed codec", or the receiver is an old version without this bit) → use the sender's own preferCodec (the original v1 rule).
         */
        fun pickCodec(sender: MmCaps, receiver: MmCaps, followReceiver: Boolean = true): Int {
            if (!(sender.opus && receiver.opus)) return MmLink.CODEC_PCM16
            val want = if (followReceiver && receiver.prefRx) receiver.preferCodec else sender.preferCodec
            return if (want == MmLink.CODEC_OPUS) MmLink.CODEC_OPUS else MmLink.CODEC_PCM16
        }
    }
}

data class MmStats(val rttMs: Int, val jitterMs: Float, val loss: Float, val bufMs: Int, val latencyMs: Int) {
    fun encode(): ByteArray = BOut().u8(MmLink.M_STATS).u16(rttMs.coerceIn(0, 65535)).f32(jitterMs).f32(loss).u16(bufMs.coerceIn(0, 65535)).u16(latencyMs.coerceIn(0, 65535)).toBytes()
    companion object { fun decode(i: BIn) = MmStats(i.u16(), i.f32(), i.f32(), i.u16(), i.u16()) }
}

/**
 * Inference node status (round 5, [MmLink.M_VC], node → requester, about once every 2 s):
 * [state] see [MmVcStat.OFF] etc.; [cpuPct] node process CPU usage (one core = 100, can exceed 100); [tempDeci] battery temperature ×10 (°C, unknown = −1000 or below);
 * [inferMs] time of the most recent inference block (feature + synthesis, inside the node); [bufMs] node return buffer water level; [voice] current voice (model) name.
 */
data class MmVcStat(val state: Int, val cpuPct: Int, val tempDeci: Int, val inferMs: Int, val bufMs: Int, val voice: String, val thermal: Int = -1) {
    fun encode(): ByteArray = BOut().u8(MmLink.M_VC).u8(state).u16(cpuPct.coerceIn(0, 65535)).u16((tempDeci + 1000).coerceIn(0, 65535)).u16(inferMs.coerceIn(0, 65535))
        .u16(bufMs.coerceIn(0, 65535)).str8(voice).u8((thermal + 1).coerceIn(0, 255)).toBytes()
    val tempC: Float? get() = if (tempDeci <= -1000) null else tempDeci / 10f
    companion object {
        const val OFF = 0; const val LOADING = 1; const val RUNNING = 2; const val FAILED = 3; const val BUSY = 4
        fun decode(i: BIn): MmVcStat {
            val st = i.u8(); val cpu = i.u16(); val t = i.u16() - 1000; val inf = i.u16(); val buf = i.u16(); val v = i.str8()
            val th = if (i.left() > 0) i.u8() - 1 else -1
            return MmVcStat(st, cpu, t, inf, buf, v, th)
        }
    }
}

/**
 * Inference node latency timestamps (round 6, [MmLink.M_VC_MARK]). About every 200 ms the requester sends a [kind] = 0: [pos] is the sample position of the audio frame just sent at that moment (sender ts),
 * [t1] is the requester's send time (local milliseconds). After this stretch of original sound has been returned, the node replies with a [kind] = 1 carrying the moments on the node's clock:
 * [t2] timestamp message received, [tRecv] this stretch of original sound arrived, [tInfer0]/[tInfer1] start / end of the inference block it belongs to, [tSend] voice-changed result sent back, [t3] reply sent;
 * [outPos] = its sample position in the node's return stream (node sender ts), from which the requester looks up the "received" moment. [flags]: 1 = silent block (judged silent by the gate, no inference), 2 = the node didn't match a block.
 * Clock offset θ = ((t2 − t1) + (t3 − t4)) / 2 (NTP style, t4 = when the requester received the reply), taking the shortest round trip in the last 30 s.
 */
data class MmVcMark(val kind: Int, val id: Int, val t1: Long, val pos: Int,
                    val t2: Long = 0, val tRecv: Long = 0, val tInfer0: Long = 0, val tInfer1: Long = 0, val tSend: Long = 0, val t3: Long = 0,
                    val outPos: Int = 0, val flags: Int = 0) {
    fun encode(): ByteArray {
        val o = BOut().u8(MmLink.M_VC_MARK).u8(kind).u32(id).u64(t1).u32(pos)
        if (kind == 1) o.u64(t2).u64(tRecv).u64(tInfer0).u64(tInfer1).u64(tSend).u64(t3).u32(outPos).u8(flags)
        return o.toBytes()
    }
    companion object {
        const val F_GATED = 1; const val F_NOBLOCK = 2
        fun decode(i: BIn): MmVcMark {
            val k = i.u8(); val id = i.u32(); val t1 = i.u64(); val pos = i.u32()
            return if (k == 1) MmVcMark(k, id, t1, pos, i.u64(), i.u64(), i.u64(), i.u64(), i.u64(), i.u64(), i.u32(), i.u8()) else MmVcMark(k, id, t1, pos)
        }
    }
}

/** Requester's voiceprint gate (round 6, [MmLink.M_VC_VP], requester → node): when [on] is off the node doesn't use the voiceprint; [emb] is the L2-normalized CAM++ embedding */
class MmVcVp(val on: Boolean, val thr: Float, val emb: FloatArray) {
    fun encode(): ByteArray { val o = BOut().u8(MmLink.M_VC_VP).u8(if (on) 1 else 0).f32(thr).u16(emb.size); for (v in emb) o.f32(v); return o.toBytes() }
    companion object {
        fun decode(i: BIn): MmVcVp { val on = i.u8() != 0; val thr = i.f32(); val n = i.u16(); return MmVcVp(on, thr, FloatArray(n) { i.f32() }) }
    }
}

/** One audio frame (after decryption) */
class MmAudio(val seq: Int, val ts: Int, val codec: Int, val flags: Int, val samples: Int, val data: ByteArray)

object MmWire {
    /** TCP frame: u16 length (type + payload) | type | payload */
    fun frame(type: Int, body: ByteArray): ByteArray {
        val n = body.size + 1
        if (n > MmLink.MAX_FRAME) throw MmLinkException(MmLink.E_PROTOCOL, "帧过长 $n")
        return ByteArray(2 + n).also { it[0] = (n ushr 8).toByte(); it[1] = n.toByte(); it[2] = type.toByte(); System.arraycopy(body, 0, it, 3, body.size) }
    }

    /** Read one frame, returning (type, payload) */
    fun readFrame(inp: DataInputStream): Pair<Int, ByteArray> {
        val n = inp.readUnsignedShort()
        if (n < 1) throw MmLinkException(MmLink.E_PROTOCOL, "空帧")
        val t = inp.readUnsignedByte()
        val b = ByteArray(n - 1); inp.readFully(b)
        return t to b
    }

    fun error(code: Int, msg: String) = frame(MmLink.T_ERROR, BOut().u8(code).str8(msg).toBytes())

    /** SEALED frame payload: u64 counter | GCM(inner). AAD = frame type byte */
    fun seal(box: GcmBox, ctr: Long, inner: ByteArray): ByteArray {
        val ct = box.seal(ctr, AAD_SEALED, 0, 1, inner, 0, inner.size)
        return frame(MmLink.T_SEALED, BOut().u64(ctr).raw(ct).toBytes())
    }

    fun open(box: GcmBox, body: ByteArray, replay: ReplayWindow): ByteArray {
        if (body.size < 8 + MmLink.TAG) throw MmLinkException(MmLink.E_PROTOCOL, "SEALED 太短")
        val ctr = BIn(body).u64()
        val pt = box.open(ctr, AAD_SEALED, 0, 1, body, 8, body.size - 8) ?: throw MmLinkException(MmLink.E_PROTOCOL, "控制消息认证失败")
        if (!replay.accept(ctr)) throw MmLinkException(MmLink.E_PROTOCOL, "控制消息重放")
        return pt
    }
    private val AAD_SEALED = byteArrayOf(MmLink.T_SEALED.toByte())

    // ------------------------------------------------------------------ UDP

    private fun udpHdr(type: Int, connId: Int, pn: Int) = BOut().raw(MmLink.UDP_MAGIC).u8(MmLink.VERSION).u8(type).u32(connId).u32(pn)

    fun udpAudio(box: GcmBox, connId: Int, pn: Int, a: MmAudio): ByteArray {
        val h = udpHdr(MmLink.U_AUDIO, connId, pn).u32(a.seq).u32(a.ts).u8(a.codec).u8(a.flags).u16(a.samples).toBytes()
        return h + box.seal(pn.toLong() and 0xffffffffL, h, 0, h.size, a.data, 0, a.data.size)
    }

    fun udpProbe(box: GcmBox, connId: Int, pn: Int, ack: Boolean, timeMs: Long): ByteArray {
        val h = udpHdr(if (ack) MmLink.U_PROBE_ACK else MmLink.U_PROBE, connId, pn).toBytes()
        val body = BOut().u64(timeMs).toBytes()
        return h + box.seal(pn.toLong() and 0xffffffffL, h, 0, h.size, body, 0, body.size)
    }

    /** Decrypt only the plaintext header: returns (type, connId, pn); null if not this protocol (plaintext audio has no GCM tag, minimum = audio header) */
    fun udpPeek(d: ByteArray, len: Int): Triple<Int, Int, Int>? {
        if (len < MmLink.UDP_HDR || d[0] != MmLink.UDP_MAGIC[0] || d[1] != MmLink.UDP_MAGIC[1] || d[2].toInt() != MmLink.VERSION) return null
        val t = d[3].toInt() and 0xff
        if (len < (if (t == MmLink.U_AUDIO_PLAIN) MmLink.UDP_AUDIO_HDR else MmLink.UDP_HDR + MmLink.TAG)) return null
        val i = BIn(d, 3, len)
        return Triple(i.u8(), i.u32(), i.u32())
    }

    /** Plaintext audio datagram (round 6, after CAP_PLAIN negotiation): header same as [udpAudio], payload not encrypted */
    fun udpAudioPlain(connId: Int, pn: Int, a: MmAudio): ByteArray =
        udpHdr(MmLink.U_AUDIO_PLAIN, connId, pn).u32(a.seq).u32(a.ts).u8(a.codec).u8(a.flags).u16(a.samples).raw(a.data).toBytes()

    fun udpOpenAudioPlain(d: ByteArray, len: Int): MmAudio? {
        if (len < MmLink.UDP_AUDIO_HDR) return null
        val i = BIn(d, MmLink.UDP_HDR, len)
        val seq = i.u32(); val ts = i.u32(); val codec = i.u8(); val fl = i.u8(); val ns = i.u16()
        return MmAudio(seq, ts, codec, fl, ns, d.copyOfRange(MmLink.UDP_AUDIO_HDR, len))
    }

    /** TCP plaintext audio frame: outer type [MmLink.T_PLAIN_AUDIO], payload = [tcpAudio] */
    fun tcpPlainAudio(a: MmAudio): ByteArray = frame(MmLink.T_PLAIN_AUDIO, tcpAudio(a))

    /** Decrypt an audio datagram; returns null on authentication failure (replay is not checked, the caller uses pn to consult ReplayWindow) */
    fun udpOpenAudio(box: GcmBox, d: ByteArray, len: Int): MmAudio? {
        if (len < MmLink.UDP_AUDIO_HDR + MmLink.TAG) return null
        val i = BIn(d, MmLink.UDP_HDR, len)
        val seq = i.u32(); val ts = i.u32(); val codec = i.u8(); val fl = i.u8(); val ns = i.u16()
        val pn = BIn(d, 8, 12).u32()
        val pt = box.open(pn.toLong() and 0xffffffffL, d, 0, MmLink.UDP_AUDIO_HDR, d, MmLink.UDP_AUDIO_HDR, len - MmLink.UDP_AUDIO_HDR) ?: return null
        return MmAudio(seq, ts, codec, fl, ns, pt)
    }

    /** Decrypt a probe packet, returning the peer's send time; null on failure */
    fun udpOpenProbe(box: GcmBox, d: ByteArray, len: Int): Long? {
        val pn = BIn(d, 8, 12).u32()
        val pt = box.open(pn.toLong() and 0xffffffffL, d, 0, MmLink.UDP_HDR, d, MmLink.UDP_HDR, len - MmLink.UDP_HDR) ?: return null
        return if (pt.size >= 8) BIn(pt).u64() else null
    }

    /** Audio over TCP (inner M_AUDIO): seq | ts | codec | flags | sample count | data */
    fun tcpAudio(a: MmAudio): ByteArray = BOut().u8(MmLink.M_AUDIO).u32(a.seq).u32(a.ts).u8(a.codec).u8(a.flags).u16(a.samples).raw(a.data).toBytes()
    fun tcpAudioDecode(i: BIn): MmAudio { val s = i.u32(); val t = i.u32(); val c = i.u8(); val f = i.u8(); val n = i.u16(); return MmAudio(s, t, c, f, n, i.rest()) }

    // ------------------------------------------------------------------ PCM

    fun pcmToBytes(s: ShortArray, off: Int, n: Int): ByteArray {
        val b = ByteArray(n * 2)
        for (k in 0 until n) { val v = s[off + k].toInt(); b[2 * k] = v.toByte(); b[2 * k + 1] = (v shr 8).toByte() }
        return b
    }
    fun bytesToPcm(b: ByteArray): ShortArray = ShortArray(b.size / 2) { ((b[2 * it].toInt() and 0xff) or (b[2 * it + 1].toInt() shl 8)).toShort() }
}


/**
 * Network helpers (pure java.net, shared by both ends): all of this device's network interface addresses (including VPN / virtual adapters), parsing of manually entered addresses, connection failure classification.
 */
object MmNet {
    /** This device's address: interface name, IP, type (wifi/hotspot/usb/ethernet/vpn/cellular/other), VPN hint (Tailscale/ZeroTier/EasyTier/empty) */
    data class LocalAddr(val iface: String, val ip: String, val kind: String, val vpn: String, val v6: Boolean)

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Keywords in virtual adapter display names on Windows etc. → tunnel name (on Windows interface names are ethN / netN, only the display name can identify EasyTier / ZeroTier / WireGuard) */
    private val VPN_DISPLAY = listOf("easytier" to "EasyTier", "zerotier" to "ZeroTier", "tailscale" to "Tailscale", "wireguard" to "WireGuard",
        "wintun" to "", "openvpn" to "", "tap-windows" to "", "radmin" to "", "hamachi" to "", "sakura" to "", "n2n" to "")

    /**
     * Infer the type from interface name, display name and address. On Android third-party VPNs are always tunN, so only the subnet can be guessed (EasyTier default 10.144.144.0/24, Tailscale 100.64.0.0/10);
     * on Windows the EasyTier / ZeroTier adapter names are ethN and are recognized via [display] (NetworkInterface.displayName) (since alpha.25 / desktop alpha.6). [p2p] = point-to-point interface.
     */
    fun kindOf(iface: String, ip: String, display: String = "", p2p: Boolean = false): Pair<String, String> {
        val n = iface.lowercase()
        val d = display.lowercase()
        val byDisplay = VPN_DISPLAY.firstOrNull { (k, _) -> d.contains(k) || n.contains(k) }
        val vpn = when {
            n.startsWith("tailscale") || n.startsWith("utun") && ip.startsWith("100.") || isCgnat(ip) || ip.lowercase().startsWith("fd7a:115c:a1e0") -> "Tailscale"
            n.startsWith("zt") -> "ZeroTier"
            Regex("^et(\\d+|_.*)?$").matches(n) || n.contains("easytier") || ip.startsWith("10.144.144.") -> "EasyTier"
            byDisplay != null -> byDisplay.second
            else -> ""
        }
        val kind = when {
            vpn.isNotEmpty() || byDisplay != null || n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp") || n.startsWith("wg") || n.startsWith("ipsec") || n.startsWith("utun") -> "vpn"
            // round16: newer JDKs on Windows write interface names as "type_index"; iftype53_* = IF_TYPE_PROP_VIRTUAL (virtual tunnel adapters such as Wintun / TAP),
            // which also count as a tunnel when the display name has no recognizable keyword (same basis as tunN always counting as VPN on Android)
            n.startsWith("iftype53") -> "vpn"
            p2p && !n.startsWith("rmnet") && !n.startsWith("ccmni") && !n.startsWith("pdp") && !n.startsWith("v4-rmnet") -> "vpn"
            n.startsWith("wlan") && n != "wlan1" || n.startsWith("wifi") -> "wifi"
            n.startsWith("ap") || n.startsWith("swlan") || n == "wlan1" || n.startsWith("softap") -> "hotspot"
            n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") -> "usb"
            n.startsWith("eth") || n.startsWith("en") -> "ethernet"
            n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") || n.startsWith("v4-rmnet") -> "cellular"
            else -> "other"
        }
        return kind to vpn
    }

    /** 100.64.0.0/10 (carrier-grade NAT, the range Tailscale uses) */
    fun isCgnat(ip: String): Boolean {
        val p = ip.split('.'); if (p.size != 4 || p[0] != "100") return false
        val b = p[1].toIntOrNull() ?: return false
        return b in 64..127
    }

    /** fd7a:115c:a1e0::/48 (Tailscale IPv6) */
    fun isTailnet6(ip: String) = ip.lowercase().startsWith("fd7a:115c:a1e0:")

    /**
     * Whether this connection is inside a VPN tunnel (round 6, the precondition for "Unencrypted in tunnel"): returns the tunnel name (Tailscale / ZeroTier / EasyTier / VPN), or an empty string if not a tunnel.
     * Basis: the peer address is in the tailnet (100.64.0.0/10, fd7a:115c:a1e0::/48); or the local address used by this end to reach it is on a VPN-type interface (tun / wg / tailscale / zt …);
     * or the peer is loopback and the Tailscale plugin is in use (the plugin's userspace mode proxies through 127.0.0.1). Direct LAN / public connections never count.
     */
    fun tunnelOf(peer: java.net.InetAddress?, local: java.net.InetAddress?, addrs: List<LocalAddr>? = null, tsPlugin: Boolean = TsBridge.current.enabled): String {
        val pip = peer?.hostAddress?.substringBefore('%') ?: return ""
        if (isCgnat(pip) || isTailnet6(pip)) return "Tailscale"
        if (peer.isLoopbackAddress) return if (tsPlugin) "Tailscale" else ""
        val lip = local?.hostAddress?.substringBefore('%') ?: return ""
        val l = (addrs ?: localAddrs()).firstOrNull { it.ip.equals(lip, ignoreCase = true) } ?: return ""
        return if (l.kind == "vpn") l.vpn.ifEmpty { "VPN" } else ""
    }

    private fun kindRank(k: String) = when (k) { "wifi" -> 0; "hotspot" -> 1; "usb" -> 2; "ethernet" -> 3; "vpn" -> 4; "other" -> 5; else -> 6 }

    /** All usable addresses of this device: IPv4 first, IPv6 only global/ULA (no fe80 link-local); Wi-Fi/hotspot/USB first, then VPN, cellular last */
    fun localAddrs(includeV6: Boolean = true): List<LocalAddr> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { ni -> ni.inetAddresses.toList().mapNotNull { a ->
                if (a.isLoopbackAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || a.isMulticastAddress) return@mapNotNull null
                val v6 = a is java.net.Inet6Address
                if (v6 && !includeV6) return@mapNotNull null
                val ip = (a.hostAddress ?: return@mapNotNull null).substringBefore('%')
                if (ip.startsWith("169.254.")) return@mapNotNull null
                val (k, v) = kindOf(ni.name, ip, runCatching { ni.displayName ?: "" }.getOrDefault(""), runCatching { ni.isPointToPoint }.getOrDefault(false))
                LocalAddr(ni.name, ip, k, v, v6)
            } }
            .let { l -> l + TsBridge.current.tailnetAddrs().filter { ip -> l.none { it.ip == ip } }.map { ip -> LocalAddr("tailscale", ip, "vpn", "Tailscale", ip.contains(':')) } }
            .distinctBy { it.ip }
            .sortedWith(compareBy({ it.v6 }, { kindRank(it.kind) }, { it.iface }))
    }.getOrDefault(emptyList())

    /**
     * Order of attempts for QR scan / multi-address connection: one in the same /24 as one of this device's IPv4 addresses first, then private LAN, then tunnels (VPN / CGNAT / hostnames), IPv6 last.
     * Items of the same kind keep their original order (the receiver has already sorted by interface type).
     */
    fun orderHosts(hosts: List<String>, local: List<String>): List<String> {
        fun p24(ip: String) = ip.split('.').takeIf { it.size == 4 }?.take(3)?.joinToString(".")
        val mine = local.mapNotNull { p24(it) }.toSet()
        fun rank(h: String) = when {
            h.contains(':') -> 3
            p24(h)?.let { it in mine } == true -> 0
            !looksRemote(h) -> 1
            else -> 2
        }
        return hosts.distinct().withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }
    }

    /**
     * Parse a manually entered address: `host`, `host:port`, `[v6]:port`, bare IPv6 (2 or more colons). Strips leading/trailing whitespace and an http(s):// prefix.
     * Returns null if the port is illegal or the host is empty.
     */
    fun parseHostPort(input: String, defPort: Int): Pair<String, Int>? {
        var s = input.trim().removePrefix("http://").removePrefix("https://").removePrefix("micmask://").trimEnd('/')
        if (s.isEmpty()) return null
        if (s.startsWith("[")) {
            val e = s.indexOf(']'); if (e < 2) return null
            val h = s.substring(1, e); val rest = s.substring(e + 1)
            val port = if (rest.isEmpty()) defPort else if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: return null else return null
            return if (port in 1..65535) h to port else null
        }
        if (s.count { it == ':' } >= 2) return s to defPort   // bare IPv6
        val i = s.lastIndexOf(':')
        if (i < 0) return s to defPort
        val h = s.substring(0, i); val port = s.substring(i + 1).toIntOrNull() ?: return null
        if (h.isEmpty() || port !in 1..65535) return null
        return h to port
    }

    /** Whether the address looks cross-subnet / tunnel (VPN, CGNAT, public), used to hint "mDNS can't find it, please enter manually" and to relax timeouts */
    fun looksRemote(host: String): Boolean {
        if (host == "127.0.0.1" || host == "localhost") return false
        if (host.contains(':')) return !host.lowercase().startsWith("fe80")
        val p = host.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return true   // hostname
        return when {
            p[0] == 192 && p[1] == 168 -> false
            p[0] == 172 && p[1] in 16..31 -> false
            p[0] == 10 -> host.startsWith("10.144.144.")   // EasyTier default range counts as a tunnel
            else -> true
        }
    }

    // Connection failure classification (MmConnectFail.kind)
    const val F_TIMEOUT = 1        // TCP connect timeout: the peer is offline / firewall drops packets / the tunnel isn't through
    const val F_REFUSED = 2        // the peer explicitly refused: the port isn't open (the "Receive" isn't turned on)
    const val F_UNREACHABLE = 3    // this device has no route to the peer / wrong address / hostname resolution failed
    const val F_HS_TIMEOUT = 4     // TCP connected but the peer doesn't reply to the handshake: not MicMask, the port is taken by another program, blocked by an intermediate device
    const val F_CLOSED = 5         // the peer disconnected during the handshake: the peer is busy / not MicMask / reset by a firewall
    const val F_OTHER = 9

    fun failText(kind: Int, host: String, port: Int): String = when (kind) {
        F_TIMEOUT -> "连接超时：$host:$port 没有响应（对方没开接收、防火墙拦截，或 VPN/打洞还没通）"
        F_REFUSED -> "连接被拒绝：$host 在线，但端口 $port 没在监听（对方没打开「接收」或协议选错）"
        F_UNREACHABLE -> "无法到达 $host（地址写错、不在同一网络，或 VPN 没连上）"
        F_HS_TIMEOUT -> "已连上 $host:$port，但对方没有回应握手（端口被别的程序占用，或对方不是 MicMask）"
        F_CLOSED -> "握手时对方断开了连接（对方不是 MicMask 自有协议，或连接被防火墙重置）"
        else -> "连接失败"
    }
}

/** Client connection failure (not a protocol error): [kind] see MmNet.F_*, [stage] 0 = TCP connect, 1 = handshake */
class MmConnectFail(val kind: Int, val stage: Int, msg: String, cause: Throwable?) : IOException(msg, cause)

// ====================================================================== QR code pairing

/**
 * QR code pairing content (2.1.1-alpha.13): `micmask://link?h=<address,…>&p=<port>&c=<pairing code>&id=<device ID, 32 hex digits>&n=<device name>`.
 * Values are URL-encoded (UTF-8); `h` is a comma-separated address list (IPv4 / IPv6 / hostname, all network interfaces of the receiver, LAN first, VPN next, IPv6 last).
 * Appears only in the local QR code, never in the network wire format; pure Kotlin, shared by both ends.
 */
data class MmPairUri(val hosts: List<String>, val port: Int, val code: String, val id: String, val name: String) {
    fun encode(): String {
        fun e(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        return "micmask://link?h=${e(hosts.joinToString(","))}&p=$port&c=$code&id=${e(id)}&n=${e(name)}"
    }

    /**
     * Compact form used by the QR code (2.1.1-alpha.14): field names are exactly the same as [encode], only optional fields are omitted, and the old [parse] can still parse it:
     *  - keep only `h` (required) and `c` (required); `p` is omitted when equal to the default port (the parser defaults to [MmLink.DEFAULT_PORT]);
     *  - omit `id` and `n`: after connecting, the device ID and name saved are those from the handshake (HELLO); those in the QR code are used only for display before connecting;
     *  - `h` holds only IPv4 (IPv6 only if there is no IPv4), at most [maxHosts]; commas in pure IPv4 / hostname lists are not %2C-encoded (URLDecoder restores them as is).
     * Content drops from about 150–250 characters to about 40–90, so the QR code can use H-level error correction with a logo in the middle.
     */
    fun encodeQr(maxHosts: Int = 4): String {
        val v4 = hosts.filter { h -> h.isNotEmpty() && !h.contains(':') }
        val hs = (v4.ifEmpty { hosts }).take(maxHosts)
        val plain = hs.all { h -> h.all { c -> c.isLetterOrDigit() && c.code < 128 || c == '.' || c == '-' } }
        val h = if (plain) hs.joinToString(",") else java.net.URLEncoder.encode(hs.joinToString(","), "UTF-8")
        return "micmask://link?h=$h" + (if (port != MmLink.DEFAULT_PORT) "&p=$port" else "") + "&c=$code"
    }
    companion object {
        const val PREFIX = "micmask://link?"
        /** Parse scanned text; returns null if it is not a MicMask pairing QR code, has no address, or the pairing code isn't 6 digits */
        fun parse(text: String?): MmPairUri? {
            val t = text?.trim() ?: return null
            if (!t.startsWith(PREFIX, ignoreCase = true) || t.length > 2048) return null
            val q = t.substring(PREFIX.length).split('&').mapNotNull { kv ->
                val i = kv.indexOf('='); if (i <= 0) null else kv.substring(0, i) to runCatching { java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8") }.getOrNull()
            }.filter { it.second != null }.associate { it.first to it.second!! }
            val hosts = (q["h"] ?: "").split(',').map { it.trim().removePrefix("[").removeSuffix("]") }.filter { it.isNotEmpty() && it.length <= 253 && it.none { c -> c.isWhitespace() || c == '/' } }.distinct()
            val port = q["p"]?.toIntOrNull() ?: MmLink.DEFAULT_PORT
            val code = q["c"] ?: ""
            if (hosts.isEmpty() || port !in 1..65535 || code.length != 6 || !code.all(Char::isDigit)) return null
            val id = (q["id"] ?: "").lowercase().takeIf { it.length == 32 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } } ?: ""
            return MmPairUri(hosts.take(12), port, code, id, (q["n"] ?: "").take(64))
        }
    }
}

// ====================================================================== Receive buffer: target water level, drift trimming, playout buffer

/** Small utilities: energy check for 10 ms frames, fade in / out */
object MmDsp {
    /** A peak below this (about −40 dBFS) counts as a "low-energy frame": dropping / inserting 10 ms there is inaudible */
    const val QUIET_PEAK = 330
    fun peak(s: ShortArray, off: Int = 0, n: Int = s.size - off): Int { var p = 0; for (i in off until off + n) { val a = kotlin.math.abs(s[i].toInt()); if (a > p) p = a }; return p }
    fun quiet(s: ShortArray, off: Int = 0, n: Int = s.size - off) = peak(s, off, n) < QUIET_PEAK
    fun fadeIn(s: ShortArray, off: Int, n: Int) { for (i in 0 until n) s[off + i] = (s[off + i] * (i + 1) / (n + 1)).toShort() }
    fun fadeOut(s: ShortArray, off: Int, n: Int) { for (i in 0 until n) s[off + i] = (s[off + i] * (n - i) / (n + 1)).toShort() }
}

/**
 * Receive buffer target water level (milliseconds), a control law shared by both ends:
 *  - UDP: clamp(2.5×jitter + 30, 40, 120);
 *  - TCP (UDP unreachable / USB / tunnel): clamp(3×jitter + RTT, 80, 200): when TCP loses a segment, the packets behind it arrive together only after the retransmission (≈ 1 RTT), so the buffer must cover at least one retransmission;
 *  - plus underrun compensation: +15 ms per underrun (at most +80), falling back 5 ms every 5 s after 20 s without an underrun;
 *  - a rising target takes effect immediately, a falling one drops at most 10 ms per 5 s (to avoid oscillating).
 * Single-threaded use (the receiver's statistics thread calls [update] every 250 ms–1 s).
 */
class MmBufTarget(private val udpMin: Int = 40, private val udpMax: Int = 120, private val tcpMin: Int = 80, private val tcpMax: Int = 200) {
    var targetMs = udpMin; private set
    var boostMs = 0; private set
    private var lastUnder = -1L
    private var lastUnderAt = 0L
    private var lastDecayAt = 0L
    private var lastDownAt = 0L

    fun base(jitterMs: Float, tcp: Boolean, rttMs: Int): Int =
        if (tcp) (3 * jitterMs + rttMs.coerceIn(0, 400)).toInt().coerceIn(tcpMin, tcpMax)
        else (2.5f * jitterMs + 30).toInt().coerceIn(udpMin, udpMax)

    /** [underruns] = cumulative underrun count; returns the new target water level */
    fun update(jitterMs: Float, tcp: Boolean, rttMs: Int, underruns: Long, nowMs: Long): Int {
        if (lastUnder < 0) { lastUnder = underruns; lastUnderAt = nowMs; lastDecayAt = nowMs; lastDownAt = nowMs }
        if (underruns > lastUnder) { boostMs = (boostMs + 15 * (underruns - lastUnder).toInt().coerceAtMost(4)).coerceAtMost(80); lastUnder = underruns; lastUnderAt = nowMs; lastDecayAt = nowMs }
        else if (boostMs > 0 && nowMs - lastUnderAt > 20_000 && nowMs - lastDecayAt >= 5_000) { boostMs = (boostMs - 5).coerceAtLeast(0); lastDecayAt = nowMs }
        val want = (base(jitterMs, tcp, rttMs) + boostMs).coerceAtMost(if (tcp) tcpMax + 40 else udpMax + 60)
        if (want >= targetMs) { targetMs = want; lastDownAt = nowMs }
        else if (nowMs - lastDownAt >= 5_000) { targetMs = maxOf(want, targetMs - 10); lastDownAt = nowMs }
        return targetMs
    }
}

/**
 * Smooth drop / insert in voiced segments (WSOLA-style single splice, round 5): within [MIN_SHIFT, MAX_SHIFT] (5–15 ms), find the offset most similar to the current position (maximum normalized cross-correlation),
 * and join the two segments with an [OV] (5 ms) raised-cosine crossfade. The offset lands on a whole number of periods of a periodic signal (music, vowels), so the seam is nearly inaudible and has no hard jump.
 *  - Drop: output x[p..p+OV) fading out, x[p+d..p+d+OV) fading in, then continue from x[p+d+OV] → d fewer samples played;
 *  - Insert: d negative (search backward), the same splice → |d| more samples played (repeating a bit of sound just played).
 * Pure computation, stateless; one search is about 30 thousand multiply-adds (negligible within a 10 ms frame).
 */
object MmStretch {
    const val OV = 240
    const val MIN_SHIFT = 240
    const val MAX_SHIFT = 720

    /** Normalized cross-correlation x[i0..i0+n) · x[j0..j0+n) (taking one every [step]); returns 0 when both segments are nearly silent */
    fun ncc(a: ShortArray, i0: Int, j0: Int, n: Int, step: Int = 1): Double {
        var xy = 0.0; var xx = 0.0; var yy = 0.0
        var k = 0
        while (k < n) { val x = a[i0 + k].toDouble(); val y = a[j0 + k].toDouble(); xy += x * y; xx += x * x; yy += y * y; k += step }
        val e = xx * yy
        return if (e < 1e-3) 0.0 else xy / Math.sqrt(e)
    }

    /** The d in [dMin, dMax] that makes a[p..p+ov) most similar to a[p+d..p+d+ov) (coarse search every 2, then refine ±1). The caller guarantees indices stay in bounds */
    fun bestShift(a: ShortArray, p: Int, dMin: Int, dMax: Int, ov: Int = OV): Int {
        var best = dMin; var bs = -2.0
        var d = dMin
        while (d <= dMax) { val s = ncc(a, p, p + d, ov, 2); if (s > bs) { bs = s; best = d }; d += 2 }
        var b2 = best; var s2 = -2.0
        for (dd in maxOf(dMin, best - 1)..minOf(dMax, best + 1)) { val s = ncc(a, p, p + dd, ov, 1); if (s > s2) { s2 = s; b2 = dd } }
        return b2
    }

    /** Raised-cosine fade-in weight (the k-th of n), never taking 0 or 1 at the ends, continuous on both sides of the seam */
    fun w(k: Int, n: Int): Float = (0.5 - 0.5 * Math.cos(Math.PI * (k + 0.5) / n)).toFloat()

    /** dst[d0+k] = from[f0+k]·(1−w) + to[t0+k]·w, k < n (from / to / dst may be the same array as long as the from segment and dst segment don't overlap) */
    fun xfade(from: ShortArray, f0: Int, to: ShortArray, t0: Int, dst: ShortArray, d0: Int, n: Int = OV) {
        for (k in 0 until n) { val ww = w(k, n); dst[d0 + k] = (from[f0 + k] * (1 - ww) + to[t0 + k] * ww).toInt().coerceIn(-32768, 32767).toShort() }
    }
}

/**
 * Drift trimming decision (push style: used by the phone injection path through [MmDriftPush]; [MmPlayout] also uses it internally).
 *  - [report] feeds the current water level (milliseconds) and time; settles once every [windowMs]:
 *    window minimum water level > target + [highMs] (sustained, not a one-off burst) → drop deviation×3/4 (rounded to 10 ms, at least 10 ms), at most [maxDropMs] per window;
 *    window maximum water level < target and minimum water level < target − [lowMs] (sustained low) → add deviation/2, at least 10 ms, at most [maxDropMs] per window.
 *  - [decide] gives an action for every frame: executed directly on low-energy frames (drop the whole frame / insert silence, [lastQuiet] = true);
 *    with continuous sound (music, continuous speech) it waits at most [waitLimit] frames (the larger the deviation the shorter the wait: ≥60 ms 1 frame, ≥35 ms 4 frames, ≥25 ms 10 frames, otherwise [maxWaitFrames]),
 *    then executes within a voiced segment ([lastQuiet] = false, counted in [forced]): the caller uses [MmStretch] for a smooth splice, no longer hard-dropping a whole frame.
 *  Problem before round 5: voiced segments had to wait 150 frames (1.5 s) before being forced to drop 10 ms, a catch-up speed of at most 0.67 % with continuous music, and with 1 % drift the buffer grew to ~390 ms.
 *  Now each window (1 s) catches up at most 40 ms (4 %), and ±300 ppm drift needs an action only about every 30 s.
 * Single-threaded use; time is supplied by the caller (unit tests can fast-forward).
 */
class MmDriftCtl(@Volatile var targetMs: Int = 80, private val highMs: Int = 10, private val lowMs: Int = 20, private val windowMs: Int = 1000,
                 private val maxDropMs: Int = 40, private val maxWaitFrames: Int = 30) {
    companion object { const val KEEP = 0; const val DROP = -1; const val INSERT = 1 }
    private var winMin = Int.MAX_VALUE; private var winMax = Int.MIN_VALUE; private var winStart = -1L
    private var lowMin = Int.MAX_VALUE; private var lowStart = -1L
    /** Lowest water level (trough) in the most recent full 1-second window, used as STATS.bufMs; -1 = none yet */
    @Volatile var lowWaterMs = -1; private set
    var dropMs = 0; private set
    var insertMs = 0; private set
    /** Deviation at the most recent settlement (milliseconds, positive = high, negative = low; 0 when there is no action) */
    var excessMs = 0; private set
    /** Whether the frame that most recently returned DROP / INSERT was a low-energy frame (true) or a voiced frame (false, the caller must splice smoothly) */
    var lastQuiet = true; private set
    private var waited = 0
    var dropped = 0L; private set
    var inserted = 0L; private set
    var forced = 0L; private set

    fun report(levelMs: Int, nowMs: Long) {
        if (winStart < 0) { winStart = nowMs; lowStart = nowMs }
        if (levelMs < winMin) winMin = levelMs
        if (levelMs > winMax) winMax = levelMs
        if (levelMs < lowMin) lowMin = levelMs
        if (nowMs - lowStart >= 1000) { lowWaterMs = lowMin; lowMin = Int.MAX_VALUE; lowStart = nowMs }
        if (nowMs - winStart < windowMs) return
        val t = targetMs
        if (winMin > t + highMs) { excessMs = winMin - t; dropMs = (excessMs * 3 / 4 / 10 * 10).coerceIn(10, maxDropMs); insertMs = 0 }
        else if (winMax < t && winMin < t - lowMs && winMax > 0) { excessMs = winMin - t; insertMs = ((t - winMin) / 2).coerceIn(10, maxDropMs) / 10 * 10; dropMs = 0 }
        else { dropMs = 0; insertMs = 0; excessMs = 0 }
        winMin = Int.MAX_VALUE; winMax = Int.MIN_VALUE; winStart = nowMs
    }

    /** Clear the pending action (on an underrun, when re-prebuffering) */
    fun reset() { dropMs = 0; insertMs = 0; excessMs = 0; waited = 0; winMin = Int.MAX_VALUE; winMax = Int.MIN_VALUE; winStart = -1L }

    /** At most how many frames to wait in a voiced segment before executing: the larger the deviation, the shorter */
    fun waitLimit(): Int { val e = kotlin.math.abs(excessMs); return when { e >= 60 -> 1; e >= 35 -> 4; e >= 25 -> 10; else -> maxWaitFrames } }

    /** Decide for the frame about to be sent (10 ms): KEEP / DROP / INSERT; [lastQuiet] says whether this frame is a low-energy frame */
    fun decide(frame: ShortArray, off: Int = 0, n: Int = frame.size - off): Int {
        if (dropMs <= 0 && insertMs <= 0) { waited = 0; return KEEP }
        val q = MmDsp.quiet(frame, off, n)
        val go = q || ++waited > waitLimit()
        if (!go) return KEEP
        if (!q) forced++
        lastQuiet = q
        waited = 0
        return if (dropMs > 0) { dropMs -= 10; dropped++; DROP } else { insertMs -= 10; inserted++; INSERT }
    }
}

/**
 * Push-style drift executor (phone injection path: [process] is called for each received 10 ms frame, and the output goes to the injection service). Actions come from [ctl]:
 *  - low-energy frame: drop = the whole frame isn't sent; insert = send one frame of silence first (same as before);
 *  - voiced frame (music, continuous speech): drop = hold back this frame, and when the next frame arrives splice the two frames (20 ms) with [MmStretch] into 20 ms − d (d = 5–15 ms);
 *    insert = search backward in the 10 ms already sent for the previous frame for a similar spot to splice, and this frame becomes 10 ms + d (d = 5–10 ms). The seam is continuous, with no hard jump.
 * The actual number of dropped / inserted samples is recorded in [droppedSamples] / [insertedSamples]. Single-threaded use.
 */
class MmDriftPush(val ctl: MmDriftCtl, private val frame: Int = MmLink.FRAME) {
    private val prev = ShortArray(frame)
    private var havePrev = false
    private var held: ShortArray? = null
    private val work = ShortArray(frame * 2)
    var droppedSamples = 0L; private set
    var insertedSamples = 0L; private set

    fun reset() { held = null; havePrev = false; ctl.reset() }

    private fun out(s: ShortArray, emit: (ShortArray) -> Unit) {
        if (s.size >= frame) { System.arraycopy(s, s.size - frame, prev, 0, frame); havePrev = true }
        else if (havePrev) { System.arraycopy(prev, s.size, prev, 0, frame - s.size); System.arraycopy(s, 0, prev, frame - s.size, s.size) }
        if (s.isNotEmpty()) emit(s)
    }

    /** [f] must be [frame] samples; [emit] may be called 0–2 times, each with a length that is not necessarily 10 ms */
    fun process(f: ShortArray, emit: (ShortArray) -> Unit) {
        val h = held
        if (h != null) {
            held = null
            System.arraycopy(h, 0, work, 0, frame); System.arraycopy(f, 0, work, frame, frame)
            val maxD = minOf(MmStretch.MAX_SHIFT, 2 * frame - MmStretch.OV)
            val d = MmStretch.bestShift(work, 0, MmStretch.MIN_SHIFT, maxD)
            val o = ShortArray(2 * frame - d)
            MmStretch.xfade(work, 0, work, d, o, 0)
            System.arraycopy(work, d + MmStretch.OV, o, MmStretch.OV, 2 * frame - d - MmStretch.OV)
            droppedSamples += d
            out(o, emit); return
        }
        when (ctl.decide(f)) {
            MmDriftCtl.DROP -> if (ctl.lastQuiet) droppedSamples += frame else held = f.copyOf()
            MmDriftCtl.INSERT -> {
                if (ctl.lastQuiet || !havePrev) { insertedSamples += frame; out(ShortArray(frame), emit); out(f, emit) }
                else {
                    System.arraycopy(prev, 0, work, 0, frame); System.arraycopy(f, 0, work, frame, frame)
                    val dMax = minOf(MmStretch.MAX_SHIFT, frame)
                    val d = MmStretch.bestShift(work, frame, -dMax, -MmStretch.MIN_SHIFT)   // d < 0
                    // d < 0: output = xfade(work[frame..], work[frame+d..]) + work[frame+d+OV .. 2·frame)
                    val o = ShortArray(frame - d)
                    MmStretch.xfade(work, frame, work, frame + d, o, 0)
                    System.arraycopy(work, frame + d + MmStretch.OV, o, MmStretch.OV, frame - d - MmStretch.OV)
                    insertedSamples += -d
                    out(o, emit)
                }
            }
            else -> out(f, emit)
        }
    }
}

/**
 * Pull-style playout buffer (phone speaker, desktop receive): the network thread calls [write], the playback thread calls [read], thread-safe.
 *  - Target water level [targetMs] is set by the upper layer (the phone follows [MmBufTarget], the desktop follows its own arrival-interval rules); sound starts only after the target has been accumulated, with a 2 ms fade-in;
 *  - Drift: before reading, [MmDriftCtl] is fed the water level. Low-energy segments: drop whole frames (2 ms crossfaded seam) / insert silence; voiced segments (music) use [MmStretch]
 *    to smoothly drop 5–15 ms / repeat 5–15 ms backward (round 5: with continuous music the buffer no longer grows to the hard cap);
 *  - Underrun: after the tail that exists, fill 10 ms with the last few milliseconds as a "mirrored decay" (simple PLC, avoiding a click from a hard cut to 0), then silence and re-prebuffer;
 *  - Hard cap [hardMs]: on abnormal accumulation, drop the old directly back to the target.
 */
class MmPlayout(@Volatile var targetMs: Int = 80, private val hardMs: Int = 500, private val sr: Int = MmLink.SR) {
    private val cap = sr                       // 1-second ring buffer
    private val buf = ShortArray(cap)
    private var r = 0; private var n = 0
    /** Number of already-played samples still contiguously available before the read pointer (needed by smooth insertion to search backward for a similar segment) */
    private var hist = 0
    private var primed = false
    private val ms = sr / 1000
    private val fade = 2 * ms
    private val frame = MmLink.FRAME
    private var needFadeIn = false
    private var clockMs = 0L
    private var clockRem = 0
    private val last = ShortArray(frame)
    private val tmp = ShortArray(frame)
    private val work = ShortArray(MmStretch.MAX_SHIFT + MmStretch.OV)
    val drift = MmDriftCtl(targetMs)
    var underruns = 0L; private set
    var trimmedMs = 0L; private set
    var insertedMs = 0L; private set
    var plcFrames = 0L; private set
    /** Number of smooth splices in voiced segments (drop + insert) */
    var smoothOps = 0L; private set
    private var trimRem = 0; private var insRem = 0

    @Synchronized fun size() = n
    @Synchronized fun sizeMs() = n / ms
    /** STATS.bufMs: lowest water level in the last 1 s (trough); instantaneous value when there is no full window yet */
    fun lowWaterMs(): Int = drift.lowWaterMs.takeIf { it >= 0 } ?: sizeMs()
    @Synchronized fun clear() { r = 0; n = 0; hist = 0; primed = false; drift.reset() }

    @Synchronized fun write(s: ShortArray, off: Int = 0, len: Int = s.size) {
        for (i in 0 until len) { buf[(r + n) % cap] = s[off + i]; if (n < cap) n++ else r = (r + 1) % cap }
        if (n + hist > cap) hist = cap - n
        if (n > hardMs * ms) { val drop = n - targetMs * ms; r = (r + drop) % cap; n -= drop; trimmedMs += drop / ms; needFadeIn = true; hist = 0 }
    }

    private fun peekQuiet(len: Int): Boolean { var p = 0; for (i in 0 until minOf(len, n)) { val a = kotlin.math.abs(buf[(r + i) % cap].toInt()); if (a > p) p = a }; return p < MmDsp.QUIET_PEAK }
    private fun addTrim(s: Int) { trimRem += s; trimmedMs += trimRem / ms; trimRem %= ms }
    private fun addIns(s: Int) { insRem += s; insertedMs += insRem / ms; insRem %= ms }

    /** Always fills [len] (anything short is padded with PLC / silence), returns the number of real audio samples */
    @Synchronized fun read(dst: ShortArray, len: Int): Int {
        clockRem += len; clockMs += clockRem / ms; clockRem %= ms
        val target = targetMs * ms
        drift.targetMs = targetMs
        if (!primed && n >= target) { primed = true; needFadeIn = true; drift.reset() }
        if (!primed) { for (i in 0 until len) dst[i] = 0; return 0 }
        drift.report(n / ms, clockMs)
        val ov = MmStretch.OV; val mx = MmStretch.MAX_SHIFT
        if (n >= len + mx + ov) {
            val m = minOf(frame, n); for (i in 0 until m) tmp[i] = buf[(r + i) % cap]
            when (drift.decide(tmp, 0, m)) {
                MmDriftCtl.DROP -> if (drift.lastQuiet) {
                    val drop = frame
                    for (i in 0 until fade) { val a = buf[(r + i) % cap].toInt(); val b = buf[(r + drop + i) % cap].toInt(); buf[(r + drop + i) % cap] = ((a * (fade - i) + b * i) / fade).toShort() }
                    r = (r + drop) % cap; n -= drop; addTrim(drop); hist = 0
                } else {
                    // Voiced segment: within 5–15 ms find the most similar offset d, crossfade, then skip d samples
                    for (i in 0 until mx + ov) work[i] = buf[(r + i) % cap]
                    val d = MmStretch.bestShift(work, 0, MmStretch.MIN_SHIFT, mx)
                    for (k in 0 until ov) { val ww = MmStretch.w(k, ov); buf[(r + d + k) % cap] = (work[k] * (1 - ww) + work[d + k] * ww).toInt().coerceIn(-32768, 32767).toShort() }
                    r = (r + d) % cap; n -= d; addTrim(d); hist = 0; smoothOps++
                }
                MmDriftCtl.INSERT -> {
                    if (!drift.lastQuiet && hist >= mx && n + mx < cap) {
                        // Voiced segment: search back 5–15 ms for the most similar piece, crossfade, then repeat it (play |d| more samples)
                        for (i in 0 until mx + ov) work[i] = buf[(r - mx + i + cap) % cap]
                        val d = MmStretch.bestShift(work, mx, -mx, -MmStretch.MIN_SHIFT)   // d < 0
                        for (k in 0 until ov) { val ww = MmStretch.w(k, ov); buf[(r + d + k + cap) % cap] = (work[mx + k] * (1 - ww) + work[mx + d + k] * ww).toInt().coerceIn(-32768, 32767).toShort() }
                        r = (r + d + cap) % cap; n -= d; hist += d; addIns(-d); smoothOps++
                    } else {
                        // Low-energy segment gets silence directly (the 2 ms ramp on each side is guaranteed by the surrounding audio itself being very quiet); with not enough history, PLC
                        plc(dst, 0, len, if (peekQuiet(frame)) 0 else len)
                        addIns(len)
                        return len
                    }
                }
            }
        }
        val k = minOf(len, n)
        for (i in 0 until k) { dst[i] = buf[r]; r = (r + 1) % cap }
        n -= k; hist = minOf(hist + k, cap - n)
        if (needFadeIn && k > 0) { MmDsp.fadeIn(dst, 0, minOf(fade, k)); needFadeIn = false }
        if (k < len) {
            // Underrun: after the tail, fill with PLC (mirrored decay, at most 10 ms), the rest silence; re-prebuffer
            plc(dst, k, len - k, minOf(len - k, frame))
            primed = false; underruns++; needFadeIn = true; drift.reset(); hist = 0
        }
        if (len >= frame) System.arraycopy(dst, len - frame, last, 0, frame)
        return k
    }

    /** Write [count] samples starting at dst[off]: the first [plcN] are a mirror of the end of the previous segment (continuous, no jump) decaying linearly to 0, the rest are 0 */
    private fun plc(dst: ShortArray, off: Int, count: Int, plcN: Int) {
        val src = if (off > 0) null else last
        for (i in 0 until count) {
            dst[off + i] = if (i < plcN) {
                val j = i + 1
                val v = if (src == null) dst[(off - j).coerceAtLeast(0)].toInt() else src[(frame - j).coerceAtLeast(0)].toInt()
                (v * (plcN - i) / (plcN + 1)).toShort()
            } else 0
        }
        if (plcN > 0) plcFrames++
    }
}


/** Simple quantile (used for log summaries) */
internal fun mmPct(a: List<Int>, p: Double): Int = if (a.isEmpty()) -1 else a.sorted()[((a.size - 1) * p).toInt()]

/**
 * Inference node end-to-end latency (round 6, requester side, pure logic, thread-safe).
 * The sender thread calls [onSend] for each frame sent (returns the timestamp to send when due); [onRx] is called when audio returned by the node arrives (sample position in the return stream + time);
 * [onReply] is called when the node's reply arrives. Either the reply or its audio may come first: a sample is produced only when both are present.
 */
class MmVcTiming(private val intervalMs: Long = 200, private val windowMs: Long = 10_000) {
    /** Per-segment times of one block (milliseconds): uplink, block assembly wait, inference, node return buffer, downlink, total (requester sends → requester receives) */
    data class Sample(val up: Int, val wait: Int, val infer: Int, val outBuf: Int, val down: Int, val total: Int, val gated: Boolean, val atMs: Long)
    private var nextId = 1
    private var lastMarkMs = 0L
    private val sent = HashMap<Int, Long>()                       // id → t1
    private val waiting = ArrayList<Pair<MmVcMark, Long>>()      // reply arrived, audio not yet: (reply, t4)
    private val rx = java.util.ArrayDeque<LongArray>()            // [end position of the return stream samples, time]
    private val off = java.util.ArrayDeque<LongArray>()           // [time, round trip, θ]
    private val win = java.util.ArrayDeque<Sample>()
    @Volatile var last: Sample? = null; private set
    /** Current clock offset θ (node − this device, milliseconds) and the control round trip of the one that estimated it */
    @Volatile var theta = 0L; private set
    @Volatile var thetaRtt = -1; private set
    var lost = 0L; private set

    @Synchronized fun reset() { sent.clear(); waiting.clear(); rx.clear(); off.clear(); win.clear(); last = null; lastMarkMs = 0 }

    /** Sender thread: a frame was just sent ([pos] = start sample position of this frame). Returns a timestamp when due (the caller sends it) */
    @Synchronized fun onSend(pos: Int, nowMs: Long): MmVcMark? {
        if (nowMs - lastMarkMs < intervalMs) return null
        lastMarkMs = nowMs
        val id = nextId++
        sent[id] = nowMs
        if (sent.size > 100) { val old = sent.keys.minOrNull(); if (old != null) { sent.remove(old); lost++ } }
        return MmVcMark(0, id, nowMs, pos)
    }

    /** Return audio received: [endPos] = sample position of the end of this frame in the return stream */
    @Synchronized fun onRx(endPos: Int, nowMs: Long) {
        rx.addLast(longArrayOf(endPos.toLong() and 0xffffffffL, nowMs))
        while (rx.size > 1000) rx.removeFirst()
        if (waiting.isNotEmpty()) { val it = waiting.iterator(); while (it.hasNext()) { val (m, t4) = it.next(); val tb = rxTime(m.outPos); if (tb != null) { it.remove(); finish(m, t4, tb) } else if (nowMs - t4 > 5000) { it.remove(); lost++ } } }
    }

    private fun rxTime(outPos: Int): Long? {
        val p = outPos.toLong() and 0xffffffffL
        for (e in rx) if (e[0] > p) return e[1]
        return null
    }

    /** Node reply ([t4] = time received on this device) */
    @Synchronized fun onReply(m: MmVcMark, t4: Long) {
        if (m.kind != 1 || sent.remove(m.id) == null) return
        val rtt = ((t4 - m.t1) - (m.t3 - m.t2)).toInt()
        val th = ((m.t2 - m.t1) + (m.t3 - t4)) / 2
        off.addLast(longArrayOf(t4, rtt.toLong(), th))
        while (off.isNotEmpty() && t4 - off.first()[0] > 30_000) off.removeFirst()
        off.minByOrNull { it[1] }?.let { theta = it[2]; thetaRtt = it[1].toInt() }
        if (m.flags and MmVcMark.F_NOBLOCK != 0) { lost++; return }
        val tb = rxTime(m.outPos)
        if (tb != null) finish(m, t4, tb) else { waiting.add(m to t4); if (waiting.size > 50) { waiting.removeAt(0); lost++ } }
    }

    private fun finish(m: MmVcMark, t4: Long, tBack: Long) {
        val th = theta
        val up = (m.tRecv - th - m.t1).toInt()
        val down = (tBack - (m.tSend - th)).toInt()
        val s = Sample(up, (m.tInfer0 - m.tRecv).toInt(), (m.tInfer1 - m.tInfer0).toInt(), (m.tSend - m.tInfer1).toInt(), down, (tBack - m.t1).toInt(), m.flags and MmVcMark.F_GATED != 0, t4)
        last = s
        win.addLast(s)
        while (win.isNotEmpty() && t4 - win.first().atMs > windowMs) win.removeFirst()
    }

    /** Samples of the most recent window (for summaries) */
    @Synchronized fun window(): List<Sample> = win.toList()
    /** End-to-end median over the last 2 s (for UI display, jitters less); -1 if no samples */
    @Synchronized fun currentMs(nowMs: Long): Int = mmPct(win.filter { nowMs - it.atMs < 2000 }.map { it.total }, .5).let { if (it < 0) last?.takeIf { l -> nowMs - l.atMs < 5000 }?.total ?: -1 else it }

    /** One-line summary: p50/p95, per-segment p50 (log) */
    fun summary(): String {
        val w = window(); if (w.isEmpty()) return "无样本（丢 $lost）"
        val v = w.filter { !it.gated }
        fun f(sel: (Sample) -> Int, l: List<Sample> = w) = "${mmPct(l.map(sel), .5)}/${mmPct(l.map(sel), .95)}"
        return "端到端 p50/p95 ${f({ it.total })}ms（${w.size} 个，其中静音 ${w.size - v.size}）= 上行 ${f({ it.up })} + 凑块 ${f({ it.wait })} + 推理 ${f({ it.infer }, v.ifEmpty { w })}" +
            " + 回传缓冲 ${f({ it.outBuf })} + 下行 ${f({ it.down })}；时钟差 ${theta}ms（往返 ${thetaRtt}ms 估计），丢 $lost"
    }
}

/**
 * Node-side timestamps (round 6, pure logic, thread-safe): follows the requester's sample position all the way through "arrival → inference block start / end → returned out".
 *  - [onReq]: a timestamp request was received; [onIn]: a frame of original sound was received (requester position end + time);
 *  - [onBlock]: each engine block (input position range, start / end time, whether a silent block, the write start of this block's output in the return buffer);
 *  - [onSent]: called after each frame the return thread sends (consumed write position = total written − buffer remainder; end position of this frame in the return stream). Completed timestamps go back via [send].
 */
class MmVcNodeTiming(private val now: () -> Long = { System.currentTimeMillis() }) {
    private class P(val m: MmVcMark, val t2: Long) { var tRecv = 0L; var t0 = 0L; var t1e = 0L; var outW = -1L; var gated = false }
    private val pend = ArrayList<P>()
    private val inRing = java.util.ArrayDeque<LongArray>()   // [position end, time]
    @Synchronized fun reset() { pend.clear(); inRing.clear() }

    @Synchronized fun onReq(m: MmVcMark, t2: Long) {
        if (m.kind != 0) return
        val p = P(m, t2); val pos = m.pos.toLong() and 0xffffffffL
        for (e in inRing) if (e[0] > pos) { p.tRecv = e[1]; break }
        pend.add(p); if (pend.size > 60) pend.removeAt(0)
    }

    @Synchronized fun onIn(endPos: Int, t: Long) {
        val e = endPos.toLong() and 0xffffffffL
        inRing.addLast(longArrayOf(e, t)); while (inRing.size > 600) inRing.removeFirst()
        for (p in pend) if (p.tRecv == 0L && (p.m.pos.toLong() and 0xffffffffL) < e) p.tRecv = t
    }

    /** Inference block: the input is the requester position [inStart, inEnd), and the output is written to the return buffer from position [outStartW] (one-to-one with the input) */
    @Synchronized fun onBlock(inStart: Long, inEnd: Long, t0: Long, t1: Long, gated: Boolean, outStartW: Long) {
        for (p in pend) {
            if (p.outW >= 0) continue
            val pos = p.m.pos.toLong() and 0xffffffffL
            if (pos in inStart until inEnd) { p.t0 = t0; p.t1e = t1; p.gated = gated; p.outW = outStartW + (pos - inStart) }
        }
    }

    /** After the return thread sends a frame: [consumedW] = write position the return buffer has been consumed up to; [txEndPos] = end position of this frame in the return stream. Returns the timestamp to reply to the requester */
    @Synchronized fun onSent(consumedW: Long, txEndPos: Int): List<MmVcMark> {
        if (pend.isEmpty()) return emptyList()
        val t = now(); val out = ArrayList<MmVcMark>()
        val it = pend.iterator()
        while (it.hasNext()) {
            val p = it.next()
            val stale = t - p.t2 > 5000
            if ((p.outW in 0..consumedW) || stale) {
                it.remove()
                val back = (consumedW - p.outW).coerceIn(0, MmLink.FRAME.toLong()).toInt()
                val tr = if (p.tRecv > 0) p.tRecv else p.t2
                out += p.m.copy(kind = 1, t2 = p.t2, tRecv = tr, tInfer0 = if (p.t0 > 0) p.t0 else tr, tInfer1 = if (p.t1e > 0) p.t1e else tr, tSend = t, t3 = now(),
                    outPos = txEndPos - back, flags = (if (p.gated) MmVcMark.F_GATED else 0) or (if (p.outW < 0) MmVcMark.F_NOBLOCK else 0))
            }
        }
        return out
    }
}
