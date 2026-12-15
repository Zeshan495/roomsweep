package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniJsonTest {
    @Test fun roundTrip() {
        val v = linkedMapOf(
            "s" to "quote \" backslash \\ newline \n tab \t unicode é ☃",
            "n" to 42L, "d" to 1.5, "b" to true, "z" to null,
            "a" to listOf(1L, "x", listOf<Any?>(), mapOf<String, Any?>()),
        )
        val parsed = MiniJson.parse(MiniJson.stringify(v))
        assertEquals(v, parsed)
    }

    @Test fun parsesEscapesAndWhitespace() {
        val p = MiniJson.parse(" { \"k\" : [ \"\\u0041\\/b\" , -3 , 2.5e2 ] } ").obj()
        assertEquals(listOf("A/b", -3L, 250.0), p["k"])
    }

    @Test fun rejectsGarbage() {
        for (bad in listOf("", "{", "[1,]", "{\"a\" 1}", "tru", "\"open", "{} x")) {
            try {
                MiniJson.parse(bad); throw AssertionError("accepted: $bad")
            } catch (e: MiniJson.ParseException) { /* expected */ }
        }
    }
}

class SignaturesTest {
    @Test fun parsesAndSkipsBadEntries() {
        val json = """
            {"version": 4,
             "ssid": [ {"pattern": "^newcam-\\d+", "level": "HIGH", "why": "test cam"},
                       {"pattern": "(", "level": "HIGH"},
                       {"pattern": "x", "level": "BOGUS"} ],
             "oui": [ {"prefix": "AA:BB:CC", "vendor": "Test Cams", "category": "CAMERA"},
                      {"prefix": "XYZ", "vendor": "bad", "category": "CAMERA"} ],
             "ble": ["zzspy", "("] }
        """
        val s = SignatureSet.parse(json)!!
        assertEquals(4, s.version)
        assertEquals(1, s.ssidRules.size)
        assertEquals(1, s.ouis.size)
        assertNotNull(s.bleName)
        assertNull(SignatureSet.parse("not json"))
    }

    @Test fun downloadedRulesExtendBuiltIns() {
        val before = WifiApAnalyzer.matchSsid("NEWCAM-123")
        assertNull(before)
        try {
            Signatures.current = SignatureSet.parse(
                """{"ssid":[{"pattern":"^newcam-\\d+","level":"HIGH","why":"test cam"}],
                    "oui":[{"prefix":"0A1B2C","vendor":"Test Cams","category":"CAMERA"}],
                    "ble":["zzspy"]}"""
            )!!
            assertEquals("test cam", WifiApAnalyzer.matchSsid("NEWCAM-123")?.why)
            // 0x0A has the locally-administered bit set; use a universal prefix instead.
            Signatures.current = SignatureSet.parse(
                """{"oui":[{"prefix":"081B2C","vendor":"Test Cams","category":"CAMERA"}]}"""
            )!!
            assertEquals("Test Cams", Oui.lookup("08:1B:2C:00:11:22")?.vendor)
            Signatures.current = SignatureSet.parse("""{"ble":["zzspy"]}""")!!
            assertEquals(Level.HIGH, BleAnalyzer.assess(BleObservation("11:22:33:44:55:66", "ZZSPY-01", -60)).level)
        } finally {
            Signatures.current = SignatureSet.EMPTY
        }
    }
}

class SweepTest {
    private fun rec(vararg done: SweepStep) = RoomRecord("r1", 1_000L, "Hotel Blue", "412", stepsDone = done.toSet())

    @Test fun verdicts() {
        assertEquals(VerdictLevel.INCOMPLETE, rec(SweepStep.AUTO_SCAN).verdict().level)
        val full = rec(*SweepStep.entries.toTypedArray()).copy(checklistDone = 18, checklistTotal = 18)
        assertEquals(100, full.coverage)
        assertEquals(VerdictLevel.LOOKS_CLEAN, full.verdict().level)
        assertEquals(VerdictLevel.CHECK, full.copy(lensPossible = 1).verdict().level)
        assertEquals(VerdictLevel.CAMERA_LIKELY, full.copy(lensConfirmed = 1).verdict().level)
        val hi = SavedFinding(Source.WIFI_AP, Level.HIGH, "IPC-1", "x", emptyList())
        assertEquals(VerdictLevel.CAMERA_LIKELY, rec(SweepStep.AUTO_SCAN).copy(findings = listOf(hi)).verdict().level)
        val withRecheck = full.copy(rechecks = listOf(Recheck(5L, listOf("New since check-in: X"))))
        assertEquals(VerdictLevel.CHECK, withRecheck.verdict().level)
    }

    @Test fun skippingInfraredStillCountsAsCovered() {
        val r = rec(SweepStep.AUTO_SCAN, SweepStep.LENS, SweepStep.CHECKLIST)
            .copy(stepsSkipped = setOf(SweepStep.INFRARED), checklistDone = 9, checklistTotal = 18)
        assertEquals(35 + 35 + 10 + 10, r.coverage)
        assertEquals(VerdictLevel.LOOKS_CLEAN, r.verdict().level)
    }

    @Test fun jsonRoundTrip() {
        val r = RoomRecord(
            id = "abc", createdAt = 1734240000000, place = "Hotel \"Blue\"", room = "412", finishedAt = 1734241000000,
            findings = listOf(SavedFinding(Source.NETWORK, Level.MEDIUM, "Cam?", "192.168.1.5", listOf("port 554 open"))),
            autoScanSummary = "3 checks ran",
            stepsDone = setOf(SweepStep.AUTO_SCAN, SweepStep.LENS), stepsSkipped = setOf(SweepStep.INFRARED),
            lensConfirmed = 1, lensPossible = 2, irPoints = 0, checklistDone = 4, checklistTotal = 18,
            photos = listOf("content://media/external/images/media/12"),
            baseline = Baseline(5L, mapOf("AA:BB:CC:DD:EE:FF" to "HotelWiFi"), mapOf("192.168.1.1" to "Router"), false),
            rechecks = listOf(Recheck(9L, listOf("New since check-in: IPC-9"))),
        )
        assertEquals(r, RoomRecord.fromJson(r.toJson()))
        assertNull(RoomRecord.fromJson("{}"))
        assertNull(RoomRecord.fromJson("garbage"))
    }

    @Test fun newDevicesSinceCheckIn() {
        fun ap(ssid: String, bssid: String, rssi: Int) = WifiApAnalyzer.assess(ApObservation(ssid, bssid, rssi))
        val base = Baseline(1L, mapOf("00:11:22:33:44:55" to "HotelWiFi"), mapOf("10.0.0.1" to "Router"), lanIsolated = false)
        val now = listOf(
            ap("HotelWiFi", "00:11:22:33:44:55", -50),   // known
            ap("Neighbour", "00:11:22:33:44:66", -85),   // new but far and harmless: ignored
            ap("IPC-7781", "00:11:22:33:44:77", -45),    // new camera hotspot
        )
        val found = RoomRecord.newSince(base, now, null)
        assertEquals(1, found.size)
        assertEquals(Level.HIGH, found[0].level)
        assertTrue(found[0].title.contains("IPC-7781"))
        assertTrue(found[0].reasons[0].contains("wasn't there"))
    }

    @Test fun shareTextMentionsEverything() {
        val r = rec(SweepStep.AUTO_SCAN, SweepStep.LENS).copy(
            lensConfirmed = 1, photos = listOf("u1", "u2"),
            rechecks = listOf(Recheck(7L, emptyList())),
        )
        val t = r.shareText { "T$it" }
        assertTrue(t.contains("Hotel Blue · Room 412"))
        assertTrue(t.contains("POSSIBLE HIDDEN CAMERA FOUND"))
        assertTrue(t.contains("Lens finder: done — 1 confirmed"))
        assertTrue(t.contains("Night-vision finder: not done"))
        assertTrue(t.contains("T7: nothing new"))
        assertTrue(t.contains("2 evidence photos"))
    }
}

class BaselineAndDiagnosticsTest {
    private fun ap(ssid: String, bssid: String, rssi: Int) = WifiApAnalyzer.assess(ApObservation(ssid, bssid, rssi))

    @Test fun baselineRoundTripsAndExpires() {
        val b = Baseline(1_000L, mapOf("AA:BB:CC:00:00:01" to "Hotel"), mapOf("192.168.1.9" to "TV"), false)
        val back = baselineFromJson(b.toJson())!!
        assertEquals(b, back)
        org.junit.Assert.assertFalse(b.isStale(1_000L + 60_000))
        org.junit.Assert.assertTrue(b.isStale(1_000L + BASELINE_MAX_AGE_MS + 1))
        org.junit.Assert.assertNull(baselineFromJson("not json"))
    }

    @Test fun newDeviceReplacesDuplicateFinding() {
        val cam = ap("IPC-4411", "11:22:33:44:55:66", -50)
        val report = RoomReport.build(listOf(cam), null, null, null, null, null)
        val base = Baseline(0L, emptyMap(), emptyMap(), true)
        val merged = report.withNewSince(RoomRecord.newSince(base, listOf(cam), null))
        assertEquals(1, merged.findings.size)
        org.junit.Assert.assertTrue(merged.findings[0].title.startsWith("New since check-in"))
        assertEquals(Level.HIGH, merged.findings[0].level)
        // Nothing new: report unchanged.
        val same = report.withNewSince(emptyList())
        assertEquals(report, same)
    }

    @Test fun diagnosticsExplainLimits() {
        val f = DeviceFacts("1.5.0", "Pixel 7", "14", 34, true, true, true, false, true, true, true, true, false, true,
            mapOf("Camera" to true, "Location" to false), 2, 5, null)
        val text = Diagnostics.report(f) { "t" }
        org.junit.Assert.assertTrue(text.contains("No gyroscope"))
        org.junit.Assert.assertTrue(text.contains("Location services: Off"))
        org.junit.Assert.assertTrue(text.contains("throttling: On"))
        org.junit.Assert.assertTrue(text.contains("Not granted: Location"))
        val url = Diagnostics.githubIssueUrl("Phone check", "a".repeat(5000))
        org.junit.Assert.assertTrue(url.startsWith("https://github.com/Zeshan495/roomsweep/issues/new?title=Phone%20check&body="))
        org.junit.Assert.assertTrue(url.length < 4200)
    }

    @Test fun crashReportHasStack() {
        val t = Diagnostics.crashReport(IllegalStateException("boom"), "1.5.0", "Pixel", "14", "now")
        org.junit.Assert.assertTrue(t.contains("IllegalStateException: boom"))
        org.junit.Assert.assertTrue(t.contains("RoomSweep 1.5.0 crashed"))
    }
}
