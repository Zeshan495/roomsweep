package com.roomsweep.app.core

/** Everything learned about one IP address during a network scan. */
class HostEvidence(val ip: String) {
    val openPorts = sortedSetOf<Int>()
    var refused = false
    var rtsp: String? = null                       // raw RTSP reply
    val http = linkedMapOf<Int, String>()          // port -> raw HTTP reply (head + start of body)
    val ssdp = mutableListOf<SsdpReply>()
    var upnp: UpnpDescription? = null
    var onvif: OnvifMatch? = null
    val vendorDiscovery = mutableListOf<VendorDiscovery>()
    val mdns = mutableListOf<MdnsService>()
    val macs = linkedSetOf<String>()

    val alive: Boolean
        get() = openPorts.isNotEmpty() || refused || ssdp.isNotEmpty() || onvif != null ||
            vendorDiscovery.isNotEmpty() || mdns.isNotEmpty()

    /** True if the only sign of life is a refused TCP connection. */
    val refusedOnly: Boolean
        get() = refused && openPorts.isEmpty() && ssdp.isEmpty() && onvif == null &&
            vendorDiscovery.isEmpty() && mdns.isEmpty()
}

data class LanDevice(
    val ip: String,
    val label: String,
    val level: Level,
    val score: Int,
    val openPorts: List<Pair<Int, String>>,
    val evidence: List<String>,
    val vendor: String?,
    val isGateway: Boolean,
)

object HostScoring {

    val PORTS: Map<Int, String> = linkedMapOf(
        554 to "RTSP video stream",
        8554 to "RTSP video stream (alt)",
        37777 to "Dahua camera/DVR service",
        34567 to "XMEye / Xiongmai camera service",
        8000 to "Hikvision SDK / ONVIF service",
        8899 to "ONVIF (common on cheap cams)",
        1935 to "RTMP live stream",
        9000 to "Reolink / camera media port",
        6668 to "Tuya smart-device service",
        80 to "Web interface",
        81 to "Web interface (alt)",
        8080 to "Web interface (alt)",
        5000 to "Web / UPnP service",
    )

    val HTTP_PORTS = listOf(80, 81, 8080, 8000, 5000, 9000)

    /** Camera brands, firmwares, apps and protocol words seen in banners, titles and UPnP names. */
    private val STRONG = Regex(
        "\\bip ?cam|\\bipc\\b|camera|webcam|netcam|hikvision|dahua|onvif|xiongmai|xmeye|netsurveillance|" +
            "uc-httpd|hipcam|app-webs|dnvrs-webs|reolink|wyze|v380|icsee|camhi|yoosee|ezviz|\\bimou\\b|tapo c|" +
            "eufy ?cam|\\barlo\\b|jooan|hidvcam|network ?video|\\bdvr\\b|\\bnvr\\b|h264dvr|lookcam|ycc365|" +
            "cloudedge|foscam|amcrest|vivotek|uniview|axis communications|surveillance|\\bspy ?cam",
        RegexOption.IGNORE_CASE,
    )

    /** Tiny embedded web/SOAP servers loved by cheap cameras (but also routers and printers). */
    private val WEAK = Regex("goahead|\\bboa/|thttpd|mini_httpd|gsoap", RegexOption.IGNORE_CASE)

    fun score(h: HostEvidence, gateway: String?): LanDevice {
        val evidence = mutableListOf<String>()
        val text = StringBuilder()
        var score = 0
        val isGateway = h.ip == gateway

        // 1. Protocols only cameras/recorders speak.
        h.onvif?.let { o ->
            if (o.isVideoDevice) {
                score += 6
                evidence += "Announces itself as an ONVIF video camera/recorder"
            } else if (o.isOnvif) {
                score += 3
                evidence += "Answers ONVIF discovery"
            }
            listOfNotNull(o.scope("name"), o.scope("hardware")).distinct().takeIf { it.isNotEmpty() }
                ?.let { evidence += "ONVIF name: ${it.joinToString(" · ").take(80)}"; text.append(it.joinToString(" ")).append(' ') }
        }
        for (v in h.vendorDiscovery) {
            score += 6
            evidence += "Answers the ${v.protocol} camera/DVR search" +
                listOfNotNull(v.name, v.detail).joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }
            v.mac?.let { h.macs += it }
        }
        h.rtsp?.let { r ->
            score += 6
            evidence += "Serves live video (RTSP handshake answered)"
            TextProto.headerValue(r, "Server")?.let { evidence += "RTSP server: ${it.take(80)}"; text.append(it).append(' ') }
        }
        if (h.rtsp == null && (554 in h.openPorts || 8554 in h.openPorts)) {
            score += 2
            evidence += "Video-stream port (RTSP) is open"
        }
        for (s in h.mdns) {
            when (s.type) {
                "_rtsp._tcp.local", "_axis-video._tcp.local", "_onvif._tcp.local" -> {
                    score += 6
                    evidence += "Advertises ${Mdns.TYPES[s.type]} as \"${s.instance.take(60)}\""
                }
                "_hap._tcp.local" -> {
                    // HomeKit accessory category 17 = IP camera, 18 = video doorbell.
                    val ci = s.txt["ci"]
                    if (ci == "17" || ci == "18") {
                        score += 6
                        evidence += "HomeKit ${if (ci == "17") "camera" else "video doorbell"} \"${s.instance.take(60)}\""
                    } else {
                        evidence += "HomeKit accessory \"${s.instance.take(60)}\""
                    }
                }
                else -> evidence += "Advertises ${Mdns.TYPES[s.type] ?: s.type} as \"${s.instance.take(60)}\""
            }
            text.append(s.instance).append(' ')
        }

        // 2. Vendor-specific service ports.
        if (37777 in h.openPorts) { score += 4; evidence += "Dahua camera/DVR service port 37777 is open" }
        if (34567 in h.openPorts) { score += 4; evidence += "XMEye camera service port 34567 is open" }
        if (8899 in h.openPorts || 1935 in h.openPorts) score += 2
        if (6668 in h.openPorts) evidence += "Tuya smart-home device (could be a camera, plug or bulb)"

        // 3. Banners, titles, UPnP descriptions.
        for ((port, resp) in h.http) {
            TextProto.headerValue(resp, "Server")?.let { evidence += "Web server on $port: ${it.take(80)}"; text.append(it).append(' ') }
            TextProto.headerValue(resp, "WWW-Authenticate")?.let { evidence += "Login prompt on $port: ${it.take(80)}"; text.append(it).append(' ') }
            TextProto.htmlTitle(resp)?.let { evidence += "Web page title on $port: \"${it.take(60)}\""; text.append(it).append(' ') }
        }
        for (s in h.ssdp) {
            s.server?.let { text.append(it).append(' ') }
            s.st?.let { text.append(it).append(' ') }
        }
        h.ssdp.firstNotNullOfOrNull { it.server }?.let { evidence += "UPnP: ${it.take(80)}" }
        h.upnp?.let { u ->
            if (u.summary.isNotEmpty()) evidence += "Identifies as: ${u.summary.take(120)}"
            text.append(u.summary).append(' ').append(u.deviceType.orEmpty()).append(' ')
            h.macs += u.macs
        }
        h.onvif?.macs?.let { h.macs += it }

        val t = text.toString()
        val strong = STRONG.findAll(t).map { it.value.lowercase() }.distinct().toList()
        val weak = WEAK.findAll(t).map { it.value.lowercase() }.distinct().toList()
        if (strong.isNotEmpty()) {
            score += 5
            evidence.add(0, "Matches camera signatures: ${strong.take(4).joinToString()}")
        } else if (weak.isNotEmpty()) {
            score += 2
            evidence += "Runs a tiny embedded server often used by cheap cameras (${weak.take(3).joinToString()})"
        }

        // 4. Manufacturer from any MAC address the device revealed.
        var vendor: String? = null
        for (mac in h.macs) {
            val m = Oui.lookup(mac) ?: continue
            vendor = m.vendor
            when (m.category) {
                OuiCategory.CAMERA -> { score += 5; evidence += "Network chip registered to ${m.vendor} (camera maker) — MAC $mac" }
                OuiCategory.IOT_CHIP -> { score += 2; evidence += "Network chip by ${m.vendor} — MAC $mac" }
                OuiCategory.GENERIC_MODULE -> evidence += "Network chip by ${m.vendor} — MAC $mac"
            }
            break
        }

        val level = when {
            score >= 5 -> Level.HIGH
            score >= 2 -> Level.MEDIUM
            else -> Level.LOW
        }
        val label = when {
            level == Level.HIGH -> "Likely camera / video device"
            level == Level.MEDIUM -> "Suspicious — inspect this device"
            isGateway -> "Wi-Fi router / gateway"
            h.upnp?.friendlyName != null -> h.upnp!!.friendlyName!!.take(40)
            h.openPorts.isEmpty() -> "Device (no camera services)"
            else -> "Device with a web interface"
        }
        return LanDevice(
            h.ip, label, level, score,
            h.openPorts.map { it to (PORTS[it] ?: "port $it") },
            evidence.distinct(), vendor, isGateway,
        )
    }

    fun toFindings(devices: List<LanDevice>): List<Finding> = devices.filter { it.level != Level.LOW }.map {
        Finding(
            Source.NETWORK, it.level, it.label, it.ip + (it.vendor?.let { v -> " · $v" } ?: ""), it.evidence,
            FindTarget(TargetKind.LAN, it.ip, it.label, it.openPorts.map { p -> p.first }),
        )
    }
}
