package com.roomsweep.app.find

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roomsweep.app.bluetooth.BleScanner
import com.roomsweep.app.core.FindTarget
import com.roomsweep.app.core.Reach
import com.roomsweep.app.core.ReachEvent
import com.roomsweep.app.core.ReachabilityTracker
import com.roomsweep.app.core.SignalTracker
import com.roomsweep.app.core.TargetKind
import com.roomsweep.app.core.Trend
import com.roomsweep.app.wifi.WifiApScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FindUi(
    val target: FindTarget? = null,
    // Signal tracking (Wi-Fi network / Bluetooth)
    val last: Int? = null,
    val smoothed: Double? = null,
    val best: Int? = null,
    val heat: Float = 0f,
    val trend: Trend = Trend.UNKNOWN,
    val history: List<Double> = emptyList(),
    val readings: Int = 0,
    /** elapsedRealtime of the last fresh measurement. */
    val lastFreshMs: Long? = null,
    val missing: Boolean = false,
    val throttled: Boolean = false,
    // Unplug test (device on the network)
    val reach: Reach = Reach.UNKNOWN,
    /** Wall-clock time the device last answered. */
    val lastSeenWallMs: Long? = null,
    val events: List<ReachEvent> = emptyList(),
    val probes: Int = 0,
    val problem: String? = null,
)

class FindViewModel(app: Application) : AndroidViewModel(app) {
    private val _ui = MutableStateFlow(FindUi())
    val ui = _ui.asStateFlow()

    private val tracker = SignalTracker()
    private var reach = ReachabilityTracker()
    private var lastMeasuredUs: Long? = null
    private var job: Job? = null

    fun start(target: FindTarget) {
        if (_ui.value.target != target) {
            job?.cancel()
            job = null
            tracker.reset()
            reach = ReachabilityTracker()
            lastMeasuredUs = null
            _ui.value = FindUi(target = target)
        }
        if (job?.isActive == true) return
        _ui.update { it.copy(problem = null) }
        val ctx = getApplication<Application>()
        job = viewModelScope.launch {
            try {
                when (target.kind) {
                    TargetKind.WIFI_AP -> {
                        WifiApScanner(ctx).problem()?.let { throw IllegalStateException(it.message) }
                        WifiRssiSource(ctx).readings(target.id).collect { onWifi(it) }
                    }
                    TargetKind.BLE -> {
                        BleScanner(ctx).problem()?.let { throw IllegalStateException(it.message) }
                        BleRssiSource(ctx).readings(target.id).collect { onRssi(it) }
                    }
                    TargetKind.LAN -> LanProbe(ctx).reachability(target.id, target.ports).collect { onProbe(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(problem = e.message ?: "Tracking stopped.") }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Forget the strongest reading so far (e.g. after moving to another part of the room). */
    fun resetSignal() {
        tracker.reset()
        lastMeasuredUs = null
        publishSignal(missing = false)
    }

    private fun onWifi(r: WifiReading) {
        val fresh = r.rssi != null && r.measuredAtUs != null && r.measuredAtUs != lastMeasuredUs &&
            (r.ageMs ?: Long.MAX_VALUE) < 15_000
        if (fresh) {
            lastMeasuredUs = r.measuredAtUs
            tracker.add(r.rssi!!)
        }
        publishSignal(missing = r.rssi == null, throttled = r.throttled, fresh = fresh)
    }

    private fun onRssi(rssi: Int) {
        tracker.add(rssi)
        publishSignal(missing = false, fresh = true)
    }

    private fun publishSignal(missing: Boolean, throttled: Boolean = _ui.value.throttled, fresh: Boolean = false) {
        _ui.update {
            it.copy(
                last = tracker.last,
                smoothed = tracker.smoothed,
                best = tracker.best,
                heat = tracker.heat,
                trend = tracker.trend,
                history = tracker.history,
                readings = tracker.readings,
                lastFreshMs = if (fresh) SystemClock.elapsedRealtime() else it.lastFreshMs,
                missing = missing,
                throttled = throttled,
            )
        }
    }

    private fun onProbe(reachable: Boolean) {
        reach.add(reachable, System.currentTimeMillis())
        _ui.update {
            it.copy(
                reach = reach.state,
                lastSeenWallMs = reach.lastSeenMs,
                events = reach.events,
                probes = it.probes + 1,
            )
        }
    }
}
