package com.roomsweep.app.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.xml.parsers.DocumentBuilderFactory

class ProtocolsTest {

    @Test fun httpAndRtspHelpers() {
        val rtsp = "RTSP/1.0 200 OK\r\nCSeq: 1\r\nServer: Hipcam RealServer/V1.0\r\nPublic: OPTIONS, DESCRIBE, PLAY\r\n\r\n"
        assertTrue(TextProto.isRtsp(rtsp))
        assertFalse(TextProto.isRtsp("HTTP/1.1 400 Bad Request\r\n\r\n"))
        assertEquals("Hipcam RealServer/V1.0", TextProto.headerValue(rtsp, "server"))
        assertEquals(200, TextProto.statusCode(rtsp))
        val http = "HTTP/1.1 401 Unauthorized\r\nServer: uc-httpd 1.0.0\r\nWWW-Authenticate: Basic realm=\"NETSurveillance\"\r\n\r\n" +
            "<html><head><TITLE>\n  NETSurveillance  WEB </TITLE></head></html>"
        assertEquals("uc-httpd 1.0.0", TextProto.headerValue(http, "Server"))
        assertEquals("NETSurveillance WEB", TextProto.htmlTitle(http))
        assertNull(TextProto.headerValue(http, "Location"))
        assertTrue(TextProto.isPrivateIpv4("192.168.1.10"))
        assertTrue(TextProto.isPrivateIpv4("172.20.0.1"))
        assertFalse(TextProto.isPrivateIpv4("8.8.8.8"))
        assertFalse(TextProto.isPrivateIpv4("172.32.0.1"))
        assertFalse(TextProto.isPrivateIpv4("example.com"))
    }

    @Test fun ssdpAndUpnp() {
        val reply = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.64:49152/desc.xml\r\n" +
            "SERVER: Linux/3.0, UPnP/1.0, IPCamera/1.0\r\nST: upnp:rootdevice\r\nUSN: uuid:abc::upnp:rootdevice\r\n\r\n"
        val r = Ssdp.parseReply(reply)!!
        assertEquals("http://192.168.1.64:49152/desc.xml", r.location)
        assertEquals("upnp:rootdevice", r.st)
        assertTrue(r.server!!.contains("IPCamera"))
        assertNull(Ssdp.parseReply("M-SEARCH * HTTP/1.1\r\n\r\n"))
        assertTrue(String(Ssdp.mSearch()).startsWith("M-SEARCH * HTTP/1.1\r\n"))

        val xml = """<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><device>
            <deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType>
            <friendlyName>Front &amp; Back</friendlyName><manufacturer>Hikvision</manufacturer>
            <modelName>DS-2CD2143G0-I</modelName><serialNumber>BCAD28AABBCC</serialNumber>
            <UDN>uuid:00000000-0000-0000-0000-bcad28aabbcc</UDN></device></root>"""
        val d = Ssdp.parseDescription(xml)!!
        assertEquals("Front & Back", d.friendlyName)
        assertEquals("Hikvision", d.manufacturer)
        assertTrue(d.macs.contains("BC:AD:28:AA:BB:CC"))
        assertTrue(d.summary.contains("DS-2CD2143G0-I"))
        assertNull(Ssdp.parseDescription("<html>nope</html>"))
    }

    private val probeMatch = """<?xml version="1.0" encoding="UTF-8"?>
<env:Envelope xmlns:env="http://www.w3.org/2003/05/soap-envelope" xmlns:wsadis="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<env:Header><wsadis:MessageID>uuid:1</wsadis:MessageID><wsadis:RelatesTo>uuid:2</wsadis:RelatesTo></env:Header>
<env:Body><d:ProbeMatches><d:ProbeMatch><wsadis:EndpointReference><wsadis:Address>urn:uuid:3fa1fe68-b915-4053-a3e1-bcad28aabbcc</wsadis:Address></wsadis:EndpointReference>
<d:Types>dn:NetworkVideoTransmitter tds:Device</d:Types>
<d:Scopes>onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/Profile/Streaming onvif://www.onvif.org/name/HIKVISION%20DS-2CD2143G0-I onvif://www.onvif.org/hardware/DS-2CD2143G0-I</d:Scopes>
<d:XAddrs>http://192.168.1.64/onvif/device_service http://[fe80::1]/onvif/device_service</d:XAddrs><d:MetadataVersion>10</d:MetadataVersion></d:ProbeMatch></d:ProbeMatches></env:Body></env:Envelope>"""

    @Test fun onvifProbeIsWellFormedXml() {
        for (probe in listOf(Onvif.probe(), Onvif.probe(types = null))) {
            val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val doc = f.newDocumentBuilder().parse(probe.inputStream())
            assertEquals("Envelope", doc.documentElement.localName)
            assertEquals(1, doc.getElementsByTagNameNS("http://schemas.xmlsoap.org/ws/2005/04/discovery", "Probe").length)
        }
        assertTrue(String(Onvif.probe()).contains("<d:Types>dn:NetworkVideoTransmitter</d:Types>"))
    }

    @Test fun onvifProbeMatchParses() {
        val m = Onvif.parse(probeMatch)!!
        assertTrue(m.isVideoDevice)
        assertEquals("HIKVISION DS-2CD2143G0-I", m.scope("name"))
        assertEquals("DS-2CD2143G0-I", m.scope("hardware"))
        assertEquals(2, m.xaddrs.size)
        assertEquals(listOf("BC:AD:28:AA:BB:CC"), m.macs)
        assertNull(Onvif.parse("<Envelope><Body><Hello/></Body></Envelope>"))
        // A Windows/printer WS-Discovery answer is not a camera.
        val printer = Onvif.parse("<s:Envelope><s:Body><d:ProbeMatches><d:ProbeMatch><d:Types>wsdp:Device pub:Computer</d:Types></d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>")!!
        assertFalse(printer.isOnvif)
    }

    @Test fun xmSearchPacketMatchesPythonDvr() {
        // struct.pack("BBHIIHHI", 255, 0, 0, 0, 0, 0, 1530, 0) on little-endian
        val expected = byteArrayOf(-1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFA.toByte(), 0x05, 0, 0, 0, 0)
        assertArrayEquals(expected, VendorDiscoveryProto.xmSearchRequest())
        assertNull(VendorDiscoveryProto.parseXm(expected)) // our own request echoed back
    }

    @Test fun xmReplyParses() {
        val json = """{ "NetWork.NetCommon" : { "HostIP" : "0x4001A8C0", "HostName" : "LocalHost", "MAC" : "00:12:41:aa:bb:cc", "SN" : "a1b2c3d4e5f6" }, "Ret" : 100, "SessionID" : "0x00000000" }""" + "\n\u0000"
        val body = json.toByteArray()
        val bb = ByteBuffer.allocate(20 + body.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0xFF.toByte()); bb.put(1); bb.putShort(0); bb.putInt(0); bb.putInt(0); bb.putShort(0)
        bb.putShort(1531); bb.putInt(body.size); bb.put(body)
        val v = VendorDiscoveryProto.parseXm(bb.array())!!
        assertEquals("LocalHost", v.name)
        assertEquals("00:12:41:AA:BB:CC", v.mac)
        assertEquals("serial a1b2c3d4e5f6", v.detail)
    }

    @Test fun dahuaReplyParses() {
        val req = VendorDiscoveryProto.dahuaSearchRequest()
        assertEquals(32, req.size); assertEquals(0xA3.toByte(), req[0]); assertEquals(2.toByte(), req[16])
        val p = ByteArray(160)
        p[0] = 0xB3.toByte()
        "IPC-HDW1230".toByteArray().copyInto(p, 40)
        "3c:ef:8c:01:02:03".toByteArray().copyInto(p, 120)
        "IPC-HDW1230S".toByteArray().copyInto(p, 137)
        val v = VendorDiscoveryProto.parseDahua(p)!!
        assertEquals("IPC-HDW1230", v.name)
        assertEquals("3C:EF:8C:01:02:03", v.mac)
        assertEquals("model IPC-HDW1230S", v.detail)
        assertNull(VendorDiscoveryProto.parseDahua(req))
    }

    // ---- mDNS

    private class Dns {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v ushr 8 and 0xFF); out.write(v and 0xFF) }
        fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
        fun name(n: String) { n.split('.').forEach { val b = it.toByteArray(); out.write(b.size); out.write(b) }; out.write(0) }
        fun ptr(offset: Int) { u16(0xC000 or offset) }
        val size get() = out.size()
    }

    @Test fun mdnsQueryAndResponse() {
        val q = Mdns.query(listOf("_rtsp._tcp.local"))
        assertEquals(1, ((q[4].toInt() and 0xFF) shl 8) or (q[5].toInt() and 0xFF))
        assertEquals(0x80, q[q.size - 2].toInt() and 0xFF) // QU bit

        val d = Dns()
        d.u16(0x5253); d.u16(0x8400); d.u16(0); d.u16(3); d.u16(0); d.u16(1)
        val typeOffset = d.size
        d.name("_rtsp._tcp.local"); d.u16(12); d.u16(1); d.u32(120)
        // PTR rdata: "Nursery Cam" + pointer to type
        val rd = ByteArrayOutputStream().apply { val b = "Nursery Cam".toByteArray(); write(b.size); write(b) }.toByteArray()
        d.u16(rd.size + 2); d.out.write(rd); val instOffset = d.size - rd.size; d.ptr(typeOffset)
        // SRV for the instance (name = pointer to instance)
        d.ptr(instOffset); d.u16(33); d.u16(0x8001); d.u32(120)
        val target = ByteArrayOutputStream().apply { val b = "cam".toByteArray(); write(b.size); write(b); write(0) }.toByteArray()
        d.u16(6 + target.size); d.u16(0); d.u16(0); d.u16(8554); d.out.write(target)
        // TXT
        d.ptr(instOffset); d.u16(16); d.u16(0x8001); d.u32(120)
        val txt = ByteArrayOutputStream().apply { for (s in listOf("ci=17", "md=Cam")) { write(s.length); write(s.toByteArray()) } }.toByteArray()
        d.u16(txt.size); d.out.write(txt)
        // Additional A record
        d.name("cam.local"); d.u16(1); d.u16(0x8001); d.u32(120); d.u16(4); d.out.write(byteArrayOf(192.toByte(), 168.toByte(), 1, 50))

        val recs = Mdns.parseRecords(d.out.toByteArray())
        assertEquals(4, recs.size)
        assertEquals("Nursery Cam._rtsp._tcp.local", recs[0].data)
        assertEquals("192.168.1.50", recs[3].data)
        val svc = Mdns.services(recs)
        assertEquals(1, svc.size)
        assertEquals("Nursery Cam", svc[0].instance)
        assertEquals(8554, svc[0].port)
        assertEquals("17", svc[0].txt["ci"])
        assertTrue(Mdns.parseRecords(byteArrayOf(1, 2, 3)).isEmpty())
        // Pointer loop must not hang.
        assertTrue(Mdns.parseRecords(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0xC0.toByte(), 12)).isEmpty())
        assertNotNull(Mdns.TYPES["_hap._tcp.local"])
    }
}
