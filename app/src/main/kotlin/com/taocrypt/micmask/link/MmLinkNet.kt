package com.taocrypt.micmask.link

import java.io.DataInputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/*
 * MicMask Link v1 network layer (java.net only, no Android dependency; shared by phone and desktop).
 * One session = one TCP (handshake, control, audio when necessary) + one UDP path (audio), bidirectional: either end can send and receive, as declared by CAPS.
 * Listener = server (shows the pairing code), initiator = client (enters the pairing code). See docs/link-protocol.md for the spec.
 */

private fun nowMs() = System.currentTimeMillis()

/** This end's identity and preferences */
class MmLinkConfig(
    val deviceId: ByteArray,
    val name: String,
    val platform: String,
    /** Combination of MmLink.CAP_SEND / CAP_RECV; CAP_OPUS and CAP_PCM are added automatically */
    val intent: Int,
    /** This end's preferred codec: as receiver it is the "receive preference" (new-version senders send by it); as sender it is used when [followPeerCodec] = false or the peer is an old version */
    val preferCodec: Int = MmLink.CODEC_OPUS,
    val opusBitrate: Int = MmOpusEncoder.DEFAULT_BITRATE,
    /** Send codec follows the receiver's preference (default, "receiver preference first"); false = always use this end's [preferCodec] */
    val followPeerCodec: Boolean = true,
    /** "Unencrypted in tunnel" (round 6): CAP_PLAIN is declared only if this connection really is inside a VPN / tailnet tunnel ([MmNet.tunnelOf]); plaintext is used only when both sides declare it */
    val plainInTunnel: Boolean = false,
    /** Extra capability bits (round 6: CAP_MON = supports returning a monitor stream) */
    val extraCaps: Int = 0,
) {
    val caps get() = capsFor(intent)
    fun capsFor(intent: Int) = MmCaps(intent or MmLink.CAP_OPUS or MmLink.CAP_PCM or MmLink.CAP_PREF_RX or extraCaps, preferCodec, opusBitrate)
}

/**
 * Reserved interface for the Tailscale online plugin (2.1.1-alpha.13 defines only the interface, default empty implementation [None]; plugin download, library loading and implementation are provided by the plugin subtask, integrated last).
 * Pure Kotlin, shared by both ends. When enabled:
 *  - [tailnetAddrs]: this device's addresses in the tailnet (100.64.0.0/10, fd7a:115c:a1e0::/48), merged into "this device's addresses" and the QR code;
 *  - [expose]: expose this device's listening port (TCP + UDP, same number) to the tailnet (needed in userspace / tsnet mode; in kernel TUN mode listening on 0.0.0.0 is enough, return true);
 *  - [route]: when connecting to a tailnet address, give a local proxy port (userspace mode has no system route); returning null = connect directly (reachable via the system route, or not a tailnet address).
 * All methods must return quickly and not throw (the implementation handles that itself), and may be called on any thread.
 */
interface TsBridge {
    /** Local proxy route: TCP connects to [tcpHost]:[tcpPort]; UDP goes to [udpHost]:[udpPort] (null = the proxy doesn't forward UDP, audio goes over TCP) */
    data class Route(val tcpHost: String, val tcpPort: Int, val udpHost: String?, val udpPort: Int)
    val enabled: Boolean
    fun tailnetAddrs(): List<String>
    fun expose(port: Int): Boolean
    fun unexpose(port: Int)
    fun route(host: String, port: Int): Route?

    object None : TsBridge {
        override val enabled get() = false
        override fun tailnetAddrs() = emptyList<String>()
        override fun expose(port: Int) = false
        override fun unexpose(port: Int) {}
        override fun route(host: String, port: Int): Route? = null
    }
    companion object {
        /** Current implementation; replaced after the plugin loads successfully, set back to [None] when disabled */
        @Volatile var current: TsBridge = None
    }
}

/** Session callbacks */
interface MmSessionListener {
    /** In-order, decoded (including FEC/PLC filled frames) 48 kHz mono 10 ms PCM; called back on the network thread, don't block */
    fun onPcm(s: MmSession, pcm: ShortArray) {}
    fun onCaps(s: MmSession, peer: MmCaps) {}
    /** Status sent by the peer (inference node) (round 5 M_VC) */
    fun onVc(s: MmSession, st: MmVcStat) {}
    /** Inference node latency timestamps (round 6 M_VC_MARK; requester receives a reply / node receives a request) */
    fun onVcMark(s: MmSession, m: MmVcMark) {}
    /** Voiceprint gate parameters sent by the requester (round 6 M_VC_VP, received by the node) */
    fun onVcVp(s: MmSession, vp: MmVcVp) {}
    /** Monitor stream returned by the peer (round 6, AF_MON frames, already decoded 10 ms): used only as monitor, not injected / not played out loud. [originTs] = sample position when this end originally sent it */
    fun onMonitor(s: MmSession, pcm: ShortArray, originTs: Int) {}
    fun onClosed(s: MmSession, reason: String) {}
}

class MmSession internal constructor(
    private val sock: Socket,
    private val inp: DataInputStream,
    val isClient: Boolean,
    private val keys: MmKeys,
    val peerHello: MmHello,
    val connId: Int,
    val version: Int,
    private val cfg: MmLinkConfig,
    private val tcpOnly: Boolean,
    private val listener: MmSessionListener,
    private val log: (String) -> Unit,
) {
    val peerName get() = peerHello.name
    /** Peer device ID (the 16 bytes in HELLO, 32 hex digits): the same device is recognized even if its address changed */
    val peerId: String get() = MmNet.hex(peerHello.deviceId)
    val peerPlatform get() = peerHello.platform
    val peerIp: InetAddress = sock.inetAddress
    @Volatile var peerCaps: MmCaps? = null; private set
    @Volatile var closed = false; private set
    @Volatile var closeReason = ""; private set
    @Volatile var rttMs = -1; private set
    @Volatile var peerStats: MmStats? = null; private set
    /** Latest status sent by the peer (inference node); none = the peer is not a node or is an old version */
    @Volatile var peerVc: MmVcStat? = null; private set
    @Volatile var peerVcMs = 0L; private set
    @Volatile var lastRxMs = nowMs(); private set
    /** Whether this end sends audio over UDP (true) or TCP */
    @Volatile var udpTx = false; private set
    @Volatile var txCodec = -1; private set
    @Volatile var rxCodec = -1; private set
    /** Intent this end currently declares (CAP_SEND / CAP_RECV); can be changed within a session via [updateIntent] (bidirectional on one session) */
    @Volatile var intent = cfg.intent; private set
    /** Whether the most recently received audio frame came over UDP (true) or the inner TCP AUDIO (false) */
    @Volatile var rxViaUdp = false; private set
    /** Number of old audio frames dropped when the TCP send queue backs up (so latency doesn't keep growing when the link stalls) */
    @Volatile var tcpAudioDropped = 0L; private set
    /** Current heartbeat timeout (milliseconds): max(5 s, 8 × max RTT in the last 30 s), at least 10 s when audio goes over TCP, at most 20 s */
    @Volatile var heartbeatMs = HEARTBEAT_MS; private set
    @Volatile var udpProbesTx = 0L; private set
    @Volatile var udpProbesRx = 0L; private set
    /** The tunnel this connection is in (Tailscale / ZeroTier / EasyTier / VPN); empty = LAN / direct public connection (round 6) */
    val tunnel: String = testTunnel ?: runCatching { MmNet.tunnelOf(sock.inetAddress, sock.localAddress) }.getOrDefault("")
    /** This end declared CAP_PLAIN (user allowed + really inside a tunnel) */
    val plainAllowed get() = cfg.plainInTunnel && tunnel.isNotEmpty()
    /** Audio actually goes in plaintext: both sides declared CAP_PLAIN */
    val plain get() = plainAllowed && peerCaps?.let { it.flags and MmLink.CAP_PLAIN != 0 } == true
    val encrypted get() = !plain
    /** Sample position after the most recent frame this end sent (sender ts) */
    val txPos get() = tsSamples
    /** End position of the frame most recently handed to [MmSessionListener.onPcm] (peer sender ts; PLC-filled frames are estimated at +10 ms) */
    @Volatile var rxPos = 0; private set
    /** Callback for each frame sent (sender thread, [pos] = start position of this frame): used by the inference node for timestamps, don't block */
    @Volatile var txHook: ((pos: Int, tMs: Long) -> Unit)? = null
    /** Monitor stream (monitor) round trip: sent from this end → returned by the peer and arrived (milliseconds, latest value); -1 if none */
    @Volatile var monLatencyMs = -1; private set
    @Volatile var monFrames = 0L; private set
    @Volatile var monTxFrames = 0L; private set

    // Statistics
    @Volatile var txPackets = 0L; private set
    @Volatile var txBytes = 0L; private set
    @Volatile var rxPackets = 0L; private set
    @Volatile var rxBytes = 0L; private set
    @Volatile var rxRejected = 0L; private set
    @Volatile var lastAudioMs = 0L; private set
    val rxLost get() = reorder.lost
    val rxLate get() = reorder.late
    val rxReordered get() = reorder.reordered
    val jitterMs get() = jitter.jitterMs
    val plcFrames get() = opusDec?.plcFrames ?: 0L
    val fecFrames get() = opusDec?.fecFrames ?: 0L
    /** Set by the upper layer: this end's receive buffer (milliseconds), sent back to the sender with STATS */
    @Volatile var localBufMs: () -> Int = { 0 }

    private val out: OutputStream = sock.getOutputStream()
    private val wLock = Any()
    // TCP send queue: the caller (audio thread) only enqueues and never blocks, the writer thread writes the socket; if the audio backlog exceeds TCP_AUDIO_Q frames the oldest audio is dropped
    private class OutFrame(val b: ByteArray, val audio: Boolean)
    private val outQ = java.util.ArrayDeque<OutFrame>()
    private val qLock = Object()
    private var outAudioN = 0
    @Volatile private var writer: Thread? = null
    private val closing = java.util.concurrent.atomic.AtomicBoolean(false)
    private val rttHist = java.util.ArrayDeque<Pair<Long, Int>>()
    private var ctrlCtr = 0L
    private val ctrlReplay = ReplayWindow()
    private val udpReplay = ReplayWindow()
    private var udpPn = 0
    private var seq = 0
    private var tsSamples = 0
    private val pend = ShortArray(MmLink.FRAME)
    private var pendN = 0
    private var opusEnc: MmOpusEncoder? = null
    @Volatile private var opusDec: MmOpusDecoder? = null
    private val reorder = SeqReorder<MmAudio>()
    private val jitter = JitterMeter()
    private val rxLock = Any()

    // UDP: the client has its own socket; the server shares the listening socket (udpShared)
    internal var udp: DatagramSocket? = null
    @Volatile internal var udpPeer: SocketAddress? = null
    @Volatile private var probeAcked = false
    private val startMs = nowMs()
    /** Client: last time a probe reply was received; server: last time a probe was received */
    @Volatile private var lastProbeRxMs = 0L
    /** Server: number of probes received after UDP_OK (new-version clients keep sending keep-alive probes; old versions stop probing once through, so UDP being down can't be inferred from that) */
    @Volatile private var probesAfterOk = 0
    @Volatile private var udpFallbackLogged = false
    @Volatile private var oversizeLogged = false
    @Volatile private var plainLogged = false

    internal fun start(clientUdp: DatagramSocket?, serverUdpAddr: SocketAddress?) {
        sock.soTimeout = 1000
        if (isClient && !tcpOnly && clientUdp != null) { udp = clientUdp; udpPeer = serverUdpAddr; Thread({ clientUdpLoop(clientUdp) }, "mml-udp").apply { isDaemon = true }.start() }
        writer = Thread({ writeLoop() }, "mml-wr").apply { isDaemon = true; start() }
        sendCtrl(myCaps(intent).encode())
        if (cfg.plainInTunnel) log(if (tunnel.isNotEmpty()) "Connection is inside a tunnel ($tunnel); this end allows unencrypted audio (waiting for the peer to allow it too)" else "Connection is not inside a VPN tunnel: unencrypted is not allowed, audio stays encrypted as usual")
        Thread({ readLoop() }, "mml-rd").apply { isDaemon = true }.start()
        Thread({ tick() }, "mml-tick").apply { isDaemon = true }.start()
    }

    // ------------------------------------------------------------------ Control

    private fun sendCtrl(inner: ByteArray, audio: Boolean = false) {
        synchronized(wLock) {
            if (closed) return
            val f = MmWire.seal(keys.txCtrl, ctrlCtr++, inner)
            synchronized(qLock) {
                if (audio && outAudioN >= TCP_AUDIO_Q) {
                    val it = outQ.iterator()
                    while (it.hasNext()) { if (it.next().audio) { it.remove(); outAudioN--; tcpAudioDropped++; break } }
                }
                outQ.addLast(OutFrame(f, audio)); if (audio) outAudioN++
                qLock.notifyAll()
            }
        }
    }

    /** Writer thread: writes the socket in enqueue order (so the SEALED counter keeps increasing; dropped audio frames only leave gaps in the counter, which the receiver's sliding window accepts) */
    private fun writeLoop() {
        try {
            while (true) {
                val f = synchronized(qLock) {
                    if (outQ.isEmpty()) { if (closed) return; qLock.wait(200) }
                    outQ.pollFirst()?.also { if (it.audio) outAudioN-- }
                } ?: continue
                out.write(f.b)
                if (synchronized(qLock) { outQ.isEmpty() }) out.flush()
            }
        } catch (t: Throwable) {
            if (!closed) close("发送失败：${t.message ?: t.javaClass.simpleName}", sendBye = false)
        }
    }

    /** Change this end's intent within a session (e.g. "Receive" turned on while sending → the same session receives too); resends CAPS. An old-version peer receiving a second CAPS just updates its capabilities */
    fun updateIntent(newIntent: Int) {
        if (closed || newIntent == intent) return
        intent = newIntent
        runCatching { sendCtrl(myCaps(newIntent).encode()) }
        log("This end's intent changed to: ${intentText(newIntent)}")
    }

    /** Inference node (round 5): send status to the requester. An old-version peer ignores this message */
    fun sendVc(st: MmVcStat) { if (!closed) runCatching { sendCtrl(st.encode()) } }
    /** Inference node latency timestamps / reply (round 6) */
    fun sendVcMark(m: MmVcMark) { if (!closed) runCatching { sendCtrl(m.encode()) } }
    /** Requester's voiceprint gate parameters (round 6) */
    fun sendVcVp(v: MmVcVp) { if (!closed) runCatching { sendCtrl(v.encode()) } }

    /** This end's CAPS: intent + codec capabilities + extra capabilities + CAP_PLAIN when unencrypted is allowed */
    private fun myCaps(i: Int): MmCaps = cfg.capsFor(i).let { if (plainAllowed) it.copy(flags = it.flags or MmLink.CAP_PLAIN) else it }

    /** Change the send codec (e.g. the upper layer wants to fix PCM / Opus); if the peer doesn't support Opus only PCM is possible. Returns the codec actually in effect */
    fun setTxCodec(codec: Int): Int {
        val c = if (codec == MmLink.CODEC_OPUS && peerCaps?.opus != false) MmLink.CODEC_OPUS else MmLink.CODEC_PCM16
        if (c != txCodec) { txCodec = c; log("Send codec changed to ${if (c == MmLink.CODEC_OPUS) "Opus" else "PCM"}") }
        return c
    }

    private fun readLoop() {
        try {
            while (!closed) {
                val (t, body) = try { MmWire.readFrame(inp) } catch (_: SocketTimeoutException) { continue }
                lastRxMs = nowMs()
                when (t) {
                    MmLink.T_SEALED -> onCtrl(MmWire.open(keys.rxCtrl, body, ctrlReplay))
                    MmLink.T_PLAIN_AUDIO -> if (plainAllowed) { val i = BIn(body); i.u8(); rxViaUdp = false; onAudio(MmWire.tcpAudioDecode(i)) } else rxRejected++
                    MmLink.T_ERROR -> { val i = BIn(body); val c = i.u8(); throw MmLinkException(c, "对方报错：${runCatching { i.str8() }.getOrDefault("")}") }
                    else -> throw MmLinkException(MmLink.E_PROTOCOL, "握手后收到未知帧 $t")
                }
            }
        } catch (t: Throwable) { close(if (closed) closeReason else "连接断开：${t.message ?: t.javaClass.simpleName}", sendBye = false) }
    }

    private fun onCtrl(m: ByteArray) {
        val i = BIn(m)
        when (i.u8()) {
            MmLink.M_CAPS -> {
                val c = MmCaps.decode(i); val wasPlain = plain; peerCaps = c
                txCodec = MmCaps.pickCodec(myCaps(intent), c, cfg.followPeerCodec)
                if (plain != wasPlain || (plainAllowed && peerCaps != null && !plain && !plainLogged)) { plainLogged = true
                    log(if (plain) "Both sides allow unencrypted: audio now goes in plaintext (tunnel $tunnel; handshake and control messages are still encrypted)" else "Peer doesn't allow unencrypted (or is an old version), audio stays encrypted as usual") }
                log("Peer capabilities: ${intentText(c.flags)} preference=${if (c.preferCodec == MmLink.CODEC_OPUS) "Opus" else "PCM"}${if (c.prefRx) " (receive preference)" else " (old version)"}; " +
                    "this end's send codec=${if (txCodec == MmLink.CODEC_OPUS) "Opus" else "PCM"}${if (cfg.followPeerCodec && c.prefRx) " (follows receiver)" else ""}")
                listener.onCaps(this, c)
            }
            MmLink.M_PING -> sendCtrl(BOut().u8(MmLink.M_PONG).u64(i.u64()).toBytes())
            MmLink.M_PONG -> { val r = (nowMs() - i.u64()).toInt(); if (r in 0..60_000) { rttMs = r; synchronized(rttHist) { rttHist.addLast(nowMs() to r) } } }
            MmLink.M_STATS -> peerStats = MmStats.decode(i)
            MmLink.M_BYE -> close("对方已断开：${runCatching { i.str8() }.getOrDefault("")}", sendBye = false)
            MmLink.M_AUDIO -> { rxViaUdp = false; onAudio(MmWire.tcpAudioDecode(i)) }
            MmLink.M_VC -> { val v = MmVcStat.decode(i); peerVc = v; peerVcMs = nowMs(); listener.onVc(this, v) }
            MmLink.M_VC_MARK -> listener.onVcMark(this, MmVcMark.decode(i))
            MmLink.M_VC_VP -> listener.onVcVp(this, MmVcVp.decode(i))
            MmLink.M_UDP_OK -> { if (!isClient && udpPeer != null && !udpTx) { udpTx = true; probesAfterOk = 0; lastProbeRxMs = nowMs(); log("UDP is up in both directions, audio switches to UDP") } }
            else -> {}  // unknown messages are ignored (forward compatible)
        }
    }

    /** Every second: ping, send STATS back to the sender, heartbeat check, client UDP probe */
    private fun tick() {
        var n = 0
        while (!closed) {
            try { Thread.sleep(250) } catch (_: InterruptedException) { break }
            n++
            if (isClient && !tcpOnly) clientProbeTick(n)
            if (!isClient && udpTx && probesAfterOk >= 2 && nowMs() - lastProbeRxMs > MmLink.UDP_DEAD_MS) {
                udpTx = false; probesAfterOk = 0
                log("UDP path had no probe for ${MmLink.UDP_DEAD_MS / 1000.0} s, audio switches to TCP (switches back automatically when UDP recovers)")
            }
            if (n % 4 != 0) continue
            runCatching {
                sendCtrl(BOut().u8(MmLink.M_PING).u64(nowMs()).toBytes())
                if (rxPackets > 0) {
                    val total = rxPackets + rxLost
                    val buf = localBufMs()
                    sendCtrl(MmStats(rttMs.coerceAtLeast(0), jitter.jitterMs, if (total > 0) rxLost.toFloat() / total else 0f, buf, buf + rttMs.coerceAtLeast(0) / 2 + 10).encode())
                }
            }.onFailure { close("发送控制消息失败：${it.message}", sendBye = false) }
            heartbeatMs = adaptiveHeartbeat()
            if (nowMs() - lastRxMs > heartbeatMs) close("心跳超时（${heartbeatMs / 1000.0} 秒没收到对方消息，最近 RTT ${rttMs} ms）", sendBye = false)
        }
    }

    // ------------------------------------------------------------------ UDP

    /** Heartbeat timeout adapts to the link: an occasional RTT spike (tunnel retransmission) doesn't drop the connection; a real break is detected in at most 20 s */
    private fun adaptiveHeartbeat(): Long {
        val now = nowMs()
        val maxRtt = synchronized(rttHist) { while (rttHist.isNotEmpty() && now - rttHist.first().first > 30_000) rttHist.removeFirst(); rttHist.maxOfOrNull { it.second } ?: 0 }
        val tcpAudio = (lastAudioMs > 0 && !rxViaUdp) || (txPackets > 0 && !udpTx)
        return heartbeatFor(maxRtt, tcpAudio)
    }

    /**
     * Client probe cadence (called every 250 ms): while not up, once per 0.5 s for the first 1.5 s, then once per 2 s (audio keeps going over TCP, uninterrupted);
     * once up, a keep-alive once per 1 s; if no reply arrives for UDP_DEAD_MS consecutively, switch back to TCP, and switch to UDP again once replies resume (resend UDP_OK).
     */
    private fun clientProbeTick(n: Int) {
        val now = nowMs()
        if (!probeAcked) {
            val early = now - startMs < MmLink.UDP_FALLBACK_MS
            if (!early && !udpFallbackLogged) { udpFallbackLogged = true; log("UDP ${MmLink.UDP_FALLBACK_MS / 1000.0} 秒内没有回应（已发探测 $udpProbesTx 个，收到 $udpProbesRx 个；目标 $udpPeer），音频走 TCP（继续低频探测，通了自动切到 UDP）") }
            if (if (early) n % 2 == 0 else n % 8 == 0) sendProbe(false)
        } else {
            if (n % 4 == 0) sendProbe(false)
            if (udpTx && now - lastProbeRxMs > MmLink.UDP_DEAD_MS) {
                udpTx = false
                log("UDP path had no reply for ${MmLink.UDP_DEAD_MS / 1000.0} s (tunnel switch / NAT mapping expired?), audio switches to TCP")
            }
        }
    }

    private fun sendProbe(ack: Boolean) {
        val u = udp ?: return; val a = udpPeer ?: return
        val d = synchronized(wLock) { MmWire.udpProbe(keys.txAudio, connId, udpPn++, ack, nowMs()) }
        runCatching { u.send(DatagramPacket(d, d.size, a)); udpProbesTx++ }.onFailure { if (udpProbesTx == 0L) log("UDP probe send failed ($a): ${it.message}") }
    }

    private fun clientUdpLoop(u: DatagramSocket) {
        val buf = ByteArray(2048); val dp = DatagramPacket(buf, buf.size)
        u.soTimeout = 1000
        while (!closed) {
            try { dp.setData(buf); u.receive(dp) } catch (_: SocketTimeoutException) { continue } catch (t: Throwable) { if (!closed) log("UDP receive error: ${t.message}"); break }
            onDatagram(buf, dp.length, dp.socketAddress)
        }
    }

    /** Called by the server dispatcher or the client UDP thread */
    internal fun onDatagram(d: ByteArray, len: Int, from: SocketAddress) {
        val h = MmWire.udpPeek(d, len) ?: return
        if (h.second != connId) { rxRejected++; return }
        val pn = h.third.toLong() and 0xffffffffL
        when (h.first) {
            MmLink.U_AUDIO, MmLink.U_AUDIO_PLAIN -> {
                val a = (if (h.first == MmLink.U_AUDIO_PLAIN) { if (!plainAllowed) { rxRejected++; return }; MmWire.udpOpenAudioPlain(d, len) }
                         else MmWire.udpOpenAudio(keys.rxAudio, d, len)) ?: run { rxRejected++; return }
                if (!udpReplay.accept(pn)) { rxRejected++; return }
                if (!isClient) udpPeer = from
                lastRxMs = nowMs(); rxViaUdp = true
                onAudio(a)
            }
            MmLink.U_PROBE, MmLink.U_PROBE_ACK -> {
                MmWire.udpOpenProbe(keys.rxAudio, d, len) ?: run { rxRejected++; return }
                if (!udpReplay.accept(pn)) { rxRejected++; return }
                udpProbesRx++; lastRxMs = nowMs()
                if (!isClient && h.first == MmLink.U_PROBE) {
                    val first = udpPeer == null; udpPeer = from; lastProbeRxMs = nowMs(); if (udpTx) probesAfterOk++
                    sendProbe(true)
                    if (first) log("Received UDP probe $from${if ((from as? InetSocketAddress)?.address != peerIp) " (source differs from the TCP peer ${peerIp.hostAddress}: a tunnel / proxy changed the TCP source address; accepted by authentication, reply goes to $from)" else ""}")
                }
                if (isClient && h.first == MmLink.U_PROBE_ACK) {
                    lastProbeRxMs = nowMs()
                    if (!probeAcked || !udpTx) {
                        val again = probeAcked
                        probeAcked = true; udpTx = true
                        runCatching { sendCtrl(byteArrayOf(MmLink.M_UDP_OK.toByte())) }
                        log(if (again) "UDP recovered, audio switches back to UDP" else "UDP is up in both directions (${nowMs() - startMs} ms), audio goes over UDP")
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ Receive

    private fun onAudio(a: MmAudio) {
        synchronized(rxLock) {
            if (closed) return
            if (a.samples != MmLink.FRAME || (a.codec != MmLink.CODEC_PCM16 && a.codec != MmLink.CODEC_OPUS) || (a.codec == MmLink.CODEC_PCM16 && a.data.size != MmLink.FRAME * 2)) { rxRejected++; return }
            if (a.flags and MmLink.AF_MON != 0) { onMonAudio(a); return }
            rxPackets++; rxBytes += a.data.size
            val t = nowMs(); lastAudioMs = t
            if (rxCodec != a.codec) { rxCodec = a.codec; if (a.codec == MmLink.CODEC_OPUS && opusDec == null) opusDec = MmOpusDecoder() }
            jitter.observe(t, (a.ts.toLong() and 0xffffffffL) / (MmLink.SR / 1000), 10)
            reorder.push(a.seq, a, ::deliver) { lost, next ->
                if (next.codec == MmLink.CODEC_OPUS) opusDec?.conceal(lost, next.data)?.forEach { rxPos += MmLink.FRAME; listener.onPcm(this, it) }
            }
        }
    }

    private fun deliver(a: MmAudio) {
        val pcm = if (a.codec == MmLink.CODEC_OPUS) runCatching { opusDec!!.decode(a.data) }.getOrElse { rxRejected++; return } else MmWire.bytesToPcm(a.data)
        rxPos = a.ts + MmLink.FRAME
        if (pcm.isNotEmpty()) listener.onPcm(this, pcm)
    }

    // ------------------------------------------------------------------ Monitor stream (round 6, monitor)

    private val monReorder = SeqReorder<MmAudio>()
    @Volatile private var monDec: MmOpusDecoder? = null
    private var monEnc: MmOpusEncoder? = null
    private var monSeq = 0
    private val monLock = Any()
    /** Frames sent by this end: ts → send time (ring, about 5 s), used to compute the monitor stream round trip */
    private val txTimes = LongArray(512)
    private val txTsAt = IntArray(512) { -1 }

    private fun onMonAudio(a: MmAudio) {
        monReorder.push(a.seq, a, { m ->
            val pcm = if (m.codec == MmLink.CODEC_OPUS) runCatching { (monDec ?: MmOpusDecoder().also { monDec = it }).decode(m.data) }.getOrNull() else MmWire.bytesToPcm(m.data)
            if (pcm != null && pcm.isNotEmpty()) {
                val slot = (m.ts / MmLink.FRAME and 0x7fffffff) % txTimes.size
                if (txTsAt[slot] == m.ts) monLatencyMs = (nowMs() - txTimes[slot]).toInt()
                monFrames++
                listener.onMonitor(this, pcm, m.ts)
            }
        }) { _, _ -> }
    }

    /** The peer requested the monitor stream (CAP_MON_REQ): returned only if this end is willing and declared CAP_MON */
    val peerWantsMonitor get() = peerCaps?.let { it.flags and MmLink.CAP_MON_REQ != 0 } == true && cfg.extraCaps and MmLink.CAP_MON != 0

    /**
     * Return one frame of the monitor stream (10 ms, 48 kHz mono): [originTs] = position of this sound in the peer's send stream ([rxPos] − 480 when it was received).
     * Independent seq, low-bitrate Opus (PCM if the peer doesn't support Opus), not limited by this end's intent; does nothing when the peer hasn't requested it.
     */
    fun sendMonitor(pcm: ShortArray, originTs: Int) {
        if (closed || !peerWantsMonitor || pcm.size != MmLink.FRAME) return
        val a = synchronized(monLock) {
            val opus = peerCaps?.opus == true
            val data = if (opus) (monEnc ?: MmOpusEncoder(MmLink.MON_BITRATE).also { monEnc = it }).encode(pcm) else MmWire.pcmToBytes(pcm, 0, MmLink.FRAME)
            MmAudio(monSeq, originTs, if (opus) MmLink.CODEC_OPUS else MmLink.CODEC_PCM16, MmLink.AF_MON, MmLink.FRAME, data).also { monSeq = if (monSeq == Int.MAX_VALUE) 0 else monSeq + 1 }
        }
        runCatching { sendAudio(a) }
        monTxFrames++
    }

    /** Send one audio frame (via UDP if UDP is up, otherwise TCP; plaintext when both sides allow unencrypted) */
    private fun sendAudio(a: MmAudio) {
        val u = udp; val dst = udpPeer
        val pl = plain
        if (udpTx && u != null && dst != null) {
            val d = synchronized(wLock) { if (pl) MmWire.udpAudioPlain(connId, udpPn++, a) else MmWire.udpAudio(keys.txAudio, connId, udpPn++, a) }
            if (d.size <= MmLink.MAX_UDP_DATAGRAM) { u.send(DatagramPacket(d, d.size, dst)); txBytes += d.size; return }
            if (!oversizeLogged) { oversizeLogged = true; log("Audio datagram of ${d.size} bytes exceeds ${MmLink.MAX_UDP_DATAGRAM} (tunnel MTU protection), such frames go over TCP instead") }
        }
        if (pl) sendRaw(MmWire.tcpPlainAudio(a)) else sendCtrl(MmWire.tcpAudio(a), audio = true)
        txBytes += a.data.size + 40
    }

    /** Plaintext TCP audio frames go straight into the send queue (same queue as SEALED frames, same drop-oldest rule) */
    private fun sendRaw(f: ByteArray) {
        synchronized(qLock) {
            if (closed) return
            if (outAudioN >= TCP_AUDIO_Q) { val it = outQ.iterator(); while (it.hasNext()) { if (it.next().audio) { it.remove(); outAudioN--; tcpAudioDropped++; break } } }
            outQ.addLast(OutFrame(f, true)); outAudioN++
            qLock.notifyAll()
        }
    }

    // ------------------------------------------------------------------ Send

    /** Actually send only if the peer declared it wants to receive (CAP_RECV) */
    val peerWantsAudio get() = peerCaps?.wantsRecv == true
    /** The peer declared it will send (CAP_SEND): its audio will arrive within the same session */
    val peerSends get() = peerCaps?.sends == true

    /** Append 48 kHz mono PCM (any length), accumulated to 10 ms, encoded and sent (nothing is sent when this end's intent lacks CAP_SEND) */
    fun sendPcm(s: ShortArray, off: Int = 0, len: Int = s.size) {
        if (closed || !peerWantsAudio || intent and MmLink.CAP_SEND == 0) return
        var i = off; val end = off + len
        while (i < end) {
            val k = minOf(MmLink.FRAME - pendN, end - i)
            System.arraycopy(s, i, pend, pendN, k); pendN += k; i += k
            if (pendN == MmLink.FRAME) { sendFrame(pend); pendN = 0 }
        }
    }

    private var sendErrors = 0
    private fun sendFrame(f: ShortArray) {
        val codec = txCodec.takeIf { it >= 0 } ?: MmLink.CODEC_PCM16
        val data = if (codec == MmLink.CODEC_OPUS) (opusEnc ?: MmOpusEncoder(cfg.opusBitrate).also { opusEnc = it }).encode(f) else MmWire.pcmToBytes(f, 0, MmLink.FRAME)
        val a = MmAudio(seq, tsSamples, codec, 0, MmLink.FRAME, data)
        seq = if (seq == Int.MAX_VALUE) 0 else seq + 1
        val pos = tsSamples
        tsSamples += MmLink.FRAME
        try {
            val t = nowMs()
            val slot = (pos / MmLink.FRAME and 0x7fffffff) % txTimes.size
            txTimes[slot] = t; txTsAt[slot] = pos
            sendAudio(a)
            txHook?.let { h -> runCatching { h(pos, t) } }
            txPackets++; sendErrors = 0
        } catch (t: Throwable) {
            if (++sendErrors >= 50) close("连续发送失败：${t.message}")
        }
    }

    fun close(reason: String = "已停止", sendBye: Boolean = true) {
        if (!closing.compareAndSet(false, true)) return
        if (sendBye) {
            runCatching { synchronized(qLock) { val it = outQ.iterator(); while (it.hasNext()) if (it.next().audio) it.remove(); outAudioN = 0 } }
            runCatching { sendCtrl(BOut().u8(MmLink.M_BYE).str8(reason).toBytes()) }
        }
        closeReason = reason; closed = true
        synchronized(qLock) { qLock.notifyAll() }
        // Wait for the writer thread to write out the BYE (at most 300 ms; no waiting when the writer thread calls close itself)
        val w = writer
        if (sendBye && w != null && w !== Thread.currentThread()) runCatching { w.join(300) }
        runCatching { sock.close() }
        if (isClient) runCatching { udp?.close() }
        log("Session ended: $reason")
        listener.onClosed(this, reason)
    }

    companion object {
        /** Chinese description of intent / capability bits (for logs): send, receive, voice change for peer (node), ask peer to voice change on its behalf */
        fun intentText(f: Int): String = (if (f and MmLink.CAP_SEND != 0) "发" else "") + (if (f and MmLink.CAP_RECV != 0) "收" else "") +
            (if (f and MmLink.CAP_VC_NODE != 0) "+为对方变声" else "") + (if (f and MmLink.CAP_VC_REQ != 0) "+请对方代为变声" else "")
        const val HEARTBEAT_MS = 5000L
        /** Test hook: force every new session to be treated as inside this tunnel (null = decide by address) */
        @Volatile var testTunnel: String? = null
        /** Maximum audio frames backed up in the TCP send queue (10 ms/frame); the oldest are dropped beyond that */
        const val TCP_AUDIO_Q = 20
        /** Heartbeat timeout: max(5 s, 8 × max RTT in the last 30 s); at least 10 s when audio goes over TCP (tunnel / UDP unreachable); capped at 20 s */
        fun heartbeatFor(maxRttMs: Int, tcpAudio: Boolean): Long =
            maxOf(HEARTBEAT_MS, 8L * maxRttMs, if (tcpAudio) 10_000L else 0L).coerceAtMost(20_000L)
    }
}

/** Handshake (shared by both sides). Returns the session on success; throws MmLinkException(E_BAD_CODE) on a wrong pairing code */
internal object MmHandshake {
    private val AAD = "MicMask Link v1".toByteArray()

    private fun send(o: OutputStream, f: ByteArray) { o.write(f); o.flush() }
    private fun expect(inp: DataInputStream, type: Int): ByteArray {
        val (t, b) = MmWire.readFrame(inp)
        if (t == MmLink.T_ERROR) { val i = BIn(b); val c = i.u8(); throw MmLinkException(c, runCatching { i.str8() }.getOrDefault("对方拒绝")) }
        if (t != type) throw MmLinkException(MmLink.E_PROTOCOL, "握手顺序不对：期望 $type 收到 $t")
        return b
    }

    fun client(s: Socket, cfg: MmLinkConfig, code: String, tcpOnly: Boolean, listener: MmSessionListener, log: (String) -> Unit): MmSession {
        val o = s.getOutputStream(); val inp = DataInputStream(s.getInputStream())
        val my = MmHello(MmLink.MIN_VERSION, MmLink.VERSION, cfg.deviceId, cfg.name, cfg.platform, MmCrypto.random(16))
        send(o, MmWire.frame(MmLink.T_HELLO, my.encode()))
        val peer = MmHello.decode(expect(inp, MmLink.T_HELLO))
        val v = MmHello.negotiate(my, peer)
        if (v < 0) { runCatching { send(o, MmWire.error(MmLink.E_VERSION, "版本不兼容")) }; throw MmLinkException(MmLink.E_VERSION, "版本不兼容：本端 ${my.minVer}–${my.maxVer}，对方 ${peer.minVer}–${peer.maxVer}") }
        val sp = Spake2(true, my.deviceId, peer.deviceId, MmCrypto.pairingW(code))
        send(o, MmWire.frame(MmLink.T_PAKE, sp.myMsg))
        val r = sp.finish(expect(inp, MmLink.T_PAKE), AAD)
        send(o, MmWire.frame(MmLink.T_CONFIRM, r.myConfirm))
        val cb = expect(inp, MmLink.T_CONFIRM)
        if (!MmCrypto.ctEquals(cb, r.peerConfirm)) throw MmLinkException(MmLink.E_BAD_CODE, "对方确认值不对（配对码不一致或中间人）")
        val keys = MmKeys.derive(r.ke, my.nonce, peer.nonce, isClient = true)
        log("Handshake succeeded ${s.inetAddress.hostAddress} (this device ${s.localAddress.hostAddress}) peer=${peer.name} (${peer.platform}, ID ${MmNet.hex(peer.deviceId).take(8)}) v$v")
        return MmSession(s, inp, true, keys, peer, peer.connId, v, cfg, tcpOnly, listener, log)
    }

    fun server(s: Socket, cfg: MmLinkConfig, code: String, connId: Int, listener: MmSessionListener, log: (String) -> Unit): MmSession {
        val o = s.getOutputStream(); val inp = DataInputStream(s.getInputStream())
        val peer = MmHello.decode(expect(inp, MmLink.T_HELLO))
        val my = MmHello(MmLink.MIN_VERSION, MmLink.VERSION, cfg.deviceId, cfg.name, cfg.platform, MmCrypto.random(16), connId, true)
        val v = MmHello.negotiate(peer, my)
        if (v < 0) { runCatching { send(o, MmWire.error(MmLink.E_VERSION, "版本不兼容")) }; throw MmLinkException(MmLink.E_VERSION, "版本不兼容：对方 ${peer.minVer}–${peer.maxVer}") }
        send(o, MmWire.frame(MmLink.T_HELLO, my.encode()))
        val sp = Spake2(false, peer.deviceId, my.deviceId, MmCrypto.pairingW(code))
        val pa = expect(inp, MmLink.T_PAKE)
        send(o, MmWire.frame(MmLink.T_PAKE, sp.myMsg))
        val r = sp.finish(pa, AAD)
        val ca = expect(inp, MmLink.T_CONFIRM)
        if (!MmCrypto.ctEquals(ca, r.peerConfirm)) { runCatching { send(o, MmWire.error(MmLink.E_BAD_CODE, "配对码不对")) }; throw MmLinkException(MmLink.E_BAD_CODE, "配对码不对") }
        send(o, MmWire.frame(MmLink.T_CONFIRM, r.myConfirm))
        val keys = MmKeys.derive(r.ke, peer.nonce, my.nonce, isClient = false)
        log("Handshake succeeded ${s.inetAddress.hostAddress} → this device ${s.localAddress.hostAddress} peer=${peer.name} (${peer.platform}, ID ${MmNet.hex(peer.deviceId).take(8)}) v$v")
        return MmSession(s, inp, false, keys, peer, connId, v, cfg, false, listener, log)
    }
}

/** Client: connect to the listener */
object MmLinkClient {
    /**
     * Connect + handshake. [tcpOnly] = audio also goes over TCP when on USB (adb reverse forwards only TCP).
     * Failure throws: protocol-layer errors are MmLinkException (code distinguishes version / pairing code / busy / protocol), network-layer errors are MmConnectFail (kind see MmNet.F_*, message is human-readable).
     * [timeoutMs] TCP connect timeout; [handshakeTimeoutMs] timeout waiting for the peer's handshake reply after connecting (a tunnel / relay first packet may take several seconds).
     */
    fun connect(host: String, port: Int, cfg: MmLinkConfig, code: String, tcpOnly: Boolean, listener: MmSessionListener, log: (String) -> Unit = {}, timeoutMs: Int = 3000,
                handshakeTimeoutMs: Int = 8000): MmSession {
        val s = Socket()
        var stage = 0
        try {
            s.tcpNoDelay = true
            val route = runCatching { TsBridge.current.takeIf { it.enabled }?.route(host, port) }.getOrNull()
            if (route != null) log("经 Tailscale 插件代理：TCP ${route.tcpHost}:${route.tcpPort}" + (route.udpHost?.let { "，UDP $it:${route.udpPort}" } ?: "，UDP 不转（音频走 TCP）"))
            val addr = if (route != null) InetSocketAddress(route.tcpHost, route.tcpPort) else InetSocketAddress(host, port)
            if (addr.isUnresolved) throw java.net.UnknownHostException(host)
            s.connect(addr, timeoutMs)
            stage = 1
            log("TCP connected ${addr.address.hostAddress}:$port (this device ${s.localAddress.hostAddress}), starting handshake")
            s.soTimeout = handshakeTimeoutMs
            val noUdp = tcpOnly || (route != null && route.udpHost == null)
            val ses = MmHandshake.client(s, cfg, code, noUdp, listener, log)
            val u = if (noUdp) null else DatagramSocket().also { runCatching { it.sendBufferSize = 256 * 1024; it.receiveBufferSize = 256 * 1024 } }
            ses.start(u, if (route?.udpHost != null) InetSocketAddress(route.udpHost, route.udpPort) else InetSocketAddress(s.inetAddress, port))
            return ses
        } catch (t: Throwable) {
            runCatching { s.close() }
            if (t is MmLinkException) { log("Connection to $host:$port failed (protocol, error code ${t.code}): ${t.message}"); throw t }
            val kind = classify(t, stage)
            val msg = MmNet.failText(kind, host, port).let { if (kind == MmNet.F_OTHER) "$it：${t.message ?: t.javaClass.simpleName}" else it }
            log("Connection to $host:$port failed (${if (stage == 0) "TCP connect" else "handshake"} stage, ${t.javaClass.simpleName}: ${t.message}) → $msg")
            throw MmConnectFail(kind, stage, msg, t)
        }
    }

    /** Classify java.net exceptions into MmNet.F_* ([stage] 0 = TCP connect, 1 = handshake) */
    fun classify(t: Throwable, stage: Int): Int {
        val m = (t.message ?: "").lowercase()
        return when {
            t is MmConnectFail -> t.kind
            stage == 1 && t is SocketTimeoutException -> MmNet.F_HS_TIMEOUT
            stage == 1 && (t is java.io.EOFException || t is java.net.SocketException) -> MmNet.F_CLOSED
            t is SocketTimeoutException || "timed out" in m || "etimedout" in m -> MmNet.F_TIMEOUT
            t is java.net.ConnectException && ("refused" in m || "econnrefused" in m) -> MmNet.F_REFUSED
            t is java.net.NoRouteToHostException || t is java.net.UnknownHostException || "unreachable" in m || "no route" in m || "enetunreach" in m || "ehostunreach" in m -> MmNet.F_UNREACHABLE
            t is java.net.ConnectException -> MmNet.F_REFUSED
            stage == 1 -> MmNet.F_CLOSED
            else -> MmNet.F_OTHER
        }
    }
}

/**
 * Server: listens on the same port number for TCP/UDP, serves one session at a time (a new connection takes over the old one).
 * Pairing code wrong 5 times in a row locks for 60 seconds (limits online code guessing).
 */
class MmLinkServer(
    private val port: Int,
    private val cfg: MmLinkConfig,
    private val code: () -> String,
    private val listenerFor: () -> MmSessionListener,
    private val onSession: (MmSession) -> Unit,
    private val log: (String) -> Unit = {},
) {
    @Volatile var running = false; private set
    @Volatile var current: MmSession? = null; private set
    private var ss: ServerSocket? = null
    private var us: DatagramSocket? = null
    private val byConn = ConcurrentHashMap<Int, MmSession>()
    private val rnd = java.security.SecureRandom()
    private var badCount = 0
    private var lockUntil = 0L
    /** Test hook: drop all received UDP (simulates a tunnel / firewall that doesn't pass UDP) */
    @Volatile internal var testDropUdp = false
    val boundPort get() = ss?.localPort ?: port

    /** Listen on 0.0.0.0 (IPv4 + IPv6 dual stack, all network interfaces: Wi-Fi, hotspot, USB, VPN / EasyTier / Tailscale / ZeroTier virtual adapters) */
    fun start() {
        val s = ServerSocket(); s.reuseAddress = true; s.bind(InetSocketAddress(port)); ss = s
        val u = try { DatagramSocket(null as SocketAddress?).also { it.reuseAddress = true; it.bind(InetSocketAddress(s.localPort)); runCatching { it.receiveBufferSize = 256 * 1024; it.sendBufferSize = 256 * 1024 } } }
            catch (t: Throwable) { runCatching { s.close() }; throw t }
        us = u; running = true
        runCatching { TsBridge.current.takeIf { it.enabled }?.let { if (it.expose(s.localPort)) log("Tailscale 插件：端口 ${s.localPort} 已暴露到 tailnet") } }
        Thread({ acceptLoop(s) }, "mml-accept").apply { isDaemon = true }.start()
        Thread({ udpLoop(u) }, "mml-sudp").apply { isDaemon = true }.start()
        log("Listening on TCP/UDP ${s.localPort} (all interfaces) this device's addresses: ${MmNet.localAddrs().joinToString { "${it.ip} (${it.iface}${if (it.vpn.isNotEmpty()) " " + it.vpn else ""})" }.ifEmpty { "none" }}")
    }

    fun stop() {
        running = false
        runCatching { TsBridge.current.takeIf { it.enabled }?.unexpose(boundPort) }
        current?.close("接收端已关闭"); current = null
        runCatching { ss?.close() }; runCatching { us?.close() }
        byConn.clear()
    }

    private fun acceptLoop(s: ServerSocket) {
        while (running) {
            val c = try { s.accept() } catch (t: Throwable) { if (running) log("accept failed: ${t.message}"); break }
            Thread({ handle(c) }, "mml-hs").apply { isDaemon = true }.start()
        }
    }

    private fun handle(c: Socket) {
        try {
            c.tcpNoDelay = true; c.soTimeout = 10_000
            if (nowMs() < lockUntil) { runCatching { c.getOutputStream().write(MmWire.error(MmLink.E_BUSY, "配对码错误次数过多，请 1 分钟后再试")) }; c.close(); return }
            var cid: Int; do { cid = rnd.nextInt() } while (cid == 0 || byConn.containsKey(cid))
            val ses = try { MmHandshake.server(c, cfg, code(), cid, listenerFor(), log) } catch (e: MmLinkException) {
                if (e.code == MmLink.E_BAD_CODE) synchronized(this) { if (++badCount >= 5) { lockUntil = nowMs() + 60_000; badCount = 0; log("Pairing code wrong 5 times in a row, locked for 60 seconds") } }
                throw e
            }
            synchronized(this) { badCount = 0 }
            current?.let { log("New connection takes over the old one ${it.peerName}"); it.close("被新连接接管") }
            byConn[cid] = ses; current = ses
            ses.udp = us
            ses.start(null, null)
            onSession(ses)
            // Clean up after the session ends
            Thread({ while (!ses.closed) try { Thread.sleep(500) } catch (_: InterruptedException) { break }; byConn.remove(cid); if (current === ses) current = null }, "mml-reap").apply { isDaemon = true }.start()
        } catch (t: Throwable) {
            log("Connection ${c.inetAddress.hostAddress} handshake failed: ${t.message ?: t.javaClass.simpleName}")
            runCatching { c.close() }
        }
    }

    private fun udpLoop(u: DatagramSocket) {
        val buf = ByteArray(2048); val dp = DatagramPacket(buf, buf.size)
        while (running) {
            try {
                dp.setData(buf); u.receive(dp)
                if (testDropUdp) continue
                val h = MmWire.udpPeek(buf, dp.length) ?: continue
                val ses = byConn[h.second] ?: continue
                // 2.1.1-alpha.13: no longer require source IP = TCP peer. EasyTier / Tailscale userspace and the like proxy TCP (the server sees the TCP source as this device or the gateway address),
                // while UDP keeps the original source, and the old rule dropped all of it, showing up as "UDP never works, everything goes over TCP". The datagram itself has connId + AES-GCM authentication + a replay window,
                // anything failing authentication is dropped anyway (rxRejected), and replies go to the most recent source address that passed authentication.
                ses.onDatagram(buf, dp.length, dp.socketAddress)
            } catch (t: Throwable) { if (running) log("UDP receive error: ${t.message}") }
        }
    }
}
