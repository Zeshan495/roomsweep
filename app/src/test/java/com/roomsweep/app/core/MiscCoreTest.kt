package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiscCoreTest {
    @Test fun magnetBaselineAndRotationInvariance() {
        val m = MagnetMeter(warmupSamples = 5)
        repeat(5) { m.onSample(30f, 20f, -30f) }
        assertTrue(m.baseline != null)
        // Same magnitude, different orientation: no change.
        repeat(20) { m.onSample(-30f, 30f, 20f) }
        assertTrue(m.delta < 0.5f)
        assertEquals(Level.LOW, m.level)
        // A magnet nearby.
        repeat(30) { m.onSample(90f, 60f, -40f) }
        assertEquals(Level.HIGH, m.level)
        m.recalibrate()
        assertTrue(m.delta < 0.5f)
        m.onSample(Float.NaN, 0f, 0f)
        assertTrue(!m.strength.isNaN())
        assertNull(MagnetMeter.beepInterval(5f))
        assertEquals(70L, MagnetMeter.beepInterval(100f))
        assertEquals(520L, MagnetMeter.beepInterval(20f))
    }

    @Test fun bleRules() {
        fun lvl(o: BleObservation) = BleAnalyzer.assess(o).level
        assertEquals(Level.HIGH, lvl(BleObservation("AA", "V380-12345", -80)))
        assertEquals(Level.HIGH, lvl(BleObservation("AA", "Mini Cam", -80)))
        assertEquals(Level.LOW, lvl(BleObservation("AA", "Cameron's AirPods", -40, setOf(0x004C))))
        assertEquals(Level.LOW, lvl(BleObservation("AA", "Campfire speaker", -40)))
        assertEquals(Level.MEDIUM, lvl(BleObservation("AA", null, -60, setOf(0x07D0))))   // Tuya, close
        assertEquals(Level.LOW, lvl(BleObservation("AA", null, -90, setOf(0x07D0))))      // Tuya, far
        assertEquals(Level.MEDIUM, lvl(BleObservation("AA", null, -60, emptySet(), setOf(0xFD50))))
        assertEquals(Level.HIGH, lvl(BleObservation("AA", null, -85, emptySet(), setOf(0xFE91))))
        assertEquals("Apple device", BleAnalyzer.assess(BleObservation("AA", null, -40, setOf(0x004C))).kind)
        val sorted = BleAnalyzer.assessAll(listOf(BleObservation("A", "x", -30), BleObservation("B", "spy cam", -90)))
        assertEquals("B", sorted[0].obs.address)
    }

    @Test fun roomReport() {
        val wifi = WifiApAnalyzer.assessAll(listOf(ApObservation("IPC-1", "AA:00:00:00:00:02", -50), ApObservation("Hotel", "AA:00:00:00:00:03", -50)))
        val lan = LanResult(emptyList(), 253, listOf("isolated"), true)
        val r = RoomReport.build(wifi, null, lan, null, null, "Bluetooth is off")
        assertEquals(Level.HIGH, r.overall)
        assertEquals("1 likely camera signal found", r.headline)
        assertEquals(3, r.checks.size)
        assertTrue(!r.checks[2].ran)
        assertEquals("Bluetooth is off", r.checks[2].note)
        assertEquals("isolated", r.checks[1].note)
        val clean = RoomReport.build(emptyList(), null, null, "No Wi-Fi", emptyList(), null)
        assertEquals(Level.LOW, clean.overall)
        assertTrue(clean.headline.startsWith("No camera signals"))
        assertEquals("No automatic check could run", RoomReport.build(null, null, null, null, null, null).headline)
        assertEquals("very close (same room)", proximity(-45))
    }
}
