package com.roomsweep.app.wifi

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roomsweep.app.core.ApAssessment
import com.roomsweep.app.core.WifiApAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WifiUi(
    val problem: WifiProblem? = null,
    val scanning: Boolean = false,
    val list: List<ApAssessment> = emptyList(),
    val note: String? = null,
    val error: String? = null,
    val scanned: Boolean = false,
)

class WifiViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = WifiApScanner(app)
    private val _state = MutableStateFlow(WifiUi(problem = scanner.problem()))
    val state: StateFlow<WifiUi> = _state.asStateFlow()
    private var job: Job? = null

    fun refreshProblem() = _state.update { it.copy(problem = scanner.problem()) }

    fun scan() {
        if (job?.isActive == true) return
        val problem = scanner.problem()
        if (problem != null) {
            _state.update { it.copy(problem = problem) }
            return
        }
        _state.update { it.copy(problem = null, scanning = true, error = null) }
        job = viewModelScope.launch {
            try {
                val r = scanner.scan()
                _state.update { it.copy(scanning = false, scanned = true, list = WifiApAnalyzer.assessAll(r.aps), note = r.note) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(scanning = false, error = e.message ?: "Scan failed") }
            }
        }
    }
}
