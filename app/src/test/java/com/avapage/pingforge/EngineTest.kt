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
}
