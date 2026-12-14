package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuiTest {
    @Test fun normalizesCommonFormats() {
        assertEquals("BC:AD:28:01:02:03", Oui.normalize("bc-ad-28-01-02-03"))
        assertEquals("BC:AD:28:01:02:03", Oui.normalize("BCAD28010203"))
        assertEquals("BC:AD:28:01:02:03", Oui.normalize("bcad.2801.0203"))
        assertNull(Oui.normalize("not a mac"))
        assertNull(Oui.normalize("00:00:00:00:00:00"))
        assertNull(Oui.normalize("BC:AD:28:01:02"))
    }

    @Test fun looksUpCameraVendorsAndChips() {
        assertEquals(OuiCategory.CAMERA, Oui.lookup("BC:AD:28:11:22:33")?.category)
        assertEquals("Hikvision", Oui.lookup("bc:ad:28:11:22:33")?.vendor)
        assertEquals(OuiCategory.IOT_CHIP, Oui.lookup("24:0A:C4:00:00:01")?.category)  // Espressif
        assertEquals(OuiCategory.IOT_CHIP, Oui.lookup("08:76:83:00:00:01")?.category)  // AltoBeam
        assertEquals(OuiCategory.GENERIC_MODULE, Oui.lookup("00:E0:4C:00:00:01")?.category) // Realtek
        assertNull(Oui.lookup("3C:22:FB:00:00:01")) // Apple: not in the list
        assertTrue(Oui.size > 800)
    }

    @Test fun randomizedMacsAreNotLookedUp() {
        assertTrue(Oui.isLocallyAdministered("BE:AD:28:11:22:33"))
        assertNull(Oui.lookup("BE:AD:28:11:22:33"))
    }

    @Test fun extractsMacsFromText() {
        val text = "serial=X mac=bc:ad:28:aa:bb:cc other 12-34-56-78-9A-BC uuid:3fa1fe68-b915-4053-a3e1-bcad28aabbcd " +
            "and uuid 11111111-2222-3333-4444-555555555555"
        val macs = Oui.extractMacs(text)
        assertTrue(macs.contains("BC:AD:28:AA:BB:CC"))
        assertTrue(macs.contains("12:34:56:78:9A:BC"))
        assertTrue(macs.contains("BC:AD:28:AA:BB:CD"))      // UUID tail matching a camera OUI
        assertTrue(macs.none { it.startsWith("55:55") })    // random UUID tail ignored
    }
}
