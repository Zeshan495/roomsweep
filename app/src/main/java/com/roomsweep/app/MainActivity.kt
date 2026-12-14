package com.roomsweep.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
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
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { HomeScreen(onOpen = open) }
        composable(Routes.FULL_SCAN) { FullScanScreen(onBack = back, onOpen = open) }
        composable(Routes.WIFI) { WifiScreen(onBack = back) }
        composable(Routes.NETWORK) { NetworkScreen(onBack = back) }
        composable(Routes.LENS) { CameraFinderScreen(mode = FinderMode.LENS, onBack = back) }
        composable(Routes.IR) { CameraFinderScreen(mode = FinderMode.INFRARED, onBack = back) }
        composable(Routes.MAGNET) { MagnetScreen(onBack = back) }
        composable(Routes.BLUETOOTH) { BluetoothScreen(onBack = back) }
        composable(Routes.CHECKLIST) { ChecklistScreen(onBack = back) }
    }
}
