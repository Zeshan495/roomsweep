package com.roomsweep.app.core

/** What the "Find it" screen is tracking. */
enum class TargetKind { WIFI_AP, BLE, LAN }

data class FindTarget(
    val kind: TargetKind,
    /** BSSID for a Wi-Fi network, MAC address for Bluetooth, IP address for a network device. */
    val id: String,
    val name: String,
    /** For LAN devices: ports that were open during the scan (probed first). */
    val ports: List<Int> = emptyList(),
)

enum class Trend { WARMER, COLDER, STEADY, UNKNOWN }

/**
 * Turns noisy RSSI readings into a stable "hotter / colder" signal.
 *
 * RSSI jumps ±5–8 dB between readings just from multipath and how you hold the phone, so we
 * use the median of the last few readings, compare it with where it was a few readings ago,
 * and only call a trend once the change is bigger than the noise.
 */
class SignalTracker(
    private val window: Int = 5,
    private val trendLag: Int = 3,
    private val trendThresholdDb: Double = 3.0,
    private val historySize: Int = 90,
) {
    private val recent = ArrayDeque<Int>()
    private val smoothedHistory = ArrayDeque<Double>()

    var last: Int? = null
        private set
    var best: Int? = null
        private set
    var readings: Int = 0
        private set

    val smoothed: Double? get() = smoothedHistory.lastOrNull()

    /** Smoothed values, oldest first, for drawing a trace. */
    val history: List<Double> get() = smoothedHistory.toList()

    fun add(rssi: Int) {
        // Real readings are -20..-100 dBm; ignore junk like 0 or 127 some chipsets report.
        if (rssi > -10 || rssi < -110) return
        readings++
        last = rssi
        recent.addLast(rssi)
        while (recent.size > window) recent.removeFirst()
        val sorted = recent.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2].toDouble()
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
        smoothedHistory.addLast(median)
        while (smoothedHistory.size > historySize) smoothedHistory.removeFirst()
        val b = best
        if (readings >= 2 && (b == null || median > b)) best = median.toInt()
        if (readings == 1 && b == null) best = rssi
    }

    val trend: Trend
        get() {
            val h = smoothedHistory
            if (h.size <= trendLag) return Trend.UNKNOWN
            val diff = h.last() - h[h.size - 1 - trendLag]
            return when {
                diff >= trendThresholdDb -> Trend.WARMER
                diff <= -trendThresholdDb -> Trend.COLDER
                else -> Trend.STEADY
            }
        }

    /** 0 (far, about -90 dBm) … 1 (right next to it, about -35 dBm). */
    val heat: Float
        get() {
            val s = smoothed ?: return 0f
            return ((s + 90.0) / 55.0).toFloat().coerceIn(0f, 1f)
        }

    /** Gap between beeps: slow when far, rapid when close. */
    fun beepIntervalMs(): Long = (1400 - heat * 1300).toLong().coerceIn(90L, 1400L)

    fun reset() {
        recent.clear(); smoothedHistory.clear(); last = null; best = null; readings = 0
    }

    companion object {
        /** Plain-language distance for a smoothed RSSI. */
        fun distanceHint(rssi: Double?): String = when {
            rssi == null -> "Waiting for a reading…"
            rssi >= -45 -> "Within about 1 m — search everything in arm's reach"
            rssi >= -55 -> "About 1–3 m away"
            rssi >= -65 -> "Same room, a few metres away"
            rssi >= -75 -> "Nearby — maybe the next room"
            else -> "Far away or behind walls"
        }
    }
}

enum class Reach { UNKNOWN, ONLINE, OFFLINE }

data class ReachEvent(val atMs: Long, val state: Reach)

/**
 * For a device on the hotel network, the phone can't measure its signal. Instead the user
 * unplugs things one at a time while we keep checking whether the device still answers.
 * Goes OFFLINE only after several misses in a row, so one dropped packet isn't a false alarm.
 */
class ReachabilityTracker(private val missesToOffline: Int = 3) {
    var state: Reach = Reach.UNKNOWN
        private set
    var lastSeenMs: Long? = null
        private set
    private var misses = 0
    private val _events = mutableListOf<ReachEvent>()
    val events: List<ReachEvent> get() = _events.toList()

    /** Records one probe. Returns true if the state changed. */
    fun add(reachable: Boolean, nowMs: Long): Boolean {
        val before = state
        if (reachable) {
            misses = 0
            lastSeenMs = nowMs
            state = Reach.ONLINE
        } else {
            misses++
            if (misses >= missesToOffline) state = Reach.OFFLINE
        }
        val changed = state != before
        if (changed) _events += ReachEvent(nowMs, state)
        return changed
    }
}
