package com.taocrypt.micmask.link

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.taocrypt.micmask.L
import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.NetworkInterface

/** A MicYou-protocol receiver discovered on the LAN: the MicYou desktop app, or a MicMask phone with Receive on */
data class LinkDevice(val name: String, val host: String, val port: Int, val phone: Boolean, val proto: Int = LinkHub.PROTO_MICYOU,
    /** Device ID prefix from the mDNS TXT record (8 hex digits, only for the MicMask protocol) */
    val id: String = "",
    /** round7: capability bits from the mDNS TXT "caps" (MmLink.CAP_*, metadata for discovery only, the wire format is unchanged); −1 = the peer did not advertise (older version / PC version) */
    val caps: Int = -1)

/**
 * Saved device: a receiver connected to when sending (ROLE_TARGET), or a sender that connected to this device's Receive (ROLE_SENDER).
 * The MicMask protocol identifies a device by the device ID in the handshake ([id], 32 hex digits), so it is recognised even when its address changes; the MicYou-compatible protocol has no ID and is remembered by address.
 */
data class SavedDevice(
    val key: String, val id: String, val name: String, val alias: String, val host: String, val port: Int,
    val code: String, val proto: Int, val role: Int, val lastOk: Long, val phone: Boolean,
) {
    val label get() = alias.ifEmpty { name.ifEmpty { host } }
    val isTarget get() = role and LinkHub.ROLE_TARGET != 0
}

data class LinkState(
    // Send
    val txOn: Boolean = false,
    val txConnected: Boolean = false,
    val txTarget: String = "",
    val txStatus: String = "",
    val txSource: String = "",
    val txPackets: Long = 0,
    val txKbps: Int = 0,
    val txRtt: Int = -1,
    val txPeerLoss: Float = -1f,
    val txPeerLatency: Int = -1,
    // Receive
    val rxOn: Boolean = false,
    val rxPeer: String? = null,
    val rxStatus: String = "",
    val rxPackets: Long = 0,
    val rxLost: Long = 0,
    val rxBufMs: Int = 0,
    val rxLatency: Int = -1,
    val rxInjecting: Boolean = false,
    val rxPlayback: Boolean = false,
    /** USB receive: the port is occupied by the PC version's USB mapping (adb reverse), so no listener is opened; instead the audio sent back by the PC is received over the send connection to 127.0.0.1 */
    val rxUsb: Boolean = false,
    // Protocol: 0 = MicMask own (MicMask Link v1, encrypted), 1 = MicYou compatible (plaintext)
    val proto: Int = 0,
    /** MicMask protocol: the 6-digit pairing code shown when this device acts as the receiver */
    val code: String = "",
    val txCodec: String = "",
    /** Send phase: 0 idle, 1 connecting, 2 connected, 3 waiting to auto-reconnect */
    val txPhase: Int = 0,
    /** The most recent end was an error (red hint) rather than a user stop */
    val txError: Boolean = false,
    val txTransport: String = "",
    val saved: List<SavedDevice> = emptyList(),
    val auto: Boolean = true,
    /** All local network interface addresses (including VPN / virtual adapters) */
    val addrs: List<MmNet.LocalAddr> = emptyList(),
    /** The last search ended without finding any device (hint: enter the address manually across subnets) */
    val searchEmpty: Boolean = false,
    /** Bidirectional: receive-injection + sending the real mic (turns on the local mic; some apps may be muted by the system's concurrent-recording arbitration) */
    val biDir: Boolean = false,
    // Inference node (round 5)
    /** Weak device: currently asking the peer to change the voice on its behalf (automatic since alpha.25: only requested when Receive is on here and the peer has "Change voice for others" on; this device sends the raw voice and the peer sends back the changed voice for injection) */
    val vcRemote: Boolean = false,
    /** Weak device: the peer node status (one line: voice, load, temperature, inference time); empty = the peer has it off / is not connected */
    val vcPeer: String = "",
    /** Weak device: the peer has not turned on "Change voice for others" or is too old, so the raw voice is not sent for now */
    val vcPeerMissing: Boolean = false,
    /** One-line reason when remote voice change automatically stops being requested (alpha.25: the peer turned off "Change voice for others" / is busy → falls back to normal sending); empty = none */
    val modeNote: String = "",
    /** Strong device: the "Change voice for others" switch */
    val vcNode: Boolean = false,
    /** Strong device: whom it is changing the voice for (empty = no requester) */
    val vcServing: String = "",
    /** Strong device: node status (loading / inference time / error) */
    val vcNodeLine: String = "",
    // Round 6
    /** End-to-end latency (ms, −1 = unknown) and its source: remote voice change = measured with timestamps; Link send = monitor-stream round trip or peer estimate; receive = local estimate */
    val e2eMs: Int = -1,
    val e2eSrc: String = "",
    /** Remote voice change: one line of per-stage timings (uplink / block gathering / inference / return buffer / downlink) */
    val vcSegLine: String = "",
    /** Encryption state of the send / receive connection (empty = not connected): "Encrypted" / "Not encrypted (inside a Tailscale tunnel)" */
    val txCrypto: String = "",
    val rxCrypto: String = "",
    /** Hint shown when the connection goes through a tunnel but is still encrypted and the user has not turned on "No encryption inside tunnels" */
    val tunnelHint: String = "",
    val plainOn: Boolean = false,
    /** Monitor: mode (LinkMonitor.MODE_*), source description, latency */
    val monMode: Int = 0,
    val monGain: Int = 0,
    val monSrc: String = "",
    val monMs: Int = -1,
    val jitterMs: Float = 0f,
    val overlay: Boolean = false,
    /** Strong device: noise reduction (0 follow this device, 1 on, 2 off), skip inference on silence, use the peer's voiceprint */
    val vcNodeDn: Int = 0,
    val vcNodeGate: Boolean = true,
    val vcNodeVp: Boolean = true,
    // This device
    val name: String = "",
    val ips: List<String> = emptyList(),
    val devices: List<LinkDevice> = emptyList(),
    val discovering: Boolean = false,
    /** alpha.25: the "Receive" switch (received audio is injected / played). The listener ([rxOn]) runs while "Receive" or "Change voice for others" is on */
    val rxWant: Boolean = false,
    /** alpha.25: advanced "Ask the other side to change my voice" (default on) */
    val vcAuto: Boolean = true,
)

/** Unified facade of a send connection: one adapter each for MicYou-compatible (MicYouClient) and MicMask (MmSession) */
internal interface LinkTx {
    val closed: Boolean
    val closeReason: String
    val sentPackets: Long
    val sentBytes: Long
    val rttMs: Int
    val peerLoss: Float?
    val peerJitter: Float?
    val peerLatency: Int?
    val transport: String
    val codec: String
    /** Why the actual send codec was chosen (for logs, not translated); empty when undecided / not applicable */
    val codecWhy: String get() = ""
    fun send(s: ShortArray, off: Int = 0, len: Int = s.size)
    fun close(reason: String)
}

private class MicYouTx(val c: MicYouClient) : LinkTx {
    override val closed get() = c.closed
    override val closeReason get() = c.closeReason
    override val sentPackets get() = c.sentPackets
    override val sentBytes get() = c.sentBytes
    override val rttMs get() = c.rttMs
    override val peerLoss get() = c.peerStats?.packetLoss
    override val peerJitter get() = c.peerStats?.jitterMs
    override val peerLatency get() = c.peerStats?.latencyMs
    override val transport get() = if (c.tcpOnly) "TCP" else "UDP"
    override val codec get() = "PCM"
    override fun send(s: ShortArray, off: Int, len: Int) = c.send(s, off, len)
    override fun close(reason: String) = c.close(reason)
}

private class MmTx(val s: MmSession) : LinkTx {
    override val closed get() = s.closed
    override val closeReason get() = s.closeReason
    override val sentPackets get() = s.txPackets
    override val sentBytes get() = s.txBytes
    override val rttMs get() = s.rttMs
    override val peerLoss get() = s.peerStats?.loss
    override val peerJitter get() = s.peerStats?.jitterMs
    override val peerLatency get() = s.peerStats?.latencyMs
    override val transport get() = if (s.udpTx) "UDP" else "TCP"
    override val codec get() = when (s.txCodec) { MmLink.CODEC_OPUS -> "Opus"; MmLink.CODEC_PCM16 -> "PCM"; else -> "?" }
    /** This device's mmCfg fixes followPeerCodec=true: if the peer declares a receive preference (CAP_PREF_RX) it is followed, an older peer follows this device's "codec preference" */
    override val codecWhy get() = s.peerCaps?.let { pc -> if (pc.prefRx) "按对方接收偏好用 $codec" else "对方是旧版（未声明接收偏好），按本机编码偏好用 $codec" } ?: ""
    override fun send(s: ShortArray, off: Int, len: Int) = this.s.sendPcm(s, off, len)
    override fun close(reason: String) = s.close(reason)
}

/** Unified facade of the receiver */
internal interface LinkRx {
    val packets: Long
    val lost: Long
    val reordered: Long
    val late: Long
    val jitterMs: Float
    val rttMs: Int
    val peer: String?
    val transport: String
    val rejected: Long
    /** MicYou compatible: number of Opus packets received but undecodable; always 0 for the MicMask protocol */
    val opusPackets: Long
    /** MicMask protocol: codec and FEC/PLC statistics */
    val extra: String
    fun stop()
}

private class MicYouRx(val s: MicYouServer) : LinkRx {
    override val packets get() = s.packets
    override val lost get() = s.lost
    override val reordered get() = s.reordered
    override val late get() = s.late
    override val jitterMs get() = s.jitterMs
    override val rttMs get() = s.rttMs
    override val peer get() = s.peer
    override val transport get() = if (s.transport == "tcp") "TCP" else "UDP"
    override val rejected get() = s.rejected
    override val opusPackets get() = s.opusPackets
    override val extra get() = ""
    override fun stop() = s.stop()
}

/** Receive statistics of the MicMask protocol: [srv] the listener's current session; [fixed] = the audio received on the send connection when the same session is bidirectional (this device is the client) */
private class MmRx(val srv: MmLinkServer?, val fixed: MmSession? = null) : LinkRx {
    val c get() = fixed ?: srv?.current
    override val packets get() = c?.rxPackets ?: 0L
    override val lost get() = c?.rxLost ?: 0L
    override val reordered get() = c?.rxReordered ?: 0L
    override val late get() = c?.rxLate ?: 0L
    override val jitterMs get() = c?.jitterMs ?: 0f
    override val rttMs get() = c?.rttMs ?: -1
    override val peer get() = c?.let { "${it.peerName}（${it.peerIp.hostAddress}）" }
    override val transport get() = c?.let { if (it.lastAudioMs > 0 && it.rxCodec >= 0) (if (it.rxViaUdp) "UDP" else "TCP") else "" } ?: ""
    val tcp get() = c?.let { it.lastAudioMs > 0 && !it.rxViaUdp } ?: false
    override val rejected get() = c?.rxRejected ?: 0L
    override val opusPackets get() = 0L
    override val extra get() = c?.let { " 编码=${when (it.rxCodec) { MmLink.CODEC_OPUS -> "Opus"; MmLink.CODEC_PCM16 -> "PCM"; else -> "?" }}" + (if (it.rxCodec == MmLink.CODEC_OPUS) " FEC补 ${it.fecFrames} PLC补 ${it.plcFrames}" else "") +
        (if (fixed != null) " 同一连接双向" else "") + " 心跳超时 ${it.heartbeatMs / 1000.0}s" + (if (it.tcpAudioDropped > 0) " TCP积压丢 ${it.tcpAudioDropped}" else "") } ?: ""
    override fun stop() { srv?.stop() }
}

/**
 * Link (2.1.1-alpha.11, MVP): LAN audio sending/receiving compatible with the MicYou protocol. Everything is off by default and runs only when the user turns it on in the "Link" page.
 *  - Send: sends "what the other side actually hears" to the MicYou desktop app or another MicMask. While voice changing runs it takes the shell's pre-injection tapBuf (TX_LINK); without voice changing the App records the raw microphone itself.
 *  - Receive: this device acts as the MicYou "desktop side" (TCP 8554 / UDP 8555 + mDNS advertisement _micyou._tcp); received PCM is injected into the target App through the live voice-changing external channel (TX_LIVE_PUSH);
 *    without Shizuku/ROOT/system permission it can only play through the speaker. It takes over the microphone only while audio is present and stops injecting and restores the real mic on disconnect or after 3 s without audio.
 * All networking happens in the App process (kept alive by the foreground service [LinkService]); no encryption, suitable for LAN only.
 */
@SuppressLint("StaticFieldLeak")
object LinkHub {
    private val _state = MutableStateFlow(LinkState())
    val state: StateFlow<LinkState> = _state
    private fun upd(f: (LinkState) -> LinkState) { synchronized(this) { _state.value = f(_state.value) } }

    @Volatile private var app: Context? = null
    /** Injection target and recording source (provided by MainViewModel, consistent with live voice changing) */
    @Volatile var targetProvider: (() -> Pair<String, Int>)? = null

    const val PRIME_MS = 80
    const val SR = MicYou.SR
    const val PROTO_MM = 0
    const val PROTO_MICYOU = 1

    /** Current protocol (prefs link_proto, default MicMask); cannot be switched while sending/receiving */
    @Volatile var proto = PROTO_MM; private set

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        migrateLayout()
        rxInj = rxWanted()
        proto = prefs()?.getInt("link_proto", PROTO_MM)?.takeIf { it == PROTO_MM || it == PROTO_MICYOU } ?: PROTO_MM
        upd { it.copy(name = deviceName(), proto = proto, code = if (proto == PROTO_MM) pairCode() else "", saved = loadSaved(), auto = autoOn(),
            vcRemote = false, vcNode = prefs()?.getBoolean("link_vc_node", false) ?: false, rxWant = rxInj, vcAuto = vcAutoOn(),
            plainOn = plainOn(), monMode = monMode(), monGain = monGain(), overlay = prefs()?.getBoolean("link_overlay", false) ?: false,
            vcNodeDn = prefs()?.getInt("link_vc_dn", 0) ?: 0, vcNodeGate = prefs()?.getBoolean("link_vc_gate", true) ?: true, vcNodeVp = prefs()?.getBoolean("link_vc_vp", true) ?: true) }
        LinkMonitor.mode = monMode()
        LinkMonitor.gainDb = monGain() * 6
        // Remote connection (Tailscale, experimental, round 5): was on last time and the plugin is downloaded → start the node in the background
        if (!com.taocrypt.micmask.Offline.BUILD) runCatching { LinkTailscale.init(ctx) }.onFailure { L.w("Link: Tailscale initialization failed: ${it.message}") }
    }

    // ================================================================= Device name

    fun defaultDeviceName(): String = "MicMask-" + (Build.MODEL ?: "Android").replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "Android" }.take(24)

    /** Keep only letters (including CJK), digits, spaces, _ . -; at most 24 characters and at most 60 bytes of UTF-8 (the mDNS instance name limit is 63) */
    fun sanitizeName(raw: String): String {
        var n = raw.replace(Regex("[^\\p{L}\\p{N} _.-]"), "").replace(Regex("\\s+"), " ").trim().take(24)
        while (n.toByteArray(Charsets.UTF_8).size > 60) n = n.dropLast(1)
        return n.trim()
    }

    /** Custom device name (empty = restore default). If Receive is on and nobody is connected, Receive is restarted immediately so the mDNS advertisement and handshake use the new name */
    fun setDeviceName(raw: String): String {
        val n = sanitizeName(raw)
        prefs()?.edit()?.apply { if (n.isEmpty() || n == defaultDeviceName()) remove("link_dev_name") else putString("link_dev_name", n) }?.apply()
        val shown = deviceName()
        upd { it.copy(name = shown) }
        L.i("Link: device name → $shown")
        if (rxRun && server?.peer == null) { stopReceive(user = false); startReceive(user = false) }
        return shown
    }

    // ================================================================= Saved devices

    const val ROLE_TARGET = 1
    const val ROLE_SENDER = 2

    private fun loadSaved(): List<SavedDevice> = runCatching {
        val a = org.json.JSONArray(prefs()?.getString("link_saved", "[]") ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            SavedDevice(o.optString("key"), o.optString("id"), o.optString("name"), o.optString("alias"), o.optString("host"), o.optInt("port"),
                o.optString("code"), o.optInt("proto"), o.optInt("role"), o.optLong("last"), o.optBoolean("phone"))
        } }.filter { it.key.isNotEmpty() }
    }.getOrDefault(emptyList())

    private fun storeSaved(l: List<SavedDevice>) {
        val a = org.json.JSONArray()
        l.forEach { d -> a.put(org.json.JSONObject().put("key", d.key).put("id", d.id).put("name", d.name).put("alias", d.alias).put("host", d.host).put("port", d.port)
            .put("code", d.code).put("proto", d.proto).put("role", d.role).put("last", d.lastOk).put("phone", d.phone)) }
        prefs()?.edit()?.putString("link_saved", a.toString())?.apply()
        upd { it.copy(saved = l) }
    }

    private val savedLock = Any()

    /** Remember / update a device: with an ID merge by ID (also absorbing ID-less records at the same address), otherwise by address */
    private fun upsertSaved(id: String, name: String, host: String, port: Int, code: String, p: Int, role: Int, phone: Boolean): SavedDevice = synchronized(savedLock) {
        val l = _state.value.saved.toMutableList()
        val addrKey = "addr:$p:$host:$port"
        val i = l.indexOfFirst { if (id.isNotEmpty()) it.id == id else it.key == addrKey }
        val old = if (i >= 0) l.removeAt(i) else null
        if (id.isNotEmpty() && role == ROLE_TARGET) l.removeAll { it.id.isEmpty() && it.key == addrKey }
        if (old != null && id.isNotEmpty() && (old.host != host || old.port != port) && host.isNotEmpty()) L.i("Link: auto-connect saved device '${old.label}' (ID ${id.take(8)}) address ${old.host}:${old.port} → $host:$port")
        val d = SavedDevice(old?.key ?: (if (id.isNotEmpty()) id else addrKey), id, name.ifEmpty { old?.name ?: "" }, old?.alias ?: "",
            if (role == ROLE_TARGET || old == null || !old.isTarget) host else old.host, if (role == ROLE_TARGET || old == null || !old.isTarget) port else old.port,
            code.ifEmpty { old?.code ?: "" }, p, (old?.role ?: 0) or role, System.currentTimeMillis(), phone)
        l.add(0, d)
        storeSaved(l.take(30))
        d
    }

    fun renameSaved(key: String, alias: String) = synchronized(savedLock) {
        val a = sanitizeName(alias)
        storeSaved(_state.value.saved.map { if (it.key == key) it.copy(alias = if (a == it.name) "" else a) else it })
        L.i("Link: saved device renamed → ${a.ifEmpty { "(default)" }}")
    }

    fun deleteSaved(key: String) = synchronized(savedLock) {
        val d = _state.value.saved.firstOrNull { it.key == key }
        storeSaved(_state.value.saved.filterNot { it.key == key })
        d?.let { L.i("Link: deleted saved device '${it.label}'") }
    }

    /** Which saved device a discovered device corresponds to: by ID prefix for the MicMask protocol, otherwise by name + protocol */
    fun savedFor(d: LinkDevice): SavedDevice? = _state.value.saved.firstOrNull { d.id.isNotEmpty() && it.id.startsWith(d.id) }
        ?: _state.value.saved.firstOrNull { it.name == d.name && it.proto == d.proto }

    /** The pairing code remembered for this device (saved device → the older by-name record) */
    fun codeFor(d: LinkDevice): String = savedFor(d)?.code?.takeIf { it.length == 6 } ?: savedCode(d.name)

    // ================================================================= Auto-connect

    fun autoOn(): Boolean = prefs()?.getBoolean("link_auto", true) ?: true
    fun setAuto(on: Boolean) {
        prefs()?.edit()?.putBoolean("link_auto", on)?.apply()
        upd { it.copy(auto = on) }
        L.i("Link: auto-connect ${if (on) "on" else "off"}")
    }
    private fun rxWanted(): Boolean = prefs()?.getBoolean("link_rx_want", false) ?: false
    private fun setRxWanted(v: Boolean) { prefs()?.edit()?.putBoolean("link_rx_want", v)?.apply(); rxInj = v; upd { it.copy(rxWant = v) }; writeLegacy() }
    /** alpha.25: "Receive" is on (cached, read per packet by the network thread): only then is received audio injected / played; with only "Change voice for others" on, the listener also runs but does not inject other people's voice */
    @Volatile private var rxInj = false
    /** Whether the listener should run: either "Receive" or "Change voice for others" is on */
    private fun listenWanted() = rxWanted() || vcNodeOn()
    /** alpha.25: whether auto-connect should start sending (the user has connected manually = yes; manually tapped stop = no). Replaces the "send-type modes" of the alpha.19 mode layer */
    private fun txWanted(): Boolean = prefs()?.getBoolean("link_tx_want", true) ?: true
    private fun setTxWanted(v: Boolean) { if (txWanted() != v) { prefs()?.edit()?.putBoolean("link_tx_want", v)?.apply(); writeLegacy() } }

    /** The user manually tapped "Stop sending": do not start automatically again in this process until the user starts manually again */
    @Volatile private var userStoppedTx = false
    /** Until then, a paired device found via mDNS is connected automatically (20 seconds after opening the App / Link page) */
    @Volatile private var autoWindowUntil = 0L
    @Volatile private var lastKickMs = 0L

    /** App returns to the foreground (MainActivity.onResume): triggers at most once within 30 seconds */
    fun onForeground() {
        if (app == null) return
        val now = System.currentTimeMillis()
        if (now - lastKickMs < 30_000) return
        lastKickMs = now
        autoKick("打开 App")
    }

    /**
     * Auto-connect entry point:
     *  - Receive: "Receive" was on last time (the user did not turn it off manually) → reopen the listener;
     *  - Send: if there are paired receivers → try the last addresses in turn (most recently successful first, at most 3), while searching mDNS for 20 seconds to recognise by device ID the devices whose address changed.
     * Called only while the App is in the foreground (Android does not allow starting a microphone foreground service from the background).
     */
    fun autoKick(reason: String) {
        if (com.taocrypt.micmask.Offline.BUILD || app == null || !autoOn()) return
        if (listenWanted() && !rxOpen) { rxRetryN = 0; L.i("Link: auto-connect resuming ${if (rxWanted()) "receive" else "listener (change voice for others)"} ($reason)"); startReceive(user = false) }
        if (txRun || userStoppedTx || !txWanted()) return
        // alpha.25: restores alpha.17 behaviour where the "Send" and "Receive" cards can both be on: while receive-injecting it also auto-connects to saved devices to send (real mic, loopback-safe), and no longer skips the same device that is sending audio to us
        val cands = savedTargets()
        if (cands.isEmpty()) return
        if (!hasMic() && !MicInjector.liveOn) { L.i("Link: auto-connect skipping send: no recording permission"); return }
        autoWindowUntil = System.currentTimeMillis() + 20_000
        if (proto == PROTO_MM && cands.any { it.id.isNotEmpty() }) discoverFor(20_000)
        L.i("Link: auto-connect ($reason) trying ${cands.size} saved device(s): ${cands.joinToString { "${it.label}@${it.host}:${it.port}" }}")
        launchTx(cands, auto = true)
    }

    private fun savedTargets(): List<TxTarget> = _state.value.saved
        .filter { it.isTarget && it.proto == proto && it.host.isNotEmpty() && (proto != PROTO_MM || it.code.length == 6) }
        .sortedByDescending { it.lastOk }.take(3)
        .map { TxTarget(it.host, it.port, it.label, it.code, it.id) }

    /** A device was found via mDNS: saved ones get their address updated; within the auto-connect window and when not sending, connect automatically */
    private fun onDiscovered(d: LinkDevice) {
        val sv = savedFor(d) ?: return
        if (sv.id.isNotEmpty() && d.id.isNotEmpty() && (sv.host != d.host || sv.port != d.port) && sv.isTarget) synchronized(savedLock) {
            L.i("Link: auto-connect mDNS recognised saved device '${sv.label}' (ID ${sv.id.take(8)}) at new address ${d.host}:${d.port} (was ${sv.host}:${sv.port})")
            storeSaved(_state.value.saved.map { if (it.key == sv.key) it.copy(host = d.host, port = d.port) else it })
        }
        if (autoOn() && !txRun && !userStoppedTx && txWanted() && deviceFits(d) && System.currentTimeMillis() < autoWindowUntil && sv.isTarget && sv.proto == proto && (proto != PROTO_MM || sv.code.length == 6)) {
            L.i("Link: auto-connect mDNS found paired device '${sv.label}' → connecting to ${d.host}:${d.port}")
            launchTx(listOf(TxTarget(d.host, d.port, sv.label, sv.code, sv.id)), auto = true)
        }
    }

    private fun prefs() = app?.let { com.taocrypt.micmask.Prefs.main(it) }

    /** Switch protocol: allowed only while both sending and receiving are stopped */
    fun setProto(p: Int): Boolean {
        if (busy || (p != PROTO_MM && p != PROTO_MICYOU)) return false
        if (rxViaTx) stopReceive(user = false)   // USB receive only makes sense with the MicMask protocol
        stopDiscovery()
        proto = p
        prefs()?.edit()?.putInt("link_proto", p)?.apply()
        upd { it.copy(proto = p, devices = emptyList(), txStatus = "", rxStatus = "", code = if (p == PROTO_MM) pairCode() else "") }
        L.i("Link: protocol → ${if (p == PROTO_MM) "MicMask" else "MicYou compatible"}")
        return true
    }

    /** This device's ID (16 bytes, generated randomly the first time and saved) */
    fun deviceId(): ByteArray {
        val sp = prefs() ?: return MmCrypto.random(16)
        val h = sp.getString("link_dev_id", null)
        if (h != null && h.length == 32) return P256.hex(h)
        val id = MmCrypto.random(16)
        sp.edit().putString("link_dev_id", id.joinToString("") { "%02x".format(it) }).apply()
        return id
    }

    /** The pairing code when this device acts as the receiver (6 digits, saved; the user can change it on the page) */
    fun pairCode(): String {
        val sp = prefs() ?: return "000000"
        sp.getString("link_code", null)?.takeIf { it.length == 6 && it.all(Char::isDigit) }?.let { return it }
        return MmCrypto.newPairingCode().also { sp.edit().putString("link_code", it).apply() }
    }

    fun regenCode() {
        val c = MmCrypto.newPairingCode()
        prefs()?.edit()?.putString("link_code", c)?.apply()
        upd { it.copy(code = c) }
        L.i("Link: pairing code changed")
    }

    /** The sender remembers each receiver's pairing code (by device name) and fills it in next time */
    fun savedCode(key: String): String = prefs()?.getString("link_peer_code_$key", "") ?: ""
    fun saveCode(key: String, code: String) { prefs()?.edit()?.putString("link_peer_code_$key", code)?.apply() }

    /**
     * Codec preference of the MicMask protocol: 0 = Opus (default, saves bandwidth, resists packet loss), 1 = PCM (USB/hotspot, one fewer encode/decode).
     * Since 2.1.1-alpha.13 "the receiver's preference wins": when receiving, this device tells the peer to send with this codec; when sending, it follows the receiver's preference (this setting is used only if the peer is an older version).
     * 12-08: phone → PC sends with the PC version's "receive codec" (the PC version used to hardcode Opus, and users mistook it for the phone's PCM choice being switched back to Opus); the protocol default is unchanged,
     * the UI description is just made clearer and the send log states why the actual codec was chosen ([codecWhy]).
     */
    fun codecPref(): Int = prefs()?.getInt("link_codec", 0) ?: 0
    fun setCodecPref(v: Int) { prefs()?.edit()?.putInt("link_codec", v)?.apply() }

    private fun mmCfg(intent: Int) = MmLinkConfig(deviceId(), deviceName(), "android", intent,
        if (codecPref() == 1) MmLink.CODEC_PCM16 else MmLink.CODEC_OPUS, followPeerCodec = true, plainInTunnel = plainOn(), extraCaps = MmLink.CAP_MON)

    /** Intent of the send connection: send; when "Receive" is also on (MicMask protocol) it also declares receiving — if the peer is sending too it can send back directly on this connection (one bidirectional session) */
    private fun txIntent() = MmLink.CAP_SEND or (if ((rxOpen && rxInj && rxProto == PROTO_MM) || vcReqNow) MmLink.CAP_RECV else 0) or (if (vcReqNow) MmLink.CAP_VC_REQ else 0) or
        (if (monWanted()) MmLink.CAP_MON_REQ else 0)
    /**
     * Round 6: when what this device sends is neither voice-changer output (no local voice changing) nor remote voice change (which sends back anyway), ask the peer to send back the monitor stream as the monitor.
     * alpha.25: no request while receive-injecting (send takes the real mic tapmic): what goes into the target app is the received stream and the monitor plays it directly ([onRxPcmFrom]), so the peer need not send another stream back
     */
    private fun monWanted() = LinkMonitor.mode != LinkMonitor.MODE_OFF && !vcReqNow && txSrcNow != "tap" && txSrcNow != "tapmic"
    @Volatile private var txSrcNow = ""

    /** Sync to the connection that is currently sending when the "Receive" switch changes (resends CAPS) */
    private fun syncTxIntent() { ((client as? MmTx)?.s)?.takeIf { !it.closed }?.updateIntent(txIntent()) }

    /** QR code content of the Receive page: all local addresses + port + pairing code + device ID + name */
    /** Receiver QR code content: compact form (only h + c, see [MmPairUri.encodeQr]), still parsed by older scanners */
    fun pairUri(): String = MmPairUri(_state.value.addrs.map { it.ip }.ifEmpty { localIps() }, MmLink.DEFAULT_PORT, pairCode(), MmNet.hex(deviceId()), deviceName()).encodeQr()

    /** Connect by scanning: try the addresses in the QR code in the order "same subnet > LAN > tunnel > IPv6" and remember the device (with pairing code and device ID) once connected */
    fun connectScanned(text: String): Boolean {
        val u = MmPairUri.parse(text) ?: return false
        if (proto != PROTO_MM && !setProto(PROTO_MM)) { upd { it.copy(txStatus = tr("收发进行中不能切换协议，先停止"), txError = true) }; return true }
        val order = MmNet.orderHosts(u.hosts, MmNet.localAddrs().map { it.ip })
        L.i("Link: scan connect" + (if (u.name.isNotEmpty()) "「${u.name}」" else "") + (if (u.id.isNotEmpty()) "（ID ${u.id.take(8)}）" else "") + " addresses ${order.joinToString()} port ${u.port}")
        userStoppedTx = false
        launchTx(order.map { TxTarget(it, u.port, u.name, u.code, u.id) }, auto = false)
        return true
    }

    /** This device's name: the custom one from settings, otherwise "MicMask-<model>". Used for the mDNS advertisement and handshake display */
    fun deviceName(): String = prefs()?.getString("link_dev_name", null)?.let { sanitizeName(it) }?.takeIf { it.isNotEmpty() } ?: defaultDeviceName()

    /** All local IPv4 addresses (Wi-Fi/hotspot/USB first, including VPN virtual adapters such as EasyTier/Tailscale/ZeroTier, cellular last) */
    fun localIps(): List<String> = MmNet.localAddrs(includeV6 = false).map { it.ip }

    fun refreshIps() { val a = MmNet.localAddrs(); upd { it.copy(ips = a.filter { x -> !x.v6 }.map { x -> x.ip }, addrs = a) } }

    val rxInjecting get() = _state.value.rxInjecting
    val busy get() = _state.value.txOn || _state.value.rxOn

    // ================================================================= Discovery (NsdManager)

    private var nsd: NsdManager? = null
    private var discL: NsdManager.DiscoveryListener? = null
    private val resolveQ = ArrayDeque<NsdServiceInfo>()
    @Volatile private var resolving = false
    @Volatile private var myServiceName: String? = null

    fun startDiscovery() {
        val c = app ?: return
        if (discL != null) return
        val m = c.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsd = m
        upd { it.copy(discovering = true, devices = emptyList(), searchEmpty = false) }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) { L.i("Link: discovery started $t") }
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { L.w("Link: discovery failed err=$e"); upd { it.copy(discovering = false) }; discL = null }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceFound(si: NsdServiceInfo) {
                if (si.serviceName == myServiceName) return
                synchronized(resolveQ) { resolveQ.addLast(si) }
                pumpResolve()
            }
            override fun onServiceLost(si: NsdServiceInfo) {
                upd { s -> s.copy(devices = s.devices.filterNot { it.name == si.serviceName }) }
            }
        }
        discL = l
        val p = proto
        runCatching { m.discoverServices(if (p == PROTO_MM) MmLink.MDNS_TYPE else MicYou.MDNS_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { L.w("Link: discoverServices failed ${it.message}"); discL = null; upd { s -> s.copy(discovering = false) } }
    }

    /** Older Android versions can resolve only one service at a time, so they are queued and resolved one by one */
    private fun pumpResolve() {
        val m = nsd ?: return
        val si = synchronized(resolveQ) { if (resolving) return; resolveQ.removeFirstOrNull()?.also { resolving = true } } ?: return
        @Suppress("DEPRECATION")
        runCatching {
            m.resolveService(si, object : NsdManager.ResolveListener {
                override fun onResolveFailed(s: NsdServiceInfo, e: Int) { resolving = false; pumpResolve() }
                override fun onServiceResolved(s: NsdServiceInfo) {
                    resolving = false
                    val host = s.host?.hostAddress
                    if (host != null && host.contains('.')) {
                        val attr = { k: String -> runCatching { s.attributes[k]?.let { String(it) } }.getOrNull() }
                        val mm = s.serviceType?.contains("micmask") == true || attr("v") != null && attr("app") == "micmask" && attr("plat") != null
                        val phone = if (mm) attr("plat") != "windows" else (s.serviceName.startsWith("MicMask") || attr("app") == "micmask")
                        val d = LinkDevice(s.serviceName, host, s.port, phone, if (mm) PROTO_MM else PROTO_MICYOU, if (mm) attr("id")?.lowercase()?.filter { it in "0123456789abcdef" } ?: "" else "",
                            if (mm) attr("caps")?.trim()?.toIntOrNull() ?: -1 else -1)
                        if (host !in localIps()) {
                            upd { st -> st.copy(devices = (st.devices.filterNot { it.name == d.name } + d).sortedBy { it.name }) }
                            runCatching { onDiscovered(d) }
                        }
                    }
                    pumpResolve()
                }
            })
        }.onFailure { resolving = false }
    }

    fun stopDiscovery() {
        val m = nsd; val l = discL
        discL = null
        if (m != null && l != null) runCatching { m.stopServiceDiscovery(l) }
        synchronized(resolveQ) { resolveQ.clear() }
        val was = _state.value.discovering
        upd { it.copy(discovering = false, searchEmpty = was && it.devices.isEmpty()) }
        if (was && _state.value.devices.isEmpty()) L.i("Link: LAN search finished, no devices found (mDNS is unreachable across subnets / on VPN networks, enter the peer IP manually)")
    }

    @Volatile private var discGen = 0
    /** Stop automatically after [ms] milliseconds (shared by the page's "Search" button and auto-connect) */
    fun discoverFor(ms: Long) {
        val g = ++discGen
        startDiscovery()
        main.postDelayed({ if (g == discGen) stopDiscovery() }, ms)
    }

    // ================================================================= Wi-Fi low-latency lock

    private var wifiLock: WifiManager.WifiLock? = null
    private fun holdWifi(on: Boolean) {
        val c = app ?: return
        if (on) {
            if (wifiLock?.isHeld == true) return
            runCatching {
                val wm = c.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm.createWifiLock(mode, "MicMask:link").apply { setReferenceCounted(false); acquire() }
            }.onFailure { L.w("Link: Wi-Fi low-latency lock failed ${it.message}") }
        } else { runCatching { wifiLock?.release() }; wifiLock = null }
    }

    /**
     * phone15: also hold a CPU wake lock (PARTIAL) while Link is sending/receiving. A foreground service only guarantees process priority; after the screen turns off the CPU can still be put into deep sleep / suspended by vendor power saving,
     * and once the network threads stall the heartbeat times out and the connection drops (the Wi-Fi low-latency lock only covers the NIC). Released when both sending and receiving have stopped.
     */
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private fun holdWake(on: Boolean) {
        val c = app ?: return
        if (on) {
            if (wakeLock?.isHeld == true) return
            runCatching {
                val pm = c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MicMask:link").apply { setReferenceCounted(false); acquire() }
                L.i("Link: holding CPU wake lock + Wi-Fi low-latency lock (send/receive in progress)")
            }.onFailure { L.w("Link: CPU wake lock failed ${it.message}") }
        } else if (wakeLock != null) { runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }; wakeLock = null; L.i("Link: CPU wake lock released") }
    }

    private fun serviceSync() {
        val c = app ?: return
        val on = _state.value.txOn || _state.value.rxOn
        holdWifi(on); holdWake(on)
        if (on) LinkService.start(c) else LinkService.stop(c)
        LinkOverlayService.sync(c)
    }

    // ================================================================= Send

    @Volatile private var txThread: Thread? = null
    @Volatile private var txRun = false
    @Volatile private var client: LinkTx? = null
    /** Voice changing is about to start: release the App's own recording first to avoid fighting the shell for the mic (called by MainViewModel) */
    @Volatile private var micYield = false

    fun onLiveStarting() { micYield = true }

    fun hasMic(): Boolean = app?.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** A connection target: address, display name, pairing code, device ID (MicMask protocol, 32 hex digits; used to recognise the device after its address changes) */
    internal data class TxTarget(val host: String, val port: Int, val label: String, val code: String, val id: String = "")

    /** Result of one connection (including the whole send after connecting) */
    private class TxEnd(val msg: String, val connected: Boolean, val retry: Boolean, val log: String, val durMs: Long = 0)

    private val BACKOFF = intArrayOf(1, 2, 4, 8, 15, 30)

    /** The user starts sending manually (tapping a device, a saved device, or typing an address) */
    fun startSend(host: String, port: Int, label: String, code: String = "", devId: String = "") {
        userStoppedTx = false
        launchTx(listOf(TxTarget(host.trim(), port, label, code.filter(Char::isDigit), devId)), auto = false)
    }

    private val txLock = Any()

    private fun launchTx(cands: List<TxTarget>, auto: Boolean) {
        val c = app ?: return
        val first = cands.firstOrNull() ?: return
        synchronized(txLock) {
            if (txRun) return
            if (first.host.isEmpty()) { upd { it.copy(txStatus = tr("请先选择设备或输入对方 IP"), txError = true) }; return }
            val p = proto
            if (p == PROTO_MM && first.code.length != 6) { upd { it.copy(txStatus = tr("请输入接收端显示的 6 位配对码"), txError = true) }; return }
            txRun = true; micYield = false
            if (!auto) setTxWanted(true)
            upd { it.copy(biDir = false, txOn = true, txConnected = false, txPhase = 1, txError = false, txTarget = first.label.ifEmpty { "${first.host}:${first.port}" },
                txStatus = tr("正在连接 {0}…", first.label.ifEmpty { "${first.host}:${first.port}" }), txPackets = 0, txKbps = 0, txRtt = -1, txPeerLoss = -1f, txPeerLatency = -1, txTransport = "") }
            serviceSync()
            txThread = Thread({ txSupervisor(c, cands, p, auto) }, "link-tx").apply { start() }
        }
    }

    /** Device ID of the peer of the current "Receive" session (available only after the MicMask handshake; empty when there is no receive session) */
    @Volatile private var rxPeerId = ""

    fun stopSend() {
        userStoppedTx = true
        setTxWanted(false)
        txRun = false
        client?.close(tr("已停止"))
        txThread?.interrupt()
    }

    private fun sleepWhileRun(ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (txRun && System.currentTimeMillis() < end) Thread.sleep(100)
        return txRun
    }

    /** Refresh the address before reconnecting: freshly found via mDNS (by device ID) > updated in saved devices > original address */
    private fun refreshTarget(t: TxTarget): TxTarget {
        if (t.id.isEmpty()) return t
        _state.value.devices.firstOrNull { it.id.isNotEmpty() && t.id.startsWith(it.id) }?.let { return t.copy(host = it.host, port = it.port) }
        _state.value.saved.firstOrNull { it.id == t.id && it.host.isNotEmpty() }?.let { return t.copy(host = it.host, port = it.port) }
        return t
    }

    /**
     * Send main thread: first try the candidates in turn (manual = 1; automatic = up to 3 saved devices), then send once connected;
     * after a disconnect (auto-connect on, and not an error such as pairing code/version where retrying is pointless) it reconnects with backoff of 1, 2, 4, 8, 15, 30 seconds, and the backoff resets only if the connection lasted over 30 seconds.
     */
    private fun txSupervisor(c: Context, cands: List<TxTarget>, p: Int, auto: Boolean) {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        var endMsg = tr("已停止"); var err = false
        try {
            var r: TxEnd? = null
            var cur: TxTarget? = null
            for (t in cands) {
                if (!txRun) break
                if (auto) L.i("Link: auto-connect trying '${t.label}' ${t.host}:${t.port}")
                upd { it.copy(txPhase = 1, txTarget = t.label.ifEmpty { "${t.host}:${t.port}" }, txStatus = if (auto) tr("自动连接 {0}…", t.label.ifEmpty { t.host }) else tr("正在连接 {0}…", t.label.ifEmpty { "${t.host}:${t.port}" })) }
                r = txOnce(c, t, p, auto)
                cur = t
                if (r.connected) break
                if (auto) L.i("Link: auto-connect '${t.label}' unavailable: ${r.log}")
            }
            var tries = 0
            while (txRun && r != null) {
                if (!r.connected && tries == 0) { endMsg = if (auto) tr("自动连接：已保存的设备暂时都连不上（点设备可手动重试）") else r.msg; err = !auto; break }
                if (!autoOn() || !r.retry) { endMsg = r.msg; err = true; break }
                if (r.connected && r.durMs >= 30_000) tries = 0
                val t0 = cur ?: break
                val wait = BACKOFF[minOf(tries, BACKOFF.size - 1)]; tries++
                val rm = r.msg
                upd { it.copy(txConnected = false, txPhase = 3, txStatus = tr("{0}；{1} 秒后自动重连（第 {2} 次）", rm, wait, tries)) }
                L.i("Link: auto-connect: reconnecting in ${wait}s to '${t0.label}' ${t0.host}:${t0.port} (attempt $tries), reason: ${r.log}")
                if (p == PROTO_MM && t0.id.isNotEmpty() && tries >= 2) discoverFor(15_000)
                if (!sleepWhileRun(wait * 1000L)) break
                val t = refreshTarget(t0)
                if (t.host != t0.host || t.port != t0.port) L.i("Link: auto-connect '${t.label}' address changed to ${t.host}:${t.port}")
                cur = t
                upd { it.copy(txPhase = 1, txStatus = tr("正在重连 {0}…（第 {1} 次）", t.label.ifEmpty { t.host }, tries)) }
                r = txOnce(c, t, p, true)
                if (r.connected) L.i("Link: auto-connect ended again after a successful reconnect: ${r.log}")
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            endMsg = tr("发送出错：{0}", t.message ?: t.javaClass.simpleName); err = true
            L.e("Link: send", t)
        } finally {
            client?.close(endMsg); client = null
            txRun = false; micYield = false
            vcReqNow = false; vcReqBlocked = null
            L.i("Link: send ended ($endMsg)")
            upd { it.copy(vcRemote = false, biDir = false, txOn = false, txConnected = false, txPhase = 0, txError = err, txStatus = endMsg, vcPeer = "", vcPeerMissing = false) }
            serviceSync()
        }
    }

    /** Translate a connection exception into plain language; the second item = whether an automatic retry is worthwhile */
    private fun describeFail(t: Throwable, host: String, port: Int): Pair<String, Boolean> {
        if (t is MmLinkException) return when (t.code) {
            MmLink.E_BAD_CODE -> tr("配对码不对：请核对接收端页面上的 6 位数字") to false
            MmLink.E_BUSY -> tr("配对码错误次数过多，对方已锁定 1 分钟，请稍后再试") to false
            MmLink.E_VERSION -> tr("双方版本不兼容：请把两端都更新到最新版") to false
            else -> tr("对方不是 MicMask 自有协议的接收端（连 MicYou 请在「高级」里切换协议）") to false
        }
        val kind = if (t is MmConnectFail) t.kind else MmLinkClient.classify(t, if ((t.message ?: "").startsWith("握手失败")) 1 else 0)
        if (t !is MmConnectFail && (t.message ?: "").startsWith("握手失败")) return tr("对方不是 MicYou 协议的接收端") to false
        return when (kind) {
            MmNet.F_TIMEOUT -> tr("连接超时：对方没有响应。确认对方已打开「接收」；用 EasyTier、Tailscale 等组网时，还要检查对方防火墙是否放行端口 {0}", port) to true
            MmNet.F_REFUSED -> tr("对方拒绝连接：设备在线，但没有打开「接收」（或两边协议不一致）") to true
            MmNet.F_UNREACHABLE -> tr("找不到对方 {0}：地址写错，或不在同一网络 / VPN 没连上", host) to true
            MmNet.F_HS_TIMEOUT -> tr("已连上对方，但它没有回应：这个端口上可能不是 MicMask，或协议选错") to true
            MmNet.F_CLOSED -> tr("连接时被对方断开：对方可能不是 MicMask 自有协议，或被防火墙拦截") to true
            else -> tr("连接失败：{0}", t.message ?: t.javaClass.simpleName) to true
        }
    }

    /** Remember the connected device (the MicMask protocol carries the device ID and pairing code) */
    private fun onTxConnected(t: TxTarget, ses: MmSession?, p: Int) {
        val sv = if (ses != null) upsertSaved(ses.peerId, ses.peerName, t.host, t.port, t.code, p, ROLE_TARGET, ses.peerPlatform != "windows")
                 else upsertSaved("", t.label.takeIf { it.isNotEmpty() && !it.contains(':') } ?: "", t.host, t.port, "", p, ROLE_TARGET, false)
        if (ses != null) saveCode(t.label.ifEmpty { t.host }, t.code)
        upd { it.copy(txTarget = sv.label) }
    }

    /** Connect once and send until the end */
    private fun txOnce(c: Context, t: TxTarget, p: Int, auto: Boolean): TxEnd {
        val host = t.host; val port = t.port; val code = t.code
        // 127.0.0.1 = USB (the PC runs adb reverse): adb reverse only forwards TCP, so audio goes in TCP frames
        val tcpOnly = host == "127.0.0.1" || host == "localhost"
        val remote = MmNet.looksRemote(host)
        val cto = if (auto) (if (remote) 4000 else 1500) else (if (remote) 6000 else 3000)
        var rec: AudioRecord? = null
        var tapOn = false
        var endMsg = tr("已停止")
        var connectedAt = 0L
        var retry = false
        var why = ""
        try {
            // alpha.25: automatic remote voice change request — when Receive is on here and the peer advertises "Change voice for others" in mDNS, CAP_VC_REQ is included from the start of the connection; after the handshake it is decided again from the peer's CAPS (see the send loop)
            vcReqBlocked = null
            vcReqNow = p == PROTO_MM && rxInj && vcAutoOn() && targetCaps(t) and MmLink.CAP_VC_NODE != 0
            if (vcReqNow) L.i("Link: remote voice change: '${t.label}' advertises 'Change voice for others' in mDNS and Receive is on here → requesting remote voice change on connect")
            val cl: LinkTx = try {
                if (p == PROTO_MM) {
                    val ses = MmLinkClient.connect(host, port, mmCfg(txIntent()), code, tcpOnly, object : MmSessionListener {
                        // Same session bidirectional: when Receive is on here, audio the peer sends on this connection is handled as received audio
                        override fun onPcm(s: MmSession, pcm: ShortArray) {
                            // Remote voice change: what comes back is the changed version of this device's speech → timestamp it as "received" and use it as the monitor (previously it was injected without monitoring, so you could not hear yourself remotely)
                            if (s.peerCaps?.vcNode == true && vcReqNow) {
                                val now = System.currentTimeMillis()
                                vcTiming.onRx(s.rxPos, now)
                                LinkMonitor.remote(pcm, LinkMonitor.SRC_VC, vcTiming.currentMs(now), s.jitterMs, !s.rxViaUdp)
                            }
                            onRxPcmFrom(pcm, s)
                        }
                        override fun onVcMark(s: MmSession, m: MmVcMark) { if (m.kind == 1) vcTiming.onReply(m, System.currentTimeMillis()) }
                        override fun onMonitor(s: MmSession, pcm: ShortArray, originTs: Int) = LinkMonitor.remote(pcm, LinkMonitor.SRC_MON, s.monLatencyMs, s.jitterMs, !s.udpTx)
                    }, { L.i("Link: send $it") }, cto, if (remote) 8000 else 5000)
                    ses.localBufMs = { _state.value.rxBufMs }
                    onTxConnected(t, ses, p)
                    MmTx(ses)
                } else {
                    val mc = MicYouClient(host, port, tcpOnly) { L.i("Link: send $it") }
                    mc.open(cto); onTxConnected(t, null, p); MicYouTx(mc)
                }
            } catch (e: Throwable) {
                if (e is InterruptedException) throw e
                val (msg, rt) = describeFail(e, host, port)
                L.w("Link: send connection $host:$port failed (${if (auto) "auto" else "manual"}, ${if (remote) "cross-subnet/tunnel address" else "LAN address"}, timeout ${cto}ms): ${e.message ?: e.javaClass.simpleName} → $msg")
                return TxEnd(msg, false, rt, e.message ?: e.javaClass.simpleName)
            }
            client = cl
            connectedAt = System.currentTimeMillis()
            upd { it.copy(txConnected = true, txPhase = 2, txError = false, txStatus = tr("已连接"), txCodec = if (p == PROTO_MM) "" else "PCM", txTransport = cl.transport) }
            // USB receive: after connecting to 127.0.0.1 (to the PC via adb reverse), the receive card changes to "already connected to the PC via the send connection"
            if (rxViaTx) { L.i("Link: USB receive: send connection is up to $host:$port, audio sent back by the PC is received on this connection (one bidirectional connection)"); usbRxStatus() }
            L.i("Link: send started → $host:$port protocol=${if (p == PROTO_MM) "MicMask (encrypted)" else "MicYou compatible"} ${if (tcpOnly) "TCP only (USB)" else "TCP+UDP"}")
            val buf = ShortArray(MicYou.FRAME)
            var src = ""          // "tap" / "mic"
            var lastStat = System.currentTimeMillis(); var lastPk = 0L; var lastBytes = 0L
            var firstLog = true
            var tapMiss = 0
            var lastWant = ""
            var shortReads = 0L
            var txDropped = 0L
            var lastUiTick = 0L
            var codecLogged = ""
            while (txRun && !cl.closed) {
                // Audio source (made explicit in 2.1.1-alpha.13):
                //  - Link receive is injecting (the shell output is the peer's voice) → take the real mic recorded by the shell (tapmic), never the pre-injection output, otherwise the received audio would be sent back and form a loop;
                //  - Own voice changing is running → take the pre-injection output (tap; what the peer hears is the changed voice);
                //  - Neither is on → the App records the raw microphone itself (mic).
                val rxLive = linkRxActive
                // Round 5: asking the peer to change the voice on our behalf → what is sent must be the raw voice (real mic), and the returned changed voice goes through receive-injection.
                // alpha.25: no longer a user-selected mode but automatic: requested only when Receive is on here + the peer has "Change voice for others" on (CAPS after the handshake, mDNS before it);
                // the peer withdraws "Change voice for others" (turned off / busy / inference failed) → this connection stops requesting and falls back to normal sending (the former round8 "switch back to sending the changed voice after 3 seconds")
                val mses = (cl as? MmTx)?.s
                if (p == PROTO_MM && mses != null) {
                    val pc = mses.peerCaps
                    val v = mses.peerVc?.takeIf { System.currentTimeMillis() - mses.peerVcMs < 6000 }
                    // 3 s grace after the handshake: the node's CAPS may first omit "Change voice for others" and add it later (onSession → updateIntent), so no decision is made within the grace period
                    val grace = System.currentTimeMillis() - connectedAt < 3000
                    if (vcReqNow && vcReqBlocked !== mses && pc != null && ((!pc.vcNode && !grace) || v?.state == MmVcStat.BUSY || v?.state == MmVcStat.FAILED)) {
                        vcReqBlocked = mses
                        val nm = mses.peerName.ifEmpty { t.label }
                        val note = if (v?.state == MmVcStat.FAILED) tr("「{0}」推理启动失败，已改为普通发送（不再请求代为变声）", nm)
                            else tr("「{0}」没开「为对方变声」或正忙，已改为普通发送（不再请求代为变声）", nm)
                        L.w("Link: remote voice change: the peer no longer offers it (platform=${mses.peerPlatform} caps=${pc.flags} state=${v?.state}) → this connection stops requesting: $note")
                        upd { it.copy(modeNote = note) }
                    }
                    val want = rxInj && vcAutoOn() && vcReqBlocked !== mses && when {
                        pc == null -> targetCaps(t) and MmLink.CAP_VC_NODE != 0
                        !pc.vcNode && grace && vcReqNow -> true
                        else -> pc.vcNode
                    }
                    if (want != vcReqNow) {
                        vcReqNow = want
                        if (want) upd { it.copy(modeNote = "") }
                        L.i(if (want) "Link: remote voice change: '${mses.peerName}' has 'Change voice for others' on and Receive is on here → requesting remote voice change (send raw voice, injected on return)" else "Link: remote voice change: stopped requesting (${if (!rxInj) "Receive turned off here" else if (!vcAutoOn()) "'Ask the other side to change my voice' turned off" else "peer does not offer it"}), falling back to normal sending")
                        syncTxIntent()
                    }
                }
                val vcReq = p == PROTO_MM && vcReqNow
                if (vcReq != _state.value.vcRemote) upd { it.copy(vcRemote = vcReq, vcPeer = if (vcReq) it.vcPeer else "", vcPeerMissing = false) }
                if (vcReq) {
                    if (mses != null && mses.txHook == null) {
                        // Round 6: end-to-end timestamps (about one per 200 ms) + hand this device's voiceprint gate parameters to the node (the node uses them to filter out bystanders before inference)
                        vcTiming.reset()
                        mses.txHook = { pos, t -> vcTiming.onSend(pos, t)?.let { mk -> mses.sendVcMark(mk) } }
                        val vp = runCatching { vcVoiceprint?.invoke() }.getOrNull()
                        mses.sendVcVp(vp ?: MmVcVp(false, 0f, FloatArray(0)))
                        L.i("Link: remote voice change: timestamping started; voiceprint gate parameters ${if (vp?.on == true) "sent to the peer (threshold ${"%.2f".format(vp.thr)})" else ": voiceprint gate is off here, not sent"}")
                    }
                    vcStatTick(mses, System.currentTimeMillis())
                } else {
                    if (mses?.txHook != null) mses.txHook = null
                }
                if (src != txSrcNow) { txSrcNow = src; LinkMonitor.shellActive(src == "tap"); syncTxIntent() }
                // Audio source: receive-injecting / asking the peer for remote voice change → the real mic recorded by the injection service (tapmic, loopback-safe); local voice changing → after voice changing (tap); neither → the App records the raw mic.
                // alpha.25: removes phone15's "auto-connect sending pauses while receive-injecting" (hold), going bidirectional directly as in alpha.17
                val want = when { vcReq && MicInjector.liveOn -> "tapmic"; rxLive && MicInjector.liveOn -> "tapmic"; MicInjector.liveOn && !rxLive -> "tap"; else -> "" }
                val bi = rxLive && src == "tapmic"
                if (bi != _state.value.biDir) upd { it.copy(biDir = bi) }
                if (want != lastWant) { lastWant = want; tapMiss = 0 }
                if (want.isNotEmpty() && src != want && tapMiss == 0) {
                    rec?.let { runCatching { it.stop() }; it.release(); micBtRestore() }; rec = null
                    val okSrc = MicInjector.linkTapMic(want == "tapmic")
                    tapOn = (okSrc || want == "tap") && MicInjector.linkTap(true)
                    if (tapOn) {
                        src = want; micYield = false
                        if (want == "tap") { upd { it.copy(txSource = tr("变声输出（对方听到的声音）")) }; L.i("Link: audio source → voice changer output (tapped before shell injection)") }
                        else if (vcReq) { upd { it.copy(txSource = tr("原声（请对方代为变声）")) }; L.i("Link: audio source → real mic (asking the peer for remote voice change, taken via the injection service)") }
                        else { upd { it.copy(txSource = tr("原始麦克风（接收注入中，不会把收到的声音发回去）")) }; L.i("Link: audio source → real mic (receive-injecting, taken via the injection service, loopback-safe)") }
                    } else if (++tapMiss == 1) L.w("Link: injection service does not support tapping (version mismatch?), using the raw microphone")
                }
                if (want != src && (src == "tap" || src == "tapmic")) { MicInjector.linkTap(false); MicInjector.linkTapMic(false); tapOn = false; src = "" }
                if (src == "tap" || src == "tapmic") {
                    val p = MicInjector.linkPull(SR / 2)
                    if (p == null) { src = ""; tapOn = false; continue }
                    // After the App is stalled by the system a large chunk is pulled at once: beyond 120 ms only the latest 40 ms is sent, so the backlog does not turn into latency
                    val keep = SR * 40 / 1000
                    if (p.size > SR * 120 / 1000) { txDropped += p.size - keep; cl.send(p, p.size - keep, keep) }
                    else if (p.isNotEmpty()) cl.send(p) else cl.send(p, 0, 0)
                    if (src == "tapmic" && p.isNotEmpty()) LinkMonitor.local(p, maxOf(0, p.size - keep), minOf(p.size, keep))
                    Thread.sleep(10)
                } else if (micYield) {
                    // Voice changing is about to start: do not record yet, wait for liveOn and then switch to tapping (at most 5 s)
                    rec?.let { runCatching { it.stop() }; it.release(); micBtRestore() }; rec = null
                    Thread.sleep(20)
                    if (!MicInjector.liveOn) { if (++shortReads > 250) { micYield = false; shortReads = 0 } }
                    cl.send(buf, 0, 0)
                } else {
                    if (rec == null) {
                        if (!hasMic()) { return TxEnd(tr("需要录音权限：请在系统设置里允许 MicMask 使用麦克风"), true, false, "no mic permission") }
                        rec = openMic()
                        if (rec == null) { return TxEnd(tr("打开麦克风失败：可能被其他应用占用"), true, false, "openMic failed") }
                        src = "mic"
                        upd { it.copy(txSource = if (vcReq) tr("原声（请对方代为变声）") else tr("原始麦克风（未开变声）")) }
                        L.i("Link: audio source → raw microphone (App recording, voice changing off)")
                    }
                    val k = rec.read(buf, 0, buf.size)
                    if (k > 0) { cl.send(buf, 0, k); LinkMonitor.local(buf, 0, k) } else Thread.sleep(5)
                }
                val now = System.currentTimeMillis()
                if (now - lastStat >= (if (firstLog) 5000 else 10000)) {
                    val dt = (now - lastStat).coerceAtLeast(1)
                    val kbps = ((cl.sentBytes - lastBytes) * 8 / dt).toInt()
                    upd { it.copy(txPackets = cl.sentPackets, txKbps = kbps, txRtt = cl.rttMs, txPeerLoss = cl.peerLoss ?: -1f, txPeerLatency = cl.peerLatency ?: -1, txCodec = cl.codec, txTransport = cl.transport) }
                    mses?.let { m -> if (m.plainAllowed || m.plain) L.i("Link: send encryption state: ${cryptoText(m)}") }
                    L.i("Link: send → $host:$port (${cl.transport}, ${if (p == PROTO_MM) "MicMask protocol ${cl.codec}" else "MicYou PCM"}) source=${when (src) { "tap" -> "voice changer output"; "tapmic" -> "real mic (via injection service, receive-injecting)"; else -> "raw microphone" }} packets ${cl.sentPackets} (+${cl.sentPackets - lastPk})" +
                        " bitrate $kbps kbps RTT ${cl.rttMs}ms local backlog dropped ${txDropped * 1000 / SR}ms" + (if (cl.peerLoss != null) " | 对端统计 丢包 ${"%.1f".format(cl.peerLoss!! * 100)}% 抖动 ${"%.1f".format(cl.peerJitter ?: 0f)}ms 延迟估计 ${cl.peerLatency}ms" else " | 对端未回统计"))
                    lastStat = now; lastPk = cl.sentPackets; lastBytes = cl.sentBytes; firstLog = false
                } else if (now - lastStat >= 1000 && cl.sentPackets - lastPk > 0) {
                    upd { it.copy(txPackets = cl.sentPackets, txRtt = cl.rttMs, txPeerLoss = cl.peerLoss ?: -1f, txPeerLatency = cl.peerLatency ?: -1, txCodec = cl.codec, txTransport = cl.transport,
                        txKbps = if (it.txKbps == 0) ((cl.sentBytes - lastBytes) * 8 / (now - lastStat)).toInt() else it.txKbps) }
                }
                if (now - lastUiTick >= 1000) {
                    lastUiTick = now; txUiTick(mses, now)
                    // 12-08: write one line with the reason when the codec is settled / changes (this device's "codec preference" only governs local receiving; sending follows the receiver's preference)
                    val why = cl.codecWhy
                    if (why.isNotEmpty() && why != codecLogged) { codecLogged = why; L.i("Link: send codec → $host:$port $why (this device's codec preference ${if (codecPref() == 1) "PCM" else "Opus"} only decides what others use when sending to this device)") }
                }
            }
            if (cl.closed && txRun) {
                why = cl.closeReason
                endMsg = when {
                    why.startsWith("心跳超时") -> tr("连接已断开：对方超过 5 秒没有回应（网络中断或对方被系统冻结）")
                    why.startsWith("对方已断开") -> tr("对方已停止接收")
                    why.startsWith("被新连接接管") -> tr("对方被另一台设备连上了")
                    else -> tr("连接已断开")
                }
                // Do not take it back automatically when the peer stopped on purpose / was taken over by another device
                retry = !why.startsWith("对方已断开") && !why.startsWith("被新连接接管")
            }
        } finally {
            val c0 = client
            if (c0 != null && !c0.closed) c0.close(endMsg)
            // Same-connection bidirectional: when this send connection drops, the receive display must be reset too (left alone if the listener has another session)
            val ms0 = (c0 as? MmTx)?.s
            if (ms0 != null && rxSrc === ms0) { rxSrc = null; if (server?.peer == null) onRxPeer(null, endMsg) }
            client = null
            if (rxViaTx && !rxRun) usbRxStatus()
            rec?.let { runCatching { it.stop() }; it.release(); micBtRestore() }
            if (tapOn) { MicInjector.linkTap(false); MicInjector.linkTapMic(false) }
            txSrcNow = ""; LinkMonitor.shellActive(false); LinkMonitor.stop()
            upd { it.copy(txCrypto = "", e2eMs = if (it.rxOn) it.e2eMs else -1, e2eSrc = if (it.rxOn) it.e2eSrc else "", vcSegLine = "", monSrc = "", monMs = -1, tunnelHint = "") }
        }
        return TxEnd(endMsg, true, retry, why.ifEmpty { endMsg }, System.currentTimeMillis() - connectedAt)
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? = runCatching {
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // round7 N9: choose the device by the "Input microphone" setting (0 auto, 1 built-in mic, 2 headset mic, 3 Bluetooth headset), same rule as pickMic in the injection process
        val sel = prefs()?.getInt("ai_mic", 0)?.coerceIn(0, 3) ?: 0
        val am = app?.getSystemService(android.media.AudioManager::class.java)
        val mics = runCatching { am?.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)?.toList() }.getOrNull().orEmpty()
        val head = mics.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET }
        val builtin = mics.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val bt = if (sel == 3) mics.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 } else null
        val dev = when (sel) { 1 -> builtin ?: head; 2 -> head ?: builtin; 3 -> bt ?: head ?: builtin; else -> null }
        if (sel == 3 && bt == null) L.w("Link: input microphone is set to Bluetooth headset, but no Bluetooth headset mic (SCO/LE) was found → falling back to auto")
        // Bluetooth SCO requires switching the communication device to the Bluetooth headset first (Android 12+), otherwise the system only provides the built-in mic
        if (bt != null && Build.VERSION.SDK_INT >= 31 && am != null) runCatching {
            val out = am.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 }
            if (out != null && am.setCommunicationDevice(out)) { micBtComm = true; L.i("Link: communication device switched to Bluetooth headset ${out.productName}") }
        }
        val src = if (bt != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        val r = AudioRecord(src, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SR / 25 * 2))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); micBtRestore(); null } else {
            if (dev != null) runCatching { r.setPreferredDevice(dev) }
            r.startRecording()
            L.i("Link: mic opened input microphone=${listOf("auto", "built-in mic", "headset mic", "Bluetooth headset")[sel]} requested=${dev?.let { "${it.type}/${it.productName}" } ?: "none"} actual=${runCatching { r.routedDevice?.let { "${it.type}/${it.productName}" } }.getOrNull() ?: "?"}")
            r
        }
    }.getOrNull()
    @Volatile private var micBtComm = false
    private fun micBtRestore() {
        if (!micBtComm) return
        micBtComm = false
        if (Build.VERSION.SDK_INT >= 31) runCatching { app?.getSystemService(android.media.AudioManager::class.java)?.clearCommunicationDevice() }
        L.i("Link: communication device restored")
    }

    // ================================================================= Receive

    @Volatile private var server: LinkRx? = null
    @Volatile private var rxStatThread: Thread? = null
    @Volatile private var rxRun = false
    private var nsdRegL: NsdManager.RegistrationListener? = null
    @Volatile private var rxProto = PROTO_MM
    /** Speaker playback (Basic mode, or when voice changing occupies the injection channel): adaptive jitter buffer (drift trimming + PLC) + AudioTrack thread */
    private val playBuf = MmPlayout(PRIME_MS)
    /** Receive buffer target level: adapts to jitter, transport (higher on TCP) and underruns (2.1.1-alpha.13) */
    private val rxTarget = MmBufTarget(udpMin = 60, udpMax = 140, tcpMin = 100, tcpMax = 200)
    /** Drift trimming on the injection path (drop / insert before pushing to the shell: whole low-energy frames, smooth splicing in voiced segments, round 5) */
    private val rxDrift = MmDriftCtl(PRIME_MS)
    private val rxPush = MmDriftPush(rxDrift)
    @Volatile private var rxTargetMs = PRIME_MS
    @Volatile private var shellPrimeMs = PRIME_MS
    /** True from when Link receive injection takes over until it stops (the sender uses it to take the real mic instead, avoiding loopback) */
    @Volatile private var linkRxActive = false
    /** Current receive audio source (listener session / send session of a bidirectional connection / MicYou): when audio arrives on both at once only the one currently sounding is used */
    @Volatile private var rxSrc: Any? = null
    @Volatile private var rxSrcMs = 0L
    @Volatile private var rxFadeIn = false
    /** Switch to speaker playback while voice changing occupies the injection channel (hint shown once) */
    @Volatile private var rxSpeakerFallback = false
    @Volatile private var playThread: Thread? = null
    @Volatile private var injectStarting = false
    @Volatile private var injected = false
    @Volatile private var lastPushMs = 0L
    /** Do not retry for 5 s after an injection start failure (otherwise every packet would retry) */
    @Volatile private var injectFailMs = 0L
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var shizukuMode = false

    @Volatile private var rxRetryGen = 0
    /** Number of automatic retries of the receive port (this round: reset on manual open by the user / successful open / entering USB receive) */
    @Volatile private var rxRetryN = 0
    private val RX_RETRY_S = intArrayOf(5, 10, 30, 60)
    private const val RX_RETRY_MAX = 10

    /**
     * USB receive (2.1.4-alpha.3): the PC version's one-click USB connection sets up adb reverse tcp:47310 on the phone, adbd on the phone holds 47310, so Receive here can never bind (EADDRINUSE).
     * In that case no listener is opened and [rxViaTx] is set: on the send connection to 127.0.0.1 (to the PC over USB), the audio sent back by the PC is handled as received audio and injected (one bidirectional connection, the send connection declares CAP_RECV).
     * Detection: after a bind EADDRINUSE, briefly connect to 127.0.0.1:47310 in the background (300 ms, closed once connected); connectable = someone is listening on this port on the local loopback = USB mapping (this device's own listener is not running at that moment).
     * It never opens the mic and sends on its own; after USB is unplugged / the mapping is revoked ([startUsbWatch] tries to bind the port every 3 s) it automatically switches back to a normal listener.
     */
    @Volatile private var rxViaTx = false
    /** Whether the receive side is receiving: normal listener ([rxRun]) or USB receive ([rxViaTx]) */
    private val rxOpen: Boolean get() = rxRun || rxViaTx
    /** Generation number of the USB probe / port-watch threads: incremented when leaving USB receive, turning Receive off or re-probing, so old threads exit accordingly */
    @Volatile private var usbGen = 0

    /** [user] = opened manually by the user (remembers "want to receive" and restores it automatically the next time the App opens); false when called by auto-connect */
    fun startReceive(user: Boolean = true) {
        val c = app ?: return
        if (user) { setRxWanted(true); rxRetryGen++; rxRetryN = 0 }
        if (rxRun) { if (user) { reAdvertise(); syncTxIntent(); upd { it.copy(rxStatus = if (it.rxPeer != null) tr("已连接 {0}，等待音频…", it.rxPeer) else tr("等待发送端连接…")) } }; return }
        val p = proto
        val port = if (p == PROTO_MM) MmLink.DEFAULT_PORT else MicYou.DEFAULT_PORT
        val srv: LinkRx = try {
            if (p == PROTO_MM) {
                val code = pairCode()
                val ms = MmLinkServer(port, mmCfg(MmLink.CAP_RECV), { pairCode() },
                    listenerFor = { object : MmSessionListener {
                        override fun onPcm(s: MmSession, pcm: ShortArray) = onRxPcmFrom(pcm, s)
                        override fun onCaps(s: MmSession, peer: MmCaps) = onRxCaps(s, peer)
                        override fun onClosed(s: MmSession, reason: String) { if (vcNode?.ses === s) stopVcNode(tr("对方已断开")); onRxPeer(null, reason) }
                        override fun onVcMark(s: MmSession, m: MmVcMark) { if (m.kind == 0) vcNode?.takeIf { it.ses === s }?.timing?.onReq(m, System.currentTimeMillis()) }
                        override fun onVcVp(s: MmSession, vp: MmVcVp) { peerVp = vp; vcNode?.takeIf { it.ses === s }?.let { applyNodeCfg(it) } }
                    } },
                    onSession = { ses -> ses.localBufMs = { _state.value.rxBufMs }; if (vcNodeOn()) ses.updateIntent(nodeIntent(ses)); onRxPeer("${rememberSender(ses)}（${ses.peerIp.hostAddress}）", "") },
                    log = { L.i("Link: receive $it") })
                ms.start(); upd { it.copy(code = code) }; MmRx(ms)
            } else {
                val mc = MicYouServer(port, onPcm = ::onRxPcm, onPeer = ::onRxPeer, log = { L.i("Link: receive $it") }, bufMs = { _state.value.rxBufMs })
                mc.start(); MicYouRx(mc)
            }
        } catch (t: Throwable) {
            L.w("Link: failed to open receive port $port: ${t.message}")
            if (addrInUse(t)) { onPortBusy(port, p); return }
            if (rxViaTx) { usbRxStatus(); startUsbWatch(port); return }   // In USB receive: stay, keep watching the port
            upd { it.copy(rxOn = false, rxStatus = tr("端口 {0} 打开失败，无法开始接收：{1}", port, t.message ?: t.javaClass.simpleName)) }
            scheduleRxRetry(port)
            return
        }
        // The port is free again (USB unplugged / mapping revoked): switch from USB receive back to a normal listener
        if (rxViaTx) leaveUsbRx("端口 $port 已能监听，改回普通接收")
        rxRetryN = 0
        if (!rxInj) L.i("Link: listener only (change voice for others), ordinary received audio is not injected")
        server = srv; rxRun = true; rxProto = p
        shizukuMode = MicInjector.shizukuGranted()
        val addrs = MmNet.localAddrs()
        upd { it.copy(rxOn = true, rxPeer = null, rxPackets = 0, rxLost = 0, rxBufMs = 0, rxLatency = -1, rxInjecting = false, rxPlayback = false, ips = addrs.filter { a -> !a.v6 }.map { a -> a.ip }, addrs = addrs,
            rxStatus = if (shizukuMode) tr("等待发送端连接…") else tr("等待发送端连接…（普通模式：只能外放播放，不能注入）")) }
        registerNsd(c)
        serviceSync()
        L.i("Link: receive started (${if (shizukuMode) "injection mode" else "Basic mode, speaker playback"}) protocol=${if (p == PROTO_MM) "MicMask (encrypted, pairing code)" else "MicYou compatible"} this device ${addrs.joinToString { a -> "${a.ip} (${a.iface}${if (a.vpn.isNotEmpty()) " " + a.vpn else ""})" }} listening on 0.0.0.0 port " +
            if (p == PROTO_MM) "$port（TCP/UDP）" else "$port/${port + 1}")
        startRxMonitor()
        syncTxIntent()
    }

    /** Statistics thread: assign before starting (the thread checks rxStatThread === itself to decide whether to exit, so the old one ends naturally) */
    private fun startRxMonitor() {
        val t = Thread({ rxMonitor() }, "link-rx-stat"); t.isDaemon = true
        rxStatThread = t; t.start()
    }

    private fun addrInUse(t: Throwable): Boolean {
        var e: Throwable? = t; var n = 0
        while (e != null && n++ < 5) {
            val m = e.message ?: ""
            if (m.contains("EADDRINUSE") || m.contains("Address already in use", ignoreCase = true)) return true
            e = e.cause
        }
        return t is java.net.BindException && (t.message ?: "").isEmpty()
    }

    /** Whether anyone is listening on this port on the local loopback (closed as soon as connected, no data is sent) */
    private fun loopbackListening(port: Int): Boolean = runCatching {
        java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), 300) }
        true
    }.getOrDefault(false)

    /** Whether the port can be bound now (closed right after a trial bind, with reuseAddress + 0.0.0.0 like MmLinkServer) */
    private fun portBindable(port: Int): Boolean = runCatching {
        java.net.ServerSocket().use { s -> s.reuseAddress = true; s.bind(java.net.InetSocketAddress(port)) }
        true
    }.getOrDefault(false)

    /** Bind EADDRINUSE: with the MicMask protocol + wanting to receive, probe in the background whether it is a USB mapping; if so enter USB receive, otherwise handle it as ordinary occupation (retry with backoff) */
    private fun onPortBusy(port: Int, p: Int) {
        if (rxViaTx) { usbRxStatus(); startUsbWatch(port); return }   // Already in USB receive: stay, restart watching the port
        if (p != PROTO_MM || !rxWanted()) { portBusyFail(port); return }
        val g = ++usbGen
        upd { it.copy(rxOn = false, rxStatus = tr("端口 {0} 被占用，正在检查是不是电脑版的 USB 映射…", port)) }
        Thread({
            val usb = loopbackListening(port)
            L.i("Link: receive port $port is occupied, probing 127.0.0.1:$port ${if (usb) "connectable → judged to be a USB mapping (adb reverse)" else "not connectable → not a USB mapping"}")
            main.post {
                // The user turned Receive off / changed protocol / re-probed during probing: discard
                if (g == usbGen && !rxRun && !rxViaTx && rxWanted() && proto == PROTO_MM) { if (usb) enterUsbRx(port) else portBusyFail(port) }
            }
        }, "link-rx-usbprobe").apply { isDaemon = true; start() }
    }

    private fun portBusyFail(port: Int) {
        upd { it.copy(rxOn = false, rxUsb = false, rxStatus = tr("端口 {0} 被占用，无法开始接收：可能是电脑版的 USB 映射（adb reverse），或本机其他程序 / 另一个 MicMask 占用了它", port)) }
        scheduleRxRetry(port)
    }

    private fun enterUsbRx(port: Int) {
        rxViaTx = true; rxProto = PROTO_MM; rxRetryN = 0; rxRetryGen++
        rxSrc = null; rxIgnoreLogged = false
        shizukuMode = MicInjector.shizukuGranted()
        L.i("Link: USB receive started: port $port is occupied by a USB mapping, no listener is opened; receiving audio sent back by the PC on the send connection to 127.0.0.1 (one bidirectional connection, ${if (shizukuMode) "injection mode" else "Basic mode, speaker playback"})")
        upd { it.copy(rxUsb = true, rxOn = false, rxPeer = null, rxPackets = 0, rxLost = 0, rxBufMs = 0, rxLatency = -1, rxInjecting = false, rxPlayback = false) }
        usbRxStatus()
        startRxMonitor()
        startUsbWatch(port)
        syncTxIntent()
    }

    /** Leave USB receive (clears only the USB path's state; the caller then switches back to a normal listener or turns Receive off) */
    private fun leaveUsbRx(why: String) {
        if (!rxViaTx) return
        rxViaTx = false; usbGen++; rxStatThread = null
        L.i("Link: USB receive ended ($why)")
        stopInject(why); stopPlayback()
        rxSrc = null; rxSpeakerFallback = false
        upd { it.copy(rxUsb = false, rxPeer = null, rxInjecting = false, rxPlayback = false) }
    }

    /** During USB receive, try to bind the port every 3 s: bindable = mapping revoked / USB unplugged, switch back to a normal listener */
    private fun startUsbWatch(port: Int) {
        val g = ++usbGen
        Thread({
            while (true) {
                try { Thread.sleep(3000) } catch (_: InterruptedException) { return@Thread }
                if (g != usbGen || !rxViaTx || rxRun) return@Thread
                if (portBindable(port)) {
                    main.post { if (g == usbGen && rxViaTx && !rxRun) { L.i("Link: USB receive: port $port is free again (USB mapping revoked or USB unplugged) → switching back to a normal listener"); startReceive(user = false) } }
                    return@Thread
                }
            }
        }, "link-rx-usbwatch").apply { isDaemon = true; start() }
    }

    /** Whether this device's send connection is currently connected to 127.0.0.1 (USB) */
    private fun usbTxUp(): Boolean = (client as? MmTx)?.s?.let { !it.closed && it.peerIp.isLoopbackAddress } == true

    private fun usbHint(): String = if (usbTxUp()) tr("USB 接收：已经由发送连接连上电脑，电脑回传的声音在这条连接上接收")
        else tr("USB 映射占用了端口 {0}：请在「发送」里连 127.0.0.1，电脑回传的声音会走同一条连接", MmLink.DEFAULT_PORT)

    private fun usbRxStatus() { if (rxViaTx) { val h = usbHint(); upd { it.copy(rxStatus = h) } } }

    /**
     * When opening the port fails, "want to receive" is set and auto-connect is on: each failure schedules one retry, backing off 5, 10, 30, 60 seconds (60 seconds from then on),
     * and after [RX_RETRY_MAX] consecutive failures it stops and shows a hint (the count restarts when the user turns Receive off and on, or the next time the App opens).
     */
    private fun scheduleRxRetry(port: Int) {
        if (!autoOn() || !listenWanted()) return
        if (rxRetryN >= RX_RETRY_MAX) {
            L.w("Link: auto-connect: receive port $port failed to open $RX_RETRY_MAX times in a row, stopping automatic retries")
            upd { it.copy(rxStatus = tr("端口 {0} 一直被占用，已停止自动重试（共 {1} 次）。拔掉 USB 线或关掉占用它的程序后，关掉再打开「接收」即可重试", port, RX_RETRY_MAX)) }
            return
        }
        val n = ++rxRetryN
        val w = RX_RETRY_S[minOf(n - 1, RX_RETRY_S.size - 1)]
        val g = ++rxRetryGen
        L.i("Link: auto-connect: failed to open the receive port, retrying in ${w}s (attempt $n/$RX_RETRY_MAX)")
        Thread({
            try { Thread.sleep(w * 1000L) } catch (_: InterruptedException) { return@Thread }
            main.post { if (g == rxRetryGen && !rxOpen && autoOn() && listenWanted()) startReceive(user = false) }
        }, "link-rx-retry").apply { isDaemon = true; start() }
    }

    /** Remember the sender that connected to this device (by device ID) and return its display name (the alias if renamed); the log records a known device reconnecting */
    private fun rememberSender(ses: MmSession): String {
        val old = _state.value.saved.firstOrNull { it.id == ses.peerId }
        val ip = ses.peerIp.hostAddress ?: ""
        val d = upsertSaved(ses.peerId, ses.peerName, ip, MmLink.DEFAULT_PORT, "", PROTO_MM, ROLE_SENDER, ses.peerPlatform != "windows")
        rxPeerId = ses.peerId
        if (old != null) L.i("Link: auto-connect: known device '${d.label}' (ID ${ses.peerId.take(8)}) connected to this device, address $ip${if (old.host != ip && old.host.isNotEmpty()) " (last ${old.host})" else ""}")
        return d.label
    }

    /** [user] = turned off manually by the user (receive is no longer restored automatically) */
    fun stopReceive(user: Boolean = true) {
        if (user) { setRxWanted(false); rxRetryGen++ }
        usbGen++
        if (!rxOpen) return
        val usb = rxViaTx
        rxRun = false; rxViaTx = false; rxPeerId = ""; rxIgnoreLogged = false
        stopVcNode(tr("接收已关闭"))
        unregisterNsd()
        server?.stop(); server = null
        stopInject(tr("接收已关闭"))
        stopPlayback()
        upd { it.copy(rxOn = false, rxUsb = false, rxPeer = null, rxInjecting = false, rxPlayback = false, rxStatus = tr("已关闭")) }
        L.i(if (usb) "Link: receive closed (USB receive)" else "Link: receive closed")
        rxSrc = null; rxSpeakerFallback = false
        syncTxIntent()
        serviceSync()
    }

    private fun registerNsd(c: Context) {
        val m = c.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val mm = rxProto == PROTO_MM
        val si = NsdServiceInfo().apply {
            serviceName = deviceName(); serviceType = if (mm) MmLink.MDNS_TYPE else MicYou.MDNS_TYPE; port = if (mm) MmLink.DEFAULT_PORT else MicYou.DEFAULT_PORT
            runCatching { setAttribute("app", "micmask") }
            if (mm) runCatching {
                setAttribute("v", MmLink.VERSION.toString()); setAttribute("plat", "android")
                setAttribute("id", deviceId().copyOf(4).joinToString("") { "%02x".format(it) })
                // round7: advertise capability bits (receive + whether "Change voice for others" is on), the sender filters its device list by mode; older senders ignore this key
                // alpha.25: when "Receive" is off and only "Change voice for others" is on, CAP_RECV is not advertised (the sender thus knows this device only helps with voice changing and does not inject)
                setAttribute("caps", ((if (rxInj) MmLink.CAP_RECV else 0) or (if (vcNodeOn()) MmLink.CAP_VC_NODE else 0)).toString())
            }
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(s: NsdServiceInfo) { myServiceName = s.serviceName; L.i("Link: mDNS advertised '${s.serviceName}'") }
            override fun onRegistrationFailed(s: NsdServiceInfo, e: Int) { L.w("Link: mDNS advertisement failed err=$e (the peer can enter the IP manually)") }
            override fun onServiceUnregistered(s: NsdServiceInfo) {}
            override fun onUnregistrationFailed(s: NsdServiceInfo, e: Int) {}
        }
        nsdRegL = l
        runCatching { m.registerService(si, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { L.w("Link: registerService failed ${it.message}"); nsdRegL = null }
    }

    private fun unregisterNsd() {
        val c = app ?: return; val l = nsdRegL ?: return
        nsdRegL = null; myServiceName = null
        runCatching { (c.getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(l) }
    }

    private fun onRxPeer(peer: String?, why: String) {
        if (peer == null) rxPeerId = ""
        if (peer != null) {
            upd { it.copy(rxPeer = peer, rxStatus = tr("已连接 {0}，等待音频…", peer)) }
        } else {
            stopInject(tr("发送端断开，已恢复真麦"))
            stopPlayback()
            val st = when { rxRun -> tr("发送端已断开，等待重新连接…"); rxViaTx -> usbHint(); else -> tr("已关闭") }
            upd { it.copy(rxPeer = null, rxInjecting = false, rxPlayback = false, rxStatus = st) }
        }
    }

    /** MicYou-compatible receive (only one stream) */
    private fun onRxPcm(pcm: ShortArray) = onRxPcmFrom(pcm, "micyou")

    /** Statistics view of the current receive source: the send session when the connection is bidirectional, otherwise the listener */
    private fun rxView(): LinkRx? {
        val src = rxSrc
        val srv = server
        if (src is MmSession && !src.closed && (srv as? MmRx)?.c !== src && System.currentTimeMillis() - rxSrcMs < 3000) return MmRx(null, src)
        return srv
    }

    /**
     * Network thread callback: 10 ms of PCM per packet, [src] = source session. When both paths carry audio at once (the peer both connected to this device's Receive and sends back on this device's send connection),
     * only the one currently sounding is used (switching to the other only after 300 ms without new packets), so the same voice is not layered twice.
     */
    private fun onRxPcmFrom(pcm: ShortArray, src: Any) {
        // Inference node: what the requester sends is the raw voice; it is run through inference here and sent back on the same session, not injected / played
        vcNode?.let { n -> if (src === n.ses) { val t = System.currentTimeMillis(); n.eng.feed(pcm, n.ses.rxPos); n.timing.onIn(n.ses.rxPos, t); n.lastInMs = t; n.inFrames++; return } }
        // alpha.25: with only "Change voice for others" on (Receive off), it helps change someone's voice but does not inject / play other people's voice
        if (!rxInj) { if (src is MmSession && !rxIgnoreLogged) { rxIgnoreLogged = true; L.i("Link: received audio from '${src.peerName}', but Receive is off here (only change voice for others is on), not injecting") }; return }
        // Round 6: the sender requested the monitor stream (it has no voice-changing result to listen to locally) → send the received audio back to it at a low bitrate as its monitor
        if (src is MmSession && src.peerWantsMonitor && pcm.size == MmLink.FRAME) src.sendMonitor(pcm, src.rxPos - MmLink.FRAME)
        // The peer requested "remote voice change" (what it sends is the raw voice) but the node is not running here (load failed / turned off): the raw voice is neither injected nor played
        if (src is MmSession && src.peerCaps?.vcReq == true) return
        if (!rxOpen) return
        rxLevelAcc(pcm)
        val now = System.currentTimeMillis()
        val cur = rxSrc
        if (cur != null && cur !== src && now - rxSrcMs < 300) return
        if (cur !== src) {
            rxSrc = src
            if (src is MmSession && src !== (server as? MmRx)?.c) {
                L.i("Link: receive ← same-connection bidirectional (${src.peerName}, audio sent back on this device's send connection)")
                upd { it.copy(rxPeer = tr("{0}（同一连接）", src.peerName), rxStatus = tr("已连接 {0}，等待音频…", src.peerName)) }
            }
        }
        if (now - lastPushMs > 60) rxFadeIn = true
        rxSrcMs = now
        lastPushMs = now
        // Voice changing is running (occupying the injection channel): remote audio cannot be injected, so play it on the speaker instead of "hearing nothing"
        val voiceChangerBusy = shizukuMode && MicInjector.liveOn && !injected && !injectStarting && !linkRxActive
        if (shizukuMode && !voiceChangerBusy) {
            if (rxSpeakerFallback) { rxSpeakerFallback = false; stopPlayback() }
            if (injected && MicInjector.liveOn) { pushInject(pcm); earback(pcm, src); return }
            if (!injected && !injectStarting && now - injectFailMs > 5000) {
                injectStarting = true
                main.post { injectStarting = false; startInject() }   // Binding the Shizuku service etc. must happen on the main thread
            }
        } else {
            if (voiceChangerBusy && !rxSpeakerFallback) {
                rxSpeakerFallback = true
                L.i("Link: voice changing is running, received audio cannot be injected, playing on the speaker instead")
                upd { it.copy(rxStatus = tr("变声正在运行：接收的声音改为外放（停止变声后自动改回注入）")) }
            }
            if (playThread == null) startPlayback()
            playBuf.write(pcm)
        }
    }

    @Volatile private var rxIgnoreLogged = false

    // after-212a2: level of the received audio (reported once per receive statistics line: peak / mean of voiced segments in dBFS), to tell "the peer sent it quiet" apart from "this device's processing made it quieter"
    private var rxLvPk = 0; private var rxLvSq = 0.0; private var rxLvN = 0L; private var rxLvVoicedSq = 0.0; private var rxLvVoicedN = 0L
    @Synchronized private fun rxLevelAcc(pcm: ShortArray) {
        var pk = 0; var sq = 0.0
        for (v in pcm) { val a = if (v < 0) -v.toInt() else v.toInt(); if (a > pk) pk = a; sq += v.toDouble() * v }
        if (pk > rxLvPk) rxLvPk = pk
        rxLvSq += sq; rxLvN += pcm.size
        if (pk > 1036) { rxLvVoicedSq += sq; rxLvVoicedN += pcm.size }   // a frame peak > -30 dBFS counts as voiced
    }
    @Synchronized private fun rxLevelTake(): String {
        fun db(x: Double) = if (x <= 1e-12) "-∞" else "%.0f".format(10 * Math.log10(x))
        val pk = if (rxLvPk > 0) db((rxLvPk / 32768.0).let { it * it }) else "-∞"
        val all = if (rxLvN > 0) db(rxLvSq / rxLvN / 32768.0 / 32768.0) else "-∞"
        val vo = if (rxLvVoicedN > 0) db(rxLvVoicedSq / rxLvVoicedN / 32768.0 / 32768.0) else "无"
        rxLvPk = 0; rxLvSq = 0.0; rxLvN = 0; rxLvVoicedSq = 0.0; rxLvVoicedN = 0
        return "电平 峰值 ${pk}dBFS 均值 ${all}dBFS 有声段 ${vo}dBFS "
    }

    /**
     * alpha.25 monitor rule: monitor = the stream that finally goes into the target app. While receive-injecting it plays the stream that was received and injected (for example audio returned after processing by third-party voice-changing software on a PC),
     * rather than this device's voice-changer output / raw voice. The stream returned by remote voice change has already been fed in the send connection's onPcm as SRC_VC (with timestamped latency) and is not repeated here.
     */
    private fun earback(pcm: ShortArray, src: Any) {
        if (LinkMonitor.mode == LinkMonitor.MODE_OFF) return
        val ms = src as? MmSession
        if (ms != null && vcReqNow && ms.peerCaps?.vcNode == true && (client as? MmTx)?.s === ms) return
        LinkMonitor.remote(pcm, LinkMonitor.SRC_RX, ms?.rttMs?.takeIf { it >= 0 }?.let { it / 2 + 10 } ?: -1, ms?.jitterMs ?: 0f, ms?.let { !it.rxViaUdp } ?: false)
    }

    /**
     * Injection path: drift trimming + fade-in after an underrun recovery, then push to the shell. Round 5: with continuous sound (music, continuous speech) it no longer waits 1.5 s before hard-dropping 10 ms,
     * but shortens the wait according to the deviation and drops / inserts 5–15 ms smoothly in voiced segments using WSOLA-style splicing (MmDriftPush), so the shell buffer no longer keeps growing under continuous music.
     */
    private fun pushInject(pcm: ShortArray) {
        if (pcm.size != MmLink.FRAME) { MicInjector.livePush(pcm); return }
        rxPush.process(pcm) { o ->
            val f = if (rxFadeIn) o.copyOf().also { MmDsp.fadeIn(it, 0, minOf(it.size, SR * 5 / 1000)); rxFadeIn = false } else o
            MicInjector.livePush(f)
        }
    }

    private fun startInject() {
        val c = app ?: return
        if (!rxOpen || (server?.peer == null && rxSrc !is MmSession)) return
        if (MicInjector.liveOn) {
            injectFailMs = System.currentTimeMillis()
            upd { it.copy(rxStatus = tr("变声正在运行：先停止变声，接收的声音才能注入")) }
            return
        }
        val (target, source) = targetProvider?.invoke() ?: (MicInjector.DEFAULT_TARGET to MediaRecorder.AudioSource.MIC)
        injectStarting = true
        MicInjector.modeLabel = tr("传音接收")
        val prime = rxTargetMs
        L.i("Link: started injecting remote audio target=${if (MicInjector.scopeAuto) "auto-detect" else target} pre-buffer ${prime}ms (adapts to the link)")
        upd { it.copy(rxStatus = tr("正在接管麦克风…")) }
        linkRxActive = true; shellPrimeMs = prime; rxPush.reset(); rxDrift.targetMs = prime
        MicInjector.startLive(c, target, 0f, source, external = true, primeMs = prime, rvcInShell = false, linkRx = true) { msg ->
            if (MicInjector.liveOn && !injected) {
                injected = true; injectStarting = false
                // The remote audio is already processed by the peer: effect chain bypassed, monitor off
                Thread { runCatching { MicInjector.setFx(FxChain.neutral()); MicInjector.setMonitor(false) } }.start()
                upd { it.copy(rxInjecting = true, rxStatus = tr("正在注入：对方说话会替代你的麦克风")) }
            }
            if (!MicInjector.liveOn) {
                val was = injected
                if (!was) injectFailMs = System.currentTimeMillis()
                injected = false; injectStarting = false; linkRxActive = false
                if (was || msg.isNotEmpty()) upd { it.copy(rxInjecting = false, rxStatus = if (rxOpen) msg else it.rxStatus) }
            }
        }
    }

    private fun stopInject(why: String) {
        if (!injected && !injectStarting) { linkRxActive = false; return }
        injected = false; injectStarting = false; linkRxActive = false
        if (MicInjector.liveOn) MicInjector.stopLive()
        MicInjector.modeLabel = null
        L.i("Link: injection stopped ($why)")
        upd { it.copy(rxInjecting = false) }
    }

    private fun startPlayback() {
        playBuf.clear()
        val t = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val at = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(min, SR / 25 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
            }.getOrNull() ?: return@Thread
            at.play()
            upd { it.copy(rxPlayback = true, rxStatus = if (rxSpeakerFallback) tr("变声正在运行：接收的声音改为外放（停止变声后自动改回注入）") else tr("正在外放播放（普通模式不能注入）")) }
            val b = ShortArray(MicYou.FRAME)
            try {
                while (rxOpen && playThread === Thread.currentThread()) {
                    playBuf.read(b, b.size)
                    at.write(b, 0, b.size)
                }
            } finally { runCatching { at.stop() }; at.release() }
        }, "link-rx-play")
        playThread = t; t.start()
    }

    private fun stopPlayback() { playThread = null; playBuf.clear(); upd { it.copy(rxPlayback = false) } }

    /** Refresh the UI statistics every second and write one log line every 5–10 s; stop injecting and restore the real mic after 3 s without audio */
    private fun rxMonitor() {
        var lastLog = System.currentTimeMillis(); var firstLog = true; var lastPk = 0L; var lastLost = 0L
        var tick = 0
        var lastTargetLog = 0
        val me = Thread.currentThread()
        while (rxOpen && rxStatThread === me) {
            // Every 250 ms: sample the injection buffer level for drift trimming and update the adaptive target; refresh the UI every second, write the log every 5–10 s
            try { Thread.sleep(250) } catch (_: InterruptedException) { break }
            tick++
            if (server == null && !rxViaTx) break
            val s = rxView()
            if (s == null) {
                // USB receive: there is no listener, and after 3 s without audio on the send connection rxView is empty — underrun protection (stop injecting / playing) is done as usual
                if (!rxViaTx) break
                if (tick % 4 == 0) rxIdleCheck(System.currentTimeMillis())
                continue
            }
            val now = System.currentTimeMillis()
            val level = when {
                injected -> MicInjector.outState()?.second ?: -1
                playThread != null -> playBuf.sizeMs()
                else -> -1
            }
            if (injected && level >= 0) rxDrift.report(level, now)
            // Adaptive target: higher on TCP (UDP blocked / tunnel)
            val tcp = (s as? MmRx)?.tcp ?: (s.transport == "TCP")
            val under = if (injected) MicInjector.underNow.coerceAtLeast(0) else playBuf.underruns
            val target = rxTarget.update(s.jitterMs, tcp, s.rttMs.coerceAtLeast(0), under, now)
            rxTargetMs = target
            playBuf.targetMs = target
            rxDrift.targetMs = target
            if (injected && kotlin.math.abs(target - shellPrimeMs) >= 10) {
                if (MicInjector.linkPrime(target)) shellPrimeMs = target
                else shellPrimeMs = target   // Old shell does not support it: stop retrying (the target is still used for App-side trimming)
            }
            if (kotlin.math.abs(target - lastTargetLog) >= 20) {
                L.i("Link: receive buffer target → ${target}ms (${if (tcp) "TCP" else "UDP"}, jitter ${"%.1f".format(s.jitterMs)}ms, RTT ${s.rttMs}ms, underrun compensation ${rxTarget.boostMs}ms)")
                lastTargetLog = target
            }
            if (tick % 4 != 0) continue
            rxIdleCheck(now)
            // STATS.bufMs = the trough of the playback queue over the last 1 s (injection: shell output buffer; speaker: playback buffer)
            val bufMs = when {
                injected -> rxDrift.lowWaterMs.takeIf { it >= 0 } ?: level.coerceAtLeast(0)
                playThread != null -> playBuf.lowWaterMs()
                else -> 0
            }
            val rtt = s.rttMs
            val lat = if (s.packets > 0) bufMs + (if (rtt >= 0) rtt / 2 else 0) + 10 else -1
            if (rxProto == PROTO_MICYOU && s.opusPackets > 0 && s.opusPackets == s.packets && s.packets % 50 == 0L)
                upd { it.copy(rxStatus = tr("对方发送的是 Opus 编码，当前版本只支持 PCM（请用 MicMask 发送）")) }
            val rxSes = (s as? MmRx)?.c
            upd { it.copy(rxPackets = s.packets, rxLost = s.lost, rxBufMs = bufMs, rxLatency = lat, rxCrypto = rxSes?.let { m -> cryptoText(m) } ?: "",
                e2eMs = if (it.txOn) it.e2eMs else lat, e2eSrc = if (it.txOn) it.e2eSrc else tr("本机估计"), jitterMs = if (it.txOn) it.jitterMs else s.jitterMs) }
            if (s.peer != null && now - lastLog >= (if (firstLog) 5000 else 10000)) {
                val total = s.packets + s.lost
                L.i("Link: receive ← ${s.peer} (${s.transport.ifEmpty { "?" }}, ${if (rxProto == PROTO_MM) "MicMask protocol" else "MicYou"}${s.extra}) packets ${s.packets} (+${s.packets - lastPk}) lost ${s.lost} (+${s.lost - lastLost}, " +
                    "${if (total > 0) "%.1f".format(s.lost * 100.0 / total) else "0.0"}%) reordered ${s.reordered} late ${s.late} jitter ${"%.1f".format(s.jitterMs)}ms " +
                    "buffer ${bufMs}ms (target $target) RTT ${rtt}ms latency estimate ${lat}ms " + rxLevelTake() +
                    (if (injected) "注入=是 断流 ${MicInjector.underNow} 漂移丢 ${rxPush.droppedSamples / 48}ms 补 ${rxPush.insertedSamples / 48}ms（有声段平滑 ${rxDrift.forced} 次）" else if (playThread != null) "外放${if (rxSpeakerFallback) "（变声占用注入）" else ""} 断流 ${playBuf.underruns} 裁剪 ${playBuf.trimmedMs}ms 补 ${playBuf.insertedMs}ms（平滑 ${playBuf.smoothOps} 次）PLC ${playBuf.plcFrames}" else "注入=否") +
                    (if (s.opusPackets > 0) " Opus包(未解) ${s.opusPackets}" else "") + (if (s.rejected > 0) " 拒收 ${s.rejected}" else ""))
                lastLog = now; firstLog = false; lastPk = s.packets; lastLost = s.lost
            }
        }
    }

    /** No audio received for 3 s: stop injecting (restore the real mic) / stop speaker playback */
    private fun rxIdleCheck(now: Long) {
        if ((injected || injectStarting) && now - lastPushMs > 3000) {
            stopInject(tr("3 秒没有收到音频，已恢复真麦"))
            upd { it.copy(rxStatus = tr("音频中断，已恢复真麦；恢复后自动重新接管")) }
        }
        if (playThread != null && now - lastPushMs > 3000) stopPlayback()
    }

    // ================================================================= Inference node (round 5: a strong device changes the voice for a weak one)

    /**
     * Real-time voice-changing engine in the App process (provided by MainViewModel according to the current voice and AI settings; LinkHub does not depend on model code).
     * The input is the raw voice sent by the requester (48 kHz mono); the output comes back block by block via callback (block length = current tier, about 250–500 ms).
     */
    interface VcEngine {
        /** Load the model and start; blocks until started (or throws). [out] is called back on the synthesis thread with the voice-changed result */
        fun start(onStage: (String) -> Unit, out: (ShortArray) -> Unit)
        /** [endPos] = the sample position of the end of this frame in the requester's send stream (for timestamp alignment) */
        fun feed(pcm: ShortArray, endPos: Int)
        fun stop()
        /**
         * Pre-inference gate (round 6): [denoise] input noise reduction (this device's TorchGate); [gateOn] skip inference on silence (this device's silence threshold, silent blocks are returned as silence directly);
         * [vp] the requester's voiceprint gate (null / off = not used). Returns a description of what took effect (log / UI)
         */
        fun configure(denoise: Boolean, gateOn: Boolean, vp: MmVcVp?): String
        /** Callback when each block finishes inference: requester position [inStart, inEnd), start / end time (ms), whether it is a silent block, and the write start of this block's output (engine output counter) */
        var onBlock: ((inStart: Long, inEnd: Long, t0: Long, t1: Long, gated: Boolean, outW: Long) -> Unit)?
        /** Inference latency of the most recent block from input to output (ms) */
        val lagMs: Int
        /** Duration of each block (ms) */
        val blockMs: Int
        val voice: String
    }
    @Volatile var vcEngineFactory: (() -> VcEngine?)? = null

    private class VcNode(val ses: MmSession, val eng: VcEngine) {
        @Volatile var run = true
        @Volatile var state = MmVcStat.LOADING
        /** Inference output arrives block by block (bursty) and is sent back at a steady 10 ms cadence; level = block length + 80 ms (same rule as the pre-buffer of local voice changing), clock drift is handled by the shared drift trimming */
        val out = MmPlayout(targetMs = 380, hardMs = 900)
        @Volatile var inFrames = 0L
        @Volatile var outFrames = 0L
        val t0 = System.currentTimeMillis()
        /** Round 6: latency timestamps, number of samples written into the return buffer, time the raw voice was last received (idle timeout) */
        val timing = MmVcNodeTiming()
        @Volatile var written = 0L
        @Volatile var lastInMs = System.currentTimeMillis()
        @Volatile var cfgLine = ""
    }
    /** The voiceprint gate parameters most recently sent by the requester (round 6) */
    @Volatile private var peerVp: MmVcVp? = null
    /** Weak device: this device's voiceprint gate parameters (provided by MainViewModel; null if off / not enrolled) */
    @Volatile var vcVoiceprint: (() -> MmVcVp?)? = null
    /** Weak device: end-to-end timestamps (round 6) */
    private val vcTiming = MmVcTiming()
    /** Strong device: end the node and release the lock and model if the peer sends no raw voice for this long */
    const val NODE_IDLE_MS = 60_000L
    @Volatile private var vcNode: VcNode? = null

    fun vcNodeOn() = prefs()?.getBoolean("link_vc_node", false) ?: false
    /** alpha.25: "Ask the other side to change my voice" (advanced, default on): when Receive is on here, connecting to a device with "Change voice for others" on automatically asks it to change the voice on our behalf */
    fun vcAutoOn() = prefs()?.getBoolean("link_vc_auto", true) ?: true
    fun setVcAuto(on: Boolean) {
        prefs()?.edit()?.putBoolean("link_vc_auto", on)?.apply()
        upd { it.copy(vcAuto = on) }
        L.i("Link: ask the other side to change my voice ${if (on) "on" else "off"}")
    }
    /** Whether the current send connection is requesting remote voice change (maintained by the send thread; used by txIntent) */
    @Volatile private var vcReqNow = false
    /** The peer withdrew "Change voice for others" on this session (busy / failed / turned off): no more requests in this session, to avoid switching back and forth */
    @Volatile private var vcReqBlocked: MmSession? = null
    /** Capability bits the send target advertises in mDNS (matched by device ID prefix; not found = 0) */
    private fun targetCaps(t: TxTarget): Int = _state.value.devices.firstOrNull { it.proto == PROTO_MM && it.id.isNotEmpty() && t.id.isNotEmpty() && t.id.startsWith(it.id) }?.caps?.takeIf { it >= 0 }
        ?: _state.value.devices.firstOrNull { it.proto == PROTO_MM && it.host == t.host && it.port == t.port }?.caps?.takeIf { it >= 0 } ?: 0
    private fun nodeIntent(s: MmSession) = MmLink.CAP_RECV or MmLink.CAP_VC_NODE or (if (s.peerCaps?.vcReq == true) MmLink.CAP_SEND else 0)

    // ================================================================= Link switches (alpha.25: restores the alpha.17 "Send" and "Receive" cards and removes round7's pick-one-of-four mode layer)

    /** Mode numbers of alpha.19–24, used only to migrate old settings and write back (so a downgrade to an older version has a sensible mode) */
    private const val MODE_SEND = 0
    private const val MODE_RECV = 1
    private const val MODE_VC_REQ = 2
    private const val MODE_VC_NODE = 3
    private const val LAYOUT = 25

    /**
     * Migrate old settings once (prefs link_layout < 25):
     *  - alpha.19–24 (with link_mode): send voice-changed → Send; receive-inject → Receive; ask the peer for remote voice change → Send + Receive (remote voice change becomes an automatic request); change voice for others → only "Change voice for others" on, Receive off;
     *  - alpha.18 and earlier (no link_mode): keep link_rx_want / link_vc_node, and the old "ask the peer for remote voice change" switch → Receive is also on.
     */
    private fun migrateLayout() {
        val sp = prefs() ?: return
        if (sp.getInt("link_layout", 0) >= LAYOUT) return
        var tx = true; var rx = sp.getBoolean("link_rx_want", false); var node = sp.getBoolean("link_vc_node", false)
        val from: String
        if (sp.contains("link_mode")) {
            val m = sp.getInt("link_mode", MODE_SEND).coerceIn(0, 3)
            from = listOf("发送变声", "接收注入", "请对方代为变声", "为对方变声")[m]
            when (m) {
                MODE_SEND -> { tx = true; rx = false; node = false }
                MODE_RECV -> { tx = false; rx = true; node = false }
                MODE_VC_REQ -> { tx = true; rx = true; node = false }
                else -> { tx = false; rx = false; node = true }
            }
        } else {
            from = "旧开关（rx=$rx node=$node req=${sp.getBoolean("link_vc_req", false)}）"
            if (sp.getBoolean("link_vc_req", false)) rx = true
        }
        sp.edit().putBoolean("link_tx_want", tx).putBoolean("link_rx_want", rx).putBoolean("link_vc_node", node).putInt("link_layout", LAYOUT).apply()
        L.i("Link: settings migration $from → send ${if (tx) "on" else "off"} · receive ${if (rx) "on" else "off"} · change voice for others ${if (node) "on" else "off"}")
        writeLegacy()
    }

    /** Write back the link_mode / link_vc_req / link_vc_node understood by alpha.19–24, so a downgrade to an older version has a sensible mode (the new version no longer reads link_mode itself) */
    private fun writeLegacy() {
        val sp = prefs() ?: return
        val rx = sp.getBoolean("link_rx_want", false); val node = sp.getBoolean("link_vc_node", false); val tx = sp.getBoolean("link_tx_want", true)
        val m = when { node && !rx -> MODE_VC_NODE; rx -> MODE_RECV; else -> MODE_SEND }
        if (sp.getInt("link_mode", -1) != m || sp.getBoolean("link_vc_req", true)) sp.edit().putInt("link_mode", m).putBoolean("link_vc_req", false).apply()
        if (tx && rx) { /* Older versions have no "send and receive at once": write back as receive-inject (older versions only receive once opened) */ }
    }

    /** The "Receive" switch (UI): on = open the listener and inject / play received audio; off = stop injecting (the listener keeps running while "Change voice for others" is on) */
    fun setReceive(on: Boolean) {
        if (on) { startReceive(user = true); return }
        setRxWanted(false); rxRetryGen++; usbGen++
        if (!rxRun) { if (rxViaTx) stopReceive(user = false) else upd { it.copy(rxStatus = "") }; return }   // The port-in-use hint is cleared together when the switch is turned off
        if (vcNodeOn()) {
            stopInject(tr("接收已关闭")); stopPlayback()
            upd { it.copy(rxInjecting = false, rxPlayback = false, rxStatus = "") }
            L.i("Link: receive off ('Change voice for others' is on, the listener keeps running, it just no longer injects received audio)")
            reAdvertise(); syncTxIntent()
        } else stopReceive(user = true)
    }

    /** Device list of the Send page: devices that can receive or can "Change voice for others" (mDNS capability bits; older / PC versions that do not advertise are all listed) */
    fun deviceFits(d: LinkDevice): Boolean = d.caps < 0 || d.caps and (MmLink.CAP_RECV or MmLink.CAP_VC_NODE) != 0

    /** The "Change voice for others" switch changed while Receive is on: re-advertise via mDNS so senders see the latest capability bits */
    private fun reAdvertise() {
        val c = app ?: return
        if (!rxRun || rxProto != PROTO_MM) return
        unregisterNsd(); registerNsd(c)
    }

    /** Strong device: the "Change voice for others" switch. When on, a device connected to this device's Receive that requests remote voice change gets inference with this device's current voice and the result sent back */
    fun setVcNode(on: Boolean) {
        prefs()?.edit()?.putBoolean("link_vc_node", on)?.apply()
        writeLegacy()
        upd { it.copy(vcNode = on, vcNodeLine = if (on) it.vcNodeLine else "", vcServing = if (on) it.vcServing else "") }
        L.i("Link: change voice for others ${if (on) "on" else "off"}${if (on && MicInjector.liveOn) " (voice changing is also running here: the two inference streams will compete for compute)" else ""}")
        // alpha.25: "Change voice for others" moved to the advanced section and made independent of "Receive": turning it on only opens the listener (it does not inject other people's voice)
        if (on && !rxRun) { startReceive(user = false); return }
        val s = (server as? MmRx)?.c
        if (on) { if (s != null && !s.closed) { s.updateIntent(nodeIntent(s)); if (s.peerCaps?.vcReq == true) startVcNode(s) } }
        else {
            stopVcNode(tr("已关闭为对方变声")); if (s != null && !s.closed) s.updateIntent(MmLink.CAP_RECV)
            if (!rxWanted() && rxRun) { stopReceive(user = false); return }
        }
        reAdvertise()
    }

    private fun onRxCaps(s: MmSession, c: MmCaps) {
        if (!vcNodeOn()) { if (c.vcReq) L.i("Link: '${s.peerName}' requested remote voice change, but 'Change voice for others' is off here"); return }
        s.updateIntent(nodeIntent(s))
        if (c.vcReq) startVcNode(s) else if (vcNode?.ses === s) stopVcNode(tr("对方取消了代为变声"))
    }

    private fun startVcNode(s: MmSession) {
        if (vcNode?.ses === s) return
        stopVcNode(tr("换了请求方"))
        val (cpu, temp, th) = sysLoad()
        // alpha.25: no longer refuses when this device is also voice changing (the user decided "warn, do not forbid"): two inference streams running at once compete for compute, and the advanced section of the UI shows a hint
        if (MicInjector.liveOn && !linkRxActive) L.w("Link: change voice for others: live voice changing is also running here: two inference streams at once may stutter (warning only, not refusing)")
        val eng = runCatching { vcEngineFactory?.invoke() }.getOrNull()
        if (eng == null) {
            s.sendVc(MmVcStat(MmVcStat.FAILED, cpu, temp, 0, 0, "", th))
            upd { it.copy(vcServing = s.peerName, vcNodeLine = tr("本机还没有可用的音色：先在变声页下载或导入")) }
            s.updateIntent(MmLink.CAP_RECV)
            L.w("Link: change voice for others failed: no voice available")
            return
        }
        val n = VcNode(s, eng); vcNode = n
        n.timing.reset()
        holdNode(true, s.peerName)
        Thread({ vcNodeLoop(n) }, "link-vc-node").apply { start() }
    }

    private fun stopVcNode(why: String) {
        val n = vcNode ?: return
        vcNode = null; n.run = false
        holdNode(false, "")
        runCatching { n.ses.sendVc(MmVcStat(MmVcStat.OFF, 0, -1000, 0, 0, n.eng.voice)) }
        upd { it.copy(vcServing = "", vcNodeLine = why) }
        L.i("Link: change voice for others ended ($why), received raw voice ${n.inFrames * 10 / 1000}s in total, sent back ${n.outFrames * 10 / 1000}s")
    }

    private fun vcNodeLoop(n: VcNode) {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val peer = n.ses.peerName
        L.i("Link: change voice for others started: '$peer', voice ${n.eng.voice}")
        upd { it.copy(vcServing = peer, vcNodeLine = tr("正在加载模型…")) }
        Thread({
            var lastLog = 0L
            while (n.run && !n.ses.closed) {
                val (cpu, temp, th) = sysLoad()
                val st = MmVcStat(n.state, cpu, temp, n.eng.lagMs, n.out.sizeMs(), n.eng.voice, th)
                n.ses.sendVc(st)
                if (n.state == MmVcStat.RUNNING) upd { it.copy(vcNodeLine = tr("推理 {0} ms · 回传缓冲 {1} ms · CPU {2}% · {3}", st.inferMs, st.bufMs, cpu, tempText(temp, th))) }
                val now = System.currentTimeMillis()
                if (n.state == MmVcStat.RUNNING && now - n.lastInMs > NODE_IDLE_MS) {
                    L.i("Link: change voice for others idle timeout ('$peer' sent no raw voice for ${NODE_IDLE_MS / 1000}s), ending and releasing wake lock / model")
                    stopVcNode(tr("空闲超时：对方 {0} 秒没有发来声音", NODE_IDLE_MS / 1000)); break
                }
                if (now - lastLog >= 10_000) {
                    lastLog = now
                    L.i("Link: change voice for others → '$peer' state=${n.state} voice ${n.eng.voice} block ${n.eng.blockMs}ms inference latency ${st.inferMs}ms return buffer ${st.bufMs}ms (target ${n.out.targetMs}, underruns ${n.out.underruns} trimmed ${n.out.trimmedMs}ms inserted ${n.out.insertedMs}ms)" +
                        " received ${n.inFrames} frames sent ${n.outFrames} frames RTT ${n.ses.rttMs}ms CPU ${cpu}% ${tempText(temp, th)}")
                }
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
            }
        }, "link-vc-stat").apply { isDaemon = true; start() }
        try {
            n.eng.onBlock = { a, b, t0, t1, g, w -> n.timing.onBlock(a, b, t0, t1, g, w) }
            applyNodeCfg(n)
            n.eng.start({ stage -> upd { it.copy(vcNodeLine = stage) } }) { pcm -> n.out.write(pcm); n.written += pcm.size }
            n.out.targetMs = n.eng.blockMs + 80
            n.lastInMs = System.currentTimeMillis()
            n.state = MmVcStat.RUNNING
            L.i("Link: change voice for others model ready (${(System.currentTimeMillis() - n.t0) / 1000.0}s), block ${n.eng.blockMs}ms, return buffer target ${n.out.targetMs}ms")
            val f = ShortArray(MmLink.FRAME)
            var next = System.nanoTime()
            while (n.run && !n.ses.closed) {
                n.out.read(f, f.size)
                n.ses.sendPcm(f); n.outFrames++
                for (mk in n.timing.onSent(n.written - n.out.size(), n.ses.txPos)) n.ses.sendVcMark(mk)
                next += 10_000_000L
                val w = next - System.nanoTime()
                if (w > 0) Thread.sleep(w / 1_000_000, (w % 1_000_000).toInt()) else if (w < -200_000_000L) next = System.nanoTime()
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            n.state = MmVcStat.FAILED
            val (cpu, temp, th) = sysLoad()
            runCatching { n.ses.sendVc(MmVcStat(MmVcStat.FAILED, cpu, temp, 0, 0, n.eng.voice, th)) }
            upd { it.copy(vcNodeLine = tr("推理启动失败：{0}", t.message ?: t.javaClass.simpleName)) }
            runCatching { if (!n.ses.closed) n.ses.updateIntent(MmLink.CAP_RECV) }
            L.e("Link: change voice for others inference failed", t)
        } finally {
            runCatching { n.eng.stop() }
            if (vcNode === n) { vcNode = null; upd { it.copy(vcServing = "") } }
        }
    }

    /** Weak device: refresh the peer node status every second and write one latency statistics line every 10 s */
    private var vcLastUi = 0L
    private var vcLastLog = 0L
    private fun vcStatTick(s: MmSession?, now0: Long) {
        if (s == null || now0 - vcLastUi < 1000) return
        vcLastUi = now0
        val v = s.peerVc?.takeIf { now0 - s.peerVcMs < 6000 }
        val line = when {
            v == null -> if (s.peerCaps?.vcNode == true) tr("对方已开「为对方变声」，等待状态…") else ""
            v.state == MmVcStat.LOADING -> tr("对方正在加载音色…")
            v.state == MmVcStat.BUSY -> tr("对方正在自己变声，暂时不能代为变声")
            v.state == MmVcStat.FAILED -> tr("对方推理启动失败（没有音色或模型出错）")
            v.state == MmVcStat.OFF -> tr("对方已停止代为变声")
            else -> tr("{0} · 推理 {1} ms · 对方 CPU {2}% · {3}", v.voice.ifEmpty { "?" }, v.inferMs, v.cpuPct, tempText(v.tempDeci, v.thermal))
        }
        if (line != _state.value.vcPeer) upd { it.copy(vcPeer = line) }
        if (now0 - vcLastLog >= 10_000 && v != null) {
            vcLastLog = now0
            val rtt = s.rttMs.coerceAtLeast(0)
            val rxBuf = _state.value.rxBufMs
            // End-to-end estimate: local capture 10 + uplink RTT/2 + peer inference latency (including block length) + peer return buffer + downlink RTT/2 + local receive / injection buffer
            val e2e = 10 + rtt + v.inferMs + v.bufMs + rxBuf
            L.i("Link: remote voice change latency estimated end-to-end ${e2e}ms = capture 10 + RTT $rtt + peer inference ${v.inferMs} + peer return buffer ${v.bufMs} + local receive buffer $rxBuf; " +
                "peer state=${v.state} voice ${v.voice} CPU ${v.cpuPct}% ${tempText(v.tempDeci, v.thermal)}; sent ${s.txPackets} frames received ${s.rxPackets} frames lost ${s.rxLost}")
            // Round 6: measured with timestamps (requester sends → requester receives the return; excluding the 10 ms local capture and the receive / injection buffer)
            L.i("Link: remote voice change measured ${vcTiming.summary()}; to the target app ≈ measured + capture 10 + local receive buffer $rxBuf; monitor ${LinkMonitor.label()} ${LinkMonitor.latencyMs}ms")
        }
    }

    // ================================================================= Round 6: encryption state, end-to-end, monitor, node gate and keep-alive

    /** No encryption inside tunnels (prefs link_plain, default off) */
    fun plainOn() = prefs()?.getBoolean("link_plain", false) ?: false
    fun setPlain(on: Boolean) {
        prefs()?.edit()?.putBoolean("link_plain", on)?.apply()
        upd { it.copy(plainOn = on) }
        L.i("Link: no encryption inside tunnels ${if (on) "on (only for connections through a VPN / tailnet tunnel, plaintext only when both sides have it on)" else "off"} (takes effect on the next connection)")
    }
    /** Monitor mode (prefs link_mon; when never set it follows the "Live Monitor" switch: on → auto, off → off) */
    fun monMode(): Int = prefs()?.let { p -> if (p.contains("link_mon")) p.getInt("link_mon", 0).coerceIn(0, 2) else if (p.getBoolean("monitor", false)) LinkMonitor.MODE_AUTO else LinkMonitor.MODE_OFF } ?: 0
    /** Monitor volume step (prefs link_mon_gain: 0=unchanged 1=+6 dB 2=+12 dB 3=+18 dB) */
    fun monGain(): Int = prefs()?.getInt("link_mon_gain", 0)?.coerceIn(0, 3) ?: 0
    fun setMonGain(g: Int) {
        prefs()?.edit()?.putInt("link_mon_gain", g)?.apply()
        LinkMonitor.gainDb = g * 6
        upd { it.copy(monGain = g) }
        L.i("Link: monitor volume → ${if (g == 0) "unchanged" else "+${g * 6} dB (soft limiter)"}")
    }
    fun setMonMode(m: Int) {
        prefs()?.edit()?.putInt("link_mon", m)?.apply()
        LinkMonitor.mode = m; if (m == LinkMonitor.MODE_OFF) LinkMonitor.stop()
        upd { it.copy(monMode = m) }
        L.i("Link: monitor → ${when (m) { 1 -> "auto (remote return first, local raw voice when there is none)"; 2 -> "remote return only"; else -> "off" }}")
        syncTxIntent()
    }
    fun setOverlay(on: Boolean) { prefs()?.edit()?.putBoolean("link_overlay", on)?.apply(); upd { it.copy(overlay = on) } }
    fun setVcNodeCfg(dn: Int = _state.value.vcNodeDn, gate: Boolean = _state.value.vcNodeGate, vp: Boolean = _state.value.vcNodeVp) {
        prefs()?.edit()?.putInt("link_vc_dn", dn)?.putBoolean("link_vc_gate", gate)?.putBoolean("link_vc_vp", vp)?.apply()
        upd { it.copy(vcNodeDn = dn, vcNodeGate = gate, vcNodeVp = vp) }
        vcNode?.let { applyNodeCfg(it) }
    }
    /** This device's input noise reduction setting (provided by MainViewModel, used by "follow this device") */
    @Volatile var localDenoise: (() -> Boolean)? = null

    private fun applyNodeCfg(n: VcNode) {
        val st = _state.value
        val dn = when (st.vcNodeDn) { 1 -> true; 2 -> false; else -> localDenoise?.invoke() ?: false }
        val vp = peerVp?.takeIf { st.vcNodeVp && it.on && it.emb.isNotEmpty() }
        val line = runCatching { n.eng.configure(dn, st.vcNodeGate, vp) }.getOrElse { "配置失败：${it.message}" }
        n.cfgLine = line
        L.i("Link: change voice for others pre-inference processing: $line")
    }

    /** Encryption state description */
    fun cryptoText(s: MmSession): String = if (s.plain) tr("未加密（{0} 隧道内）", s.tunnel) else tr("已加密")

    /** Send side, every second: encryption state, end-to-end, monitor */
    private fun txUiTick(m: MmSession?, now: Long) {
        if (m == null) return
        val vc = vcReqNow && m.peerCaps?.vcNode == true
        val (e2e, src) = when {
            vc -> vcTiming.currentMs(now).let { if (it >= 0) (it + 10 + _state.value.rxBufMs) to tr("代为变声实测") else -1 to "" }
            m.monLatencyMs >= 0 && now - m.lastAudioMs < 3000 -> m.monLatencyMs / 2 + 10 to tr("监听流往返 / 2")
            else -> (m.peerStats?.latencyMs ?: -1).let { if (it >= 0) (it + 10) to tr("对方估计") else -1 to "" }
        }
        val seg = if (vc) vcTiming.window().filter { now - it.atMs < 3000 }.let { w -> if (w.isEmpty()) "" else
            tr("上行 {0} · 凑块 {1} · 推理 {2} · 回传缓冲 {3} · 下行 {4} ms", mmPct(w.map { it.up }, .5), mmPct(w.map { it.wait }, .5), mmPct(w.map { it.infer }, .5), mmPct(w.map { it.outBuf }, .5), mmPct(w.map { it.down }, .5)) } else ""
        val hint = if (m.tunnel.isNotEmpty() && !m.plain && !plainOn()) tr("这条连接经 {0} 隧道：可在「高级」打开「隧道内不加密」，省去音频加解密", m.tunnel)
            else if (plainOn() && m.tunnel.isEmpty()) tr("这条连接不经 VPN 隧道（局域网 / 公网直连），已保持加密") else ""
        upd { it.copy(txCrypto = cryptoText(m), e2eMs = e2e, e2eSrc = src, vcSegLine = seg, monSrc = if (LinkMonitor.src != LinkMonitor.SRC_NONE) LinkMonitor.label() else "",
            monMs = LinkMonitor.latencyMs, jitterMs = m.jitterMs, tunnelHint = hint) }
    }

    @Volatile private var nodeWake: android.os.PowerManager.WakeLock? = null
    @Volatile private var nodeWifi: WifiManager.WifiLock? = null
    /**
     * Strong-device keep-alive (round 6): while acting as a node it additionally holds a CPU wake lock + Wi-Fi high-performance lock (inference and return must not be interrupted by sleep) and refreshes the foreground service notification
     * "Changing voice for X"; released immediately when the node ends (disconnect, idle timeout, switch turned off).
     */
    private fun holdNode(on: Boolean, peer: String) {
        val c = app ?: return
        if (on) {
            runCatching {
                if (nodeWake == null) nodeWake = (c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MicMask:vcnode").apply { setReferenceCounted(false); acquire(4 * 3600_000L) }
                if (nodeWifi == null) nodeWifi = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                    .createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MicMask:vcnode").apply { setReferenceCounted(false); acquire() }
                L.i("Link: change voice for others keep-alive: holding wake lock + Wi-Fi lock (changing voice for '$peer')")
            }.onFailure { L.w("Link: change voice for others keep-alive lock failed: ${it.message}") }
        } else {
            nodeWake?.let { w -> runCatching { if (w.isHeld) w.release() } }; nodeWake = null
            nodeWifi?.let { w -> runCatching { if (w.isHeld) w.release() } }; nodeWifi = null
            L.i("Link: change voice for others keep-alive lock released")
        }
        LinkService.start(c)   // Refresh the notification (changing voice for X / back to normal)
    }

    private fun tempText(tempDeci: Int, thermal: Int): String =
        (if (tempDeci > -1000) tr("电池 {0}°C", "%.1f".format(tempDeci / 10f)) else tr("温度未知")) +
            (if (thermal >= 0) " · " + when (thermal) { 0 -> tr("温控正常"); 1 -> tr("轻微发热"); 2 -> tr("温控中等"); 3 -> tr("温控严重"); else -> tr("温控紧急") } else "")

    private var cpuT0 = 0L; private var wallT0 = 0L; private var cpuLast = 0
    /** This device's load: App process CPU usage (one core = 100%), battery temperature ×10, system thermal status (API 29+, otherwise −1) */
    @Synchronized fun sysLoad(): Triple<Int, Int, Int> {
        val c = app ?: return Triple(0, -1000, -1)
        val cpu = android.os.Process.getElapsedCpuTime(); val wall = android.os.SystemClock.elapsedRealtime()
        if (wallT0 > 0 && wall - wallT0 >= 500) { cpuLast = ((cpu - cpuT0) * 100 / (wall - wallT0)).toInt(); cpuT0 = cpu; wallT0 = wall }
        else if (wallT0 == 0L) { cpuT0 = cpu; wallT0 = wall }
        val temp = runCatching { c.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) }.getOrNull()
            ?.takeIf { it != Int.MIN_VALUE } ?: -1000
        val th = if (Build.VERSION.SDK_INT >= 29) runCatching { (c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus }.getOrDefault(-1) else -1
        return Triple(cpuLast, temp, th)
    }
    /** Strong-device UI: one line of this device's load */
    fun loadText(): String { val (cpu, t, th) = sysLoad(); return tr("本机 CPU {0}% · {1}", cpu, tempText(t, th)) }

    /** Stop everything (App exit, notification "Stop") */
    fun stopAll() { stopSend(); stopReceive(); stopDiscovery() }

    /** Find a 6-digit pairing code in clipboard text (the forms "123 456" and "123-456" are allowed); returns empty if none is found */
    fun findCode(text: CharSequence?): String {
        if (text.isNullOrEmpty() || text.length > 200) return ""
        return Regex("(?<!\\d)(\\d{3})[ -]?(\\d{3})(?!\\d)").find(text)?.let { it.groupValues[1] + it.groupValues[2] } ?: ""
    }
}
