package com.avapage.pingforge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Game Mode: the part that actually changes your connection behaviour.
 *
 * 1. Low-latency Wi-Fi lock (WIFI_MODE_FULL_LOW_LATENCY): asks the Wi-Fi
 *    chipset to stay in its low-latency mode instead of power-saving between
 *    packets. Honest limit: Android only honours this lock while this app is
 *    in the foreground with the screen on, so it helps during testing, not
 *    while the game is frontmost. The keepalive below is the in-game part.
 * 2. Partial wake lock: stops the CPU dozing mid-game.
 * 3. Radio/NAT keepalive: one tiny ICMP echo every 2 seconds keeps the mobile
 *    radio in its connected state and the NAT mapping warm, so the first
 *    packet of a burst does not pay the radio wake-up penalty.
 * 4. Live ping in the notification so you can see spikes without leaving game.
 */
class GameModeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground("Game Mode on, measuring ping")
        acquireLocks()
        _running.value = true
        if (loop?.isActive != true) {
            loop = scope.launch {
                val recent = ArrayDeque<Double>()
                // Probe the longest heartbeat interval that keeps the
                // radio awake: grow while ping stays calm, snap back to
                // 1s on any spike or timeout. Skip heartbeats entirely
                // when real traffic already kept the radio busy, and
                // pause while the screen is off.
                var intervalMs = 2000L
                var lastRx = TrafficStats.getTotalRxBytes()
                var lastTx = TrafficStats.getTotalTxBytes()
                while (true) {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    if (!pm.isInteractive) {
                        delay(10_000)
                        continue
                    }
                    val rx = TrafficStats.getTotalRxBytes()
                    val tx = TrafficStats.getTotalTxBytes()
                    val moved = (rx - lastRx) + (tx - lastTx)
                    lastRx = rx; lastTx = tx
                    if (moved > 50_000) {
                        delay(intervalMs)
                        continue
                    }
                    val ms = icmpPingOnce("1.1.1.1", timeoutSec = 2)
                    _lastPing.value = ms
                    if (ms != null) {
                        recent.addLast(ms)
                        if (recent.size > 15) recent.removeFirst()
                    }
                    val avg = if (recent.isEmpty()) null else recent.average()
                    val jitter = if (recent.size >= 2) {
                        recent.zipWithNext { a, b -> kotlin.math.abs(b - a) }.average()
                    } else null
                    notify(
                        when {
                            ms == null -> "Ping timeout. Connection dropped a packet."
                            avg != null -> "Ping ${ms.toInt()} ms, avg ${avg.toInt()} ms" +
                                (jitter?.let { ", jitter ${it.toInt()} ms" } ?: "")
                            else -> "Ping ${ms.toInt()} ms"
                        }
                    )
                    val unstable = ms == null || (jitter ?: 0.0) > 15.0 ||
                        (avg != null && ms != null && ms > avg + 40)
                    intervalMs = if (unstable) {
                        if (intervalMs > 1000) {
                            OptimizerEvents.log(
                                this@GameModeService,
                                "Keepalive tightened to 1s after spike (was ${intervalMs / 1000}s)"
                            )
                        }
                        1000L
                    } else {
                        (intervalMs + 1000).coerceAtMost(8000L)
                    }
                    delay(intervalMs)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        loop?.cancel()
        releaseLocks()
        _running.value = false
        _lastPing.value = null
        super.onDestroy()
    }

    private fun acquireLocks() {
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (wifiLock == null) {
                wifiLock = wifi.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "pingforge:gamemode"
                ).apply { setReferenceCounted(false) }
            }
            if (wifiLock?.isHeld != true) wifiLock?.acquire()
        } catch (e: Exception) {
            // Wi-Fi lock is best-effort; keepalive still runs.
        }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "pingforge:gamemode"
                ).apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld != true) wakeLock?.acquire(4 * 60 * 60 * 1000L)
        } catch (e: Exception) {
            // Best-effort.
        }
    }

    private fun releaseLocks() {
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (e: Exception) { }
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (e: Exception) { }
    }

    private fun startInForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun notify(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Game Mode", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Live ping while Game Mode is on" }
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, GameModeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("PingForge Game Mode")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "gamemode"
        private const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.avapage.pingforge.STOP_GAME_MODE"

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        private val _lastPing = MutableStateFlow<Double?>(null)
        val lastPing: StateFlow<Double?> = _lastPing

        fun start(context: Context) {
            val intent = Intent(context, GameModeService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, GameModeService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
