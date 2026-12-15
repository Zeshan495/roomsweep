package com.roomsweep.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.PrimaryButton
import com.roomsweep.app.ui.SecondaryButton
import com.roomsweep.app.ui.Signal

/** Installed version, with "Check for updates" or "Update to x.y.z" right in the app. */
@Composable
fun AppVersionCard(vm: UpdateViewModel, modifier: Modifier = Modifier) {
    val s by vm.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val info = s.info
    val downloading = s.stage == UpdateStage.DOWNLOADING

    InfoPanel(modifier, accent = if (info != null) Signal else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("RoomSweep", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("v${s.installed}", color = Muted, fontSize = 14.sp)
        }
        when {
            downloading -> {
                val p = s.progress
                Text(
                    "Downloading version ${info?.version}" + (p?.let { " — ${(it * 100).toInt()}%" } ?: "…"),
                    color = Signal, fontSize = 14.sp,
                )
            }
            info != null -> {
                Text("Version ${info.version} is available", color = Signal, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                PrimaryButton("Update to ${info.version}", { vm.updateNow(ctx) })
            }
            else -> {
                if (s.checking) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Signal, strokeWidth = 2.dp)
                        Text("Checking for updates…", color = Muted, fontSize = 14.sp)
                    }
                } else {
                    SecondaryButton("Check for updates", vm::checkNow)
                }
            }
        }
        s.checkMessage?.let { m ->
            if (info == null || !m.startsWith("Version ${info.version} is available")) {
                val color = when {
                    m.startsWith("You're up to date") -> Signal
                    m.contains("being prepared") -> Amber
                    else -> Danger
                }
                Text(m, color = color, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
}
