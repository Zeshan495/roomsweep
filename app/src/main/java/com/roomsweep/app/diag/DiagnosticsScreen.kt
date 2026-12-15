package com.roomsweep.app.diag

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.roomsweep.app.core.DeviceFacts
import com.roomsweep.app.core.Diagnostics
import com.roomsweep.app.core.Signatures
import com.roomsweep.app.scan.BaselineStore
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.OnResume
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PrimaryButton
import com.roomsweep.app.ui.SecondaryButton
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen(onBack: () -> Unit, header: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    OnResume { refresh++ }
    val facts = remember(refresh) { gatherFacts(ctx) }
    val checks = remember(facts) { Diagnostics.checks(facts) }
    val report = remember(facts) { Diagnostics.report(facts, ::fmt) }

    ToolScaffold("Phone check", onBack) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { header() }
            item {
                Text(
                    "${facts.device} · Android ${facts.android} · RoomSweep ${facts.appVersion}",
                    color = Muted, fontSize = 13.sp,
                )
            }
            items(checks) { c ->
                InfoPanel(accent = if (c.ok) Signal else Amber) {
                    Row {
                        Text(if (c.ok) "✓  " else "!  ", color = if (c.ok) Signal else Amber, fontWeight = FontWeight.Bold)
                        Column {
                            Text(c.label, fontWeight = FontWeight.SemiBold)
                            Text(c.detail, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                    }
                }
            }
            item {
                Text(
                    "Detection rules: built-in + ${facts.signatureRules} downloaded (v${facts.signaturesVersion}) · " +
                        "Check-in snapshot: " + (facts.baselineTakenAt?.let(::fmt) ?: "none"),
                    color = Muted, fontSize = 12.sp,
                )
            }
            item { SectionLabel("Test the lens finder", Modifier.padding(top = 8.dp)) }
            item {
                InfoPanel(accent = Signal) {
                    Text(
                        "1. Turn the lights off. Put another phone or a laptop 1–2 m away with its camera facing you.\n" +
                            "2. Open the lens finder (Blink on) and aim at that camera for 3 seconds — a red circle should appear on its lens.\n" +
                            "3. Take a small step sideways while keeping it in view — the circle should become a solid \"LENS?\" marker.\n" +
                            "4. Aim at a lamp or a TV standby light — it should get an amber ring, never red.\n" +
                            "If any step doesn't behave like this on your phone, report it below with what you saw.",
                        color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                    )
                }
            }
            item {
                PrimaryButton("Report a problem on GitHub", {
                    openUrl(ctx, Diagnostics.githubIssueUrl("Problem on ${facts.device}", report + "\n\nWhat happened:\n"))
                })
            }
            item { SecondaryButton("Share this phone check", { share(ctx, "RoomSweep phone check", report) }) }
            item {
                SecondaryButton("Copy to clipboard", {
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("RoomSweep phone check", report))
                    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                })
            }
            item { Text(" ", modifier = Modifier.padding(bottom = 16.dp)) }
        }
    }
}

/** On the launch after a crash, offers to report it. Nothing leaves the phone unless the user chooses to. */
@Composable
fun CrashReportPrompt() {
    val ctx = LocalContext.current
    var crash by remember { mutableStateOf(CrashLog.pending(ctx)) }
    val text = crash ?: return
    fun done() {
        CrashLog.clear(ctx)
        crash = null
    }
    AlertDialog(
        onDismissRequest = ::done,
        containerColor = Panel,
        title = { Text("RoomSweep closed unexpectedly", fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "Sorry about that. Sending the error report helps fix it for your phone. It contains only technical " +
                    "details (phone model, Android version, where the app failed) — no scan results or personal data.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                openUrl(ctx, Diagnostics.githubIssueUrl("Crash on ${CrashLog.deviceName()}", "```\n$text\n```\n\nWhat were you doing when it happened?\n"))
                done()
            }) { Text("Report on GitHub", color = Signal, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { share(ctx, "RoomSweep crash report", text); done() }) { Text("Share…", color = Muted) }
                TextButton(onClick = ::done) { Text("Dismiss", color = Muted) }
            }
        },
    )
}
