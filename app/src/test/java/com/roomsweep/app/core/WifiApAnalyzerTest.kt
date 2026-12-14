package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiApAnalyzerTest {
    private val neutralMac = "3C:22:FB:00:00:01"
    private fun lvl(ssid: String, bssid: String = neutralMac, rssi: Int = -70, caps: String = "[WPA2-PSK-CCMP][ESS]") =
        WifiApAnalyzer.assess(ApObservation(ssid, bssid, rssi, 2412, caps)).level

    @Test fun cameraHotspotNamesAreHigh() {
        for (s in listOf("IPC-1234AB", "IPCAM_88", "HDWiFiCam_8a2", "hdwificampro", "MV12345678", "GW_AP_99812",
            "Living-Cam", "CAM_0042", "Garage Camera", "LookCam_123", "V380_8888", "ycc365-abc", "EZVIZ_C123456",
            "esp32-cam", "Tapo_Cam_1A2B")) {
            assertEquals(s, Level.HIGH, lvl(s))
        }
    }

    @Test fun ordinaryNamesAreLow() {
        for (s in listOf("Hilton Honors", "Campus WiFi", "Cameron's iPhone", "DIRECT-xy-HP OfficeJet", "Marriott_Guest",
            "AndroidAP_1234", "Scamp", "TPLink-ABC123", "ADVR-net", "MVP Lounge")) {
            assertEquals(s, Level.LOW, lvl(s))
        }
    }

    @Test fun iotSetupHotspotsAreMedium() {
        assertEquals(Level.MEDIUM, lvl("SmartLife-1A2B"))
        assertEquals(Level.MEDIUM, lvl("ESP_A1B2C3"))
        assertEquals(Level.MEDIUM, lvl("Home NVR"))
    }

    @Test fun bssidVendorDrivesRisk() {
        assertEquals(Level.HIGH, lvl("Hotel Guest", "BC:AD:28:01:02:03"))       // Hikvision radio
        assertEquals(Level.MEDIUM, lvl("TPLink-ABC123", "08:76:83:01:02:03"))   // AltoBeam: disguised spy cam
        assertEquals(Level.LOW, lvl("Some Network", "00:E0:4C:01:02:03", rssi = -80)) // Realtek far away
        assertEquals(Level.MEDIUM, lvl("", "00:E0:4C:01:02:03", rssi = -80))     // hidden + Realtek
        assertEquals(Level.MEDIUM, lvl("Some Network", "00:E0:4C:01:02:03", rssi = -55)) // Realtek very close
    }

    @Test fun openNetworkIsMentioned() {
        val a = WifiApAnalyzer.assess(ApObservation("IPC-1", neutralMac, -40, 2412, "[ESS]"))
        assertTrue(a.reasons.any { it.contains("Open network") })
    }

    @Test fun dedupesAndSorts() {
        val list = WifiApAnalyzer.assessAll(listOf(
            ApObservation("Hotel", "AA:00:00:00:00:01", -40),
            ApObservation("IPC-1", "AA:00:00:00:00:02", -80),
            ApObservation("IPC-1", "aa-00-00-00-00-02", -60),
            ApObservation("bad", "zz", -60),
        ))
        assertEquals(2, list.size)
        assertEquals("IPC-1", list[0].ap.ssid)
        assertEquals(-60, list[0].ap.rssi)
        assertEquals(1, WifiApAnalyzer.toFindings(list).size)
    }
}
