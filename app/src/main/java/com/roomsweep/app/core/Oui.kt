package com.roomsweep.app.core

enum class OuiCategory {
    /** Registered to a company that makes cameras / video recorders. Strong signal. */
    CAMERA,

    /** Wi-Fi chip or camera SoC maker that dominates cheap IoT and spy cameras. Medium signal. */
    IOT_CHIP,

    /** Generic Wi-Fi module maker, also used in TV boxes, routers and dongles. Weak hint only. */
    GENERIC_MODULE,
}

data class OuiMatch(val vendor: String, val category: OuiCategory)

/** Offline manufacturer lookup for MAC addresses (first 24 bits = IEEE OUI). */
object Oui {
    private val table: Map<Int, OuiMatch> by lazy {
        val m = HashMap<Int, OuiMatch>(1500)
        for (v in OuiData.vendors) {
            val match = OuiMatch(v.name, v.category)
            for (hex in v.ouis.split(' ')) {
                if (hex.length == 6) m[hex.toInt(16)] = match
            }
        }
        m
    }

    val size: Int get() = table.size

    /** Normalizes "AA:BB:CC:DD:EE:FF", "aa-bb-cc-dd-ee-ff", "aabb.ccdd.eeff" or "AABBCCDDEEFF". */
    fun normalize(mac: String?): String? {
        if (mac == null) return null
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length != 12 || hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
        if (hex == "000000000000" || hex == "FFFFFFFFFFFF") return null
        return hex.chunked(2).joinToString(":")
    }

    /**
     * True for randomized / virtual MACs (locally-administered bit set). Their first three bytes
     * are not a manufacturer prefix, so they can't be looked up.
     */
    fun isLocallyAdministered(mac: String): Boolean {
        val n = normalize(mac) ?: return false
        return (n.substring(0, 2).toInt(16) and 0x02) != 0
    }

    fun lookup(mac: String?): OuiMatch? {
        val n = normalize(mac) ?: return null
        if (isLocallyAdministered(n)) return null
        val key = n.replace(":", "").substring(0, 6).toInt(16)
        return table[key] ?: Signatures.current.ouis[key]
    }

    private val MAC_RX = Regex("(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f])")
    private val UUID_TAIL_RX = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-([0-9a-f]{12})")

    /**
     * Pulls MAC addresses out of free text (UPnP descriptions, ONVIF scopes, discovery replies).
     * Many camera firmwares also put the MAC in the last 12 hex digits of their device UUID; those
     * candidates are only returned when they match a known vendor, to avoid inventing MACs.
     */
    fun extractMacs(text: String): List<String> {
        val out = LinkedHashSet<String>()
        MAC_RX.findAll(text).forEach { m -> normalize(m.value)?.let { out += it } }
        UUID_TAIL_RX.findAll(text).forEach { m ->
            val cand = normalize(m.groupValues[1])
            if (cand != null && lookup(cand) != null) out += cand
        }
        return out.toList()
    }
}
