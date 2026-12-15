package com.roomsweep.app.core

/** One BLE advertiser, reduced to plain values. */
data class BleObservation(
    val address: String,
    val name: String?,
    val rssi: Int,
    val manufacturerIds: Set<Int> = emptySet(),
    val serviceUuids16: Set<Int> = emptySet(),
)

data class BleAssessment(val obs: BleObservation, val level: Level, val reasons: List<String>, val kind: String?)

/**
 * Bluetooth is a supporting check: most hidden cameras stream over Wi-Fi, but many cheap ones
 * use a BLE chip for setup (Tuya, Espressif, Xiaomi/Imilab) or advertise a camera-app name.
 * Company IDs and 16-bit service UUIDs are from the Bluetooth SIG assigned-numbers lists.
 */
object BleAnalyzer {

    private val NAME_RULE = Regex(
        "(^|[^a-z0-9'])(cam|camera|ipcam|ipc)([^a-z']|$)|spy|hidden|v380|lookcam|ycc365|hdwifi|xmeye|icsee|camhi|" +
            "yoosee|littlelf|wificam|minicam|dvr|nvr|ezviz|imou|wyze ?cam|tapo_?c|esp32-?cam",
        RegexOption.IGNORE_CASE,
    )

    /** Manufacturer-specific data company IDs. */
    private val COMPANY_IOT = mapOf(
        0x07D0 to "Tuya smart-device module",
        0x02E5 to "Espressif Wi-Fi/BLE module",
        0x0870 to "Wyze",
        0x03D5 to "Wyze",
        0x05F0 to "Beken Wi-Fi/BLE chip",
        0x07AF to "Bouffalo Lab Wi-Fi/BLE chip",
        0x0A38 to "Bouffalo Lab Wi-Fi/BLE chip",
    )
    private val COMPANY_BENIGN = mapOf(
        0x004C to "Apple device",
        0x0006 to "Microsoft device",
        0x0075 to "Samsung device",
        0x00E0 to "Google device",
        0x038F to "Xiaomi device",
        0x0157 to "Huami / Amazfit wearable",
        0x0171 to "Amazon device",
    )

    /** 16-bit service UUIDs. */
    private val SERVICE_CAMERA = mapOf(0xFE91 to "Imilab (maker of Xiaomi / Mi Home cameras)")
    private val SERVICE_IOT = mapOf(0xFD50 to "Tuya smart device", 0xFD7B to "Wyze device")

    fun assess(o: BleObservation): BleAssessment {
        val reasons = mutableListOf<String>()
        var level = Level.LOW
        var kind: String? = null
        val near = o.rssi >= -70

        o.name?.let { n ->
            (NAME_RULE.find(n) ?: Signatures.current.bleName?.find(n))?.let { m ->
                level = Level.HIGH
                reasons += "Name contains \"${m.value.trim { !it.isLetterOrDigit() }}\" — used by camera products"
            }
        }
        o.serviceUuids16.forEach { u ->
            SERVICE_CAMERA[u]?.let { level = Level.HIGH; kind = it; reasons += "Advertises a $it service" }
            SERVICE_IOT[u]?.let { level = maxLevel(level, if (near) Level.MEDIUM else Level.LOW); kind = kind ?: it; reasons += "Advertises a $it service (cameras, plugs, bulbs…)" }
        }
        o.manufacturerIds.forEach { id ->
            COMPANY_IOT[id]?.let { level = maxLevel(level, if (near) Level.MEDIUM else Level.LOW); kind = kind ?: it; reasons += "Chip/maker: $it — common in cheap cameras and smart-home gadgets" }
            COMPANY_BENIGN[id]?.let { kind = kind ?: it }
        }
        if (level != Level.LOW) reasons += "Signal ${o.rssi} dBm — ${proximity(o.rssi)}"
        return BleAssessment(o, level, reasons, kind)
    }

    fun assessAll(list: Collection<BleObservation>): List<BleAssessment> =
        list.map(::assess).sortedWith(compareBy<BleAssessment>({ it.level.ordinal }, { -it.obs.rssi }))

    fun toFindings(list: List<BleAssessment>): List<Finding> = list.filter { it.level != Level.LOW }.map {
        Finding(
            Source.BLUETOOTH, it.level, it.obs.name ?: it.kind ?: "Unnamed device",
            "${it.obs.address} · ${it.obs.rssi} dBm", it.reasons,
            FindTarget(TargetKind.BLE, it.obs.address, it.obs.name ?: it.kind ?: "Unnamed device"),
        )
    }
}
