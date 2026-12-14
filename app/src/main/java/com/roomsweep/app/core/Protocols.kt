package com.roomsweep.app.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Text-protocol helpers (HTTP, RTSP, SSDP/UPnP). */
object TextProto {
    fun headerValue(resp: String, name: String): String? =
        Regex("(?im)^" + Regex.escape(name) + "[ \\t]*:[ \\t]*(.*?)[ \\t]*\\r?$").find(resp)
            ?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    fun isRtsp(resp: String?): Boolean = resp != null && resp.startsWith("RTSP/1.")
    fun isHttp(resp: String?): Boolean = resp != null && resp.startsWith("HTTP/1.")

    fun statusCode(resp: String): Int? =
        Regex("^(?:HTTP|RTSP)/1\\.\\d (\\d{3})").find(resp)?.groupValues?.get(1)?.toIntOrNull()

    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    fun htmlTitle(resp: String): String? =
        TITLE.find(resp)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

    /** First occurrence of `<tag>…</tag>`, ignoring any XML namespace prefix. */
    fun xmlTag(xml: String, tag: String): String? =
        Regex("<(?:[\\w.-]+:)?$tag(?:\\s[^>]*)?>(.*?)</(?:[\\w.-]+:)?$tag>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(xml)?.groupValues?.get(1)?.trim()?.let(::xmlUnescape)?.takeIf { it.isNotEmpty() }

    fun xmlUnescape(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    fun rtspOptions(host: String, port: Int) =
        "OPTIONS rtsp://$host:$port/ RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: RoomSweep\r\n\r\n"

    fun httpGet(host: String, port: Int, path: String = "/") =
        "GET $path HTTP/1.0\r\nHost: $host:$port\r\nUser-Agent: RoomSweep\r\nAccept: */*\r\nConnection: close\r\n\r\n"

    /** True for RFC 1918, loopback, link-local and CGNAT IPv4 addresses (we never contact anything else). */
    fun isPrivateIpv4(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || p[0] == 127 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) ||
            (p[0] == 169 && p[1] == 254) || (p[0] == 100 && p[1] in 64..127)
    }
}

// ---------------------------------------------------------------------------------- SSDP / UPnP

data class SsdpReply(val server: String?, val st: String?, val usn: String?, val location: String?)

data class UpnpDescription(
    val friendlyName: String?,
    val manufacturer: String?,
    val modelName: String?,
    val modelDescription: String?,
    val deviceType: String?,
    val macs: List<String>,
) {
    val summary: String
        get() = listOfNotNull(friendlyName, manufacturer, modelName, modelDescription).distinct().joinToString(" · ")
}

object Ssdp {
    const val GROUP = "239.255.255.250"
    const val PORT = 1900

    fun mSearch(st: String = "ssdp:all", mx: Int = 2): ByteArray =
        ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
            "MX: $mx\r\nST: $st\r\nUSER-AGENT: Android UPnP/1.1 RoomSweep/1.1\r\n\r\n").toByteArray(Charsets.US_ASCII)

    fun parseReply(text: String): SsdpReply? {
        if (!text.startsWith("HTTP/1.1 200") && !text.startsWith("NOTIFY")) return null
        return SsdpReply(
            TextProto.headerValue(text, "SERVER"),
            TextProto.headerValue(text, "ST") ?: TextProto.headerValue(text, "NT"),
            TextProto.headerValue(text, "USN"),
            TextProto.headerValue(text, "LOCATION"),
        )
    }

    fun parseDescription(xml: String): UpnpDescription? {
        val d = UpnpDescription(
            TextProto.xmlTag(xml, "friendlyName"),
            TextProto.xmlTag(xml, "manufacturer"),
            TextProto.xmlTag(xml, "modelName"),
            TextProto.xmlTag(xml, "modelDescription"),
            TextProto.xmlTag(xml, "deviceType"),
            Oui.extractMacs(xml),
        )
        return if (d.friendlyName == null && d.manufacturer == null && d.modelName == null) null else d
    }
}

// ---------------------------------------------------------------------------------- ONVIF

data class OnvifMatch(val types: String, val scopes: List<String>, val xaddrs: List<String>, val macs: List<String>) {
    val isVideoDevice: Boolean
        get() = types.contains("NetworkVideoTransmitter", true) || types.contains("NetworkVideoDisplay", true) ||
            scopes.any { it.contains("onvif.org/type/video", true) || it.contains("onvif.org/type/Network_Video", true) }
    val isOnvif: Boolean get() = isVideoDevice || scopes.any { it.contains("onvif://www.onvif.org", true) }

    /** Value of `onvif://www.onvif.org/<key>/<value>` scopes, URL-decoded. */
    fun scope(key: String): String? = scopes.firstNotNullOfOrNull { s ->
        val prefix = "onvif://www.onvif.org/$key/"
        if (s.startsWith(prefix, true)) percentDecode(s.substring(prefix.length)) else null
    }

    private fun percentDecode(s: String): String = try {
        java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: Exception) {
        s
    }
}

/** ONVIF WS-Discovery (UDP multicast 239.255.255.250:3702), the standard way IP cameras announce themselves. */
object Onvif {
    const val GROUP = "239.255.255.250"
    const val PORT = 3702

    fun probe(types: String? = "dn:NetworkVideoTransmitter", messageId: UUID = UUID.randomUUID()): ByteArray {
        val typesXml = if (types == null) "" else "<d:Types>$types</d:Types>"
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\" " +
            "xmlns:w=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" " +
            "xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\" " +
            "xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\">" +
            "<e:Header><w:MessageID>uuid:$messageId</w:MessageID>" +
            "<w:To e:mustUnderstand=\"true\">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>" +
            "<w:Action e:mustUnderstand=\"true\">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action>" +
            "</e:Header><e:Body><d:Probe>$typesXml</d:Probe></e:Body></e:Envelope>").toByteArray(Charsets.UTF_8)
    }

    fun parse(xml: String): OnvifMatch? {
        if (!xml.contains("ProbeMatch", ignoreCase = true)) return null
        val types = TextProto.xmlTag(xml, "Types").orEmpty()
        val scopes = TextProto.xmlTag(xml, "Scopes")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
        val xaddrs = TextProto.xmlTag(xml, "XAddrs")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
        return OnvifMatch(types, scopes, xaddrs, Oui.extractMacs(xml))
    }
}

// ---------------------------------------------------------------------------------- Vendor discovery

data class VendorDiscovery(val protocol: String, val name: String?, val mac: String?, val detail: String?)

/**
 * Broadcast "search" protocols used by the setup tools of the two biggest makers of cheap
 * cameras/DVRs. Only the devices themselves answer them. Formats follow the open-source
 * python-dvr DeviceManager (github.com/OpenIPC/python-dvr).
 */
object VendorDiscoveryProto {
    /** Xiongmai / XMEye (NetSurveillance, Sofia) — UDP 34569, message 1530 (IPSEARCH_REQ). */
    const val XM_PORT = 34569
    const val XM_REQ = 1530
    const val XM_RSP = 1531

    fun xmSearchRequest(): ByteArray = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(0xFF.toByte()); put(0); putShort(0); putInt(0); putInt(0); putShort(0)
        putShort(XM_REQ.toShort()); putInt(0)
    }.array()

    fun parseXm(data: ByteArray, length: Int = data.size): VendorDiscovery? {
        if (length < 20 || data[0] != 0xFF.toByte()) return null
        val bb = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        val msg = bb.getShort(14).toInt() and 0xFFFF
        val len = bb.getInt(16)
        if (msg != XM_RSP || len <= 0) return null
        val body = String(data, 20, minOf(len, length - 20), Charsets.UTF_8).replace("\u0000", "")
        fun field(k: String) = Regex("\"$k\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        return VendorDiscovery("XMEye/NetSurveillance", field("HostName"), Oui.normalize(field("MAC")), field("SN")?.let { "serial $it" })
    }

    /** Dahua DHIP-style discovery — UDP 5050, request starts 0xA3, reply starts 0xB3. */
    const val DAHUA_PORT = 5050

    fun dahuaSearchRequest(): ByteArray = ByteArray(32).also { it[0] = 0xA3.toByte(); it[1] = 0x01; it[16] = 0x02 }

    fun parseDahua(data: ByteArray, length: Int = data.size): VendorDiscovery? {
        if (length <= 137 || data[0] != 0xB3.toByte()) return null
        fun str(from: Int, to: Int) = String(data, from, minOf(to, length) - from, Charsets.ISO_8859_1)
            .replace("\u0000", "").trim().takeIf { it.isNotEmpty() }
        val name = str(40, 56)
        val mac = Oui.normalize(str(120, 137))
        val model = str(137, minOf(length, 200))?.filter { it.code in 32..126 }?.takeIf { it.isNotBlank() }
        return VendorDiscovery("Dahua discovery", name, mac, model?.let { "model $it" })
    }
}

// ---------------------------------------------------------------------------------- mDNS

data class MdnsService(val instance: String, val type: String, val port: Int?, val txt: Map<String, String>)

/**
 * Minimal multicast-DNS client (RFC 6762/6763). Queries are sent from an ephemeral port, so
 * responders answer by unicast ("legacy unicast", RFC 6762 §6.7) and no port-5353 socket is needed.
 */
object Mdns {
    const val GROUP = "224.0.0.251"
    const val PORT = 5353

    /** Service types worth asking about; the comment is what we report when one answers. */
    val TYPES: Map<String, String> = linkedMapOf(
        "_rtsp._tcp.local" to "a video stream (RTSP)",
        "_axis-video._tcp.local" to "an Axis network camera",
        "_onvif._tcp.local" to "an ONVIF camera service",
        "_hap._tcp.local" to "a HomeKit accessory",
        "_http._tcp.local" to "a web interface",
    )

    fun query(names: Collection<String>, id: Int = 0x5253): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write((v ushr 8) and 0xFF); out.write(v and 0xFF) }
        u16(id); u16(0); u16(names.size); u16(0); u16(0); u16(0)
        for (n in names) {
            for (label in n.trimEnd('.').split('.')) {
                val b = label.toByteArray(Charsets.UTF_8)
                out.write(b.size); out.write(b)
            }
            out.write(0)
            u16(12) // PTR
            u16(0x8001) // class IN + "unicast response requested"
        }
        return out.toByteArray()
    }

    class Record(val name: String, val type: Int, val data: Any?)

    /** Parses all resource records of a DNS message. Returns empty on malformed input. */
    fun parseRecords(msg: ByteArray, length: Int = msg.size): List<Record> = try {
        val r = Reader(msg, length)
        r.pos = 4
        val qd = r.u16(); val an = r.u16(); val ns = r.u16(); val ar = r.u16()
        repeat(qd) { r.name(); r.pos += 4 }
        val out = mutableListOf<Record>()
        repeat(an + ns + ar) {
            val name = r.name()
            val type = r.u16()
            r.u16() // class
            r.pos += 4 // ttl
            val len = r.u16()
            val start = r.pos
            require(start + len <= length)
            val data: Any? = when (type) {
                1 -> if (len == 4) (0 until 4).joinToString(".") { i -> (msg[start + i].toInt() and 0xFF).toString() } else null
                12 -> r.name()
                33 -> { r.pos += 4; val port = r.u16(); port to r.name() }
                16 -> {
                    val kv = LinkedHashMap<String, String>()
                    var p = start
                    while (p < start + len) {
                        val l = msg[p].toInt() and 0xFF
                        val s = String(msg, p + 1, minOf(l, start + len - p - 1), Charsets.UTF_8)
                        val eq = s.indexOf('=')
                        if (s.isNotEmpty()) { if (eq > 0) kv[s.substring(0, eq).lowercase()] = s.substring(eq + 1) else kv[s.lowercase()] = "" }
                        p += 1 + l
                    }
                    kv
                }
                else -> null
            }
            r.pos = start + len
            out += Record(name, type, data)
        }
        out
    } catch (e: Exception) {
        emptyList()
    }

    /** Turns the records of one responder into services of the types we asked for. */
    @Suppress("UNCHECKED_CAST")
    fun services(records: List<Record>): List<MdnsService> {
        val wanted = TYPES.keys.map { it.lowercase() }.toSet()
        val instances = records.filter { it.type == 12 && it.name.lowercase() in wanted }
            .mapNotNull { r -> (r.data as? String)?.let { it to r.name.lowercase() } }.distinct()
        return instances.map { (inst, type) ->
            val srv = records.firstOrNull { it.type == 33 && it.name.equals(inst, true) }?.data as? Pair<Int, String>
            val txt = records.firstOrNull { it.type == 16 && it.name.equals(inst, true) }?.data as? Map<String, String>
            val label = inst.removeSuffix(".$type").removeSuffix(type)
            MdnsService(label.ifEmpty { inst }, type, srv?.first, txt.orEmpty())
        }
    }

    private class Reader(val b: ByteArray, val len: Int) {
        var pos = 0
        fun u8(): Int { require(pos < len); return b[pos++].toInt() and 0xFF }
        fun u16(): Int = (u8() shl 8) or u8()

        fun name(): String {
            val labels = mutableListOf<String>()
            var p = pos
            var jumped = false
            var hops = 0
            while (true) {
                require(p < len)
                val l = b[p].toInt() and 0xFF
                when {
                    l == 0 -> { p++; break }
                    l and 0xC0 == 0xC0 -> {
                        require(p + 1 < len && ++hops < 32)
                        val target = ((l and 0x3F) shl 8) or (b[p + 1].toInt() and 0xFF)
                        if (!jumped) pos = p + 2
                        jumped = true
                        p = target
                    }
                    else -> {
                        require(p + 1 + l <= len)
                        labels += String(b, p + 1, l, Charsets.UTF_8)
                        p += 1 + l
                    }
                }
            }
            if (!jumped) pos = p
            return labels.joinToString(".")
        }
    }
}
