package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostScoringTest {
    @Test fun rtspIsHigh() {
        val h = HostEvidence("192.168.1.20").apply {
            openPorts += 554
            rtsp = "RTSP/1.0 200 OK\r\nCSeq: 1\r\nServer: H264DVR 1.0\r\n\r\n"
        }
        val d = HostScoring.score(h, "192.168.1.1")
        assertEquals(Level.HIGH, d.level)
        assertTrue(d.evidence.any { it.contains("RTSP") })
        assertTrue(d.evidence.first().startsWith("Matches camera signatures"))
    }

    @Test fun plainRouterIsLow() {
        val h = HostEvidence("192.168.1.1").apply {
            openPorts += 80
            http[80] = "HTTP/1.1 200 OK\r\nServer: nginx\r\n\r\n<title>Hotel Portal</title>"
        }
        val d = HostScoring.score(h, "192.168.1.1")
        assertEquals(Level.LOW, d.level)
        assertTrue(d.isGateway)
        assertEquals("Wi-Fi router / gateway", d.label)
    }

    @Test fun cameraBannerIsHigh() {
        val h = HostEvidence("10.0.0.7").apply {
            openPorts += 80
            http[80] = "HTTP/1.1 401 Unauthorized\r\nServer: App-webs/\r\nWWW-Authenticate: Digest realm=\"IP Camera(C1234)\"\r\n\r\n"
        }
        assertEquals(Level.HIGH, HostScoring.score(h, null).level)
    }

    @Test fun tinyServerIsMedium() {
        val h = HostEvidence("10.0.0.8").apply {
            openPorts += 80
            http[80] = "HTTP/1.0 200 OK\r\nServer: GoAhead-Webs\r\n\r\n<title>Login</title>"
        }
        assertEquals(Level.MEDIUM, HostScoring.score(h, null).level)
    }

    @Test fun discoveryProtocolsAreHigh() {
        val xm = HostEvidence("10.0.0.9").apply { vendorDiscovery += VendorDiscovery("XMEye/NetSurveillance", "LocalHost", "00:12:41:AA:BB:CC", null) }
        assertEquals(Level.HIGH, HostScoring.score(xm, null).level)
        val hk = HostEvidence("10.0.0.10").apply { mdns += MdnsService("Porch", "_hap._tcp.local", 80, mapOf("ci" to "17")) }
        assertEquals(Level.HIGH, HostScoring.score(hk, null).level)
        val bulb = HostEvidence("10.0.0.11").apply { mdns += MdnsService("Lamp", "_hap._tcp.local", 80, mapOf("ci" to "5")) }
        assertEquals(Level.LOW, HostScoring.score(bulb, null).level)
        val onvif = HostEvidence("10.0.0.12").apply { this.onvif = OnvifMatch("dn:NetworkVideoTransmitter", emptyList(), emptyList(), emptyList()) }
        assertEquals(Level.HIGH, HostScoring.score(onvif, null).level)
    }

    @Test fun macVendorCounts() {
        val h = HostEvidence("10.0.0.13").apply {
            ssdp += SsdpReply("Linux UPnP/1.0", "upnp:rootdevice", null, null)
            upnp = UpnpDescription("Living room", "Acme", "X1", null, null, listOf("BC:AD:28:01:02:03"))
        }
        val d = HostScoring.score(h, null)
        assertEquals(Level.HIGH, d.level)
        assertEquals("Hikvision", d.vendor)
    }

    @Test fun tuyaPortAloneIsNotACamera() {
        val h = HostEvidence("10.0.0.14").apply { openPorts += 6668 }
        val d = HostScoring.score(h, null)
        assertEquals(Level.LOW, d.level)
        assertTrue(d.evidence.any { it.contains("Tuya") })
    }

    @Test fun findingsOnlyForFlagged() {
        val a = HostScoring.score(HostEvidence("1.1.1.1").apply { openPorts += 80 }, null)
        val b = HostScoring.score(HostEvidence("1.1.1.2").apply { openPorts += 37777 }, null)
        assertEquals(1, HostScoring.toFindings(listOf(a, b)).size)
    }
}
