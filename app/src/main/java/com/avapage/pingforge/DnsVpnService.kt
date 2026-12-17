package com.avapage.pingforge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Always-on live optimizing DNS Boost.
 *
 * A DNS-only VPN: system DNS points at a fake 10.99.0.1 inside the tunnel,
 * and every well-known resolver IP is routed in too, so apps with hardcoded
 * 8.8.8.8 get intercepted as well. Each query is answered from a 30-second
 * cache when possible, otherwise forwarded to the fastest resolver measured
 * on this line. Game traffic never enters the tunnel.
 *
 * Live optimization loop, every 60 seconds and on every network change:
 * re-measures the current resolver against challengers and hot-swaps when a
 * challenger wins three checks in a row by a real margin. A watchdog swaps
 * to a fallback if the current resolver starts failing. Every action lands
 * in the optimization feed.
 */
class DnsVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tun: ParcelFileDescriptor? = null
    private var readerJob: Job? = null
    private var optimizerJob: Job? = null
    private val cache = DnsCache()
    @Volatile private var resolverIp: String = "1.1.1.1"
    @Volatile private var resolverName: String = "Cloudflare"
    @Volatile private var failStreak: Int = 0
    @Volatile private var firewallMode: Boolean = false
    @Volatile private var gamePackage: String? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown(userStopped = true)
            stopSelf()
            return START_NOT_STICKY
        }
        val prefs = getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        // Null intent happens on always-on VPN start after reboot:
        // self-configure from the persisted choice.
        resolverIp = intent?.getStringExtra(EXTRA_RESOLVER_IP)
            ?: prefs.getString("boost_resolver_ip", "1.1.1.1") ?: "1.1.1.1"
        resolverName = intent?.getStringExtra(EXTRA_RESOLVER_NAME)
            ?: prefs.getString("boost_resolver_name", "Cloudflare") ?: "Cloudflare"
        val newFirewall = intent?.getBooleanExtra(EXTRA_FIREWALL, prefs.getBoolean("boost_firewall", false))
            ?: prefs.getBoolean("boost_firewall", false)
        val newGame = intent?.getStringExtra(EXTRA_GAME_PACKAGE)
            ?: prefs.getString("boost_game_package", null)
        if (tun != null && (newFirewall != firewallMode || newGame != gamePackage)) {
            OptimizerEvents.log(this, "Match Firewall ${if (newFirewall) "ON, background apps paused, game bypasses tunnel" else "OFF, DNS-only mode"}")
            shutdown(userStopped = false)
        }
        firewallMode = newFirewall
        gamePackage = newGame
        if (firewallMode) {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true) {
                firewallMode = false
                OptimizerEvents.log(this, "Captive portal detected, Match Firewall suspended so Wi-Fi sign-in works")
            }
        }
        prefs.edit()
            .putBoolean("boost_enabled", true)
            .putBoolean("boost_firewall", firewallMode)
            .putString("boost_game_package", gamePackage)
            .putString("boost_resolver_ip", resolverIp)
            .putString("boost_resolver_name", resolverName)
            .apply()

        startInForeground()
        if (tun == null) {
            val established = establishTunnel()
            if (established == null) {
                _running.value = false
                _error.value = "Android refused the VPN tunnel. Another VPN may be active, or consent was revoked."
                OptimizerEvents.log(this, "Boost failed to start: tunnel refused")
                stopSelf()
                return START_NOT_STICKY
            }
            tun = established
            _error.value = null
            startReader(established)
            startOptimizerLoop()
            registerNetworkCallback()
            OptimizerEvents.log(this, "DNS Boost ON via $resolverName ($resolverIp), live optimizing" + if (firewallMode) ", Match Firewall ON" else "")
        }
        _running.value = true
        _firewallActive.value = firewallMode
        _activeResolver.value = "$resolverName ($resolverIp)"
        updateNotification()
        return START_STICKY
    }

    private fun establishTunnel(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(if (firewallMode) "PingForge Match Firewall" else "PingForge DNS Boost")
            .setMetered(firewallMode)
            .setMtu(1500)
            .addAddress("10.99.0.2", 32)
            .addDnsServer("10.99.0.1")
            .addRoute("10.99.0.1", 32)
        if (firewallMode) {
            // Match Firewall: all IPv4 enters the tunnel. The game and
            // PingForge bypass it completely; DNS is forwarded; every
            // other background packet is dropped, pausing background
            // apps so they cannot saturate the uplink mid-match.
            try {
                builder.addRoute("0.0.0.0", 0)
            } catch (e: Exception) {
                // fall back to DNS routes below
            }
        }
        // Intercept hardcoded DNS too. Dedupe: chosen resolver may be in list.
        for (ip in INTERCEPT_IPS.distinct()) {
            try {
                builder.addRoute(ip, 32)
            } catch (e: Exception) {
                // skip a bad route, keep the rest
            }
        }
        // IPv4-only tunnel would otherwise block all IPv6 traffic.
        try {
            builder.allowFamily(OsConstants.AF_INET6)
        } catch (e: Exception) {
            // older path, tunnel still works for IPv4
        }
        try {
            builder.addDisallowedApplication(packageName)
        } catch (e: Exception) {
            // Forwarding sockets are protect()ed either way.
        }
        val game = gamePackage
        if (firewallMode && !game.isNullOrEmpty()) {
            try {
                builder.addDisallowedApplication(game)
            } catch (e: Exception) {
                OptimizerEvents.log(this, "Game package $game not found, firewall would pause it too")
            }
        }
        return try {
            builder.establish()
        } catch (e: Exception) {
            null
        }
    }

    private fun startReader(descriptor: ParcelFileDescriptor) {
        val input = FileInputStream(descriptor.fileDescriptor)
        val output = FileOutputStream(descriptor.fileDescriptor)
        val writeLock = Any()
        readerJob = scope.launch {
            val buffer = ByteArray(32767)
            while (true) {
                val length = try {
                    input.read(buffer)
                } catch (e: Exception) {
                    break
                }
                if (length <= 0) {
                    if (length < 0) break else continue
                }
                // Fast drop path: in firewall mode most packets are
                // background traffic. Check protocol and port in place,
                // allocate nothing, count and drop.
                if (firewallMode && !isDnsPacket(buffer, length)) {
                    _droppedPackets.value += 1
                    _droppedBytes.value += length
                    continue
                }
                val packet = buffer.copyOf(length)
                val parsed = parseUdpDnsPacket(packet) ?: continue
                launch {
                    val started = System.nanoTime()
                    val suppressAaaa = getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                        .getBoolean("suppress_aaaa", false)
                    val cached = cache.get(parsed.payload)
                    val stale = if (cached == null) cache.getStale(parsed.payload) else null
                    if (stale != null) {
                        // Serve-stale: answer now, refresh in background so
                        // a loss burst never stalls a mid-session lookup.
                        launch {
                            forwardQueryHedged(parsed.payload)?.also { cache.put(parsed.payload, it) }
                        }
                    }
                    val answer = when {
                        suppressAaaa && dnsQueryType(parsed.payload) == 28 ->
                            buildEmptyDnsResponse(parsed.payload)
                        cached != null -> cached
                        stale != null -> stale
                        else -> forwardQueryHedged(parsed.payload)?.also {
                            cache.put(parsed.payload, it)
                        }
                    }
                    if (answer != null) {
                        if (cached != null || stale != null) _cacheHits.value = cache.hits
                        val response = buildUdpResponsePacket(
                            srcIp = parsed.dstIp,
                            dstIp = parsed.srcIp,
                            srcPort = parsed.dstPort,
                            dstPort = parsed.srcPort,
                            payload = answer,
                        )
                        synchronized(writeLock) {
                            try {
                                output.write(response)
                            } catch (e: Exception) {
                                // tunnel closing
                            }
                        }
                        _queriesHandled.value += 1
                        _lastQueryMs.value = (System.nanoTime() - started) / 1_000_000.0
                        failStreak = 0
                    } else {
                        failStreak++
                        if (failStreak >= 5) {
                            failStreak = 0
                            watchdogFallback()
                        }
                    }
                }
            }
        }
    }

    private fun forwardQuery(payload: ByteArray): ByteArray? {
        return try {
            DatagramSocket().use { socket ->
                protect(socket)
                socket.soTimeout = 3000
                val dest = InetSocketAddress(InetAddress.getByName(resolverIp), 53)
                socket.send(DatagramPacket(payload, payload.size, dest))
                val buf = ByteArray(4096)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                buf.copyOf(resp.length)
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Hedged query: if the active resolver has not answered in 25 ms,
     * fire a parallel query to the next resolver and take the first
     * answer. Falls back to DNS-over-TLS when plain UDP 53 is blocked
     * or intercepted by the carrier.
     */
    private suspend fun forwardQueryHedged(payload: ByteArray): ByteArray? = coroutineScope {
        val secondary = RESOLVERS.firstOrNull { it.ip != resolverIp }
        val primary = async(Dispatchers.IO) { forwardQuery(payload) }
        val hedge = async(Dispatchers.IO) {
            delay(25)
            if (primary.isCompleted) null
            else secondary?.let { forwardQueryTo(payload, it.ip) }
        }
        var result: ByteArray? = null
        while (result == null && (!primary.isCompleted || !hedge.isCompleted)) {
            if (primary.isCompleted) result = primary.await()
            if (result == null && hedge.isCompleted) result = hedge.await()
            if (result == null) delay(5)
        }
        if (result == null) {
            result = forwardDoT(payload)
            if (result != null) {
                OptimizerEvents.log(this@DnsVpnService, "UDP 53 blocked or intercepted, answered via DNS-over-TLS fallback")
            }
        }
        result
    }

    private fun forwardQueryTo(payload: ByteArray, serverIp: String): ByteArray? {
        return try {
            DatagramSocket().use { socket ->
                protect(socket)
                socket.soTimeout = 3000
                val dest = InetSocketAddress(InetAddress.getByName(serverIp), 53)
                socket.send(DatagramPacket(payload, payload.size, dest))
                val buf = ByteArray(4096)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                buf.copyOf(resp.length)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun forwardDoT(payload: ByteArray): ByteArray? {
        val dotHost = RESOLVERS.firstOrNull { it.ip == resolverIp }?.dotHost ?: return null
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val socket = factory.createSocket() as SSLSocket
            protect(socket as Socket)
            socket.soTimeout = 4000
            val params = socket.sslParameters
            params.serverNames = listOf(SNIHostName(dotHost))
            socket.sslParameters = params
            socket.connect(InetSocketAddress(InetAddress.getByName(resolverIp), 853), 4000)
            socket.startHandshake()
            val out = socket.getOutputStream()
            out.write((payload.size shr 8) and 0xFF)
            out.write(payload.size and 0xFF)
            out.write(payload)
            out.flush()
            val input = socket.getInputStream()
            val hi = input.read(); val lo = input.read()
            if (hi < 0 || lo < 0) {
                socket.close()
                return null
            }
            val len = (hi shl 8) or lo
            val answer = ByteArray(len)
            var read = 0
            while (read < len) {
                val n = input.read(answer, read, len - read)
                if (n < 0) break
                read += n
            }
            socket.close()
            if (read == len) answer else null
        } catch (e: Exception) {
            null
        }
    }

    /** Current resolver is failing: swap to a known-good fallback now. */
    private fun watchdogFallback() {
        val fallback = RESOLVERS.firstOrNull { it.ip != resolverIp } ?: return
        OptimizerEvents.log(
            this,
            "Watchdog: $resolverName failing, hot-swapping DNS to ${fallback.name} (${fallback.ip})"
        )
        swapResolver(fallback.ip, fallback.name, reason = "watchdog")
    }

    private fun swapResolver(ip: String, name: String, reason: String) {
        resolverIp = ip
        resolverName = name
        cache.clear()
        getSharedPreferences("pingforge", Context.MODE_PRIVATE).edit()
            .putString("boost_resolver_ip", ip)
            .putString("boost_resolver_name", name)
            .apply()
        _activeResolver.value = "$name ($ip)"
        updateNotification()
    }

    /**
     * Every 60s: measure current resolver vs the top challengers.
     * Hot-swap only on a repeated, real win. Prefetch warms the cache.
     */
    private fun startOptimizerLoop() {
        optimizerJob?.cancel()
        optimizerJob = scope.launch {
            var winStreak = 0
            var streakCandidate: DnsResolver? = null
            delay(20_000)
            while (true) {
                try {
                    val currentMs = dnsQueryOnce(resolverIp, "www.google.com")
                    val challengers = RESOLVERS.filter { it.ip != resolverIp }.take(5)
                    var best: Pair<DnsResolver, Double>? = null
                    for (c in challengers) {
                        val ms = dnsQueryOnce(c.ip, "www.cloudflare.com") ?: continue
                        if (best == null || ms < best.second) best = c to ms
                    }
                    if (best != null && isResolverWin(currentMs, best.second)) {
                        if (streakCandidate?.ip == best.first.ip) winStreak++ else {
                            streakCandidate = best.first
                            winStreak = 1
                        }
                        if (shouldSwapResolver(currentMs, best.second, winStreak)) {
                            OptimizerEvents.log(
                                this@DnsVpnService,
                                "Live optimize: ${best.first.name} ${best.second.toInt()} ms beats " +
                                    "$resolverName ${currentMs?.toInt()} ms 3 checks in a row, hot-swapping DNS"
                            )
                            swapResolver(best.first.ip, best.first.name, reason = "faster")
                            winStreak = 0
                            streakCandidate = null
                        }
                    } else {
                        winStreak = 0
                        streakCandidate = null
                    }
                    // Warm upstream cache for hosts games resolve constantly.
                    for (host in listOf("www.google.com", "www.cloudflare.com", "play.google.com")) {
                        dnsQueryOnce(resolverIp, host)
                    }
                    updateNotification()
                } catch (e: Exception) {
                    // loop must survive measurement failures
                }
                delay(60_000)
            }
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                OptimizerEvents.log(this@DnsVpnService, "Network changed, re-optimizing DNS route")
                cache.clear()
                scope.launch {
                    val ms = dnsQueryOnce(resolverIp, "www.google.com")
                    if (ms == null) {
                        watchdogFallback()
                    } else {
                        OptimizerEvents.log(
                            this@DnsVpnService,
                            "Re-check after network change: $resolverName answering in ${ms.toInt()} ms"
                        )
                    }
                }
            }
        }
        networkCallback = callback
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (e: Exception) {
            // optimizer loop still covers changes within 60s
        }
    }

    private fun shutdown(userStopped: Boolean) {
        readerJob?.cancel(); readerJob = null
        optimizerJob?.cancel(); optimizerJob = null
        networkCallback?.let {
            try {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .unregisterNetworkCallback(it)
            } catch (e: Exception) {
                // already gone
            }
        }
        networkCallback = null
        try {
            tun?.close()
        } catch (e: Exception) {
            // already closed
        }
        tun = null
        _running.value = false
        _firewallActive.value = false
        _activeResolver.value = null
        if (userStopped) {
            getSharedPreferences("pingforge", Context.MODE_PRIVATE).edit()
                .putBoolean("boost_enabled", false).apply()
            OptimizerEvents.log(this, "DNS Boost OFF (stopped by user)")
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // not foreground
        }
    }

    override fun onRevoke() {
        OptimizerEvents.log(this, "DNS Boost revoked by Android or another VPN app")
        shutdown(userStopped = false)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdown(userStopped = false)
        super.onDestroy()
    }

    private fun startInForeground() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            // VPN session still runs; system shows its own VPN indicator.
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
            // notification is informational
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "DNS Boost", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Always-on live optimizing DNS" }
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2, Intent(this, DnsVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("PingForge Boost always on")
            .setContentText(
                "DNS via $resolverName · ${_queriesHandled.value} queries · " +
                    "${_cacheHits.value} cache hits · live optimizing"
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.avapage.pingforge.STOP_DNS_BOOST"
        const val EXTRA_RESOLVER_IP = "resolver_ip"
        const val EXTRA_RESOLVER_NAME = "resolver_name"
        const val EXTRA_FIREWALL = "firewall"
        const val EXTRA_GAME_PACKAGE = "game_package"
        private const val CHANNEL_ID = "dnsboost"
        private const val NOTIF_ID = 1002

        val INTERCEPT_IPS = listOf(
            "1.1.1.1", "1.0.0.1",
            "8.8.8.8", "8.8.4.4",
            "9.9.9.9", "149.112.112.112",
            "94.140.14.14", "94.140.15.15", "94.140.14.140", "94.140.14.141",
            "45.90.28.0", "45.90.30.0",
            "76.76.2.0", "76.76.10.0",
            "208.67.222.222", "208.67.220.220",
            "185.228.168.9", "185.228.169.9",
            "223.5.5.5", "223.6.6.6",
        )

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        private val _activeResolver = MutableStateFlow<String?>(null)
        val activeResolver: StateFlow<String?> = _activeResolver
        private val _queriesHandled = MutableStateFlow(0)
        val queriesHandled: StateFlow<Int> = _queriesHandled
        private val _cacheHits = MutableStateFlow(0)
        val cacheHits: StateFlow<Int> = _cacheHits
        private val _lastQueryMs = MutableStateFlow<Double?>(null)
        val lastQueryMs: StateFlow<Double?> = _lastQueryMs
        private val _error = MutableStateFlow<String?>(null)
        private val _firewallActive = MutableStateFlow(false)
        val firewallActive: StateFlow<Boolean> = _firewallActive
        private val _droppedPackets = MutableStateFlow(0)
        val droppedPackets: StateFlow<Int> = _droppedPackets
        private val _droppedBytes = MutableStateFlow(0)
        val droppedBytes: StateFlow<Int> = _droppedBytes
        val error: StateFlow<String?> = _error

        fun start(
            context: Context,
            resolverIp: String,
            resolverName: String,
            firewall: Boolean = false,
            gamePackage: String? = null,
        ) {
            val intent = Intent(context, DnsVpnService::class.java)
                .putExtra(EXTRA_RESOLVER_IP, resolverIp)
                .putExtra(EXTRA_RESOLVER_NAME, resolverName)
                .putExtra(EXTRA_FIREWALL, firewall)
                .putExtra(EXTRA_GAME_PACKAGE, gamePackage)
            context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, DnsVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}

// ---------- IPv4/UDP packet handling (pure, unit-tested) ----------

data class ParsedUdpPacket(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val payload: ByteArray,
)

/** Parses an IPv4/UDP packet. Returns null unless it is UDP to port 53. */
/** In-place IPv4 UDP/53 check, no allocation. */
fun isDnsPacket(data: ByteArray, length: Int): Boolean {
    if (length < 28) return false
    if ((data[0].toInt() ushr 4) != 4) return false
    val ihl = (data[0].toInt() and 0x0F) * 4
    if (ihl < 20 || length < ihl + 8) return false
    if ((data[9].toInt() and 0xFF) != 17) return false
    val dstPort = ((data[ihl + 2].toInt() and 0xFF) shl 8) or (data[ihl + 3].toInt() and 0xFF)
    return dstPort == 53
}

fun parseUdpDnsPacket(packet: ByteArray): ParsedUdpPacket? {
    if (packet.size < 28) return null
    val version = (packet[0].toInt() shr 4) and 0xF
    if (version != 4) return null
    val ihl = (packet[0].toInt() and 0xF) * 4
    if (ihl < 20 || packet.size < ihl + 8) return null
    if (packet[9].toInt() and 0xFF != 17) return null // UDP only
    // Drop fragments: MF flag or non-zero fragment offset.
    val fragField = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
    if (fragField and 0x3FFF != 0) return null
    val totalLength = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
    val end = minOf(packet.size, if (totalLength > 0) totalLength else packet.size)
    val srcIp = packet.copyOfRange(12, 16)
    val dstIp = packet.copyOfRange(16, 20)
    val srcPort = ((packet[ihl].toInt() and 0xFF) shl 8) or (packet[ihl + 1].toInt() and 0xFF)
    val dstPort = ((packet[ihl + 2].toInt() and 0xFF) shl 8) or (packet[ihl + 3].toInt() and 0xFF)
    if (dstPort != 53) return null
    val udpLength = ((packet[ihl + 4].toInt() and 0xFF) shl 8) or (packet[ihl + 5].toInt() and 0xFF)
    val payloadEnd = if (udpLength >= 8) minOf(end, ihl + udpLength) else end
    if (payloadEnd <= ihl + 8) return null
    val payload = packet.copyOfRange(ihl + 8, payloadEnd)
    return ParsedUdpPacket(srcIp, dstIp, srcPort, dstPort, payload)
}

fun ipChecksum(header: ByteArray, length: Int): Int {
    var sum = 0L
    var i = 0
    while (i < length - 1) {
        sum += ((header[i].toInt() and 0xFF) shl 8) or (header[i + 1].toInt() and 0xFF)
        i += 2
    }
    if (i < length) sum += (header[i].toInt() and 0xFF) shl 8
    while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
    return (sum.inv() and 0xFFFF).toInt()
}

/** Builds an IPv4/UDP packet. UDP checksum 0 is legal for IPv4. */
fun buildUdpResponsePacket(
    srcIp: ByteArray,
    dstIp: ByteArray,
    srcPort: Int,
    dstPort: Int,
    payload: ByteArray,
): ByteArray {
    val totalLength = 20 + 8 + payload.size
    val packet = ByteArray(totalLength)
    packet[0] = 0x45 // IPv4, IHL 5
    packet[2] = (totalLength shr 8).toByte()
    packet[3] = totalLength.toByte()
    packet[6] = 0x40 // Don't Fragment
    packet[8] = 64 // TTL
    packet[9] = 17 // UDP
    srcIp.copyInto(packet, 12)
    dstIp.copyInto(packet, 16)
    val checksum = ipChecksum(packet, 20)
    packet[10] = (checksum shr 8).toByte()
    packet[11] = checksum.toByte()
    packet[20] = (srcPort shr 8).toByte()
    packet[21] = srcPort.toByte()
    packet[22] = (dstPort shr 8).toByte()
    packet[23] = dstPort.toByte()
    val udpLength = 8 + payload.size
    packet[24] = (udpLength shr 8).toByte()
    packet[25] = udpLength.toByte()
    payload.copyInto(packet, 28)
    return packet
}
