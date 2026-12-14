package com.roomsweep.app.network

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roomsweep.app.core.LanDevice
import com.roomsweep.app.core.LanScanner
import com.roomsweep.app.net.LocalLink
import com.roomsweep.app.net.NetworkEnv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NetworkUiState(
    val link: LocalLink? = null,
    val running: Boolean = false,
    val finished: Boolean = false,
    val phase: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val devices: List<LanDevice> = emptyList(),
    val notes: List<String> = emptyList(),
    val error: String? = null,
)

class NetworkViewModel(app: Application) : AndroidViewModel(app) {
    private val env = NetworkEnv(app)
    private val _state = MutableStateFlow(NetworkUiState(link = env.localLink()))
    val state: StateFlow<NetworkUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun refreshLink() {
        if (job?.isActive != true) _state.update { it.copy(link = env.localLink()) }
    }

    fun start() {
        if (job?.isActive == true) return
        val link = env.localLink()
        if (link == null || !link.onWifi) {
            _state.value = NetworkUiState(link = link, error = "Connect to the hotel / rental Wi-Fi first, then scan.")
            return
        }
        _state.value = NetworkUiState(link = link, running = true)
        job = viewModelScope.launch {
            try {
                val result = env.withLink(link) {
                    LanScanner().scan(
                        link.subnet,
                        onPhase = { p -> _state.update { it.copy(phase = p) } },
                        onProgress = { d, t -> _state.update { it.copy(done = d, total = t) } },
                        onDevice = { dev ->
                            _state.update { s ->
                                s.copy(devices = (s.devices.filter { it.ip != dev.ip } + dev)
                                    .sortedWith(compareBy<LanDevice>({ it.level.ordinal }, { LanScanner.ipKey(it.ip) })))
                            }
                        },
                    )
                }
                _state.update { it.copy(running = false, finished = true, devices = result.devices, notes = result.notes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, error = e.message ?: "Scan failed") }
            }
        }
    }

    fun stop() {
        job?.cancel()
        _state.update { it.copy(running = false, finished = true, notes = listOf("Scan stopped early — results are incomplete.")) }
    }
}
