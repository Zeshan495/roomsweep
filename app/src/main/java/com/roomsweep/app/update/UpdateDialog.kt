package com.roomsweep.app.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.OnResume
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.Signal

/** Shows the "new version available" popup on top of whatever screen is open. */
@Composable
fun UpdatePrompt(vm: UpdateViewModel = viewModel()) {
    val s by vm.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    OnResume { vm.onResume(ctx) }

    val info = s.info ?: return
    if (s.dismissed) return
    val size = info.sizeBytes?.let { " (%.1f MB)".format(it / 1_048_576.0) } ?: ""

    when (s.stage) {
        UpdateStage.OFFER -> AlertDialog(
            onDismissRequest = vm::later,
            containerColor = Panel,
            title = { Text("New version available", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("RoomSweep ${info.version} is ready$size. You have ${s.installed}.")
                    if (info.notes.isNotBlank()) Text(info.notes, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.startUpdate(ctx) }) { Text("Update", color = Signal, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = vm::later) { Text("Later", color = Muted) } },
        )

        UpdateStage.DOWNLOADING -> AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnClickOutside = false),
            containerColor = Panel,
            title = { Text("Downloading update", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val p = s.progress
                    if (p == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Signal, trackColor = PanelHi)
                        Text("RoomSweep ${info.version}…", color = Muted)
                    } else {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = Signal, trackColor = PanelHi)
                        Text("RoomSweep ${info.version} — ${(p * 100).toInt()}%", color = Muted)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::cancelDownload) { Text("Cancel", color = Muted) } },
        )

        UpdateStage.NEEDS_PERMISSION -> AlertDialog(
            onDismissRequest = vm::later,
            containerColor = Panel,
            title = { Text("One-time permission", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "To install updates, Android needs you to allow RoomSweep to install apps. " +
                        "On the next screen, turn on \"Allow from this source\", then come back — the update installs right away.",
                )
            },
            confirmButton = {
                TextButton(onClick = { runCatching { ctx.startActivity(vm.permissionIntent()) } }) {
                    Text("Open settings", color = Signal, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = vm::later) { Text("Later", color = Muted) } },
        )

        UpdateStage.INSTALLING -> AlertDialog(
            onDismissRequest = vm::later,
            containerColor = Panel,
            title = { Text("Almost done", fontWeight = FontWeight.Bold) },
            text = { Text("Tap \"Update\" or \"Install\" on Android's screen. RoomSweep restarts with version ${info.version}.") },
            confirmButton = {
                TextButton(onClick = { vm.tryInstall(ctx) }) { Text("Show installer again", color = Signal) }
            },
            dismissButton = { TextButton(onClick = vm::later) { Text("Close", color = Muted) } },
        )

        UpdateStage.KEY_MISMATCH -> AlertDialog(
            onDismissRequest = vm::later,
            containerColor = Panel,
            title = { Text("One-time reinstall needed", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Your current RoomSweep was built before automatic updates existed, so Android won't install " +
                        "the new version over it. Uninstall this version, then download ${info.version} from the " +
                        "release page. After that, updates install directly from this popup.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text("Open release page", color = Signal, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { runCatching { ctx.startActivity(vm.uninstallIntent()) } }) { Text("Uninstall", color = Muted) }
            },
        )

        UpdateStage.FAILED -> AlertDialog(
            onDismissRequest = vm::later,
            containerColor = Panel,
            title = { Text("Update didn't finish", fontWeight = FontWeight.Bold) },
            text = { Text(s.error ?: "Something went wrong.") },
            confirmButton = { TextButton(onClick = { vm.startUpdate(ctx) }) { Text("Try again", color = Signal) } },
            dismissButton = { TextButton(onClick = vm::later) { Text("Later", color = Muted) } },
        )
    }
}
