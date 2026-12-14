package com.roomsweep.app.bluetooth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roomsweep.app.core.BleAnalyzer
import com.roomsweep.app.core.BleAssessment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val SCAN_MS = 25_000L

data class BleUi(
    val problem: BleProblem? = null,
    val scanning: Boolean = false,
    val progress: Float = 0f,
    val list: List<BleAssessment> = emptyList(),
    val error: String? = null,
    val scanned: Boolean = false,
)

class BluetoothViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = BleScanner(app)
    private val _state = MutableStateFlow(BleUi(problem = scanner.problem()))
    val state: StateFlow<BleUi> = _state.asStateFlow()
    private var job: Job? = null

    fun refreshProblem() = _state.update { it.copy(problem = scanner.problem()) }

    fun start() {
        if (job?.isActive == true) return
        val problem = scanner.problem()
        if (problem != null) {
            _state.update { it.copy(problem = problem) }
            return
        }
        _state.update { BleUi(scanning = true) }
        job = viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            try {
                val found = scanner.scan(SCAN_MS) { list ->
                    val p = ((System.currentTimeMillis() - t0) / SCAN_MS.toFloat()).coerceIn(0f, 1f)
                    _state.update { it.copy(list = BleAnalyzer.assessAll(list), progress = p) }
                }
                _state.update { it.copy(scanning = false, scanned = true, list = BleAnalyzer.assessAll(found)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(scanning = false, error = e.message ?: "Scan failed") }
            }
        }
    }

    /** Stopping cancels the coroutine; [BleScanner.scan] always stops the radio scan in `finally`. */
    fun stop() {
        job?.cancel()
        _state.update { it.copy(scanning = false, scanned = true) }
    }
}
