package com.roomsweep.app.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class LanScannerTest {

    @Test fun hostsForSubnets() {
        val h24 = LanScanner.hostsFor("192.168.1.37", 24)
        assertEquals(253, h24.size)
        assertTrue("192.168.1.37" !in h24)
        assertEquals("192.168.1.1", h24.first())
        assertEquals("192.168.1.254", h24.last())

        val h16 = LanScanner.hostsFor("10.20.30.40", 16, maxHosts = 1024)
        assertEquals(1021, h16.size)                    // capped to the /22 around the phone
        assertTrue(h16.take(253).all { it.startsWith("10.20.30.") }) // own /24 first
        assertTrue(h16.all { it.startsWith("10.20.28.") || it.startsWith("10.20.29.") || it.startsWith("10.20.30.") || it.startsWith("10.20.31.") })

        assertEquals(listOf("172.16.0.1"), LanScanner.hostsFor("172.16.0.2", 30))
        assertTrue(LanScanner.hostsFor("1.2.3.4", 32).isEmpty())
        assertTrue(LanScanner.hostsFor("garbage", 24).isEmpty())
    }

    private fun tcpServer(reply: (String) -> String): ServerSocket {
        val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) {
                    s.use {
                        it.soTimeout = 2000
                        val buf = ByteArray(2048)
                        val n = try { it.getInputStream().read(buf) } catch (e: Exception) { -1 }
                        val req = if (n > 0) String(buf, 0, n) else ""
                        it.getOutputStream().write(reply(req).toByteArray(Charsets.ISO_8859_1))
                    }
                }
            }
        }
        return ss
    }

    private fun udpResponder(reply: (ByteArray) -> ByteArray?): DatagramSocket {
        val s = DatagramSocket(InetSocketAddress("127.0.0.1", 0))
        thread(isDaemon = true) {
            val buf = ByteArray(4096)
            while (!s.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (e: Exception) { break }
                val r = reply(buf.copyOf(p.length)) ?: continue
                s.send(DatagramPacket(r, r.size, p.socketAddress))
            }
        }
        return s
    }

    @Test fun endToEndOnLoopback() = runBlocking {
        val rtsp = tcpServer { "RTSP/1.0 200 OK\r\nCSeq: 1\r\nServer: Hipcam RealServer/V1.0\r\n\r\n" }
        val web = tcpServer { req ->
            if (req.startsWith("GET /desc.xml")) "HTTP/1.0 200 OK\r\nContent-Type: text/xml\r\n\r\n<root><device><friendlyName>Nanny</friendlyName><manufacturer>Shenzhen X</manufacturer><modelName>A9</modelName></device></root>"
            else "HTTP/1.0 200 OK\r\nServer: GoAhead-Webs\r\n\r\n<html><title>NETSurveillance WEB</title></html>"
        }
        val closed = ServerSocket(0).let { val p = it.localPort; it.close(); p }
        val ssdp = udpResponder { req ->
            if (String(req).startsWith("M-SEARCH")) "HTTP/1.1 200 OK\r\nLOCATION: http://127.0.0.1:${web.localPort}/desc.xml\r\nSERVER: Linux UPnP/1.0 IPCam\r\nST: upnp:rootdevice\r\n\r\n".toByteArray() else null
        }
        val onvif = udpResponder { req ->
            if (String(req).contains("Probe")) "<e:Envelope><e:Body><d:ProbeMatches><d:ProbeMatch><d:Types>dn:NetworkVideoTransmitter</d:Types><d:Scopes>onvif://www.onvif.org/name/TestCam</d:Scopes><d:XAddrs>http://127.0.0.1/onvif/device_service</d:XAddrs></d:ProbeMatch></d:ProbeMatches></e:Body></e:Envelope>".toByteArray() else null
        }
        val silent = udpResponder { null }
        val cfg = LanScanConfig(
            dialPort = { p -> when (p) { 554 -> rtsp.localPort; 80 -> web.localPort; web.localPort -> p; else -> closed } },
            connectTimeoutMs = 300, readTimeoutMs = 800, discoveryWaitMs = 700,
            ssdpTarget = InetSocketAddress("127.0.0.1", ssdp.localPort),
            onvifTarget = InetSocketAddress("127.0.0.1", onvif.localPort),
            mdnsTarget = InetSocketAddress("127.0.0.1", silent.localPort),
            xmTarget = InetSocketAddress("127.0.0.1", silent.localPort),
            dahuaTarget = InetSocketAddress("127.0.0.1", silent.localPort),
            bindVendorPorts = false,
        )
        val seen = mutableListOf<LanDevice>()
        val res = LanScanner(cfg).scan(Subnet("127.0.0.2", 30, "127.0.0.3"), onDevice = { synchronized(seen) { seen += it } })
        listOf(rtsp, web).forEach { it.close() }
        listOf(ssdp, onvif, silent).forEach { it.close() }

        assertEquals(1, res.hostsScanned)
        val d = res.devices.single { it.ip == "127.0.0.1" }
        assertEquals(Level.HIGH, d.level)
        assertTrue(d.openPorts.map { it.first }.containsAll(listOf(554, 80)))
        assertTrue(d.evidence.toString(), d.evidence.any { it.contains("ONVIF") })
        assertTrue(d.evidence.toString(), d.evidence.any { it.contains("Serves live video") })
        assertTrue(d.evidence.toString(), d.evidence.any { it.contains("Nanny") })
        assertTrue(d.evidence.toString(), d.evidence.any { it.contains("NETSurveillance") })
        assertEquals(1, seen.size)
        assertTrue(!res.looksIsolated)
    }

    @Test fun isolatedNetworkIsReported() = runBlocking {
        val closed = ServerSocket(0).let { val p = it.localPort; it.close(); p }
        val silent = udpResponder { null }
        val t = InetSocketAddress("127.0.0.1", silent.localPort)
        val cfg = LanScanConfig(dialPort = { closed }, connectTimeoutMs = 200, discoveryWaitMs = 300,
            ssdpTarget = t, onvifTarget = t, mdnsTarget = t, xmTarget = t, dahuaTarget = t, bindVendorPorts = false)
        // 127.0.0.1 refuses everything -> it is the only device and it is the gateway.
        val res = LanScanner(cfg).scan(Subnet("127.0.0.2", 30, "127.0.0.1"))
        silent.close()
        assertEquals(1, res.devices.size)
        assertTrue(res.devices[0].isGateway)
        assertTrue(res.looksIsolated)
        assertTrue(res.notes.any { it.contains("isolates") })
    }
}
