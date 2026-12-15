package com.roomsweep.app.core

/** One access point from a Wi-Fi scan (Android ScanResult, reduced to plain values). */
data class ApObservation(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val frequencyMhz: Int = 2412,
    val capabilities: String = "",
)

data class ApAssessment(
    val ap: ApObservation,
    val level: Level,
    val reasons: List<String>,
    val vendor: OuiMatch?,
) {
    val displayName: String get() = ap.ssid.ifBlank { "(hidden network)" }
}

/** A naming rule for camera hotspots. */
class SsidRule(pattern: String, val level: Level, val why: String) {
    val rx = Regex(pattern, RegexOption.IGNORE_CASE)
}

/**
 * Many cheap Wi-Fi cameras (especially spy cams) create their own hotspot so the owner can view
 * them directly with a phone app, and IoT devices broadcast a setup hotspot until configured.
 * That hotspot is visible to every phone nearby even when hotel Wi-Fi isolates guests.
 */
object WifiApAnalyzer {

    internal val SSID_RULES = listOf(
        SsidRule("^(ipc|ipcam|ip[-_ ]?cam(era)?)([-_ ]|\\d|$)", Level.HIGH, "default hotspot name of generic IP cameras"),
        SsidRule("hdwificam|hdspcam|hdwifi[-_ ]?cam", Level.HIGH, "hotspot of HDWiFiCam / LookCam-type mini spy cameras"),
        SsidRule("^mv\\d{5,}$", Level.HIGH, "hotspot name used by V380 cameras (\"MV\" + device ID)"),
        SsidRule("^gw_ap", Level.HIGH, "setup hotspot of Yoosee / Gwell cameras"),
        SsidRule("lookcam|yoosee|v380|ycc365|camhi|icsee|xmeye|jooan|littlelf|hapsee|cloudcam|wificam|wifi[-_ ]cam|minicam|mini[-_ ]cam|spy[-_ ]?cam|hidden[-_ ]?cam|nanny[-_ ]?cam|ipcamera|esp32[-_]?cam",
            Level.HIGH, "name of a camera brand or camera app"),
        SsidRule("^(ezviz|tapo_cam|imou|reolink|wyze|hikvision|dahua)[-_]", Level.HIGH, "setup hotspot of a camera brand"),
        SsidRule("(^|[^a-z0-9'])cam(era)?s?([^a-z']|$)", Level.HIGH, "the word \"cam\" or \"camera\" in the network name"),
        SsidRule("(^|[^a-z])(dvr|nvr)([^a-z]|$)", Level.MEDIUM, "name suggests a video recorder (DVR/NVR)"),
        SsidRule("^smartlife[-_]", Level.MEDIUM, "setup hotspot of a Tuya / Smart Life device (cameras, plugs, bulbs…)"),
        SsidRule("^esp[-_]?[0-9a-f]{6}$|^esp32|^esp8266", Level.MEDIUM, "default hotspot of an ESP Wi-Fi module (DIY and cheap IoT devices)"),
    )

    /** SSIDs of phones, laptops and printers — never interesting on their own. */
    private val BENIGN = Regex("^(direct-|androidap|iphone|ipad|galaxy|redmi|pixel|hp-print|epson|brother|canon|xbox|chromecast|roku|fire ?tv)", RegexOption.IGNORE_CASE)

    fun matchSsid(ssid: String): SsidRule? {
        val s = ssid.trim()
        if (s.isEmpty() || BENIGN.containsMatchIn(s)) return null
        return SSID_RULES.firstOrNull { it.rx.containsMatchIn(s) }
            ?: Signatures.current.ssidRules.firstOrNull { it.rx.containsMatchIn(s) }
    }

    fun assess(ap: ApObservation): ApAssessment {
        val reasons = mutableListOf<String>()
        var level = Level.LOW
        val vendor = Oui.lookup(ap.bssid)
        val close = ap.rssi >= -62
        val hidden = ap.ssid.isBlank()

        matchSsid(ap.ssid)?.let { rule ->
            level = maxLevel(level, rule.level)
            reasons += "Network name: ${rule.why}"
        }
        when (vendor?.category) {
            OuiCategory.CAMERA -> {
                level = Level.HIGH
                reasons += "Radio made by ${vendor.vendor} — a camera / video-recorder maker"
            }
            OuiCategory.IOT_CHIP -> {
                level = maxLevel(level, Level.MEDIUM)
                reasons += "Radio chip by ${vendor.vendor}, common in cheap Wi-Fi cameras and smart-home gadgets"
            }
            OuiCategory.GENERIC_MODULE -> {
                if (hidden || close || level != Level.LOW) level = maxLevel(level, Level.MEDIUM)
                reasons += "Generic Wi-Fi module by ${vendor.vendor} (also used in TV boxes and dongles)"
            }
            null -> Unit
        }
        if (hidden && close && level == Level.LOW) {
            reasons += "Hidden network with a strong signal (many hotels also run hidden staff networks)"
        }
        if (level != Level.LOW) {
            reasons += "Signal ${ap.rssi} dBm — ${proximity(ap.rssi)}"
            if (!ap.capabilities.contains("WPA") && !ap.capabilities.contains("WEP") &&
                !ap.capabilities.contains("SAE") && ap.capabilities.isNotEmpty()
            ) reasons += "Open network (no password), typical of a camera's direct-view hotspot"
        }
        return ApAssessment(ap, level, reasons, vendor)
    }

    /** Deduplicates by BSSID (keeping the strongest reading) and sorts riskiest/closest first. */
    fun assessAll(aps: List<ApObservation>): List<ApAssessment> =
        aps.filter { Oui.normalize(it.bssid) != null }
            .groupBy { Oui.normalize(it.bssid) }
            .map { (_, same) -> same.maxBy { it.rssi } }
            .map(::assess)
            .sortedWith(compareBy<ApAssessment>({ it.level.ordinal }, { -it.ap.rssi }))

    fun toFindings(list: List<ApAssessment>): List<Finding> = list.filter { it.level != Level.LOW }.map {
        Finding(
            Source.WIFI_AP, it.level, it.displayName,
            "${it.ap.bssid} · ${it.ap.rssi} dBm · ${proximity(it.ap.rssi)}",
            it.reasons,
            FindTarget(TargetKind.WIFI_AP, it.ap.bssid, it.displayName),
        )
    }
}
