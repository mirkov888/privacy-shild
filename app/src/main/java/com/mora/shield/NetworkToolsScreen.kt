package com.mora.shield

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

// =====================================================
// JARINGAN & WiFi
// Kecepatan real-time (TrafficStats), tes kecepatan aktif,
// info koneksi (WiFi / seluler / Ethernet RJ45), dan
// pengaturan WiFi lewat root (`svc wifi`, `cmd wifi`).
// =====================================================

private data class LinkInfo(
    val transport: String,
    val ssid: String?,
    val bssid: String?,
    val rssiDbm: Int?,
    val signalPercent: Int?,
    val linkSpeedMbps: Int?,
    val frequencyMhz: Int?,
    val ips: List<String>,
    val gateway: String?,
    val dns: List<String>
)

private data class ScanEntry(
    val ssid: String,
    val bssid: String,
    val levelDbm: Int,
    val frequencyMhz: Int,
    val security: String
)

private data class SavedNetwork(val id: String, val ssid: String, val security: String)

/** Pisahkan nilai dan satuan kecepatan untuk tampilan besar: ("12.4", "MB/s"). */
private fun speedParts(bytesPerSec: Long): Pair<String, String> = when {
    bytesPerSec < 0 -> "-" to ""
    bytesPerSec >= 1_000_000_000 -> String.format(Locale.US, "%.2f", bytesPerSec / 1e9) to "GB/s"
    bytesPerSec >= 1_000_000 -> String.format(Locale.US, "%.2f", bytesPerSec / 1e6) to "MB/s"
    bytesPerSec >= 1_000 -> String.format(Locale.US, "%.1f", bytesPerSec / 1e3) to "KB/s"
    else -> "$bytesPerSec" to "B/s"
}

private fun mbpsOf(bytesPerSec: Long): String =
    String.format(Locale.US, "%.1f Mbps", bytesPerSec * 8.0 / 1_000_000.0)

private fun bandLabel(frequencyMhz: Int): String = when {
    frequencyMhz >= 5_900 -> "6 GHz"
    frequencyMhz >= 4_900 -> "5 GHz"
    frequencyMhz >= 2_400 -> "2.4 GHz"
    else -> "$frequencyMhz MHz"
}

// ---------- Tes kecepatan aktif (server publik Cloudflare) ----------

private fun openConn(url: String): HttpURLConnection {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 10_000
    conn.readTimeout = 20_000
    conn.setRequestProperty("User-Agent", "MoraShield/3.10.0")
    return conn
}

/** Ping HTTP: 5 permintaan kecil, ambil median (ms) dari sampel yang berhasil. */
private fun measurePingMs(): Long {
    val samples = mutableListOf<Long>()
    repeat(5) {
        runCatching {
            val start = System.nanoTime()
            val conn = openConn("https://speed.cloudflare.com/__down?bytes=0")
            try {
                conn.inputStream.use { it.readBytes() }
                samples += (System.nanoTime() - start) / 1_000_000
            } finally {
                conn.disconnect()
            }
        }
    }
    if (samples.isEmpty()) throw IOException("Ping gagal")
    samples.sort()
    return samples[samples.size / 2]
}

/** Download uji; [onProgress] dipanggil berkala dengan (byteTerbaca, detikBerjalan). Mengembalikan Mbps. */
private suspend fun measureDownloadMbps(onProgress: (Long, Double) -> Unit): Double {
    val targetBytes = 25_000_000L
    val maxSeconds = 15.0
    val urls = listOf(
        "https://speed.cloudflare.com/__down?bytes=$targetBytes",
        "https://proof.ovh.net/files/10Mb.dat"
    )
    var lastError: Exception? = null
    for (url in urls) {
        try {
            val conn = openConn(url)
            try {
                val input = conn.inputStream
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                val start = System.nanoTime()
                var lastReport = start
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    val now = System.nanoTime()
                    val elapsed = (now - start) / 1e9
                    if (now - lastReport > 250_000_000) {
                        onProgress(total, elapsed)
                        lastReport = now
                    }
                    if (total >= targetBytes || elapsed >= maxSeconds) break
                }
                val elapsed = (System.nanoTime() - start) / 1e9
                if (total <= 0 || elapsed <= 0) throw IOException("Tidak ada data terunduh")
                return total * 8.0 / elapsed / 1_000_000.0
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            lastError = e
        }
    }
    throw lastError ?: IOException("Download uji gagal")
}

/** Upload uji 10 MB ke endpoint Cloudflare. Mengembalikan Mbps. */
private suspend fun measureUploadMbps(onProgress: (Long, Double) -> Unit): Double {
    val totalBytes = 10_000_000
    val payload = ByteArray(64 * 1024)
    val conn = openConn("https://speed.cloudflare.com/__up")
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(totalBytes)
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        val start = System.nanoTime()
        var sent = 0
        var lastReport = start
        conn.outputStream.use { out ->
            while (sent < totalBytes) {
                currentCoroutineContext().ensureActive()
                val chunk = minOf(payload.size, totalBytes - sent)
                out.write(payload, 0, chunk)
                sent += chunk
                val now = System.nanoTime()
                if (now - lastReport > 250_000_000) {
                    onProgress(sent.toLong(), (now - start) / 1e9)
                    lastReport = now
                }
            }
            out.flush()
        }
        val code = conn.responseCode
        val elapsed = (System.nanoTime() - start) / 1e9
        if (code !in 200..299) throw IOException("Server menolak upload (HTTP $code)")
        if (elapsed <= 0) throw IOException("Pengukuran upload gagal")
        return totalBytes * 8.0 / elapsed / 1_000_000.0
    } finally {
        conn.disconnect()
    }
}

private fun readLinkInfo(context: Context): LinkInfo {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    val network = cm.activeNetwork
    val caps = network?.let { cm.getNetworkCapabilities(it) }
    val transport = when {
        caps == null -> "Tidak ada koneksi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet (RJ45)"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Seluler"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        else -> "Lainnya"
    }
    val lp = network?.let { cm.getLinkProperties(it) }
    val ips = lp?.linkAddresses?.mapNotNull { it.address?.hostAddress } ?: emptyList()
    val dns = lp?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
    val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress

    var ssid: String? = null
    var bssid: String? = null
    var rssi: Int? = null
    var percent: Int? = null
    var linkSpeed: Int? = null
    var frequency: Int? = null
    if (transport == "WiFi") {
        @Suppress("DEPRECATION")
        val info = runCatching { wm.connectionInfo }.getOrNull()
        if (info != null && info.networkId != -1) {
            ssid = info.ssid?.removePrefix("\"")?.removeSuffix("\"")?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
            bssid = info.bssid?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
            rssi = info.rssi.takeIf { it != -127 }
            percent = rssi?.let { WifiManager.calculateSignalLevel(it, 101) }
            linkSpeed = info.linkSpeed.takeIf { it > 0 }
            frequency = info.frequency.takeIf { it > 0 }
        }
    }
    return LinkInfo(transport, ssid, bssid, rssi, percent, linkSpeed, frequency, ips, gateway, dns)
}

private fun readScanResults(context: Context): List<ScanEntry> {
    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    @Suppress("DEPRECATION")
    val results = runCatching { wm.scanResults }.getOrNull() ?: return emptyList()
    return results
        .filter { !it.SSID.isNullOrBlank() }
        .map {
            val caps = it.capabilities ?: ""
            val security = when {
                caps.contains("WPA3", true) -> "WPA3"
                caps.contains("WPA2", true) -> "WPA2"
                caps.contains("WPA", true) -> "WPA"
                caps.contains("WEP", true) -> "WEP"
                else -> "Terbuka"
            }
            ScanEntry(it.SSID, it.BSSID ?: "", it.level, it.frequency, security)
        }
        .sortedByDescending { it.levelDbm }
}

// Format `cmd wifi list-networks`: "Network Id  SSID  Security type"
private val SAVED_NETWORK_REGEX = Regex("""^(\d+)\s+(.+?)\s+(open|owe|wep|wpa|wpa2|wpa3|wpa2-wpa3|wpa3-enterprise|wpa2-enterprise|sae|psk|eap\S*)\s*$""", RegexOption.IGNORE_CASE)

private fun parseSavedNetworks(output: String): List<SavedNetwork> {
    val out = mutableListOf<SavedNetwork>()
    output.lineSequence().forEach { raw ->
        val line = raw.trim()
        val match = SAVED_NETWORK_REGEX.find(line)
        if (match != null) {
            out += SavedNetwork(match.groupValues[1], match.groupValues[2].trim(), match.groupValues[3].uppercase())
        }
    }
    return out
}

// ---------- Komponen UI ----------
// MoraCard, SectionHeader, InfoRow, StatTile memakai versi bersama dari UiKit.kt.

@Composable
private fun SpeedReadout(label: String, bps: Long, color: Color, modifier: Modifier = Modifier) {
    val (value, unit) = speedParts(bps)
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = color)
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(mbpsOf(bps), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(14.dp).height(4.dp)) { drawRect(color) }
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SignalBars(levelDbm: Int) {
    val filled = when {
        levelDbm >= -50 -> 4
        levelDbm >= -60 -> 3
        levelDbm >= -70 -> 2
        levelDbm >= -80 -> 1
        else -> 0
    }
    val onColor = MaterialTheme.colorScheme.primary
    val offColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.width(22.dp).height(16.dp)) {
        val barWidth = size.width / 7f
        for (i in 0 until 4) {
            val barHeight = size.height * (0.35f + 0.22f * i)
            drawRect(
                color = if (i < filled) onColor else offColor,
                topLeft = Offset(i * barWidth * 1.75f, size.height - barHeight),
                size = androidx.compose.ui.geometry.Size(barWidth, barHeight)
            )
        }
    }
}

@Composable
fun NetworkToolsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var downBps by remember { mutableLongStateOf(0L) }
    var upBps by remember { mutableLongStateOf(0L) }
    var trafficSupported by remember { mutableStateOf(true) }
    var link by remember { mutableStateOf<LinkInfo?>(null) }
    val history = remember { mutableStateListOf<Pair<Long, Long>>() }

    var wifiOn by remember { mutableStateOf<Boolean?>(null) }
    var scanEntries by remember { mutableStateOf<List<ScanEntry>>(emptyList()) }
    var savedNetworks by remember { mutableStateOf<List<SavedNetwork>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    var connectTarget by remember { mutableStateOf<ScanEntry?>(null) }
    var connectPassword by remember { mutableStateOf("") }

    var macCurrent by remember { mutableStateOf("") }
    var macCustom by remember { mutableStateOf("") }
    var macStatus by remember { mutableStateOf("") }

    var testRunning by remember { mutableStateOf(false) }
    var testPhase by remember { mutableStateOf("") }
    var testPingMs by remember { mutableStateOf<Long?>(null) }
    var testDownMbps by remember { mutableStateOf<Double?>(null) }
    var testUpMbps by remember { mutableStateOf<Double?>(null) }
    var testLiveMbps by remember { mutableStateOf<Double?>(null) }
    var testError by remember { mutableStateOf("") }
    var speedHistory by remember { mutableStateOf(loadSpeedHistory(context)) }

    val rootOk = Store.rootOk == true

    fun refreshSaved() {
        if (!rootOk) return
        scope.launch {
            val result = withContext(Dispatchers.IO) { Root.sh("cmd wifi list-networks 2>&1") }
            if (result.ok || result.out.isNotBlank()) {
                savedNetworks = parseSavedNetworks(result.out)
            }
        }
    }

    fun runRoot(label: String, script: String, after: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { Root.sh(script) }
            status = if (result.ok) "$label berhasil." else "$label gagal: ${humanizeError(result.out.ifBlank { "kode ${result.code}" })}"
            busy = false
            after?.invoke()
        }
    }

    fun refreshMac() {
        scope.launch {
            val result = withContext(Dispatchers.IO) { Root.sh("cat /sys/class/net/wlan0/address 2>&1") }
            macCurrent = result.out.trim().lines().firstOrNull()?.trim().orEmpty()
        }
    }

    fun applyMac(mac: String, label: String) {
        if (busy) return
        busy = true
        scope.launch {
            val prefs = context.getSharedPreferences("mora_mac", Context.MODE_PRIVATE)
            val before = withContext(Dispatchers.IO) { Root.sh("cat /sys/class/net/wlan0/address 2>&1").out.trim() }
            if (prefs.getString("orig_wlan0", "").isNullOrBlank() && before.matches(Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}"))) {
                prefs.edit().putString("orig_wlan0", before).apply()
            }
            val result = withContext(Dispatchers.IO) {
                Root.sh("ip link set wlan0 down 2>&1; ip link set wlan0 address $mac 2>&1; ip link set wlan0 up 2>&1; sleep 1; cat /sys/class/net/wlan0/address 2>&1")
            }
            val now = result.out.trim().lines().lastOrNull()?.trim().orEmpty()
            macCurrent = now
            macStatus = if (now.equals(mac, ignoreCase = true)) {
                "$label berhasil — MAC sekarang $now. WiFi akan tersambung ulang."
            } else {
                "$label gagal (MAC tetap ${now.ifBlank { "?" }}). Driver WiFi ROM ini mungkin menolak perubahan MAC.\n${result.out.take(200)}"
            }
            busy = false
        }
    }

    fun randomMac(): String {
        val rnd = java.util.Random()
        val bytes = ByteArray(6)
        rnd.nextBytes(bytes)
        bytes[0] = ((bytes[0].toInt() and 0xFC) or 0x02).toByte()
        return bytes.joinToString(":") { String.format(java.util.Locale.US, "%02x", it) }
    }

    // Sampler kecepatan + info koneksi, 1 detik.
    LaunchedEffect(Unit) {
        var lastRx = TrafficStats.getTotalRxBytes()
        var lastTx = TrafficStats.getTotalTxBytes()
        if (lastRx < 0 || lastTx < 0) trafficSupported = false
        while (true) {
            delay(1000)
            val rx = TrafficStats.getTotalRxBytes()
            val tx = TrafficStats.getTotalTxBytes()
            if (rx >= 0 && tx >= 0 && lastRx >= 0 && lastTx >= 0) {
                downBps = (rx - lastRx).coerceAtLeast(0)
                upBps = (tx - lastTx).coerceAtLeast(0)
                history += downBps to upBps
                if (history.size > 60) history.removeAt(0)
            }
            lastRx = rx
            lastTx = tx
            link = withContext(Dispatchers.IO) { readLinkInfo(context) }
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiOn = runCatching { wm.isWifiEnabled }.getOrNull()
        }
    }

    LaunchedEffect(Unit) {
        scanEntries = withContext(Dispatchers.IO) { readScanResults(context) }
        refreshSaved()
        refreshMac()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Jaringan & WiFi", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Kecepatan real-time, tes kecepatan, info koneksi, dan pengaturan WiFi.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---------- Kecepatan real-time ----------
        item {
            MoraCard {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Kecepatan saat ini", fontWeight = FontWeight.SemiBold)
                    val transport = link?.transport ?: "—"
                    StatusChip(transport)
                }
                if (!trafficSupported) {
                    Text(
                        "TrafficStats tidak didukung perangkat/ROM ini, kecepatan tidak bisa dihitung.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(Modifier.fillMaxWidth()) {
                        SpeedReadout("Unduh", downBps, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                        SpeedReadout("Unggah", upBps, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                    }
                    if (history.size >= 2) {
                        val downColor = MaterialTheme.colorScheme.primary
                        val upColor = MaterialTheme.colorScheme.tertiary
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LegendItem("Unduh", downColor)
                            LegendItem("Unggah", upColor)
                        }
                        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                            val maxValue = (history.maxOf { maxOf(it.first, it.second) }).coerceAtLeast(1L).toFloat()
                            val stepX = size.width / (history.size - 1).toFloat()
                            val downPoints = history.mapIndexed { i, v -> Offset(i * stepX, size.height - (v.first.toFloat() / maxValue * size.height)) }
                            val upPoints = history.mapIndexed { i, v -> Offset(i * stepX, size.height - (v.second.toFloat() / maxValue * size.height)) }
                            val fillPath = Path().apply {
                                moveTo(downPoints.first().x, size.height)
                                downPoints.forEach { lineTo(it.x, it.y) }
                                lineTo(downPoints.last().x, size.height)
                                close()
                            }
                            drawPath(fillPath, downColor.copy(alpha = 0.15f))
                            downPoints.zipWithNext().forEach { (a, b) -> drawLine(downColor, a, b, strokeWidth = 3f) }
                            upPoints.zipWithNext().forEach { (a, b) -> drawLine(upColor, a, b, strokeWidth = 3f) }
                        }
                        Text(
                            "60 detik terakhir · semua jalur (WiFi, seluler, Ethernet)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // ---------- Tes kecepatan aktif ----------
        item {
            MoraCard {
                Text("Tes kecepatan", fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Ping (ms)", testPingMs?.toString() ?: "—", Modifier.weight(1f), flat = true)
                    StatTile("Unduh (Mbps)", testDownMbps?.let { String.format(Locale.US, "%.1f", it) } ?: "—", Modifier.weight(1f), flat = true)
                    StatTile("Unggah (Mbps)", testUpMbps?.let { String.format(Locale.US, "%.1f", it) } ?: "—", Modifier.weight(1f), flat = true)
                }
                Button(
                    enabled = !testRunning,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        testRunning = true
                        testError = ""
                        testPingMs = null
                        testDownMbps = null
                        testUpMbps = null
                        testLiveMbps = null
                        scope.launch {
                            try {
                                testPhase = "Mengukur ping…"
                                testPingMs = withContext(Dispatchers.IO) { measurePingMs() }
                                testPhase = "Mengukur download…"
                                testDownMbps = withContext(Dispatchers.IO) {
                                    measureDownloadMbps { bytes, seconds ->
                                        testLiveMbps = if (seconds > 0) bytes * 8.0 / seconds / 1_000_000.0 else null
                                    }
                                }
                                testLiveMbps = null
                                testPhase = "Mengukur upload…"
                                testUpMbps = withContext(Dispatchers.IO) {
                                    measureUploadMbps { bytes, seconds ->
                                        testLiveMbps = if (seconds > 0) bytes * 8.0 / seconds / 1_000_000.0 else null
                                    }
                                }
                                testPhase = "Selesai"
                                val entry = SpeedEntry(
                                    time = System.currentTimeMillis(),
                                    pingMs = testPingMs ?: -1,
                                    downMbps = testDownMbps ?: 0.0,
                                    upMbps = testUpMbps ?: 0.0,
                                    transport = link?.transport ?: "-"
                                )
                                speedHistory = (speedHistory + entry).takeLast(50)
                                saveSpeedHistory(context, speedHistory)
                            } catch (e: Exception) {
                                testError = "Tes gagal: ${e.message ?: "koneksi bermasalah"}"
                                testPhase = ""
                            } finally {
                                testLiveMbps = null
                                testRunning = false
                            }
                        }
                    }
                ) { Text(if (testRunning) "Menguji…" else "Mulai tes") }
                if (testPhase.isNotBlank()) {
                    Text(
                        testPhase + (testLiveMbps?.let { " ${String.format(Locale.US, "%.1f", it)} Mbps" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (testError.isNotBlank()) {
                    Text(testError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    "Server publik Cloudflare (unduh hingga 25 MB, unggah 10 MB) lewat jalur aktif. Hasil bisa berbeda dari Speedtest karena server dan metode berbeda.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---------- Riwayat tes kecepatan ----------
        if (speedHistory.isNotEmpty()) {
            item {
                MoraCard {
                    Text("Riwayat tes kecepatan", fontWeight = FontWeight.SemiBold)
                    val recent = speedHistory.takeLast(12)
                    val maxMbps = recent.maxOf { maxOf(it.downMbps, it.upMbps) }.coerceAtLeast(1.0)
                    val downColor = MaterialTheme.colorScheme.primary
                    val upColor = MaterialTheme.colorScheme.tertiary
                    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                        val w = size.width
                        val h = size.height
                        val slot = w / recent.size.coerceAtLeast(1)
                        val barWidth = slot * 0.32f
                        recent.forEachIndexed { i, e ->
                            val x = slot * i + slot * 0.14f
                            val downH = (e.downMbps / maxMbps * h).toFloat().coerceAtLeast(2f)
                            val upH = (e.upMbps / maxMbps * h).toFloat().coerceAtLeast(2f)
                            drawRect(downColor, androidx.compose.ui.geometry.Offset(x, h - downH),
                                androidx.compose.ui.geometry.Size(barWidth, downH))
                            drawRect(upColor, androidx.compose.ui.geometry.Offset(x + barWidth + 2f, h - upH),
                                androidx.compose.ui.geometry.Size(barWidth, upH))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("■ Unduh", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text("■ Unggah", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        Text("Maks " + String.format(Locale.US, "%.0f", maxMbps) + " Mbps",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val fmt = SimpleDateFormat("dd MMM HH:mm", Locale("id", "ID"))
                    speedHistory.takeLast(5).reversed().forEach { e ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(fmt.format(Date(e.time)) + " · " + e.transport,
                                style = MaterialTheme.typography.bodySmall)
                            Text(
                                String.format(Locale.US, "↓%.1f ↑%.1f Mbps · %d ms", e.downMbps, e.upMbps, e.pingMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(onClick = {
                        speedHistory = emptyList()
                        saveSpeedHistory(context, emptyList())
                    }) { Text("Hapus riwayat") }
                }
            }
        }

        // ---------- Info koneksi ----------
        item { SectionHeader("Koneksi aktif") }
        item {
            MoraCard {
                val info = link
                if (info == null) {
                    Text("Memuat…", style = MaterialTheme.typography.bodySmall)
                } else {
                    val rows = mutableListOf<Pair<String, String>>()
                    rows += "Jalur" to info.transport
                    info.ssid?.let { rows += "SSID" to it }
                    info.bssid?.let { rows += "BSSID" to it }
                    info.rssiDbm?.let { rows += "Sinyal" to "$it dBm${info.signalPercent?.let { p -> " ($p%)" } ?: ""}" }
                    info.linkSpeedMbps?.let { rows += "Link speed" to "$it Mbps" }
                    info.frequencyMhz?.let { rows += "Frekuensi" to "$it MHz (${bandLabel(it)})" }
                    if (info.ips.isNotEmpty()) rows += "IP" to info.ips.joinToString(", ")
                    info.gateway?.let { rows += "Gateway" to it }
                    if (info.dns.isNotEmpty()) rows += "DNS" to info.dns.joinToString(", ")
                    rows.forEachIndexed { index, (label, value) ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        InfoRow(label, value)
                    }
                }
            }
        }

        // ---------- Pengaturan WiFi ----------
        item { SectionHeader("Pengaturan WiFi") }
        item {
            MoraCard {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("WiFi", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (wifiOn == true) "Aktif" else "Nonaktif",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = wifiOn == true,
                        enabled = !busy && wifiOn != null,
                        onCheckedChange = { target ->
                            if (rootOk) {
                                runRoot(
                                    if (target) "Menyalakan WiFi" else "Mematikan WiFi",
                                    if (target) "svc wifi enable" else "svc wifi disable"
                                )
                            } else {
                                // Android 10+ memblokir toggle dari aplikasi biasa; buka panel sistem.
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                                status = "Root tidak tersedia, panel WiFi sistem dibuka."
                            }
                        }
                    )
                }
                if (!rootOk) {
                    Text(
                        "Root tidak terdeteksi: toggle memakai panel sistem, dan sambung/lupakan jaringan tidak tersedia.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                val started = withContext(Dispatchers.IO) {
                                    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                                    @Suppress("DEPRECATION")
                                    runCatching { wm.startScan() }.getOrDefault(false)
                                }
                                delay(2500)
                                scanEntries = withContext(Dispatchers.IO) { readScanResults(context) }
                                status = if (started) "Scan selesai: ${scanEntries.size} jaringan ditemukan."
                                else "Scan dibatasi Android (throttle) atau izin lokasi belum diberikan; menampilkan hasil terakhir (${scanEntries.size})."
                                busy = false
                            }
                        }
                    ) { Text("Scan WiFi") }
                    OutlinedButton(
                        enabled = !busy && rootOk,
                        onClick = {
                            runRoot("Memutus WiFi", "cmd wifi disconnect 2>&1") { refreshSaved() }
                        }
                    ) { Text("Putuskan") }
                }
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (scanEntries.isNotEmpty()) {
            item { SectionHeader("Jaringan sekitar") }
            items(scanEntries, key = { it.bssid + it.ssid }) { entry ->
                MoraCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SignalBars(entry.levelDbm)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(entry.ssid, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${entry.levelDbm} dBm · ${bandLabel(entry.frequencyMhz)} · ${entry.security}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            enabled = !busy && rootOk,
                            onClick = {
                                if (entry.security == "Terbuka") {
                                    runRoot(
                                        "Menyambung ke ${entry.ssid}",
                                        "cmd wifi connect-network ${Root.quote(entry.ssid)} open 2>&1"
                                    ) { refreshSaved() }
                                } else {
                                    connectPassword = ""
                                    connectTarget = entry
                                }
                            }
                        ) { Text("Sambung") }
                    }
                }
            }
        }

        // ---------- Jaringan tersimpan ----------
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SectionHeader("Jaringan tersimpan")
                TextButton(enabled = !busy && rootOk, onClick = { refreshSaved() }) { Text("Muat ulang") }
            }
        }
        if (!rootOk) {
            item {
                Text(
                    "Daftar jaringan tersimpan membutuhkan root.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (savedNetworks.isEmpty()) {
            item {
                Text(
                    "Tidak ada jaringan tersimpan yang terbaca (atau perintah cmd wifi tidak tersedia di ROM ini).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(savedNetworks, key = { it.id }) { net ->
                MoraCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(net.ssid, fontWeight = FontWeight.SemiBold)
                            Text(
                                "ID ${net.id} · ${net.security}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                val sec = when (net.security.lowercase()) {
                                    "open" -> "open"
                                    "wep" -> "wep"
                                    "wpa" -> "wpa2"
                                    "wpa3", "sae" -> "wpa3"
                                    else -> "wpa2"
                                }
                                runRoot(
                                    "Menyambung ke ${net.ssid}",
                                    "cmd wifi connect-network ${Root.quote(net.ssid)} $sec 2>&1"
                                )
                            }
                        ) { Text("Sambung") }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                runRoot("Melupakan ${net.ssid}", "cmd wifi forget-network ${net.id} 2>&1") { refreshSaved() }
                            }
                        ) { Text("Lupakan") }
                    }
                }
            }
        }

        // ---------- MAC Changer ----------
        item { SectionHeader("MAC Changer") }
        item {
            MoraCard {
                Text("MAC Changer — wlan0", fontWeight = FontWeight.SemiBold)
                Text(
                    "Ubah alamat MAC WiFi lewat root (ip link). Koneksi WiFi putus sesaat lalu tersambung ulang. MAC kembali seperti semula setelah reboot; MAC asli tersimpan untuk dipulihkan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                InfoRow("MAC saat ini", macCurrent.ifBlank { "—" })
                val origMac = context.getSharedPreferences("mora_mac", Context.MODE_PRIVATE).getString("orig_wlan0", "").orEmpty()
                if (origMac.isNotBlank()) InfoRow("MAC asli tersimpan", origMac)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { applyMac(randomMac(), "MAC acak") }, enabled = !busy && rootOk) { Text("MAC acak") }
                    OutlinedButton(onClick = { refreshMac() }, enabled = !busy) { Text("Periksa") }
                    if (origMac.isNotBlank()) {
                        OutlinedButton(onClick = { applyMac(origMac, "Pulihkan MAC asli") }, enabled = !busy && rootOk) { Text("Pulihkan asli") }
                    }
                }
                OutlinedTextField(
                    macCustom, { macCustom = it },
                    label = { Text("MAC custom (xx:xx:xx:xx:xx:xx)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { applyMac(macCustom.trim(), "MAC custom") },
                    enabled = !busy && rootOk && macCustom.trim().matches(Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Terapkan MAC custom") }
                if (macStatus.isNotBlank()) {
                    Text(macStatus, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Text(
                "Catatan: hasil scan membutuhkan izin lokasi (atau izin perangkat WiFi terdekat). Android membatasi scan menjadi beberapa kali per 2 menit. Perintah sambung/lupakan memakai root (cmd wifi); pada ROM tertentu perintah ini bisa tidak tersedia.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // Dialog kata sandi untuk jaringan terenkripsi
    val target = connectTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { connectTarget = null },
            title = { Text("Sambung ke ${target.ssid}") },
            text = {
                OutlinedTextField(
                    value = connectPassword,
                    onValueChange = { connectPassword = it },
                    label = { Text("Kata sandi WiFi") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = connectPassword.isNotEmpty(),
                    onClick = {
                        val sec = when (target.security) {
                            "WPA3" -> "wpa3"
                            "WEP" -> "wep"
                            else -> "wpa2"
                        }
                        val ssid = target.ssid
                        val pass = connectPassword
                        connectTarget = null
                        runRoot(
                            "Menyambung ke $ssid",
                            "cmd wifi connect-network ${Root.quote(ssid)} $sec ${Root.quote(pass)} 2>&1"
                        ) { refreshSaved() }
                    }
                ) { Text("Sambung") }
            },
            dismissButton = {
                TextButton(onClick = { connectTarget = null }) { Text("Batal") }
            }
        )
    }
}

/** Satu hasil tes kecepatan yang disimpan. */
private data class SpeedEntry(
    val time: Long,
    val pingMs: Long,
    val downMbps: Double,
    val upMbps: Double,
    val transport: String
)

private fun loadSpeedHistory(context: android.content.Context): List<SpeedEntry> {
    val raw = context.getSharedPreferences("mora_speed_history", android.content.Context.MODE_PRIVATE)
        .getString("entries", null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SpeedEntry(
                time = o.optLong("t"),
                pingMs = o.optLong("p", -1),
                downMbps = o.optDouble("d"),
                upMbps = o.optDouble("u"),
                transport = o.optString("tr", "-")
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveSpeedHistory(context: android.content.Context, entries: List<SpeedEntry>) {
    val arr = JSONArray()
    entries.forEach { e ->
        arr.put(JSONObject()
            .put("t", e.time)
            .put("p", e.pingMs)
            .put("d", e.downMbps)
            .put("u", e.upMbps)
            .put("tr", e.transport))
    }
    context.getSharedPreferences("mora_speed_history", android.content.Context.MODE_PRIVATE)
        .edit().putString("entries", arr.toString()).apply()
}
