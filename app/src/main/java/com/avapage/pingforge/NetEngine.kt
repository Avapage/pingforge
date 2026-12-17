package com.avapage.pingforge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.math.abs
import kotlin.math.roundToInt

// ---------- Targets ----------

enum class ProbeMethod { ICMP, TCP }

data class Target(val label: String, val host: String, val method: ProbeMethod, val note: String)

val TARGETS = listOf(
    Target("Nearest edge (Cloudflare)", "1.1.1.1", ProbeMethod.ICMP, "Anycast, routes to closest PoP"),
    Target("Nearest edge (Google)", "8.8.8.8", ProbeMethod.ICMP, "Anycast, routes to closest PoP"),
    Target("Jakarta, Indonesia", "ec2.ap-southeast-3.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("Singapore", "ec2.ap-southeast-1.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("Hong Kong", "ec2.ap-east-1.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("Tokyo, Japan", "ec2.ap-northeast-1.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("Mumbai, India", "ec2.ap-south-1.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("Sydney, Australia", "ec2.ap-southeast-2.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("US West, Oregon", "ec2.us-west-2.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
    Target("EU Frankfurt", "ec2.eu-central-1.amazonaws.com", ProbeMethod.TCP, "Region proxy, TCP 443"),
)

// ---------- Ping stats ----------

data class PingStats(
    val sent: Int,
    val received: Int,
    val avgMs: Double?,
    val minMs: Double?,
    val maxMs: Double?,
    val jitterMs: Double?,
    val lossPct: Double,
) {
    val grade: String get() = gradeFor(avgMs, jitterMs, lossPct)
    val score: Int get() = scoreFor(avgMs, jitterMs, lossPct)
}

fun computeStats(samples: List<Double?>): PingStats {
    val ok = samples.filterNotNull()
    val jitter = if (ok.size >= 2) {
        ok.zipWithNext { a, b -> abs(b - a) }.average()
    } else null
    return PingStats(
        sent = samples.size,
        received = ok.size,
        avgMs = if (ok.isEmpty()) null else ok.average(),
        minMs = ok.minOrNull(),
        maxMs = ok.maxOrNull(),
        jitterMs = jitter,
        lossPct = if (samples.isEmpty()) 0.0 else 100.0 * (samples.size - ok.size) / samples.size,
    )
}

fun scoreFor(avgMs: Double?, jitterMs: Double?, lossPct: Double): Int {
    if (avgMs == null) return 0
    var s = 100.0
    s -= when {
        avgMs <= 20 -> 0.0
        avgMs <= 40 -> 5.0
        avgMs <= 60 -> 12.0
        avgMs <= 90 -> 22.0
        avgMs <= 130 -> 35.0
        avgMs <= 200 -> 50.0
        avgMs <= 300 -> 65.0
        else -> 80.0
    }
    val j = jitterMs ?: 0.0
    s -= when {
        j <= 2 -> 0.0
        j <= 5 -> 4.0
        j <= 10 -> 10.0
        j <= 20 -> 18.0
        j <= 40 -> 28.0
        else -> 40.0
    }
    s -= (lossPct * 2.0).coerceAtMost(40.0)
    return s.roundToInt().coerceIn(0, 100)
}

fun gradeFor(avgMs: Double?, jitterMs: Double?, lossPct: Double): String =
    when (scoreFor(avgMs, jitterMs, lossPct)) {
        in 92..100 -> "S"
        in 82..91 -> "A"
        in 68..81 -> "B"
        in 50..67 -> "C"
        in 32..49 -> "D"
        else -> "F"
    }

// ---------- Probes ----------

private val TIME_RE = Regex("""time[=<]([\d.]+)\s*ms""")

/** One ICMP echo via the system ping binary. Null on timeout or failure. */
suspend fun icmpPingOnce(host: String, timeoutSec: Int = 2): Double? = withContext(Dispatchers.IO) {
    try {
        val proc = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", timeoutSec.toString(), host)
            .redirectErrorStream(true).start()
        val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
        proc.waitFor()
        TIME_RE.find(out)?.groupValues?.get(1)?.toDoubleOrNull()
    } catch (e: Exception) {
        null
    }
}

/** Streaming ICMP ping. Emits one sample per reply, then pads losses at the end. */
suspend fun icmpPingStream(
    host: String,
    count: Int,
    intervalSec: String = "0.3",
    onSample: (Double?) -> Unit,
) = withContext(Dispatchers.IO) {
    var received = 0
    try {
        val proc = ProcessBuilder(
            "/system/bin/ping", "-c", count.toString(), "-W", "2", "-i", intervalSec, host
        ).redirectErrorStream(true).start()
        BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
            for (line in lines) {
                val m = TIME_RE.find(line)
                if (m != null && line.contains("bytes from")) {
                    received++
                    val v = m.groupValues[1].toDoubleOrNull()
                    withContext(Dispatchers.Main) { onSample(v) }
                }
            }
        }
        proc.waitFor()
    } catch (e: Exception) {
        // fall through to loss padding
    }
    repeat((count - received).coerceAtLeast(0)) {
        withContext(Dispatchers.Main) { onSample(null) }
    }
}

/** TCP connect timing. Resolves once, discards nothing: caller may drop sample 0. */
suspend fun tcpPingStream(
    host: String,
    port: Int = 443,
    count: Int,
    intervalMs: Long = 350,
    onSample: (Double?) -> Unit,
) = withContext(Dispatchers.IO) {
    val addr: InetAddress? = try {
        InetAddress.getByName(host)
    } catch (e: Exception) {
        null
    }
    if (addr == null) {
        repeat(count) { withContext(Dispatchers.Main) { onSample(null) } }
        return@withContext
    }
    repeat(count) { i ->
        if (!isActive) return@withContext
        val sample: Double? = try {
            val start = System.nanoTime()
            Socket().use { s ->
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(addr, port), 3000)
            }
            (System.nanoTime() - start) / 1_000_000.0
        } catch (e: Exception) {
            null
        }
        withContext(Dispatchers.Main) { onSample(sample) }
        if (i < count - 1) delay(intervalMs)
    }
}

suspend fun probeStream(target: Target, count: Int, onSample: (Double?) -> Unit) {
    when (target.method) {
        ProbeMethod.ICMP -> icmpPingStream(target.host, count, onSample = onSample)
        ProbeMethod.TCP -> tcpPingStream(target.host, 443, count, onSample = onSample)
    }
}

// ---------- DNS race ----------

data class DnsResolver(val name: String, val ip: String, val dotHost: String, val note: String)

val RESOLVERS = listOf(
    DnsResolver("Cloudflare", "1.1.1.1", "one.one.one.one", "Unfiltered"),
    DnsResolver("Google", "8.8.8.8", "dns.google", "Unfiltered"),
    DnsResolver("Quad9", "9.9.9.9", "dns.quad9.net", "Malware blocking"),
    DnsResolver("AdGuard Unfiltered", "94.140.14.140", "unfiltered.adguard-dns.com", "Unfiltered"),
    DnsResolver("NextDNS", "45.90.28.0", "dns.nextdns.io", "Generic, unfiltered"),
    DnsResolver("Control D p0", "76.76.2.0", "p0.freedns.controld.com", "Unfiltered"),
    DnsResolver("OpenDNS", "208.67.222.222", "dns.opendns.com", "Phishing blocking"),
    DnsResolver("CleanBrowsing", "185.228.168.9", "security-filter-dns.cleanbrowsing.org", "Security filter"),
    DnsResolver("AliDNS", "223.5.5.5", "dns.alidns.com", "Unfiltered"),
)

data class DnsResult(val resolver: DnsResolver, val medianMs: Double?, val samples: List<Double?>)

fun buildDnsQuery(id: Int, qname: String, qtype: Int = 1): ByteArray {
    val labels = qname.trim('.').split('.')
    var size = 12 + 1 + 4
    for (l in labels) size += 1 + l.length
    val buf = ByteArray(size)
    buf[0] = (id shr 8).toByte(); buf[1] = id.toByte()
    buf[2] = 0x01; buf[3] = 0x00 // RD set
    buf[5] = 0x01 // QDCOUNT = 1
    var pos = 12
    for (l in labels) {
        buf[pos++] = l.length.toByte()
        for (c in l) buf[pos++] = c.code.toByte()
    }
    buf[pos++] = 0
    buf[pos++] = (qtype shr 8).toByte(); buf[pos++] = qtype.toByte() // QTYPE
    buf[pos++] = 0; buf[pos] = 1   // QCLASS IN
    return buf
}

fun isValidDnsResponse(data: ByteArray, length: Int, id: Int): Boolean {
    if (length < 12) return false
    val rid = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
    if (rid != id) return false
    return (data[2].toInt() and 0x80) != 0 // QR bit: this is a response
}

suspend fun dnsQueryOnce(serverIp: String, qname: String, timeoutMs: Int = 2000): Double? =
    withContext(Dispatchers.IO) {
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val id = (System.nanoTime() and 0xFFFF).toInt()
                val query = buildDnsQuery(id, qname)
                val dest = InetSocketAddress(InetAddress.getByName(serverIp), 53)
                val start = System.nanoTime()
                socket.send(DatagramPacket(query, query.size, dest))
                val buf = ByteArray(512)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                val ms = (System.nanoTime() - start) / 1_000_000.0
                if (isValidDnsResponse(buf, resp.length, id)) ms else null
            }
        } catch (e: Exception) {
            null
        }
    }

suspend fun dnsRace(rounds: Int = 3): List<DnsResult> = coroutineScope {
    val names = listOf("www.google.com", "www.cloudflare.com", "www.wikipedia.org", "www.github.com")
    RESOLVERS.map { resolver ->
        async {
            val samples = mutableListOf<Double?>()
            repeat(rounds) { r ->
                samples += dnsQueryOnce(resolver.ip, names[r % names.size])
            }
            val ok = samples.filterNotNull().sorted()
            val median = when {
                ok.isEmpty() -> null
                ok.size % 2 == 1 -> ok[ok.size / 2]
                else -> (ok[ok.size / 2 - 1] + ok[ok.size / 2]) / 2.0
            }
            DnsResult(resolver, median, samples)
        }
    }.map { it.await() }.sortedBy { it.medianMs ?: Double.MAX_VALUE }
}

// ---------- Diagnostics ----------

data class DiagInfo(
    val transport: String,
    val vpnActive: Boolean,
    val dnsServers: List<String>,
    val privateDnsActive: Boolean,
    val privateDnsHost: String?,
    val mtu: Int,
    val gateway: String?,
    val wifiSsid: String?,
    val wifiBssid: String? = null,
    val wifiRssiDbm: Int?,
    val wifiLinkMbps: Int?,
    val wifiFreqMhz: Int?,
    val mobileOperator: String?,
    val mobileSignalDbm: Int?,
    val batterySaver: Boolean,
)

fun readDiagnostics(context: Context): DiagInfo {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = cm.activeNetwork
    val caps = network?.let { cm.getNetworkCapabilities(it) }
    val lp = network?.let { cm.getLinkProperties(it) }
    val transport = when {
        caps == null -> "No connection"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> "Other"
    }
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    @Suppress("DEPRECATION")
    val wi = try { wifi?.connectionInfo } catch (e: Exception) { null }
    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    val signalDbm = try {
        tm?.signalStrength?.cellSignalStrengths?.firstOrNull()?.dbm
    } catch (e: Exception) {
        null
    }
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    return DiagInfo(
        transport = transport,
        vpnActive = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
        dnsServers = lp?.dnsServers?.map { it.hostAddress ?: it.toString() } ?: emptyList(),
        privateDnsActive = lp?.isPrivateDnsActive == true,
        privateDnsHost = lp?.privateDnsServerName,
        mtu = lp?.mtu ?: 0,
        gateway = lp?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress,
        wifiSsid = wi?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" },
        wifiBssid = wi?.bssid?.takeIf { it.isNotEmpty() && it != "02:00:00:00:00:00" },
        wifiRssiDbm = wi?.rssi?.takeIf { it != -127 },
        wifiLinkMbps = wi?.linkSpeed?.takeIf { it > 0 },
        wifiFreqMhz = wi?.frequency?.takeIf { it > 0 },
        mobileOperator = try { tm?.networkOperatorName?.takeIf { it.isNotEmpty() } } catch (e: Exception) { null },
        mobileSignalDbm = signalDbm?.takeIf { it != Int.MAX_VALUE },
        batterySaver = pm?.isPowerSaveMode == true,
    )
}

// ---------- Ranked fixes ----------

data class Fix(val title: String, val detail: String, val impact: Int, val action: String? = null)

fun rankedFixes(diag: DiagInfo, stats: PingStats?, bestDns: DnsResult?): List<Fix> {
    val fixes = mutableListOf<Fix>()
    if (diag.vpnActive) fixes += Fix(
        "Turn the VPN off while gaming",
        "A VPN adds a detour to every packet. Unless the VPN route is genuinely faster to your game region, it only adds ms.",
        5
    )
    if (diag.transport == "Wi-Fi") {
        val freq = diag.wifiFreqMhz ?: 0
        if (freq in 2000..3000) fixes += Fix(
            "Switch from 2.4 GHz to 5 GHz Wi-Fi",
            "You are on the crowded 2.4 GHz band. 5 GHz has far less interference and much lower jitter. Same router, different network name usually ends in _5G.",
            5
        )
        val rssi = diag.wifiRssiDbm ?: 0
        if (rssi in -100..-71) fixes += Fix(
            "Wi-Fi signal is weak ($rssi dBm)",
            "Below -70 dBm the radio retries packets, which shows up as ping spikes. Move closer to the router, remove walls between you and it, or raise the router off the floor.",
            5
        ) else if (rssi in -70..-61) fixes += Fix(
            "Wi-Fi signal is only fair ($rssi dBm)",
            "Playable, but retries will spike your ping under load. Closer to the router is the cheapest upgrade there is.",
            3
        )
        fixes += Fix(
            "Compare against mobile data",
            "Run the ping monitor on Wi-Fi, then on mobile data. In many Indonesian homes a good 4G/5G signal beats a congested shared Wi-Fi for jitter, even at lower Mbps.",
            3
        )
    }
    if (diag.transport == "Mobile data") {
        val dbm = diag.mobileSignalDbm ?: 0
        if (dbm in -140..-101) fixes += Fix(
            "Mobile signal is weak ($dbm dBm)",
            "Weak signal means retransmissions and ping spikes. Play near a window, try locking the phone to 4G only if 5G keeps dropping, and test another operator's SIM if you can.",
            5
        )
        fixes += Fix(
            "Keep the radio awake with Game Mode",
            "Mobile radios sleep between packets to save battery, and waking up costs ms on the first packet of every burst. Game Mode holds a keepalive so the radio stays in its fast state.",
            4, action = "gamemode"
        )
    }
    if (diag.batterySaver) fixes += Fix(
        "Battery Saver is on",
        "Battery Saver throttles background network and CPU. Turn it off while gaming, and exempt PingForge and your game from battery optimization.",
        4, action = "battery"
    )
    if (!diag.privateDnsActive) {
        val best = bestDns?.resolver
        fixes += Fix(
            if (best != null) "Set Private DNS to ${best.name}" else "Set a fast Private DNS",
            "Your DNS lookups go to ${diag.dnsServers.firstOrNull() ?: "your ISP resolver"} in plain text, which some ISPs intercept. Private DNS (DNS-over-TLS) cannot be silently hijacked and usually resolves faster. It speeds up lookups and login, not in-game ping itself." +
                if (best != null) " Fastest in your last race: ${best.dotHost}." else " Run the DNS Race tab first to pick the fastest for your line.",
            3, action = "dns"
        )
    }
    val jitter = stats?.jitterMs ?: 0.0
    val loss = stats?.lossPct ?: 0.0
    if (loss > 2.0) fixes += Fix(
        "Packet loss is ${"%.1f".format(loss)}%",
        "Loss above 2% causes rubber-banding no matter how low the average ping is. Causes in order: weak signal, congested Wi-Fi channel, overloaded router, ISP congestion at peak hours. Test at a quiet hour to separate your home from your ISP.",
        5
    )
    if (jitter > 15.0) fixes += Fix(
        "Jitter is high (${"%.0f".format(jitter)} ms)",
        "Your ping swings wildly, which feels worse than a steady higher ping. Usual culprits: someone streaming or uploading on the same connection (run the bufferbloat test), 2.4 GHz interference, or a router that needs a restart.",
        4, action = "bufferbloat"
    )
    fixes += Fix(
        "Restart the router, then re-test",
        "A router that has been up for weeks with a full NAT table adds delay. Power it off for 30 seconds. Boring, free, and it fixes a surprising share of bad-ms cases.",
        2
    )
    fixes += Fix(
        "Pick the closest game region",
        "Distance is physics: Jakarta to Singapore is roughly 15-25 ms of pure travel, to Tokyo 60-80 ms, to US West 170 ms+. No app can beat the speed of light. If your game lets you choose, Singapore or Jakarta servers are your floor.",
        4
    )
    return fixes.sortedByDescending { it.impact }
}

// ---------- Bufferbloat + speed ----------

data class BufferbloatResult(
    val idleMs: Double?,
    val downLoadedMs: Double?,
    val upLoadedMs: Double?,
    val downMbps: Double?,
    val upMbps: Double?,
    val error: String?,
) {
    val downDelta: Double? get() = if (idleMs != null && downLoadedMs != null) downLoadedMs - idleMs else null
    val upDelta: Double? get() = if (idleMs != null && upLoadedMs != null) upLoadedMs - idleMs else null
    val grade: String
        get() {
            val worst = listOfNotNull(downDelta, upDelta).maxOrNull() ?: return "?"
            return when {
                worst <= 5 -> "A+"
                worst <= 15 -> "A"
                worst <= 30 -> "B"
                worst <= 60 -> "C"
                worst <= 120 -> "D"
                else -> "F"
            }
        }
}

private suspend fun tcpSamples(host: String, count: Int): List<Double?> {
    val out = mutableListOf<Double?>()
    tcpPingStream(host, 443, count, intervalMs = 250) { out += it }
    return out
}

suspend fun bufferbloatTest(onPhase: (String) -> Unit): BufferbloatResult = coroutineScope {
    try {
        onPhase("Measuring idle latency")
        val idle = computeStats(tcpSamples("1.1.1.1", 6)).avgMs

        onPhase("Saturating download (25 MB)")
        val downJob = async(Dispatchers.IO) { downloadMbps(25_000_000) }
        delay(600)
        val downLoaded = computeStats(tcpSamples("1.1.1.1", 8)).avgMs
        val downMbps = downJob.await()

        onPhase("Saturating upload (8 MB)")
        val upJob = async(Dispatchers.IO) { uploadMbps(8_000_000) }
        delay(600)
        val upLoaded = computeStats(tcpSamples("1.1.1.1", 8)).avgMs
        val upMbps = upJob.await()

        BufferbloatResult(idle, downLoaded, upLoaded, downMbps, upMbps, null)
    } catch (e: Exception) {
        BufferbloatResult(null, null, null, null, null, e.message ?: "Test failed")
    }
}

private fun downloadMbps(bytes: Int): Double? {
    return try {
        val conn = URL("https://speed.cloudflare.com/__down?bytes=$bytes")
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        val start = System.nanoTime()
        var total = 0L
        conn.inputStream.use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
            }
        }
        val sec = (System.nanoTime() - start) / 1e9
        if (sec <= 0 || total == 0L) null else total * 8.0 / sec / 1_000_000.0
    } catch (e: Exception) {
        null
    }
}

private fun uploadMbps(bytes: Int): Double? {
    return try {
        val conn = URL("https://speed.cloudflare.com/__up?bytes=$bytes")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.setFixedLengthStreamingMode(bytes)
        val chunk = ByteArray(64 * 1024)
        val start = System.nanoTime()
        conn.outputStream.use { out ->
            var sent = 0
            while (sent < bytes) {
                val n = minOf(chunk.size, bytes - sent)
                out.write(chunk, 0, n)
                sent += n
            }
        }
        val code = conn.responseCode
        val sec = (System.nanoTime() - start) / 1e9
        if (code !in 200..299 || sec <= 0) null else bytes * 8.0 / sec / 1_000_000.0
    } catch (e: Exception) {
        null
    }
}

// ---------- Traceroute ----------

data class TraceHop(val ttl: Int, val address: String?, val ms: Double?)

suspend fun traceroute(host: String, maxHops: Int = 20, onHop: (TraceHop) -> Unit) =
    withContext(Dispatchers.IO) {
        val targetIp = try {
            InetAddress.getByName(host).hostAddress
        } catch (e: Exception) {
            null
        }
        for (ttl in 1..maxHops) {
            if (!isActive) break
            var address: String? = null
            var ms: Double? = null
            try {
                val proc = ProcessBuilder(
                    "/system/bin/ping", "-c", "1", "-W", "1", "-t", ttl.toString(), host
                ).redirectErrorStream(true).start()
                val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
                proc.waitFor()
                ms = TIME_RE.find(out)?.groupValues?.get(1)?.toDoubleOrNull()
                address = Regex("""[Ff]rom\s+([\d.]+)""").find(out)?.groupValues?.get(1)
                    ?: Regex("""bytes from\s+([\d.]+)""").find(out)?.groupValues?.get(1)
            } catch (e: Exception) {
                // hop stays silent
            }
            val hop = TraceHop(ttl, address, ms)
            withContext(Dispatchers.Main) { onHop(hop) }
            if (address != null && address == targetIp) break
        }
    }

// ---------- Lag Autopsy: what is actually killing your ms ----------

data class Cause(val name: String, val evidence: String, val confidence: Int, val cure: String)

fun autopsy(diag: DiagInfo, stats: PingStats?, bb: BufferbloatResult?): List<Cause> {
    val causes = mutableListOf<Cause>()
    val avg = stats?.avgMs
    val jitter = stats?.jitterMs ?: 0.0
    val loss = stats?.lossPct ?: 0.0
    if (diag.vpnActive) causes += Cause(
        "VPN detour", "A VPN is active on this connection", 90,
        "Turn the VPN off and re-run the monitor. Compare the two numbers."
    )
    if (avg != null && avg > 120 && jitter < 10 && loss < 1) causes += Cause(
        "Pure distance", "Ping is high (${avg.toInt()} ms) but steady, jitter only ${jitter.toInt()} ms, no loss", 85,
        "This is geography, not a broken connection. Pick a closer game region. Singapore or Jakarta is the floor from Indonesia."
    )
    if (jitter > 15) causes += Cause(
        "Jitter storm", "Ping swings by ${jitter.toInt()} ms sample to sample", 80,
        "Interference or a busy shared link. 5 GHz Wi-Fi, closer to the router, or test mobile data in Duel mode."
    )
    if (loss > 2) causes += Cause(
        "Packet loss", "${"%.1f".format(loss)}% of packets never came back", 85,
        "Weak signal or congestion. Check signal strength below, restart the router, test at a quiet hour."
    )
    val bbWorst = listOfNotNull(bb?.downDelta, bb?.upDelta).maxOrNull()
    if (bbWorst != null && bbWorst > 30) causes += Cause(
        "Bufferbloat", "Latency jumps +${bbWorst.toInt()} ms when the link is busy", 90,
        "Someone streaming or uploading is inflating your ping. Enable SQM/QoS on the router if it has it, or cap downloads while gaming."
    )
    if (diag.transport == "Wi-Fi" && (diag.wifiFreqMhz ?: 0) in 2000..3000) causes += Cause(
        "Crowded 2.4 GHz band", "Connected at ${diag.wifiFreqMhz} MHz", 75,
        "Switch to the 5 GHz network name on the same router."
    )
    if (diag.transport == "Wi-Fi" && (diag.wifiRssiDbm ?: 0) in -100..-71) causes += Cause(
        "Weak Wi-Fi signal", "Signal ${diag.wifiRssiDbm} dBm, below the -70 dBm comfort line", 80,
        "Move closer to the router or remove walls between you and it."
    )
    if (diag.transport == "Mobile data" && (diag.mobileSignalDbm ?: 0) in -140..-101) causes += Cause(
        "Weak mobile signal", "Signal ${diag.mobileSignalDbm} dBm", 80,
        "Play near a window, try 4G-only lock, or Duel-test another operator."
    )
    if (diag.batterySaver) causes += Cause(
        "Battery Saver throttling", "Battery Saver is on right now", 70,
        "Turn it off while gaming and exempt your game from battery optimization."
    )
    if (causes.isEmpty()) causes += Cause(
        "No smoking gun yet",
        if (stats == null) "Run the ping monitor first, then the autopsy has evidence to work with"
        else "Stats look survivable. If the game still feels bad, the problem is likely the game server region or peak-hour ISP congestion",
        50,
        "Run Duel mode Wi-Fi vs mobile data, and test again at peak hour (19:00-23:00) vs late night."
    )
    return causes.sortedByDescending { it.confidence }
}

// ---------- Genre readiness ----------

data class GenreVerdict(val genre: String, val verdict: String, val why: String)

fun genreReadiness(stats: PingStats?): List<GenreVerdict> {
    if (stats?.avgMs == null) return listOf(
        GenreVerdict("MOBA", "No data", "Run the monitor"),
        GenreVerdict("FPS", "No data", "Run the monitor"),
        GenreVerdict("Battle Royale", "No data", "Run the monitor"),
        GenreVerdict("Racing / Fighting", "No data", "Run the monitor"),
    )
    val avg = stats.avgMs
    val jitter = stats.jitterMs ?: 0.0
    val loss = stats.lossPct
    fun verdict(maxAvg: Double, maxJitter: Double, maxLoss: Double): String = when {
        avg <= maxAvg && jitter <= maxJitter && loss <= maxLoss -> "READY"
        avg <= maxAvg * 1.6 && jitter <= maxJitter * 2 && loss <= maxLoss * 2 -> "PLAYABLE"
        else -> "SUFFERING"
    }
    fun why(maxAvg: Double): String =
        "Needs under ${maxAvg.toInt()} ms steady. You: ${avg.toInt()} ms, jitter ${jitter.toInt()} ms, loss ${"%.1f".format(loss)}%"
    return listOf(
        GenreVerdict("MOBA (MLBB, HoK)", verdict(80.0, 15.0, 2.0), why(80.0)),
        GenreVerdict("FPS (Valorant, CODM)", verdict(50.0, 8.0, 1.0), why(50.0)),
        GenreVerdict("Battle Royale (PUBGM, FF)", verdict(90.0, 20.0, 2.0), why(90.0)),
        GenreVerdict("Racing / Fighting", verdict(60.0, 10.0, 1.0), why(60.0)),
    )
}

// ---------- Edge race: resolver choice by resolved server ping ----------

/** Parses A records from a DNS response. Pure, unit-tested. */
fun parseDnsARecords(data: ByteArray, length: Int = data.size): List<String> {
    if (length < 12) return emptyList()
    val qd = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
    val an = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)
    var pos = 12
    fun skipName(p: Int): Int {
        var i = p
        while (i < length) {
            val len = data[i].toInt() and 0xFF
            if (len == 0) return i + 1
            if (len and 0xC0 == 0xC0) return i + 2 // compression pointer
            i += 1 + len
        }
        return i
    }
    repeat(qd) {
        pos = skipName(pos) + 4
        if (pos > length) return emptyList()
    }
    val out = mutableListOf<String>()
    repeat(an) {
        pos = skipName(pos)
        if (pos + 10 > length) return out
        val type = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
        val rdlen = ((data[pos + 8].toInt() and 0xFF) shl 8) or (data[pos + 9].toInt() and 0xFF)
        pos += 10
        if (type == 1 && rdlen == 4 && pos + 4 <= length) {
            out += (0..3).joinToString(".") { (data[pos + it].toInt() and 0xFF).toString() }
        }
        pos += rdlen
        if (pos > length) return out
    }
    return out
}

/** QTYPE of the first question in a DNS query, or null. */
fun dnsQueryType(query: ByteArray): Int? {
    if (query.size < 17) return null
    var pos = 12
    while (pos < query.size) {
        val len = query[pos].toInt() and 0xFF
        if (len == 0) {
            pos++
            break
        }
        pos += 1 + len
    }
    if (pos + 2 > query.size) return null
    return ((query[pos].toInt() and 0xFF) shl 8) or (query[pos + 1].toInt() and 0xFF)
}

/** Empty NOERROR response, used to suppress AAAA when IPv6 is slower. */
fun buildEmptyDnsResponse(query: ByteArray): ByteArray {
    val resp = query.copyOf()
    if (resp.size >= 12) {
        resp[2] = (resp[2].toInt() or 0x80).toByte() // QR
        resp[3] = (resp[3].toInt() or 0x80).toByte() // RA, rcode 0
        resp[6] = 0; resp[7] = 0 // ANCOUNT 0
        resp[8] = 0; resp[9] = 0
        resp[10] = 0; resp[11] = 0
    }
    return resp
}

suspend fun dnsResolveA(serverIp: String, qname: String): Pair<Double, List<String>>? =
    withContext(Dispatchers.IO) {
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 2500
                val id = (System.nanoTime() and 0xFFFF).toInt()
                val query = buildDnsQuery(id, qname)
                val dest = InetSocketAddress(InetAddress.getByName(serverIp), 53)
                val start = System.nanoTime()
                socket.send(DatagramPacket(query, query.size, dest))
                val buf = ByteArray(4096)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                val ms = (System.nanoTime() - start) / 1_000_000.0
                if (!isValidDnsResponse(buf, resp.length, id)) null
                else ms to parseDnsARecords(buf, resp.length)
            }
        } catch (e: Exception) {
            null
        }
    }

data class EdgeResult(
    val resolver: DnsResolver,
    val lookupMs: Double?,
    val edgeIp: String?,
    val edgeMs: Double?,
) {
    val totalMs: Double? get() = if (lookupMs != null && edgeMs != null) lookupMs + edgeMs else null
}

/**
 * Races resolvers by the latency of the edge IP they hand back, not just
 * lookup speed. EDNS Client Subnet means different resolvers can send a
 * Jakarta player to Singapore or to Tokyo for the same hostname.
 */
suspend fun edgeRace(domains: List<String> = listOf("www.youtube.com", "www.google.com")): List<EdgeResult> =
    coroutineScope {
        RESOLVERS.map { resolver ->
            async {
                var best: EdgeResult? = null
                for (domain in domains) {
                    val resolved = dnsResolveA(resolver.ip, domain) ?: continue
                    val ip = resolved.second.firstOrNull() ?: continue
                    val samples = mutableListOf<Double?>()
                    tcpPingStream(ip, 443, 3, intervalMs = 150) { samples += it }
                    val edgeMs = computeStats(samples).avgMs
                    val candidate = EdgeResult(resolver, resolved.first, ip, edgeMs)
                    if (best == null || (candidate.totalMs ?: Double.MAX_VALUE) <
                        (best!!.totalMs ?: Double.MAX_VALUE)
                    ) best = candidate
                }
                best ?: EdgeResult(resolver, null, null, null)
            }
        }.map { it.await() }.sortedBy { it.totalMs ?: Double.MAX_VALUE }
    }

// ---------- UDP / STUN probe: game-like packets ----------

fun buildStunBindingRequest(txId: ByteArray): ByteArray {
    val packet = ByteArray(20)
    packet[0] = 0x00; packet[1] = 0x01 // Binding Request
    packet[4] = 0x21; packet[5] = 0x12; packet[6] = 0xA4.toByte(); packet[7] = 0x42 // magic cookie
    txId.copyInto(packet, 8, 0, minOf(12, txId.size))
    return packet
}

fun isStunBindingResponse(data: ByteArray, length: Int, txId: ByteArray): Boolean {
    if (length < 20) return false
    if (data[0].toInt() != 0x01 || data[1].toInt() != 0x01) return false // Binding Success
    if (data[4].toInt() and 0xFF != 0x21 || data[5].toInt() and 0xFF != 0x12) return false
    for (i in 0 until 12) {
        if (data[8 + i] != txId[i]) return false
    }
    return true
}

data class UdpProbeResult(val server: String, val stats: PingStats)

suspend fun stunProbe(host: String, port: Int, count: Int = 10): UdpProbeResult =
    withContext(Dispatchers.IO) {
        val samples = mutableListOf<Double?>()
        val addr = try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            null
        }
        if (addr == null) {
            repeat(count) { samples += null }
            return@withContext UdpProbeResult("$host:$port", computeStats(samples))
        }
        val socket = DatagramSocket()
        socket.soTimeout = 2000
        repeat(count) { i ->
            val sample: Double? = try {
                run {
                    val txId = ByteArray(12) { (System.nanoTime() shr (it * 5)).toByte() }
                    val request = buildStunBindingRequest(txId)
                    val start = System.nanoTime()
                    socket.send(DatagramPacket(request, request.size, InetSocketAddress(addr, port)))
                    val buf = ByteArray(512)
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    val ms = (System.nanoTime() - start) / 1_000_000.0
                    if (isStunBindingResponse(buf, resp.length, txId)) ms else null
                }
            } catch (e: Exception) {
                null
            }
            samples += sample
            if (i < count - 1) delay(200)
        }
        socket.close()
        UdpProbeResult("$host:$port", computeStats(samples))
    }

// ---------- Wi-Fi channel recommendation ----------

data class ScanAp(val ssid: String, val freqMhz: Int, val rssiDbm: Int)

fun wifiChannel(freqMhz: Int): Int = when {
    freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
    freqMhz == 2484 -> 14
    freqMhz in 5000..5900 -> (freqMhz - 5000) / 5
    freqMhz in 5955..7115 -> (freqMhz - 5950) / 5
    else -> 0
}

/**
 * Scores 2.4 GHz channels 1/6/11 by overlapping AP signal strength and
 * returns the least crowded, with the score table. Pure, unit-tested.
 */
fun recommend24Channel(aps: List<ScanAp>): Pair<Int, Map<Int, Int>> {
    val scores = mutableMapOf(1 to 0, 6 to 0, 11 to 0)
    for (ap in aps) {
        val ch = wifiChannel(ap.freqMhz)
        if (ch !in 1..14) continue
        val weight = (ap.rssiDbm + 100).coerceIn(1, 70)
        for (candidate in listOf(1, 6, 11)) {
            val distance = kotlin.math.abs(ch - candidate)
            if (distance < 5) {
                scores[candidate] = (scores[candidate] ?: 0) + weight * (5 - distance) / 5
            }
        }
    }
    val best = scores.entries.minByOrNull { it.value }?.key ?: 1
    return best to scores
}
