package com.roomsweep.app.core

/** What happened to one automatic check during a full room scan. */
data class CheckStatus(
    val source: Source,
    val ran: Boolean,
    val summary: String,
    val note: String? = null,
)

data class RoomReport(val findings: List<Finding>, val checks: List<CheckStatus>) {
    val overall: Level
        get() = findings.minOfOrNull { it.level.ordinal }?.let { Level.entries[it] } ?: Level.LOW

    val headline: String
        get() {
            val high = findings.count { it.level == Level.HIGH }
            val med = findings.count { it.level == Level.MEDIUM }
            return when {
                high > 0 -> "$high likely camera signal${if (high > 1) "s" else ""} found"
                med > 0 -> "$med thing${if (med > 1) "s" else ""} worth checking"
                checks.none { it.ran } -> "No automatic check could run"
                else -> "No camera signals found by the automatic checks"
            }
        }

    val advice: String
        get() = when (overall) {
            Level.HIGH -> "Don't panic and don't touch anything yet. Tap \"Find it\" on a finding: it beeps faster as you get " +
                "closer (or, for a device on the hotel Wi-Fi, tells you when you've unplugged it). Then use the lens finder on that spot. " +
                "If you find a camera, photograph it, leave the room and report it to the front desk and police."
            Level.MEDIUM -> "These are not proof of a camera — smart plugs, TVs and speakers trip them too. " +
                "Find out what each one is, then do the lens and infrared sweeps."
            Level.LOW -> "A good sign, but not a guarantee: a camera can record to an SD card, use mobile data, or sit on a " +
                "network you can't see. Finish with the lens sweep and the physical checklist."
        }

    /** Plain-text version of the report, for sharing with the hotel, the platform or the police. */
    fun toShareText(timestamp: String, place: String? = null): String = buildString {
        appendLine("RoomSweep room scan — $timestamp" + (place?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""))
        appendLine()
        appendLine(headline)
        appendLine()
        if (findings.isEmpty()) {
            appendLine("No camera signals were found by the automatic checks.")
        } else {
            for (f in findings) {
                val tag = when (f.level) {
                    Level.HIGH -> "LIKELY CAMERA"
                    Level.MEDIUM -> "CHECK"
                    Level.LOW -> "INFO"
                }
                appendLine("[$tag] ${f.title}")
                appendLine("  ${f.source.label}: ${f.subtitle}")
                f.reasons.forEach { appendLine("  - $it") }
            }
        }
        appendLine()
        appendLine("Checks:")
        checks.forEach { c -> appendLine("  - ${c.source.label}: ${c.summary}" + (c.note?.let { " ($it)" } ?: "")) }
        appendLine()
        append("Scanned with RoomSweep, a free open-source hidden camera detector for Android. ")
        append("Automatic checks cannot prove a room is camera-free.")
    }

    companion object {
        fun build(
            wifi: List<ApAssessment>?, wifiNote: String?,
            lan: LanResult?, lanNote: String?,
            ble: List<BleAssessment>?, bleNote: String?,
        ): RoomReport {
            val findings = mutableListOf<Finding>()
            val checks = mutableListOf<CheckStatus>()

            if (wifi != null) {
                val f = WifiApAnalyzer.toFindings(wifi)
                findings += f
                checks += CheckStatus(Source.WIFI_AP, true, "${wifi.size} networks checked, ${f.size} flagged", wifiNote)
            } else {
                checks += CheckStatus(Source.WIFI_AP, false, "Not checked", wifiNote)
            }

            if (lan != null) {
                val f = HostScoring.toFindings(lan.devices)
                findings += f
                val others = lan.devices.count { !it.isGateway }
                checks += CheckStatus(
                    Source.NETWORK, true,
                    "${lan.hostsScanned} addresses probed, $others device${if (others == 1) "" else "s"} seen, ${f.size} flagged",
                    (lan.notes + listOfNotNull(lanNote)).joinToString(" ").ifEmpty { null },
                )
            } else {
                checks += CheckStatus(Source.NETWORK, false, "Not checked", lanNote)
            }

            if (ble != null) {
                val f = BleAnalyzer.toFindings(ble)
                findings += f
                checks += CheckStatus(Source.BLUETOOTH, true, "${ble.size} devices heard, ${f.size} flagged", bleNote)
            } else {
                checks += CheckStatus(Source.BLUETOOTH, false, "Not checked", bleNote)
            }

            return RoomReport(findings.sortedBy { it.level.ordinal }, checks)
        }
    }
}
