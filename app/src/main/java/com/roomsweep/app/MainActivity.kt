package com.roomsweep.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.roomsweep.app.core.FindTarget
import com.roomsweep.app.core.TargetKind
import com.roomsweep.app.find.FindItScreen
import com.roomsweep.app.update.UpdatePrompt
import com.roomsweep.app.update.AppVersionCard
import com.roomsweep.app.update.UpdateViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roomsweep.app.diag.CrashReportPrompt
import com.roomsweep.app.diag.DiagnosticsScreen
import com.roomsweep.app.bluetooth.BluetoothScreen
import com.roomsweep.app.camera.CameraFinderScreen
import com.roomsweep.app.camera.FinderMode
import com.roomsweep.app.network.NetworkScreen
import com.roomsweep.app.scan.FullScanScreen
import com.roomsweep.app.sensors.MagnetScreen
import com.roomsweep.app.ui.ChecklistScreen
import com.roomsweep.app.ui.HomeScreen
import com.roomsweep.app.ui.RoomSweepTheme
import com.roomsweep.app.wifi.WifiScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RoomSweepTheme {
                AppNav()
            }
        }
    }
}

object Routes {
    const val HOME = "home"
    const val FULL_SCAN = "full_scan"
    const val WIFI = "wifi"
    const val NETWORK = "network"
    const val LENS = "lens"
    const val IR = "ir"
    const val MAGNET = "magnet"
    const val BLUETOOTH = "bluetooth"
    const val CHECKLIST = "checklist"
    const val DIAGNOSTICS = "diagnostics"
    const val FIND = "find/{kind}/{id}?name={name}&ports={ports}"

    fun find(t: FindTarget): String =
        "find/${t.kind.name}/${Uri.encode(t.id)}?name=${Uri.encode(t.name)}&ports=${t.ports.joinToString(",")}"
}

/** Navigates without stacking duplicate screens when a button is tapped twice. */
private fun NavHostController.openSingle(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) { launchSingleTop = true }
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    // Ignore back taps while a pop is already in progress (prevents a blank screen on double tap).
    val back: () -> Unit = { if (nav.previousBackStackEntry != null) nav.popBackStack() }
    val open: (String) -> Unit = { nav.openSingle(it) }
    // One update state for the whole app (activity-scoped), shared by the popup and the version cards.
    val updates: UpdateViewModel = viewModel()
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { HomeScreen(onOpen = open, footer = { AppVersionCard(updates) }) }
        composable(Routes.FULL_SCAN) { FullScanScreen(onBack = back, onOpen = open) }
        composable(Routes.WIFI) { WifiScreen(onBack = back, onOpen = open) }
        composable(Routes.NETWORK) { NetworkScreen(onBack = back, onOpen = open) }
        composable(Routes.LENS) { CameraFinderScreen(mode = FinderMode.LENS, onBack = back) }
        composable(Routes.IR) { CameraFinderScreen(mode = FinderMode.INFRARED, onBack = back) }
        composable(Routes.MAGNET) { MagnetScreen(onBack = back) }
        composable(Routes.BLUETOOTH) { BluetoothScreen(onBack = back, onOpen = open) }
        composable(Routes.CHECKLIST) { ChecklistScreen(onBack = back) }
        composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(onBack = back, header = { AppVersionCard(updates) }) }
        composable(
            Routes.FIND,
            arguments = listOf(
                navArgument("kind") { type = NavType.StringType },
                navArgument("id") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; defaultValue = "" },
                navArgument("ports") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val args = entry.arguments
            val kind = runCatching { TargetKind.valueOf(args?.getString("kind").orEmpty()) }.getOrDefault(TargetKind.LAN)
            val target = FindTarget(
                kind = kind,
                id = args?.getString("id").orEmpty(),
                name = args?.getString("name").orEmpty().ifBlank { "Device" },
                ports = args?.getString("ports").orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() },
            )
            FindItScreen(target = target, onBack = back, onOpen = open)
        }
    }
    // Checks GitHub for a newer version every time the app is opened and offers to install it.
    UpdatePrompt(updates)
    // After a crash: offer to report it (only if the user chooses).
    CrashReportPrompt()
}
