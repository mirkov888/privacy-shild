package com.mora.shield

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================
// Mode Pengembang — alat pengujian: izinkan screenshot
// (matikan FLAG_SECURE), paksa refresh rate maksimum
// panel (mis. 120 Hz), salin log & info build untuk
// laporan bug. Dipakai MainActivity saat startup.
// =====================================================

private const val DEV_PREFS = "mora_dev"

/** Minta mode display dengan refresh rate tertinggi pada resolusi saat ini. */
fun applyMaxRefreshRate(activity: Activity, enabled: Boolean) {
    val window = activity.window
    val lp = window.attributes
    if (!enabled) {
        lp.preferredDisplayModeId = 0
        lp.preferredRefreshRate = 0f
        window.attributes = lp
        return
    }
    val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display
    } else {
        @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
    } ?: return
    val current = display.mode
    val best = display.supportedModes
        .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        .maxByOrNull { it.refreshRate } ?: return
    lp.preferredDisplayModeId = best.modeId
    lp.preferredRefreshRate = best.refreshRate
    window.attributes = lp
}

/** (refresh rate mode saat ini, refresh rate maksimum pada resolusi yang sama) */
private fun displayRefreshInfo(activity: Activity?): Pair<Float, Float> {
    if (activity == null) return 0f to 0f
    val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display
    } else {
        @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
    } ?: return 0f to 0f
    val current = display.mode
    val max = display.supportedModes
        .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        .maxOfOrNull { it.refreshRate } ?: current.refreshRate
    return current.refreshRate to max
}

@Composable
fun DevModeScreen() {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val moraPrefs = remember { ctx.getSharedPreferences("mora", Context.MODE_PRIVATE) }
    val devPrefs = remember { ctx.getSharedPreferences(DEV_PREFS, Context.MODE_PRIVATE) }

    var allowScreenshot by remember { mutableStateOf(!moraPrefs.getBoolean("secure", true)) }
    var force120 by remember { mutableStateOf(devPrefs.getBoolean("force120", true)) }
    var logText by remember { mutableStateOf("") }
    var busyLog by remember { mutableStateOf(false) }
    val refreshInfo = remember { displayRefreshInfo(activity) }

    val versionInfo = remember {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
        "${info.versionName ?: "?"} ($code)"
    }
    val deviceInfo = remember {
        listOf(
            "Versi aplikasi" to versionInfo,
            "Android" to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            "Perangkat" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Refresh rate" to "${refreshInfo.first.toInt()} Hz (maks ${refreshInfo.second.toInt()} Hz)",
            "Root" to if (Root.available()) "Tersedia" else "Tidak terdeteksi"
        )
    }

    fun takeLog(command: String) {
        scope.launch {
            busyLog = true
            val r = withContext(Dispatchers.IO) { Root.sh("$command 2>&1") }
            logText = r.out
            busyLog = false
            if (!r.ok && r.out.isBlank()) Store.message = "Gagal mengambil log (butuh root)"
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Mode Pengembang",
            "Alat untuk pengujian dan laporan bug: screenshot, refresh rate maksimum, dan salin log."
        )

        MoraCard(Modifier.fillMaxWidth()) {
            SectionHeader("Tampilan & screenshot")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Izinkan screenshot & rekam layar", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Mematikan FLAG_SECURE agar hasil screenshot tidak hitam. Berlaku langsung dan tersimpan (sama dengan pengaturan \"secure\").",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(allowScreenshot, { on ->
                    allowScreenshot = on
                    moraPrefs.edit().putBoolean("secure", !on).apply()
                    if (on) {
                        activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        activity?.window?.setFlags(
                            WindowManager.LayoutParams.FLAG_SECURE,
                            WindowManager.LayoutParams.FLAG_SECURE
                        )
                    }
                    Store.message = if (on) "Screenshot diizinkan" else "Screenshot diblokir (hasil hitam)"
                })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Refresh rate maksimum (120 Hz)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Meminta mode display tercepat panel (${refreshInfo.second.toInt()} Hz) agar animasi UI sehalus mungkin. Bisa memakai baterai lebih banyak.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(force120, { on ->
                    force120 = on
                    devPrefs.edit().putBoolean("force120", on).apply()
                    activity?.let { applyMaxRefreshRate(it, on) }
                    Store.message = if (on) "Refresh rate maksimum aktif" else "Refresh rate kembali adaptif"
                })
            }
        }

        MoraCard(Modifier.fillMaxWidth()) {
            SectionHeader("Log untuk laporan bug", "Ambil log terakhir, lalu salin atau bagikan.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { takeLog("logcat -d -t 1500 *:E") },
                    enabled = !busyLog,
                    modifier = Modifier.weight(1f)
                ) { Text("Log error") }
                OutlinedButton(
                    onClick = { takeLog("logcat -d -t 800") },
                    enabled = !busyLog,
                    modifier = Modifier.weight(1f)
                ) { Text("Logcat penuh") }
            }
            if (busyLog) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                    Text("Mengambil log…", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (logText.isNotBlank()) {
                Text(
                    logText,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().height(260.dp).verticalScroll(rememberScrollState())
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { clipboard.setText(AnnotatedString(logText)); Store.message = "Log disalin" },
                        modifier = Modifier.weight(1f)
                    ) { Text("Salin log") }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Log Mora Shield")
                                putExtra(Intent.EXTRA_TEXT, logText)
                            }
                            runCatching { ctx.startActivity(Intent.createChooser(intent, "Bagikan log")) }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Bagikan") }
                }
            }
            OutlinedButton(
                onClick = { Store.requestedTab = 29 },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Buka Log Sistem (logcat & dmesg)") }
        }

        MoraCard(Modifier.fillMaxWidth()) {
            SectionHeader("Info build & perangkat")
            InfoList(deviceInfo)
            OutlinedButton(
                onClick = {
                    val text = deviceInfo.joinToString("\n") { "${it.first}: ${it.second}" }
                    clipboard.setText(AnnotatedString(text))
                    Store.message = "Info perangkat disalin"
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Salin info perangkat") }
        }

        Spacer(Modifier.height(8.dp))
    }
}
