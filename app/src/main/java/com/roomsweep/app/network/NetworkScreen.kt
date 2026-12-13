package com.roomsweep.app.network

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Chip
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.Ink
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NetworkUiState(
    val info: NetInfo? = null,
    val running: Boolean = false,
    val finished: Boolean = false,
    val phase: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val devices: List<Device> = emptyList(),
    val error: String? = null,
)

class NetworkViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = NetworkScanner(app)
    private val _state = MutableStateFlow(NetworkUiState(info = scanner.netInfo()))
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _state.value = NetworkUiState(info = scanner.netInfo(), running = true)
        job = viewModelScope.launch {
            try {
                scanner.scan(
                    onPhase = { p -> _state.update { it.copy(phase = p) } },
                    onProgress = { d, t -> _state.update { it.copy(done = d, total = t) } },
                    onDevice = { dev ->
                        _state.update { s ->
                            s.copy(devices = (s.devices.filter { it.ip != dev.ip } + dev)
                                .sortedWith(compareBy<Device>({ it.risk.ordinal }, { ipKey(it.ip) })))
                        }
                    },
                )
                _state.update { it.copy(running = false, finished = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, error = e.message ?: "Scan failed") }
            }
        }
    }

    fun stop() {
        job?.cancel()
        _state.update { it.copy(running = false, finished = true) }
    }

    private fun ipKey(ip: String): Long =
        ip.split('.').fold(0L) { acc, p -> acc * 256 + (p.toLongOrNull() ?: 0L) }
}

@Composable
fun NetworkScreen(onBack: () -> Unit, vm: NetworkViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val high = s.devices.count { it.risk == Risk.HIGH }
    val medium = s.devices.count { it.risk == Risk.MEDIUM }

    ToolScaffold("Wi-Fi camera scan", onBack) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val info = s.info
                InfoPanel(accent = if (info?.onWifi == true) Signal else Amber) {
                    if (info == null) {
                        Text("Not connected", fontWeight = FontWeight.SemiBold)
                        Text("Join the hotel Wi-Fi first, then scan.", color = Muted, fontSize = 14.sp)
                    } else {
                        Text(
                            if (info.onWifi) "Connected to Wi-Fi" else "Not on Wi-Fi — results will be empty",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Your phone: ${info.ip}/${info.prefix}  ·  router: ${info.gateway ?: "unknown"}\n" +
                                "Will check ${info.hostsToScan} addresses for camera services.",
                            color = Muted, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            item {
                if (s.running) {
                    OutlinedButton(onClick = vm::stop, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Stop scan")
                    }
                } else {
                    Button(
                        onClick = vm::start,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Signal, contentColor = Ink),
                    ) {
                        Text(if (s.finished) "Scan again" else "Start scan", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (s.running || s.finished) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val frac = if (s.total == 0) 0f else s.done / s.total.toFloat()
                        LinearProgressIndicator(
                            progress = { if (s.finished) 1f else frac },
                            modifier = Modifier.fillMaxWidth(),
                            color = Signal,
                        )
                        Text(
                            if (s.running) "${s.phase}  ${s.done}/${s.total}" else "Scan complete",
                            color = Muted, fontSize = 13.sp,
                        )
                    }
                }
            }

            s.error?.let { err ->
                item { InfoPanel(accent = Danger) { Text(err) } }
            }

            if (s.finished && s.error == null) {
                item {
                    val (title, body, color) = when {
                        high > 0 -> Triple(
                            "$high device(s) look like cameras",
                            "Find where they are: unplug suspicious items one by one and re-scan. Report anything you can't explain to the front desk.",
                            Danger,
                        )
                        medium > 0 -> Triple(
                            "$medium device(s) worth checking",
                            "Not proof of a camera, but these run services cameras often use.",
                            Amber,
                        )
                        else -> Triple(
                            "No camera-like devices found on this network",
                            "Good sign — but a camera can sit on a separate network, record to an SD card, or use mobile data. Do the other checks too.",
                            Signal,
                        )
                    }
                    InfoPanel(accent = color) {
                        Text(title, fontWeight = FontWeight.SemiBold, color = color)
                        Text(body, color = Muted, fontSize = 14.sp)
                    }
                }
            }

            if (s.devices.isNotEmpty()) {
                item { SectionLabel("${s.devices.size} devices found") }
                items(s.devices, key = { it.ip }) { DeviceCard(it) }
            }

            item {
                InfoPanel(Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                    Text("Good to know", fontWeight = FontWeight.SemiBold)
                    Text(
                        "• Many hotels isolate guests from each other on Wi-Fi, so you may only see the router.\n" +
                            "• Also open your phone's Wi-Fi list: networks named like IPC-…, HDWiFiCam, CAM_…, MV-…, Yoosee or V380 are often a camera's own hotspot.\n" +
                            "• Only scan networks you're a guest on. The scan only talks to devices on your local network.",
                        color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(d: Device) {
    val color = when (d.risk) {
        Risk.HIGH -> Danger
        Risk.MEDIUM -> Amber
        Risk.LOW -> Signal
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.ip, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Chip(
                when (d.risk) {
                    Risk.HIGH -> "HIGH RISK"
                    Risk.MEDIUM -> "CHECK"
                    Risk.LOW -> "LOW"
                },
                color,
            )
        }
        Text(d.label, color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        if (d.openPorts.isNotEmpty()) {
            Text(
                d.openPorts.joinToString("\n") { (p, what) -> "port $p · $what" },
                color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            )
        }
        d.evidence.forEach { Text("• $it", fontSize = 13.sp, lineHeight = 18.sp) }
    }
}
