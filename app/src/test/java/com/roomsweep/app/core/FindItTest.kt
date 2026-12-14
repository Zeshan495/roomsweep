package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindItTest {

    @Test
    fun walkingCloserReadsWarmerAndHotter() {
        val t = SignalTracker()
        listOf(-80, -79, -81, -80, -80).forEach(t::add)
        val farHeat = t.heat
        listOf(-74, -70, -66, -62, -58, -55).forEach(t::add)
        assertEquals(Trend.WARMER, t.trend)
        assertTrue(t.heat > farHeat)
        assertTrue(t.beepIntervalMs() < 1000)
    }

    @Test
    fun walkingAwayReadsColder() {
        val t = SignalTracker()
        listOf(-50, -51, -50, -52, -50, -58, -62, -66, -70, -72).forEach(t::add)
        assertEquals(Trend.COLDER, t.trend)
    }

    @Test
    fun singleSpikeIsIgnoredByMedian() {
        val t = SignalTracker()
        listOf(-70, -71, -70, -70, -45, -70, -71).forEach(t::add)
        assertEquals(Trend.STEADY, t.trend)
        assertTrue(t.best!! <= -69) // the -45 spike never became the "best"
    }

    @Test
    fun junkReadingsDropped() {
        val t = SignalTracker()
        t.add(0); t.add(127); t.add(-200)
        assertEquals(0, t.readings)
        assertEquals(Trend.UNKNOWN, t.trend)
        assertEquals(0f, t.heat)
    }

    @Test
    fun heatAndBeepBounds() {
        val t = SignalTracker()
        repeat(5) { t.add(-30) }
        assertEquals(1f, t.heat)
        assertEquals(100L, t.beepIntervalMs())
        t.reset()
        repeat(5) { t.add(-100) }
        assertEquals(0f, t.heat)
        assertEquals(1400L, t.beepIntervalMs())
    }

    @Test
    fun distanceHints() {
        assertTrue(SignalTracker.distanceHint(-40.0).contains("1 m"))
        assertTrue(SignalTracker.distanceHint(-85.0).contains("Far"))
        assertTrue(SignalTracker.distanceHint(null).contains("Waiting"))
    }

    @Test
    fun reachabilityNeedsSeveralMissesToGoOffline() {
        val r = ReachabilityTracker(missesToOffline = 3)
        assertTrue(r.add(true, 1000))
        assertEquals(Reach.ONLINE, r.state)
        assertFalse(r.add(false, 2000))
        assertFalse(r.add(false, 3000))
        assertEquals(Reach.ONLINE, r.state)
        assertTrue(r.add(false, 4000))
        assertEquals(Reach.OFFLINE, r.state)
        assertEquals(1000L, r.lastSeenMs)
        assertTrue(r.add(true, 9000))
        assertEquals(listOf(Reach.ONLINE, Reach.OFFLINE, Reach.ONLINE), r.events.map { it.state })
        assertEquals(4000L, r.events[1].atMs)
    }

    @Test
    fun deviceNeverSeenGoesOfflineAfterMisses() {
        val r = ReachabilityTracker(missesToOffline = 2)
        r.add(false, 1); r.add(false, 2)
        assertEquals(Reach.OFFLINE, r.state)
        assertEquals(null, r.lastSeenMs)
    }
}

class ShareTextTest {
    @Test
    fun reportTextListsFindingsAndChecks() {
        val r = RoomReport(
            findings = listOf(
                Finding(Source.WIFI_AP, Level.HIGH, "IPC-8821", "aa:bb:cc:dd:ee:ff · -48 dBm", listOf("Camera hotspot name")),
            ),
            checks = listOf(CheckStatus(Source.WIFI_AP, true, "12 networks checked, 1 flagged")),
        )
        val t = r.toShareText("2026-12-14 20:30", "Hotel room 412")
        assertTrue(t.contains("Hotel room 412"))
        assertTrue(t.contains("[LIKELY CAMERA] IPC-8821"))
        assertTrue(t.contains("- Camera hotspot name"))
        assertTrue(t.contains("12 networks checked"))
        val empty = RoomReport(emptyList(), emptyList()).toShareText("x")
        assertTrue(empty.contains("No camera signals"))
    }
}
