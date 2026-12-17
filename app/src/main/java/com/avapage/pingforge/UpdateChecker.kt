package com.avapage.pingforge

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Automatic updates from GitHub Releases.
 *
 * Checks on launch (throttled to every 6 hours unless forced), downloads
 * the new APK in the background automatically, then asks for the one
 * install confirmation Android mandates for sideloaded apps. No app can
 * silently install without root or device-owner status, so one tap is
 * the floor and the app says so.
 */
data class UpdateInfo(
    val version: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val notes: String,
)

fun isNewerVersion(latest: String, current: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").split(".")
        .map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    val l = parts(latest)
    val c = parts(current)
    for (i in 0 until maxOf(l.size, c.size)) {
        val lv = l.getOrElse(i) { 0 }
        val cv = c.getOrElse(i) { 0 }
        if (lv != cv) return lv > cv
    }
    return false
}

fun currentVersionName(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
} catch (e: Exception) {
    "0.0.0"
}

suspend fun checkForUpdate(context: Context, force: Boolean = false): UpdateInfo? =
    withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("pingforge", Context.MODE_PRIVATE)
        if (!force && !prefs.getBoolean("auto_update", true)) return@withContext null
        val last = prefs.getLong("update_last_check", 0)
        if (!force && System.currentTimeMillis() - last < 6 * 60 * 60 * 1000L) {
            return@withContext null
        }
        try {
            val conn = URL("https://api.github.com/repos/Avapage/pingforge/releases/latest")
                .openConnection() as HttpURLConnection
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "PingForge-Android")
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            if (conn.responseCode != 200) return@withContext null
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            prefs.edit().putLong("update_last_check", System.currentTimeMillis()).apply()
            val tag = json.optString("tag_name").removePrefix("v")
            if (!isNewerVersion(tag, currentVersionName(context))) return@withContext null
            val assets = json.optJSONArray("assets") ?: return@withContext null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (name.endsWith(".apk")) {
                    return@withContext UpdateInfo(
                        version = tag,
                        apkUrl = asset.optString("browser_download_url"),
                        sizeBytes = asset.optLong("size"),
                        notes = json.optString("body").take(600),
                    )
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

suspend fun downloadUpdate(
    context: Context,
    info: UpdateInfo,
    onProgress: (Int) -> Unit,
): File? = withContext(Dispatchers.IO) {
    try {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "PingForge-v${info.version}.apk")
        if (file.exists() && info.sizeBytes > 0 && file.length() == info.sizeBytes) {
            onProgress(100)
            return@withContext file
        }
        val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "PingForge-Android")
        conn.connectTimeout = 10000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        val total = if (info.sizeBytes > 0) info.sizeBytes else conn.contentLengthLong
        conn.inputStream.use { input ->
            file.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    done += n
                    if (total > 0) onProgress((done * 100 / total).toInt().coerceIn(0, 100))
                }
            }
        }
        if (info.sizeBytes > 0 && file.length() != info.sizeBytes) {
            file.delete()
            return@withContext null
        }
        onProgress(100)
        file
    } catch (e: Exception) {
        null
    }
}

/** Returns false when Android needs the install-unknown-apps approval first. */
fun installUpdate(context: Context, file: File): Boolean {
    if (!context.packageManager.canRequestPackageInstalls()) {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            // settings screen unavailable, user can grant manually
        }
        return false
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    return true
}
