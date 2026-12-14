package com.roomsweep.app.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/** The phone's own IPv4 network, as reported by Android. */
data class Subnet(val selfIp: String, val prefix: Int, val gateway: String?)

data class LanResult(
    val devices: List<LanDevice>,
    val hostsScanned: Int,
    val notes: List<String>,
    /** Nothing but the router (or nothing at all) answered: guests are probably isolated. */
    val looksIsolated: Boolean,
)

class LanScanConfig(
    val ports: Map<Int, String> = HostScoring.PORTS,
    /** Logical port -> port actually dialled. Only tests change this. */
    val dialPort: (Int) -> Int = { it },
    val connectTimeoutMs: Int = 500,
    val readTimeoutMs: Int = 1500,
    val maxHosts: Int = 1024,
    val parallelHosts: Int = 32,
    val discoveryWaitMs: Long = 2500,
    val ssdpTarget: InetSocketAddress = InetSocketAddress(Ssdp.GROUP, Ssdp.PORT),
    val onvifTarget: InetSocketAddress = InetSocketAddress(Onvif.GROUP, Onvif.PORT),
    val mdnsTarget: InetSocketAddress = InetSocketAddress(Mdns.GROUP, Mdns.PORT),
    val xmTarget: InetSocketAddress = InetSocketAddress("255.255.255.255", VendorDiscoveryProto.XM_PORT),
    val dahuaTarget: InetSocketAddress = InetSocketAddress("255.255.255.255", VendorDiscoveryProto.DAHUA_PORT),
    /** Bind the vendor-discovery sockets to the protocol port (replies are often broadcast there). */
    val bindVendorPorts: Boolean = true,
    val sweep: Boolean = true,
)

/**
 * Finds camera-like devices on the local network without root and without the ARP table
 * (which Android 10+ hides from apps):
 *  1. listens for devices that announce themselves: SSDP/UPnP, ONVIF WS-Discovery, mDNS,
 *     plus the Xiongmai and Dahua broadcast search protocols;
 *  2. sweeps the subnet with TCP connects to camera ports (a refused connection also proves a host);
 *  3. talks RTSP/HTTP to anything open and scores the evidence ([HostScoring]).
 * Everything stays on the local network.
 */
class LanScanner(private val config: LanScanConfig = LanScanConfig()) {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(256)

    private enum class PortState { OPEN, REFUSED, SILENT }

    suspend fun scan(
        subnet: Subnet,
        onPhase: (String) -> Unit = {},
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onDevice: (LanDevice) -> Unit = {},
    ): LanResult = withContext(io) {
        val hosts = ConcurrentHashMap<String, HostEvidence>()
        fun host(ip: String) = hosts.getOrPut(ip) { HostEvidence(ip) }
        val self = subnet.selfIp

        // ---- 1. Discovery (all protocols at once, ~2.5 s)
        onPhase("Listening for cameras announcing themselves (ONVIF, UPnP, mDNS)…")
        coroutineScope {
            val ssdp = async { discoverSsdp(self) }
            val onvif = async { discoverOnvif(self) }
            val mdns = async { discoverMdns(self) }
            val xm = async { discoverVendor(self, config.xmTarget, VendorDiscoveryProto.xmSearchRequest()) { b, n -> VendorDiscoveryProto.parseXm(b, n) } }
            val dh = async { discoverVendor(self, config.dahuaTarget, VendorDiscoveryProto.dahuaSearchRequest()) { b, n -> VendorDiscoveryProto.parseDahua(b, n) } }
            ssdp.await().forEach { (ip, r) -> host(ip).ssdp += r }
            onvif.await().forEach { (ip, m) -> val h = host(ip); if (h.onvif?.isVideoDevice != true) h.onvif = m }
            mdns.await().forEach { (ip, s) -> host(ip).mdns += s }
            (xm.await() + dh.await()).forEach { (ip, v) -> host(ip).vendorDiscovery += v }
        }

        // UPnP descriptions (real name / maker / model, sometimes the MAC address).
        coroutineScope {
            hosts.values.filter { it.ssdp.isNotEmpty() }.map { h ->
                async {
                    val loc = h.ssdp.firstNotNullOfOrNull { it.location } ?: return@async
                    h.upnp = fetchUpnp(loc)
                }
            }.awaitAll()
        }

        // ---- 2. TCP sweep
        val subnetHosts = if (config.sweep) hostsFor(subnet.selfIp, subnet.prefix, config.maxHosts) else emptyList()
        val extra = hosts.keys.filter { it != self && it !in subnetHosts && TextProto.isPrivateIpv4(it) }
        val targets = (subnetHosts + extra).distinct().filter { it != self }
        onPhase("Probing ${targets.size} addresses for camera services…")
        val done = AtomicInteger(0)
        val gate = Semaphore(config.parallelHosts)
        coroutineScope {
            targets.map { ip ->
                async {
                    gate.withPermit {
                        val h = host(ip)
                        probeHost(h)
                        onProgress(done.incrementAndGet(), targets.size)
                        if (h.alive && !h.refusedOnly) onDevice(HostScoring.score(h, subnet.gateway))
                    }
                }
            }.awaitAll()
        }

        // ---- 3. Sanity checks and verdict
        val notes = mutableListOf<String>()
        val alive = hosts.values.filter { it.ip != self && it.alive }
        val refusedOnly = alive.count { it.refusedOnly }
        val proxyArp = refusedOnly >= 20 && refusedOnly > subnetHosts.size / 2
        if (proxyArp) {
            notes += "The network answers for every address (common with guest isolation), so silent devices can't be told apart from empty addresses."
        }
        val kept = alive.filter { !(proxyArp && it.refusedOnly && it.ip != subnet.gateway) }
        val devices = kept.map { HostScoring.score(it, subnet.gateway) }
            .sortedWith(compareBy<LanDevice>({ it.level.ordinal }, { ipKey(it.ip) }))
        val looksIsolated = devices.none { !it.isGateway }
        if (looksIsolated) {
            notes += "Only the router is visible. This network most likely isolates guests from each other, so a camera on it would be invisible to any phone app — rely on the Wi-Fi-network and physical checks."
        }
        LanResult(devices, targets.size, notes, looksIsolated)
    }

    // ---------------------------------------------------------------- per-host probing

    private suspend fun probeHost(h: HostEvidence) = coroutineScope {
        val states = config.ports.keys.map { port -> async { port to probePort(h.ip, port) } }.awaitAll()
        for ((port, st) in states) {
            if (st == PortState.OPEN) h.openPorts += port
            if (st == PortState.REFUSED) h.refused = true
        }
        val follow = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
        for (port in listOf(554, 8554)) {
            if (port !in h.openPorts) continue
            follow += async {
                val resp = exchange(h.ip, port, TextProto.rtspOptions(h.ip, port))
                if (TextProto.isRtsp(resp) && h.rtsp == null) h.rtsp = resp
            }
        }
        for (port in HostScoring.HTTP_PORTS) {
            if (port !in h.openPorts) continue
            follow += async {
                val resp = exchange(h.ip, port, TextProto.httpGet(h.ip, port))
                if (TextProto.isHttp(resp)) synchronized(h.http) { h.http[port] = resp!! }
            }
        }
        follow.awaitAll()
    }

    private fun probePort(ip: String, port: Int): PortState = try {
        Socket().use { it.connect(InetSocketAddress(ip, config.dialPort(port)), config.connectTimeoutMs) }
        PortState.OPEN
    } catch (e: ConnectException) {
        // Android: "...ECONNREFUSED (Connection refused)"; JVM: "Connection refused".
        val msg = e.message.orEmpty()
        if (msg.contains("ECONNREFUSED") || msg.contains("refused", ignoreCase = true)) PortState.REFUSED else PortState.SILENT
    } catch (e: NoRouteToHostException) {
        PortState.SILENT
    } catch (e: Exception) {
        PortState.SILENT
    }

    /** Sends [request] and returns up to [maxBytes] of the reply as text, or null. */
    private fun exchange(ip: String, port: Int, request: String, maxBytes: Int = 8192): String? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, config.dialPort(port)), config.connectTimeoutMs * 2)
            s.soTimeout = config.readTimeoutMs
            s.getOutputStream().apply { write(request.toByteArray(Charsets.ISO_8859_1)); flush() }
            val input = s.getInputStream()
            val buf = ByteArray(maxBytes)
            var total = 0
            while (total < maxBytes) {
                val n = try { input.read(buf, total, maxBytes - total) } catch (e: SocketTimeoutException) { -1 }
                if (n <= 0) break
                total += n
                // RTSP replies have no body worth waiting for.
                if (request.startsWith("OPTIONS") && String(buf, 0, total, Charsets.ISO_8859_1).contains("\r\n\r\n")) break
            }
            if (total == 0) null else String(buf, 0, total, Charsets.ISO_8859_1)
        }
    } catch (e: Exception) {
        null
    }

    private fun fetchUpnp(location: String): UpnpDescription? = try {
        val uri = URI(location.trim())
        val hostName = uri.host
        if (uri.scheme != "http" || hostName == null || !TextProto.isPrivateIpv4(hostName)) {
            null
        } else {
            val port = if (uri.port > 0) uri.port else 80
            val path = (uri.rawPath ?: "/").ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
            exchange(hostName, port, TextProto.httpGet(hostName, port, path), maxBytes = 16384)
                ?.substringAfter("\r\n\r\n", "")
                ?.let { Ssdp.parseDescription(it) }
        }
    } catch (e: Exception) {
        null
    }

    // ---------------------------------------------------------------- UDP discovery

    private suspend fun udpCollect(
        target: InetSocketAddress,
        payloads: List<ByteArray>,
        selfIp: String,
        bindPort: Int = 0,
    ): List<Pair<String, ByteArray>> {
        val out = mutableListOf<Pair<String, ByteArray>>()
        val sock = openUdp(bindPort) ?: return out
        try {
            sock.broadcast = true
            sock.soTimeout = 200
            for (p in payloads) {
                repeat(2) { runCatching { sock.send(DatagramPacket(p, p.size, target)) } }
            }
            val end = System.currentTimeMillis() + config.discoveryWaitMs
            val buf = ByteArray(9000)
            while (System.currentTimeMillis() < end) {
                coroutineContext.ensureActive()
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (e: SocketTimeoutException) {
                    continue
                }
                val ip = pkt.address?.hostAddress ?: continue
                if (ip == selfIp) continue // our own broadcast echoed back
                out += ip to buf.copyOfRange(0, pkt.length)
            }
        } catch (e: Exception) {
            // Network went away or multicast is blocked; return what we have.
        } finally {
            sock.close()
        }
        return out
    }

    private fun openUdp(port: Int): DatagramSocket? {
        if (port != 0) {
            try {
                return DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(port)) }
            } catch (e: Exception) {
                // Port busy: fall back to an ephemeral port (unicast replies still arrive).
            }
        }
        return try { DatagramSocket() } catch (e: Exception) { null }
    }

    private suspend fun discoverSsdp(self: String): List<Pair<String, SsdpReply>> =
        udpCollect(config.ssdpTarget, listOf(Ssdp.mSearch()), self).mapNotNull { (ip, b) ->
            Ssdp.parseReply(String(b, Charsets.ISO_8859_1))?.let { ip to it }
        }

    private suspend fun discoverOnvif(self: String): List<Pair<String, OnvifMatch>> =
        udpCollect(config.onvifTarget, listOf(Onvif.probe(), Onvif.probe(types = null)), self).mapNotNull { (ip, b) ->
            Onvif.parse(String(b, Charsets.UTF_8))?.let { ip to it }
        }

    private suspend fun discoverMdns(self: String): List<Pair<String, MdnsService>> =
        udpCollect(config.mdnsTarget, listOf(Mdns.query(Mdns.TYPES.keys)), self).flatMap { (ip, b) ->
            Mdns.services(Mdns.parseRecords(b)).map { ip to it }
        }.distinct()

    private suspend fun discoverVendor(
        self: String,
        target: InetSocketAddress,
        request: ByteArray,
        parse: (ByteArray, Int) -> VendorDiscovery?,
    ): List<Pair<String, VendorDiscovery>> {
        val bind = if (config.bindVendorPorts) target.port else 0
        return udpCollect(target, listOf(request), self, bind)
            .mapNotNull { (ip, b) -> parse(b, b.size)?.let { ip to it } }
            .distinctBy { it.first }
    }

    companion object {
        fun ipToInt(ip: String): Int? {
            val p = ip.split('.').map { it.toIntOrNull() ?: return null }
            if (p.size != 4 || p.any { it !in 0..255 }) return null
            return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
        }

        fun intToIp(i: Int): String = "${(i ushr 24) and 255}.${(i ushr 16) and 255}.${(i ushr 8) and 255}.${i and 255}"

        fun ipKey(ip: String): Long = (ipToInt(ip)?.toLong() ?: 0L) and 0xFFFFFFFFL

        /**
         * Addresses to sweep: the phone's subnet, capped at [maxHosts] (a /22 by default),
         * starting with the phone's own /24 where cameras most often sit.
         */
        fun hostsFor(selfIp: String, prefix: Int, maxHosts: Int = 1024): List<String> {
            val self = ipToInt(selfIp) ?: return emptyList()
            if (prefix !in 1..30) return emptyList()
            var p = prefix
            while (p < 30 && (1L shl (32 - p)) - 2 > maxHosts) p++
            val mask = if (p == 0) 0 else (-1 shl (32 - p))
            val network = self and mask
            val broadcast = network or mask.inv()
            val all = ((network + 1) until broadcast).filter { it != self }
            val own24 = self and (-1 shl 8)
            val (mine, rest) = all.partition { (it and (-1 shl 8)) == own24 }
            return (mine + rest).map(::intToIp)
        }
    }
}
