package com.roomsweep.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

enum class Risk { HIGH, MEDIUM, LOW }

data class Device(
    val ip: String,
    val label: String,
    val openPorts: List<Pair<Int, String>>,
    val evidence: List<String>,
    val risk: Risk,
    val isGateway: Boolean,
)

data class NetInfo(
    val onWifi: Boolean,
    val ip: String,
    val prefix: Int,
    val gateway: String?,
    val hostsToScan: Int,
)

/**
 * Finds devices on the local network that look like IP cameras.
 *
 * Android 10+ hides the ARP table from apps, so liveness is inferred from TCP: a port that
 * answers or actively refuses means a host is there. Camera-ness is inferred from open
 * video ports, RTSP handshakes, HTTP banners/titles and UPnP (SSDP) device descriptions.
 * Only raw sockets on the local subnet are used; nothing goes to the internet.
 */
class NetworkScanner(private val context: Context) {

    /** Blocking socket work needs more threads than Dispatchers.IO's default 64. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(256)

    companion object {
        val PORTS: Map<Int, String> = linkedMapOf(
            554 to "RTSP video stream",
            8554 to "RTSP video stream (alt)",
            37777 to "Dahua camera/DVR service",
            34567 to "XMEye / Xiongmai camera service",
            8000 to "Hikvision / ONVIF service",
            8899 to "ONVIF (common on cheap cams)",
            1935 to "RTMP live stream",
            6668 to "Tuya smart-device service",
            80 to "Web interface",
            81 to "Web interface (alt)",
            8080 to "Web interface (alt)",
            5000 to "Web / UPnP service",
        )

        /** Strong signals: names/banners of camera brands, firmware and apps. */
        private val STRONG = listOf(
            "camera", "ipcam", "ip cam", "webcam", "netcam", "hikvision", "dahua", "onvif",
            "xiongmai", "xmeye", "uc-httpd", "hipcam", "app-webs", "dnvrs-webs", "reolink",
            "wyze", "v380", "icsee", "camhi", "yoosee", "ezviz", "imou", "tapo", "eufy",
            "arlo", "jooan", "spy", "hidvcam", "anyka", "ingenic", "goke", "networkvideo",
            "dvr", "nvr", "lookcam", "ycc365", "cloudedge",
        )

        /** Weak signals: tiny embedded web servers that cheap cameras love. */
        private val WEAK = listOf("goahead", "boa/", "thttpd", "mini_httpd", "hikvision-webs", "lighttpd/1.4.3")

        private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val XML_TAGS = listOf("friendlyName", "manufacturer", "modelName", "modelDescription")

        fun headerValue(resp: String, name: String): String? =
            Regex("(?im)^" + Regex.escape(name) + ":\\s*(.+?)\\s*$").find(resp)?.groupValues?.get(1)
    }

    private enum class PortState { OPEN, REFUSED, SILENT }

    fun netInfo(): NetInfo? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(net)
        val lp = cm.getLinkProperties(net) ?: return null
        val la = lp.linkAddresses.firstOrNull {
            it.address is Inet4Address && !it.address.isLoopbackAddress
        } ?: return null
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress
        val prefix = maxOf(la.prefixLength, 24) // never sweep more than a /24
        return NetInfo(
            onWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true,
            ip = la.address.hostAddress ?: "?",
            prefix = la.prefixLength,
            gateway = gw,
            hostsToScan = (1 shl (32 - prefix)) - 3,
        )
    }

    suspend fun scan(
        onPhase: (String) -> Unit,
        onProgress: (done: Int, total: Int) -> Unit,
        onDevice: (Device) -> Unit,
    ) = withContext(io) {
        val info = netInfo() ?: throw IllegalStateException("Not connected to a network")
        val self = ipToInt(InetAddress.getByName(info.ip) as Inet4Address)
        val prefix = maxOf(info.prefix, 24)
        val mask = -1 shl (32 - prefix)
        val base = self and mask
        val count = 1 shl (32 - prefix)
        val hosts = (1 until count - 1).map { base + it }.filter { it != self }

        onPhase("Listening for smart devices (UPnP)…")
        val ssdp = discoverSsdp()

        onPhase("Probing ${hosts.size} addresses…")
        val done = AtomicInteger(0)
        val gate = Semaphore(40)
        coroutineScope {
            hosts.map { h ->
                async {
                    gate.withPermit {
                        val ip = intToIp(h)
                        val d = probeHost(ip, ssdp[ip], info.gateway)
                        onProgress(done.incrementAndGet(), hosts.size)
                        if (d != null) onDevice(d)
                    }
                }
            }.awaitAll()
        }
    }

    // ---------------------------------------------------------------- host probe

    private suspend fun probeHost(ip: String, ssdp: List<String>?, gateway: String?): Device? =
        coroutineScope {
            val states = PORTS.keys.map { port -> async { port to probePort(ip, port) } }.awaitAll()
            val open = states.filter { it.second == PortState.OPEN }.map { it.first }
            val alive = open.isNotEmpty() || states.any { it.second == PortState.REFUSED } || ssdp != null
            if (!alive) return@coroutineScope null

            val evidence = mutableListOf<String>()
            var score = 0
            ssdp?.let { evidence += it }

            // RTSP handshake: the clearest sign of a video stream.
            for (port in listOf(554, 8554)) {
                if (port !in open) continue
                val resp = exchange(ip, port, "OPTIONS rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: RoomSweep\r\n\r\n")
                if (resp != null && resp.startsWith("RTSP/")) {
                    score += 5
                    evidence += "Answers video-stream (RTSP) requests on port $port"
                    headerValue(resp, "Server")?.let { evidence += "RTSP server: $it" }
                    break
                } else {
                    score += 2
                }
            }

            // Web panels: banners and page titles.
            for (port in listOf(80, 81, 8080, 8000, 5000)) {
                if (port !in open) continue
                val resp = exchange(
                    ip, port,
                    "GET / HTTP/1.0\r\nHost: $ip\r\nUser-Agent: RoomSweep\r\nConnection: close\r\n\r\n"
                ) ?: continue
                if (!resp.startsWith("HTTP/")) continue
                headerValue(resp, "Server")?.let { evidence += "Web server on $port: ${it.take(80)}" }
                headerValue(resp, "WWW-Authenticate")?.let { evidence += "Login prompt on $port: ${it.take(80)}" }
                TITLE.find(resp)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { evidence += "Web page title on $port: \"${it.take(60)}\"" }
            }

            if (37777 in open || 34567 in open) score += 4
            if (8899 in open || 1935 in open || 6668 in open) score += 2
            if (8000 in open && 80 in open) score += 1

            val text = evidence.joinToString(" ").lowercase()
            val strong = STRONG.filter { text.contains(it) }
            val weak = WEAK.filter { text.contains(it) }
            if (strong.isNotEmpty()) {
                score += 5
                evidence.add(0, "Matches camera signatures: ${strong.joinToString()}")
            } else if (weak.isNotEmpty()) {
                score += 2
                evidence.add(0, "Runs a tiny embedded web server often used by cheap cameras (${weak.joinToString()})")
            }

            val isGateway = ip == gateway
            val risk = when {
                score >= 5 -> Risk.HIGH
                score >= 2 -> Risk.MEDIUM
                else -> Risk.LOW
            }
            val label = when {
                risk == Risk.HIGH -> "Likely camera / video device"
                risk == Risk.MEDIUM -> "Suspicious — inspect this device"
                isGateway -> "Wi-Fi router / gateway"
                open.isEmpty() -> "Device (no camera ports open)"
                else -> "Device with a web interface"
            }
            Device(ip, label, open.map { it to PORTS.getValue(it) }, evidence.distinct(), risk, isGateway)
        }

    private fun probePort(ip: String, port: Int, timeoutMs: Int = 450): PortState = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
        PortState.OPEN
    } catch (e: ConnectException) {
        val msg = e.message.orEmpty()
        if (msg.contains("ECONNREFUSED") || msg.contains("refused", ignoreCase = true)) PortState.REFUSED
        else PortState.SILENT
    } catch (e: Exception) {
        PortState.SILENT
    }

    /** Sends [request] and returns up to [maxBytes] of the reply as text. */
    private fun exchange(ip: String, port: Int, request: String, maxBytes: Int = 6144): String? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, port), 900)
            s.soTimeout = 1500
            s.getOutputStream().apply {
                write(request.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            val input = s.getInputStream()
            val buf = ByteArray(maxBytes)
            var total = 0
            while (total < maxBytes) {
                val n = try {
                    input.read(buf, total, maxBytes - total)
                } catch (e: SocketTimeoutException) {
                    -1
                }
                if (n <= 0) break
                total += n
            }
            if (total == 0) null else String(buf, 0, total, Charsets.ISO_8859_1)
        }
    } catch (e: Exception) {
        null
    }

    // ---------------------------------------------------------------- SSDP / UPnP

    private fun discoverSsdp(waitMs: Long = 2500): Map<String, List<String>> {
        val found = mutableMapOf<String, MutableSet<String>>()
        val locations = mutableMapOf<String, String>()
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 300
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { sock.send(DatagramPacket(msg, msg.size, group, 1900)) }
                val end = System.currentTimeMillis() + waitMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val ip = pkt.address?.hostAddress ?: continue
                    val text = String(pkt.data, 0, pkt.length, Charsets.ISO_8859_1)
                    val set = found.getOrPut(ip) { mutableSetOf() }
                    headerValue(text, "SERVER")?.let { set += "UPnP: ${it.take(80)}" }
                    headerValue(text, "ST")?.let {
                        if (it.contains("camera", true) || it.contains("NetworkVideo", true) ||
                            it.contains("onvif", true) || it.contains("MediaServer", true)
                        ) set += "Advertises service: ${it.take(80)}"
                    }
                    headerValue(text, "LOCATION")?.let { locations.putIfAbsent(ip, it) }
                }
            }
        } catch (_: Exception) {
        }

        // Fetch each device's UPnP description for its real name and model.
        for ((ip, loc) in locations) {
            try {
                val url = URL(loc)
                val port = if (url.port > 0) url.port else 80
                val path = url.file.ifEmpty { "/" }
                val resp = exchange(
                    url.host, port,
                    "GET $path HTTP/1.0\r\nHost: ${url.host}:$port\r\nConnection: close\r\n\r\n",
                    maxBytes = 8192,
                ) ?: continue
                val parts = XML_TAGS.mapNotNull { tag ->
                    Regex("<$tag>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL).find(resp)
                        ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (parts.isNotEmpty()) {
                    found.getOrPut(ip) { mutableSetOf() } += "Identifies as: ${parts.distinct().joinToString(" · ").take(120)}"
                }
            } catch (_: Exception) {
            }
        }
        return found.mapValues { it.value.toList() }
    }

    // ---------------------------------------------------------------- helpers

    private fun ipToInt(a: Inet4Address): Int =
        a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }

    private fun intToIp(i: Int): String =
        "${(i ushr 24) and 255}.${(i ushr 16) and 255}.${(i ushr 8) and 255}.${i and 255}"
}
