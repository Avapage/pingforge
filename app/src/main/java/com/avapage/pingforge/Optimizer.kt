package com.avapage.pingforge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live optimization brain: event feed, resolver swap decisions, DNS cache.
 * The services feed it measurements; it decides and logs every action so
 * the user can see the app working, not just trust a spinner.
 */
object OptimizerEvents {
    private val _events = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = _events

    fun log(context: Context, message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val line = "$stamp  $message"
        _events.value = (listOf(line) + _events.value).take(60)
        try {
            val prefs = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
            val saved = (listOf(line) + (prefs.getString("opt_events", "") ?: "")
                .lines().filter { it.isNotBlank() }).take(60)
            prefs.edit().putString("opt_events", saved.joinToString("\n")).apply()
        } catch (e: Exception) {
            // feed persistence is best-effort
        }
    }

    fun load(context: Context) {
        if (_events.value.isNotEmpty()) return
        try {
            val saved = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
                .getString("opt_events", "") ?: ""
            _events.value = saved.lines().filter { it.isNotBlank() }.take(60)
        } catch (e: Exception) {
            // ignore
        }
    }
}

/**
 * Swap only on a real, repeated win: candidate at least 5 ms and 20% faster,
 * three checks in a row. Prevents flapping between near-equal resolvers.
 */
fun shouldSwapResolver(currentMs: Double?, candidateMs: Double?, winStreak: Int): Boolean {
    if (currentMs == null || candidateMs == null) return false
    if (winStreak < 3) return false
    return candidateMs <= currentMs - 5.0 && candidateMs <= currentMs * 0.8
}

fun isResolverWin(currentMs: Double?, candidateMs: Double?): Boolean {
    if (currentMs == null || candidateMs == null) return false
    return candidateMs <= currentMs - 5.0 && candidateMs <= currentMs * 0.8
}

/**
 * Short-lived DNS answer cache. Repeated lookups (games re-resolve the same
 * hosts constantly) answer instantly from memory. 30 second cap keeps
 * answers fresh; transaction ID is rewritten per query.
 */
class DnsCache(private val ttlMs: Long = 30_000, private val maxEntries: Int = 512) {
    private data class Entry(val answer: ByteArray, val expiresAt: Long)

    private val map = LinkedHashMap<String, Entry>()
    var hits: Int = 0
        private set

    private fun key(query: ByteArray): String? {
        if (query.size <= 12) return null
        // Question section starts at byte 12; transaction ID excluded.
        return query.copyOfRange(12, query.size).joinToString(",") { (it.toInt() and 0xFF).toString() }
    }

    @Synchronized
    fun get(query: ByteArray, now: Long = System.currentTimeMillis()): ByteArray? {
        val k = key(query) ?: return null
        val entry = map[k] ?: return null
        if (now > entry.expiresAt) {
            map.remove(k)
            return null
        }
        hits++
        val answer = entry.answer.copyOf()
        if (answer.size >= 2 && query.size >= 2) {
            answer[0] = query[0]
            answer[1] = query[1]
        }
        return answer
    }

    /** Expired but recent answer for serve-stale (RFC 8767 style). */
    @Synchronized
    fun getStale(query: ByteArray, now: Long = System.currentTimeMillis()): ByteArray? {
        val k = key(query) ?: return null
        val entry = map[k] ?: return null
        if (now > entry.expiresAt + 300_000) {
            map.remove(k)
            return null
        }
        val answer = entry.answer.copyOf()
        if (answer.size >= 2 && query.size >= 2) {
            answer[0] = query[0]
            answer[1] = query[1]
        }
        return answer
    }

    @Synchronized
    fun put(query: ByteArray, answer: ByteArray, now: Long = System.currentTimeMillis()) {
        val k = key(query) ?: return
        if (map.size >= maxEntries) {
            val first = map.keys.firstOrNull()
            if (first != null) map.remove(first)
        }
        map[k] = Entry(answer.copyOf(), now + ttlMs)
    }

    @Synchronized
    fun clear() = map.clear()

    @Synchronized
    fun size(): Int = map.size
}

/** Restarts always-on Boost after reboot when the user left it enabled. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("boost_enabled", false)) return
        OptimizerEvents.log(context, "Boot detected, restoring always-on Boost")
        try {
            DnsVpnService.start(
                context,
                prefs.getString("boost_resolver_ip", "1.1.1.1") ?: "1.1.1.1",
                prefs.getString("boost_resolver_name", "Cloudflare") ?: "Cloudflare",
            )
        } catch (e: Exception) {
            OptimizerEvents.log(context, "DNS Boost needs one tap after reboot (Android VPN rule)")
        }
        try {
            GameModeService.start(context)
        } catch (e: Exception) {
            OptimizerEvents.log(context, "Game Mode needs one tap after reboot (Android background rule)")
        }
    }
}
