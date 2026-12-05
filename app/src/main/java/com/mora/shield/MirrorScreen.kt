package com.mora.shield

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlin.concurrent.thread

@Composable
fun MirrorScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var deviceIp by remember { mutableStateOf("") }
    var adbWifiOn by remember { mutableStateOf(false) }
    var mirrorOn by remember { mutableStateOf(MirrorState.running) }
    var mirrorClients by remember { mutableStateOf(MirrorState.clients) }

    fun refreshAdb() {
        thread {
            val port = Root.sh("getprop service.adb.tcp.port").out.trim()
            adbWifiOn = port == "5555"
            deviceIp = Root.sh(
                "ip -4 -o addr show scope global 2>/dev/null | awk '{print \$4}' | cut -d/ -f1 | head -n1"
            ).out.trim()
        }
    }

    LaunchedEffect(Unit) {
        refreshAdb()
        while (true) {
            mirrorOn = MirrorState.running
            mirrorClients = MirrorState.clients
            delay(2000)
        }
    }

    fun setAdbWifi(enable: Boolean) {
        if (busy) return
        busy = true
        status = if (enable) "Menyalakan ADB WiFi…" else "Mematikan ADB WiFi…"
        thread {
            if (enable) {
                Root.sh("setprop service.adb.tcp.port 5555; stop adbd; start adbd")
            } else {
                Root.sh("setprop service.adb.tcp.port -1; stop adbd; start adbd")
            }
            Thread.sleep(1500)
            val port = Root.sh("getprop service.adb.tcp.port").out.trim()
            adbWifiOn = port == "5555"
            status = when {
                enable && adbWifiOn -> "ADB WiFi aktif di port 5555. Jalankan perintah di bawah dari PC."
                enable -> "ADB WiFi gagal dinyalakan (properti: \"$port\"). Coba lagi atau periksa root."
                else -> "ADB WiFi dimatikan."
            }
            busy = false
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(context, MirrorService::class.java).apply {
                putExtra(MirrorService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(MirrorService.EXTRA_DATA, result.data)
            }
            ContextCompat.startForegroundService(context, intent)
            status = "Mirror browser dimulai. Buka alamat di bawah dari browser PC."
        } else {
            status = "Izin mirror ditolak — mirror browser tidak dimulai."
        }
    }

    val ipLabel = deviceIp.ifBlank { "<IP HP>" }
    val scrcpyCmd = "adb connect $ipLabel:5555\nscrcpy"
    val mirrorUrl = "http://$ipLabel:${MirrorState.port}"

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Mirror Layar",
            "Tampilkan layar HP ini di PC Linux/Windows — lewat scrcpy (bisa dikontrol) atau browser (hanya lihat)."
        )

        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodyMedium)
        }

        // ---------- scrcpy ----------
        MoraCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mirror via scrcpy", fontWeight = FontWeight.Bold)
                StatusChip(
                    text = if (adbWifiOn) "ADB WiFi aktif" else "ADB WiFi mati",
                    container = if (adbWifiOn) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.errorContainer,
                    content = if (adbWifiOn) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Text(
                "Latensi sangat rendah dan HP bisa dikontrol dari PC (mouse + keyboard). PC perlu memasang scrcpy sekali (gratis): Linux lewat manajer paket (mis. sudo apt install scrcpy / sudo pacman -S scrcpy), Windows unduh dari github.com/Genymobile/scrcpy. HP dan PC harus di WiFi yang sama.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!adbWifiOn) {
                    Button(onClick = { setAdbWifi(true) }, enabled = !busy) { Text("Aktifkan ADB WiFi") }
                } else {
                    OutlinedButton(onClick = { setAdbWifi(false) }, enabled = !busy) { Text("Matikan ADB WiFi") }
                }
                TextButton(onClick = { refreshAdb() }, enabled = !busy) { Text("Segarkan") }
            }
            if (adbWifiOn) {
                Text("Jalankan di terminal PC:", style = MaterialTheme.typography.labelMedium)
                Text(
                    scrcpyCmd,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(scrcpyCmd))
                        Store.message = "Perintah scrcpy disalin"
                    }) { Text("Salin perintah") }
                }
                Text(
                    "Saat pertama kali tersambung, HP akan meminta persetujuan kunci RSA — setujui di HP. Setelah selesai memakai, matikan ADB WiFi: selama aktif, perangkat lain di WiFi yang sama bisa mencoba menyambung.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---------- Browser ----------
        MoraCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mirror via browser", fontWeight = FontWeight.Bold)
                StatusChip(
                    text = if (mirrorOn) "Aktif · $mirrorClients penonton" else "Mati",
                    container = if (mirrorOn) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
                    content = if (mirrorOn) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Text(
                "Tanpa memasang apa pun di PC — cukup buka alamatnya di browser Linux/Windows. Hanya bisa dilihat (tidak bisa dikontrol) dan latensinya lebih tinggi dari scrcpy. Android akan meminta izin perekaman layar sekali setiap mulai.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!mirrorOn) {
                    Button(onClick = {
                        val manager = context.getSystemService(MediaProjectionManager::class.java)
                        projectionLauncher.launch(manager.createScreenCaptureIntent())
                    }, enabled = !busy) { Text("Mulai mirror browser") }
                } else {
                    OutlinedButton(onClick = {
                        context.stopService(Intent(context, MirrorService::class.java))
                        status = "Mirror browser dihentikan."
                    }, enabled = !busy) { Text("Hentikan") }
                }
            }
            if (mirrorOn) {
                Text("Buka di browser PC:", style = MaterialTheme.typography.labelMedium)
                Text(
                    mirrorUrl,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(mirrorUrl))
                        Store.message = "Alamat mirror disalin"
                    }) { Text("Salin alamat") }
                }
            }
        }

        MoraCard {
            Text("RustDesk (remote desktop)", fontWeight = FontWeight.Bold)
            Text(
                "RustDesk adalah aplikasi terpisah (open-source) untuk mengendalikan laptop/PC dari HP dan sebaliknya — termasuk dari luar jaringan lokal. Mora Shield tidak menanam kliennya (aplikasi penuh dengan library native), tapi bisa membukanya dari sini. Di jaringan lokal yang sama, RustDesk juga bisa sambung langsung pakai IP tanpa server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val rustDeskInstalled = remember {
                runCatching { context.packageManager.getPackageInfo("com.carriez.flutter_hbb", 0) }.isSuccess
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rustDeskInstalled) {
                    Button(onClick = {
                        runCatching {
                            context.packageManager.getLaunchIntentForPackage("com.carriez.flutter_hbb")?.let { context.startActivity(it) }
                        }
                    }) { Text("Buka RustDesk") }
                } else {
                    Button(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://rustdesk.com/download")))
                        }
                    }) { Text("Unduh RustDesk") }
                }
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString("sudo apt install -y ./rustdesk-*.deb  # atau unduh dari rustdesk.com/download"))
                    Store.message = "Perintah pasang RustDesk (laptop) disalin"
                }) { Text("Salin perintah laptop") }
            }
            Text(
                "Cara pakai: pasang RustDesk di laptop & HP → buka di laptop, catat ID + password sekali pakai → di HP masukkan ID itu. Untuk sambung langsung via IP lokal: aktifkan \"Direct IP access\" di pengaturan RustDesk laptop.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        MoraCard {
            Text("Catatan keamanan", fontWeight = FontWeight.Bold)
            Text(
                "Kedua mode hanya bekerja di jaringan lokal dan hanya selama kamu menyalakannya. Selama mirror browser aktif, siapa pun di WiFi yang sama yang tahu alamatnya bisa melihat layarmu. Matikan setelah selesai.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}
