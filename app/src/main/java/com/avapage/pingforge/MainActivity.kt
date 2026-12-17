package com.avapage.pingforge

import android.Manifest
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

@Composable
fun PingForgeApp() {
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
            while (isActive) {
                probeStream(target, 20) { ms ->
                    samples.add(Sample(ms, System.currentTimeMillis()))
                    while (samples.size > 120) samples.removeAt(0)
                }
                delay(400)
            }
        }
    }

    LaunchedEffect(tab) { diag = readDiagnostics(context) }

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

                1 -> {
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

                2 -> {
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

                3 -> {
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

        // Bottom nav
        Row(
            Modifier.fillMaxWidth().background(Panel).border(1.dp, Line).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            listOf("FORGE", "AUTOPSY", "DUEL", "DNS", "ROUTE").forEachIndexed { i, label ->
                Box(
                    Modifier
                        .background(if (tab == i) Panel2 else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { tab = i }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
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
