package com.avapage.pingforge

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ContentResolver
import android.net.VpnService
import android.os.PowerManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val Bg = Color(0xFF0A0E14)
private val Panel = Color(0xFF111927)
private val Panel2 = Color(0xFF16202F)
private val Line = Color(0xFF22314A)
private val Accent = Color(0xFF00E5A0)
private val Heat = Color(0xFFFF7A1A)
private val Warn = Color(0xFFFFC24B)
private val Bad = Color(0xFFFF4D5E)
private val TextMain = Color(0xFFE8EEF6)
private val TextDim = Color(0xFF8CA0B8)

val KNOWN_GAMES = listOf(
    "Mobile Legends" to "com.mobile.legends",
    "PUBG Mobile" to "com.tencent.ig",
    "Free Fire" to "com.dts.freefireth",
    "Free Fire MAX" to "com.dts.freefiremax",
    "COD Mobile" to "com.activision.callofduty.shooter",
    "Honor of Kings" to "com.levelinfinite.sgameGlobal",
    "Wild Rift" to "com.riotgames.league.wildrift",
    "Genshin Impact" to "com.miHoYo.GenshinImpact",
    "Roblox" to "com.roblox.client",
    "Clash of Clans" to "com.supercell.clashofclans",
    "Clash Royale" to "com.supercell.clashroyale",
    "EA FC Mobile" to "com.ea.gp.fifamobile",
    "Mobile Legends VN" to "com.vng.mlbbvn",
    "PUBG Mobile KR" to "com.pubg.krmobile",
    "PUBG Mobile VN" to "com.vng.pubgmobile",
    "BGMI" to "com.pubg.imobile",
    "COD Mobile Garena" to "com.garena.game.codm",
    "COD Mobile VN" to "com.vng.codmvn",
    "Roblox VN" to "com.roblox.client.vnggames",
)

data class Sample(val ms: Double?, val at: Long)
data class HistoryEntry(
    val at: Long, val label: String, val avg: Double,
    val jitter: Double, val loss: Double, val transport: String,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Bg, surface = Panel, primary = Accent,
                    onBackground = TextMain, onSurface = TextMain,
                )
            ) { PingForgeApp() }
        }
    }
}

private fun fmtMs(v: Double?): String = if (v == null) "--" else "${v.toInt()} ms"
private fun fmt1(v: Double): String = "%.1f".format(v)
private fun timeOf(at: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(at))

private fun gradeColor(grade: String): Color = when (grade) {
    "S", "A", "A+" -> Accent
    "B" -> Color(0xFF7DE08A)
    "C" -> Warn
    "D" -> Heat
    else -> Bad
}

private fun loadHistory(context: Context): List<HistoryEntry> {
    val raw = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        .getString("history", "") ?: ""
    return raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
        val p = line.split("|")
        if (p.size < 6) null else try {
            HistoryEntry(p[0].toLong(), p[1], p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5])
        } catch (e: Exception) {
            null
        }
    }
}

private fun saveHistory(context: Context, entries: List<HistoryEntry>) {
    val raw = entries.takeLast(200).joinToString("\n") {
        "${it.at}|${it.label}|${it.avg}|${it.jitter}|${it.loss}|${it.transport}"
    }
    context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        .edit().putString("history", raw).apply()
}

private fun openPrivateDnsSettings(context: Context) {
    val candidates = listOf(
        Intent("android.settings.PRIVATE_DNS_SETTINGS"),
        Intent(Settings.ACTION_WIRELESS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return
        } catch (e: Exception) {
            // try next
        }
    }
}

private fun openBatteryExemption(context: Context) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
        )
    } catch (e: Exception) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e2: Exception) {
            Toast.makeText(context, "Open Settings > Apps > PingForge > Battery", Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun PanelBox(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(14.dp))
            .border(1.dp, Line, RoundedCornerShape(14.dp))
            .padding(16.dp)
    ) { Column { content() } }
}

@Composable
private fun SectionTitle(text: String, sub: String? = null) {
    Text(text, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    if (sub != null) {
        Spacer(Modifier.height(2.dp))
        Text(sub, color = TextDim, fontSize = 12.sp)
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (selected) Accent else Panel2, RoundedCornerShape(999.dp))
            .border(1.dp, if (selected) Accent else Line, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF04241A) else TextMain,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ActionButton(text: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) Bad else Accent,
            contentColor = if (danger) Color.White else Color(0xFF04241A),
            disabledContainerColor = Panel2,
            disabledContentColor = TextDim,
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(text, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp) }
}

@Composable
private fun GhostButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Panel2, RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun StatCell(label: String, value: String, color: Color = TextMain) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(label, color = TextDim, fontSize = 10.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun RowKV(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(12.dp))
        Text(value, color = TextMain, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Sparkline(samples: List<Sample>) {
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(Color(0xFF0D1420), RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp))
    ) {
        val okMax = samples.mapNotNull { it.ms }.maxOrNull() ?: 100.0
        val scaleMax = maxOf(120.0, okMax * 1.15)
        // gridlines at 50 / 100 / 200 ms
        for (g in listOf(50.0, 100.0, 200.0)) {
            if (g < scaleMax) {
                val y = size.height - (g / scaleMax * size.height).toFloat()
                drawLine(Line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
        }
        if (samples.size >= 2) {
            val stepX = size.width / (samples.size - 1).coerceAtLeast(1)
            val path = Path()
            var started = false
            samples.forEachIndexed { i, s ->
                val x = i * stepX
                if (s.ms == null) {
                    drawCircle(Bad, radius = 4f, center = Offset(x, size.height - 6f))
                    started = false
                } else {
                    val y = size.height - (s.ms / scaleMax * size.height).toFloat()
                    if (!started) {
                        path.moveTo(x, y); started = true
                    } else path.lineTo(x, y)
                    val c = when {
                        s.ms <= 60 -> Accent
                        s.ms <= 120 -> Warn
                        else -> Bad
                    }
                    drawCircle(c, radius = 3f, center = Offset(x, y))
                }
            }
            drawPath(path, Accent, style = Stroke(width = 2.5f))
        }
    }
}


const val TERMS_VERSION = 1

val TERMS_TEXT = """
PINGFORGE TERMS OF USE AND PRIVACY, version 1

1. What PingForge does
PingForge measures your connection (ping, jitter, packet loss, DNS speed, bufferbloat, route), diagnoses why your ms is bad, and, only when you tap Activate Boost and approve the Android VPN consent dialog, actively optimizes DNS for every app on the phone.

2. The DNS Boost VPN, plainly
Boost uses Android's VPN interface for DNS only. System DNS and apps with hardcoded DNS servers have their DNS queries intercepted inside the phone and forwarded to the fastest public resolver measured on your connection. Your game traffic, browsing, and all other traffic never enter the tunnel and are not routed through any server of ours. We operate no servers. The only parties who see your DNS queries are the public resolver you end up using (for example Cloudflare or Google), exactly as if you had set that resolver yourself. Upstream DNS forwarding is plain UDP, so your ISP can still see that DNS queries exist. If you set a strict Private DNS hostname in Android settings, Android bypasses Boost DNS and the app will warn you.

3. Live optimization
While Boost is on, PingForge re-measures resolvers about once a minute and on network changes, hot-swaps to a faster resolver when one wins repeatedly, caches DNS answers for up to 30 seconds, warms the cache for common hosts, and keeps the mobile radio awake with a small ping heartbeat. Every action is written to the optimization feed in the app. Boost can be always-on: it restarts after reboot if you left it enabled, and Android's own Always-on VPN setting can enforce it.

4. Other actions Boost may take, each behind its own approval
Do Not Disturb control (only if you grant notification policy access; your previous setting is restored when Boost stops), pausing automatic account sync while gaming (restored when Boost stops), wake lock and low-latency Wi-Fi lock, and a live-ping notification. Location permission is optional and only lets Android reveal your Wi-Fi name. Deny any approval and the rest still works.

5. Data usage and battery
The bufferbloat test transfers about 33 MB. DNS races, ping monitors, and keepalives use small amounts of data. Always-on Boost uses some battery. Nothing is collected, tracked, or sent to us. History and settings stay on your phone. The ISP Receipt only leaves the phone if you copy or share it.

6. No guarantee
PingForge cannot beat the speed of light, fix a congested ISP, or guarantee lower ping. Measurements are estimates from your device. You use the app at your own risk. To the maximum extent permitted by law, the authors are not liable for any damages from using it. The software is open source under the MIT License, provided as is without warranty.

7. Acceptance
By checking the box and tapping Accept, you agree to these terms. If the terms change materially, the app will ask again. You can stop Boost and revoke every approval at any time in Android settings.
""".trimIndent()

@Composable
private fun TermsGate(onAccept: () -> Unit, onDecline: () -> Unit) {
    var checked by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(Bg).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row {
            Text("PING", color = TextMain, fontSize = 26.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            Text("FORGE", color = Accent, fontSize = 26.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        }
        Text("Terms of Use, Privacy, and approvals", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            "Read this once. It explains exactly what Boost does, what it never does, and which approvals Android will ask for.",
            color = TextDim, fontSize = 13.sp
        )
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .background(Panel, RoundedCornerShape(14.dp))
                .border(1.dp, Line, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(TERMS_TEXT, color = TextMain, fontSize = 13.sp, lineHeight = 19.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = checked,
                onCheckedChange = { checked = it },
                colors = CheckboxDefaults.colors(checkedColor = Accent, checkmarkColor = Color(0xFF04241A)),
            )
            Text(
                "I have read and accept the Terms of Use and Privacy notice",
                color = TextMain, fontSize = 13.sp, modifier = Modifier.weight(1f)
            )
        }
        ActionButton("ACCEPT AND CONTINUE", enabled = checked) { onAccept() }
        GhostButton("Decline and exit") { onDecline() }
    }
}

@Composable
fun PingForgeApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("pingforge", Context.MODE_PRIVATE) }
    var termsAccepted by remember {
        mutableStateOf(prefs.getInt("terms_version", 0) >= TERMS_VERSION)
    }
    if (!termsAccepted) {
        TermsGate(
            onAccept = {
                prefs.edit().putInt("terms_version", TERMS_VERSION).apply()
                termsAccepted = true
            },
            onDecline = { (context as? Activity)?.finish() },
        )
    } else {
        PingForgeMain()
    }
}

@Composable
fun PingForgeMain() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf(0) }
    var targetIndex by remember { mutableStateOf(3) } // Singapore default
    val target = TARGETS[targetIndex]
    val samples = remember { mutableStateListOf<Sample>() }
    var monitoring by remember { mutableStateOf(false) }
    var monitorJob by remember { mutableStateOf<Job?>(null) }
    var diag by remember { mutableStateOf(readDiagnostics(context)) }
    var dnsResults by remember { mutableStateOf<List<DnsResult>>(emptyList()) }
    var dnsRunning by remember { mutableStateOf(false) }
    var bb by remember { mutableStateOf<BufferbloatResult?>(null) }
    var bbPhase by remember { mutableStateOf("") }
    var bbRunning by remember { mutableStateOf(false) }
    val hops = remember { mutableStateListOf<TraceHop>() }
    var traceRunning by remember { mutableStateOf(false) }
    var duelA by remember { mutableStateOf<Pair<String, PingStats>?>(null) }
    var duelB by remember { mutableStateOf<Pair<String, PingStats>?>(null) }
    var duelRunning by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(loadHistory(context)) }

    val gameRunning by GameModeService.running.collectAsState()
    val gamePing by GameModeService.lastPing.collectAsState()

    val boostRunning by DnsVpnService.running.collectAsState()
    val boostResolver by DnsVpnService.activeResolver.collectAsState()
    val boostQueries by DnsVpnService.queriesHandled.collectAsState()
    val boostCacheHits by DnsVpnService.cacheHits.collectAsState()
    val boostLastQueryMs by DnsVpnService.lastQueryMs.collectAsState()
    val boostError by DnsVpnService.error.collectAsState()
    val optEvents by OptimizerEvents.events.collectAsState()
    var boostPhase by remember { mutableStateOf("") }
    var boostBusy by remember { mutableStateOf(false) }
    var pendingResolver by remember { mutableStateOf<DnsResolver?>(null) }
    var proofBeforeDns by remember { mutableStateOf<Double?>(null) }
    var proofAfterDns by remember { mutableStateOf<Double?>(null) }
    var proofBeforePing by remember { mutableStateOf<Double?>(null) }
    var proofAfterPing by remember { mutableStateOf<Double?>(null) }
    var showTerms by remember { mutableStateOf(false) }
    val firewallActive by DnsVpnService.firewallActive.collectAsState()
    val droppedPackets by DnsVpnService.droppedPackets.collectAsState()
    val droppedBytes by DnsVpnService.droppedBytes.collectAsState()
    var firewallWanted by remember {
        mutableStateOf(
            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                .getBoolean("boost_firewall", false)
        )
    }
    var selectedGame by remember {
        mutableStateOf(
            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                .getString("boost_game_package", null)
        )
    }
    var suppressAaaa by remember {
        mutableStateOf(
            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                .getBoolean("suppress_aaaa", false)
        )
    }
    var edgeResults by remember { mutableStateOf<List<EdgeResult>>(emptyList()) }
    var edgeRunning by remember { mutableStateOf(false) }
    var udpResults by remember { mutableStateOf<List<UdpProbeResult>>(emptyList()) }
    var udpRunning by remember { mutableStateOf(false) }
    var prematchVerdict by remember { mutableStateOf("") }
    var prematchRunning by remember { mutableStateOf(false) }
    var channelAdvice by remember { mutableStateOf("") }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateProgress by remember { mutableStateOf(-1) }
    var updateFile by remember { mutableStateOf<java.io.File?>(null) }
    var updatePhase by remember { mutableStateOf("") }
    var autoUpdate by remember {
        mutableStateOf(
            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                .getBoolean("auto_update", true)
        )
    }
    val flapEvents = remember { mutableStateListOf<String>() }
    val installedGames = remember {
        KNOWN_GAMES.filter { (_, pkg) ->
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    fun startBoostServices(resolver: DnsResolver) {
        DnsVpnService.start(context, resolver.ip, resolver.name, firewallWanted, selectedGame)
        GameModeService.start(context)
        val prefs = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted) {
            try {
                prefs.edit().putInt("prev_dnd_filter", nm.currentInterruptionFilter).apply()
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                OptimizerEvents.log(context, "Do Not Disturb ON for gaming (restores on stop)")
            } catch (e: Exception) {
                // DND is optional
            }
        }
        try {
            prefs.edit().putBoolean("prev_master_sync", ContentResolver.getMasterSyncAutomatically()).apply()
            ContentResolver.setMasterSyncAutomatically(false)
            OptimizerEvents.log(context, "Background account sync paused (restores on stop)")
        } catch (e: Exception) {
            // sync pause is optional
        }
        boostPhase = "Boost ON. DNS for every app now goes to ${resolver.name}, live optimizing every minute."
        scope.launch {
            delay(2000)
            proofAfterDns = dnsQueryOnce(resolver.ip, "www.google.com")
            val collected = mutableListOf<Double?>()
            tcpPingStream("1.1.1.1", 443, 5, intervalMs = 200) { collected += it }
            proofAfterPing = computeStats(collected).avgMs
        }
    }

    val vpnConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        boostBusy = false
        val resolver = pendingResolver
        if (result.resultCode == Activity.RESULT_OK && resolver != null) {
            OptimizerEvents.log(context, "VPN approval granted by user")
            startBoostServices(resolver)
        } else {
            boostPhase = "VPN approval declined. Boost cannot intercept DNS without it. Tap Activate to try again."
            OptimizerEvents.log(context, "VPN approval declined, Boost not started")
        }
        pendingResolver = null
    }

    fun activateBoost() {
        if (boostBusy) return
        boostBusy = true
        scope.launch {
            boostPhase = "Racing resolvers on your line..."
            if (dnsResults.isEmpty()) dnsResults = dnsRace(3)
            val winner = dnsResults.firstOrNull { it.medianMs != null }?.resolver
                ?: RESOLVERS.first()
            boostPhase = "Measuring before: current DNS and ping..."
            diag = readDiagnostics(context)
            val currentDns = diag.dnsServers.firstOrNull() ?: "8.8.8.8"
            proofBeforeDns = dnsQueryOnce(currentDns, "www.google.com")
            val collected = mutableListOf<Double?>()
            tcpPingStream("1.1.1.1", 443, 5, intervalMs = 200) { collected += it }
            proofBeforePing = computeStats(collected).avgMs
            boostPhase = "Winner: ${winner.name}. Asking Android for VPN approval..."
            val consentIntent = VpnService.prepare(context)
            if (consentIntent == null) {
                boostBusy = false
                startBoostServices(winner)
            } else {
                pendingResolver = winner
                vpnConsentLauncher.launch(consentIntent)
            }
        }
    }

    fun stopBoost() {
        DnsVpnService.stop(context)
        GameModeService.stop(context)
        val prefs = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted) {
            try {
                nm.setInterruptionFilter(
                    prefs.getInt("prev_dnd_filter", NotificationManager.INTERRUPTION_FILTER_ALL)
                )
            } catch (e: Exception) {
                // restore is best-effort
            }
        }
        try {
            ContentResolver.setMasterSyncAutomatically(prefs.getBoolean("prev_master_sync", true))
        } catch (e: Exception) {
            // restore is best-effort
        }
        boostPhase = "Boost OFF. DNS, Do Not Disturb, and sync restored."
        OptimizerEvents.log(context, "Boost stopped, settings restored")
    }

    val stats = computeStats(samples.map { it.ms })
    val lastMs = samples.lastOrNull()?.ms

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { diag = readDiagnostics(context) }

    fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        permissionLauncher.launch(perms.toTypedArray())
    }

    fun recordHistory(label: String, st: PingStats) {
        val avg = st.avgMs ?: return
        if (st.sent < 10) return
        val entry = HistoryEntry(
            System.currentTimeMillis(), label, avg,
            st.jitterMs ?: 0.0, st.lossPct, diag.transport
        )
        history = (history + entry).takeLast(200)
        saveHistory(context, history)
    }

    fun stopMonitor() {
        monitorJob?.cancel()
        monitorJob = null
        if (monitoring) recordHistory(target.label, computeStats(samples.map { it.ms }))
        monitoring = false
    }

    fun startMonitor() {
        samples.clear()
        monitoring = true
        monitorJob = scope.launch {
            var lastFreq = readDiagnostics(context).wifiFreqMhz
            var lastBssid = readDiagnostics(context).wifiBssid
            while (isActive) {
                probeStream(target, 20) { ms ->
                    samples.add(Sample(ms, System.currentTimeMillis()))
                    while (samples.size > 120) samples.removeAt(0)
                }
                val now = readDiagnostics(context)
                if (now.transport == "Wi-Fi" && lastFreq != null && now.wifiFreqMhz != null &&
                    now.wifiFreqMhz != lastFreq
                ) {
                    val event = "${timeOf(System.currentTimeMillis())} BAND FLAP " +
                        "${lastFreq} MHz -> ${now.wifiFreqMhz} MHz, this causes jitter spikes"
                    flapEvents.add(0, event)
                    OptimizerEvents.log(context, event)
                } else if (now.transport == "Wi-Fi" && lastBssid != null &&
                    now.wifiBssid != null && now.wifiBssid != lastBssid
                ) {
                    val event = "${timeOf(System.currentTimeMillis())} AP ROAM, access point changed mid-session"
                    flapEvents.add(0, event)
                    OptimizerEvents.log(context, event)
                }
                lastFreq = now.wifiFreqMhz
                lastBssid = now.wifiBssid
                diag = now
                delay(400)
            }
        }
    }

    LaunchedEffect(tab) { diag = readDiagnostics(context) }
    LaunchedEffect(Unit) { OptimizerEvents.load(context) }

    // Automatic updates: check GitHub Releases on launch, download the
    // new APK in the background, then one tap installs it. Android
    // mandates that final confirmation for sideloaded apps.
    LaunchedEffect(Unit) {
        val info = checkForUpdate(context)
        if (info != null) {
            updateInfo = info
            updatePhase = "PingForge v${info.version} is out. Downloading automatically..."
            OptimizerEvents.log(context, "Update v${info.version} found, downloading automatically")
            val file = downloadUpdate(context, info) { updateProgress = it }
            if (file != null) {
                updateFile = file
                updatePhase = "PingForge v${info.version} downloaded. One tap to install."
                OptimizerEvents.log(context, "Update v${info.version} downloaded, ready to install")
            } else {
                updatePhase = "Update v${info.version} download failed. It will retry next launch."
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        // Header
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PING", color = TextMain, fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                Text("FORGE", color = Accent, fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.background(Panel2, RoundedCornerShape(6.dp))
                        .border(1.dp, Line, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        "${diag.transport}${if (diag.vpnActive) " + VPN" else ""}",
                        color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace
                    )
                }
            }
            Text(
                "No fake booster magic. Measure, autopsy, fix, prove it.",
                color = TextDim, fontSize = 12.sp
            )
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (tab) {
                0 -> {
                    // BOOST: always-on live optimizing
                    PanelBox {
                        SectionTitle(
                            "BOOST: ALWAYS ON, LIVE OPTIMIZING",
                            "One tap: race resolvers, approve the Android VPN dialog once, and PingForge intercepts DNS for every app (even hardcoded 8.8.8.8), forwards to the fastest resolver, caches answers, re-races every minute and hot-swaps when a faster resolver wins, keeps the radio awake, silences notifications, and pauses background sync. Game traffic never enters the tunnel."
                        )
                        if (boostRunning) {
                            Text(
                                "ON · ${boostResolver ?: ""}",
                                color = Accent, fontSize = 17.sp, fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                StatCell("QUERIES", boostQueries.toString())
                                StatCell("CACHE HITS", boostCacheHits.toString())
                                StatCell("LAST DNS", fmtMs(boostLastQueryMs))
                                StatCell("KEEPALIVE", fmtMs(gamePing))
                            }
                            Spacer(Modifier.height(12.dp))
                            ActionButton("STOP BOOST", danger = true) { stopBoost() }
                        } else {
                            ActionButton(if (boostBusy) "ACTIVATING..." else "ACTIVATE BOOST", enabled = !boostBusy) {
                                activateBoost()
                            }
                        }
                        if (boostPhase.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(boostPhase, color = TextDim, fontSize = 12.sp)
                        }
                        val err = boostError
                        if (err != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(err, color = Bad, fontSize = 12.sp)
                        }
                        if (diag.privateDnsActive && diag.privateDnsHost != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Warning: strict Private DNS (${diag.privateDnsHost}) is set, Android bypasses Boost DNS. Switch Private DNS to Automatic or Off for Boost to take over.",
                                color = Warn, fontSize = 12.sp
                            )
                        }
                        if (proofBeforeDns != null || proofAfterDns != null) {
                            Spacer(Modifier.height(12.dp))
                            Text("BEFORE / AFTER PROOF", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp)
                            RowKV("DNS lookup", "${fmtMs(proofBeforeDns)} -> ${fmtMs(proofAfterDns)}")
                            RowKV("Ping 1.1.1.1", "${fmtMs(proofBeforePing)} -> ${fmtMs(proofAfterPing)}")
                            Text(
                                "DNS is what Boost changes. Ping is your line and distance, Boost keeps it from spiking, it does not fake it lower.",
                                color = TextDim, fontSize = 11.sp
                            )
                        }
                    }


                    PanelBox {
                        SectionTitle(
                            "MATCH FIREWALL",
                            "Biggest spike killer on congested Wi-Fi: your game bypasses the tunnel completely at zero added ms, and every other app's IPv4 background traffic is paused during the match so Play Store updates and cloud backups cannot saturate your uplink. Honest trades: in this mode the game also bypasses DNS optimization (one tunnel cannot do both), background apps and push notifications wait, IPv6 background traffic is not paused, game login through Google services may fail, and never combine this with Android Block connections without VPN."
                        )
                        if (installedGames.isEmpty()) {
                            Text(
                                "No known game detected. Pick your game after installing it, or firewall will pause everything except PingForge.",
                                color = Warn, fontSize = 12.sp
                            )
                        } else {
                            Text("YOUR GAME (bypasses tunnel)", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp)
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(installedGames) { _, game ->
                                    Chip(game.first, selectedGame == game.second) {
                                        selectedGame = game.second
                                        context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                                            .edit().putString("boost_game_package", game.second).apply()
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        if (firewallActive) {
                            Text(
                                "FIREWALL ON · dropped $droppedPackets background packets (${droppedBytes / 1024} KB paused)",
                                color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        ActionButton(
                            if (firewallWanted) "MATCH FIREWALL: ON (tap to turn off)" else "MATCH FIREWALL: OFF (tap to turn on)",
                            danger = firewallWanted,
                        ) {
                            firewallWanted = !firewallWanted
                            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                                .edit().putBoolean("boost_firewall", firewallWanted).apply()
                            if (boostRunning) {
                                val prefs = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                                DnsVpnService.start(
                                    context,
                                    prefs.getString("boost_resolver_ip", "1.1.1.1") ?: "1.1.1.1",
                                    prefs.getString("boost_resolver_name", "Cloudflare") ?: "Cloudflare",
                                    firewallWanted,
                                    selectedGame,
                                )
                            } else {
                                boostPhase = if (firewallWanted) {
                                    "Match Firewall armed. It engages when you Activate Boost."
                                } else {
                                    "Match Firewall off. Boost stays DNS-only."
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton(
                            if (suppressAaaa) "Suppress IPv6 (AAAA) answers: ON" else "Suppress IPv6 (AAAA) answers: OFF"
                        ) {
                            suppressAaaa = !suppressAaaa
                            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                                .edit().putBoolean("suppress_aaaa", suppressAaaa).apply()
                            OptimizerEvents.log(
                                context,
                                if (suppressAaaa) "AAAA suppression ON: apps forced to IPv4, avoids broken IPv6 peering stalls"
                                else "AAAA suppression OFF: IPv6 answers restored"
                            )
                        }
                        Text(
                            "Turn AAAA suppression on only if IPv6 on your network is slower or broken. It applies live while Boost runs.",
                            color = TextDim, fontSize = 11.sp
                        )
                    }


                    PanelBox {
                        SectionTitle(
                            "AUTOMATIC UPDATES",
                            "PingForge checks GitHub Releases on launch and downloads new versions automatically. Android requires one tap to confirm installing a sideloaded update, no app can skip that without root. Current version: " + currentVersionName(context) + "."
                        )
                        GhostButton(
                            if (autoUpdate) "Automatic updates: ON" else "Automatic updates: OFF"
                        ) {
                            autoUpdate = !autoUpdate
                            context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                                .edit().putBoolean("auto_update", autoUpdate).apply()
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Check for updates now") {
                            updatePhase = "Checking for updates..."
                            scope.launch {
                                val info = checkForUpdate(context, force = true)
                                if (info == null) {
                                    updatePhase = "You are on the latest version."
                                } else {
                                    updateInfo = info
                                    updatePhase = "PingForge v${info.version} found. Downloading..."
                                    val file = downloadUpdate(context, info) { updateProgress = it }
                                    if (file != null) {
                                        updateFile = file
                                        updatePhase = "PingForge v${info.version} downloaded. One tap to install."
                                    } else {
                                        updatePhase = "Download failed. Try again on a better connection."
                                    }
                                }
                            }
                        }
                        if (updatePhase.isNotEmpty() && updateInfo == null) {
                            Spacer(Modifier.height(6.dp))
                            Text(updatePhase, color = TextDim, fontSize = 12.sp)
                        }
                    }

                    PanelBox {
                        SectionTitle(
                            "LIVE OPTIMIZATION FEED",
                            "Every action the optimizer takes, timestamped. No silent magic."
                        )
                        if (optEvents.isEmpty()) {
                            Text("Nothing yet. Activate Boost and watch it work.", color = TextDim, fontSize = 13.sp)
                        } else {
                            optEvents.take(15).forEach { event ->
                                Text(
                                    event, color = TextMain, fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle("APPROVALS", "Every approval Android requires, its status, and where to grant it. Deny any optional one, the rest still works.")
                        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                        val notifGranted = Build.VERSION.SDK_INT < 33 ||
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        val locationGranted =
                            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                        ApprovalRow("Terms of Use", "Accepted, version $TERMS_VERSION", true) { showTerms = !showTerms }
                        ApprovalRow(
                            "VPN consent (DNS Boost)",
                            if (boostRunning) "Granted, tunnel active" else "Android asks once when you tap Activate Boost",
                            boostRunning
                        ) { if (!boostRunning) activateBoost() }
                        ApprovalRow(
                            "Notifications (live ping)",
                            if (notifGranted) "Granted" else "Not granted yet",
                            notifGranted
                        ) { requestPermissions() }
                        ApprovalRow(
                            "Do Not Disturb control",
                            if (nm.isNotificationPolicyAccessGranted) "Granted" else "Optional, tap to grant in Settings",
                            nm.isNotificationPolicyAccessGranted
                        ) {
                            try {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                            } catch (e: Exception) {
                                Toast.makeText(context, "Settings > Notifications > Do Not Disturb", Toast.LENGTH_LONG).show()
                            }
                        }
                        ApprovalRow(
                            "Battery optimization exemption",
                            if (pm.isIgnoringBatteryOptimizations(context.packageName)) "Exempt, always-on is safe" else "Recommended for always-on",
                            pm.isIgnoringBatteryOptimizations(context.packageName)
                        ) { openBatteryExemption(context) }
                        ApprovalRow(
                            "Location (Wi-Fi name only)",
                            if (locationGranted) "Granted" else "Optional, only reveals SSID",
                            locationGranted
                        ) { requestPermissions() }
                        if (showTerms) {
                            Spacer(Modifier.height(10.dp))
                            Text(TERMS_TEXT, color = TextDim, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }

                    PanelBox {
                        SectionTitle(
                            "MAKE IT TRULY ALWAYS-ON",
                            "Boost already restarts after reboot if you left it on. For Android to enforce it at system level, enable Always-on VPN for PingForge in VPN settings. Skip Block connections without VPN unless you understand it cuts internet when Boost is off."
                        )
                        GhostButton("Open Android VPN settings") {
                            try {
                                context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                            } catch (e: Exception) {
                                Toast.makeText(context, "Settings > Network > VPN > PingForge", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
                1 -> {
                    // FORGE: live monitor
                    PanelBox {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(target.label.uppercase(), color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp)
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        if (lastMs == null) "--" else lastMs.toInt().toString(),
                                        color = when {
                                            lastMs == null -> TextDim
                                            lastMs <= 60 -> Accent
                                            lastMs <= 120 -> Warn
                                            else -> Bad
                                        },
                                        fontSize = 64.sp, fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Text(" ms", color = TextDim, fontSize = 18.sp, modifier = Modifier.padding(bottom = 10.dp))
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    if (samples.isEmpty()) "?" else stats.grade,
                                    color = gradeColor(stats.grade),
                                    fontSize = 44.sp, fontWeight = FontWeight.Black,
                                )
                                Text("GRADE", color = TextDim, fontSize = 10.sp, letterSpacing = 2.sp)
                                Text("${stats.score}/100", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Sparkline(samples)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Oscilloscope: green under 60, amber to 120, red above. Red dots on the floor are lost packets.",
                            color = TextDim, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            StatCell("AVG", fmtMs(stats.avgMs))
                            StatCell("MIN", fmtMs(stats.minMs))
                            StatCell("MAX", fmtMs(stats.maxMs))
                            StatCell("JITTER", fmtMs(stats.jitterMs), if ((stats.jitterMs ?: 0.0) > 15) Bad else TextMain)
                            StatCell("LOSS", "${fmt1(stats.lossPct)}%", if (stats.lossPct > 2) Bad else TextMain)
                        }
                        Spacer(Modifier.height(14.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(TARGETS) { i, t ->
                                Chip(t.label, i == targetIndex) {
                                    stopMonitor()
                                    targetIndex = i
                                    samples.clear()
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(target.note + " · " + target.host, color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(12.dp))
                        if (monitoring) {
                            ActionButton("STOP MONITOR", danger = true) { stopMonitor() }
                        } else {
                            ActionButton("START LIVE MONITOR") { startMonitor() }
                        }
                    }

                    // Black Box spike recorder
                    val spikes = samples.filter { it.ms == null || (it.ms ?: 0.0) > 150 }
                    PanelBox {
                        SectionTitle("BLACK BOX", "Every spike over 150 ms and every lost packet, timestamped. This is your evidence.")
                        if (spikes.isEmpty()) {
                            Text(
                                if (samples.isEmpty()) "Run the monitor. Spikes will be recorded here."
                                else "Clean so far. No spikes over 150 ms, no lost packets in ${samples.size} samples.",
                                color = TextDim, fontSize = 13.sp
                            )
                        } else {
                            spikes.takeLast(12).reversed().forEach { s ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(timeOf(s.at), color = TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    Text(
                                        if (s.ms == null) "PACKET LOST" else "SPIKE ${s.ms.toInt()} ms",
                                        color = Bad, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    }


                    if (flapEvents.isNotEmpty()) {
                        PanelBox {
                            SectionTitle("BAND FLAPPING DETECTED", "Your phone is bouncing between Wi-Fi bands or access points mid-session. Each bounce is a jitter spike. Fix: forget the 2.4 GHz network name, or move closer to the router.")
                            flapEvents.take(6).forEach { event ->
                                Text(event, color = Bad, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(vertical = 2.dp))
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle(
                            "PRE-MATCH CHECK",
                            "Before you queue ranked: 10 probes plus connection X-ray, one verdict."
                        )
                        if (prematchVerdict.isNotEmpty()) {
                            Text(prematchVerdict, color = TextMain, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                        }
                        ActionButton(if (prematchRunning) "CHECKING..." else "RUN PRE-MATCH CHECK", enabled = !prematchRunning) {
                            prematchRunning = true
                            scope.launch {
                                diag = readDiagnostics(context)
                                val collected = mutableListOf<Double?>()
                                probeStream(target, 10) { collected += it }
                                val st = computeStats(collected)
                                val problems = mutableListOf<String>()
                                if ((st.jitterMs ?: 0.0) > 15) problems += "jitter ${fmtMs(st.jitterMs)}"
                                if (st.lossPct > 2) problems += "loss ${fmt1(st.lossPct)}%"
                                if ((st.avgMs ?: 0.0) > 120) problems += "avg ping ${fmtMs(st.avgMs)}"
                                if (diag.transport == "Wi-Fi" && (diag.wifiFreqMhz ?: 0) in 2000..3000) {
                                    problems += "crowded 2.4 GHz band"
                                }
                                if (diag.transport == "Wi-Fi" && (diag.wifiRssiDbm ?: 0) in -100..-71) {
                                    problems += "weak Wi-Fi ${diag.wifiRssiDbm} dBm"
                                }
                                if (flapEvents.isNotEmpty()) problems += "recent band flapping"
                                prematchVerdict = if (problems.isEmpty()) {
                                    "READY TO QUEUE. ${diag.transport}, avg ${fmtMs(st.avgMs)}, jitter ${fmtMs(st.jitterMs)}, loss ${fmt1(st.lossPct)}%, grade ${st.grade}. Boost ${if (boostRunning) "ON" else "OFF, consider activating"}."
                                } else {
                                    "WAIT. Problems: ${problems.joinToString(", ")}. Grade ${st.grade} on ${diag.transport}. Fix first or Duel-test the other connection before ranked."
                                }
                                prematchRunning = false
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle(
                            "UDP GAME-PACKET PROBE",
                            "TCP 443 can be SYN-proxied or queued differently than real game packets. STUN probes send actual UDP like MOBA and FPS netcode, measuring jitter and burst loss the way your game feels it."
                        )
                        udpResults.forEach { r ->
                            RowKV(
                                r.server,
                                "avg ${fmtMs(r.stats.avgMs)} · jit ${fmtMs(r.stats.jitterMs)} · loss ${fmt1(r.stats.lossPct)}% · ${r.stats.grade}"
                            )
                        }
                        if (udpResults.isNotEmpty()) Spacer(Modifier.height(8.dp))
                        ActionButton(if (udpRunning) "PROBING UDP..." else "RUN UDP / STUN PROBE", enabled = !udpRunning) {
                            udpRunning = true
                            scope.launch {
                                udpResults = listOf(
                                    stunProbe("stun.l.google.com", 19302, 10),
                                    stunProbe("stun.cloudflare.com", 3478, 10),
                                )
                                udpRunning = false
                            }
                        }
                    }

                    // Game Mode
                    PanelBox {
                        SectionTitle(
                            "GAME MODE",
                            "Foreground service: radio/NAT keepalive every 2s so the mobile radio never sleeps mid-game, wake lock, live ping in your notification. Low-latency Wi-Fi lock engages while PingForge is on screen."
                        )
                        if (gameRunning) {
                            Text(
                                "ON · keepalive ping ${fmtMs(gamePing)}",
                                color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(10.dp))
                            ActionButton("STOP GAME MODE", danger = true) { GameModeService.stop(context) }
                        } else {
                            ActionButton("START GAME MODE") {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                                }
                                GameModeService.start(context)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Exempt PingForge from battery optimization") { openBatteryExemption(context) }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Do Not Disturb settings") {
                            try {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                            } catch (e: Exception) {
                                Toast.makeText(context, "Settings > Notifications > Do Not Disturb", Toast.LENGTH_LONG).show()
                            }
                        }
                    }

                    // Bufferbloat
                    PanelBox {
                        SectionTitle(
                            "BUFFERBLOAT TEST",
                            "Why your ping explodes when someone else streams. Measures latency idle vs while the link is saturated. Uses about 33 MB of data."
                        )
                        val result = bb
                        if (result != null) {
                            if (result.error != null) {
                                Text("Test failed: ${result.error}", color = Bad, fontSize = 13.sp)
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    StatCell("IDLE", fmtMs(result.idleMs))
                                    StatCell("DL LOADED", fmtMs(result.downLoadedMs))
                                    StatCell("UL LOADED", fmtMs(result.upLoadedMs))
                                    StatCell("GRADE", result.grade, gradeColor(result.grade))
                                }
                                Spacer(Modifier.height(8.dp))
                                RowKV("Download", result.downMbps?.let { "${fmt1(it)} Mbps" } ?: "--")
                                RowKV("Upload", result.upMbps?.let { "${fmt1(it)} Mbps" } ?: "--")
                                RowKV("Download bloat", result.downDelta?.let { "+${it.toInt()} ms" } ?: "--")
                                RowKV("Upload bloat", result.upDelta?.let { "+${it.toInt()} ms" } ?: "--")
                                val worst = listOfNotNull(result.downDelta, result.upDelta).maxOrNull()
                                if (worst != null && worst > 30) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Verdict: your router queues packets instead of dropping them. Enable SQM/QoS if the router has it, cap big downloads while gaming, or game when the house is quiet.",
                                        color = Warn, fontSize = 12.sp
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        if (bbRunning) {
                            Text(bbPhase + "...", color = Accent, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.height(8.dp))
                        }
                        ActionButton(if (bbRunning) "TESTING..." else "RUN BUFFERBLOAT TEST", enabled = !bbRunning) {
                            bbRunning = true
                            scope.launch {
                                bb = bufferbloatTest { phase -> bbPhase = phase }
                                bbRunning = false
                            }
                        }
                    }

                    // Play Window
                    PanelBox {
                        SectionTitle("PLAY WINDOW", "Your own history decides when your connection is actually good. Sessions save when you stop the monitor.")
                        if (history.isEmpty()) {
                            Text("No sessions yet. Run the monitor at different hours, especially peak 19:00-23:00 vs late night.", color = TextDim, fontSize = 13.sp)
                        } else {
                            val byHour = history.groupBy {
                                Calendar.getInstance().apply { timeInMillis = it.at }.get(Calendar.HOUR_OF_DAY)
                            }
                            val best = byHour.entries.minByOrNull { e -> e.value.map { it.avg }.average() }
                            if (best != null) {
                                Text(
                                    "Best hour so far: ${best.key}:00, avg ${best.value.map { it.avg }.average().toInt()} ms over ${best.value.size} session(s)",
                                    color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            history.takeLast(6).reversed().forEach { h ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(h.at)),
                                        color = TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        "${h.transport} · ${h.avg.toInt()} ms · jit ${h.jitter.toInt()} · loss ${fmt1(h.loss)}%",
                                        color = TextMain, fontSize = 12.sp, fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // AUTOPSY
                    val causes = autopsy(diag, if (samples.isEmpty()) null else stats, bb)
                    PanelBox {
                        SectionTitle("LAG AUTOPSY", "Ranked causes of your bad ms, with the evidence for each. No generic tips.")
                        causes.forEach { cause ->
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(cause.name, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${cause.confidence}% sure",
                                        color = if (cause.confidence >= 80) Heat else Warn,
                                        fontSize = 12.sp, fontFamily = FontFamily.Monospace
                                    )
                                }
                                Text("Evidence: ${cause.evidence}", color = TextDim, fontSize = 12.sp)
                                Text("Cure: ${cause.cure}", color = Accent, fontSize = 12.sp)
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle("GENRE READINESS", "Same connection, different games, different pain thresholds.")
                        genreReadiness(if (samples.isEmpty()) null else stats).forEach { g ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(g.genre, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text(g.why, color = TextDim, fontSize = 11.sp)
                                }
                                Text(
                                    g.verdict,
                                    color = when (g.verdict) {
                                        "READY" -> Accent
                                        "PLAYABLE" -> Warn
                                        "SUFFERING" -> Bad
                                        else -> TextDim
                                    },
                                    fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                                )
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle("CONNECTION X-RAY")
                        RowKV("Transport", diag.transport)
                        RowKV("VPN", if (diag.vpnActive) "ACTIVE" else "off")
                        if (diag.transport == "Wi-Fi") {
                            RowKV("SSID", diag.wifiSsid ?: "grant location permission")
                            RowKV("Signal", diag.wifiRssiDbm?.let { "$it dBm" } ?: "--")
                            RowKV("Band", diag.wifiFreqMhz?.let { if (it > 3000) "5/6 GHz ($it MHz)" else "2.4 GHz ($it MHz)" } ?: "--")
                            RowKV("Link speed", diag.wifiLinkMbps?.let { "$it Mbps" } ?: "--")
                        }
                        if (diag.transport == "Mobile data") {
                            RowKV("Operator", diag.mobileOperator ?: "--")
                            RowKV("Signal", diag.mobileSignalDbm?.let { "$it dBm" } ?: "--")
                        }
                        RowKV("Gateway", diag.gateway ?: "--")
                        RowKV("Network DNS", diag.dnsServers.joinToString(", ").ifEmpty { "--" })
                        val pdnsHost = diag.privateDnsHost
                        RowKV(
                            "Private DNS",
                            when {
                                diag.privateDnsActive && pdnsHost != null -> pdnsHost
                                diag.privateDnsActive -> "Automatic (validated)"
                                else -> "off or not validated"
                            }
                        )
                        RowKV("MTU", if (diag.mtu == 0) "default" else diag.mtu.toString())
                        RowKV("Battery Saver", if (diag.batterySaver) "ON" else "off")
                        Spacer(Modifier.height(10.dp))
                        GhostButton("Grant location + notification permission (SSID, alerts)") { requestPermissions() }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Refresh X-ray") { diag = readDiagnostics(context) }
                    }


                    PanelBox {
                        SectionTitle(
                            "WI-FI CHANNEL ADVISOR",
                            "Scans nearby networks and scores 2.4 GHz channels 1, 6 and 11 by overlapping signal strength. Needs location permission; Android throttles scans, so results may be a minute old."
                        )
                        if (channelAdvice.isNotEmpty()) {
                            Text(channelAdvice, color = TextMain, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                        }
                        ActionButton("SCAN AND RECOMMEND CHANNEL") {
                            val wifi = context.applicationContext
                                .getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                            @Suppress("DEPRECATION")
                            val started = try { wifi.startScan() } catch (e: Exception) { false }
                            scope.launch {
                                if (started) delay(2500)
                                val results = try {
                                    @Suppress("DEPRECATION")
                                    wifi.scanResults ?: emptyList()
                                } catch (e: Exception) {
                                    emptyList()
                                }
                                if (results.isEmpty()) {
                                    channelAdvice = "No scan results. Grant location permission, turn Location on, and wait a minute between scans (Android throttle)."
                                } else {
                                    val aps = results.map {
                                        ScanAp(it.SSID ?: "", it.frequency, it.level)
                                    }
                                    val (best, scores) = recommend24Channel(aps)
                                    val current = diag.wifiFreqMhz?.let { wifiChannel(it) }
                                    val ageSec = ((android.os.SystemClock.elapsedRealtime() * 1000 - (results.maxOfOrNull { it.timestamp } ?: 0)) / 1_000_000).coerceAtLeast(0)
                                    channelAdvice = "Scanned ${aps.size} networks (results ${ageSec}s old). Crowding scores (lower is better): " +
                                        "ch1=${scores[1]}, ch6=${scores[6]}, ch11=${scores[11]}. " +
                                        "Set your router 2.4 GHz channel to $best." +
                                        if (current != null && current in 1..14) {
                                            " You are currently on channel $current" +
                                                if (current == best) ", already optimal." else ", switching should cut jitter."
                                        } else {
                                            " Better still: play on 5 GHz if your router offers it."
                                        }
                                }
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle("RANKED FIXES", "Highest impact first, based on your actual connection.")
                        rankedFixes(diag, if (samples.isEmpty()) null else stats, dnsResults.firstOrNull()).forEach { fix ->
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(fix.title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text("impact ${fix.impact}/5", color = Heat, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                                Text(fix.detail, color = TextDim, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Open Private DNS settings") { openPrivateDnsSettings(context) }
                    }

                    PanelBox {
                        SectionTitle(
                            "ISP RECEIPT",
                            "A evidence report you can send to your ISP or landlord. Numbers, timestamps, no feelings."
                        )
                        ActionButton("COPY ISP RECEIPT") {
                            val receipt = buildReceipt(diag, if (samples.isEmpty()) null else stats, target.label, bb, samples)
                            clipboard.setText(AnnotatedString(receipt))
                            Toast.makeText(context, "Receipt copied", Toast.LENGTH_SHORT).show()
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Share ISP receipt") {
                            val receipt = buildReceipt(diag, if (samples.isEmpty()) null else stats, target.label, bb, samples)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, receipt)
                            }
                            context.startActivity(Intent.createChooser(send, "Share ISP receipt"))
                        }
                    }
                }

                3 -> {
                    // DUEL
                    PanelBox {
                        SectionTitle(
                            "DUEL MODE",
                            "Stop guessing Wi-Fi vs mobile data. Measure A, switch connection, measure B, same target, winner declared by score."
                        )
                        Text("Target: ${target.label} (${target.host})", color = TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(12.dp))
                        DuelPanel("A", duelA)
                        Spacer(Modifier.height(10.dp))
                        ActionButton(if (duelRunning) "MEASURING..." else "MEASURE A (current connection)", enabled = !duelRunning) {
                            duelRunning = true
                            diag = readDiagnostics(context)
                            scope.launch {
                                val collected = mutableListOf<Double?>()
                                probeStream(target, 15) { collected += it }
                                duelA = diag.transport to computeStats(collected)
                                duelRunning = false
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Now switch: turn Wi-Fi off to test mobile data, or on to test Wi-Fi. Then measure B.",
                            color = Warn, fontSize = 13.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        DuelPanel("B", duelB)
                        Spacer(Modifier.height(10.dp))
                        ActionButton(if (duelRunning) "MEASURING..." else "MEASURE B (after switching)", enabled = !duelRunning) {
                            duelRunning = true
                            diag = readDiagnostics(context)
                            scope.launch {
                                val collected = mutableListOf<Double?>()
                                probeStream(target, 15) { collected += it }
                                duelB = diag.transport to computeStats(collected)
                                duelRunning = false
                            }
                        }
                        val a = duelA
                        val b = duelB
                        if (a != null && b != null) {
                            Spacer(Modifier.height(14.dp))
                            val winner = when {
                                a.second.score > b.second.score -> "A (${a.first}) wins, score ${a.second.score} vs ${b.second.score}. Game on A."
                                b.second.score > a.second.score -> "B (${b.first}) wins, score ${b.second.score} vs ${a.second.score}. Game on B."
                                else -> "Dead heat at score ${a.second.score}. Pick the one with lower jitter."
                            }
                            Text(winner, color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    PanelBox {
                        SectionTitle("MORE DUELS WORTH RUNNING")
                        Text(
                            "2.4 GHz vs 5 GHz. VPN on vs off. Peak hour vs late night. Router before vs after restart. Same method every time: measure, change one thing, measure again. One variable per duel or the result means nothing.",
                            color = TextDim, fontSize = 13.sp
                        )
                    }
                }

                4 -> {
                    // DNS RACE
                    PanelBox {
                        SectionTitle(
                            "DNS RACE",
                            "Real UDP queries to 9 resolvers from your line, median of 3 rounds. Winner gets a one-tap Private DNS setup."
                        )
                        ActionButton(if (dnsRunning) "RACING..." else "RACE ALL RESOLVERS", enabled = !dnsRunning) {
                            dnsRunning = true
                            scope.launch {
                                dnsResults = dnsRace(3)
                                dnsRunning = false
                                diag = readDiagnostics(context)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        if (dnsResults.isEmpty()) {
                            Text("No race yet. Takes about 5 seconds.", color = TextDim, fontSize = 13.sp)
                        } else {
                            val bestMs = dnsResults.firstOrNull { it.medianMs != null }?.medianMs ?: 1.0
                            dnsResults.forEachIndexed { i, r ->
                                Column(Modifier.padding(vertical = 5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(
                                            "${i + 1}. ${r.resolver.name}",
                                            color = if (i == 0) Accent else TextMain,
                                            fontSize = 14.sp,
                                            fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                                        )
                                        Text(
                                            r.medianMs?.let { "${fmt1(it)} ms" } ?: "blocked / no reply",
                                            color = if (r.medianMs == null) Bad else TextMain,
                                            fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                    Text("${r.resolver.ip} · ${r.resolver.note}", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                    if (r.medianMs != null) {
                                        Spacer(Modifier.height(3.dp))
                                        Box(
                                            Modifier.fillMaxWidth()
                                                .height(5.dp)
                                                .background(Panel2, RoundedCornerShape(3.dp))
                                        ) {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth((bestMs / r.medianMs).toFloat().coerceIn(0.05f, 1f))
                                                    .height(5.dp)
                                                    .background(if (i == 0) Accent else Line, RoundedCornerShape(3.dp))
                                            )
                                        }
                                    }
                                }
                            }
                            val winner = dnsResults.firstOrNull { it.medianMs != null }
                            if (winner != null) {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "Winner: ${winner.resolver.name}. Private DNS hostname:",
                                    color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold
                                )
                                Text(
                                    winner.resolver.dotHost,
                                    color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Spacer(Modifier.height(10.dp))
                                ActionButton("COPY HOSTNAME + OPEN PRIVATE DNS SETTINGS") {
                                    clipboard.setText(AnnotatedString(winner.resolver.dotHost))
                                    Toast.makeText(context, "Hostname copied, paste it in Private DNS", Toast.LENGTH_LONG).show()
                                    openPrivateDnsSettings(context)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "In settings choose Private DNS > hostname of Private DNS provider, paste, save. Pixel: Network & internet. Samsung: Connections > More connection settings. Xiaomi: Connection & sharing.",
                                    color = TextDim, fontSize = 11.sp
                                )
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle(
                            "EDGE RACE: RESOLVER BY GAME SERVER PING",
                            "Fastest lookup is not the whole story. EDNS Client Subnet means one resolver can hand a Jakarta player a Singapore edge while another hands back Tokyo. This races resolvers by lookup time plus actual latency to the edge IP they return."
                        )
                        edgeResults.forEachIndexed { i, r ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${i + 1}. ${r.resolver.name}",
                                        color = if (i == 0) Accent else TextMain,
                                        fontSize = 14.sp,
                                        fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    Text(
                                        "edge ${r.edgeIp ?: "--"}",
                                        color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace
                                    )
                                }
                                Text(
                                    if (r.totalMs == null) "no answer"
                                    else "${fmtMs(r.lookupMs)} lookup -> ${fmtMs(r.edgeMs)} edge",
                                    color = TextMain, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                        if (edgeResults.isNotEmpty()) Spacer(Modifier.height(8.dp))
                        ActionButton(if (edgeRunning) "RACING EDGES..." else "RUN EDGE RACE", enabled = !edgeRunning) {
                            edgeRunning = true
                            scope.launch {
                                edgeResults = edgeRace()
                                edgeRunning = false
                                val winner = edgeResults.firstOrNull { it.totalMs != null }
                                if (winner != null) {
                                    OptimizerEvents.log(
                                        context,
                                        "Edge race winner: ${winner.resolver.name}, lookup ${fmtMs(winner.lookupMs)}, edge ${fmtMs(winner.edgeMs)} via ${winner.edgeIp}"
                                    )
                                }
                            }
                        }
                    }

                    PanelBox {
                        SectionTitle("HONEST DNS TRUTH")
                        Text(
                            "DNS speed changes how fast names resolve: login, matchmaking, CDN picks. It does not lower in-game ping once connected. Anyone promising that is selling something. The real win here: Private DNS is encrypted, so an ISP cannot silently intercept your lookups the way plain UDP 53 can be hijacked. This race itself uses plain UDP queries, which is exactly why the winner is applied as encrypted Private DNS.",
                            color = TextDim, fontSize = 13.sp
                        )
                    }
                }

                else -> {
                    // ROUTE
                    PanelBox {
                        SectionTitle(
                            "ROUTE TRACE",
                            "Hop by hop to ${target.label}. The hop where ms jumps is where your problem lives: hop 1 is your router, early hops are your ISP, late hops are distance."
                        )
                        Text(target.host, color = TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(12.dp))
                        ActionButton(if (traceRunning) "TRACING..." else "TRACE ROUTE", enabled = !traceRunning) {
                            hops.clear()
                            traceRunning = true
                            scope.launch {
                                traceroute(target.host, 20) { hop -> hops.add(hop) }
                                traceRunning = false
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        if (hops.isEmpty()) {
                            Text("No trace yet. Silent hops are normal, many routers ignore trace probes.", color = TextDim, fontSize = 13.sp)
                        } else {
                            hops.forEach { hop ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        "${hop.ttl}. ${hop.address ?: "* silent *"}",
                                        color = if (hop.address == null) TextDim else TextMain,
                                        fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                                    )
                                    Text(
                                        fmtMs(hop.ms),
                                        color = when {
                                            hop.ms == null -> TextDim
                                            hop.ms <= 60 -> Accent
                                            hop.ms <= 120 -> Warn
                                            else -> Bad
                                        },
                                        fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    }
                    PanelBox {
                        SectionTitle("READING THE TRACE")
                        Text(
                            "Big jump at hop 1-2: your home Wi-Fi or router. Jump in the middle hops: ISP routing, try Duel mode on mobile data. Smooth climb to a high final number: pure distance, pick a closer region. Loss of replies at the end with a TCP target is expected, some endpoints ignore ICMP.",
                            color = TextDim, fontSize = 13.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "PingForge is open source. It cannot beat the speed of light, and it will never claim to.",
                color = TextDim, fontSize = 11.sp,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }

        if (updateInfo != null) {
            Column(
                Modifier.fillMaxWidth().background(Panel2).border(1.dp, Accent)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    updatePhase,
                    color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
                if (updateProgress in 0..99) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { updateProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = Line,
                    )
                    Text("$updateProgress%", color = TextDim, fontSize = 11.sp)
                }
                if (updateFile != null) {
                    Spacer(Modifier.height(8.dp))
                    ActionButton("INSTALL UPDATE v${updateInfo!!.version}") {
                        val started = installUpdate(context, updateFile!!)
                        if (!started) {
                            updatePhase = "Allow PingForge to install apps in the settings screen, then tap Install again."
                        }
                    }
                }
            }
        }

        // Bottom nav
        Row(
            Modifier.fillMaxWidth().background(Panel).border(1.dp, Line).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            listOf("BOOST", "FORGE", "AUTOPSY", "DUEL", "DNS", "ROUTE").forEachIndexed { i, label ->
                Box(
                    Modifier
                        .background(if (tab == i) Panel2 else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { tab = i }
                        .padding(horizontal = 9.dp, vertical = 8.dp)
                ) {
                    Text(
                        label,
                        color = if (tab == i) Accent else TextDim,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                }
            }
        }
    }
}


@Composable
private fun ApprovalRow(title: String, status: String, granted: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(status, color = TextDim, fontSize = 11.sp)
        }
        Text(
            if (granted) "OK" else "GRANT",
            color = if (granted) Accent else Warn,
            fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun DuelPanel(label: String, entry: Pair<String, PingStats>?) {
    Box(
        Modifier.fillMaxWidth().background(Panel2, RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp)).padding(14.dp)
    ) {
        Column {
            Text("FIGHTER $label", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp)
            if (entry == null) {
                Text("Not measured yet", color = TextDim, fontSize = 14.sp)
            } else {
                val (transport, st) = entry
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(transport, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "avg ${fmtMs(st.avgMs)} · jitter ${fmtMs(st.jitterMs)} · loss ${fmt1(st.lossPct)}%",
                            color = TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(st.grade, color = gradeColor(st.grade), fontSize = 30.sp, fontWeight = FontWeight.Black)
                        Text("${st.score}/100", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

private fun buildReceipt(
    diag: DiagInfo,
    stats: PingStats?,
    targetLabel: String,
    bb: BufferbloatResult?,
    samples: List<Sample>,
): String {
    val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
    val spikes = samples.count { it.ms == null || (it.ms ?: 0.0) > 150 }
    return buildString {
        appendLine("PINGFORGE ISP RECEIPT")
        appendLine("Generated: $now")
        appendLine("Connection: ${diag.transport}${diag.mobileOperator?.let { " ($it)" } ?: ""}${if (diag.vpnActive) " + VPN" else ""}")
        if (diag.transport == "Wi-Fi") {
            appendLine("Wi-Fi: ${diag.wifiSsid ?: "unknown SSID"}, signal ${diag.wifiRssiDbm ?: "--"} dBm, band ${diag.wifiFreqMhz ?: "--"} MHz, link ${diag.wifiLinkMbps ?: "--"} Mbps")
        }
        if (diag.transport == "Mobile data") {
            appendLine("Mobile signal: ${diag.mobileSignalDbm ?: "--"} dBm")
        }
        appendLine("Gateway: ${diag.gateway ?: "--"}, network DNS: ${diag.dnsServers.joinToString(", ").ifEmpty { "--" }}")
        appendLine("Private DNS: ${diag.privateDnsHost ?: if (diag.privateDnsActive) "automatic validated" else "off/not validated"}")
        if (stats != null) {
            appendLine("Ping to $targetLabel over ${stats.sent} samples:")
            appendLine("  avg ${fmtMs(stats.avgMs)}, min ${fmtMs(stats.minMs)}, max ${fmtMs(stats.maxMs)}")
            appendLine("  jitter ${fmtMs(stats.jitterMs)}, packet loss ${fmt1(stats.lossPct)}%")
            appendLine("  spikes over 150 ms or lost: $spikes")
            appendLine("  grade ${stats.grade} (${stats.score}/100)")
        } else {
            appendLine("Ping: no monitor session recorded yet")
        }
        if (bb != null && bb.error == null) {
            appendLine("Bufferbloat: idle ${fmtMs(bb.idleMs)}, download-loaded ${fmtMs(bb.downLoadedMs)} (+${bb.downDelta?.toInt() ?: "--"} ms), upload-loaded ${fmtMs(bb.upLoadedMs)} (+${bb.upDelta?.toInt() ?: "--"} ms), grade ${bb.grade}")
            appendLine("Throughput: down ${bb.downMbps?.let { fmt1(it) } ?: "--"} Mbps, up ${bb.upMbps?.let { fmt1(it) } ?: "--"} Mbps")
        }
        appendLine("Measured with PingForge (open source). Please check routing/congestion on this line at the timestamp above.")
    }
}
