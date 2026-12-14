package com.roomsweep.app.core

/**
 * Shared result types. Everything in the `core` package is plain Kotlin/JVM (no Android
 * imports) so the detection logic can be unit-tested off-device.
 */
enum class Level { HIGH, MEDIUM, LOW }

enum class Source(val label: String) {
    WIFI_AP("Wi-Fi networks nearby"),
    NETWORK("Devices on this network"),
    BLUETOOTH("Bluetooth devices"),
}

/** One line of the combined room report. */
data class Finding(
    val source: Source,
    val level: Level,
    val title: String,
    val subtitle: String,
    val reasons: List<String>,
    /** What the "Find it" screen should track for this finding. */
    val target: FindTarget? = null,
)

/** Rough, honest distance wording for a received signal strength. */
fun proximity(rssi: Int): String = when {
    rssi >= -50 -> "very close (same room)"
    rssi >= -62 -> "close (this or next room)"
    rssi >= -75 -> "nearby"
    else -> "far away"
}

internal fun maxLevel(a: Level, b: Level): Level = if (a.ordinal <= b.ordinal) a else b
