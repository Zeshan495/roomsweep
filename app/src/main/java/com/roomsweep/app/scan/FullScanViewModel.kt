package com.roomsweep.app.scan

import android.app.Application
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roomsweep.app.bluetooth.BleProblem
import com.roomsweep.app.bluetooth.BleScanner
import com.roomsweep.app.core.ApAssessment
import com.roomsweep.app.core.Baseline
import com.roomsweep.app.core.RoomRecord
import com.roomsweep.app.core.isStale
import com.roomsweep.app.core.withNewSince
import com.roomsweep.app.core.BleAnalyzer
import com.roomsweep.app.core.BleAssessment
import com.roomsweep.app.core.LanResult
import com.roomsweep.app.core.LanScanner
import com.roomsweep.app.core.RoomReport
import com.roomsweep.app.core.WifiApAnalyzer
import com.roomsweep.app.net.NetworkEnv
import com.roomsweep.app.wifi.WifiApScanner
import com.roomsweep.app.wifi.WifiProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class StepState { WAITING, RUNNING, DONE, SKIPPED, FAILED }

data class StepUi(val state: StepState = StepState.WAITING, val detail: String = "", val progress: Float? = null)

/** Something the user can fix to make a skipped check work. `action` is a Settings action, or [APP_SETTINGS]. */
data class Fix(val label: String, val action: String)

const val APP_SETTINGS = "app-settings"

data class FullScanUi(
    val running: Boolean = false,
    val wifi: StepUi = StepUi(),
    val lan: StepUi = StepUi(),
    val ble: StepUi = StepUi(),
    val report: RoomReport? = null,
    val fixes: List<Fix> = emptyList(),
    /** When this room's check-in snapshot was taken (null = no snapshot). */
    val baselineAt: Long? = null,
    /** True when this scan just became the check-in snapshot. */
    val baselineJustSaved: Boolean = false,
    /** Devices that appeared since the snapshot. */
    val newSinceCheckIn: Int = 0,
)

/** Runs the three automatic checks in parallel and merges them into one [RoomReport]. */
class FullScanViewModel(app: Application) : AndroidViewModel(app) {
    private val wifiScanner = WifiApScanner(app)
    private val bleScanner = BleScanner(app)
    private val env = NetworkEnv(app)
    private val baselines = BaselineStore(app)

    private val _state = MutableStateFlow(FullScanUi())
    val state: StateFlow<FullScanUi> = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _state.value = FullScanUi(running = true)
        job = viewModelScope.launch {
            val fixes = mutableListOf<Fix>()
            val wifi = async { runWifi(fixes) }
            val lan = async { runLan(fixes) }
            val ble = async { runBle(fixes) }
            val (w, wNote) = wifi.await()
            val (l, lNote) = lan.await()
            val (b, bNote) = ble.await()
            val built = RoomReport.build(w, wNote, l, lNote, b, bNote)

            // Compare with this room's check-in snapshot, or make this scan the snapshot.
            val now = System.currentTimeMillis()
            val snapshot = baselines.load()?.takeIf { !it.isStale(now) }
            var report = built
            var baselineAt: Long? = null
            var justSaved = false
            var newCount = 0
            if (snapshot == null) {
                // Only a scan that actually listed nearby Wi-Fi is a useful snapshot.
                if (w != null) {
                    baselines.save(Baseline.of(w, l, now))
                    baselineAt = now
                    justSaved = true
                }
            } else {
                val fresh = RoomRecord.newSince(snapshot, w, l)
                report = built.withNewSince(fresh)
                baselineAt = snapshot.takenAt
                newCount = fresh.size
            }
            _state.update {
                it.copy(
                    running = false, report = report, fixes = fixes.distinct(),
                    baselineAt = baselineAt, baselineJustSaved = justSaved, newSinceCheckIn = newCount,
                )
            }
        }
    }

    /** Forget the old room's snapshot and scan again: the new scan becomes this room's snapshot. */
    fun newRoom() {
        baselines.clear()
        job?.cancel()
        job = null
        start()
    }

    fun cancel() {
        job?.cancel()
        _state.value = FullScanUi()
    }

    private suspend fun runWifi(fixes: MutableList<Fix>): Pair<List<ApAssessment>?, String?> {
        val problem = wifiScanner.problem()
        if (problem != null) {
            when (problem) {
                WifiProblem.PERMISSION -> fixes += Fix("Allow location", APP_SETTINGS)
                WifiProblem.LOCATION_OFF -> fixes += Fix("Turn on location", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                WifiProblem.WIFI_OFF -> fixes += Fix("Turn on Wi-Fi", Settings.ACTION_WIFI_SETTINGS)
                WifiProblem.NO_WIFI -> Unit
            }
            _state.update { it.copy(wifi = StepUi(StepState.SKIPPED, problem.message)) }
            return null to problem.message
        }
        _state.update { it.copy(wifi = StepUi(StepState.RUNNING, "Scanning nearby Wi-Fi networks…")) }
        return try {
            val scan = wifiScanner.scan()
            val list = WifiApAnalyzer.assessAll(scan.aps)
            val flagged = list.count { it.level != com.roomsweep.app.core.Level.LOW }
            _state.update { it.copy(wifi = StepUi(StepState.DONE, "${list.size} networks, $flagged flagged")) }
            list to scan.note
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(wifi = StepUi(StepState.FAILED, e.message ?: "Wi-Fi scan failed")) }
            null to (e.message ?: "Wi-Fi scan failed")
        }
    }

    private suspend fun runLan(fixes: MutableList<Fix>): Pair<LanResult?, String?> {
        val link = env.localLink()
        if (link == null || !link.onWifi) {
            val msg = "Not connected to Wi-Fi. Join the hotel/rental Wi-Fi to check the devices on it."
            fixes += Fix("Join Wi-Fi", Settings.ACTION_WIFI_SETTINGS)
            _state.update { it.copy(lan = StepUi(StepState.SKIPPED, msg)) }
            return null to msg
        }
        _state.update { it.copy(lan = StepUi(StepState.RUNNING, "Listening for cameras…", 0f)) }
        return try {
            val result = env.withLink(link) {
                LanScanner().scan(
                    link.subnet,
                    onPhase = { p -> _state.update { it.copy(lan = it.lan.copy(detail = p)) } },
                    onProgress = { d, t -> _state.update { it.copy(lan = it.lan.copy(progress = d / t.toFloat())) } },
                )
            }
            val others = result.devices.count { !it.isGateway }
            val flagged = result.devices.count { it.level != com.roomsweep.app.core.Level.LOW }
            _state.update {
                it.copy(lan = StepUi(StepState.DONE, if (result.looksIsolated) "Only the router is visible (guest isolation)" else "$others devices, $flagged flagged"))
            }
            result to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(lan = StepUi(StepState.FAILED, e.message ?: "Network scan failed")) }
            null to (e.message ?: "Network scan failed")
        }
    }

    private suspend fun runBle(fixes: MutableList<Fix>): Pair<List<BleAssessment>?, String?> {
        val problem = bleScanner.problem()
        if (problem != null) {
            when (problem) {
                BleProblem.PERMISSION -> fixes += Fix("Allow Bluetooth", APP_SETTINGS)
                BleProblem.OFF -> fixes += Fix("Turn on Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS)
                BleProblem.LOCATION_OFF -> fixes += Fix("Turn on location", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                BleProblem.NO_BLUETOOTH -> Unit
            }
            _state.update { it.copy(ble = StepUi(StepState.SKIPPED, problem.message)) }
            return null to problem.message
        }
        _state.update { it.copy(ble = StepUi(StepState.RUNNING, "Listening for Bluetooth devices…", 0f)) }
        return try {
            val total = 15_000L
            val started = System.currentTimeMillis()
            val found = bleScanner.scan(total) { list ->
                val p = ((System.currentTimeMillis() - started) / total.toFloat()).coerceIn(0f, 1f)
                _state.update { it.copy(ble = it.ble.copy(detail = "${list.size} devices heard…", progress = p)) }
            }
            val list = BleAnalyzer.assessAll(found)
            val flagged = list.count { it.level != com.roomsweep.app.core.Level.LOW }
            _state.update { it.copy(ble = StepUi(StepState.DONE, "${list.size} devices, $flagged flagged")) }
            list to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(ble = StepUi(StepState.FAILED, e.message ?: "Bluetooth scan failed")) }
            null to (e.message ?: "Bluetooth scan failed")
        }
    }
}
