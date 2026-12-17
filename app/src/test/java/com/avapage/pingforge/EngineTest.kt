package com.avapage.pingforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {

    @Test
    fun statsComputeAvgJitterLoss() {
        val st = computeStats(listOf(10.0, 20.0, null, 30.0))
        assertEquals(4, st.sent)
        assertEquals(3, st.received)
        assertEquals(20.0, st.avgMs!!, 0.001)
        assertEquals(10.0, st.jitterMs!!, 0.001)
        assertEquals(25.0, st.lossPct, 0.001)
    }

    @Test
    fun gradeRewardsLowSteadyPing() {
        assertEquals("S", gradeFor(15.0, 1.0, 0.0))
        assertEquals("F", gradeFor(400.0, 60.0, 10.0))
        assertTrue(scoreFor(30.0, 3.0, 0.0) > scoreFor(30.0, 30.0, 0.0))
    }

    @Test
    fun dnsQueryPacketShape() {
        val q = buildDnsQuery(0x1234, "www.google.com")
        assertEquals(0x12, q[0].toInt() and 0xFF)
        assertEquals(0x34, q[1].toInt() and 0xFF)
        assertEquals(1, q[5].toInt()) // QDCOUNT
        assertEquals(3, q[12].toInt()) // "www" label length
        // response validation: QR bit + matching id
        val resp = q.copyOf()
        resp[2] = (resp[2].toInt() or 0x80).toByte()
        assertTrue(isValidDnsResponse(resp, resp.size, 0x1234))
        assertFalse(isValidDnsResponse(resp, resp.size, 0x9999))
        assertFalse(isValidDnsResponse(q, q.size, 0x1234))
    }

    private fun diag(
        transport: String = "Wi-Fi",
        vpn: Boolean = false,
        freq: Int? = 5180,
        rssi: Int? = -50,
    ) = DiagInfo(
        transport = transport, vpnActive = vpn, dnsServers = listOf("192.168.1.1"),
        privateDnsActive = false, privateDnsHost = null, mtu = 0, gateway = "192.168.1.1",
        wifiSsid = "Home", wifiRssiDbm = rssi, wifiLinkMbps = 433, wifiFreqMhz = freq,
        mobileOperator = null, mobileSignalDbm = null, batterySaver = false,
    )

    @Test
    fun autopsyBlamesDistanceWhenHighButSteady() {
        val stats = computeStats(List(20) { 180.0 })
        val causes = autopsy(diag(), stats, null)
        assertEquals("Pure distance", causes.first().name)
    }

    @Test
    fun autopsyBlamesVpnAndCrowdedBand() {
        val stats = computeStats(List(20) { 40.0 })
        val causes = autopsy(diag(vpn = true, freq = 2437), stats, null)
        val names = causes.map { it.name }
        assertTrue(names.contains("VPN detour"))
        assertTrue(names.contains("Crowded 2.4 GHz band"))
    }

    @Test
    fun genreReadinessThresholds() {
        val good = computeStats(List(20) { 25.0 })
        assertTrue(genreReadiness(good).all { it.verdict == "READY" })
        val bad = computeStats(List(20) { 250.0 })
        assertTrue(genreReadiness(bad).all { it.verdict == "SUFFERING" })
    }

    @Test
    fun bufferbloatGradeFromDelta() {
        val r = BufferbloatResult(10.0, 15.0, 12.0, 50.0, 10.0, null)
        assertEquals("A+", r.grade)
        val awful = BufferbloatResult(10.0, 200.0, 12.0, 50.0, 10.0, null)
        assertEquals("F", awful.grade)
    }

    @Test
    fun udpDnsPacketRoundTrip() {
        val query = buildDnsQuery(0x4242, "www.google.com")
        val packet = buildUdpResponsePacket(
            srcIp = byteArrayOf(10, 99, 0, 2),
            dstIp = byteArrayOf(8, 8, 8, 8),
            srcPort = 53000,
            dstPort = 53,
            payload = query,
        )
        val parsed = parseUdpDnsPacket(packet)
        assertTrue(parsed != null)
        assertEquals(53000, parsed!!.srcPort)
        assertEquals(53, parsed.dstPort)
        assertTrue(parsed.payload.contentEquals(query))
        // Non-DNS UDP and TCP packets are rejected.
        val notDns = buildUdpResponsePacket(
            byteArrayOf(10, 99, 0, 2), byteArrayOf(8, 8, 8, 8), 53000, 443, query
        )
        assertEquals(null, parseUdpDnsPacket(notDns))
    }

    @Test
    fun dnsCacheHitsAndRewritesTxid() {
        val cache = DnsCache(ttlMs = 30_000)
        val query = buildDnsQuery(0x1111, "www.google.com")
        val answer = buildDnsQuery(0x1111, "www.google.com")
        cache.put(query, answer, now = 1_000)
        val query2 = buildDnsQuery(0x2222, "www.google.com")
        val hit = cache.get(query2, now = 2_000)
        assertTrue(hit != null)
        assertEquals(0x22, hit!![0].toInt() and 0xFF)
        assertEquals(1, cache.hits)
        // Expired entries miss.
        assertEquals(null, cache.get(query2, now = 100_000))
    }

    @Test
    fun resolverSwapNeedsRepeatedRealWin() {
        assertFalse(shouldSwapResolver(40.0, 20.0, winStreak = 2))
        assertTrue(shouldSwapResolver(40.0, 20.0, winStreak = 3))
        assertFalse(shouldSwapResolver(40.0, 37.0, winStreak = 5)) // too small
        assertFalse(shouldSwapResolver(20.0, 16.0, winStreak = 5)) // under 5 ms margin
        assertTrue(isResolverWin(40.0, 20.0))
        assertFalse(isResolverWin(null, 20.0))
    }
}

class EngineTestV12 {
    @org.junit.Test
    fun dnsARecordsParse() {
        // Response: id, flags, qd=1 an=1, question www(3)example(7)com(0) A IN,
        // answer pointer c00c, A IN ttl 60 rdlen 4, 93.184.216.34
        val resp = byteArrayOf(
            0x12, 0x34, 0x81.toByte(), 0x80.toByte(), 0, 1, 0, 1, 0, 0, 0, 0,
            3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
            'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0,
            0, 1, 0, 1,
            0xC0.toByte(), 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4,
            93, 184.toByte(), 216.toByte(), 34,
        )
        org.junit.Assert.assertEquals(listOf("93.184.216.34"), parseDnsARecords(resp))
        org.junit.Assert.assertEquals(1, dnsQueryType(buildDnsQuery(7, "example.com")))
    }

    @org.junit.Test
    fun emptyDnsResponseShape() {
        val query = buildDnsQuery(9, "example.com", qtype = 28)
        org.junit.Assert.assertEquals(28, dnsQueryType(query))
        val resp = buildEmptyDnsResponse(query)
        org.junit.Assert.assertTrue(resp[2].toInt() and 0x80 != 0)
        org.junit.Assert.assertEquals(0, resp[7].toInt())
    }

    @org.junit.Test
    fun stunRoundTrip() {
        val txId = ByteArray(12) { it.toByte() }
        val req = buildStunBindingRequest(txId)
        org.junit.Assert.assertEquals(20, req.size)
        org.junit.Assert.assertEquals(0x21, req[4].toInt() and 0xFF)
        val resp = req.copyOf()
        resp[0] = 0x01; resp[1] = 0x01
        org.junit.Assert.assertTrue(isStunBindingResponse(resp, resp.size, txId))
        org.junit.Assert.assertFalse(isStunBindingResponse(req, req.size, txId))
    }

    @org.junit.Test
    fun channelRecommendation() {
        // Crowded channel 1 and 6, empty 11
        val aps = listOf(
            ScanAp("a", 2412, -50), ScanAp("b", 2417, -55),
            ScanAp("c", 2437, -60),
            ScanAp("d", 5180, -45),
        )
        val (best, scores) = recommend24Channel(aps)
        org.junit.Assert.assertEquals(11, best)
        org.junit.Assert.assertTrue((scores[1] ?: 0) > (scores[11] ?: 0))
        org.junit.Assert.assertEquals(6, wifiChannel(2437))
        org.junit.Assert.assertEquals(36, wifiChannel(5180))
    }

    @org.junit.Test
    fun serveStaleReturnsExpired() {
        val cache = DnsCache(ttlMs = 1000)
        val query = buildDnsQuery(3, "example.com")
        val answer = buildDnsQuery(3, "example.com")
        cache.put(query, answer, now = 0)
        org.junit.Assert.assertNull(cache.get(query, now = 2000))
        org.junit.Assert.assertNotNull(cache.getStale(query, now = 2000))
        org.junit.Assert.assertNull(cache.getStale(query, now = 400_000))
    }

    @org.junit.Test
    fun dnsPacketFastCheck() {
        val payload = buildDnsQuery(1, "example.com")
        val packet = buildUdpResponsePacket(
            byteArrayOf(10, 0, 0, 2), byteArrayOf(8, 8, 8, 8), 5353, 53, payload
        )
        org.junit.Assert.assertTrue(isDnsPacket(packet, packet.size))
        val other = buildUdpResponsePacket(
            byteArrayOf(10, 0, 0, 2), byteArrayOf(8, 8, 8, 8), 5353, 443, payload
        )
        org.junit.Assert.assertFalse(isDnsPacket(other, other.size))
    }
}

class UpdateTest {
    @org.junit.Test
    fun versionCompare() {
        org.junit.Assert.assertTrue(isNewerVersion("1.2.0", "1.1.0"))
        org.junit.Assert.assertTrue(isNewerVersion("v2.0.0", "1.9.9"))
        org.junit.Assert.assertFalse(isNewerVersion("1.1.0", "1.1.0"))
        org.junit.Assert.assertFalse(isNewerVersion("1.0.9", "1.1.0"))
    }
}
