// Part of MicMask (GPL-3.0, see LICENSE at the repository root). Links tailscale.com (BSD-3-Clause).
package com.taocrypt.micmask.ts

import java.util.concurrent.ConcurrentHashMap

/*
 * The bridge between the plugin node (TsNode) and the Link protocol (com.taocrypt.micmask.link.TsBridge): both ends (phone, PC) share this one adapter layer.
 * The file name stays TsBridge.kt (this used to be the plugin interface, renamed TsNode, see TsNode.kt).
 * Direction: the plugin side depends on the protocol interface (plugins → app/…/link), the protocol source does not depend on the plugin; at compile time the shared sources of app/…/link must be compiled in as well
 * (the PC version and the phone app already have them; the plugin CI's kotlinc smoke test compiles them too).
 */

/**
 * Adapts [node] into the shared protocol's [com.taocrypt.micmask.link.TsBridge] (returns quickly, never throws, callable from any thread):
 *  - [tailnetAddrs]: when the node is online, this machine's tailnet addresses ([ips]), merged into "local addresses" and the QR code;
 *  - [expose]: expose TCP + UDP on the same port to the tailnet (tailnet:port → 127.0.0.1:port), repeated calls expose only once;
 *  - [route]: when the target is a tailnet address ([isTailnet]), use the plugin to dial a local proxy port (TCP required; if UDP fails the audio goes over TCP), cached by host:port;
 *  - [clear]: when disabled, tear down all dials / exposes.
 * UI state (download, login, polling peers) stays in each end's own code and is passed to the adapter through the three providers [running] / [ips] / [peers].
 */
class TsLinkAdapter(
    val node: TsNode,
    private val running: () -> Boolean,
    private val ips: () -> List<String>,
    private val peers: () -> List<TsPeer>,
    private val log: (String) -> Unit = {},
) : com.taocrypt.micmask.link.TsBridge {
    private val routes = ConcurrentHashMap<String, com.taocrypt.micmask.link.TsBridge.Route>()
    private val exposed = ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var cleared = false

    override val enabled: Boolean get() = !cleared && running()
    override fun tailnetAddrs(): List<String> = if (enabled) ips() else emptyList()

    override fun expose(port: Int): Boolean {
        if (cleared) return false
        if (!exposed.add(port)) return true
        return runCatching { node.expose(port, false); node.expose(port, true); true }
            .getOrElse { exposed.remove(port); log("failed to expose port $port: ${it.message}"); false }
    }

    override fun unexpose(port: Int) {
        if (exposed.remove(port)) { runCatching { node.unexpose(port, false) }; runCatching { node.unexpose(port, true) } }
    }

    override fun route(host: String, port: Int): com.taocrypt.micmask.link.TsBridge.Route? {
        if (!enabled || !isTailnet(host, peers())) return null
        val key = "$host:$port"
        routes[key]?.let { return it }
        return runCatching {
            val tcp = node.dial(host, port, false)
            val udp = runCatching { node.dial(host, port, true) }.getOrNull()
            com.taocrypt.micmask.link.TsBridge.Route("127.0.0.1", tcp, if (udp != null) "127.0.0.1" else null, udp ?: 0).also { routes[key] = it }
        }.onFailure { log("cannot set up the local proxy to $host:$port: ${it.message}") }.getOrNull()
    }

    /** Disable: tear down all dial / expose; afterwards this adapter is no longer usable (create a new one when going online again) */
    fun clear() {
        cleared = true
        routes.values.forEach { r -> runCatching { node.undial(r.tcpPort, false) }; if (r.udpHost != null) runCatching { node.undial(r.udpPort, true) } }
        exposed.forEach { runCatching { node.unexpose(it, false) }; runCatching { node.unexpose(it, true) } }
        routes.clear(); exposed.clear()
    }

    /** Exposed ports (for logs / UI) */
    fun exposedPorts(): Set<Int> = exposed.toSet()

    companion object {
        /** tailnet address or name: CGNAT 100.64.0.0/10, Tailscale ULA fd7a:115c:a1e0::/48, *.ts.net, names in [peers] / MagicDNS names */
        fun isTailnet(host: String, peers: List<TsPeer> = emptyList()): Boolean {
            val h = host.trim().removePrefix("[").removeSuffix("]").lowercase()
            val v4 = h.split('.').mapNotNull { it.toIntOrNull() }
            if (v4.size == 4 && h.count { it == '.' } == 3 && v4[0] == 100 && v4[1] in 64..127) return true
            if (h.startsWith("fd7a:115c:a1e0:")) return true
            if (h.endsWith(".ts.net") || h.endsWith(".ts.net.")) return true
            return peers.any { p -> p.name.equals(h, true) || (p.dns.isNotEmpty() && p.dns.trimEnd('.').equals(h.trimEnd('.'), true)) }
        }

        /** tsnet host name: lowercase letters, digits and hyphens, ≤ 63 (shown in the tailnet, MagicDNS name); use [fallback] when all characters are non-ASCII */
        fun hostName(dev: String, fallback: String): String =
            dev.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').take(63).ifEmpty { fallback }

        /** Devices the sender can pick in the tailnet (online ones first): returns (display name, connect address); address prefers IPv4, then the MagicDNS name */
        fun targets(peers: List<TsPeer>): List<Pair<String, String>> =
            peers.sortedWith(compareByDescending<TsPeer> { it.online }.thenBy { it.name })
                .mapNotNull { p -> val a = p.ips.firstOrNull { !it.contains(':') } ?: p.dns.trimEnd('.').ifEmpty { null } ?: p.ips.firstOrNull(); a?.let { p.name.ifEmpty { a } to it } }
    }
}
